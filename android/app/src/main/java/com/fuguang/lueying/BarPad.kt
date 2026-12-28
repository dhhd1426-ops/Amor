package com.fuguang.lueying

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 授权时浮在系统设置上面的填码小窗：先是顶上一颗「填配对码」，点开是六格加数字键盘。
 * 系统的 6 位码弹窗一离开就作废，回 Amor 里填来不及；通知又可能不出来，所以直接浮在弹窗旁边。
 * 自带键盘，不抢焦点，输入法一出来弹窗可能会挪位或关掉。
 * 只能用无障碍的悬浮窗：系统设置会把别的应用用「显示悬浮窗」权限放的窗全藏掉（安卓 16 模拟器里试过）。没开无障碍就还走通知。
 */
internal object BarPad {
    private const val CARD = 0xFF1B1B19.toInt()
    private const val KEY = 0xFF2A2A28.toInt()
    private const val INK = 0xFFF5F4EF.toInt()
    private const val SOFT = 0xFFC2C1BA.toInt()
    private const val ACCENT = 0xFFE9B48E.toInt()
    private val main = Handler(Looper.getMainLooper())
    private val decel = PathInterpolator(.05f, .7f, .1f, 1f)
    private val standard = PathInterpolator(.2f, 0f, 0f, 1f)

    private var wm: WindowManager? = null
    @Volatile private var box: FrameLayout? = null
    private var title: TextView? = null
    private var row: LinearLayout? = null
    private var code = ""
    private var port = ""
    private var wantPort = false
    private var wait = false
    private lateinit var c: Context

    val can: Boolean get() = PhoneA11y.live != null

    private fun ui(f: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) f() else main.post(f) }
    private fun px(v: Float) = (v * c.resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = px(r).toFloat() }

    /** 点了「去授权」：先放一颗小的，不挡着系统设置。 */
    fun show() = ui {
        drop()
        val s: Context = PhoneA11y.live ?: return@ui
        c = s; code = ""; port = ""; wantPort = false; wait = false
        val b = FrameLayout(s).apply { clipChildren = false; clipToPadding = false; setPadding(px(12f), px(6f), px(12f), px(24f)) }
        val top = s.resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) s.resources.getDimensionPixelSize(it) else 0 }
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = top }
        val pill = TextView(s).apply {
            text = "填配对码"; setTextColor(INK); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); gravity = Gravity.CENTER
            background = round(CARD, 24f); elevation = px(10f).toFloat(); setPadding(px(22f), 0, px(22f), 0)
        }
        press(pill) { pad() }
        b.addView(pill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(48f), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        val w = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (runCatching { w.addView(b, lp) }.isFailure) return@ui
        wm = w; box = b
        enter(pill)
    }

    private fun enter(v: View) { v.alpha = 0f; v.translationY = -px(40f).toFloat(); v.animate().alpha(1f).translationY(0f).setDuration(420).setInterpolator(decel).start() }

    /** 展开成六格加键盘。已经开着就不动。 */
    fun pad() = ui {
        val b = box ?: return@ui
        if (row != null) return@ui
        b.removeAllViews()
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; background = round(CARD, 24f); elevation = px(14f).toFloat(); setPadding(px(16f), px(14f), px(16f), px(14f)) }
        val t = TextView(c).apply { setTextColor(INK); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER }
        col.addView(t, LinearLayout.LayoutParams(px(264f), ViewGroup.LayoutParams.WRAP_CONTENT))
        val r = LinearLayout(c).apply { gravity = Gravity.CENTER }
        col.addView(r, LinearLayout.LayoutParams(px(264f), px(46f)).apply { topMargin = px(10f); bottomMargin = px(10f) })
        for (line in listOf("123", "456", "789", "×0←")) {
            val l = LinearLayout(c)
            line.forEachIndexed { i, k ->
                val key = TextView(c).apply {
                    text = k.toString(); setTextColor(if (k.isDigit()) INK else SOFT); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); gravity = Gravity.CENTER; background = round(KEY, 14f)
                    contentDescription = when (k) { '×' -> "收起"; '←' -> "删掉一位"; else -> k.toString() }
                }
                press(key) { tap(k) }
                l.addView(key, LinearLayout.LayoutParams(0, px(44f), 1f).apply { if (i > 0) marginStart = px(8f) })
            }
            col.addView(l, LinearLayout.LayoutParams(px(264f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(8f) })
        }
        b.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        title = t; row = r
        draw(); enter(col)
    }

    private fun draw(say: String? = null) {
        val r = row ?: return
        title?.text = say ?: if (wantPort) "再填冒号后面的端口" else "填弹窗上的 6 位码"
        val text = if (wantPort) port else code
        val n = if (wantPort) 5 else 6
        r.removeAllViews()
        repeat(n) { i ->
            r.addView(TextView(c).apply {
                this.text = text.getOrNull(i)?.toString().orEmpty(); setTextColor(INK); setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
                background = round(KEY, 12f).apply { if (i == text.length && !wait) setStroke(px(1.5f), ACCENT) }
            }, LinearLayout.LayoutParams(px(38f), px(46f)).apply { if (i > 0) marginStart = px(7f) })
        }
    }

    private fun tap(k: Char) {
        if (k == '×') return show()
        if (wait) return
        if (k == '←') { if (wantPort && port.isEmpty()) wantPort = false else if (wantPort) port = port.dropLast(1) else code = code.dropLast(1); return draw() }
        if (wantPort) port += k else code += k
        // 端口平时系统会广播，Amor 自己找得到；找不到才要人多填这一格
        if (!wantPort && code.length == 6 && !DuoHost.heard) wantPort = true
        val full = if (wantPort) port.length == 5 else code.length == 6
        if (full) { wait = true; draw("正在配对"); DuoHost.read(c.applicationContext, code, null, port.toIntOrNull() ?: 0) } else draw()
    }

    /** 没配成：展开着清空重填，晃一下。 */
    fun fail(s: String) = ui {
        if (box == null) return@ui
        pad(); code = ""; port = ""; wantPort = false; wait = false; draw(s)
        row?.let { r -> r.animate().cancel(); val d = px(8f).toFloat(); android.animation.ObjectAnimator.ofFloat(r, View.TRANSLATION_X, 0f, -d, d, -d / 2, d / 2, 0f).setDuration(320).start() }
    }

    private var saw = 0L
    /** 在 PhoneA11y.aside 那条线程上看。只在系统设置上面露着；回了桌面、锁了屏就藏起来，再回设置还在。 */
    fun follow(s: PhoneA11y) {
        val b = box ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - saw < 200) return main.run { removeCallbacks(again); postDelayed(again, 250); Unit }
        saw = now
        val here = runCatching { s.windows.any { it.root?.packageName == "com.android.settings" } }.getOrDefault(true)
        ui { b.visibility = if (here) View.VISIBLE else View.INVISIBLE }
    }
    private val again = Runnable { PhoneA11y.live?.aside() }

    fun drop() = ui { val b = box; box = null; row = null; title = null; if (b != null) runCatching { wm?.removeViewImmediate(b) }; wm = null }

    @SuppressLint("ClickableViewAccessibility")
    private fun press(v: View, click: () -> Unit) = v.setOnTouchListener { _, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(.95f).scaleY(.95f).setDuration(70).setInterpolator(standard).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(standard).start()
                if (e.actionMasked == MotionEvent.ACTION_UP && e.x >= 0 && e.y >= 0 && e.x <= v.width && e.y <= v.height) click()
            }
        }
        true
    }
}
