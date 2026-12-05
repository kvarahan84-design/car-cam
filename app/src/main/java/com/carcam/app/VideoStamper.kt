package com.carcam.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.text.TextPaint
import android.text.TextUtils
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val EGL_RECORDABLE = 0x3142

private const val VERTEX = """
attribute vec2 position;
attribute vec2 texture;
uniform mat4 transform;
varying vec2 at;
void main() {
    gl_Position = vec4(position, 0.0, 1.0);
    at = (transform * vec4(texture, 0.0, 1.0)).xy;
}
"""

private const val CAMERA_PIXEL = """
#extension GL_OES_EGL_image_external : require
precision mediump float;
varying vec2 at;
uniform samplerExternalOES picture;
void main() { gl_FragColor = texture2D(picture, at); }
"""

private const val FLAT_PIXEL = """
precision mediump float;
varying vec2 at;
uniform sampler2D picture;
void main() { gl_FragColor = texture2D(picture, at); }
"""

/**
 * Sits between the cam and the video encoder: every cam picture arrives on [input], gets the
 * time, speed, place and battery drawn in its top left corner, and goes on to [output].
 * All drawing happens on its own thread.
 */
class VideoStamper(
    private val output: Surface,
    private val width: Int,
    private val height: Int,
    private val onError: (Exception) -> Unit,
) {
    @Volatile var stamp = Stamp()
    /** The lettering's colour, or null for none. */
    @Volatile var color: Int? = android.graphics.Color.WHITE
    @Volatile private var drawing = true

    private val thread = HandlerThread("stamp").apply { start() }
    private val handler = Handler(thread.looper)

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var cameraProgram = 0
    private var flatProgram = 0
    private var cameraTexture = 0
    private var labelTexture = 0
    private lateinit var source: SurfaceTexture
    lateinit var input: Surface
        private set

    private val full = floats(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)
    private val label = StampPainter(width, height)
    private var corner = full
    private var drawn: Triple<Stamp, Long, Int>? = null
    private val transform = FloatArray(16)
    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var failed = false

    init {
        val ready = CountDownLatch(1)
        var failure: Exception? = null
        handler.post {
            try {
                setUp()
            } catch (e: Exception) {
                failure = e
            }
            ready.countDown()
        }
        val done = ready.await(5, TimeUnit.SECONDS)
        failure?.let { release(); throw it }
        if (!done) {
            release()
            error("the picture stamp did not start")
        }
    }

    /** No more pictures go to the encoder; the cam's are still taken, so that it never waits. */
    fun stopDrawing() {
        drawing = false
        val settled = CountDownLatch(1)
        if (handler.post { settled.countDown() }) settled.await(2, TimeUnit.SECONDS)
    }

    fun release() {
        drawing = false
        handler.post {
            if (::source.isInitialized) {
                source.setOnFrameAvailableListener(null)
                source.release()
                input.release()
            }
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
                display = EGL14.EGL_NO_DISPLAY
            }
        }
        thread.quitSafely()
        thread.join(2_000)
    }

    private fun setUp() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "no graphics display" }
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE, 1, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "no graphics setup for video"
        }
        context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        window = EGL14.eglCreateWindowSurface(display, configs[0], output, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, window, window, context)) { "graphics would not start" }
        cameraProgram = program(CAMERA_PIXEL)
        flatProgram = program(FLAT_PIXEL)
        cameraTexture = texture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        labelTexture = texture(GLES20.GL_TEXTURE_2D)

        val margin = height / 45f
        val left = -1f + 2f * margin / width
        val right = left + 2f * label.width / width
        val top = 1f - 2f * margin / height
        val bottom = top - 2f * label.height / height
        // A bitmap's first row is its top, so the texture runs downwards here.
        corner = floats(left, bottom, 0f, 1f, right, bottom, 1f, 1f, left, top, 0f, 0f, right, top, 1f, 0f)

        source = SurfaceTexture(cameraTexture)
        source.setDefaultBufferSize(width, height)
        source.setOnFrameAvailableListener({ frame() }, handler)
        input = Surface(source)
    }

    private fun frame() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        try {
            source.updateTexImage()
            if (!drawing) return
            source.getTransformMatrix(transform)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glDisable(GLES20.GL_BLEND)
            draw(cameraProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture, full, transform)

            color?.let { drawStamp(it) }

            EGLExt.eglPresentationTimeANDROID(display, window, System.nanoTime())
            check(EGL14.eglSwapBuffers(display, window)) { "the encoder took no picture" }
        } catch (e: Exception) {
            if (!failed && drawing) {
                failed = true
                onError(e)
            }
        }
    }

    private fun drawStamp(tint: Int) {
        val now = System.currentTimeMillis()
        val wanted = Triple(stamp, now / 1000, tint)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, labelTexture)
        if (wanted != drawn) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, label.paint(wanted.first, Date(now), tint), 0)
            drawn = wanted
        }
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        draw(flatProgram, GLES20.GL_TEXTURE_2D, labelTexture, corner, identity)
    }

    private fun draw(program: Int, target: Int, texture: Int, quad: FloatBuffer, matrix: FloatArray) {
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(target, texture)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "transform"), 1, false, matrix, 0)
        val position = GLES20.glGetAttribLocation(program, "position")
        val at = GLES20.glGetAttribLocation(program, "texture")
        quad.position(0)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(position)
        quad.position(2)
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(at)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun texture(target: Int): Int {
        val id = IntArray(1)
        GLES20.glGenTextures(1, id, 0)
        GLES20.glBindTexture(target, id[0])
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return id[0]
    }

    private fun program(pixel: String): Int {
        val made = GLES20.glCreateProgram()
        for ((type, code) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to pixel)) {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, code)
            GLES20.glCompileShader(shader)
            GLES20.glAttachShader(made, shader)
        }
        GLES20.glLinkProgram(made)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(made, GLES20.GL_LINK_STATUS, linked, 0)
        check(linked[0] == GLES20.GL_TRUE) { "graphics program: " + GLES20.glGetProgramInfoLog(made) }
        return made
    }

    private fun floats(vararg values: Float): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(values); position(0) }
}

/**
 * Draws the details as small see-through lettering with a soft shadow and no box behind it, so
 * that the road stays visible; the shadow keeps it readable against a bright sky.
 */
internal class StampPainter(videoWidth: Int, videoHeight: Int) {
    private val unit = videoHeight / 44f
    val width = minOf((videoHeight * 0.85f).toInt(), videoWidth)
    val height = (unit * 6.7f).toInt()

    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clock = clockFormat("yyyy-MM-dd  h:mm:ss a")

    private var tint = Color.WHITE

    fun paint(stamp: Stamp, time: Date, color: Int): Bitmap {
        tint = color
        bitmap.eraseColor(Color.TRANSPARENT)
        val pad = unit * 0.5f
        val room = width - 2 * pad
        val now = clock.format(time)
        val speed = "${stamp.speed} ${stamp.unit}"
        val percent = if (stamp.percent < 0) "" else "${stamp.percent}%"
        val place = TextUtils.ellipsize(stamp.place, style(1f, true), room, TextUtils.TruncateAt.END).toString()

        val speedWidth = style(1.7f, true).measureText(speed)
        val batteryAt = pad + speedWidth + unit
        canvas.drawText(now, pad, unit * 1.35f, style(1f, true))
        canvas.drawText(speed, pad, unit * 3.25f, style(1.7f, true))
        if (percent.isNotEmpty()) {
            battery(batteryAt, unit * 2.25f, stamp)
            canvas.drawText(percent, batteryAt + unit * 2.4f, unit * 3.1f, style(1.1f, true))
        }
        canvas.drawText(place, pad, unit * 4.7f, style(1f, true))
        canvas.drawText(stamp.position, pad, unit * 6.0f, style(0.85f, false))
        return bitmap
    }

    private fun style(size: Float, bold: Boolean) = text.apply {
        textSize = unit * size
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        color = tint
        setShadowLayer(unit * 0.16f, 0f, unit * 0.06f, Color.BLACK)
    }

    /** Green with a lightning bolt while charging; plain, and amber when low, when not. */
    private fun battery(x: Float, y: Float, stamp: Stamp) {
        val w = unit * 1.9f
        val h = unit * 0.95f
        shape.setShadowLayer(unit * 0.16f, 0f, unit * 0.06f, Color.BLACK)
        shape.color = tint
        shape.style = Paint.Style.STROKE
        shape.strokeWidth = unit * 0.11f
        canvas.drawRoundRect(RectF(x, y, x + w, y + h), unit * 0.18f, unit * 0.18f, shape)
        shape.style = Paint.Style.FILL
        canvas.drawRect(x + w + unit * 0.05f, y + h * 0.3f, x + w + unit * 0.22f, y + h * 0.7f, shape)
        shape.color = when {
            stamp.charging -> Color.rgb(34, 197, 94)
            stamp.percent <= 20 -> Color.rgb(251, 191, 75)
            else -> tint
        }
        val inset = unit * 0.16f
        val level = stamp.percent.coerceIn(0, 100) / 100f
        canvas.drawRect(x + inset, y + inset, x + inset + (w - 2 * inset) * level, y + h - inset, shape)
        if (!stamp.charging) return
        val middle = x + w / 2
        val bolt = Path().apply {
            moveTo(middle + unit * 0.15f, y - unit * 0.22f)
            lineTo(middle - unit * 0.38f, y + h * 0.58f)
            lineTo(middle - unit * 0.02f, y + h * 0.58f)
            lineTo(middle - unit * 0.15f, y + h + unit * 0.22f)
            lineTo(middle + unit * 0.38f, y + h * 0.42f)
            lineTo(middle + unit * 0.02f, y + h * 0.42f)
            close()
        }
        shape.style = Paint.Style.STROKE
        shape.color = Color.BLACK
        shape.strokeWidth = unit * 0.14f
        canvas.drawPath(bolt, shape)
        shape.style = Paint.Style.FILL
        shape.color = Color.rgb(255, 222, 60)
        canvas.drawPath(bolt, shape)
    }
}
