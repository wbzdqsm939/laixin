/* 来信 · OrangeChat / RikkaHub · AGPL v3 */
package me.rerere.rikkahub.ui.pages.extensions

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.util.AttributeSet
import android.view.TextureView

/** 极简 EGL：一个上下文、一个窗口表面，够画一块星河。 */
internal class GalaxyEgl {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var width = 0
    private var height = 0
    val isReady: Boolean get() = display != EGL14.EGL_NO_DISPLAY && surface != EGL14.EGL_NO_SURFACE

    fun start(texture: SurfaceTexture, w: Int, h: Int): Boolean {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return false
        val attrs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 0, EGL14.EGL_STENCIL_SIZE, 0,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) || count[0] == 0) return false
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        if (context == EGL14.EGL_NO_CONTEXT) return false
        config = configs[0]
        surface = EGL14.eglCreateWindowSurface(display, configs[0], texture,
            intArrayOf(EGL14.EGL_NONE), 0)
        width = w
        height = h
        return surface != EGL14.EGL_NO_SURFACE
    }

    fun makeCurrent(): Boolean {
        if (!isReady) return false
        return EGL14.eglMakeCurrent(display, surface, surface, context)
    }

    fun resize(texture: SurfaceTexture, w: Int, h: Int) {
        if (w == width && h == height) return
        width = w
        height = h
        if (surface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
        }
        surface = EGL14.eglCreateWindowSurface(display, chooseConfig(), texture, intArrayOf(EGL14.EGL_NONE), 0)
        makeCurrent()
    }

    private var config: EGLConfig? = null
    private fun chooseConfig(): EGLConfig {
        config?.let { return it }
        val attrs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 0, EGL14.EGL_STENCIL_SIZE, 0,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0)
        return configs[0]!!.also { config = it }
    }

    fun swap() {
        if (isReady) EGL14.eglSwapBuffers(display, surface)
    }

    fun release() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
        display = EGL14.EGL_NO_DISPLAY
        context = EGL14.EGL_NO_CONTEXT
        surface = EGL14.EGL_NO_SURFACE
    }
}

/**
 * 用 TextureView 承载 GL。相比 GLSurfaceView，它可以被 Compose 覆盖文字、
 * 也能正常收到 Compose 的触摸手势。
 */
internal class GalaxyView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : TextureView(context, attrs), TextureView.SurfaceTextureListener {

    val camera = GalaxyCamera()

    var model: GalaxyModel? = null
        set(value) {
            field = value
            synchronized(lock) { lock.notifyAll() }
        }

    private val lock = Object()
    @Volatile private var running = false
    private var thread: Thread? = null
    private var gl: GalaxyGl? = null
    private var egl: GalaxyEgl? = null
    private var lastDensity = 3f
    private var frameCount = 0L

    init {
        surfaceTextureListener = this
        isOpaque = false
        lastDensity = resources.displayMetrics.density
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = start(surface)

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        egl?.resize(surface, width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stop()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun start(surface: SurfaceTexture) {
        if (running) return
        running = true
        val t = Thread({
            val localEgl = GalaxyEgl()
            if (!localEgl.start(surface, width, height)) { running = false; return@Thread }
            localEgl.makeCurrent()
            val renderer = GalaxyGl()
            gl = renderer
            egl = localEgl
            var last = System.nanoTime()
            while (running) {
                val now = System.nanoTime()
                val dt = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                last = now
                val current = model
                val w = width
                val h = height
                if (current == null || w <= 0 || h <= 0) {
                    synchronized(lock) { runCatching { lock.wait(40) } }
                    continue
                }
                camera.tick(dt)
                try {
                    localEgl.makeCurrent()
                    renderer.render(current, camera, w, h, lastDensity, (now / 1_000_000_000.0).toFloat())
                    localEgl.swap()
                } catch (_: Throwable) {
                    // 单帧异常不结束循环，下一次仍是完整的画面
                }
                frameCount++
                val spent = (System.nanoTime() - now) / 1_000_000L
                if (spent < 16) runCatching { Thread.sleep(16 - spent) }
            }
            runCatching { renderer.release() }
            localEgl.release()
            gl = null
            egl = null
        }, "galaxy-gl")
        t.isDaemon = true
        thread = t
        t.start()
    }

    private fun stop() {
        running = false
        synchronized(lock) { lock.notifyAll() }
        thread?.join(1200)
        thread = null
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    fun setDensity(d: Float) { lastDensity = if (d <= 0f) 3f else d }
}
