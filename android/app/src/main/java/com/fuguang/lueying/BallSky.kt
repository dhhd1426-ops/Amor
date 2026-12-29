package com.fuguang.lueying

import android.app.ActivityManager
import android.content.Context
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 沙球画不了时的原因（「我的 › 语音」的诊断框用）。有值就一直用那张静止的沙球，重开 App 再试。 */
internal object BallLook {
    var bad by mutableStateOf("")
    /** 现在画多少粒、一帧多久（长按名字的浮窗里看）。 */
    var stat by mutableStateOf("")
    fun diag(ctx: Context): String {
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        return "语音页的沙球没画出来，先用静止的那张：\n$bad\n${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · 安卓 ${android.os.Build.VERSION.RELEASE} · Amor $ver"
    }
    /** 只有模拟器测试会打开：没有真显卡，再慢也接着画，好截图。 */
    @Volatile var tough = false
    /** 静止的那张有多宽：球的单位长度的几倍。 */
    const val STILL = 1.8667f
}

/**
 * 语音页中间的沙球。点开先是一张静止的沙球（和真的第一帧同一个样子），真的在后面备好、沙加满了再接上，所以点开就有、不占界面的显卡。
 * 球心就是这块画面的正中。
 */
@Composable
internal fun BallSky(inp: BallIn, unitPx: Float) {
    val ctx = LocalContext.current; val owner = LocalLifecycleOwner.current
    val low = remember { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true }
    var ready by remember { mutableStateOf(false) }
    val a by animateFloatAsState(if (ready) 1f else 0f, tween(260), label = "ballIn")
    var pic by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(Unit) { pic = withContext(Dispatchers.IO) { runCatching { ctx.assets.open("ball/still.webp").use { BitmapFactory.decodeStream(it) }?.asImageBitmap() }.getOrNull() } }
    Box(Modifier.fillMaxSize()) {
        if (a < 1f) Canvas(Modifier.fillMaxSize()) {
            val p = pic ?: return@Canvas; val w = (unitPx * BallLook.STILL).toInt()
            if (w > 0) drawImage(p, dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - w) / 2).toInt()), dstSize = IntSize(w, w), filterQuality = FilterQuality.Medium)
        }
        if (low || BallLook.bad.isNotEmpty()) return@Box
        val still = Toy.still()
        // 小窗、分屏：旁边还有别的应用在用显卡，少画一些
        val small = remember(LocalConfiguration.current) { generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()?.isInMultiWindowMode == true }
        var seen by remember { mutableStateOf(true) }
        DisposableEffect(owner) {
            val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) seen = false; if (e == Lifecycle.Event.ON_START) seen = true }
            owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
        }
        val host = remember { BallHost(ctx.applicationContext, inp) { ready = it } }
        SideEffect { host.set(seen, still, small) }
        DisposableEffect(host) { onDispose { host.stop() } }
        AndroidView(factory = { c -> TextureView(c).also { it.surfaceTextureListener = host } }, modifier = Modifier.fillMaxSize().alpha(a))
    }
}

/** 接住 TextureView 的表面，管渲染线程的生死，和流沙的 SandHost 同一套。只在主线程上用。 */
private class BallHost(private val app: Context, private val inp: BallIn, private val onReady: (Boolean) -> Unit) : TextureView.SurfaceTextureListener {
    private val main = Handler(Looper.getMainLooper())
    private var thread: BallThread? = null
    private var last: BallThread? = null
    private var playing = true; private var still = false; private var small = false

    fun set(playing: Boolean, still: Boolean, small: Boolean) { this.playing = playing; this.still = still; this.small = small; push() }
    private fun push() { thread?.let { it.playing = playing; it.still = still; it.small = small; it.wake() } }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        stop()
        var me: BallThread? = null
        val t = BallThread(app, inp, st, w, h,
            onFirst = { main.post { if (thread === me) onReady(true) } },
            onFail = { why -> main.post { if (thread === me) { BallLook.bad = why; onReady(false) } } })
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
    /** 叫它停，不等它：显卡忙的时候一帧能拖很久，界面线程等着就卡住了。 */
    fun stop() { thread?.finish(); thread = null }
}

/**
 * 画沙球的线程。让着界面的办法和流沙（SandThread）一样：排在界面后面画，一帧没画完不交下一帧，先放一点点沙探路再加满，
 * 慢了先减沙、再降清晰度、再一秒 30 帧，到底还慢就留着静止的那张；发热、省电、小窗也主动减。
 */
private class BallThread(
    private val app: Context, private val inp: BallIn, private val surface: SurfaceTexture, @Volatile var w: Int, @Volatile var h: Int,
    private val onFirst: () -> Unit, private val onFail: (String) -> Unit,
) : Thread("ball-gl") {
    @Volatile var playing = true
    @Volatile var still = false
    @Volatile var small = false
    @Volatile private var dirty = true
    @Volatile private var quit = false
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") private val lock = Object()
    private var done = false; private var left = false; private var freed = false

    fun wake() = synchronized(lock) { lock.notifyAll() }
    fun redraw() { dirty = true; wake() }
    fun finish() { quit = true; wake() }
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
            // 语音页从球里铺开要 0.46 秒，等它铺完再开始抢显卡
            val from = System.nanoTime() + 480_000_000L
            while (!quit) { val gap = from - System.nanoTime(); if (gap <= 500_000) break; rest(gap) }
            if (quit) return
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val ver = IntArray(2)
            check(dpy != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(dpy, ver, 0, ver, 1)) { "显卡初始化失败" }
            val cfgs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            fun pick(depth: Int) = EGL14.eglChooseConfig(dpy, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, depth, EGL14.EGL_NONE), 0, cfgs, 0, 1, n, 0) && n[0] > 0
            check(pick(24) || pick(16)) { "这台手机不支持 OpenGL ES 3" }
            // 能排队的显卡上排在界面后面（EGL_CONTEXT_PRIORITY_LOW_IMG），界面要画时先让
            val low = if (EGL14.eglQueryString(dpy, EGL14.EGL_EXTENSIONS).orEmpty().contains("EGL_IMG_context_priority")) intArrayOf(0x3100, 0x3103) else intArrayOf()
            egl = EGL14.eglCreateContext(dpy, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3) + low + intArrayOf(EGL14.EGL_NONE), 0)
            check(egl != EGL14.EGL_NO_CONTEXT) { "这台手机不支持 OpenGL ES 3" }
            surf = EGL14.eglCreateWindowSurface(dpy, cfgs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(surf != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(dpy, surf, surf, egl)) { "画面建不起来" }
            EGL14.eglSwapInterval(dpy, 0)
            gpu = "${GLES30.glGetString(GLES30.GL_RENDERER)} · ${GLES30.glGetString(GLES30.GL_VERSION)}"
            val gl = BallGl({ name -> app.assets.open("ball/$name").bufferedReader().use { it.readText() } }, inp)
            gl.init()

            val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val size = IntArray(2)
            var last = 0L; var first = true; var warm = 0; var hotAt = 0L
            var level = if (BallLook.tough) Level.LAST else Level.kept; var dust = Level.dust(level).toFloat(); var asked = 0
            var cap = if (BallLook.tough) 120_000 else 12_000; var easy = 0; var tries = 0; var drag = 0; var seen = 0; var count = 0; var spent = 0L; var skip = if (BallLook.tough) 0 else 30 // 开头那几十帧在编着色器，不算数
            while (!quit) {
                val now = System.nanoTime()
                if (now - hotAt > 3_000_000_000L) { warm = heat(pm); hotAt = now }
                val hot = if (small) max(warm, 1) else warm
                val live = playing && hot < 3 && inp.unit > 0f
                if (!live && !(dirty && inp.unit > 0f) && !(cap < BallGl.FULL && playing && inp.unit > 0f)) { last = 0L; rest(if (playing) 200_000_000L else 60_000_000_000L); continue }
                dirty = false
                // 加满之前时间不走：露出来时和垫着的那张同一个样子
                val dt = if (last == 0L || cap < BallGl.FULL || !live) 1e-5f else min(.034f, (now - last) / 1e9f); last = now
                val goal = min(min(Level.dust(level), cap), intArrayOf(BallGl.FULL, 540_000, 380_000, 380_000)[hot]).toFloat()
                dust = if (first || cap < BallGl.FULL || kotlin.math.abs(goal - dust) < 1500f) goal else dust + (goal - dust) * .05f // 沙是一点点少下去的

                // 大屏画面最多约 320 万像素，慢了再小；系统拉回整屏
                val sc = Level.scale(level) * min(1f, sqrt(3_200_000f / max(1f, w.toFloat() * h))); val ww = max(2, (w * sc).toInt()); val hh = max(2, (h * sc).toInt()); val key = ww * 16384 + hh
                if (key != asked) { surface.setDefaultBufferSize(ww, hh); asked = key }
                EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_WIDTH, size, 0); EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_HEIGHT, size, 1)
                val pw = max(2, size[0]); val ph = max(2, size[1])
                gl.draw(pw, ph, pw / max(2f, w.toFloat()), dt, dust.toInt(), if (still) .6f else 1f)
                val fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
                if (!EGL14.eglSwapBuffers(dpy, surf)) { check(quit) { "画面断了（${EGL14.eglGetError()}）" }; break }
                // 没画完就一直等：接着交下一帧只会越堆越多
                while (!quit && GLES30.glClientWaitSync(fence, GLES30.GL_SYNC_FLUSH_COMMANDS_BIT, 200_000_000L) == GLES30.GL_TIMEOUT_EXPIRED) Unit
                GLES30.glDeleteSync(fence)
                if (first) { first = false; val err = GLES30.glGetError(); check(err == 0) { "画第一帧出错（$err）" } }

                val cost = System.nanoTime() - now; val slow30 = hot > 0 || level >= Level.HALF
                // 头两帧在编着色器，不算
                if (++seen > 2) drag = if (cost > 80_000_000L) drag + (if (cost > 400_000_000L) 3 else 1) else 0
                if (drag >= 3) {
                    check(level < Level.LAST || BallLook.tough) { "这台手机画沙球太吃力（一帧 ${cost / 1_000_000}ms）" }
                    level = min(level + (if (cost > 400_000_000L) 5 else 2), Level.LAST); Level.kept = level; drag = 0; seen = 0; count = 0; spent = 0; skip = 60; dust = Level.dust(level).toFloat()
                }
                if (cap < BallGl.FULL) {
                    tries++; easy = if (cost < 12_000_000L) easy + 1 else 0
                    if (easy >= 3 || tries >= (if (BallLook.tough) 1 else 20)) { cap = if (cap * 2 >= Level.dust(level)) BallGl.FULL else cap * 2; // 这一档的沙放够了就算满
                        easy = 0; tries = 0; if (cap == BallGl.FULL) onFirst() }
                }
                if (skip > 0) skip-- else { spent += cost; count++ }
                if (count == 45 || BallLook.tough && count > 0) {
                    val avg = spent / count; count = 0; spent = 0
                    BallLook.stat = "沙球 ${dust.toInt() / 10_000} 万粒 ${pw}×$ph 一帧 %.1fms".format(avg / 1e6)
                    if (avg > (if (slow30) 28_000_000L else 14_000_000L)) {
                        check(level < Level.LAST || BallLook.tough) { "这台手机画沙球太吃力（一帧 ${avg / 1_000_000}ms）" }
                        level = min(level + 1, Level.LAST); Level.kept = level; skip = 60 // 等沙减到位再量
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
        fun dust(l: Int) = intArrayOf(BallGl.FULL, 720_000, 540_000, 380_000, 240_000)[min(l, 4)]
        fun scale(l: Int) = when { l <= 4 -> 1f; l == 5 -> .8f; else -> .65f }
    }
}
