package com.carcam.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "Fri 4 Dec 2026", the day a video was saved. */
private fun day(savedAt: Long): String = SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()).format(Date(savedAt))

private fun count(n: Int) = if (n == 1) "1 video" else "$n videos"

/** The list of videos, and the page of the one picked from it. */
@Composable
fun Recordings(running: RecorderService, units: Units, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val trips = remember { TripFiles(context) }
    var list by remember { mutableStateOf<List<SavedRecording>?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var changes by remember { mutableIntStateOf(0) }
    var order by remember { mutableStateOf(ListOrder()) }
    var selecting by remember { mutableStateOf(false) }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    var confirming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // Kept while a video's own page is open, and started at the top again for a new order.
    val scroll = key(order) { rememberLazyListState() }
    LaunchedEffect(changes) {
        // Read again while open: clips appear, get saved and change size behind this screen.
        while (true) {
            list = withContext(Dispatchers.IO) { RecordingFiles.list(context) }
            delay(2000)
        }
    }
    val state by running.state.collectAsState()
    /** The one video the cam is writing to now; there is never more than one. */
    val live = state.fileName.takeIf { state.recording }
    val item = list?.firstOrNull { it.name == picked }
    if (item != null) {
        Detail(running, item, trips, units, item.name == live, { changes++ }) { picked = null }
        return
    }
    fun stop() {
        selecting = false
        ticked = emptySet()
    }
    if (selecting) BackHandler { stop() }
    val found = list?.let { all -> order.arrange(all, { it.savedAt }, { it.bytes }) }
    /** The one being recorded and protected ones cannot be ticked. */
    fun free(video: SavedRecording) = video.name != live && !trips.isProtected(video.name)
    fun names(videos: List<SavedRecording>) = videos.filter(::free).map { it.name }
    val chosen = found.orEmpty().filter { it.name in ticked && free(it) }

    fun deleteChosen() {
        val doomed = chosen
        deleting = true
        problem = null
        scope.launch {
            val left = withContext(Dispatchers.IO) {
                doomed.count { video ->
                    val gone = runCatching { context.contentResolver.delete(video.uri, null, null) > 0 }.getOrDefault(false)
                    if (gone) trips.forget(video.name)
                    !gone
                }
            }
            deleting = false
            stop()
            changes++
            if (left > 0) problem = "${count(left)} would not delete here. Use your gallery app for those."
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), Arrangement.spacedBy(8.dp)) {
        Header("Recordings", back)
        if (found == null) return@Column
        if (Space.full(false, RecordingFiles.freeBytes())) Notice(NO_SPACE, Amber)
        problem?.let { Notice(it, Amber) }
        Text("${size(found.sumOf { it.bytes })} used · ${size(RecordingFiles.freeBytes())} free", color = Dim, fontSize = 12.sp)
        if (found.isEmpty()) Text(
            "Plug in the cam to make your first recording.", color = Dim,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp),
        )
        else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            SortBy.entries.forEach { by ->
                val on = by == order.by
                val arrow = if (!on) "" else if (order.ascending) "  ↑" else "  ↓"
                Chip(by.label + arrow, on) { order = order.tapped(by) }
            }
            Spacer(Modifier.weight(1f))
            if (selecting) {
                Chip("All") { ticked = Ticks.toggle(ticked, names(found)) }
                Chip("Cancel") { stop() }
            } else Chip("Select") { selecting = true; problem = null }
        }
        LazyColumn(Modifier.weight(1f), scroll, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            fun rows(videos: List<SavedRecording>) = items(videos, key = { it.uri.toString() }) { video ->
                RecordingRow(
                    video, trips, units, video.name == live,
                    tick = if (selecting) video.name in ticked && free(video) else null,
                    tickable = free(video),
                    held = {
                        selecting = true
                        if (free(video)) ticked = ticked + video.name
                    },
                ) {
                    if (!selecting) picked = video.name
                    else if (free(video)) ticked = Ticks.toggle(ticked, listOf(video.name))
                }
            }
            if (order.by == SortBy.SIZE) rows(found)
            else found.groupBy { day(it.savedAt) }.forEach { (day, videos) ->
                item(key = day) {
                    Text(
                        "$day  ·  ${size(videos.sumOf { it.bytes })}", color = Dim, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                    )
                }
                rows(videos)
            }
        }
        if (selecting) Action(
            if (deleting) "Deleting…"
            else if (chosen.isEmpty()) "Tick the videos to delete"
            else "Delete ${count(chosen.size)} · ${size(chosen.sumOf { it.bytes })}",
            chosen.isNotEmpty() && !deleting, Red,
        ) { confirming = true }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Delete ${count(chosen.size)}?") },
        text = {
            val first = chosen.minOfOrNull { it.savedAt } ?: 0
            val last = chosen.maxOfOrNull { it.savedAt } ?: 0
            val days = if (day(first) == day(last)) day(first) else "${day(first)} to ${day(last)}"
            Text("${size(chosen.sumOf { it.bytes })}, from $days.\nThey cannot be brought back.")
        },
        confirmButton = {
            TextButton(onClick = { confirming = false; deleteChosen() }) { Text("Delete", color = Red) }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep") } },
    )
}

@Composable
private fun Chip(text: String, on: Boolean = false, click: () -> Unit) {
    Text(
        text, color = if (on) Color(0xFF04121F) else Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Color.White else Edge)
            .clickable(onClick = click).padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

/** A box that shows a tick; the row around it takes the touch. */
@Composable
private fun Tick(on: Boolean, enabled: Boolean) {
    Checkbox(on, null, enabled = enabled)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordingRow(
    item: SavedRecording, trips: TripFiles, units: Units, live: Boolean,
    /** Whether it is ticked, or null when videos are not being selected. */
    tick: Boolean?, tickable: Boolean, held: () -> Unit, open: () -> Unit,
) {
    val context = LocalContext.current
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.uri) { picture = withContext(Dispatchers.IO) { RecordingFiles.thumbnail(context, item.uri) } }
    Row(
        Modifier.fillMaxWidth().card().combinedClickable(onLongClick = held, onClick = open).padding(10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (tick != null) Tick(tick, tickable)
        Box(Modifier.size(104.dp, 60.dp).clip(RoundedCornerShape(10.dp)).background(Edge), Alignment.Center) {
            picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            Box(Modifier.size(26.dp).clip(CircleShape).background(Shade), Alignment.Center) { Icon(R.drawable.ic_play, size = 14.dp) }
        }
        Column {
            val (title, piece) = Trips.shown(item.name)
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (piece != null) Text(piece, color = Accent, fontSize = 12.sp)
            Text(details(item, units, live), color = if (live) Red else Dim, fontSize = 12.sp)
            val marks = trips.marks(item.name).size
            val tags = listOfNotNull(
                "Protected".takeIf { trips.isProtected(item.name) },
                (if (marks == 1) "1 mark" else "$marks marks").takeIf { marks > 0 },
            )
            if (tags.isNotEmpty()) Text(tags.joinToString(" · "), color = Amber, fontSize = 12.sp)
        }
    }
}

private fun details(item: SavedRecording, units: Units, live: Boolean) =
    if (live) "Recording now"
    else if (item.seconds == null) "Not saved yet · ${size(item.bytes)}"
    else listOfNotNull(length(item.seconds), item.info?.let { units.distance(it.drive.meters) }, size(item.bytes))
        .joinToString(" · ")

private enum class Part { OVERVIEW, PLAY, TRIM, MAP }

@Composable
private fun Detail(
    running: RecorderService, item: SavedRecording, trips: TripFiles, units: Units, busy: Boolean,
    changed: () -> Unit, close: () -> Unit,
) {
    val context = LocalContext.current
    var part by remember { mutableStateOf(Part.OVERVIEW) }
    var kept by remember(item.name) { mutableStateOf(trips.isProtected(item.name)) }
    var confirming by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val marks = remember(item.name, item.seconds) { trips.marks(item.name) }
    val points = remember(item.name, item.seconds) { trips.points(item.name) }
    /** The marked moment the trim page was opened from. */
    var from by remember { mutableStateOf<Long?>(null) }
    val up = { if (part == Part.OVERVIEW) close() else part = Part.OVERVIEW }
    BackHandler(onBack = up)
    val ready = item.seconds != null && !busy

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), Arrangement.spacedBy(8.dp)) {
        Header(
            when (part) {
                Part.OVERVIEW -> "Video"
                Part.PLAY -> "Playing"
                Part.TRIM -> "Trim and share"
                Part.MAP -> "Trip"
            },
            up,
        )
        Text(item.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(details(item, units, busy), color = Dim, fontSize = 12.sp)
        when (part) {
            Part.MAP -> TripMap(points, marks, Modifier.fillMaxWidth().weight(1f).card(14.dp))
            Part.TRIM -> Trim(item, trips, from, changed)
            Part.PLAY -> {
                // The screen stays bright while a video is being watched.
                DisposableEffect(Unit) {
                    running.watching.value = true
                    onDispose { running.watching.value = false }
                }
                Player(item.uri, marks, Modifier.fillMaxWidth())
            }
            Part.OVERVIEW -> Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Still(item.uri, 0, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clickable(enabled = ready) { part = Part.PLAY })
                item.info?.let {
                    Text("Top speed ${units.speed(it.drive.topSpeed)} ${units.speedName}", color = Dim, fontSize = 12.sp)
                }
                if (item.seconds == null && !busy) {
                    Notice("This video was cut off before it could be finished, so it can't be skipped through yet.", Amber)
                    Action("Finish saving it now") { running.finishNow(item) }
                }
                Action("Play", ready) { part = Part.PLAY }
                Action("Open in another app", ready) { play(context, item.uri) }
                Action("Share the whole video", ready) { share(context, item.uri) }
                Action("Trim and share", ready) { from = null; part = Part.TRIM }
                Action(if (points.isEmpty()) "No trip recorded for this video" else "Show the trip on a map", points.isNotEmpty()) {
                    part = Part.MAP
                }
                if (marks.isNotEmpty()) {
                    Text("Marked moments", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
                    marks.forEach { ms -> Action("At ${Trips.clock(ms)}: trim around it", ready) { from = ms; part = Part.TRIM } }
                }
                Action(if (kept) "Remove protection" else "Protect from deleting") {
                    kept = !kept
                    trips.protect(item.name, kept)
                }
                Action(if (kept) "Protected: remove protection to delete" else "Delete", !busy && !kept, Red) { confirming = true }
                problem?.let { Notice(it, Amber) }
                Text("Shared videos show the time, place and speed written on them.", color = Dim, fontSize = 11.sp)
            }
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Delete this video?") },
        text = { Text("${item.name}\nIt cannot be brought back.") },
        confirmButton = {
            TextButton(onClick = {
                confirming = false
                val gone = runCatching { context.contentResolver.delete(item.uri, null, null) > 0 }.getOrDefault(false)
                if (gone) {
                    trips.forget(item.name)
                    changed()
                    close()
                } else problem = "The phone would not delete it here. Delete it in your gallery app."
            }) { Text("Delete", color = Red) }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Keep") } },
    )
}

/** Picks a piece of a video and saves it as a video of its own, leaving the original alone. */
@Composable
private fun Trim(item: SavedRecording, trips: TripFiles, mark: Long?, changed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val total = ((item.seconds ?: 0) * 1000).coerceAtLeast(1000)
    val first = remember(mark) { if (mark == null) 0..total.coerceAtMost(60_000) else Trips.around(mark, total) }
    var from by remember(mark) { mutableLongStateOf(first.first) }
    var to by remember(mark) { mutableLongStateOf(first.last) }
    var saving by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<Uri?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun choose(start: Long, end: Long) {
        from = start.coerceIn(0, total - 1000)
        to = end.coerceIn((from + 1000).coerceAtMost(total), total)
        made = null
        problem = null
    }

    fun save() {
        val start = from
        val end = to
        val wanted = Trips.cutName(item.name, start, end)
        // Room for the piece, judged from its share of the whole, and the usual spare.
        if (RecordingFiles.freeBytes() < item.bytes * (end - start) / total + LOW_SPACE_BYTES) {
            problem = NO_SPACE
            return
        }
        saving = true
        problem = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val name = Trips.unused(wanted, RecordingFiles.list(context).map { it.name }.toSet())
                Finisher.trim(context, item.uri, name, start, end)?.also {
                    trips.forget(name)
                    trips.add(name, Trips.cut(trips.points(item.name), start, end))
                    Trips.cutMarks(trips.marks(item.name), start, end).forEach { ms -> trips.mark(name, ms) }
                }
            }
            saving = false
            made = result
            if (result == null) problem = "That piece could not be saved." else changed()
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Start" to from, "End" to to).forEach { (label, at) ->
                Column(Modifier.weight(1f)) {
                    Still(item.uri, at, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    Text("$label ${Trips.clock(at)}", color = Color.White, fontSize = 13.sp)
                }
            }
        }
        RangeSlider(
            value = from.toFloat()..to.toFloat(),
            onValueChange = { choose(it.start.toLong(), it.endInclusive.toLong()) },
            valueRange = 0f..total.toFloat(),
            enabled = !saving,
        )
        // The slider is too coarse for long drives, so each end can also be moved in steps.
        listOf(true, false).forEach { start ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (start) "Start" else "End", color = Dim, fontSize = 12.sp, modifier = Modifier.width(40.dp))
                listOf(-60 to "−1 m", -5 to "−5 s", 5 to "+5 s", 60 to "+1 m").forEach { (seconds, label) ->
                    Text(
                        label, color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).card(10.dp).clickable(enabled = !saving) {
                            if (start) choose(from + seconds * 1000L, to) else choose(from, to + seconds * 1000L)
                        }.padding(vertical = 10.dp),
                    )
                }
            }
        }
        Text("Piece: ${Trips.clock(to - from)}. The original stays as it is.", color = Dim, fontSize = 12.sp)
        val done = made
        if (done == null) Action(if (saving) "Saving…" else "Save this piece", !saving) { save() }
        else {
            Text("Saved to Recordings.", color = Green, fontSize = 13.sp)
            Action("Share it") { share(context, done) }
            Action("Play it") { play(context, done) }
        }
        problem?.let { Notice(it, Amber) }
    }
}

@Composable
private fun Action(text: String, enabled: Boolean = true, color: Color = Color.White, click: () -> Unit) {
    Text(
        text, color = if (enabled) color else Dim, fontSize = 14.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().card(12.dp).clickable(enabled = enabled, onClick = click).padding(vertical = 13.dp),
    )
}

/** The picture at one moment of a video. */
@Composable
private fun Still(uri: Uri, ms: Long, modifier: Modifier) {
    val context = LocalContext.current
    var picture by remember(uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri, ms) {
        delay(200) // not for every step while a slider moves
        picture = withContext(Dispatchers.IO) { frame(context, uri, ms) } ?: picture
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Edge)) {
        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

private fun frame(context: Context, uri: Uri, ms: Long): Bitmap? {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(context, uri)
        reader.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 640, 360)
    } catch (e: Exception) {
        null
    } finally {
        reader.release()
    }
}

private fun play(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(intent) }
}

private fun share(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri(null, uri)
    runCatching { context.startActivity(Intent.createChooser(intent, "Share video")) }
}
