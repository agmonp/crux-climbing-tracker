package com.agmonp.crux.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.agmonp.crux.Trail
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.round

class UnreadableVideo(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Decodes a clip on the phone's video hardware and hands over upright, scaled-down frames.
 * The GPU scales and turns each frame, so 4K and sideways clips cost the same as small ones.
 */
class VideoFrames(private val context: Context, private val uri: Uri, maxDimension: Int) {
    private val source: MediaFormat
    private val track: Int
    private val rotation: Int
    val width: Int
    val height: Int
    val durationUs: Long
    /** For the trouble report: format and frame rate. */
    val kind: String

    init {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: throw UnreadableVideo("No video track")
            source = extractor.getTrackFormat(track)
        } catch (e: java.io.IOException) {
            throw UnreadableVideo("Cannot open the video", e)
        } finally {
            extractor.release()
        }
        rotation = source.int(MediaFormat.KEY_ROTATION, 0)
        kind = "${source.getString(MediaFormat.KEY_MIME)} profile ${source.int(MediaFormat.KEY_PROFILE, -1)} turned $rotation"
        durationUs = if (source.containsKey(MediaFormat.KEY_DURATION)) source.getLong(MediaFormat.KEY_DURATION) else 0
        val w = source.getInteger(MediaFormat.KEY_WIDTH)
        val h = source.getInteger(MediaFormat.KEY_HEIGHT)
        val (uw, uh) = if (rotation % 180 == 0) w to h else h to w
        val factor = minOf(1.0, maxDimension.toDouble() / max(uw, uh))
        width = max(2, round(uw * factor).toInt() / 2 * 2)
        height = max(2, round(uh * factor).toInt() / 2 * 2)
    }

    /** [use] gets a bitmap it must not keep; return false to stop. Frames closer than [minGapUs] are skipped. */
    fun forEach(minGapUs: Long, use: (timeUs: Long, frame: Bitmap) -> Boolean) {
        var delivered = false
        val watch = { timeUs: Long, frame: Bitmap -> delivered = true; use(timeUs, frame) }
        try {
            decode(minGapUs, null, watch)
        } catch (e: UnreadableVideo) {
            // Some phones' video chips accept a clip and then never answer. Android's own decoder is slower but steady.
            val spare = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { !it.isEncoder && (it.name.startsWith("c2.android.") || it.name.startsWith("OMX.google.")) && source.getString(MediaFormat.KEY_MIME) in it.supportedTypes }
            Trail.mark("decoder failed: ${e.message}, ${e.cause}; spare ${spare?.name}")
            if (delivered || spare == null) throw e
            decode(minGapUs, spare.name, watch)
        }
    }

    private fun decode(minGapUs: Long, decoder: String?, use: (timeUs: Long, frame: Bitmap) -> Boolean) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val gl = FrameSurface(width, height, rotation)
        try {
            extractor.setDataSource(context, uri, null)
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            format.setInteger(MediaFormat.KEY_ROTATION, 0) // turned by FrameSurface instead
            if (Build.VERSION.SDK_INT >= 31) format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            // Phones often cannot do 10-bit H.264: they accept it, then go silent. Still try, but do not wait long.
            val patience = if (MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format) == null) 400 else 2_000
            codec = try {
                (if (decoder != null) MediaCodec.createByCodecName(decoder) else MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)).apply { configure(format, gl.surface, null, 0); start() }
            } catch (e: Exception) {
                throw UnreadableVideo("This phone cannot decode the video", e)
            }
            Trail.mark("decoder ${codec.name}")
            val info = MediaCodec.BufferInfo()
            var fed = false
            var lastUs = Long.MIN_VALUE / 2
            var quietPolls = 0
            while (true) {
                if (!fed) {
                    val slot = codec.dequeueInputBuffer(0)
                    if (slot >= 0) {
                        val size = extractor.readSampleData(codec.getInputBuffer(slot)!!, 0)
                        if (size < 0) { codec.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                        else { codec.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0); extractor.advance() }
                    }
                }
                val out = codec.dequeueOutputBuffer(info, 5_000)
                if (out < 0) {
                    if (out == MediaCodec.INFO_TRY_AGAIN_LATER && ++quietPolls > patience) throw UnreadableVideo("The decoder stopped answering")
                    continue
                }
                quietPolls = 0
                // A trimmed clip still carries the cut frames, timed before zero. Players skip them, and so do we.
                val wanted = info.size > 0 && info.presentationTimeUs >= 0 && info.presentationTimeUs - lastUs >= minGapUs
                codec.releaseOutputBuffer(out, wanted)
                if (wanted) {
                    lastUs = info.presentationTimeUs
                    if (!use(info.presentationTimeUs, gl.read())) return
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        } catch (e: MediaCodec.CodecException) {
            throw UnreadableVideo("This phone cannot decode the video", e)
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            gl.release()
            extractor.release()
        }
    }

    private fun MediaFormat.int(key: String, fallback: Int) = if (containsKey(key)) getInteger(key) else fallback
}

/** An off-screen GL target: the decoder draws into [surface], [read] returns the frame as a bitmap. */
private class FrameSurface(private val width: Int, private val height: Int, rotation: Int) {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val eglContext: android.opengl.EGLContext
    private val target: android.opengl.EGLSurface
    private val texture: SurfaceTexture
    private val listener = HandlerThread("crux-frames").apply { start() }
    private val arrived = Semaphore(0)
    private val program: Int
    private val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val matrix = FloatArray(16)
    val surface: Surface

    init {
        EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)
        val configs = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        ), 0, configs, 0, 1, IntArray(1), 0)
        eglContext = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        target = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, width, EGL14.EGL_HEIGHT, height, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, target, target, eglContext)) { "OpenGL is not available" }
        program = GLES20.glCreateProgram().also { p ->
            for ((type, code) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to FRAGMENT)) {
                val shader = GLES20.glCreateShader(type)
                GLES20.glShaderSource(shader, code)
                GLES20.glCompileShader(shader)
                GLES20.glAttachShader(p, shader)
            }
            GLES20.glLinkProgram(p)
        }
        val id = IntArray(1)
        GLES20.glGenTextures(1, id, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0])
        for (filter in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, filter, GLES20.GL_LINEAR)
        texture = SurfaceTexture(id[0]).apply { setOnFrameAvailableListener({ arrived.release() }, Handler(listener.looper)) }
        surface = Surface(texture)
        GLES20.glUseProgram(program)
        GLES20.glViewport(0, 0, width, height)
        // glReadPixels starts at the bottom row and a bitmap at the top, so the picture is drawn upside down.
        val corners = listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f)
        bind("position", corners.flatMap { (x, y) -> listOf(x, y) })
        bind("uv", corners.flatMap { (x, y) ->
            val u = (x + 1) / 2
            val v = 1 - (y + 1) / 2
            when (rotation) { 90 -> listOf(1 - v, u); 180 -> listOf(1 - u, 1 - v); 270 -> listOf(v, 1 - u); else -> listOf(u, v) }
        })
    }

    /** The GPU gets its own copy: a pointer into a Kotlin buffer goes stale once the buffer is garbage collected. */
    private fun bind(name: String, values: List<Float>) {
        val buffer = ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(values.toFloatArray()); position(0) }
        val at = GLES20.glGetAttribLocation(program, name)
        GLES20.glEnableVertexAttribArray(at)
        val id = IntArray(1)
        GLES20.glGenBuffers(1, id, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, id[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, values.size * 4, buffer, GLES20.GL_STATIC_DRAW)
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, 0)
    }

    fun read(): Bitmap {
        if (!arrived.tryAcquire(3, TimeUnit.SECONDS)) throw UnreadableVideo("A frame never arrived")
        texture.updateTexImage()
        texture.getTransformMatrix(matrix)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "matrix"), 1, false, matrix, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        pixels.rewind()
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        return bitmap
    }

    fun release() {
        surface.release()
        texture.release()
        listener.quitSafely()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, target)
        EGL14.eglDestroyContext(display, eglContext)
        EGL14.eglReleaseThread()
    }

    private companion object {
        const val VERTEX = "attribute vec4 position; attribute vec4 uv; uniform mat4 matrix; varying vec2 at;" +
            "void main() { gl_Position = position; at = (matrix * vec4(uv.xy, 0.0, 1.0)).xy; }"
        const val FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 at;" +
            "uniform samplerExternalOES image; void main() { gl_FragColor = vec4(texture2D(image, at).rgb, 1.0); }"
    }
}
