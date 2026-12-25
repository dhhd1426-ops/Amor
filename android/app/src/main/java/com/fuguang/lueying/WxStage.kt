package com.fuguang.lueying

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import java.nio.ByteBuffer
import kotlin.math.max

/**
 * 天气卡共用的一条渲染线程：看得见的每张卡是一块面（[Face]），同一个 EGL 环境轮流画，贴图只解一份。
 * 一块面都没有了再等 12 秒就整个收掉，显存全还回去；再有卡露出来重新起。
 */
internal object WxStage {
    class Face(val live: WxLive?, val st: SurfaceTexture, @Volatile var w: Int, @Volatile var h: Int, val life: LifeLive? = null, val onFirst: () -> Unit) {
        @Volatile var playing = true
        @Volatile var dirty = true
        internal var surf: EGLSurface = EGL14.EGL_NO_SURFACE
        internal val made = WxTargets(); internal var first = true; internal var dead = false; internal var gone = false; internal var bad = 0; internal var orphan = false
    }

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") private val lock = Object()
    private val faces = ArrayList<Face>()
    private var thread: Thread? = null
    private var app: Context? = null
    /** App 在后台时停。 */
    @Volatile var paused = false
        set(v) { field = v; synchronized(lock) { lock.notifyAll() } }
    /** 闹钟响着的那一页（RingPage）开着：主界面虽然停了也接着画。 */
    @Volatile var page = false
        set(v) { field = v; synchronized(lock) { lock.notifyAll() } }
    /** 系统里关了动画：只画一张不动的。 */
    @Volatile var still = false
    /** 没画出来的原因（诊断框用）；画出来了是空的。 */
    @Volatile var error = ""
        private set
    @Volatile var info = ""
        private set

    fun add(ctx: Context, f: Face) {
        synchronized(lock) {
            app = ctx.applicationContext; faces.add(f)
            if (thread == null) thread = Thread({ run() }, "wx-gl").also { it.start() }
            lock.notifyAll()
        }
    }

    /** 面要没了：等渲染线程松手（最多半秒）再还给系统，免得它画到一半表面被抽走。返回真 = 可以马上释放。 */
    fun remove(f: Face): Boolean = synchronized(lock) {
        f.dead = true
        if (thread == null || f !in faces) { faces.remove(f); return true }
        lock.notifyAll()
        val until = System.currentTimeMillis() + 500
        while (!f.gone) { val left = until - System.currentTimeMillis(); if (left <= 0) break; lock.wait(left) }
        if (!f.gone) f.orphan = true // 没等到：表面交给渲染线程自己放
        f.gone
    }
    /** 关了动画时画面是静的：拖动换了钟点要叫它再画一张。 */
    fun touch(l: WxLive) { if (still) synchronized(lock) { faces.forEach { if (it.live === l) it.dirty = true }; lock.notifyAll() } }
    fun touch(l: LifeLive) { if (still) synchronized(lock) { faces.forEach { if (it.life === l) it.dirty = true }; lock.notifyAll() } }
    fun wake() { synchronized(lock) { lock.notifyAll() } }

    private fun pix(ctx: Context, n: String, pre: Boolean): WxPix {
        val o = BitmapFactory.Options().apply { inPremultiplied = pre; inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val b = ctx.assets.open("wx/$n").use { BitmapFactory.decodeStream(it, null, o) } ?: throw IllegalStateException("图片解不开：$n")
        val d = ByteBuffer.allocateDirect(b.width * b.height * 4); b.copyPixelsToBuffer(d); d.position(0)
        return WxPix(b.width, b.height, d).also { b.recycle() }
    }

    private fun run() {
        val ctx = app!!
        var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY; var egl: EGLContext = EGL14.EGL_NO_CONTEXT; var cfg: EGLConfig? = null; var gl: WxGl? = null
        val t0 = System.nanoTime(); var last = 0L; var slow = 0; var q = 1f; var idle = 0L
        val rains = HashSet<WxLive>()
        try {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val ver = IntArray(2)
            check(dpy != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(dpy, ver, 0, ver, 1)) { "显卡初始化失败" }
            val cs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            val want = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(dpy, want, 0, cs, 0, 1, n, 0) && n[0] > 0) { "这台手机不支持 OpenGL ES 3" }
            cfg = cs[0]; egl = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            check(egl != EGL14.EGL_NO_CONTEXT) { "这台手机不支持 OpenGL ES 3" }
            // 一像素的底面：没有卡在画时也有地方站，放贴图才真的放得掉
            val base = EGL14.eglCreatePbufferSurface(dpy, cfg, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(dpy, base, base, egl)) { "画面建不起来" }
            while (true) {
                val now: List<Face>
                synchronized(lock) {
                    // 要走的先放手
                    faces.filter { it.dead }.forEach { f -> EGL14.eglMakeCurrent(dpy, base, base, egl); gl?.free(f.made); if (f.surf != EGL14.EGL_NO_SURFACE) { EGL14.eglDestroySurface(dpy, f.surf); f.surf = EGL14.EGL_NO_SURFACE }; f.gone = true; if (f.orphan) f.st.release(); faces.remove(f) }
                    lock.notifyAll()
                    now = if (paused && !page) emptyList() else faces.filter { it.w > 1 && it.h > 1 && if (still) it.dirty else (it.playing || it.dirty) }
                    if (now.isEmpty()) {
                        if (faces.isEmpty()) { if (idle == 0L) idle = System.currentTimeMillis() else if (System.currentTimeMillis() - idle > 12_000) { thread = null; return } } else idle = 0L
                        last = 0L; lock.wait(if (faces.isEmpty()) 2_000L else 200L)
                    } else idle = 0L
                }
                // 看不见了的卡：玻璃上的水珠那几张图也放掉
                rains.filter { l -> synchronized(lock) { faces.none { it.live === l } } }.forEach { gl?.freeRain(it); rains.remove(it) }
                if (now.isEmpty()) continue
                val t = if (still) 49f else 40f + (System.nanoTime() - t0) / 1e9f
                val began = System.nanoTime()
                for (f in now) {
                    if (f.surf == EGL14.EGL_NO_SURFACE) f.surf = EGL14.eglCreateWindowSurface(dpy, cfg, f.st, intArrayOf(EGL14.EGL_NONE), 0)
                    if (f.surf == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(dpy, f.surf, f.surf, egl)) { synchronized(lock) { f.dead = true }; continue }
                    EGL14.eglSwapInterval(dpy, 0)
                    if (gl == null) { gl = WxGl({ n -> ctx.assets.open("wx/$n").bufferedReader().use { it.readText() } }, { n, p -> pix(ctx, n, p) }).also { it.init() }; info = "显卡：${GLES30.glGetString(GLES30.GL_RENDERER)} · ${GLES30.glGetString(GLES30.GL_VERSION)}" }
                    f.dirty = false; if (f.life != null) gl.life(f.life, t, f.w, f.h) else f.live?.let { gl.draw(it, f.made, t, f.w, f.h, still = still, q = q); rains.add(it) }
                    if (!EGL14.eglSwapBuffers(dpy, f.surf)) { if (++f.bad > 40) synchronized(lock) { f.dead = true }; continue }
                    f.bad = 0
                    if (f.first) { f.first = false; error = ""; f.onFirst() }
                }
                // 跟不上就降一档精度（只降底片那一遍，字和雨滴照旧清楚），不来回跳
                val gap = if (last == 0L) 0f else (began - last) / 1e6f; last = began
                if (gap > 34 && gap < 400) { if (++slow > 40 && q > .6f) { q -= .2f; slow = 0 } } else slow = max(0, slow - 1)
                val left = 16_300_000L - (System.nanoTime() - began); if (left > 500_000) Thread.sleep(left / 1_000_000, (left % 1_000_000).toInt())
            }
        } catch (e: Throwable) {
            error = (e.message ?: e.javaClass.simpleName).take(600)
        } finally {
            synchronized(lock) {
                faces.forEach { f -> if (f.surf != EGL14.EGL_NO_SURFACE) runCatching { EGL14.eglDestroySurface(dpy, f.surf) }; f.surf = EGL14.EGL_NO_SURFACE; f.gone = true; f.live?.rain = null }
                faces.clear(); rains.forEach { it.rain = null }; if (thread === Thread.currentThread()) thread = null; lock.notifyAll()
            }
            runCatching { if (dpy != EGL14.EGL_NO_DISPLAY) { EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); if (egl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, egl); EGL14.eglReleaseThread() } }
        }
    }
}
