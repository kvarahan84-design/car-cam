package com.carcam.app

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Turns a recording, written as fragmented MP4 so that it survives anything, into an ordinary MP4
 * in place: nothing is copied or compressed again, so it takes a moment and next to no room,
 * however long the drive was.
 *
 * An index of every picture and sound sample is added at the end. Only then is the old header at
 * the front overwritten, in one small write, so that everything before the index counts as plain
 * data. Dying at any point leaves either the recording as it was or the finished video.
 */
object Mp4Sealer {
    enum class Result { SEALED, ALREADY_SEALED, NOTHING_RECORDED }

    private class Box(val type: String, val at: Long, val header: Int, val size: Long, val cut: Boolean = false) {
        val end get() = at + size
    }

    /** A box inside one that is held in memory. */
    private class Part(val type: String, val data: ByteBuffer)

    private class Ints {
        var values = IntArray(1024)
        var count = 0
        fun add(value: Int) {
            if (count == values.size) values = values.copyOf(count * 2)
            values[count++] = value
        }
    }

    private class Longs {
        var values = LongArray(256)
        var count = 0
        fun add(value: Long) {
            if (count == values.size) values = values.copyOf(count * 2)
            values[count++] = value
        }
    }

    private class Track(var duration: Int = 0, var size: Int = 0, var flags: Int = 0) {
        val durations = Ints()
        val sizes = Ints()
        val shifts = Ints()
        /** Numbers, from 1, of the samples that can be decoded on their own. */
        val keys = Ints()
        val chunkAt = Longs()
        val chunkLength = Ints()
        /** When the next sample is decoded, in the track's own units. */
        var time = 0L
        var total = 0L
    }

    private const val NOT_A_KEY = 0x10000

    fun seal(read: FileChannel, write: FileChannel): Result {
        val length = read.size()
        val top = ArrayList<Box>()
        var at = 0L
        while (at < length) {
            val box = box(read, at, length, top.lastOrNull()?.type == "moof") ?: break // cut off in a header
            top.add(box)
            at = box.end
        }
        val moov = top.firstOrNull { it.type == "moov" }
        if (moov == null) {
            return if (top.any { it.type == "mdat" }) Result.ALREADY_SEALED else Result.NOTHING_RECORDED
        }
        val head = parts(load(read, moov))
        val extends = head.firstOrNull { it.type == "mvex" } ?: return Result.ALREADY_SEALED
        val tracks = LinkedHashMap<Int, Track>()
        for (trex in parts(extends.data).filter { it.type == "trex" }) {
            val d = trex.data
            tracks[d.getInt(4)] = Track(d.getInt(12), d.getInt(16), d.getInt(20))
        }

        // Only whole fragments count: the header of one followed by all of its data.
        var end = moov.end
        var index = top.indexOf(moov) + 1
        while (index + 1 < top.size) {
            val fragment = top[index]
            val data = top[index + 1]
            if (fragment.type == "moof" && data.type == "mdat") {
                addFragment(load(read, fragment), fragment.at, data.end, tracks)
                end = data.end
                index += 2
            } else index++
        }
        if (tracks.values.none { it.sizes.count > 0 }) return Result.NOTHING_RECORDED

        // Data that was cut short is first given its real length, so that a second go, should this
        // one be interrupted, cannot mistake what is added after it for pictures.
        top.firstOrNull { it.cut && it.end == end }?.let { short ->
            val real = ByteBuffer.allocate(if (short.header == 16) 8 else 4)
            if (short.header == 16) real.putLong(short.size) else real.putInt(short.size.toInt())
            real.flip()
            put(write, real, short.at + if (short.header == 16) 8 else 0)
            write.force(true)
        }

        val index2 = movie(head, tracks)
        write.truncate(end)
        put(write, index2, end)
        write.force(true)
        // The old header becomes the start of one stretch of data that runs up to the new index.
        val cover = ByteBuffer.allocate(16).putInt(1).put("mdat".toByteArray(Charsets.US_ASCII)).putLong(end - moov.at)
        cover.flip()
        put(write, cover, moov.at)
        write.force(true)
        return Result.SEALED
    }

    /** [data] says that what follows should be a fragment's data, which is worth having in part. */
    private fun box(file: FileChannel, at: Long, length: Long, data: Boolean): Box? {
        if (length - at < 8) return null
        val start = ByteBuffer.allocate(16)
        fill(file, start, at, minOf(16L, length - at).toInt())
        var size = start.getInt(0).toLong() and 0xFFFFFFFFL
        var header = 8
        val type = String(start.array(), 4, 4, Charsets.US_ASCII)
        if (size == 1L) {
            if (length - at < 16) return null
            size = start.getLong(8)
            header = 16
        }
        if (size >= header && size <= length - at) return Box(type, at, header, size)
        // Its length was never written, or the file ends first.
        return if (data && type == "mdat" && (size == 0L || size > length - at)) Box(type, at, header, length - at, cut = true)
        else null
    }

    private fun fill(file: FileChannel, into: ByteBuffer, at: Long, count: Int) {
        into.limit(count)
        while (into.hasRemaining()) {
            if (file.read(into, at + into.position()) < 0) throw IOException("the video ended early")
        }
    }

    private fun put(file: FileChannel, data: ByteBuffer, at: Long) {
        var written = 0
        while (data.hasRemaining()) written += file.write(data, at + written)
    }

    /** What is inside a box. */
    private fun load(file: FileChannel, box: Box): ByteBuffer {
        val count = box.size - box.header
        check(count < 64L * 1024 * 1024) { "a ${box.type} header is too large" }
        val data = ByteBuffer.allocate(count.toInt())
        fill(file, data, box.at + box.header, count.toInt())
        data.flip()
        return data
    }

    private fun parts(data: ByteBuffer): List<Part> {
        val found = ArrayList<Part>()
        var at = 0
        while (at + 8 <= data.limit()) {
            val size = data.getInt(at)
            check(size >= 8 && size <= data.limit() - at) { "a damaged header" }
            val type = String(ByteArray(4) { data.get(at + 4 + it) }, Charsets.US_ASCII)
            val inside = data.duplicate()
            inside.position(at + 8)
            inside.limit(at + size)
            found.add(Part(type, inside.slice()))
            at += size
        }
        return found
    }

    private fun addFragment(fragment: ByteBuffer, fragmentAt: Long, dataEnd: Long, tracks: Map<Int, Track>) {
        var after = fragmentAt
        for (traf in parts(fragment).filter { it.type == "traf" }) {
            val inside = parts(traf.data)
            val header = inside.first { it.type == "tfhd" }.data.duplicate()
            val flags = header.int and 0xFFFFFF
            val track = tracks[header.int] ?: continue
            var base = after
            if (flags and 0x1 != 0) base = header.long else if (flags and 0x20000 != 0) base = fragmentAt
            if (flags and 0x2 != 0) header.int
            val duration = if (flags and 0x8 != 0) header.int else track.duration
            val size = if (flags and 0x10 != 0) header.int else track.size
            val sampleFlags = if (flags and 0x20 != 0) header.int else track.flags
            inside.firstOrNull { it.type == "tfdt" }?.data?.let {
                val time = if (it.get(0).toInt() == 1) it.getLong(4) else it.getInt(4).toLong() and 0xFFFFFFFFL
                // Time that passed with nothing recorded lengthens the sample before it.
                val gap = time - track.time
                val last = track.durations.count - 1
                if (last >= 0 && track.durations.values[last] + gap in 0..Int.MAX_VALUE.toLong()) {
                    track.durations.values[last] += gap.toInt()
                    track.total += gap
                    track.time = time
                } else if (last < 0) track.time = time
            }
            var next = base
            for (run in inside.filter { it.type == "trun" }) {
                val d = run.data.duplicate()
                val has = d.int and 0xFFFFFF
                val count = d.int
                if (has and 0x1 != 0) next = base + d.int
                val first = if (has and 0x4 != 0) d.int else null
                if (count == 0) continue
                val chunk = next
                var kept = 0
                for (i in 0 until count) {
                    val lasts = if (has and 0x100 != 0) d.int else duration
                    val bytes = if (has and 0x200 != 0) d.int else size
                    val own = if (has and 0x400 != 0) d.int else if (i == 0 && first != null) first else sampleFlags
                    val shift = if (has and 0x800 != 0) d.int else 0
                    if (next + bytes > dataEnd) break // cut off before this one was written
                    kept++
                    track.durations.add(lasts)
                    track.sizes.add(bytes)
                    track.shifts.add(shift)
                    if (own and NOT_A_KEY == 0) track.keys.add(track.sizes.count)
                    track.time += lasts
                    track.total += lasts
                    next += bytes
                }
                if (kept > 0) {
                    track.chunkAt.add(chunk)
                    track.chunkLength.add(kept)
                }
            }
            after = next
        }
    }

    private fun make(type: String, fill: DataOutputStream.() -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply(fill).flush()
        val inside = bytes.toByteArray()
        return ByteBuffer.allocate(inside.size + 8).putInt(inside.size + 8)
            .put(type.toByteArray(Charsets.US_ASCII)).put(inside).array()
    }

    private fun whole(part: Part) = make(part.type) { write(bytes(part.data)) }

    private fun bytes(data: ByteBuffer, from: Int = 0, count: Int = data.limit() - from) = ByteArray(count) { data.get(from + it) }

    /** The new header: the old one without its promise of fragments, with every sample listed. */
    private fun movie(head: List<Part>, tracks: Map<Int, Track>): ByteBuffer {
        val mvhd = head.first { it.type == "mvhd" }.data
        val scale = mvhd.getInt(if (mvhd.get(0).toInt() == 1) 20 else 12).toLong() and 0xFFFFFFFFL
        var longest = 0L
        val traks = head.filter { it.type == "trak" }.map { trak ->
            val inside = parts(trak.data)
            val tkhd = inside.first { it.type == "tkhd" }.data
            val track = tracks.getValue(tkhd.getInt(if (tkhd.get(0).toInt() == 1) 20 else 12))
            val media = parts(inside.first { it.type == "mdia" }.data)
            val mdhd = media.first { it.type == "mdhd" }.data
            val own = mdhd.getInt(if (mdhd.get(0).toInt() == 1) 20 else 12).toLong() and 0xFFFFFFFFL
            val length = if (own > 0) track.total / own * scale + track.total % own * scale / own else 0
            longest = maxOf(longest, length)
            make("trak") {
                for (part in inside) when (part.type) {
                    "tkhd" -> write(trackHeader(part.data, length))
                    "mdia" -> write(make("mdia") {
                        for (m in media) when (m.type) {
                            "mdhd" -> write(timedHeader("mdhd", m.data, track.total))
                            "minf" -> write(make("minf") {
                                for (n in parts(m.data)) {
                                    if (n.type == "stbl") write(table(parts(n.data), track)) else write(whole(n))
                                }
                            })
                            else -> write(whole(m))
                        }
                    })
                    else -> write(whole(part))
                }
            }
        }
        var next = 0
        val moov = make("moov") {
            for (part in head) when (part.type) {
                "mvhd" -> write(timedHeader("mvhd", part.data, longest))
                "trak" -> write(traks[next++])
                "mvex" -> {}
                else -> write(whole(part))
            }
        }
        return ByteBuffer.wrap(moov)
    }

    /** mvhd and mdhd, rewritten with room for any length. */
    private fun timedHeader(type: String, old: ByteBuffer, length: Long) = make(type) {
        val long = old.get(0).toInt() == 1
        writeInt(1 shl 24 or (old.getInt(0) and 0xFFFFFF))
        writeLong(if (long) old.getLong(4) else old.getInt(4).toLong() and 0xFFFFFFFFL)
        writeLong(if (long) old.getLong(12) else old.getInt(12).toLong() and 0xFFFFFFFFL)
        writeInt(old.getInt(if (long) 20 else 12))
        writeLong(length)
        write(bytes(old, if (long) 32 else 20))
    }

    private fun trackHeader(old: ByteBuffer, length: Long) = make("tkhd") {
        val long = old.get(0).toInt() == 1
        writeInt(1 shl 24 or (old.getInt(0) and 0xFFFFFF))
        writeLong(if (long) old.getLong(4) else old.getInt(4).toLong() and 0xFFFFFFFFL)
        writeLong(if (long) old.getLong(12) else old.getInt(12).toLong() and 0xFFFFFFFFL)
        writeInt(old.getInt(if (long) 20 else 12))
        writeInt(0)
        writeLong(length)
        write(bytes(old, if (long) 36 else 24))
    }

    private fun table(old: List<Part>, track: Track) = make("stbl") {
        write(whole(old.first { it.type == "stsd" }))
        write(runs("stts", track.durations, 0))
        if ((0 until track.shifts.count).any { track.shifts.values[it] != 0 }) {
            val negative = (0 until track.shifts.count).any { track.shifts.values[it] < 0 }
            write(runs("ctts", track.shifts, if (negative) 1 else 0))
        }
        if (track.keys.count < track.sizes.count) write(make("stss") {
            writeInt(0)
            writeInt(track.keys.count)
            for (i in 0 until track.keys.count) writeInt(track.keys.values[i])
        })
        write(make("stsc") {
            writeInt(0)
            val lengths = track.chunkLength
            val changes = (0 until lengths.count).filter { it == 0 || lengths.values[it] != lengths.values[it - 1] }
            writeInt(changes.size)
            for (i in changes) {
                writeInt(i + 1)
                writeInt(lengths.values[i])
                writeInt(1)
            }
        })
        write(make("stsz") {
            writeInt(0)
            writeInt(0)
            writeInt(track.sizes.count)
            for (i in 0 until track.sizes.count) writeInt(track.sizes.values[i])
        })
        write(make("co64") {
            writeInt(0)
            writeInt(track.chunkAt.count)
            for (i in 0 until track.chunkAt.count) writeLong(track.chunkAt.values[i])
        })
    }

    /** A list of values, written as how many times each comes in a row. */
    private fun runs(type: String, values: Ints, version: Int) = make(type) {
        val starts = (0 until values.count).filter { it == 0 || values.values[it] != values.values[it - 1] }
        writeInt(version shl 24)
        writeInt(starts.size)
        starts.forEachIndexed { i, from ->
            writeInt((starts.getOrNull(i + 1) ?: values.count) - from)
            writeInt(values.values[from])
        }
    }
}
