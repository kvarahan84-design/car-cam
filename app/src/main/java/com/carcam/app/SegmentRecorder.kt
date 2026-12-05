@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.carcam.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Bundle
import android.util.Log
import android.view.Surface
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.FragmentedMp4Muxer
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.concurrent.thread

private const val TAG = "CarCam"
private const val SAMPLE_RATE = 44_100
private const val CHUNK_SAMPLES = 1024
private const val FRAGMENT_MS = 1_000L
private const val SAVE_EVERY_MS = 2_000L

/**
 * One recording file. Frames drawn on [surface] are compressed and written as they arrive,
 * as fragmented MP4, so the file plays up to the last fragment even if the app is killed.
 *
 * The sound track is always there, silent while [micOn] is false, so the microphone can be
 * switched at any moment without starting a new file.
 */
class SegmentRecorder(
    private val context: Context,
    private val output: FileOutputStream,
    val width: Int,
    val height: Int,
    fps: Int,
    quality: Quality = Quality.STANDARD,
    codec: Codec = Codec.H265,
    private val onError: (String) -> Unit,
) {
    @Volatile var micOn = false
    /** Record from the microphone in the cam instead of the phone's, when there is one. */
    @Volatile var preferCamMic = false
    /** Whether the sound is really coming from a USB microphone. */
    @Volatile var camMicInUse = false
        private set
    /** Pictures that have come out of the encoder: stands still when the cam sends nothing. */
    @Volatile var videoFrames = 0L
        private set

    private val video: MediaCodec
    private val audio: MediaCodec
    private val encoderSurface: Surface
    private val stamper: VideoStamper
    /** Where the cam draws. Pictures are stamped on their way to the encoder. */
    val surface: Surface get() = stamper.input
    val hevc: Boolean

    /** What is written into the top left corner of the picture. */
    var stamp: Stamp
        get() = stamper.stamp
        set(value) { stamper.stamp = value }

    /** The colour of that lettering, or null to leave the picture clean. */
    var stampColor: Int?
        get() = stamper.color
        set(value) { stamper.color = value }

    private val lock = Any()
    private val muxer = FragmentedMp4Muxer.Builder(output).setFragmentDurationMs(FRAGMENT_MS).build()
    private val timeline = Timeline(frameUs = 1_000_000L / fps.coerceAtLeast(1))
    private var videoFormat: MediaFormat? = null
    private var audioFormat: MediaFormat? = null
    private var videoTrack = -1
    private var audioTrack = -1
    private var closed = false
    @Volatile private var stopping = false

    private val videoThread: Thread
    private val saveThread: Thread
    private val audioInThread: Thread
    private val audioOutThread: Thread

    val durationUs get() = synchronized(lock) { timeline.durationUs }

    init {
        val hevcName = if (codec == Codec.H265) hardwareEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC) else null
        hevc = hevcName != null
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, CamModes.bitrate(width, height, hevc, quality))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        video = if (hevcName != null) MediaCodec.createByCodecName(hevcName)
        else MediaCodec.createEncoderByType(mime)
        video.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoderSurface = video.createInputSurface()
        stamper = VideoStamper(encoderSurface, width, height) { fail("Recording stopped: ${it.message}", it) }

        val aac = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_SAMPLES * 2)
        }
        audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        audio.configure(aac, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)

        video.start()
        audio.start()
        videoThread = thread(name = "video-out") { drain(video, isVideo = true) }
        audioOutThread = thread(name = "audio-out") { drain(audio, isVideo = false) }
        audioInThread = thread(name = "audio-in") { feedAudio() }
        saveThread = thread(name = "save") { keepSaved() }
    }

    /** Writes what is left and closes the file. Blocks briefly; call off the main thread. */
    fun stop() {
        stopping = true
        saveThread.interrupt()
        saveThread.join(2_000)
        audioInThread.join(2_000)
        stamper.stopDrawing()
        runCatching { video.signalEndOfInputStream() }
        videoThread.join(3_000)
        audioOutThread.join(3_000)
        synchronized(lock) {
            closed = true
            runCatching { muxer.close() }.onFailure { Log.e(TAG, "closing the file", it) }
            runCatching { output.fd.sync() }
            runCatching { output.close() }
        }
        runCatching { video.stop() }
        runCatching { audio.stop() }
        video.release()
        audio.release()
        stamper.release()
        encoderSurface.release()
    }

    /**
     * What has been written is only safe once it is out of the phone's memory and in storage:
     * without this a battery running out could take the last half minute with it.
     */
    private fun keepSaved() {
        while (!stopping) {
            try {
                Thread.sleep(SAVE_EVERY_MS)
            } catch (e: InterruptedException) {
                return
            }
            runCatching { output.fd.sync() }
        }
    }

    /** Asks for a fresh full picture, so that the file resumes cleanly after a gap. */
    fun requestKeyFrame() {
        runCatching {
            video.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
    }

    private fun drain(codec: MediaCodec, isVideo: Boolean) {
        val info = MediaCodec.BufferInfo()
        var lastSync = System.nanoTime()
        var stopSeen = 0L
        try {
            while (true) {
                val index = codec.dequeueOutputBuffer(info, 10_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized(lock) {
                        if (isVideo) videoFormat = codec.outputFormat else audioFormat = codec.outputFormat
                        addTracks()
                    }
                } else if (index >= 0) {
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0 && isVideo) videoFrames++
                    if (!config && info.size > 0) write(codec.getOutputBuffer(index)!!, info, isVideo)
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                if (stopping) {
                    if (stopSeen == 0L) stopSeen = System.nanoTime()
                    // Some encoders never report the end when no frame was ever drawn.
                    if (System.nanoTime() - stopSeen > 2_000_000_000L) return
                }
                // Push to flash now and then, so a dead battery costs only seconds.
                if (isVideo && System.nanoTime() - lastSync > 5_000_000_000L) {
                    lastSync = System.nanoTime()
                    synchronized(lock) { if (!closed) runCatching { output.fd.sync() } }
                }
            }
        } catch (e: Exception) {
            fail("Recording stopped: ${e.message}", e)
        }
    }

    private fun addTracks() {
        val v = videoFormat ?: return
        val a = audioFormat ?: return
        if (videoTrack >= 0 || closed) return
        videoTrack = muxer.addTrack(MediaFormatUtil.createFormatFromMediaFormat(v))
        audioTrack = muxer.addTrack(MediaFormatUtil.createFormatFromMediaFormat(a))
    }

    private fun write(buffer: ByteBuffer, info: MediaCodec.BufferInfo, isVideo: Boolean) {
        synchronized(lock) {
            if (closed || videoTrack < 0) return
            val keyFrame = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            val time = if (isVideo) {
                // A file has to open with a full picture.
                if (!timeline.started && !keyFrame) {
                    requestKeyFrame()
                    return
                }
                timeline.video(info.presentationTimeUs, System.nanoTime() / 1000)
            } else {
                timeline.audio(info.presentationTimeUs) ?: return
            }
            buffer.position(info.offset)
            buffer.limit(info.offset + info.size)
            val flags = if (keyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            muxer.writeSampleData(
                if (isVideo) videoTrack else audioTrack,
                buffer.slice(),
                BufferInfo(time, info.size, flags),
            )
        }
    }

    private var reported = false

    private fun fail(message: String, e: Exception) {
        Log.e(TAG, message, e)
        val first = synchronized(lock) { !reported.also { reported = true } }
        if (first && !stopping) onError(message)
    }

    private fun feedAudio() {
        val silence = ByteArray(CHUNK_SAMPLES * 2)
        val sound = ByteArray(CHUNK_SAMPLES * 2)
        val chunkUs = CHUNK_SAMPLES * 1_000_000L / SAMPLE_RATE
        var mic: AudioRecord? = null
        var askedForCam = false
        var onUsb = false
        var usbFailed = false
        var routeNoted = false
        var lookedAt = 0L
        var next = System.nanoTime() / 1000
        try {
            while (!stopping) {
                val wantCam = preferCamMic
                if (wantCam != askedForCam) usbFailed = false
                // The cam's microphone can show up a moment after its picture does.
                val appeared = mic != null && wantCam && !onUsb && !usbFailed &&
                    System.nanoTime() - lookedAt > 2_000_000_000L &&
                    usbInput().also { lookedAt = System.nanoTime() } != null
                if (mic != null && (!micOn || wantCam != askedForCam || appeared)) {
                    mic.release()
                    mic = null
                    camMicInUse = false
                }
                askedForCam = wantCam
                if (micOn && mic == null) {
                    val usb = if (wantCam && !usbFailed) usbInput() else null
                    onUsb = usb != null
                    mic = openMic(usb ?: builtInMic())
                    camMicInUse = mic != null && onUsb
                    routeNoted = false
                    lookedAt = System.nanoTime()
                    if (mic == null && onUsb) usbFailed = true else if (mic == null) micOn = false
                }
                var data = silence
                val open = mic
                if (open != null) {
                    // Blocks until the microphone has a chunk, which paces the loop.
                    if (open.read(sound, 0, sound.size) == sound.size) {
                        data = sound
                        val routed = if (routeNoted) null else open.routedDevice
                        if (routed != null) {
                            routeNoted = true
                            camMicInUse = isUsb(routed)
                            Journal.note(context, "sound from ${routed.productName} (type ${routed.type}), cam mic wanted $wantCam")
                        }
                    } else {
                        Journal.note(context, "microphone read failed, USB $onUsb")
                        open.release()
                        mic = null
                        camMicInUse = false
                        // A failing cam mic falls back to the phone's.
                        if (onUsb) usbFailed = true else micOn = false
                    }
                }
                if (data === silence) {
                    val wait = next + chunkUs - System.nanoTime() / 1000
                    if (wait > 0) Thread.sleep(wait / 1000, ((wait % 1000) * 1000).toInt())
                }
                // Count time in samples, and catch up if that drifts from the real clock.
                val real = System.nanoTime() / 1000 - chunkUs
                if (kotlin.math.abs(real - next) > 200_000) next = real
                val index = audio.dequeueInputBuffer(20_000)
                if (index >= 0) {
                    audio.getInputBuffer(index)!!.apply { clear(); put(data) }
                    audio.queueInputBuffer(index, 0, data.size, next, 0)
                }
                next += chunkUs
            }
            val index = audio.dequeueInputBuffer(500_000)
            if (index >= 0) audio.queueInputBuffer(index, 0, 0, next, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        } catch (e: Exception) {
            fail("Sound recording failed: ${e.message}", e)
        } finally {
            mic?.release()
        }
    }

    private fun inputs() = context.getSystemService(AudioManager::class.java)
        .getDevices(AudioManager.GET_DEVICES_INPUTS)

    private fun isUsb(device: AudioDeviceInfo) =
        device.type == AudioDeviceInfo.TYPE_USB_DEVICE || device.type == AudioDeviceInfo.TYPE_USB_HEADSET

    private fun usbInput() = inputs().firstOrNull(::isUsb)

    private fun builtInMic() = inputs().firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }

    @SuppressLint("MissingPermission") // micOn is only set after the permission is granted
    private fun openMic(device: AudioDeviceInfo?): AudioRecord? = try {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord(
            MediaRecorder.AudioSource.CAMCORDER, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK_SAMPLES * 8),
        )
        device?.let { record.preferredDevice = it }
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            error("the microphone is busy")
        }
        record
    } catch (e: Exception) {
        Journal.note(context, "microphone", e)
        null
    }

    private fun hardwareEncoder(mime: String): String? =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { codec ->
            codec.isEncoder && codec.isHardwareAccelerated &&
                codec.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                codec.getCapabilitiesForType(mime).videoCapabilities.isSizeSupported(width, height)
        }?.name
}
