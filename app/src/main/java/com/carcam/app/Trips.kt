package com.carcam.app

import android.content.Context
import java.io.File
import java.util.Locale

/** Where the car was [ms] into a video. */
data class TrackPoint(val ms: Long, val lat: Double, val lon: Double, val speed: Float)

object Trips {
    /** Kept around a marked moment when it is offered for trimming. */
    private const val BEFORE_MS = 30_000L
    private const val AFTER_MS = 15_000L

    fun line(p: TrackPoint) = "%d,%.6f,%.6f,%.1f".format(Locale.US, p.ms, p.lat, p.lon, p.speed)

    /** A line cut short by the phone dying is passed over. */
    fun parse(lines: List<String>): List<TrackPoint> = lines.mapNotNull { line ->
        runCatching {
            val p = line.split(',')
            require(p.size == 4)
            TrackPoint(p[0].toLong(), p[1].toDouble(), p[2].toDouble(), p[3].toFloat())
        }.getOrNull()
    }

    fun around(markMs: Long, lengthMs: Long): LongRange =
        (markMs - BEFORE_MS).coerceAtLeast(0)..(markMs + AFTER_MS).coerceAtMost(lengthMs)

    /** The part of a trip within a piece cut out of its video, timed from the piece's start. */
    fun cut(points: List<TrackPoint>, from: Long, to: Long) =
        points.filter { it.ms in from..to }.map { it.copy(ms = it.ms - from) }

    fun cutMarks(marks: List<Long>, from: Long, to: Long) = marks.filter { it in from..to }.map { it - from }

    /** 75 000 ms as "1:15", an hour and more as "1:02:03". */
    fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(Locale.US, s / 3600, s / 60 % 60, s % 60)
        else "%d:%02d".format(Locale.US, s / 60, s % 60)
    }

    /**
     * When a video came to be. A recording says so in its name, which stays true after it has been
     * finished into a new file; a piece cut out of one was made when the phone says it was added.
     */
    fun savedAt(name: String, addedMs: Long): Long {
        if ("_cut_" in name) return addedMs
        return runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).apply { isLenient = false }.parse(name.take(19))!!.time
        }.getOrDefault(addedMs)
    }

    /** [name], numbered if taken: the phone's own way of numbering would put spaces in it. */
    fun unused(name: String, taken: Set<String>): String =
        if (name !in taken) name
        else generateSequence(2) { it + 1 }.map { name.removeSuffix(".mp4") + "_$it.mp4" }.first { it !in taken }

    /**
     * A video's name as the list shows it, on lines that fit: without ".mp4", and for a cut piece
     * with the part it was cut from on a line of its own.
     */
    fun shown(name: String): Pair<String, String?> {
        val bare = name.removeSuffix(".mp4")
        val cut = Regex("(.+)_cut_([0-9-]+)_([0-9-]+)(_[0-9]+)?").matchEntire(bare) ?: return bare to null
        val (base, from, to, again) = cut.destructured
        fun time(part: String) = part.replace('-', ':')
        return base to "Piece ${time(from)} to ${time(to)}" + if (again.isEmpty()) "" else " (${again.drop(1)})"
    }

    /** The name of a piece cut from [name]: still date and time, with no spaces. */
    fun cutName(name: String, from: Long, to: Long) =
        name.removeSuffix(".mp4") + "_cut_" + clock(from).replace(':', '-') + "_" + clock(to).replace(':', '-') + ".mp4"
}

/** What is kept beside each video: the road it covers, marked moments, and whether it is protected. */
class TripFiles(context: Context) {
    private val folder = File(context.filesDir, "trips").apply { mkdirs() }
    private val kept = context.getSharedPreferences("protected", Context.MODE_PRIVATE)

    private fun track(name: String) = File(folder, "$name.track")
    private fun marked(name: String) = File(folder, "$name.marks")

    /** Written as the drive goes, so that it survives whatever the video survives. */
    fun add(name: String, point: TrackPoint) = add(name, listOf(point))

    fun add(name: String, points: List<TrackPoint>) {
        if (points.isEmpty()) return
        runCatching { track(name).appendText(points.joinToString("") { Trips.line(it) + "\n" }) }
    }

    fun points(name: String) = runCatching { Trips.parse(track(name).readLines()) }.getOrDefault(emptyList())

    fun mark(name: String, ms: Long) {
        runCatching { marked(name).appendText("$ms\n") }
    }

    fun marks(name: String): List<Long> =
        runCatching { marked(name).readLines().mapNotNull { it.toLongOrNull() } }.getOrDefault(emptyList())

    /** A protected video cannot be deleted in the app. */
    fun isProtected(name: String) = kept.getBoolean(name, false)

    fun protect(name: String, on: Boolean) {
        kept.edit().apply { if (on) putBoolean(name, true) else remove(name) }.apply()
    }

    fun forget(name: String) {
        track(name).delete()
        marked(name).delete()
        protect(name, false)
    }
}
