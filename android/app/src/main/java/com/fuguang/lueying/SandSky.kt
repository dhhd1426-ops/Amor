package com.fuguang.lueying

import android.app.ActivityManager
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.TextureView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** 流沙画不了时的原因（主题页的诊断框用）。有值就一直用静态渐变，重开 App 再试。 */
internal object SandLook {
    var bad by mutableStateOf("")
    fun diag(ctx: Context): String {
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        return "流沙没画出来，先用静态渐变：\n$bad\n${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · 安卓 ${android.os.Build.VERSION.RELEASE} · Amor $ver"
    }
}

/**
 * 渐变主题的背景：底下是静态渐变，上面是流沙，画出第一帧才淡进来；手机画不了就只剩静态渐变。
 * [playing] 看不见时停住（停着也留着最后那张）；[calm] 有内容压在上面（聊天、开着卡片）：沙走慢、退淡、一秒 30 帧。
 */
@Composable
internal fun SandSky(playing: Boolean, calm: Boolean) {
    val ctx = LocalContext.current
    val low = remember { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true }
    Box(Modifier.fillMaxSize().background(Skin.pageBrush)) {
        if (low || SandLook.bad.isNotEmpty()) return@Box
        val still = Toy.still()
        val den = LocalDensity.current.density
        // 小窗、分屏：旁边还有别的应用在用显卡，少画一些
        val small = remember(androidx.compose.ui.platform.LocalConfiguration.current) { generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()?.isInMultiWindowMode == true }
        var ready by remember { mutableStateOf(false) }
        val a by animateFloatAsState(if (ready) 1f else 0f, tween(460, easing = Curves.standard), label = "sandIn")
        val host = remember { SandHost(ctx.applicationContext, calm) { ready = true } }
        SideEffect { host.set(playing, calm, still, den, small) }
        LaunchedEffect(host) { snapshotFlow { Skin.pal }.collect { host.dye(Grad.labs(it)) } }
        DisposableEffect(host) { onDispose { host.stop() } }
        AndroidView(factory = { c -> TextureView(c).also { it.surfaceTextureListener = host } }, modifier = Modifier.fillMaxSize().alpha(a))
    }
}

/** 接住 TextureView 的表面，管渲染线程的生死。只在主线程上用。 */
private class SandHost(private val app: Context, calm0: Boolean, private val onReady: () -> Unit) : TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private var thread: SandThread? = null
    /** 正用着现在这块表面的那条，停了也记着，表面要等它放。 */
    private var last: SandThread? = null
    private var playing = true; private var calm = calm0; private var still = false; private var den = 3f; private var small = false
    private var lab = Grad.labs(Skin.pal)

    fun set(playing: Boolean, calm: Boolean, still: Boolean, den: Float, small: Boolean) {
        this.small = small; this.playing = playing; this.calm = calm; this.still = still; this.den = den; push()
    }
    fun dye(v: FloatArray) { lab = v; thread?.let { it.lab = v; it.redraw() } }
    private fun push() { thread?.let { it.playing = playing; it.calm = calm; it.still = still; it.small = small; if (it.den != den) { it.den = den; it.redraw() }; it.wake() } }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        stop()
        var me: SandThread? = null
        val t = SandThread(app, st, w, h, lab, den, calm,
            onFirst = { main.post { if (thread === me) onReady() } },
            onFail = { why -> main.post { if (thread === me) SandLook.bad = why } })
        me = t; thread = t; last = t; push(); t.start()
    }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { thread?.let { it.w = w; it.h = h; it.redraw() } }
    /** 表面交给画的那条线程，它画完手上这一帧自己放掉。返回 false 就是「我来放」。 */
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        stop()
        val t = last ?: return true; last = null
        if (t.leave()) return true
        // 它要是卡在驱动里出不来：三秒后替它放，放了它就醒
        main.postDelayed({ t.force() }, 3000)
        return false
    }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    /** 叫它停，不等它：省电、显卡忙的时候一帧能拖很久，界面线程等着就卡住了。 */
    fun stop() { thread?.finish(); thread = null }
}

/**
 * 画流沙的线程。每帧画完等显卡真的画完，量出这一帧花了多久：
 * 跟不上（45 帧平均超过 14ms）就先减沙，再降清晰度，再改成一秒 30 帧；到底了还是慢，就退回静态渐变。
 * 画面线程和它抢同一块显卡，它占满了整个界面都动不了（657 版小窗里没响应）：所以排在界面后面画，一帧没画完不交下一帧，
 * 连着三帧超过 80ms 当场减两档，不等凑够 45 帧。
 * 手机发热、开了省电、开着小窗也主动减：微热 30 帧、沙少四成，发烫沙减到一半以下，很烫就停住不动，凉下来接着走。
 */
private class SandThread(
    private val app: Context, private val surface: SurfaceTexture,
    @Volatile var w: Int, @Volatile var h: Int, @Volatile var lab: FloatArray, @Volatile var den: Float, @Volatile var calm: Boolean,
    private val onFirst: () -> Unit, private val onFail: (String) -> Unit,
) : Thread("sand-gl") {
    @Volatile var playing = true
    @Volatile var still = false
    @Volatile var small = false
    @Volatile private var dirty = true
    @Volatile private var quit = false
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") private val lock = Object()

    fun wake() = synchronized(lock) { lock.notifyAll() }
    fun redraw() { dirty = true; wake() }
    fun finish() { quit = true; wake() }
    private var done = false; private var left = false; private var freed = false
    /** 界面不要这块表面了。已经收完尾返回 true，由系统放；没收完就归这条线程放。 */
    fun leave(): Boolean = synchronized(lock) { left = true; done }
    fun force() = synchronized(lock) { if (!freed) { freed = true; runCatching { surface.release() } } }
    private fun rest(ns: Long) { if (ns > 500_000) synchronized(lock) { if (!quit) lock.wait(ns / 1_000_000, (ns % 1_000_000).toInt()) } }

    /** 0 正常，1 微热或省电，2 发烫，3 很烫。 */
    private fun heat(pm: PowerManager?): Int = runCatching {
        when {
            pm == null -> 0
            pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> 3
            pm.currentThermalStatus == PowerManager.THERMAL_STATUS_MODERATE -> 2
            pm.currentThermalStatus == PowerManager.THERMAL_STATUS_LIGHT || pm.isPowerSaveMode -> 1
            else -> 0
        }
    }.getOrDefault(0)

    override fun run() {
        var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY; var egl: EGLContext = EGL14.EGL_NO_CONTEXT; var surf: EGLSurface = EGL14.EGL_NO_SURFACE; var gpu = "显卡未知"
        try {
            // 界面自己的头几帧最重（也在编着色器），等它画稳了再开始，这会儿底下垫着静态渐变
            val from = System.nanoTime() + 700_000_000L
            while (!quit) { val left = from - System.nanoTime(); if (left <= 500_000) break; rest(left) }
            if (quit) return
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val ver = IntArray(2)
            check(dpy != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(dpy, ver, 0, ver, 1)) { "显卡初始化失败" }
            val cfgs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            val want = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(dpy, want, 0, cfgs, 0, 1, n, 0) && n[0] > 0) { "这台手机不支持 OpenGL ES 3" }
            // 能排队的显卡上排在界面后面（EGL_CONTEXT_PRIORITY_LOW_IMG），界面要画时先让
            val low = if (EGL14.eglQueryString(dpy, EGL14.EGL_EXTENSIONS).orEmpty().contains("EGL_IMG_context_priority")) intArrayOf(0x3100, 0x3103) else intArrayOf()
            egl = EGL14.eglCreateContext(dpy, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3) + low + intArrayOf(EGL14.EGL_NONE), 0)
            check(egl != EGL14.EGL_NO_CONTEXT) { "这台手机不支持 OpenGL ES 3" }
            surf = EGL14.eglCreateWindowSurface(dpy, cfgs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(surf != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(dpy, surf, surf, egl)) { "画面建不起来" }
            EGL14.eglSwapInterval(dpy, 0)
            gpu = "${GLES30.glGetString(GLES30.GL_RENDERER)} · ${GLES30.glGetString(GLES30.GL_VERSION)}"
            val gl = SandGl { name -> app.assets.open("sand/$name").bufferedReader().use { it.readText() } }
            gl.init()

            val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val size = IntArray(2)
            var time = 40.0; var wind = if (calm) .45f else 1f; var fade = if (calm) 1f else 0f
            var last = 0L; var first = true; var hot: Int; var warm = 0; var hotAt = 0L
            var level = Level.kept; var dust = Level.dust(level).toFloat(); var asked = 0
            var cap = 12_000; var easy = 0; var tries = 0; var drag = 0; var seen = 0; var count = 0; var spent = 0L; var skip = 30 // 开头那几十帧在编着色器，不算数
            while (!quit) {
                val now = System.nanoTime()
                if (now - hotAt > 3_000_000_000L) { warm = heat(pm); hotAt = now }
                hot = if (small) max(warm, 1) else warm
                val live = playing && hot < 3
                if (!live && !dirty && cap >= SandGl.FULL) {
                    // 停久了再回来从头走：秒数太大，沙的位置会算不细
                    if (time > 3600) time = 40.0
                    last = 0L; rest(if (playing) 1_000_000_000L else 60_000_000_000L); continue
                }
                dirty = false
                val dt = if (last == 0L) 0f else min(.064f, (now - last) / 1e9f); last = now
                val e = 1f - exp(-dt * 1.6f)
                fade += ((if (calm) 1f else 0f) - fade) * e
                wind += ((if (calm) .45f else 1f) * (if (still) .6f else 1f) - wind) * e
                if (live) time += dt * wind
                // 先放一点点沙探探路，连着三帧画得轻松就翻一倍，约半秒加满，加满才露出来
                val goal = min(min(Level.dust(level), cap), intArrayOf(SandGl.FULL, 520_000, 380_000, 380_000)[hot]).toFloat()
                dust = if (first || cap < SandGl.FULL || kotlin.math.abs(goal - dust) < 1500f) goal else dust + (goal - dust) * .05f // 沙是一点点少下去的

                // 降清晰度：画小一点，系统拉回整屏。表面大小变过要重新说一遍
                val sc = Level.scale(level); val ww = max(2, (w * sc).toInt()); val hh = max(2, (h * sc).toInt()); val key = ww * 16384 + hh
                if (key != asked) { if (sc < 1f || asked != 0) surface.setDefaultBufferSize(ww, hh); asked = key }
                EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_WIDTH, size, 0); EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_HEIGHT, size, 1)
                val pw = max(2, size[0]); val ph = max(2, size[1])
                gl.draw(pw, ph, den * pw / max(2, w), time, lab, fade, dust.toInt())
                val fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
                if (!EGL14.eglSwapBuffers(dpy, surf)) { check(quit) { "画面断了（${EGL14.eglGetError()}）" }; break }
                // 没画完就一直等：接着交下一帧只会越堆越多
                while (!quit && GLES30.glClientWaitSync(fence, GLES30.GL_SYNC_FLUSH_COMMANDS_BIT, 200_000_000L) == GLES30.GL_TIMEOUT_EXPIRED) Unit
                GLES30.glDeleteSync(fence)
                if (first) { first = false; val err = GLES30.glGetError(); check(err == 0) { "画第一帧出错（$err）" } }

                val cost = System.nanoTime() - now; val slow30 = calm || hot > 0 || level >= Level.HALF
                // 头两帧在编着色器，不算
                if (++seen > 2) drag = if (cost > 80_000_000L) drag + (if (cost > 400_000_000L) 3 else 1) else 0
                if (drag >= 3) {
                    check(level < Level.LAST) { "这台手机画流沙太吃力（一帧 ${cost / 1_000_000}ms）" }
                    level = min(level + (if (cost > 400_000_000L) 5 else 2), Level.LAST); Level.kept = level; drag = 0; seen = 0; count = 0; spent = 0; skip = 60; dust = Level.dust(level).toFloat()
                }
                if (cap < SandGl.FULL) {
                    tries++; easy = if (cost < 12_000_000L) easy + 1 else 0
                    if (easy >= 3 || tries >= 20) { cap = min(cap * 2, SandGl.FULL); easy = 0; tries = 0; if (cap == SandGl.FULL) onFirst() }
                }
                if (skip > 0) skip-- else { spent += cost; count++ }
                if (count == 45) {
                    val avg = spent / count; count = 0; spent = 0
                    if (avg > (if (slow30) 28_000_000L else 14_000_000L)) {
                        check(level < Level.LAST) { "这台手机画流沙太吃力（一帧 ${avg / 1_000_000}ms）" }
                        level++; Level.kept = level; skip = 60 // 等沙减到位再量
                    }
                }
                rest((if (slow30) 33_000_000L else 16_300_000L) - (System.nanoTime() - now))
            }
        } catch (e: Throwable) {
            if (!quit) onFail((e.message ?: e.javaClass.simpleName).trim().take(600) + "\n" + gpu)
        } finally {
            runCatching {
                if (dpy != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
                    if (egl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, egl)
                    EGL14.eglReleaseThread()
                }
            }
            if (synchronized(lock) { done = true; left }) force()
        }
    }

    /** 减到第几档：前四档只减沙，再两档降清晰度，最后一秒 30 帧。这次开着 App 就一直记着，不来回试。 */
    private object Level {
        const val HALF = 7; const val LAST = 7
        @Volatile var kept = 0
        fun dust(l: Int) = intArrayOf(SandGl.FULL, 700_000, 540_000, 380_000, 240_000)[min(l, 4)]
        fun scale(l: Int) = when { l <= 4 -> 1f; l == 5 -> .8f; else -> .65f }
    }
}
