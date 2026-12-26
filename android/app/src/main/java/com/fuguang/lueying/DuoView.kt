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
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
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
 * 拿手上这台的操控页（原型 Xo9MTQTXF9uYcrFaV2f3Tz）：主机的屏幕嵌在中间，上面一行机器名和断开，下面一排返回、桌面、最近任务、静音、全屏。
 * 全屏时只留一个退出按钮，手势归主机：侧滑返回，底边上滑回桌面，上滑停一下是最近任务；系统栏藏着，头一次上滑只会露出小白条，再滑一次才回这台的桌面。
 * 连接在 [DuoStay]，这一页关掉、切走都不断。
 */
class DuoView : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var head: LinearLayout
    private lateinit var keys: LinearLayout
    private lateinit var box: FrameLayout
    private lateinit var view: TextureView
    private lateinit var wait: LinearLayout
    private lateinit var ring: ProgressBar
    private lateinit var waitText: TextView
    private lateinit var title: TextView
    private lateinit var mute: Glyph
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
            setOnTouchListener { v, e ->
                // 手指的位置来了就发，不等下一次屏幕刷新
                if (e.actionMasked == MotionEvent.ACTION_DOWN) v.requestUnbufferedDispatch(e)
                stir(true)
                touch(e); true
            }
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { surface = Surface(t); if (on) DuoStay.show(surface) }
                override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureUpdated(t: SurfaceTexture) = stir(false)
                override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { DuoStay.show(null); surface?.release(); surface = null; return true }
            }
        }
        ring = ProgressBar(this).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }
        waitText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER; setPadding(dp(30f), dp(14f), dp(30f), 0) }
        wait = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(0xE00A0B10.toInt()); isClickable = true
            addView(ring, LinearLayout.LayoutParams(dp(34f), dp(34f))); addView(waitText, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener { if (DuoStay.phase == "fail") DuoStay.me?.retry() }
        }
        box = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK); clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, round) }
            addView(view, FrameLayout.LayoutParams(-1, -1)); addView(wait, FrameLayout.LayoutParams(-1, -1))
        }
        head(); keys(); exit(); bubble()
        root.addView(head); root.addView(keys)
        root.addView(box, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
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

    /** 主机的虚拟屏照这台的整屏尺寸开，竖着算。 */
    private fun measure() {
        val m = resources.displayMetrics
        val (w, h) = if (Build.VERSION.SDK_INT >= 30) windowManager.maximumWindowMetrics.bounds.let { it.width() to it.height() } else m.widthPixels to m.heightPixels
        Duo.put("size", "${min(w, h) and -8},${max(w, h) and -8},${m.densityDpi}")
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
    }

    override fun onStop() {
        on = false; if (DuoStay.face === this) DuoStay.face = null
        DuoStay.show(null); DuoStay.me?.see(false)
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
        val y0 = top + dp(60f); val y1 = h - bottom - dp(80f)
        val s = min(1f, min((y1 - y0) / bh, (w - dp(28f)) / bw)).coerceAtLeast(.1f)
        val z = (s + (1 - s) * p) * (1 - pull)
        box.scaleX = z; box.scaleY = z
        box.translationY = ((y0 + y1) / 2 - h / 2) * (1 - p) - pull * h * .25f
        round = dp(26f) / z * max(1 - p, min(1f, pull * 8)); box.invalidateOutline()
        head.alpha = 1 - p; keys.alpha = 1 - p
        val v = if (p >= 1f) View.INVISIBLE else View.VISIBLE
        head.visibility = v; keys.visibility = v
        root.setBackgroundColor(if (p >= 1f) Color.BLACK else GROUND)
        exit.alpha = p * (if (hot) 1f else .6f); exit.visibility = if (p > 0f) View.VISIBLE else View.GONE
    }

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
        if (!hand && ++frames < 90) return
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
    private fun sysBack() { if (full) back() else finish() }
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

    // ---- 部件 ----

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
        val off = TextView(this).apply {
            text = "断开"; setTextColor(MUTE); textSize = 14f; gravity = Gravity.CENTER; setPadding(dp(14f), 0, dp(14f), 0); isClickable = true
            background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { cornerRadius = dp(22f).toFloat(); setColor(Color.WHITE) })
            press(this); setOnClickListener { DuoStay.me?.end() ?: finish() }
        }
        head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(key("返回", BACK, 44f) { finish() }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
            addView(title, LinearLayout.LayoutParams(0, -2, 1f)); addView(off, LinearLayout.LayoutParams(-2, dp(44f)))
            layoutParams = FrameLayout.LayoutParams(-1, dp(48f), Gravity.TOP).apply { marginStart = dp(10f); marginEnd = dp(10f) }
        }
    }

    private fun keys() {
        mute = key("静音", SOUND) { DuoStay.me?.mute() }
        keys = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8f), 0, dp(8f), 0)
            background = GradientDrawable().apply { cornerRadius = dp(30f).toFloat(); setColor(0xFF212121.toInt()) }
            listOf(key("返回", BACK) { back() }, key("桌面", HOME) { DuoStay.me?.say("home") }, key("最近任务", RECENTS) { DuoStay.me?.say("recents") }, mute, key("全屏", MAX) { full(true) })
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

    private class Glyph(ctx: Context) : View(ctx) {
        private var data = ""
        private var path = Path()
        var tint = INK
            private set
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        fun set(d: String, c: Int) { if (d == data && c == tint) return; if (d != data) { data = d; path = PathParser.createPathFromPathData(d) }; tint = c; invalidate() }
        override fun onDraw(c: Canvas) { pen.color = tint; val s = 22 * resources.displayMetrics.density; c.translate((width - s) / 2, (height - s) / 2); c.scale(s / 24, s / 24); c.drawPath(path, pen) }
    }

    companion object {
        private const val GROUND = 0xFF161614.toInt()
        private const val INK = 0xFFF5F4EF.toInt()
        private const val MUTE = 0xFF999691.toInt()
        private const val ACCENT = 0xFFE9B48E.toInt()
        private const val BACK = "M14.500 6L8.500 12L14.500 18"
        private const val HOME = "M4.500 11L12 4.500L19.500 11M6.500 9.500V19H17.500V9.500"
        private const val RECENTS = "M8.500 4.500h9A1.500 1.500 0 0 1 19 6v9M6.500 8h7A1.500 1.500 0 0 1 15 9.500v8.500a1.500 1.500 0 0 1 -1.500 1.500h-7A1.500 1.500 0 0 1 5 18V9.500A1.500 1.500 0 0 1 6.500 8"
        private const val SOUND = "M5 9.500v5h3.500L13 18V6L8.500 9.500zM16 9.500a3.500 3.500 0 0 1 0 5M18.500 7a7 7 0 0 1 0 10"
        private const val MUTED = "M5 9.500v5h3.500L13 18V6L8.500 9.500zM16.500 10l4 4M20.500 10l-4 4"
        private const val MAX = "M14 5h5v5M10 19H5v-5M19 5l-5.500 5.500M5 19l5.500 -5.500"
        private const val MIN = "M10 4.500V10H4.500M14 19.500V14h5.500M10 10L4.500 4.500M14 14l5.500 5.500"

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, DuoView::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))

        /** 扫到码：和主机打个招呼，互相记下名字。在后台线程里调，失败会抛。 */
        fun pair(text: String): String {
            val host = Duo.parse(text) ?: throw IOException("这不是 Amor 的码")
            Duo.dial(host, JSONObject().put("k", "hello").put("n", Duo.myName)).use { s ->
                s.soTimeout = 8000
                val n = JSONObject(Duo.line(s.inputStream) ?: throw IOException("主机没有应答")).optString("n").ifBlank { host.optString("n") }
                Duo.put("code", host.toString())
                return n
            }
        }

        /** 解除配对时告诉主机一声，连不上就算了。 */
        fun bye() { val host = Duo.parse(Duo.get("code")) ?: return; thread { runCatching { Duo.dial(host, JSONObject().put("k", "bye")).close() } } }
    }
}

/** H.264 解码到屏幕：喂数据在调用的线程，出画面在自己的线程，来一帧显示一帧，不攒。 */
internal class DuoCodec(surface: Surface, w: Int, h: Int, csd: ByteArray) {
    private val c = MediaCodec.createDecoderByType("video/avc")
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
    private fun format(w: Int, h: Int, csd: ByteArray, lv: Int) = MediaFormat.createVideoFormat("video/avc", w, h).apply {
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
}
