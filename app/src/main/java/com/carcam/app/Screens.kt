package com.carcam.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The colours: deep navy, with brighter ones to tell things apart at a glance.
val Background = Color(0xFF0E1530)
/** For lettering and small marks on the navy. */
val Accent = Color(0xFF93ABFF)
/** For filled buttons, with white lettering. */
internal val Primary = Color(0xFF4C6FFF)
internal val CardColor = Color(0xFF1B2550)
internal val Edge = Color(0xFF2E3C78)
internal val Dim = Color(0xFFAEB9E6)
internal val HomeColor = Color(0xFF0C8A60)
internal val WorkColor = Color(0xFFC25E05)
internal val Orange = Color(0xFFFF9F5A)
internal val Violet = Color(0xFFC4A8FF)
internal val Green = Color(0xFF4ADE80)
internal val Amber = Color(0xFFFBBF4B)
internal val Red = Color(0xFFFF4D43)
internal val Shade = Color(0xB30E1530)
internal val Hairline = Color(0x33FFFFFF)

internal fun Modifier.card(radius: Dp = 16.dp) =
    clip(RoundedCornerShape(radius)).background(CardColor).border(1.dp, Edge, RoundedCornerShape(radius))

@Composable
internal fun Icon(id: Int, color: Color = Color.White, size: Dp = 18.dp) =
    Image(painterResource(id), null, Modifier.size(size), colorFilter = ColorFilter.tint(color))

data class Phone(val battery: BatteryInfo, val inSplit: Boolean, val floating: Boolean = false)

class Actions(
    val mic: (Boolean) -> Unit,
    val camMic: (Boolean) -> Unit,
    val allowLocation: () -> Unit,
    val locationAllowed: Boolean,
)

private enum class Page { DRIVE, RECORDINGS, SETTINGS }

@Composable
fun CarCamScreen(running: RecorderService, phone: Phone, actions: Actions) {
    var page by remember { mutableStateOf(Page.DRIVE) }
    val back = { page = Page.DRIVE }
    if (page != Page.DRIVE) BackHandler(onBack = back)
    val settings by running.settings.collectAsState()
    val units = remember(settings.speedUnit) { settings.units(Locale.getDefault().country) }
    // The small floating window only ever shows the picture.
    when (if (phone.floating) Page.DRIVE else page) {
        Page.DRIVE -> Driving(running, phone, actions, units, { page = Page.RECORDINGS }) { page = Page.SETTINGS }
        Page.RECORDINGS -> Recordings(running, units, back)
        Page.SETTINGS -> SettingsScreen(running, actions, back)
    }
}

/**
 * The screen has three shapes, chosen by the height available: full (picture, speed, map,
 * figures), half a split screen (picture, speed, figures), and a small strip (picture only,
 * with speed on it). The picture stays the same view throughout, so resizing never blinks.
 */
@Composable
private fun Driving(
    running: RecorderService, phone: Phone, actions: Actions, units: Units,
    openList: () -> Unit, openSettings: () -> Unit,
) {
    val state by running.state.collectAsState()
    val drive by running.drive.collectAsState()
    val nav by running.navigator.state.collectAsState()
    var searching by remember { mutableStateOf(false) }
    /** Set while asking whether to start (true) or stop (false) recording. */
    var asking by remember { mutableStateOf<Boolean?>(null) }
    if (searching) BackHandler { searching = false } else LeaveOnSecondBack(state)
    val go = { place: Place -> searching = false; running.navigate(place) }
    val context = LocalContext.current
    val refresh: () -> Unit = {
        if (!actions.locationAllowed) actions.allowLocation()
        else if (!running.refreshLocation()) {
            // Location is off in the phone itself; only the user can switch it on.
            context.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }
    var now by remember { mutableStateOf(Date()) }
    var free by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            free = RecordingFiles.freeBytes()
            delay(1000)
        }
    }
    asking?.let { start ->
        if (start == state.recording || start && state.camera == null) asking = null
        else AskRecording(start, { asking = null; if (start) running.record() else running.stopRecording() }) { asking = null }
    }
    // The keyboard covers the lower part instead of squashing the whole screen.
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
        val mode = state.camera
        val ratio = if (mode != null) mode.width.toFloat() / mode.height else 16f / 9f
        val floating = phone.floating
        val small = floating || maxHeight < 360.dp && !searching
        val full = !phone.inSplit && maxHeight >= 620.dp
        val videoHeight = if (floating) maxHeight else if (searching) minOf(maxWidth / ratio, maxHeight * 0.28f) else if (small) maxHeight else minOf(maxWidth / ratio, maxHeight * 0.58f, maxHeight - 168.dp)
        val pictureWidth = minOf(maxWidth, videoHeight * ratio)
        val pictureHeight = minOf(videoHeight, maxWidth / ratio)
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(videoHeight).background(Color.Black), Alignment.Center) {
                Preview(running, Modifier.size(pictureWidth, pictureHeight))
                if (floating) {
                    if (state.recording) Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                        Dot(if (state.seconds % 2 == 0L) Red else Red.copy(alpha = .25f))
                    }
                    Text(
                        "${speedText(drive, units)} ${units.speedName}", color = Color.White, fontSize = 11.sp,
                        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                            .clip(RoundedCornerShape(6.dp)).background(Shade).padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                } else {
                    if (mode == null && !state.noSpace) NoPicture(state, units, small)
                    val warning = if (state.noSpace) NO_SPACE
                    else if (state.hot) "The phone is very hot, so the screen is dimmed." else null
                    warning?.let { Box(Modifier.padding(horizontal = 24.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xE6000000))) { Notice(it, Amber) } }
                    if (small && nav.active) TurnBanner(nav, units, Modifier.align(Alignment.TopCenter).padding(top = 52.dp, start = 8.dp, end = 8.dp))
                    if (!small && !full && !searching && !nav.active) NavigateButton(Modifier.align(Alignment.BottomStart)) { searching = true }
                    if (state.recording) RecordBadge(state, Modifier.align(Alignment.TopStart)) { asking = false }
                    else if (mode != null) SmallPill(Modifier.align(Alignment.TopStart).semantics { contentDescription = "Record" }, { asking = true }) {
                        Dot(Red)
                        Text("Record", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    if (!small) Row(Modifier.align(Alignment.TopEnd)) {
                        CircleButton(R.drawable.ic_list, "Recordings", openList)
                        CircleButton(R.drawable.ic_settings, "Settings", openSettings)
                    }
                    if (small) Pill(Modifier.align(Alignment.BottomStart)) {
                        Text(speedText(drive, units), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                        Text("${units.speedName} · ${percent(phone.battery)}", color = Color.White, fontSize = 12.sp)
                    }
                    Row(Modifier.align(Alignment.BottomEnd), verticalAlignment = Alignment.CenterVertically) {
                        if (mode != null) PictureButton(R.drawable.ic_camera, "Take a photo", tapped = running::takePhoto)
                        SoundButton(state.micOn, actions.mic, Modifier)
                    }
                }
            }
            if (searching && !floating) {
                SearchPanel(drive.fix, units, go, { searching = false }, Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp))
            } else if (!small) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
                    Arrangement.spacedBy(8.dp),
                ) {
                    val message = state.message
                        ?: if (state.camMicMissing) "No cam microphone found, so sound is from the phone." else null
                    message?.let { Notice(it, Amber) }
                    if (!actions.locationAllowed) {
                        Button(onClick = actions.allowLocation, modifier = Modifier.fillMaxWidth()) {
                            Text("Allow location for speed and map")
                        }
                    }
                    val end = running::endNavigation
                    val voice = running::setNavVoice
                    when {
                        nav.active && full -> {
                            TurnBanner(nav, units, Modifier.fillMaxWidth())
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                MapPanel(drive, nav, Modifier.fillMaxSize().card(20.dp))
                                SpeedChip(drive, units, Modifier.align(Alignment.BottomStart))
                            }
                            TripBar(nav, units, voice, end, Modifier.fillMaxWidth())
                        }
                        nav.active -> {
                            TurnBanner(nav, units, Modifier.fillMaxWidth())
                            TripBar(nav, units, voice, end, Modifier.fillMaxWidth())
                            MapPanel(drive, nav, Modifier.fillMaxWidth().weight(1f).card(14.dp))
                        }
                        full -> FullPanel(state, drive, nav, phone, units, now, free, { searching = true }, refresh)
                        else -> SplitPanel(drive, phone, units, free, refresh)
                    }
                }
            }
        }
    }
}

/** Which way the car is heading, in words. */
@Composable
private fun Compass(heading: Float) {
    Text(
        DriveStats.compass(heading), color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Accent.copy(alpha = .14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.FullPanel(
    state: CamState, drive: DriveState, nav: NavState, phone: Phone, units: Units, now: Date, free: Long,
    navigate: () -> Unit, refresh: () -> Unit,
) {
    val time = remember(now.time / 60_000) { clockFormat(TIME).format(now) }
    val date = remember(now.time / 60_000) { SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now) }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).card(20.dp).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(speedText(drive, units), color = Color.White, fontSize = 62.sp, fontWeight = FontWeight.SemiBold, lineHeight = 64.sp)
            Text(units.speedName.uppercase(), color = Dim, fontSize = 11.sp, letterSpacing = 2.sp)
        }
        Box(Modifier.padding(horizontal = 12.dp).width(1.dp).fillMaxHeight().background(Edge))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            // What does not fit beside its neighbour goes below it: nothing here is ever cut short.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(time, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterVertically))
                Text(date, color = Dim, fontSize = 13.sp, modifier = Modifier.align(Alignment.CenterVertically))
            }
            Text(
                drive.place ?: if (drive.fix == null) "Searching for GPS" else "Unnamed road",
                color = Color.White, fontSize = 17.sp, lineHeight = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            val locked = drive.live && drive.fix?.approximate == false
            val fix = drive.fix
            if (locked && fix != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("%.5f, %.5f".format(Locale.US, fix.lat, fix.lon), color = Dim, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterVertically))
                drive.heading?.let { Compass(it) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(satelliteText(drive), color = Amber, fontSize = 12.sp, lineHeight = 15.sp, modifier = Modifier.weight(1f))
                    RefreshButton(drive.refreshing, refresh)
                }
                drive.heading?.let { Compass(it) }
            }
        }
    }
    Box(Modifier.fillMaxWidth().weight(1f)) {
        MapPanel(drive, nav, Modifier.fillMaxSize().card(20.dp))
        NavigateButton(Modifier.align(Alignment.BottomStart), navigate)
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        val battery = phone.battery
        Tile(R.drawable.ic_battery, Green, "Battery", percent(battery), powerColor(battery), battery.note, battery.percent / 100f)
        Tile(R.drawable.ic_temp, Orange, "Temp", battery.temperature(units.miles), heatColor(battery), battery.heat.note)
        Tile(R.drawable.ic_route, Accent, "Distance", units.distance(drive.summary.meters), note = "This video")
        val space = remember(free) { RecordingFiles.totalBytes() }
        Tile(
            R.drawable.ic_storage, Violet, "Storage", "%.0f GB".format(free / 1e9), if (state.noSpace) Red else Color.White,
            if (state.noSpace) "No space" else "Free", if (space > 0) free.toFloat() / space else null,
        )
    }
}

@Composable
private fun SplitPanel(drive: DriveState, phone: Phone, units: Units, free: Long, refresh: () -> Unit) {
    val battery = phone.battery
    val locked = drive.live && drive.fix?.approximate == false
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.weight(1.2f).fillMaxHeight().card().padding(6.dp),
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            Text(speedText(drive, units), color = Color.White, fontSize = 48.sp, fontWeight = FontWeight.SemiBold, lineHeight = 50.sp)
            Text(units.speedName + (drive.heading?.let { " · " + DriveStats.compass(it) } ?: ""), color = Dim, fontSize = 12.sp)
            Text(
                if (locked) drive.place.orEmpty() else "No GPS lock · ${drive.signal?.label ?: "${drive.satellitesUsed}/${drive.satellitesHeard}"}",
                color = if (locked) Dim else Amber, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!locked) RefreshButton(drive.refreshing, refresh)
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            SmallTile("Battery", percent(battery), powerColor(battery), battery.note)
            SmallTile("Distance", units.distance(drive.summary.meters))
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            SmallTile("Temp", battery.temperature(units.miles), heatColor(battery), battery.heat.note)
            SmallTile("Free", "%.0f GB".format(free / 1e9))
        }
    }
}

/** The speed, over the map while guiding. */
@Composable
private fun SpeedChip(drive: DriveState, units: Units, modifier: Modifier) {
    Row(
        modifier.padding(8.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xCC000000)).padding(horizontal = 12.dp, vertical = 4.dp),
        Arrangement.spacedBy(5.dp), Alignment.Bottom,
    ) {
        Text(speedText(drive, units), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
        Text(units.speedName, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
    }
}

private fun percent(battery: BatteryInfo) = if (battery.percent < 0) "—" else "${battery.percent}%"

private fun powerColor(battery: BatteryInfo) = if (battery.powered) Green else Amber

private fun heatColor(battery: BatteryInfo) = when (battery.heat) {
    BatteryInfo.Heat.NORMAL -> Color.White
    BatteryInfo.Heat.WARM -> Amber
    BatteryInfo.Heat.HOT -> Red
}

private fun speedText(drive: DriveState, units: Units) = Stamp.speed(drive, units)

@Composable
private fun RefreshButton(busy: Boolean, refresh: () -> Unit) {
    Text(
        if (busy) "Refreshing…" else "↻ Refresh", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Accent.copy(alpha = .14f))
            .clickable(enabled = !busy, onClick = refresh).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

private fun satelliteText(drive: DriveState) =
    "No GPS lock · ${drive.satellitesUsed} of ${drive.satellitesHeard} satellites" + drive.signal?.let { " · ${it.label}" }.orEmpty()

@Composable
private fun RowScope.Tile(
    icon: Int, tint: Color, label: String, value: String, color: Color = Color.White, note: String? = null, level: Float? = null,
) {
    Column(Modifier.weight(1f).fillMaxHeight().card().background(tint.copy(alpha = .13f)).padding(9.dp), Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(icon, tint, 11.dp)
            Text(label, color = Dim, fontSize = 10.sp, letterSpacing = 0.sp, maxLines = 1, softWrap = false)
        }
        Text(value, color = color, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (level != null) Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Edge)) {
            Box(Modifier.fillMaxWidth(level.coerceIn(0f, 1f)).fillMaxHeight().background(color))
        }
        if (note != null) Text(note, color = Dim, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2)
    }
}

@Composable
private fun SmallTile(label: String, value: String, color: Color = Color.White, note: String? = null) {
    Column(Modifier.fillMaxWidth().card(12.dp).padding(horizontal = 9.dp, vertical = 5.dp)) {
        Text(label, color = Dim, fontSize = 11.sp, maxLines = 1)
        Text(value, color = color, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (note != null) Text(note, color = Dim, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NoPicture(state: CamState, units: Units, small: Boolean) {
    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val saved = state.saved
        when {
            state.reconnecting -> Text("Waiting for the cam to come back…", color = Color.White)
            saved != null -> {
                if (!small) Canvas(Modifier.size(44.dp)) {
                    drawCircle(Color(0xFF1F7A46))
                    val w = size.width
                    drawLine(Color.White, Offset(w * .28f, w * .52f), Offset(w * .44f, w * .67f), w * .09f, StrokeCap.Round)
                    drawLine(Color.White, Offset(w * .44f, w * .67f), Offset(w * .73f, w * .34f), w * .09f, StrokeCap.Round)
                }
                Text("Recording saved", color = Color.White, fontSize = 18.sp)
                Text(state.savedName.orEmpty(), color = Accent, fontSize = 13.sp)
                if (!small) {
                    Text(
                        "${length(saved.seconds)} · ${units.distance(saved.drive.meters)} · ${size(state.savedBytes)}",
                        color = Color.White, fontSize = 13.sp,
                    )
                    val average = if (saved.seconds > 0) (saved.drive.meters / saved.seconds).toFloat() else 0f
                    Text(
                        "Top ${units.speed(saved.drive.topSpeed)} · average ${units.speed(average)} ${units.speedName}",
                        color = Dim, fontSize = 13.sp,
                    )
                }
            }
            else -> Text("No video input", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Pill(modifier: Modifier, onClick: (() -> Unit)? = null, fill: Color = Shade, content: @Composable RowScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier.padding(8.dp).clip(shape).background(fill).border(1.dp, Hairline, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically, content,
    )
}

@Composable
private fun Dot(color: Color) = Box(Modifier.size(9.dp).clip(CircleShape).background(color))

/**
 * On the main screen one press of back only warns, so that a stray one in a moving car does not
 * lose the picture. A second puts the app behind the others, where it carries on recording.
 */
@Composable
private fun LeaveOnSecondBack(state: CamState) {
    val context = LocalContext.current
    var warnedAt by remember { mutableLongStateOf(0L) }
    val current by rememberUpdatedState(state)
    BackHandler {
        val now = android.os.SystemClock.elapsedRealtime()
        if (warnedAt != 0L && now - warnedAt < 2_000) {
            warnedAt = 0
            val activity = context as? android.app.Activity
            // While recording the picture stays on, in the small window.
            val shrunk = current.recording && runCatching {
                activity?.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().build())
            }.getOrNull() == true
            if (!shrunk) activity?.moveTaskToBack(true)
        } else {
            warnedAt = now
            android.widget.Toast.makeText(context, "Press back again to leave", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun AskRecording(start: Boolean, yes: () -> Unit, no: () -> Unit) {
    AlertDialog(
        onDismissRequest = no,
        title = { Text(if (start) "Start recording?" else "Stop recording?") },
        text = {
            Text(
                if (start) "A new video begins."
                else "The video so far is saved. Recording stays off until you tap Record, or plug the cam in again."
            )
        },
        confirmButton = { TextButton(onClick = yes) { Text(if (start) "Start" else "Stop", color = if (start) Accent else Red) } },
        dismissButton = { TextButton(onClick = no) { Text(if (start) "Not now" else "Keep recording") } },
    )
}

/**
 * A small see-through label over the picture. The space around it takes the touch too, so that
 * it is no harder to hit than a large button.
 */
@Composable
private fun SmallPill(modifier: Modifier, tapped: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val shape = RoundedCornerShape(15.dp)
    Box(modifier.clickable(onClick = tapped).padding(10.dp)) {
        Row(
            Modifier.height(30.dp).clip(shape).background(Shade).border(1.dp, Hairline, shape).padding(horizontal = 11.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically, content,
        )
    }
}

/** A round icon over the picture. */
@Composable
private fun CircleButton(icon: Int, description: String, tapped: () -> Unit) {
    Box(
        Modifier.size(50.dp).clip(CircleShape).clickable(onClick = tapped).semantics { contentDescription = description },
        Alignment.Center,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Shade).border(1.dp, Hairline, CircleShape), Alignment.Center) {
            Icon(icon, size = 17.dp)
        }
    }
}

/** Shows that recording is on. Tapping it asks before stopping, so a stray touch changes nothing. */
@Composable
private fun RecordBadge(state: CamState, modifier: Modifier, tapped: () -> Unit) {
    SmallPill(modifier.semantics { contentDescription = "Recording. Tap to stop" }, tapped) {
        // Blinks once a second; amber while waiting for the cam to come back.
        Dot(if (state.reconnecting) Amber else if (state.seconds % 2 == 0L) Red else Red.copy(alpha = .25f))
        Text(Trips.clock(state.seconds * 1000), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** Sound on or off. */
@Composable
private fun SoundButton(on: Boolean, set: (Boolean) -> Unit, modifier: Modifier) {
    PictureButton(
        if (on) R.drawable.ic_mic else R.drawable.ic_mic_off,
        if (on) "Audio on. Tap to turn off" else "Audio off. Tap to turn on",
        modifier, if (on) Color(0xFF15803D) else Shade,
    ) { set(!on) }
}

/** The round buttons along the bottom of the picture. */
@Composable
private fun PictureButton(
    icon: Int, description: String, modifier: Modifier = Modifier, fill: Color = Shade, tapped: () -> Unit,
) {
    Box(
        modifier.padding(horizontal = 4.dp, vertical = 8.dp).size(44.dp).clip(CircleShape).background(fill)
            .border(1.dp, Hairline, CircleShape)
            .clickable(onClick = tapped)
            .semantics { contentDescription = description },
        Alignment.Center,
    ) { Icon(icon, size = 22.dp) }
}

@Composable
internal fun Notice(text: String, color: Color) {
    Text(
        text, color = color, fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().card(12.dp).padding(10.dp),
    )
}

@Composable
private fun Preview(running: RecorderService, modifier: Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = running.showPreview(holder.surface)
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
                    override fun surfaceDestroyed(holder: SurfaceHolder) = running.hidePreview()
                })
            }
        },
    )
}

/** A page's title with the way back. */
@Composable
fun Header(title: String, back: () -> Unit) {
    Row(
        Modifier.padding(vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(42.dp).card(21.dp).clickable(onClick = back).semantics { contentDescription = "Back" },
            Alignment.Center,
        ) { Icon(R.drawable.ic_back, size = 22.dp) }
        Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
    }
}

internal fun length(seconds: Long) =
    if (seconds >= 3600) "${seconds / 3600} h ${seconds / 60 % 60} min"
    else if (seconds >= 60) "${seconds / 60} min ${seconds % 60} s"
    else "$seconds s"

internal fun size(bytes: Long) =
    if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "%.0f MB".format(bytes / 1e6)
