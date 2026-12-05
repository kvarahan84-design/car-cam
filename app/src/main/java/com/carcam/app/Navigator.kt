package com.carcam.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

enum class NavPhase { OFF, FINDING, DRIVING, ARRIVED }

data class NavState(
    val phase: NavPhase = NavPhase.OFF,
    val to: Place? = null,
    val route: Route? = null,
    val progress: Progress? = null,
    val message: String? = null,
    val voice: Boolean = true,
) {
    val active get() = phase != NavPhase.OFF
}

/**
 * Free public OpenStreetMap routing servers, no account or key; the second is used if the
 * first fails. They ask for no more than one request a second. No live traffic.
 */
private val SERVERS = listOf(
    "https://routing.openstreetmap.de/routed-car/route/v1/driving/",
    "https://router.project-osrm.org/route/v1/driving/",
)
private const val REROUTE_GAP_MS = 10_000L

/** The server answered, and there is no way there by car: asking again would not help. */
private class NoRoadException : Exception("no driving route")

/**
 * Turn-by-turn guidance. Lives in the service, so that it carries on and keeps talking while
 * another app is in front. All calls on the main thread.
 */
class Navigator(
    private val context: Context,
    private val units: () -> Units,
    private val settings: () -> Settings,
) {
    val state = MutableStateFlow(NavState(voice = settings().navVoice))

    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor()
    /** Makes answers to abandoned requests count for nothing. */
    private var generation = 0
    private var asking = false
    private var askedAt = 0L
    private var follower: Follower? = null
    private var announcer = Announcer(units)
    private var astray = 0
    private var fix: Fix? = null
    private val voice = Voice(context, settings)

    fun start(to: Place, now: Fix?) {
        stop()
        fix = now
        state.update { it.copy(phase = NavPhase.FINDING, to = to, message = if (now == null) "Waiting for GPS…" else null) }
        voice.prepare()
        if (now != null) ask(now)
    }

    fun stop() {
        generation++
        asking = false
        askedAt = 0
        astray = 0
        follower = null
        voice.quiet()
        state.update { NavState(voice = it.voice) }
    }

    fun close() {
        stop()
        voice.close()
        network.shutdown()
    }

    fun settingsChanged() {
        val on = settings().navVoice
        if (!on && state.value.voice) voice.quiet()
        state.update { it.copy(voice = on) }
    }

    /** A sample direction, to hear the sound settings. */
    fun testVoice() = voice.say("In ${units().spoken(150.0)}, turn right onto Example Street")

    fun onFix(now: Fix) {
        fix = now
        val current = state.value
        when (current.phase) {
            NavPhase.FINDING -> if (!asking && waited()) ask(now)
            NavPhase.DRIVING -> follow(now, current)
            else -> {}
        }
    }

    private fun waited() = SystemClock.elapsedRealtime() - askedAt >= REROUTE_GAP_MS

    private fun follow(now: Fix, current: NavState) {
        val route = current.route ?: return
        val to = current.to ?: return
        // A rough Wi-Fi or cell position would send the car off its road.
        if (now.approximate) return
        val progress = follower?.at(now.lat, now.lon) ?: return
        val left = metersBetween(now.lat, now.lon, to.lat, to.lon)
        if (progress.metersLeft < 30 || left < 30) {
            say("You have arrived")
            follower = null
            state.update { it.copy(phase = NavPhase.ARRIVED, progress = progress, message = null) }
            return
        }
        state.update { it.copy(progress = progress) }
        astray = if (progress.offBy > maxOf(45.0, now.accuracy * 1.5)) astray + 1 else 0
        if (astray >= 3) {
            if (!asking && waited()) {
                state.update { it.copy(message = "Finding a new route…") }
                ask(now)
            }
        } else if (astray == 0) {
            announcer.say(route, progress, now.speed, settings().earlyWarning)?.let(::say)
        }
    }

    private fun say(text: String) {
        if (state.value.voice) voice.say(text)
    }

    private fun ask(from: Fix) {
        val to = state.value.to ?: return
        val mine = ++generation
        asking = true
        askedAt = SystemClock.elapsedRealtime()
        // While moving, say which way the car points, to avoid routes that begin with a U-turn.
        val bearing = from.bearing?.takeIf { from.speed > 3f }
        val query = "%.6f,%.6f;%.6f,%.6f?overview=false&geometries=geojson&steps=true".format(
            Locale.US, from.lon, from.lat, to.lon, to.lat,
        ) + (bearing?.let { "&bearings=${it.toInt().mod(360)},60;" } ?: "")
        network.execute {
            val answer = runCatching { fetch(query) }
            main.post {
                if (mine != generation) return@post
                asking = false
                answer.onSuccess { begin(it) }.onFailure {
                    Journal.note(context, "route request failed", it)
                    if (it is NoRoadException) {
                        state.update { s -> s.copy(message = "No driving route to that place.") }
                        return@onFailure
                    }
                    val text = "Couldn't get a route. Trying again; check the internet connection."
                    state.update { s -> s.copy(message = text) }
                    // Without a first route there may be no movement to prompt another try.
                    if (state.value.phase == NavPhase.FINDING) {
                        main.postDelayed({ if (mine == generation) fix?.let(::ask) }, REROUTE_GAP_MS)
                    }
                }
            }
        }
    }

    private fun begin(route: Route) {
        val first = state.value.phase == NavPhase.FINDING
        follower = Follower(route)
        announcer = Announcer(units)
        astray = 0
        val progress = fix?.let { follower?.at(it.lat, it.lon) }
        state.update { it.copy(phase = NavPhase.DRIVING, route = route, progress = progress, message = null) }
        if (first) route.steps.firstOrNull()?.let { say(it.instruction) }
    }

    private fun fetch(query: String): Route {
        var problem: Exception? = null
        for (server in SERVERS) {
            try {
                val connection = URL(server + query).openConnection() as HttpURLConnection
                connection.connectTimeout = 8_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", "CarCam/${BuildInfo.VERSION} (Android dashcam app)")
                try {
                    val status = connection.responseCode
                    if (status == 400) {
                        val why = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                        if ("NoRoute" in why || "NoSegment" in why) throw NoRoadException()
                    }
                    check(status == 200) { "server answered $status" }
                    return Route.parse(connection.inputStream.bufferedReader().use { it.readText() })
                } finally {
                    connection.disconnect()
                }
            } catch (e: NoRoadException) {
                throw e
            } catch (e: Exception) {
                problem = e
                Thread.sleep(1_100)
            }
        }
        throw problem ?: IllegalStateException("no routing server")
    }
}

object BuildInfo {
    const val VERSION = "0.38"
}

/** Spoken directions through the phone's own text-to-speech, lowering music while talking. */
private class Voice(private val context: Context, private val settings: () -> Settings) {
    private var engine: TextToSpeech? = null
    private var ready = false
    private var waiting: String? = null
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sound = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var focus: AudioFocusRequest? = null

    fun prepare() {
        if (engine != null) return
        engine = TextToSpeech(context.applicationContext) { status ->
            val made = engine
            if (status != TextToSpeech.SUCCESS || made == null) {
                Journal.note(context, "no speech engine, status $status")
                return@TextToSpeech
            }
            made.setAudioAttributes(sound)
            made.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = release()
                @Deprecated("Needed by older phones")
                override fun onError(id: String?) = release()
            })
            ready = true
            waiting?.let(::say)
            waiting = null
        }
    }

    fun say(text: String) {
        prepare()
        if (!ready) {
            waiting = text
            return
        }
        val chosen = settings()
        release()
        if (chosen.otherAudio != OtherAudio.LEAVE) {
            val kind = if (chosen.otherAudio == OtherAudio.PAUSE) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            focus = AudioFocusRequest.Builder(kind).setAudioAttributes(sound).build().also { audio.requestAudioFocus(it) }
        }
        engine?.setSpeechRate(chosen.voiceSpeed.rate)
        val how = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, chosen.voiceVolume.level) }
        engine?.speak(text, TextToSpeech.QUEUE_FLUSH, how, "guidance")
    }

    private fun release() {
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
    }

    fun quiet() {
        waiting = null
        engine?.stop()
        release()
    }

    fun close() {
        quiet()
        engine?.shutdown()
        engine = null
        ready = false
    }
}
