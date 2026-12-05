package com.carcam.app

import android.media.MediaPlayer
import android.net.Uri
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.view.Surface
import android.view.TextureView
import android.widget.Toast
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

private val SPEEDS = listOf(0.5f to "0.5×", 1f to "1×", 2f to "2×", 4f to "4×")

/**
 * Plays a saved video inside the app, with a bar to drag and steps to jump by, so that moving
 * through a video does not depend on which player the phone happens to open. The picture can be
 * pinched larger, and any moment of it saved as a photo.
 */
@Composable
fun Player(uri: Uri, name: String, marks: List<Long>, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val video = remember(uri) { MediaPlayer() }
    var media by remember(uri) { mutableStateOf<MediaPlayer?>(null) }
    var shape by remember(uri) { mutableFloatStateOf(16f / 9f) }
    var zoom by remember(uri) { mutableStateOf(Zoom()) }
    var saving by remember(uri) { mutableStateOf(false) }
    var length by remember(uri) { mutableLongStateOf(0L) }
    var at by remember(uri) { mutableLongStateOf(0L) }
    var playing by remember(uri) { mutableStateOf(true) }
    var speed by remember(uri) { mutableFloatStateOf(1f) }
    /** Where the finger holds the bar, while it does. */
    var dragged by remember(uri) { mutableStateOf<Long?>(null) }
    var failed by remember(uri) { mutableStateOf(false) }

    fun jump(ms: Long) {
        val to = ms.coerceIn(0, length)
        // To the very moment, not only to the nearest full picture.
        media?.seekTo(to, MediaPlayer.SEEK_CLOSEST)
        at = to
    }

    /** Setting a speed also starts a paused player, so it is only set on one that is playing. */
    fun pace(rate: Float) {
        runCatching { media?.let { it.playbackParams = it.playbackParams.setSpeed(rate) } }
            .onSuccess { speed = rate }
    }

    fun pause() {
        media?.pause()
        playing = false
    }

    fun photo() {
        val player = media ?: return
        pause()
        saving = true
        val moment = player.currentPosition.toLong()
        scope.launch {
            val saved = withContext(Dispatchers.IO) { saveFrame(context, uri, name, moment) }
            saving = false
            Toast.makeText(context, if (saved) Photos.SAVED else Photos.FAILED, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(media) {
        while (media != null) {
            if (playing) media?.let { at = it.currentPosition.toLong() }
            delay(200)
        }
    }
    DisposableEffect(video) {
        // Music from other apps stops while a video is watched.
        val sound = context.getSystemService(AudioManager::class.java)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).build()
        sound.requestAudioFocus(focus)
        video.setOnPreparedListener {
            length = it.duration.toLong().coerceAtLeast(0)
            media = it
            it.start()
        }
        video.setOnVideoSizeChangedListener { _, width, height -> if (width > 0 && height > 0) shape = width.toFloat() / height }
        video.setOnCompletionListener { playing = false }
        video.setOnErrorListener { _, _, _ -> failed = true; true }
        runCatching {
            video.setDataSource(context, uri)
            video.prepareAsync()
        }.onFailure { failed = true }
        onDispose {
            media = null
            video.release()
            sound.abandonAudioFocusRequest(focus)
        }
    }

    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clipToBounds().background(Color.Black)
                .pointerInput(uri) {
                    detectTransformGestures { centre, pan, by, _ ->
                        zoom = zoom.moved(
                            by, centre.x - size.width / 2f, centre.y - size.height / 2f, pan.x, pan.y,
                            size.width.toFloat(), size.height.toFloat(),
                        )
                    }
                }
                .pointerInput(uri) { detectTapGestures(onDoubleTap = { zoom = Zoom() }) },
            Alignment.Center,
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.x
                    translationY = zoom.y
                },
                Alignment.Center,
            ) {
                AndroidView(
                    modifier = Modifier.aspectRatio(shape, matchHeightConstraintsFirst = shape < 16f / 9f),
                    factory = { TextureView(it).apply { surfaceTextureListener = Screen(video) } },
                )
            }
            if (failed) Text("This video would not play here.", color = Color.White, fontSize = 14.sp)
            if (zoom.scale > 1f) Text(
                "%.1f× · reset".format(zoom.scale), color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(12.dp))
                    .background(Shade).clickable { zoom = Zoom() }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        val shown = dragged ?: at
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(Trips.clock(shown), color = Color.White, fontSize = 13.sp)
            Text(Trips.clock(length), color = Dim, fontSize = 13.sp)
        }
        Slider(
            value = shown.toFloat(),
            onValueChange = { dragged = it.toLong() },
            onValueChangeFinished = {
                dragged?.let(::jump)
                dragged = null
            },
            valueRange = 0f..length.coerceAtLeast(1).toFloat(),
            enabled = length > 0,
        )
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
            Control("−1 m", Modifier.weight(1f)) { jump(at - 60_000) }
            Control("−10 s", Modifier.weight(1f)) { jump(at - 10_000) }
            Box(
                Modifier.weight(1.4f).height(44.dp).clip(RoundedCornerShape(10.dp)).background(Accent)
                    .clickable {
                        val player = media ?: return@clickable
                        if (playing) pause() else {
                            if (at >= length - 300) jump(0)
                            player.start()
                            pace(speed)
                            playing = true
                        }
                    }
                    .semantics { contentDescription = if (playing) "Pause" else "Play" },
                Alignment.Center,
            ) { Icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play, Color(0xFF04121F), 22.dp) }
            Control("+10 s", Modifier.weight(1f)) { jump(at + 10_000) }
            Control("+1 m", Modifier.weight(1f)) { jump(at + 60_000) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text("Speed", color = Dim, fontSize = 12.sp)
            SPEEDS.forEach { (rate, label) ->
                val on = rate == speed
                Text(
                    label, color = if (on) Color(0xFF04121F) else Color.White, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) Color.White else Edge)
                        .clickable { if (playing) pace(rate) else speed = rate }.padding(vertical = 10.dp),
                )
            }
        }
        Control(
            if (saving) "Saving…" else "Save this moment as a photo",
            Modifier.fillMaxWidth().semantics { contentDescription = "Save this moment as a photo" },
        ) { if (!saving) photo() }
        Text("Pinch the picture to zoom, double tap to reset.", color = Dim, fontSize = 11.sp)
        if (marks.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            // A little before the mark, to see it happen.
            marks.forEach { ms -> Control("Mark ${Trips.clock(ms)}", Modifier) { jump(ms - 5_000) } }
        }
    }
}

/** Gives the player somewhere to draw, for as long as the view has it. */
private class Screen(private val video: MediaPlayer) : TextureView.SurfaceTextureListener {
    private var surface: Surface? = null

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(texture).also { runCatching { video.setSurface(it) } }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {}

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        runCatching { video.setSurface(null) } // the player may be gone already
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
}

/** The whole picture at that moment, at the video's own size, however far it is zoomed. */
private fun saveFrame(context: Context, uri: Uri, name: String, atMs: Long): Boolean {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(context, uri)
        val frame = reader.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        frame != null && Photos.save(context, frame, Photos.frameName(name, atMs))
    } catch (e: Exception) {
        Journal.note(context, "taking a photo from a video", e)
        false
    } finally {
        runCatching { reader.release() }
    }
}

@Composable
private fun Control(text: String, modifier: Modifier, click: () -> Unit) {
    Text(
        text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        maxLines = 1, modifier = modifier.card(10.dp).clickable(onClick = click).padding(horizontal = 6.dp, vertical = 12.dp),
    )
}
