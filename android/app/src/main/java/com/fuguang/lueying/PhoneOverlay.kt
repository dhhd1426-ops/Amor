package com.fuguang.lueying

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 操作手机时浮在别的应用上面的那几样（原型 Ji1ECkG3itQXY9u7LJR3w7，数值照原型）：
 * 顶上的胶囊（这一步在干什么、用了多久、暂停 / 按住 1 秒停止）、屏幕四周的光带、手指落点那颗灰球、底下的确认卡和交还卡。
 *
 * 都是无障碍服务自己的悬浮窗（TYPE_ACCESSIBILITY_OVERLAY），不用「显示在其他应用上层」的权限。
 * 这里用普通 View 画，不用 Compose：服务里没有界面的生命周期，Compose 要另搭一套，View 直接能挂。
 * 曲线是 dongxiaosheji 的 standard / decel / accel；进 420ms、出 280ms。
 */
object PhoneOverlay {
    private val main = Handler(Looper.getMainLooper())
    private val standard = PathInterpolator(.2f, 0f, 0f, 1f)
    private val decel = PathInterpolator(.05f, .7f, .1f, 1f)
    private val accel = PathInterpolator(.3f, 0f, .8f, .15f)

    private const val INK = 0xFFF5F4EF.toInt()
    private const val SOFT = 0xFFC2C1BA.toInt()
    private const val ACCENT = 0xFFE9B48E.toInt()
    private const val ON_ACCENT = 0xFF2A211B.toInt()
    private const val DANGER = 0xFFFF8F86.toInt()

    private var svc: PhoneA11y? = null
    private var wm: WindowManager? = null
    private var glow: Glow? = null
    private var capWin: FrameLayout? = null
    private var cap: Capsule? = null
    private var cardWin: FrameLayout? = null
    private var card: View? = null
    private var pending: CompletableDeferred<String>? = null
    private var secs = 0
    private var shownPkg = ""

    private fun ui(f: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) f() else main.post(f) }
    private fun Context.dp(v: Float) = v * resources.displayMetrics.density
    private fun Context.sys(name: String): Int = resources.getIdentifier(name, "dimen", "android").let { if (it > 0) resources.getDimensionPixelSize(it) else 0 }

    private fun lp(w: Int, h: Int, gravity: Int, touch: Boolean) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        this.gravity = gravity
        if (Build.VERSION.SDK_INT >= 30) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        else layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }

    private val tick = object : Runnable {
        override fun run() {
            if (cap == null) return
            if (!PhoneTools.paused && pending == null) { secs += 1; cap?.time("%d:%02d".format(secs / 60, secs % 60)) }
            main.postDelayed(this, 1000)
        }
    }

    /** 开始操作：胶囊从上面落下来，光带亮起。 */
    fun show(s: PhoneA11y) = ui {
        if (glow != null) return@ui
        val w = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        svc = s; wm = w; secs = 0; shownPkg = ""
        runCatching {
            val g = Glow(s)
            w.addView(g, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.START, false))
            glow = g
            g.light(true)
            val top = s.sys("status_bar_height") + s.dp(4f).toInt()
            val c = Capsule(s)
            val box = FrameLayout(s).apply { clipChildren = false; clipToPadding = false }
            box.addView(c, FrameLayout.LayoutParams(s.dp(266f).toInt(), s.dp(48f).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = top })
            w.addView(box, lp(s.dp(306f).toInt(), top + s.dp(78f).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL, true))
            capWin = box; cap = c
            c.alpha = 0f; c.translationY = -s.dp(70f)
            c.animate().alpha(1f).translationY(0f).setDuration(420).setInterpolator(decel).start()
            c.icon(runCatching { s.packageManager.getApplicationIcon(s.packageName) }.getOrNull())
            main.removeCallbacks(tick); main.postDelayed(tick, 1000)
        }.onFailure { Phone.note("悬浮条没挂上：" + it.javaClass.simpleName + " " + it.message) }
    }

    /** 这一轮结束：胶囊写「完成」或「已停止」，停 600ms 再收。 */
    fun finish(ok: Boolean) = ui {
        cancelAsk()
        hideCard()
        cap?.say(if (ok) "完成" else "已停止")
        glow?.light(false)
        glow?.ballShow(false)
        val c = cap; val s = svc
        main.postDelayed({
            if (c != null && s != null) c.animate().alpha(0f).translationY(-s.dp(70f)).setDuration(280).setInterpolator(accel).withEndAction { if (cap === c) drop() }.start()
            else drop()
        }, 600)
    }

    /** 立刻全拆掉（服务要没了、或者收场动画播完）。 */
    fun drop() = ui {
        main.removeCallbacks(tick); main.removeCallbacks(ballHide)
        pending?.complete("stop"); pending = null
        val w = wm
        listOf(glow, capWin, cardWin).forEach { v -> if (v != null && w != null) runCatching { w.removeViewImmediate(v) } }
        glow = null; capWin = null; cap = null; cardWin = null; card = null; svc = null; wm = null
    }

    fun say(t: String) = ui { cap?.say(t) }

    /** 胶囊左边那个图标：现在在哪个应用里。 */
    fun app(pkg: String) = ui {
        val s = svc ?: return@ui
        if (pkg.isEmpty() || pkg == shownPkg) return@ui
        shownPkg = pkg
        cap?.icon(runCatching { s.packageManager.getApplicationIcon(pkg) }.getOrNull())
    }

    /** 手指要落下去的那一刻，胶囊让开（不接触摸），免得点到自己；落完再接回来。 */
    suspend fun pass(on: Boolean) = withContext(NonCancellable + Dispatchers.Main) {
        val box = capWin ?: return@withContext
        val p = box.layoutParams as? WindowManager.LayoutParams ?: return@withContext
        p.flags = if (on) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { wm?.updateViewLayout(box, p) }
        Unit
    }

    /** 截图前把自己藏起来，截完再出来，图上不带悬浮条。 */
    suspend fun hideForShot(on: Boolean) = withContext(NonCancellable + Dispatchers.Main) {
        val a = if (on) 0f else 1f
        glow?.alpha = a; capWin?.alpha = a; cardWin?.alpha = a
    }

    private val ballHide = Runnable { glow?.ballShow(false) }

    /** 灰球滑到 (x, y) 再按一下：滑 320ms，按下去压到 0.74、弹到 1.09、落回原大，一共 460ms。动作在压下去那一下之后发生。 */
    suspend fun ball(x: Int, y: Int) {
        ui { main.removeCallbacks(ballHide); glow?.ballTo(x.toFloat(), y.toFloat()) }
        delay(380)
        ui { glow?.ballPress() }
        delay(150)
    }

    /** 这一步做完：球先留着，2.5 秒没有下一步才淡掉（连着点的时候它是滑过去的，不是一闪一闪）。 */
    fun ballOff() = ui { main.removeCallbacks(ballHide); main.postDelayed(ballHide, 2500) }

    /** 确认卡：取消 / 本轮允许 / 允许一次。30 秒不选按取消。给回 once、turn、no，或者 stop（这一轮被停了）。 */
    suspend fun ask(title: String, sub: String): String = waitCard(title, sub, listOf("取消" to "no", "本轮允许" to "turn", "允许一次" to "once"), 30_000, "no", "等你在下方确认")

    /** 交还卡：停止 / 继续。最长等 10 分钟。点了继续给回 true。 */
    suspend fun hand(why: String): Boolean = waitCard("需要你来操作", why, listOf("停止" to "stop", "继续" to "go"), 600_000, "stop", "需要你来操作") == "go"

    fun cancelAsk() { pending?.complete("stop") }

    private suspend fun waitCard(title: String, sub: String, buttons: List<Pair<String, String>>, timeout: Long, onTimeout: String, saying: String): String {
        val d = CompletableDeferred<String>()
        ui {
            pending?.complete("stop")
            pending = d
            cap?.say(saying)
            glow?.hold(true)
            showCard(title, sub, buttons) { d.complete(it) }
        }
        try {
            return withTimeoutOrNull(timeout) { d.await() } ?: onTimeout
        } finally {
            ui { if (pending === d) pending = null; hideCard(); glow?.hold(false) }
        }
    }

    private fun showCard(title: String, sub: String, buttons: List<Pair<String, String>>, done: (String) -> Unit) {
        val s = svc ?: return
        val w = wm ?: return
        cardWin?.let { runCatching { w.removeViewImmediate(it) } }
        fun px(v: Float) = s.dp(v).toInt()
        val col = LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xFF1B1B19.toInt()); cornerRadius = s.dp(24f) }
            elevation = s.dp(18f)
            setPadding(px(16f), px(18f), px(16f), px(14f))
        }
        col.addView(TextView(s).apply { text = title; setTextColor(INK); setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f); typeface = Typeface.DEFAULT_BOLD })
        col.addView(TextView(s).apply { text = sub; setTextColor(SOFT); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(4f); bottomMargin = px(14f) })
        val row = LinearLayout(s).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.forEachIndexed { i, (label, value) ->
            val strong = i == buttons.lastIndex
            val b = TextView(s).apply {
                text = label; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f); typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (strong) ON_ACCENT else INK)
                background = GradientDrawable().apply { setColor(if (strong) ACCENT else 0xFF212121.toInt()); cornerRadius = s.dp(22f) }
                filterTouchesWhenObscured = true
                pressable(this) { done(value) }
            }
            row.addView(b, LinearLayout.LayoutParams(0, px(44f), 1f).apply { if (i > 0) marginStart = px(8f) })
        }
        col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val box = FrameLayout(s).apply { clipChildren = false; clipToPadding = false; setPadding(px(10f), px(24f), px(10f), s.sys("navigation_bar_height") + px(16f)) }
        box.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        runCatching { w.addView(box, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM, true)) }
            .onFailure { Phone.note("确认卡没挂上：" + it.message); done("no"); return }
        cardWin = box; card = col
        col.alpha = 0f; col.translationY = s.dp(40f)
        col.animate().alpha(1f).translationY(0f).setDuration(420).setInterpolator(decel).start()
    }

    private fun hideCard() {
        val box = cardWin ?: return
        val col = card
        val s = svc
        cardWin = null; card = null
        val gone = { runCatching { wm?.removeViewImmediate(box) }; Unit }
        if (col == null || s == null) gone()
        else col.animate().alpha(0f).translationY(s.dp(40f)).setDuration(280).setInterpolator(accel).withEndAction { gone() }.start()
    }

    /** 按下缩到 0.97（70ms），松开回来（180ms）；手指挪出去就不算。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun pressable(v: View, click: () -> Unit) {
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(.97f).scaleY(.97f).setDuration(70).setInterpolator(standard).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(standard).start()
                    if (e.actionMasked == MotionEvent.ACTION_UP && e.x >= 0 && e.y >= 0 && e.x <= v.width && e.y <= v.height) click()
                }
            }
            true
        }
    }

    /** 顶上的胶囊：应用图标、这一步的字、用时、暂停键。 */
    private class Capsule(c: Context) : LinearLayout(c) {
        private val d = resources.displayMetrics.density
        private val img = ImageView(c)
        private val words = FrameLayout(c)
        private val clock = TextView(c)
        private val key = Key(c)
        private var cur: TextView? = null
        private var said = ""

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF212228.toInt(), 0xFF131418.toInt())).apply { cornerRadius = 24 * d; setStroke(maxOf(1, (d * .5f).toInt()), 0x2EFFFFFF) }
            elevation = 10 * d
            img.scaleType = ImageView.ScaleType.FIT_CENTER
            img.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 9 * d) } }
            img.clipToOutline = true
            addView(img, LayoutParams((30 * d).toInt(), (30 * d).toInt()).apply { marginStart = (9 * d).toInt() })
            addView(words, LayoutParams(0, (22 * d).toInt(), 1f).apply { marginStart = (9 * d).toInt() })
            clock.setTextColor(0x8FFFFFFF.toInt()); clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); clock.fontFeatureSettings = "tnum"; clock.text = "0:00"
            addView(clock, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = (6 * d).toInt() })
            addView(key, LayoutParams((48 * d).toInt(), (48 * d).toInt()))
        }

        fun icon(dr: android.graphics.drawable.Drawable?) { img.setImageDrawable(dr) }
        fun time(t: String) { clock.text = t }
        fun refreshKey() = key.invalidate()

        /** 换字：旧的往上淡出 8dp，新的从下面 8dp 淡进来，各 180ms，两段叠着走。 */
        fun say(t: String) {
            if (t == said) return
            said = t
            val old = cur
            val nw = TextView(context).apply {
                text = t; setTextColor(0xFFF4F5F8.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
            }
            words.addView(nw, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            cur = nw
            if (old == null) return
            nw.alpha = 0f; nw.translationY = 8 * d
            nw.animate().alpha(1f).translationY(0f).setDuration(180).setInterpolator(PathInterpolator(.2f, 0f, 0f, 1f)).start()
            old.animate().alpha(0f).translationY(-8 * d).setDuration(180).setInterpolator(PathInterpolator(.2f, 0f, 0f, 1f)).withEndAction { words.removeView(old) }.start()
            key.invalidate()
        }
    }

    /** 暂停键：点一下暂停 / 继续；按住，红圈 1 秒画满就停止。 */
    @SuppressLint("ClickableViewAccessibility")
    private class Key(c: Context) : View(c) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var press = 1f
        private var ring = 0f
        private var hold: ValueAnimator? = null
        private val arc = RectF()
        private val tri = Path()

        init {
            contentDescription = "暂停，按住停止"
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { press = .9f; start(); invalidate() }
                    MotionEvent.ACTION_UP -> { press = 1f; if (stopHold()) toggle(); invalidate() }
                    MotionEvent.ACTION_CANCEL -> { press = 1f; stopHold(); invalidate() }
                }
                true
            }
        }

        private fun start() {
            hold?.cancel()
            hold = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1000; interpolator = LinearInterpolator()
                addUpdateListener { ring = it.animatedValue as Float; invalidate() }
                addListener(object : AnimatorListenerAdapter() {
                    private var cut = false
                    override fun onAnimationCancel(a: Animator) { cut = true }
                    override fun onAnimationEnd(a: Animator) { if (!cut) { hold = null; ring = 0f; PhoneTools.halt("你按住停止了"); invalidate() } }
                })
                start()
            }
        }

        /** 松手：圈还没画满就算点了一下（给回 true）。 */
        private fun stopHold(): Boolean {
            val h = hold ?: return false
            hold = null
            h.cancel()
            ring = 0f
            return true
        }

        private fun toggle() {
            PhoneTools.paused = !PhoneTools.paused
            PhoneOverlay.onPause(PhoneTools.paused)
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            p.style = Paint.Style.FILL; p.color = 0x1CFFFFFF
            c.drawCircle(cx, cy, 15 * d * press, p)
            p.color = 0xFFF4F5F8.toInt()
            if (PhoneTools.paused) {
                tri.reset(); tri.moveTo(cx - 4 * d, cy - 5.5f * d); tri.lineTo(cx - 4 * d, cy + 5.5f * d); tri.lineTo(cx + 5 * d, cy); tri.close()
                c.drawPath(tri, p)
            } else {
                c.drawRoundRect(cx - 5 * d, cy - 6 * d, cx - 1.5f * d, cy + 6 * d, d, d, p)
                c.drawRoundRect(cx + 1.5f * d, cy - 6 * d, cx + 5 * d, cy + 6 * d, d, d, p)
            }
            if (ring > 0f) {
                p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * d; p.strokeCap = Paint.Cap.ROUND; p.color = DANGER
                arc.set(cx - 18 * d, cy - 18 * d, cx + 18 * d, cy + 18 * d)
                c.drawArc(arc, -90f, 360f * ring, false, p)
            }
        }
    }

    /** 点了暂停键：胶囊上的字、光带跟着变。 */
    fun onPause(on: Boolean) = ui {
        cap?.say(if (on) "已暂停" else "继续")
        cap?.refreshKey()
        glow?.hold(on)
        Phone.note(if (on) "暂停" else "继续")
    }

    /** 铺满屏幕、不接触摸的一层：四周的光带，和手指落点那颗灰球。 */
    private class Glow(c: Context) : View(c) {
        private val d = resources.displayMetrics.density
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = 0x73FFFFFF }
        private val m = Matrix()
        private val box = RectF()
        private val arc = RectF()
        private var sweep: SweepGradient? = null
        private var angle = 0f
        private var level = 0f
        private var target = 0f
        private var held = false
        private var spin: ValueAnimator? = null
        private var fade: ValueAnimator? = null
        private var bx = 0f; private var by = 0f
        private var bAlpha = 0f; private var bScale = .6f
        private var bShown = false
        private var move: ValueAnimator? = null
        private var pop: ValueAnimator? = null
        private var vis: ValueAnimator? = null
        private val std = PathInterpolator(.2f, 0f, 0f, 1f)
        private val dec = PathInterpolator(.05f, .7f, .1f, 1f)

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val a = ACCENT and 0x00FFFFFF
            sweep = SweepGradient(w / 2f, h / 2f,
                intArrayOf(a, ACCENT, a or 0x30000000, a, ACCENT, a or 0x30000000, a),
                floatArrayOf(0f, 50 / 360f, 110 / 360f, .5f, 230 / 360f, 290 / 360f, 1f))
        }

        private fun corner(): Float {
            if (Build.VERSION.SDK_INT >= 31) rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.let { if (it > 0) return it.toFloat() }
            return 26 * d
        }

        /** 亮起或熄掉：460ms。亮着的时候两道光绕屏幕转，4.2 秒一圈。 */
        fun light(on: Boolean) { target = if (on) 1f else 0f; run() }
        /** 暂停、等人的时候暗到三成，也不转。 */
        fun hold(on: Boolean) { held = on; run() }

        private fun run() {
            val to = if (target == 0f) 0f else if (held) .3f else 1f
            fade?.cancel()
            fade = ValueAnimator.ofFloat(level, to).apply { duration = 460; interpolator = std; addUpdateListener { level = it.animatedValue as Float; invalidate() }; start() }
            if (target > 0f && !held) {
                if (spin == null) spin = ValueAnimator.ofFloat(0f, 360f).apply {
                    duration = 4200; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                    addUpdateListener { angle = it.animatedValue as Float; invalidate() }; start()
                }
            } else { spin?.cancel(); spin = null }
        }

        fun ballTo(x: Float, y: Float) {
            move?.cancel()
            if (!bShown) { bx = x; by = y; ballShow(true); return }
            val fx = bx; val fy = by
            move = ValueAnimator.ofFloat(0f, 1f).apply { duration = 320; interpolator = std; addUpdateListener { val t = it.animatedValue as Float; bx = fx + (x - fx) * t; by = fy + (y - fy) * t; invalidate() }; start() }
        }

        fun ballShow(on: Boolean) {
            if (bShown == on) return
            bShown = on
            vis?.cancel()
            val a0 = bAlpha; val s0 = bScale
            vis = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (on) 320 else 180; interpolator = if (on) dec else std
                addUpdateListener { val t = it.animatedValue as Float; bAlpha = a0 + ((if (on) 1f else 0f) - a0) * t; if (on) bScale = s0 + (1f - s0) * t; invalidate() }
                addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { if (!bShown) bScale = .6f } })
                start()
            }
        }

        /** 按一下：1 → 0.74（28%）→ 1.09（62%）→ 0.98（82%）→ 1，共 460ms。 */
        fun ballPress() {
            pop?.cancel()
            pop = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 460; interpolator = std
                addUpdateListener {
                    val t = it.animatedValue as Float
                    bScale = when {
                        t < .28f -> 1f + (.74f - 1f) * (t / .28f)
                        t < .62f -> .74f + (1.09f - .74f) * ((t - .28f) / .34f)
                        t < .82f -> 1.09f + (.98f - 1.09f) * ((t - .62f) / .2f)
                        else -> .98f + (1f - .98f) * ((t - .82f) / .18f)
                    }
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            listOf(spin, fade, move, pop, vis).forEach { it?.cancel() }
            spin = null
        }

        override fun onDraw(c: Canvas) {
            val sw = sweep
            if (level > 0f && sw != null) {
                m.setRotate(angle, width / 2f, height / 2f)
                sw.setLocalMatrix(m)
                edge.shader = sw
                edge.alpha = (255 * level).toInt()
                val r = corner()
                box.set(1.5f * d, 1.5f * d, width - 1.5f * d, height - 1.5f * d)
                c.drawRoundRect(box, r, r, edge)
            }
            if (bAlpha > 0f) {
                val r = 15 * d * bScale
                val a = bAlpha
                val far = r + 10 * d
                shade.shader = RadialGradient(bx, by + 3 * d, far,
                    intArrayOf(Color.argb((0x50 * a).toInt(), 0, 0, 0), Color.argb((0x50 * a).toInt(), 0, 0, 0), 0), floatArrayOf(0f, r / far * .8f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(bx, by + 3 * d, far, shade)
                // 磨砂灰：悬浮窗磨不到别的应用的画面，用半透明的奶灰色代替，上亮下暗
                fill.shader = LinearGradient(bx - r, by - r, bx + r, by + r,
                    intArrayOf(Color.argb((0xC8 * a).toInt(), 0xF2, 0xF2, 0xF4), Color.argb((0xB4 * a).toInt(), 0xC2, 0xC4, 0xCC), Color.argb((0xB8 * a).toInt(), 0x9A, 0x9C, 0xA4)),
                    floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(bx, by, r, fill)
                rim.alpha = (0x73 * a).toInt()
                arc.set(bx - r + d * .5f, by - r + d * .5f, bx + r - d * .5f, by + r - d * .5f)
                c.drawArc(arc, 200f, 140f, false, rim)
            }
        }
    }
}
