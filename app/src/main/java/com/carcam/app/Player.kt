package com.carcam.app

import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.VideoView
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
 * through a video does not depend on which player the phone happens to open.
 */
@Composable
fun Player(uri: Uri, marks: List<Long>, modifier: Modifier) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    var media by remember(uri) { mutableStateOf<MediaPlayer?>(null) }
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

    LaunchedEffect(media) {
        while (media != null) {
            if (playing) view?.let { at = it.currentPosition.toLong() }
            delay(200)
        }
    }
    DisposableEffect(uri) { onDispose { view?.stopPlayback() } }

    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black), Alignment.Center) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    val video = VideoView(context)
                    video.setOnPreparedListener {
                        media = it
                        length = it.duration.toLong().coerceAtLeast(0)
                        video.start()
                    }
                    video.setOnCompletionListener { playing = false }
                    video.setOnErrorListener { _, _, _ -> failed = true; true }
                    video.setVideoURI(uri)
                    view = video
                    FrameLayout(context).apply {
                        addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                    }
                },
            )
            if (failed) Text("This video would not play here.", color = Color.White, fontSize = 14.sp)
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
                        val video = view ?: return@clickable
                        if (playing) video.pause() else {
                            if (at >= length - 300) jump(0)
                            video.start()
                            pace(speed)
                        }
                        playing = !playing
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
        if (marks.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            // A little before the mark, to see it happen.
            marks.forEach { ms -> Control("Mark ${Trips.clock(ms)}", Modifier) { jump(ms - 5_000) } }
        }
    }
}

@Composable
private fun Control(text: String, modifier: Modifier, click: () -> Unit) {
    Text(
        text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        maxLines = 1, modifier = modifier.card(10.dp).clickable(onClick = click).padding(horizontal = 6.dp, vertical = 12.dp),
    )
}
