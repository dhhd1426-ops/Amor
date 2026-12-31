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
import java.nio.ByteBuffer

/**
 * 响铃页那片湖的渲染线程：屏幕上那块是一块面（[Face]）。面没了再等 12 秒就整个收掉，显存全还回去；再响再起。
 */
internal object LakeStage {
    class Face(val live: LakeLive, val st: SurfaceTexture, @Volatile var w: Int, @Volatile var h: Int) {
        @Volatile var dirty = true
        internal var surf: EGLSurface = EGL14.EGL_NO_SURFACE
        internal var dead = false; internal var gone = false; internal var bad = 0; internal var orphan = false
    }

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") private val lock = Object()
    private val faces = ArrayList<Face>()
    private var thread: Thread? = null
    private var app: Context? = null
    /** 响铃页（RingPage）亮着才画。 */
    @Volatile var page = false
        set(v) { field = v; synchronized(lock) { lock.notifyAll() } }
    /** 系统里关了动画：只画一张不动的。 */
    @Volatile var still = false

    fun add(ctx: Context, f: Face) {
        synchronized(lock) {
            app = ctx.applicationContext; faces.add(f)
            if (thread == null) thread = Thread({ run() }, "lake-gl").also { it.start() }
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
    fun wake() { synchronized(lock) { lock.notifyAll() } }

    private fun pix(ctx: Context, n: String): LakePix {
        val o = BitmapFactory.Options().apply { inPremultiplied = false; inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val b = ctx.assets.open("lake/$n").use { BitmapFactory.decodeStream(it, null, o) } ?: throw IllegalStateException("图片解不开：$n")
        val d = ByteBuffer.allocateDirect(b.width * b.height * 4); b.copyPixelsToBuffer(d); d.position(0)
        return LakePix(b.width, b.height, d).also { b.recycle() }
    }

    private fun run() {
        val ctx = app!!
        var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY; var egl: EGLContext = EGL14.EGL_NO_CONTEXT; var cfg: EGLConfig? = null; var gl: LakeGl? = null
        val t0 = System.nanoTime(); var idle = 0L
        try {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val ver = IntArray(2)
            check(dpy != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(dpy, ver, 0, ver, 1)) { "显卡初始化失败" }
            val cs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            val want = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(dpy, want, 0, cs, 0, 1, n, 0) && n[0] > 0) { "这台手机不支持 OpenGL ES 3" }
            cfg = cs[0]; egl = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            check(egl != EGL14.EGL_NO_CONTEXT) { "这台手机不支持 OpenGL ES 3" }
            // 一像素的底面：面没了也有地方站
            val base = EGL14.eglCreatePbufferSurface(dpy, cfg, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(dpy, base, base, egl)) { "画面建不起来" }
            while (true) {
                val now: List<Face>
                synchronized(lock) {
                    // 要走的先放手
                    faces.filter { it.dead }.forEach { f -> EGL14.eglMakeCurrent(dpy, base, base, egl); if (f.surf != EGL14.EGL_NO_SURFACE) { EGL14.eglDestroySurface(dpy, f.surf); f.surf = EGL14.EGL_NO_SURFACE }; f.gone = true; if (f.orphan) f.st.release(); faces.remove(f) }
                    lock.notifyAll()
                    now = if (!page) emptyList() else faces.filter { it.w > 1 && it.h > 1 && (!still || it.dirty) }
                    if (now.isEmpty()) {
                        if (faces.isEmpty()) { if (idle == 0L) idle = System.currentTimeMillis() else if (System.currentTimeMillis() - idle > 12_000) { thread = null; return } } else idle = 0L
                        lock.wait(if (faces.isEmpty()) 2_000L else 200L)
                    } else idle = 0L
                }
                if (now.isEmpty()) continue
                val t = if (still) 49f else 40f + (System.nanoTime() - t0) / 1e9f
                val began = System.nanoTime()
                for (f in now) {
                    if (f.surf == EGL14.EGL_NO_SURFACE) f.surf = EGL14.eglCreateWindowSurface(dpy, cfg, f.st, intArrayOf(EGL14.EGL_NONE), 0)
                    if (f.surf == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(dpy, f.surf, f.surf, egl)) { synchronized(lock) { f.dead = true }; continue }
                    EGL14.eglSwapInterval(dpy, 0)
                    if (gl == null) gl = LakeGl({ n -> ctx.assets.open("lake/$n").bufferedReader().use { it.readText() } }, { n -> pix(ctx, n) }).also { it.init() }
                    f.dirty = false; gl.draw(f.live, t, f.w, f.h)
                    if (!EGL14.eglSwapBuffers(dpy, f.surf)) { if (++f.bad > 40) synchronized(lock) { f.dead = true }; continue }
                    f.bad = 0
                }
                val left = 16_300_000L - (System.nanoTime() - began); if (left > 500_000) Thread.sleep(left / 1_000_000, (left % 1_000_000).toInt())
            }
        } catch (e: Throwable) {
            // 湖画不出来不碍事：底下铺着天色，字和按钮都在
            android.util.Log.w("Lake", "湖没画出来：" + (e.message ?: e.javaClass.simpleName).take(600))
        } finally {
            synchronized(lock) {
                faces.forEach { f -> if (f.surf != EGL14.EGL_NO_SURFACE) runCatching { EGL14.eglDestroySurface(dpy, f.surf) }; f.surf = EGL14.EGL_NO_SURFACE; f.gone = true }
                faces.clear(); if (thread === Thread.currentThread()) thread = null; lock.notifyAll()
            }
            runCatching { if (dpy != EGL14.EGL_NO_DISPLAY) { EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); if (egl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, egl); EGL14.eglReleaseThread() } }
        }
    }
}
