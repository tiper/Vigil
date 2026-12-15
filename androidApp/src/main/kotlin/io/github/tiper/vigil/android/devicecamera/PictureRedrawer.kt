package io.github.tiper.vigil.android.devicecamera

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * What the camera draws on for [codec], configured for [mode] but not started: the encoder's own
 * surface, or where it [redraws], one whose pictures are drawn again for it until that fails, which
 * [onFailed] hears.
 */
internal class EncoderInput(val codec: MediaCodec, redraws: Boolean, mode: DeviceCameraMode, onFailed: (Exception) -> Unit) {
    private val encoderSurface = codec.createInputSurface()
    private val redrawer = try {
        if (redraws) PictureRedrawer(encoderSurface, mode, onFailed) else null
    } catch (e: IllegalStateException) {
        encoderSurface.release()
        throw e
    }

    val surface: Surface get() = redrawer?.surface ?: encoderSurface

    /** Call it before releasing the encoder. */
    fun release() {
        redrawer?.release()
        encoderSurface.release()
    }
}

/**
 * Lets through [rate] pictures a second of however many the camera takes. Encoders only do that
 * themselves from Android 10, and a camera has one rate for all it draws on: the big stream's.
 */
internal class PicturePace(rate: Int) {
    private val apart = 1_000_000_000L / rate
    private var next = 0L

    /** Whether the picture taken [at] so many nanoseconds is one of them. Cameras are never quite regular, so one a bit early is. */
    fun takes(at: Long): Boolean {
        if (at < next - apart / 4) return false
        // After a gap it starts afresh, rather than letting a burst through to catch up.
        next = (if (at - next > apart) at else next) + apart
        return true
    }
}

/**
 * Draws each picture the camera puts on [surface] onto an encoder's, on the GPU, which knows how the
 * camera lays its pictures out in memory. The encoder gets plain RGBA, which needs no guessing, and
 * no more pictures a second than [mode] has.
 *
 * @throws IllegalStateException when the GPU won't.
 */
internal class PictureRedrawer(encoder: Surface, private val mode: DeviceCameraMode, private val onFailed: (Exception) -> Unit) {
    private val thread = HandlerThread("vigil-redraw").apply { start() }
    private val handler = Handler(thread.looper)

    // Everything below is used on the thread alone.
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var target: EGLSurface = EGL14.EGL_NO_SURFACE
    private var picture: SurfaceTexture? = null
    private var drawnOn: Surface? = null
    private val pace = PicturePace(mode.frameRate)
    private var failed = false

    /** Where the camera draws. */
    val surface: Surface

    init {
        val started = FutureTask { start(encoder) }
        handler.post(started)
        surface = try {
            started.get()
        } catch (e: ExecutionException) {
            release()
            throw IllegalStateException("Pictures can't be drawn again for the encoder", e.cause)
        }
    }

    /** Stops drawing, and waits for it, so the encoder can be released. */
    fun release() {
        handler.post(::stop)
        thread.quitSafely()
        thread.join(LONGEST_STOP)
    }

    private fun start(encoder: Surface): Surface {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "No EGL" }
        val config = arrayOfNulls<EGLConfig>(1)
        val found = IntArray(1)
        check(EGL14.eglChooseConfig(display, CONFIG, 0, config, 0, 1, found, 0) && found[0] > 0) { "No EGL configuration an encoder takes" }
        context = EGL14.eglCreateContext(display, config[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "No EGL context" }
        target = EGL14.eglCreateWindowSurface(display, config[0], encoder, intArrayOf(EGL14.EGL_NONE), 0)
        check(target != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, target, target, context)) { "The encoder's surface can't be drawn on" }

        val program = program()
        GLES20.glUseProgram(program)
        val position = GLES20.glGetAttribLocation(program, "position")
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, CORNERS)
        GLES20.glViewport(0, 0, mode.width, mode.height)

        val texture = IntArray(1)
        GLES20.glGenTextures(1, texture, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val picture = SurfaceTexture(texture[0]).also { this.picture = it }
        picture.setDefaultBufferSize(mode.width, mode.height)
        picture.setOnFrameAvailableListener(::redraw, handler)
        return Surface(picture).also { drawnOn = it }
    }

    private fun redraw(picture: SurfaceTexture) {
        if (this.picture == null || failed) return
        try {
            // Also for one that's left out, or the camera would wait for its memory back.
            picture.updateTexImage()
            if (!pace.takes(picture.timestamp)) return
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            // When it was taken, which the encoder spaces the pictures by.
            EGLExt.eglPresentationTimeANDROID(display, target, picture.timestamp)
            check(EGL14.eglSwapBuffers(display, target)) { "The encoder takes no more pictures (${EGL14.eglGetError()})" }
        } catch (e: RuntimeException) { // Uncaught here, it would take the app down.
            failed = true
            onFailed(e)
        }
    }

    private fun stop() {
        drawnOn?.release()
        drawnOn = null
        picture?.release()
        picture = null
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (target != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, target)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        // The display is the whole app's, which draws its own screens with it: it isn't terminated.
        EGL14.eglReleaseThread()
    }

    private fun program(): Int {
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
        GLES20.glLinkProgram(program)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
        check(linked[0] == GLES20.GL_TRUE) { "The GPU program won't link: ${GLES20.glGetProgramInfoLog(program)}" }
        return program
    }

    private fun shader(kind: Int, source: String): Int {
        val shader = GLES20.glCreateShader(kind)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    private companion object {
        const val LONGEST_STOP = 1_000L

        /** Colours in bytes, on a surface an encoder reads. */
        val CONFIG = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
        )

        /** The whole picture, as the two triangles between its corners. */
        val CORNERS: ByteBuffer = ByteBuffer.allocateDirect(8 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            .apply { asFloatBuffer().put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)) }

        /**
         * The picture as it lies in memory, whose first row is the top one. Not as the texture's own
         * matrix has it: the camera puts the turn that makes it upright in there, which an encoder
         * drawn on directly doesn't take, so the stream would turn with the encoder in use.
         */
        const val VERTEX = """
            attribute vec4 position;
            varying vec2 at;
            void main() {
                gl_Position = position;
                at = vec2(position.x * 0.5 + 0.5, 0.5 - position.y * 0.5);
            }
        """
        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES picture;
            varying vec2 at;
            void main() { gl_FragColor = texture2D(picture, at); }
        """
    }
}
