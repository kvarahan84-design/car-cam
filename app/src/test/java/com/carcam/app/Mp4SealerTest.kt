package com.carcam.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

class Mp4SealerTest {
    private fun box(type: String, vararg inside: ByteArray): ByteArray {
        val size = 8 + inside.sumOf { it.size }
        val out = ByteBuffer.allocate(size).putInt(size).put(type.toByteArray())
        inside.forEach { out.put(it) }
        return out.array()
    }

    private fun ints(vararg values: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).let { out -> values.forEach(out::writeInt) }
        return bytes.toByteArray()
    }

    /** The start of a recording with one track, timed in thousandths of a second. */
    private val start = box("ftyp", ints(0)) + box(
        "moov",
        box("mvhd", ints(0, 0, 0, 1000, 0, 0)),
        box(
            "trak",
            box("tkhd", ints(0, 0, 0, 1, 0, 0, 0)),
            box("mdia", box("mdhd", ints(0, 0, 0, 1000, 0, 0)), box("minf", box("stbl", box("stsd", ints(0, 0))))),
        ),
        box("mvex", box("trex", ints(0, 1, 1, 100, 0, 0))),
    )

    /** Two samples of 10 bytes, the first decodable on its own. */
    private fun fragment(time: Int): ByteArray {
        fun moof(offset: Int) = box(
            "moof",
            box("traf", box("tfhd", ints(0x20000, 1)), box("tfdt", ints(0, time)), box("trun", ints(0x601, 2, offset, 10, 0, 10, 0x10000))),
        )
        return moof(moof(0).size + 8) + box("mdat", ByteArray(20) { 7 })
    }

    private fun sealed(data: ByteArray): Pair<Mp4Sealer.Result, ByteArray> {
        val file = File.createTempFile("seal", ".mp4").apply { deleteOnExit(); writeBytes(data) }
        val result = RandomAccessFile(file, "rw").use { Mp4Sealer.seal(it.channel, it.channel) }
        return result to file.readBytes()
    }

    /** The numbers following a box's name. */
    private fun after(data: ByteArray, type: String, count: Int): List<Int> {
        val at = String(data, Charsets.ISO_8859_1).lastIndexOf(type) + 4
        return List(count) { ByteBuffer.wrap(data).getInt(at + 4 * it) }
    }

    @Test fun listsEverySample() {
        val (result, data) = sealed(start + fragment(0) + fragment(200))
        assertEquals(Mp4Sealer.Result.SEALED, result)
        assertEquals(listOf(0, 0, 4), after(data, "stsz", 3))
        assertEquals(listOf(0, 2, 1, 3), after(data, "stss", 4))
        assertEquals(Mp4Sealer.Result.ALREADY_SEALED, sealed(data).first)
    }

    @Test fun keepsWhatWasWrittenOfTheLastFragment() {
        val whole = start + fragment(0) + fragment(200)
        val (result, data) = sealed(whole.copyOf(whole.size - 5))
        assertEquals(Mp4Sealer.Result.SEALED, result)
        assertEquals(listOf(0, 0, 3), after(data, "stsz", 3))
    }

    @Test fun timeWithNothingRecordedStaysInTheVideo() {
        val (_, data) = sealed(start + fragment(0) + fragment(5000))
        // One sample of 100, one stretched over the gap, then two of 100.
        assertEquals(listOf(0, 3, 1, 100, 1, 4900, 2, 100), after(data, "stts", 8))
    }

    @Test fun aHalfFinishedAttemptIsRedone() {
        val (_, done) = sealed(start + fragment(0))
        // As if it died before the header at the front was overwritten.
        val half = (start + fragment(0)) + done.copyOfRange((start + fragment(0)).size, done.size)
        val (result, again) = sealed(half)
        assertEquals(Mp4Sealer.Result.SEALED, result)
        assertEquals(done.toList(), again.toList())
    }

    @Test fun nothingRecordedIsLeftAlone() {
        val (result, data) = sealed(start)
        assertEquals(Mp4Sealer.Result.NOTHING_RECORDED, result)
        assertEquals(start.toList(), data.toList())
    }
}
