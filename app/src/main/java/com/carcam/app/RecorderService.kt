package com.carcam.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.widget.Toast
import com.herohan.uvcapp.CameraException
import com.herohan.uvcapp.CameraHelper
import com.herohan.uvcapp.ICameraHelper
import com.serenegiant.usb.Size
import com.serenegiant.usb.UVCCamera
import com.serenegiant.usb.UVCParam
import com.serenegiant.utils.UVCUtils
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

private const val TAG = "CarCam"
private const val CHANNEL = "recording"
private const val NOTICE_ID = 1
private const val SNAPSHOT_TIMEOUT_MS = 3_000L
private const val RECONNECT_GRACE_MS = 10_000L
/** The wake lock is taken for this long and renewed well before it runs out, however long the ride. */
private const val AWAKE_MS = 60 * 60_000L
/** Fewer pictures than this is not a video: the cam never really started. */
private const val PICTURE_FRAMES = 15
private const val RETRY_MS = 1_500L
/** The pause once every way of opening the cam has failed. */
private const val SLOW_RETRY_MS = 20_000L
private const val OPEN_TIMEOUT_MS = 10_000L
private const val NO_PICTURE = "No picture from the cam. Trying again…"
private const val STILL_NO_PICTURE =
    "The cam sends no picture. Close any other camera app, then unplug the cam and plug it in again."

data class CamState(
    val camera: CamMode? = null,
    /** What the plugged-in USB cam calls itself, whether or not it is giving a picture. */
    val camName: String? = null,
    val recording: Boolean = false,
    val reconnecting: Boolean = false,
    val seconds: Long = 0,
    val fileName: String? = null,
    val codec: String = "",
    val micOn: Boolean = false,
    /** The chosen sound source: the cam's microphone rather than the phone's. */
    val camMic: Boolean = false,
    /** The cam mic is chosen, but the sound is coming from the phone. */
    val camMicMissing: Boolean = false,
    val savedName: String? = null,
    val saved: RecordingInfo? = null,
    val savedBytes: Long = 0,
    val message: String? = null,
    /** Storage is full: nothing records until videos are deleted. */
    val noSpace: Boolean = false,
    /** The phone reports that it is severely hot. */
    val hot: Boolean = false,
)

data class DriveState(
    val fix: Fix? = null,
    /** Where the car was last time, for the map until there is a [fix]. */
    val lastKnown: Pair<Double, Double>? = null,
    /** False once readings stop arriving, as in a tunnel. */
    val live: Boolean = false,
    val place: String? = null,
    val heading: Float? = null,
    val summary: DriveSummary = DriveSummary(),
    val route: List<Pair<Double, Double>> = emptyList(),
    val satellitesUsed: Int = 0,
    val satellitesHeard: Int = 0,
    val signal: GpsSignal? = null,
    /** The Refresh button was just pressed. */
    val refreshing: Boolean = false,
)

/**
 * Owns the camera and the recording, so that both carry on while another app is in front,
 * in split screen or full screen. All camera calls happen on the main thread.
 */
class RecorderService : Service() {
    inner class LocalBinder : Binder() { val service get() = this@RecorderService }

    val state = MutableStateFlow(CamState())
    val drive = MutableStateFlow(DriveState())

    private var stats = DriveStats()
    private var lastFixAt = 0L
    private lateinit var location: LocationFeed
    lateinit var navigator: Navigator
        private set

    private val main = Handler(Looper.getMainLooper())
    private val closer = Executors.newSingleThreadExecutor()
    /** Separate, so that finishing a long drive never delays closing the next one. */
    private val finisher = Executors.newSingleThreadExecutor()
    private var finishing = 0
    private var closing = 0
    private var helper: CameraHelper? = null
    private var recorder: SegmentRecorder? = null
    private var current: NewRecording? = null
    private val trips by lazy { TripFiles(this) }
    private var tracked = -1L
    private var preview: Surface? = null
    private var previewAdded = false
    private lateinit var lastSpot: LastSpot
    private var cameraOpen = false
    private var isFloating = false
    private var floatingEndedAt = 0L
    /** When the job that finishes this video, should the app die, was last put off. */
    private var watchedAt = 0L
    /** The photo being taken. */
    private var snapshot: Snapshot? = null
    private val snapshotExpired = Runnable {
        endSnapshot()
        say(Photos.FAILED)
    }
    /** The cam that is plugged in. */
    private var plugged: UsbDevice? = null
    /** The size setting the open cam was asked for. */
    private var openedFor: Resolution? = null
    /** Set when recording had to stop on its own; the Record button or replugging clears it. */
    private var halted = false
    /** The user stopped recording: it stays off until they start it, or plug the cam in again. */
    private var stopped = false
    private var screenVisible = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var awakeSince = 0L
    private var spaceReadAt = 0L
    /** Recording is halted only for lack of space, and carries on once there is room. */
    private var waitingForSpace = false
    private val restarts = Restarts()
    private val restart = Runnable { if (cameraOpen && !halted && !stopped && recorder == null) startOrResume() }
    private val heat = PowerManager.OnThermalStatusChangedListener { status ->
        val hot = status >= PowerManager.THERMAL_STATUS_SEVERE
        if (hot != state.value.hot) Journal.note(this, "thermal status $status")
        state.update { it.copy(hot = hot) }
    }

    /** Ways to open this cam, and which one is being tried. */
    private var ladder: List<Attempt> = emptyList()
    private var attempt = 0
    private var failures = 0
    private var reopening = false
    private val watch = StreamWatch()
    private var framesAtStart = 0L
    private var pictureSeen = false
    private lateinit var units: Units
    private var battery = BatteryInfo()
    private var batteryReadAt = 0L

    private val reopen = Runnable { selectCamera() }
    private val openTimedOut = Runnable {
        if (!cameraOpen) {
            Journal.note(this, "the cam did not open")
            nextAttempt()
            selectCamera()
        }
    }

    private val graceExpired = Runnable { finishRecording() }

    private val tick = object : Runnable {
        override fun run() {
            recorder?.let { r ->
                state.update {
                    it.copy(
                        seconds = r.durationUs / 1_000_000, micOn = r.micOn,
                        camMicMissing = r.micOn && r.preferCamMic && !r.camMicInUse && r.durationUs > 2_000_000,
                    )
                }
                r.stamp = stampNow()
                if (cameraOpen) checkPicture(r)
                if (SystemClock.elapsedRealtime() - watchedAt >= 30_000) {
                    watchedAt = SystemClock.elapsedRealtime()
                    Leftovers.watch(this@RecorderService)
                }
            }
            val now = SystemClock.elapsedRealtime()
            if (now - spaceReadAt >= 2_000) {
                spaceReadAt = now
                checkSpace()
            }
            if (recorder != null && now - awakeSince > AWAKE_MS / 2) {
                awakeSince = now
                wakeLock?.acquire(AWAKE_MS)
            }
            if (drive.value.live && SystemClock.elapsedRealtime() - lastFixAt > 5_000) {
                drive.update { it.copy(live = false) }
            }
            main.postDelayed(this, 500)
        }
    }

    private fun checkSpace() {
        val free = RecordingFiles.freeBytes()
        val full = Space.full(state.value.noSpace, free)
        if (full == state.value.noSpace) return
        Journal.note(this, if (full) "no space left" else "there is space again")
        state.update { it.copy(noSpace = full) }
        if (full) {
            if (recorder != null) {
                halted = true
                waitingForSpace = true
                finishRecording()
            }
        } else {
            if (waitingForSpace) {
                waitingForSpace = false
                halted = false
                if (cameraOpen && !stopped && recorder == null && (chosen.autoRecord || asked)) startOrResume()
            }
            // Videos that could not be finished for lack of room are tried again.
            finishLeftOvers()
        }
        if (helper != null) goForeground()
    }

    private val store get() = getSharedPreferences("settings", MODE_PRIVATE)
    val settings by lazy { MutableStateFlow(Settings.load(store)) }
    private val chosen get() = settings.value
    /** The Record button was pressed for this plug-in. */
    private var asked = false

    private val micAllowed get() = chosen.sound && has(Manifest.permission.RECORD_AUDIO)

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    override fun onCreate() {
        super.onCreate()
        units = chosen.units(Locale.getDefault().country)
        navigator = Navigator(this, { units }, { chosen })
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW)
        )
        state.update { it.copy(micOn = micAllowed, camMic = chosen.camMic) }
        location = LocationFeed(
            this, ::onFix,
            onPlace = { place -> drive.update { it.copy(place = place) } },
            onSatellites = { used, heard, signal -> drive.update { it.copy(satellitesUsed = used, satellitesHeard = heard, signal = signal) } },
        )
        lastSpot = LastSpot(this)
        drive.update { it.copy(lastKnown = lastSpot.read()) }
        main.post(tick)
        getSystemService(PowerManager::class.java).addThermalStatusListener(mainExecutor, heat)
        finishLeftOvers()
    }

    /** True while a video is being watched in the app. */
    val watching = MutableStateFlow(false)

    /** Finishes a video that was cut off, when asked to from its page. */
    fun finishNow(video: SavedRecording) {
        if (video.name in Leftovers.writing) return
        finisher.execute { Leftovers.finish(this, video.uri, video.name) }
    }

    private fun finishLeftOvers() = finisher.execute { Leftovers.finishAll(this) }

    /** Turns a closed recording into an ordinary video, keeping the phone awake meanwhile. */
    private fun finishFile(file: NewRecording) {
        finishing++
        val awake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "carcam:finishing")
            .apply { acquire(30 * 60 * 1000L) }
        finisher.execute {
            Leftovers.finish(this, file.uri, file.name)
            main.post {
                finishing--
                if (awake.isHeld) awake.release()
                stopIfIdle()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android only allows this while the app is on screen and may use the camera.
        if (!has(Manifest.permission.CAMERA)) {
            stopSelf()
            return START_NOT_STICKY
        }
        goForeground()
        location.start()
        if (helper == null) {
            UVCUtils.init(application)
            helper = CameraHelper().also { it.setStateCallback(cameraCallback) }
        }
        return START_NOT_STICKY
    }

    /** The app has shrunk to its small window, or left it. */
    fun floating(on: Boolean) {
        if (isFloating && !on) floatingEndedAt = SystemClock.elapsedRealtime()
        isFloating = on
    }

    /**
     * Swiping the app away is deliberate, unlike a stray touch: save the video and give the
     * camera back, so that other apps can use it. Switching apps or split screen never comes here.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // Closing the small window only puts the picture away; the recording carries on.
        if (isFloating || floatingEndedAt != 0L && SystemClock.elapsedRealtime() - floatingEndedAt < 2_000) {
            isFloating = false
            floatingEndedAt = 0
            screenVisible = false
            Journal.note(this, "small window closed")
            return
        }
        Journal.note(this, "app swiped away: saving and releasing the cam")
        cancelRetries()
        main.removeCallbacks(restart)
        navigator.stop()
        finishRecording()
        asked = false
        stopped = false
        cameraOpen = false
        plugged = null
        previewAdded = false
        preview = null
        screenVisible = false
        helper?.releaseAll()
        helper = null
        location.stop()
        state.update { it.copy(camera = null, reconnecting = false, message = null) }
        stopIfIdle()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        getSystemService(PowerManager::class.java).removeThermalStatusListener(heat)
        main.removeCallbacksAndMessages(null)
        finishRecording()
        location.stop()
        navigator.close()
        helper?.release()
        helper = null
        closer.shutdown()
        finisher.shutdown()
        super.onDestroy()
    }

    // The drive.

    private fun onFix(fix: Fix) {
        lastFixAt = SystemClock.elapsedRealtime()
        lastSpot.keep(fix.lat, fix.lon, lastFixAt)
        navigator.onFix(fix)
        // Distance and route belong to the recording in progress.
        val running = recorder
        val file = current
        if (running != null && file != null) {
            stats.add(fix)
            val at = running.durationUs / 1000
            // One point for each moment of video; none while the cam is away and time stands still.
            if (!fix.approximate && at > tracked) {
                tracked = at
                trips.add(file.name, TrackPoint(at, fix.lat, fix.lon, fix.speed))
            }
        }
        drive.update {
            it.copy(
                fix = fix, live = true, heading = fix.bearing ?: it.heading,
                summary = stats.summary, route = stats.route,
            )
        }
    }

    /** Called once the location permission has been given. */
    fun locationAllowed() {
        if (helper == null) return
        goForeground()
        location.start()
        drive.update { it.copy(lastKnown = it.lastKnown ?: lastSpot.read()) }
    }

    // The screen.

    fun screenShown(visible: Boolean) {
        screenVisible = visible
        if (!visible) stopIfIdle()
    }

    fun showPreview(surface: Surface) {
        preview = surface
        attachPreview()
    }

    fun hidePreview() {
        val surface = preview ?: return
        if (previewAdded) helper?.removeSurface(surface)
        previewAdded = false
        preview = null
    }

    /**
     * Saves new settings. Sound, microphone and lettering change at once, in the middle of a
     * recording too; the picture's size, quality and encoding from the next recording.
     */
    fun change(next: Settings) {
        val before = chosen
        next.save(store)
        settings.value = next
        navigator.settingsChanged()
        if (helper != null && before.sound != next.sound) goForeground()
        units = next.units(Locale.getDefault().country)
        recorder?.let {
            it.micOn = micAllowed
            it.preferCamMic = next.camMic
            it.stampColor = next.stampColorOrNone()
        }
        state.update { it.copy(micOn = micAllowed, camMic = next.camMic, camMicMissing = false) }
        // An idle cam is reopened at the new size straight away.
        if (before.resolution != next.resolution && recorder == null && cameraOpen) reopenCamera()
    }

    /** Closes the cam and opens it again, as for a new picture size. */
    private fun reopenCamera() {
        reopening = true
        cameraLost()
        helper?.closeCamera()
        attempt = 0
        failures = 0
        main.postDelayed(reopen, RETRY_MS)
    }

    /** Turns sound on or off, in the middle of a recording too. */
    fun setMic(on: Boolean) = change(chosen.copy(sound = on))

    /** Chooses between the cam's microphone and the phone's. */
    fun setCamMic(on: Boolean) = change(chosen.copy(camMic = on))

    /** Restarts the position search. False if location is switched off in the phone. */
    fun refreshLocation(): Boolean {
        if (!location.enabled) return false
        goForeground()
        location.refresh()
        drive.update { it.copy(refreshing = true, satellitesUsed = 0, satellitesHeard = 0, signal = null) }
        main.postDelayed({ drive.update { it.copy(refreshing = false) } }, 5_000)
        return true
    }

    /** Starts guiding to a place from where the car is now. */
    fun navigate(to: Place) {
        Places(this).drove(to)
        navigator.start(to, drive.value.fix)
    }

    fun endNavigation() {
        navigator.stop()
        stopIfIdle()
    }

    fun setNavVoice(on: Boolean) = change(chosen.copy(navVoice = on))

    fun record() {
        main.removeCallbacks(restart)
        halted = false
        stopped = false
        asked = true
        if (!cameraOpen) return
        // The size may have been changed while the last video was being recorded.
        if (openedFor != chosen.resolution) reopenCamera() else startOrResume()
    }

    /** Saves what the cam sees now as a photo, with the same details written on it as a video. */
    fun takePhoto() {
        val camera = helper ?: return
        val mode = state.value.camera ?: return
        if (!cameraOpen || snapshot != null) return
        val at = System.currentTimeMillis()
        val stamp = stampNow()
        val color = chosen.stampColorOrNone()
        try {
            val taking = Snapshot(mode.width, mode.height, main) { picture ->
                endSnapshot()
                thread(name = "photo") {
                    color?.let { Snapshot.write(picture, stamp, it) }
                    val saved = Photos.save(applicationContext, picture, Photos.snapshotName(at))
                    main.post { say(if (saved) Photos.SAVED else Photos.FAILED) }
                }
            }
            snapshot = taking
            camera.addSurface(taking.surface, false)
            main.postDelayed(snapshotExpired, SNAPSHOT_TIMEOUT_MS)
        } catch (e: Exception) {
            Journal.note(this, "taking a photo", e)
            endSnapshot()
            say(Photos.FAILED)
        }
    }

    private fun endSnapshot() {
        main.removeCallbacks(snapshotExpired)
        val done = snapshot ?: return
        snapshot = null
        helper?.removeSurface(done.surface)
        // The library lets go of the surface on its own thread.
        main.postDelayed({ done.close() }, 500)
    }

    private fun say(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()

    /** Ends and saves the recording because the user said so. */
    fun stopRecording() {
        Journal.note(this, "recording stopped by the user")
        main.removeCallbacks(restart)
        stopped = true
        asked = false
        waitingForSpace = false
        finishRecording()
    }

    private fun Settings.stampColorOrNone() = if (showStamp) stampColor.argb else null

    // The camera.

    private val cameraCallback = object : ICameraHelper.StateCallback {
        override fun onAttach(device: UsbDevice) {
            if (!isCamera(device) || cameraOpen) return
            Journal.note(this@RecorderService, "cam attached %04x:%04x".format(device.vendorId, device.productId))
            finishRecording() // each plug-in is a new video
            state.update { it.copy(camName = CamName.of(device.manufacturerName, device.productName, device.vendorId, device.productId)) }
            plugged = device
            helper?.selectDevice(device)
        }

        override fun onDeviceOpen(device: UsbDevice, isFirstOpen: Boolean) = openCamera()

        override fun onCameraOpen(device: UsbDevice) {
            val camera = helper ?: return
            cancelRetries()
            try {
                val sizes = camera.supportedSizeList.orEmpty()
                val modes = sizes.map { it.toMode() }
                Journal.note(this@RecorderService, "cam modes: " + modes.distinct().joinToString())
                openedFor = chosen.resolution
                ladder = Attempts.ladder(modes, chosen.resolution)
                val trying = ladder.getOrNull(attempt % ladder.size.coerceAtLeast(1))
                if (trying != null) camera.previewSize = sizes[modes.indexOf(trying.mode)]
                val mode = trying?.mode ?: camera.previewSize.toMode()
                Journal.note(this@RecorderService, "using $mode, bandwidth workaround ${trying?.fixBandwidth == true}")
                camera.startPreview()
                cameraOpen = true
                state.update { it.copy(camera = mode, message = retryMessage(), savedName = null) }
                attachPreview()
                if (recorder != null || !halted && !stopped && (chosen.autoRecord || asked)) startOrResume()
            } catch (e: Exception) {
                Journal.note(this@RecorderService, "opening the camera", e)
                report("This camera would not start: ${e.message}")
            }
        }

        override fun onCameraClose(device: UsbDevice) = cameraLost()
        override fun onDeviceClose(device: UsbDevice) = cameraLost()

        override fun onDetach(device: UsbDevice) {
            if (!isCamera(device)) return
            Journal.note(this@RecorderService, "cam unplugged")
            plugged = null
            cancelRetries()
            attempt = 0
            failures = 0
            asked = false
            stopped = false
            if (state.value.message == NO_PICTURE || state.value.message == STILL_NO_PICTURE) {
                state.update { it.copy(message = null) }
            }
            cameraLost()
            finishRecording() // unplugging ends the video
            state.update { it.copy(camName = null) }
            stopIfIdle()
        }

        override fun onCancel(device: UsbDevice) {
            report("USB access was not allowed. Unplug the cam, plug it in again and tap Allow.")
        }

        override fun onError(device: UsbDevice, e: CameraException) {
            Journal.note(this@RecorderService, "camera error", e)
            report("Camera problem: ${e.message}")
        }
    }

    /**
     * Reopening starts from choosing the cam again: closing it makes the camera library let go
     * of it, and asking the library to open one it has let go of waits for ever, without a word.
     * Choosing it leads to onDeviceOpen, which opens it.
     */
    private fun selectCamera() {
        val device = plugged ?: return
        if (cameraOpen) return
        cancelRetries()
        reopening = true
        helper?.selectDevice(device)
        main.postDelayed(openTimedOut, OPEN_TIMEOUT_MS)
    }

    private fun openCamera() {
        val camera = helper ?: return
        if (cameraOpen) return
        cancelRetries()
        reopening = true
        val fix = ladder.isNotEmpty() && ladder[attempt % ladder.size].fixBandwidth
        camera.openCamera(UVCParam(null, if (fix) UVCCamera.UVC_QUIRK_FIX_BANDWIDTH else 0))
        main.postDelayed(openTimedOut, OPEN_TIMEOUT_MS)
    }

    private fun cancelRetries() {
        main.removeCallbacks(reopen)
        main.removeCallbacks(openTimedOut)
        reopening = false
    }

    private fun nextAttempt() {
        attempt++
        failures++
        report(retryMessage())
    }

    private fun retryMessage() = when {
        failures == 0 -> null
        failures < ladder.size.coerceAtLeast(2) -> NO_PICTURE
        else -> STILL_NO_PICTURE
    }

    /** An open cam that sends nothing is closed and opened again, each time asking for less. */
    private fun checkPicture(running: SegmentRecorder) {
        val now = SystemClock.elapsedRealtime()
        if (!pictureSeen && running.videoFrames - framesAtStart >= PICTURE_FRAMES) {
            pictureSeen = true
            failures = 0
            Journal.note(this, "picture is arriving")
            state.update { it.copy(message = null) }
        }
        if (!watch.stalled(now, running.videoFrames)) return
        val worked = pictureSeen
        Journal.note(this, if (worked) "the picture stopped" else "no picture arrived")
        // A mode that did work is tried once more; one that never did is given up.
        if (worked) failures = 1 else { attempt++; failures++ }
        reopening = true // keeps the service alive while the cam is closed
        // A video that has a picture stays open and carries on when the cam is back.
        if (running.videoFrames < PICTURE_FRAMES) finishRecording(quiet = true)
        cameraLost()
        helper?.closeCamera()
        report(retryMessage())
        val every = failures >= ladder.size.coerceAtLeast(2)
        main.postDelayed(reopen, if (every) SLOW_RETRY_MS else RETRY_MS)
    }

    private fun isCamera(device: UsbDevice) =
        device.deviceClass == UsbConstants.USB_CLASS_VIDEO ||
            (0 until device.interfaceCount).any {
                device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_VIDEO
            }

    private fun Size.toMode() = CamMode(width, height, fps, type == UVCCamera.UVC_VS_FRAME_MJPEG)

    private fun attachPreview() {
        val surface = preview ?: return
        if (cameraOpen && !previewAdded && surface.isValid) {
            helper?.addSurface(surface, false)
            previewAdded = true
        }
    }

    private fun cameraLost() {
        if (!cameraOpen) return
        endSnapshot()
        cameraOpen = false
        recorder?.let { helper?.removeSurface(it.surface) }
        preview?.let { if (previewAdded) helper?.removeSurface(it) }
        previewAdded = false
        val recording = recorder != null
        state.update { it.copy(camera = null, reconnecting = recording) }
        if (recording) {
            // The cam stopped without being unplugged: give it a moment to carry on in this video.
            main.removeCallbacks(graceExpired)
            main.postDelayed(graceExpired, RECONNECT_GRACE_MS)
        } else {
            halted = false
            stopIfIdle()
        }
    }

    private fun startOrResume() {
        val camera = helper ?: return
        val mode = state.value.camera ?: return
        main.removeCallbacks(graceExpired)
        recorder?.let {
            if (it.width == mode.width && it.height == mode.height) {
                camera.addSurface(it.surface, true)
                it.requestKeyFrame()
                watchFrom(it)
                state.update { s -> s.copy(reconnecting = false) }
                return
            }
            finishRecording() // a different picture size needs a new file
        }
        if (Space.full(state.value.noSpace, RecordingFiles.freeBytes())) {
            halted = true
            waitingForSpace = true
            state.update { it.copy(noSpace = true) }
            return
        }
        var file: NewRecording? = null
        try {
            val created = RecordingFiles.create(this)
            file = created
            val fps = mode.fps.takeIf { it > 0 } ?: 30
            val made = SegmentRecorder(this, created.output, mode.width, mode.height, fps, chosen.quality, chosen.codec) { error ->
                main.post { failed(error) }
            }
            made.micOn = micAllowed
            made.preferCamMic = chosen.camMic
            made.stampColor = chosen.stampColorOrNone()
            recorder = made
            current = created
                        made.stamp = stampNow()
            stats = DriveStats()
            tracked = -1
            drive.update { it.copy(summary = stats.summary, route = emptyList()) }
            camera.addSurface(made.surface, true)
            watchFrom(made)
            Journal.note(this, "recording ${created.name}")
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "carcam:recording")
                .apply {
                    setReferenceCounted(false)
                    acquire(AWAKE_MS)
                }
            awakeSince = SystemClock.elapsedRealtime()
            state.update {
                it.copy(
                    recording = true, reconnecting = false, seconds = 0, fileName = created.name,
                    codec = if (made.hevc) "H.265" else "H.264", savedName = null, message = retryMessage(),
                )
            }
        } catch (e: Exception) {
            Journal.note(this, "starting to record", e)
            file?.let {
                Leftovers.writing.remove(it.name)
                runCatching { it.output.close() }
                RecordingFiles.delete(this, it.uri)
            }
            report("Could not start recording: ${e.message}")
            restartLater()
        }
    }

    /** A recording that broke off is saved, and a new one begun. */
    private fun failed(error: String) {
        Journal.note(this, error)
        finishRecording(error)
        halted = false
        restartLater()
    }

    private fun restartLater() {
        main.removeCallbacks(restart)
        main.postDelayed(restart, restarts.delay(SystemClock.elapsedRealtime()))
    }

    private fun stampNow(): Stamp {
        val now = SystemClock.elapsedRealtime()
        if (batteryReadAt == 0L || now - batteryReadAt > 5_000) {
            batteryReadAt = now
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.let { battery = BatteryInfo.read(this, it) }
        }
        return Stamp.of(drive.value, units, battery)
    }

    private fun watchFrom(running: SegmentRecorder) {
        framesAtStart = running.videoFrames
        pictureSeen = false
        watch.restart(SystemClock.elapsedRealtime())
    }

    /** [quiet] leaves the message on screen alone, for a retry that explains itself. */
    private fun finishRecording(problem: String? = null, quiet: Boolean = false) {
        main.removeCallbacks(graceExpired)
        val done = recorder ?: return
        val file = current ?: return
        recorder = null
        current = null
        if (cameraOpen) helper?.removeSurface(done.surface)
        // A cam that was unplugged starts a new recording next time.
        if (!cameraOpen) halted = false
        state.update { it.copy(recording = false, reconnecting = false, camMicMissing = false, message = problem) }
        val driven = stats.summary
        val lock = wakeLock
        wakeLock = null
        closing++
        closer.execute {
            done.stop()
            val empty = done.videoFrames < PICTURE_FRAMES
            Journal.note(this, "closed ${file.name}: ${done.videoFrames} pictures, ${done.durationUs / 1000} ms" +
                if (empty) ", deleted" else "")
            val info = RecordingInfo(done.durationUs / 1_000_000, driven)
            var bytes = 0L
            if (empty) {
                RecordingFiles.delete(this, file.uri)
                trips.forget(file.name)
            } else {
                RecordingFiles.remember(this, file.name, info)
                bytes = runCatching {
                    contentResolver.openFileDescriptor(file.uri, "r")!!.use { it.statSize }
                }.getOrDefault(0L)
            }
            main.post {
                closing--
                Leftovers.writing.remove(file.name)
                state.update {
                    it.copy(
                        savedName = if (empty) null else file.name,
                        saved = if (empty) null else info,
                        savedBytes = bytes,
                        message = if (quiet) it.message
                        else problem ?: if (empty) "The camera sent no picture, so nothing was saved." else null,
                    )
                }
                if (!empty && !finisher.isShutdown) finishFile(file)
                lock?.let { if (it.isHeld) it.release() }
                stopIfIdle()
            }
        }
    }

    private fun report(message: String?) = state.update { it.copy(message = message) }

    private fun stopIfIdle() {
        if (!screenVisible && !navigator.state.value.active && !cameraOpen && !reopening && recorder == null && closing == 0 && finishing == 0) {
            location.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun goForeground() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notice = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(if (state.value.noSpace) "No space left" else "Car Cam is running")
            .setContentText(
                if (state.value.noSpace) "Delete some videos to record again."
                else "Tap to see the camera. Swipe the app away to free it."
            )
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (has(Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                if (has(Manifest.permission.ACCESS_FINE_LOCATION)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                startForeground(NOTICE_ID, notice, types)
            } else startForeground(NOTICE_ID, notice)
        } catch (e: Exception) {
            Log.e(TAG, "foreground", e)
            report("Android would not let recording run in the background: ${e.message}")
        }
    }

    companion object {
        fun start(context: Context) {
            context.startForegroundService(Intent(context, RecorderService::class.java))
        }
    }
}
