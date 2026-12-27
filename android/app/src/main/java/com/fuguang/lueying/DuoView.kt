package com.fuguang.lueying

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.database.ContentObserver
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.graphics.PathParser
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 拿手上这台的操控页（原型 Xo9MTQTXF9uYcrFaV2f3Tz）：主机的屏幕嵌在中间，上面一行机器名、诊断和总开关，下面一排返回、桌面、最近任务、传图、静音、全屏。
 * 全屏时只留一个退出按钮，手势归主机：侧滑返回，底边上滑回桌面，上滑停一下是最近任务；系统栏藏着，头一次上滑只会露出小白条，再滑一次才回这台的桌面。
 * 连接在 [DuoStay]，这一页关掉、切走都不断。
 */
class DuoView : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var head: LinearLayout
    private lateinit var keys: LinearLayout
    private lateinit var box: FrameLayout
    private lateinit var lens: FrameLayout
    private lateinit var view: TextureView
    private lateinit var wait: LinearLayout
    private lateinit var ring: ProgressBar
    private lateinit var waitText: TextView
    private lateinit var title: TextView
    private lateinit var mute: Glyph
    private lateinit var way: Glyph
    private lateinit var tog: Tog
    private lateinit var look: TextView
    private lateinit var exit: FrameLayout
    private lateinit var bubble: FrameLayout
    private var surface: Surface? = null
    private var full = false
    private var p = 0f      // 0 嵌着，1 全屏
    private var pull = 0f   // 上滑时画面跟着手指缩一点
    private var round = 0f
    private var move: android.animation.ValueAnimator? = null
    private var top = 0
    private var bottom = 0

    private fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()
    private val slow = PathInterpolator(.05f, .7f, .1f, 1f)   // 进：decel
    private val std = PathInterpolator(.2f, 0f, 0f, 1f)

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Duo.init(this)
        measure()
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 系统常把应用压在 60 赫兹，画面动着的时候要跑屏幕最快的那档（见 stir）
        @Suppress("DEPRECATION") windowManager.defaultDisplay.let { d ->
            val m = d.mode; val top = d.supportedModes.filter { it.physicalWidth == m.physicalWidth && it.physicalHeight == m.physicalHeight }.maxByOrNull { it.refreshRate }
            fast = top?.modeId ?: 0
        }
        root = FrameLayout(this).apply { setBackgroundColor(GROUND) }
        view = TextureView(this).apply {
            if (Build.VERSION.SDK_INT >= 35) requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH   // 安卓 15 起各个视图自己报要多快
            setOnTouchListener { v, e ->
                // 手指的位置来了就发，不等下一次屏幕刷新
                if (e.actionMasked == MotionEvent.ACTION_DOWN) v.requestUnbufferedDispatch(e)
                stir(true)
                touch(e); true
            }
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { surface = Surface(t); if (on) DuoStay.show(surface) }
                override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureUpdated(t: SurfaceTexture) { DuoStay.drawn.incrementAndGet(); stir(false) }
                override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { DuoStay.show(null); surface?.release(); surface = null; return true }
            }
        }
        ring = ProgressBar(this).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }
        waitText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER; setPadding(dp(30f), dp(14f), dp(30f), 0) }
        wait = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(0xE00A0B10.toInt()); isClickable = true
            addView(ring, LinearLayout.LayoutParams(dp(34f), dp(34f))); addView(waitText, LinearLayout.LayoutParams(-2, -2))
            look = pill("诊断", 0x24FFFFFF, INK) { DuoDiagView.open(this@DuoView) }
            addView(look, LinearLayout.LayoutParams(-2, dp(44f)).apply { topMargin = dp(18f) })
            setOnClickListener { if (DuoStay.phase == "fail") DuoStay.me?.retry() }
        }
        box = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK); clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, round) }
            addView(view, FrameLayout.LayoutParams(-1, -1)); addView(wait, FrameLayout.LayoutParams(-1, -1))
        }
        head(); keys(); exit(); bubble()
        root.addView(head); root.addView(keys)
        // 嵌着时画面是缩小了画的，字会发虚：外面套一层，缩完再把边缘提清楚
        lens = FrameLayout(this).apply { addView(box, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)) }
        root.addView(lens, FrameLayout.LayoutParams(-1, -1))
        root.addView(bubble, FrameLayout.LayoutParams(dp(44f), dp(44f)))
        root.addView(exit, FrameLayout.LayoutParams(dp(44f), dp(44f), Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = dp(10f) })
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        root.setOnApplyWindowInsetsListener { _, i ->
            if (Build.VERSION.SDK_INT >= 30) i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { top = it.top; bottom = it.bottom }
            else @Suppress("DEPRECATION") { top = i.stableInsetTop; bottom = i.stableInsetBottom }
            place(); i
        }
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) root.post { place() } }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { sysBack() }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        DuoStay.go(this)
    }

    /**
     * 主机的虚拟屏照这台的整屏尺寸开，竖着算，上下各去掉圆角、前摄和小白条占的地方：虚拟屏没有系统栏，
     * 应用会把字一直画到四个角，到这台的圆屏上就被切掉。空出来的两条由 [edge] 接着画面的颜色铺满。
     */
    private fun measure() {
        val m = resources.displayMetrics
        val (w, h) = if (Build.VERSION.SDK_INT >= 30) windowManager.maximumWindowMetrics.bounds.let { it.width() to it.height() } else m.widthPixels to m.heightPixels
        // 横着打开时量不准，用上次的
        if (w > h && Duo.get("bars").isNotEmpty()) return
        var t = 0; var b = 0
        if (Build.VERSION.SDK_INT >= 30 && w <= h) {
            val i = windowManager.currentWindowMetrics.windowInsets
            // 圆角比系统栏还深的，按离边 16dp 的字刚好不被切到算
            fun deep(at: Int): Int {
                val r = (if (Build.VERSION.SDK_INT >= 31) i.getRoundedCorner(at)?.radius else null)?.toFloat() ?: return 0
                val d = r - dp(16f); return if (d <= 0) 0 else (r - kotlin.math.sqrt(r * r - d * d)).roundToInt()
            }
            i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { t = max(it.top, deep(0)); b = max(it.bottom, deep(3)) }   // 0 左上、3 左下
            t = min(t, h / 10); b = min(b, h / 10)
        }
        Duo.put("bars", "$t,$b")
        Duo.put("size", "${min(w, h) and -8},${(max(w, h) - t - b) and -8},${m.densityDpi}")
    }

    private var on = false
    private var opened = false
    override fun onStart() {
        super.onStart()
        on = true; DuoStay.face = this; stir(true)
        // 后台时被系统关掉过就接着连；是点了断开的，这一页也就完了
        if (DuoStay.me == null && opened) { if (!Duo.hold) { finish(); return }; DuoStay.go(this) }
        opened = true
        DuoStay.me?.see(true); surface?.let { DuoStay.show(it) }
        sync()
        // 在哪儿截的图都行，切回来就问要不要传
        contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, eye)
        root.postDelayed(peek, 500)
    }

    override fun onStop() {
        on = false; if (DuoStay.face === this) DuoStay.face = null
        DuoStay.show(null); DuoStay.me?.see(false)
        contentResolver.unregisterContentObserver(eye); root.removeCallbacks(peek); unshot()
        super.onStop()
    }

    override fun onDestroy() { if (isFinishing && DuoStay.phase == "fail") DuoStay.stop(this); super.onDestroy() }

    override fun onWindowFocusChanged(on: Boolean) { super.onWindowFocusChanged(on); if (on) bars() }

    private fun bars() {
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (full) hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
        } else @Suppress("DEPRECATION") run {
            val base = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            window.decorView.systemUiVisibility = if (full) base or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION else base
        }
    }

    @Deprecated("安卓 13 以前走这里") override fun onBackPressed() = sysBack()

    // ---- DuoStay 叫的 ----

    /** 连接状态、画面尺寸、有没有声变了。 */
    fun sync() {
        title.text = Duo.peer
        way.set(if (DuoStay.wired) USB else WIFI, MUTE); way.visibility = if (DuoStay.phase == "on") View.VISIBLE else View.GONE; way.contentDescription = if (DuoStay.wired) "数据线" else "无线"
        mute.set(if (DuoStay.quiet) MUTED else SOUND, if (DuoStay.quiet) ACCENT else INK); mute.contentDescription = if (DuoStay.quiet) "打开声音" else "静音"
        when (DuoStay.phase) {
            "go" -> cover("正在连接", true)
            "lost" -> cover("正在重连" + DuoStay.why.let { if (it.isEmpty()) "" else "\n$it" }, true)
            "fail" -> cover(DuoStay.why + "\n\n点一下再试", false)
        }
        turn(); place()
    }

    /** 新画面出来了。 */
    fun shown() { wait.animate().alpha(0f).setDuration(220).withEndAction { if (DuoStay.phase == "on" || DuoStay.phase == "go") wait.visibility = View.GONE } }

    /** 断开了，不管是哪边点的。 */
    fun over() { finish() }

    private fun cover(s: String, spin: Boolean) {
        wait.animate().cancel(); wait.visibility = View.VISIBLE; wait.alpha = 1f
        look.visibility = if (DuoStay.phase == "go") View.GONE else View.VISIBLE
        waitText.text = s; ring.visibility = if (spin) View.VISIBLE else View.GONE
    }

    // ---- 摆放 ----

    /** 画面按全屏的大小排好，嵌着时整块缩小，全屏时放回原样：来回切不重排，触摸坐标也不用另算。 */
    private fun place() {
        val w = root.width.toFloat(); val h = root.height.toFloat()
        if (w == 0f || h == 0f) return
        val size = Duo.get("size").split(',').mapNotNull { it.toFloatOrNull() }
        val sw = if (DuoStay.vw > 0) DuoStay.vw.toFloat() else size.getOrElse(0) { w }; val sh = if (DuoStay.vh > 0) DuoStay.vh.toFloat() else size.getOrElse(1) { h }
        val k = min(w / sw, h / sh); val bw = sw * k; val bh = sh * k
        (box.layoutParams as FrameLayout.LayoutParams).let { l -> if (l.width != bw.roundToInt() || l.height != bh.roundToInt()) { l.width = bw.roundToInt(); l.height = bh.roundToInt(); box.requestLayout() } }
        (head.layoutParams as FrameLayout.LayoutParams).let { if (it.topMargin != top + dp(4f)) { it.topMargin = top + dp(4f); head.requestLayout() } }
        (keys.layoutParams as FrameLayout.LayoutParams).let { if (it.bottomMargin != bottom + dp(8f)) { it.bottomMargin = bottom + dp(8f); keys.requestLayout() } }
        // 竖着全屏时上下留的不一样高，空出来的按那个比例分
        val sink = if (h > w) Duo.get("bars").split(',').mapNotNull { it.toFloatOrNull() }.let { if (it.size == 2 && it[0] + it[1] > 0) (h - bh) * (it[0] / (it[0] + it[1]) - .5f) else 0f } else 0f
        val y0 = top + dp(60f); val y1 = h - bottom - dp(80f)
        val s = min(1f, min((y1 - y0) / bh, (w - dp(28f)) / bw)).coerceAtLeast(.1f)
        val z = (s + (1 - s) * p) * (1 - pull)
        box.scaleX = z; box.scaleY = z
        box.translationY = ((y0 + y1) / 2 - h / 2) * (1 - p) + sink * p - pull * h * .25f
        round = dp(26f) / z * max(1 - p, min(1f, pull * 8)); box.invalidateOutline()
        val lit = p * (1 - min(1f, pull * 8))
        if (lit > 0f) edge(w / 2 - bw * z / 2, h / 2 + box.translationY - bh * z / 2, bw * z, bh * z, lit) else crisp(pull == 0f && z < .98f)
        head.alpha = 1 - p; keys.alpha = 1 - p
        val v = if (p >= 1f) View.INVISIBLE else View.VISIBLE
        head.visibility = v; keys.visibility = v
        root.setBackgroundColor(if (p >= 1f) Color.BLACK else GROUND)
        exit.alpha = p * (if (hot) 1f else .6f); exit.visibility = if (p > 0f) View.VISIBLE else View.GONE
    }

    private var clear = false
    private var edged = false
    /** 只在嵌着、停稳时开：全屏是一个点对一个点，不用也不该再动。提得有上下限，不会出白边。安卓 13 以下没有这个。 */
    private fun crisp(v: Boolean) {
        if (Build.VERSION.SDK_INT < 33 || clear == v && !edged) return
        clear = v; edged = false
        lens.setRenderEffect(if (v) runCatching { android.graphics.RenderEffect.createRuntimeShaderEffect(android.graphics.RuntimeShader(CRISP), "img") }.getOrNull() else null)
    }

    /** 全屏时画面外空着的边：把画面最外一圈的颜色抹开接着铺，看着像应用自己画到了头。安卓 13 以下就是黑的。 */
    private fun edge(l: Float, t: Float, w: Float, h: Float, a: Float) {
        if (Build.VERSION.SDK_INT < 33) return
        edged = true
        lens.setRenderEffect(runCatching {
            val s = (rim as? android.graphics.RuntimeShader) ?: android.graphics.RuntimeShader(EDGE).also { rim = it }
            s.setFloatUniform("box", l, t, l + w, t + h); s.setFloatUniform("lit", a)
            android.graphics.RenderEffect.createRuntimeShaderEffect(s, "img")
        }.getOrNull())
    }
    private var rim: Any? = null

    /** 横着的应用（游戏）全屏时把手机也横过来。 */
    private fun turn() { requestedOrientation = if (full && DuoStay.vw > DuoStay.vh) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }

    private fun full(v: Boolean) {
        if (full == v) return
        full = v; bars()
        turn()
        if (v) warm()
        move?.cancel()
        move = android.animation.ValueAnimator.ofFloat(p, if (v) 1f else 0f).apply {
            duration = if (v) 420 else 340; interpolator = if (v) slow else std
            addUpdateListener { p = it.animatedValue as Float; place() }
            start()
        }
    }

    // ---- 操作 ----

    // 省电：动着才跑最快的刷新率，停两秒半就交还给系统；两分钟没人碰、画面也没怎么动，屏幕照系统的时间自己熄
    private var fast = 0
    private var last = 0L      // 上一帧或上一次碰
    private var used = 0L      // 上一次真的在用：碰过，或者画面连着动
    private var frames = 0
    private var quick = false
    private val calm = object : Runnable {
        override fun run() {
            val now = android.os.SystemClock.uptimeMillis()
            if (quick) {
                if (now - last < 2500) { root.postDelayed(this, 2500 - (now - last)); return }
                quick = false; rate(0)
            }
            if (now - used < 120_000) root.postDelayed(this, 120_000 - (now - used)) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    private fun rate(id: Int) { if (window.attributes.preferredDisplayModeId != id) window.attributes = window.attributes.apply { preferredDisplayModeId = id } }

    /** 有新画面，或者手指在动（[hand]）。桌面时钟一分钟跳一下，那种不算在用。 */
    private fun stir(hand: Boolean) {
        last = android.os.SystemClock.uptimeMillis()
        if (!quick) { quick = true; frames = 0; rate(fast); root.removeCallbacks(calm); root.postDelayed(calm, 2500) }
        if (!hand && ++frames % 30 == 0) DuoStay.panel = view.display?.refreshRate?.roundToInt() ?: 0
        if (!hand && frames < 90) return
        used = last; window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun touch(e: MotionEvent) {
        val vw = DuoStay.vw; val vh = DuoStay.vh; val l = DuoStay.me ?: return
        if (vw == 0 || view.width == 0) return
        val kx = vw / view.width.toFloat(); val ky = vh / view.height.toFloat()
        fun one(i: Int, act: Int) {
            val b = ByteBuffer.allocate(32)
            b.put(2).put(act.toByte()).putLong(e.getPointerId(i).toLong())
            b.putInt((e.getX(i) * kx).roundToInt().coerceIn(0, vw - 1)).putInt((e.getY(i) * ky).roundToInt().coerceIn(0, vh - 1)).putShort(vw.toShort()).putShort(vh.toShort())
            b.putShort((if (act == MotionEvent.ACTION_UP) 0 else (e.getPressure(i).coerceIn(.01f, 1f) * 65535).toInt()).toShort()).putInt(0).putInt(0)
            l.send(b.array())
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> one(e.actionIndex, MotionEvent.ACTION_DOWN)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> one(e.actionIndex, MotionEvent.ACTION_UP)
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) one(i, MotionEvent.ACTION_MOVE)
            MotionEvent.ACTION_CANCEL -> for (i in 0 until e.pointerCount) one(i, MotionEvent.ACTION_UP)
        }
    }

    private fun back() { DuoStay.me?.send(byteArrayOf(4, 0)); DuoStay.me?.send(byteArrayOf(4, 1)) }
    /** 这台自己的返回手势：全屏时给主机，平时是离开这一页。 */
    private fun sysBack() { if (sheet != null) unask() else if (full) back() else finish() }
    private fun buzz() = root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

    // 全屏时从边上起手的：1 左、2 右、3 底。没滑起来就当普通点按还给画面
    private var edge = 0
    private var x0 = 0f
    private var y0 = 0f
    private var first: MotionEvent? = null
    private var went = false
    private var held = false
    private var left = 0L
    private val hold = Runnable { held = true; buzz(); DuoStay.me?.say("recents"); settle() }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            edge = 0
            if (full && p > .9f && !(e.x >= exit.x - dp(4f) && e.x <= exit.x + exit.width + dp(4f) && e.y >= exit.y && e.y <= exit.y + exit.height)) {
                edge = when { e.y > root.height - dp(26f) -> 3; e.x < dp(20f) -> 1; e.x > root.width - dp(20f) -> 2; else -> 0 }
                x0 = e.x; y0 = e.y; went = false; held = false
                first?.recycle(); first = MotionEvent.obtain(e)
            }
        }
        if (edge == 0) return super.dispatchTouchEvent(e)
        val slop = dp(8f)
        val dx = if (edge == 2) x0 - e.x else e.x - x0; val dy = y0 - e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!went) {
                    val along = if (edge == 3) dy else dx; val across = if (edge == 3) abs(e.x - x0) else abs(dy)
                    if (across > slop && across > along * 1.4f) { give(); return super.dispatchTouchEvent(e) }   // 顺着边滑的，还给画面
                    if (along > slop) went = true
                }
                if (went && !held) if (edge == 3) {
                    val was = pull; pull = min(.24f, max(0f, dy) / root.height * .5f); place()
                    if (abs(pull - was) * root.height > dp(1f)) { root.removeCallbacks(hold); if (dy > dp(70f)) root.postDelayed(hold, 240) }
                } else tug(dx, y0)
            }
            MotionEvent.ACTION_UP -> {
                root.removeCallbacks(hold)
                if (!went) { give(); return super.dispatchTouchEvent(e) }
                if (edge == 3) { if (!held) { if (dy > dp(36f)) { left = System.currentTimeMillis(); DuoStay.me?.say("home") }; settle() } }
                else { if (dx > dp(40f)) back(); letGo() }
                edge = 0
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> { root.removeCallbacks(hold); settle(); letGo(); if (e.actionMasked == MotionEvent.ACTION_CANCEL) edge = 0 else held = true }
        }
        return true
    }

    private fun give() { edge = 0; first?.let { super.dispatchTouchEvent(it) } }

    /** 上滑松手：画面弹回原处。 */
    private fun settle() {
        if (pull == 0f) return
        android.animation.ValueAnimator.ofFloat(pull, 0f).apply { duration = 280; interpolator = slow; addUpdateListener { pull = it.animatedValue as Float; place() }; start() }
    }

    /** 侧滑：箭头跟着手指出来，到位了变色、轻震一下。 */
    private fun tug(d: Float, y: Float) {
        bubble.animate().cancel()
        val q = min(1f, max(0f, d) / dp(64f)); val out = dp(62f) * (1 - (1 - q) * (1 - q))
        bubble.y = y - bubble.height / 2f
        bubble.x = if (edge == 2) root.width + dp(2f) - out else out - dp(46f)
        bubble.alpha = min(1f, d / dp(24f)); bubble.scaleX = .7f + .3f * q; bubble.scaleY = bubble.scaleX
        val go = d > dp(40f); val g = bubble.getChildAt(0) as Glyph
        if (go && g.tint != ACCENT) buzz()
        g.set(BACK, if (go) ACCENT else INK)
    }

    private fun letGo() { bubble.animate().alpha(0f).scaleX(.7f).scaleY(.7f).setDuration(200).setInterpolator(std) }

    /** 真的切走了：头一次上滑已经让主机回了桌面，把刚才那个应用还原，回来还是它。 */
    override fun onUserLeaveHint() { if (System.currentTimeMillis() - left < 3500) DuoStay.me?.say("undo"); left = 0; super.onUserLeaveHint() }

    // ---- 总开关 ----

    private var sheet: FrameLayout? = null
    private var busy = false

    /** 关：三星上还开着应用时，先说清楚哪些会一起关。 */
    private fun power() {
        if (busy) return
        if (DuoStay.phase != "on" && DuoStay.phase != "lost") return off()
        busy = true
        thread(name = "duo-ask") {
            val a = DuoStay.apps()
            runOnUiThread {
                busy = false
                if (a != null && a.isEmpty()) off()
                else ask(Duo.peer + if (a == null) " 上开着的应用会一起关" else " 上的 " + a.take(4).joinToString("、") + if (a.size > 4) " 等 ${a.size} 个应用会一起关" else " 会一起关")
            }
        }
    }

    private fun off() { unask(); tog.set(false); root.postDelayed({ if (DuoStay.me == null) finish(); DuoStay.stop(this) }, 200) }

    private fun ask(s: String) {
        if (sheet != null || isFinishing) return
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24f), dp(24f), dp(24f), dp(20f)); isClickable = true
            background = GradientDrawable().apply { cornerRadius = dp(28f).toFloat(); setColor(0xFF252528.toInt()) }
            addView(TextView(context).apply { text = s; textSize = 17f; setTextColor(INK); setLineSpacing(0f, 1.2f); paint.isFakeBoldText = true })
            addView(LinearLayout(context).apply {
                addView(pill("取消", 0xFF3A3A3E.toInt(), INK) { unask() }, LinearLayout.LayoutParams(0, dp(50f), 1f).apply { marginEnd = dp(10f) })
                addView(pill("关掉", ACCENT, 0xFF2A1D14.toInt()) { off() }, LinearLayout.LayoutParams(0, dp(50f), 1f))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20f) })
        }
        sheet = FrameLayout(this).apply {
            setBackgroundColor(0x99000000.toInt()); alpha = 0f; setOnClickListener { unask() }
            addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(10f), 0, dp(10f), bottom + dp(14f)) })
        }.also { root.addView(it, FrameLayout.LayoutParams(-1, -1)); it.animate().alpha(1f).setDuration(220) }
        box.translationY = dp(220f).toFloat(); box.animate().translationY(0f).setDuration(420).setInterpolator(slow)
    }

    private fun unask() {
        val s = sheet ?: return; sheet = null
        s.isClickable = false
        s.getChildAt(0).animate().translationY(dp(220f).toFloat()).setDuration(240).setInterpolator(std)
        s.animate().alpha(0f).setDuration(240).withEndAction { root.removeView(s) }
    }

    // ---- 传图 ----

    private val images get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    /** 从这台的相册里挑一张。头一次顺便问能不能看相册：允许了，截完图才能直接弹出缩略图；不允许也照样能挑。 */
    private fun pick() {
        if (checkSelfPermission(images) != PackageManager.PERMISSION_GRANTED && Duo.get("asked-images").isEmpty()) { Duo.put("asked-images", "1"); requestPermissions(arrayOf(images), 2) }
        else choose()
    }
    override fun onRequestPermissionsResult(code: Int, p: Array<String>, r: IntArray) { super.onRequestPermissionsResult(code, p, r); if (code == 2) choose() }
    @Suppress("DEPRECATION")
    private fun choose() {
        val old = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        if (Build.VERSION.SDK_INT < 33 || runCatching { startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), 3) }.isFailure) runCatching { startActivityForResult(old, 3) }
    }
    @Deprecated("普通 Activity 只有这个") override fun onActivityResult(code: Int, res: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(code, res, d); if (code == 3) d?.data?.let { give(it) } }

    private fun give(u: Uri) {
        tip("正在传", 20_000)
        thread(name = "duo-give") {
            val r = runCatching { DuoStay.give(this, u) }
            // 粘没粘进去那边不会回话，所以两种情况都告诉他图在哪
            runOnUiThread { tip(r.fold({ if (it) "传过去了，没贴上就从相册选" else "存进三星相册了" }, { "没传过去：" + DuoHost.why(it) }), 2600) }
        }
    }

    private var shot: FrameLayout? = null
    private var seen = 0L
    private val eye = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) { root.removeCallbacks(peek); root.postDelayed(peek, 350) } }

    /** 一分钟内新截的图：左下角弹个缩略图，点一下就传。 */
    private val peek = Runnable {
        if (!on || DuoStay.phase != "on" || checkSelfPermission(images) != PackageManager.PERMISSION_GRANTED) return@Runnable
        thread(name = "duo-peek") {
            val got = runCatching {
                contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
                    "${MediaStore.Images.Media.DATE_ADDED} > ? AND (${MediaStore.Images.Media.RELATIVE_PATH} LIKE '%creenshot%' OR ${MediaStore.Images.Media.DISPLAY_NAME} LIKE '%creenshot%' OR ${MediaStore.Images.Media.RELATIVE_PATH} LIKE '%截屏%')",
                    arrayOf("${System.currentTimeMillis() / 1000 - 60}"), "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC")
                    ?.use { c -> if (c.moveToFirst()) c.getLong(0).takeIf { it != seen } else null }
                    ?.let { id -> val u = android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id); Triple(id, u, contentResolver.loadThumbnail(u, android.util.Size(dp(148f), dp(236f)), null)) }
            }.getOrNull() ?: return@thread
            runOnUiThread { if (on && got.first != seen) { seen = got.first; show(got.second, got.third) } }
        }
    }
    private val fade = Runnable { unshot() }

    private fun show(u: Uri, b: android.graphics.Bitmap) {
        unshot()
        val s = FrameLayout(this).apply {
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f)); elevation = dp(10f).toFloat(); contentDescription = "把截图传过去"
            background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat(); setColor(Color.WHITE) }
            addView(android.widget.ImageView(context).apply {
                setImageBitmap(b); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(13f).toFloat()) }
            }, FrameLayout.LayoutParams(-1, -1))
            addView(Glyph(context).apply { set(PUT, 0xFF2A1D14.toInt()); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ACCENT) } }, FrameLayout.LayoutParams(dp(30f), dp(30f), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(4f), dp(4f), 0) })
            press(this)
            setOnClickListener {
                shot = null; isClickable = false; root.removeCallbacks(fade)
                // 飞进画面里
                animate().x(root.width / 2f - width / 2f).y(root.height * .62f).scaleX(.4f).scaleY(.4f).alpha(0f).setDuration(380).setInterpolator(std).withEndAction { root.removeView(this) }
                give(u)
            }
        }
        shot = s
        root.addView(s, FrameLayout.LayoutParams(dp(74f), dp(118f), Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(22f), 0, 0, bottom + dp(90f)) })
        s.translationX = -dp(110f).toFloat(); s.animate().translationX(0f).setDuration(420).setInterpolator(slow)
        root.postDelayed(fade, 8000)
    }

    private fun unshot() { root.removeCallbacks(fade); val s = shot ?: return; shot = null; s.isClickable = false; s.animate().translationX(-dp(110f).toFloat()).setDuration(240).setInterpolator(std).withEndAction { root.removeView(s) } }

    private var note: TextView? = null
    private val hush = Runnable { note?.let { n -> note = null; n.animate().alpha(0f).setDuration(200).withEndAction { root.removeView(n) } } }
    private fun tip(s: String, ms: Long) {
        root.removeCallbacks(hush); root.postDelayed(hush, ms)
        note?.let { it.text = s; return }
        note = TextView(this).apply {
            text = s; textSize = 14f; setTextColor(INK); setPadding(dp(20f), dp(11f), dp(20f), dp(11f)); alpha = 0f; translationY = dp(12f).toFloat(); elevation = dp(8f).toFloat()
            background = GradientDrawable().apply { cornerRadius = dp(22f).toFloat(); setColor(0xF22F3136.toInt()) }
        }.also { root.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(24f), 0, dp(24f), bottom + dp(84f)) }); it.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(slow) }
    }

    // ---- 部件 ----

    private fun pill(s: String, fill: Int, ink: Int, act: () -> Unit) = TextView(this).apply {
        text = s; textSize = 15.5f; setTextColor(ink); gravity = Gravity.CENTER; isClickable = true; setPadding(dp(24f), 0, dp(24f), 0)
        background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { cornerRadius = dp(25f).toFloat(); setColor(fill) }, null)
        press(this); setOnClickListener { act() }
    }

    /** 开关：圆点滑过去，底色跟着变。 */
    private class Tog(ctx: Context) : View(ctx) {
        private var x = 1f
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        private var run: android.animation.ValueAnimator? = null
        fun set(v: Boolean) {
            run?.cancel()
            run = android.animation.ValueAnimator.ofFloat(x, if (v) 1f else 0f).apply { duration = 260; interpolator = PathInterpolator(.2f, 0f, 0f, 1f); addUpdateListener { x = it.animatedValue as Float; invalidate() }; start() }
        }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density; val l = (width - 46 * d) / 2; val t = (height - 26 * d) / 2
            pen.color = android.animation.ArgbEvaluator().evaluate(x, 0x1FFFFFFF, ACCENT) as Int
            c.drawRoundRect(l, t, l + 46 * d, t + 26 * d, 13 * d, 13 * d, pen)
            pen.color = android.animation.ArgbEvaluator().evaluate(x, 0xFFCFCCC6.toInt(), 0xFF2A1D14.toInt()) as Int
            c.drawCircle(l + (13 + 20 * x) * d, t + 13 * d, 10 * d, pen)
        }
    }

    private fun key(name: String, path: String, size: Float = 52f, act: () -> Unit) = Glyph(this).apply {
        set(path, INK); contentDescription = name; isClickable = true; minimumWidth = dp(size); minimumHeight = dp(size)
        background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
        press(this); setOnClickListener { act() }
    }

    /** 按下当帧缩一点，松开回来。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun press(v: View) = v.setOnTouchListener { b, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> b.animate().scaleX(.9f).scaleY(.9f).setDuration(90).setInterpolator(std)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> b.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(slow)
        }
        false
    }

    private fun head() {
        title = TextView(this).apply { setTextColor(INK); textSize = 19f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(6f), 0, 0, 0) }
        way = Glyph(this)
        tog = Tog(this).apply { contentDescription = "双机互联"; press(this); setOnClickListener { power() } }
        head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(key("返回", BACK, 44f) { finish() }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
            addView(title, LinearLayout.LayoutParams(0, -2, 1f)); addView(way, LinearLayout.LayoutParams(dp(30f), dp(44f)))
            addView(key("诊断", PULSE, 44f) { DuoDiagView.open(this@DuoView) }, LinearLayout.LayoutParams(dp(44f), dp(44f))); addView(tog, LinearLayout.LayoutParams(dp(62f), dp(44f)))
            layoutParams = FrameLayout.LayoutParams(-1, dp(48f), Gravity.TOP).apply { marginStart = dp(10f); marginEnd = dp(10f) }
        }
    }

    private fun keys() {
        mute = key("静音", SOUND) { DuoStay.me?.mute() }
        keys = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8f), 0, dp(8f), 0)
            background = GradientDrawable().apply { cornerRadius = dp(30f).toFloat(); setColor(0xFF212121.toInt()) }
            listOf(key("返回", BACK) { back() }, key("桌面", HOME) { DuoStay.me?.say("home") }, key("最近任务", RECENTS) { DuoStay.me?.say("recents") }, key("传图", PIC) { pick() }, mute, key("全屏", MAX) { full(true) })
                .forEach { g -> addView(FrameLayout(context).apply { addView(g, FrameLayout.LayoutParams(dp(52f), dp(52f), Gravity.CENTER)) }, LinearLayout.LayoutParams(0, -1, 1f)) }
            layoutParams = FrameLayout.LayoutParams(-1, dp(60f), Gravity.BOTTOM).apply { marginStart = dp(14f); marginEnd = dp(14f) }
        }
    }

    private fun disc(a: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(a); setStroke(1, 0x33FFFFFF) }

    private fun bubble() {
        bubble = FrameLayout(this).apply { background = disc(0xCC1C1C1C.toInt()); alpha = 0f; addView(Glyph(context).apply { set(BACK, INK) }, FrameLayout.LayoutParams(-1, -1)) }
    }

    // 退出全屏的按钮：点一下退出，挡住东西了能上下拖；不碰它时淡一点
    private var hot = false
    private val cool = Runnable { hot = false; exit.animate().alpha(p * .6f).setDuration(260) }
    private fun warm() { hot = true; exit.removeCallbacks(cool); exit.postDelayed(cool, 1800) }

    @SuppressLint("ClickableViewAccessibility")
    private fun exit() {
        exit = FrameLayout(this).apply {
            background = disc(0xB31C1C1C.toInt()); contentDescription = "退出全屏"; visibility = View.GONE
            addView(Glyph(context).apply { set(MIN, INK) }, FrameLayout.LayoutParams(-1, -1))
            setOnClickListener { full(false) }
        }
        var y = 0f; var t = 0f; var moved = false
        exit.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y = e.rawY; t = v.translationY; moved = false; warm(); v.alpha = 1f; v.animate().scaleX(.9f).scaleY(.9f).setDuration(90) }
                MotionEvent.ACTION_MOVE -> { if (abs(e.rawY - y) > dp(6f)) moved = true; if (moved) { val m = root.height / 2f - dp(70f); v.translationY = (t + e.rawY - y).coerceIn(-m, m) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { warm(); v.animate().scaleX(1f).scaleY(1f).setDuration(180); if (!moved && e.actionMasked == MotionEvent.ACTION_UP) v.performClick() }
            }
            true
        }
    }

    internal class Glyph(ctx: Context) : View(ctx) {
        private var data = ""
        private var path = Path()
        var tint = INK
            private set
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        fun set(d: String, c: Int) { if (d == data && c == tint) return; if (d != data) { data = d; path = PathParser.createPathFromPathData(d) }; tint = c; invalidate() }
        override fun onDraw(c: Canvas) { pen.color = tint; val s = 22 * resources.displayMetrics.density; c.translate((width - s) / 2, (height - s) / 2); c.scale(s / 24, s / 24); c.drawPath(path, pen) }
    }

    companion object {
        internal const val GROUND = 0xFF161614.toInt()
        internal const val INK = 0xFFF5F4EF.toInt()
        internal const val MUTE = 0xFF999691.toInt()
        internal const val ACCENT = 0xFFE9B48E.toInt()
        /** 缩小后的提清：和上下左右比，差多少就再拉开一点，但不超过这几个点本来的明暗。 */
        private const val CRISP = """
uniform shader img;
half4 main(float2 p) {
    half4 c = img.eval(p), a = img.eval(p + float2(0, -1)), b = img.eval(p + float2(0, 1)), l = img.eval(p + float2(-1, 0)), r = img.eval(p + float2(1, 0));
    return clamp(c * 1.8 - (a + b + l + r) * 0.2, min(c, min(min(a, b), min(l, r))), max(c, max(max(a, b), max(l, r))));
}"""
        private const val EDGE = """uniform shader img; uniform float4 box; uniform float lit;
half4 main(float2 p) {
    float2 lo = box.xy + 0.5, hi = box.zw - 0.5, q = clamp(p, lo, hi);
    float2 off = abs(p - q); float d = off.x + off.y;
    if (d < 1.0) return img.eval(p);
    float2 way = off.y > off.x ? float2(1, 0) : float2(0, 1);
    half4 s = half4(0);
    for (int i = -4; i <= 4; i++) s += img.eval(clamp(q + way * (float(i) * d * 0.35), lo, hi));
    return s / 9.0 * half(lit);
}"""
        internal const val BACK = "M14.500 6L8.500 12L14.500 18"
        private const val HOME = "M4.500 11L12 4.500L19.500 11M6.500 9.500V19H17.500V9.500"
        private const val RECENTS = "M8.500 4.500h9A1.500 1.500 0 0 1 19 6v9M6.500 8h7A1.500 1.500 0 0 1 15 9.500v8.500a1.500 1.500 0 0 1 -1.500 1.500h-7A1.500 1.500 0 0 1 5 18V9.500A1.500 1.500 0 0 1 6.500 8"
        private const val SOUND = "M5 9.500v5h3.500L13 18V6L8.500 9.500zM16 9.500a3.500 3.500 0 0 1 0 5M18.500 7a7 7 0 0 1 0 10"
        private const val MUTED = "M5 9.500v5h3.500L13 18V6L8.500 9.500zM16.500 10l4 4M20.500 10l-4 4"
        private const val PULSE = "M3.500 12.500h4l2.500 -7l4 13l2.500 -6h4"
        private const val PIC = "M4.500 5.500h15v13h-15zM4.500 15.500l4.500 -4l4 3.500l2.500 -2l4 3.500M15.500 9v0.010"
        private const val PUT = "M12 17V7M7.500 11.500L12 7l4.500 4.500"
        private const val USB = "M12 20V4M9.500 6.500L12 4l2.500 2.500M12 16l-5 -3v-2.500M12 13.500l5 -3V8"
        private const val WIFI = "M4 10a11.500 11.500 0 0 1 16 0M7 13.300a7.200 7.200 0 0 1 10 0M10 16.500a3 3 0 0 1 4 0M12 19.300v0.010"
        private const val MAX = "M14 5h5v5M10 19H5v-5M19 5l-5.500 5.500M5 19l5.500 -5.500"
        private const val MIN = "M10 4.500V10H4.500M14 19.500V14h5.500M10 10L4.500 4.500M14 14l5.500 5.500"

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, DuoView::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))

        /** 解除配对时告诉主机一声，连不上就算了。 */
        fun bye() { val host = Duo.parse(Duo.get("code")) ?: return; thread { runCatching { Duo.dial(host, JSONObject().put("k", "bye")).close() } } }
    }
}

/** H.264 解码到屏幕：喂数据在调用的线程，出画面在自己的线程，来一帧显示一帧，不攒。 */
internal class DuoCodec(surface: Surface, w: Int, h: Int, csd: ByteArray, hevc: Boolean) {
    private val mime = if (hevc) "video/hevc" else "video/avc"
    private val c = MediaCodec.createDecoderByType(mime)
    @Volatile var alive = true
        private set
    private val out: Thread
    private val sent = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val sum = java.util.concurrent.atomic.AtomicLong(); private val num = java.util.concurrent.atomic.AtomicInteger()

    init {
        try {
            // 先要最快的；有的解码器不认高通那几个开关或跑满频，就退一档
            var lv = 2
            while (true) try { c.configure(format(w, h, csd, lv), surface, null, 0); c.start(); break } catch (e: Exception) { if (lv-- == 0) throw e; c.reset() }
        } catch (e: Exception) { alive = false; c.release(); throw e }
        out = thread(name = "duo-out") {
            Duo.rush()
            val info = MediaCodec.BufferInfo()
            try {
                while (alive) {
                    var i = c.dequeueOutputBuffer(info, 20_000); if (i < 0) continue
                    // 一下子出来好几帧：只画最新的，不排队补放
                    while (true) { took(info.presentationTimeUs); val k = c.dequeueOutputBuffer(info, 0); if (k < 0) break; c.releaseOutputBuffer(i, false); i = k }
                    c.releaseOutputBuffer(i, true)
                }
            } catch (e: IllegalStateException) { alive = false }
            synchronized(this) { alive = false; runCatching { c.stop() }; runCatching { c.release() } }
        }
    }

    /** 高通的两个开关是 Moonlight 也在用的：不按显示顺序攒帧、来一帧出一帧。 */
    private fun format(w: Int, h: Int, csd: ByteArray, lv: Int) = MediaFormat.createVideoFormat(mime, w, h).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(csd))
        setInteger(MediaFormat.KEY_PRIORITY, 0)
        if (Build.VERSION.SDK_INT >= 30 && lv > 0) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        if (lv == 2) {
            setInteger(MediaFormat.KEY_OPERATING_RATE, 120)   // 够 120 帧就行，跑满频太费电
            setInteger("vendor.qti-ext-dec-picture-order.enable", 1); setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
        }
    }

    private fun took(p: Long) { val t = sent.remove(p) ?: return; sum.addAndGet(System.nanoTime() - t); num.incrementAndGet() }

    /** 上次问过以后，一帧平均解多久（毫秒）。 */
    fun cost(): Long { val n = num.getAndSet(0); val s = sum.getAndSet(0); return if (n == 0) 0 else s / n / 1_000_000 }

    fun feed(data: ByteArray, pts: Long) {
        if (sent.size > 200) sent.clear()
        sent[pts] = System.nanoTime()
        while (alive) synchronized(this) {
            if (!alive) return
            try {
                val i = c.dequeueInputBuffer(5_000)
                if (i >= 0) { c.getInputBuffer(i)!!.apply { clear(); put(data) }; c.queueInputBuffer(i, 0, data.size, pts, 0); return }
            } catch (e: IllegalStateException) { alive = false }
        }
    }

    /** 等它真的放手再返回：Surface 销毁回调一结束就不能再往上画了。 */
    fun stop() { alive = false; if (Thread.currentThread() !== out) runCatching { out.join(600) } }

    companion object {
        /** 这台能不能用硬件压（[encode]）或解 H.265：同样的流量，字和图比 H.264 清楚一截。两台都跑得到 120 帧才用，别为了清楚拖慢滑动。 */
        fun hevc(encode: Boolean, w: Int, h: Int) = runCatching {
            android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.any { i ->
                i.isEncoder == encode && i.isHardwareAccelerated && i.supportedTypes.any { it.equals("video/hevc", true) } &&
                    i.getCapabilitiesForType("video/hevc").videoCapabilities?.areSizeAndRateSupported(w, h, 120.0) == true
            }
        }.getOrDefault(false)
    }
}
