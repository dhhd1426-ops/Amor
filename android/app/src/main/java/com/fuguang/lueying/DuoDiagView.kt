package com.fuguang.lueying

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * 双机互联的诊断页（原型 Xo9MTQTXF9uYcrFaV2f3Tz）：两台的状态放一起，不对劲的标出来，下面是断线记录，一键整段复制。
 * 数据在 [DuoDiag]，不收聊天和屏幕内容。放兜里那台问不到另一台，只有自己的。
 */
class DuoDiagView : Activity() {
    private lateinit var list: LinearLayout
    private lateinit var copy: TextView
    private var far: Pair<List<DuoDiag.Row>, String>? = null
    private var step = 0
    private val slow = PathInterpolator(.05f, .7f, .1f, 1f)
    private fun dp(v: Float) = (v * resources.displayMetrics.density + .5f).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Duo.init(this)
        val root = FrameLayout(this).apply { setBackgroundColor(DuoView.GROUND) }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14f), 0, dp(14f), dp(130f)) }
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10f), 0, dp(10f), 0)
            addView(DuoView.Glyph(context).apply {
                set(DuoView.BACK, DuoView.INK); contentDescription = "返回"; isClickable = true
                background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(-1) })
                press(this); setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
            addView(text("诊断", 19f, DuoView.INK).apply { setPadding(dp(6f), 0, 0, 0) })
        }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(list) }
        copy = text("一键复制", 16f, 0xFF2A1D14.toInt()).apply {
            gravity = Gravity.CENTER; paint.isFakeBoldText = true; isClickable = true; setPadding(dp(34f), 0, dp(34f), 0)
            background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x33000000), GradientDrawable().apply { cornerRadius = dp(26f).toFloat(); setColor(DuoView.ACCENT) }, null)
            press(this); setOnClickListener { grab() }
        }
        val shade = View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(DuoView.GROUND, DuoView.GROUND, DuoView.GROUND and 0xFFFFFF)) }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1)); root.addView(head, FrameLayout.LayoutParams(-1, dp(48f)))
        root.addView(shade, FrameLayout.LayoutParams(-1, dp(120f), Gravity.BOTTOM))
        root.addView(copy, FrameLayout.LayoutParams(-2, dp(52f), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION }
        root.setOnApplyWindowInsetsListener { _, i ->
            val (t, b) = if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { it.top to it.bottom }
                else @Suppress("DEPRECATION") (i.systemWindowInsetTop to i.systemWindowInsetBottom)
            (head.layoutParams as FrameLayout.LayoutParams).topMargin = t + dp(4f)
            (scroll.layoutParams as FrameLayout.LayoutParams).topMargin = t + dp(56f)
            (copy.layoutParams as FrameLayout.LayoutParams).bottomMargin = b + dp(18f)
            root.requestLayout(); i
        }
        thread(name = "duo-diag") {
            val mine = DuoDiag.mine(this)
            runOnUiThread { title(Duo.myName); block(mine.map { Triple(it.name, it.value, it.ok) }) }
            if (Duo.role == "screen") {
                val f = DuoStay.ask()
                runOnUiThread { far = f; title(Duo.peer.ifEmpty { "另一台" }); block(f?.first?.map { Triple(it.name, it.value, it.ok) } ?: listOf(Triple("连接", "没有回应", false))) }
            }
            // 两台的记录合到一起，新的在前。时间是「月-日 时:分:秒」，两个空格后面是内容
            val logs = (Duo.log.trim().lines().map { it to "" } + (far()?.second.orEmpty().trim().lines().map { it to "　" + Duo.peer })).filter { it.first.length > 16 }
                .sortedByDescending { it.first.take(14) }.take(24)
            runOnUiThread { if (!isFinishing && logs.isNotEmpty()) { title("记录"); block(logs.map { (l, who) -> Triple(l.substring(6, 14) + who, l.drop(16), null) }) } }
        }
    }

    // 上一段 runOnUiThread 里才写进去，等它写完再读
    private fun far(): Pair<List<DuoDiag.Row>, String>? { val done = java.util.concurrent.CountDownLatch(1); runOnUiThread { done.countDown() }; done.await(); return far }

    private fun text(s: String, size: Float, c: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(c); includeFontPadding = false }

    private fun title(s: String) { rise(text(s, 14f, DuoView.MUTE).apply { setPadding(dp(6f), dp(16f), dp(6f), dp(8f)) }, list) }

    private fun block(rows: List<Triple<String, String, Boolean?>>) {
        val b = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(4f), dp(16f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(20f).toFloat(); setColor(0x0CFFFFFF) }
            dividerDrawable = GradientDrawable().apply { setColor(0x0EFFFFFF); setSize(0, 1) }; showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        list.addView(b, LinearLayout.LayoutParams(-1, -2))
        for ((k, v, ok) in rows) rise(LinearLayout(this).apply {
            setPadding(0, dp(12f), 0, dp(12f))
            addView(text(k, 14.5f, 0xFFC9C6BF.toInt()), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(14f) })
            addView(text(v, 14.5f, if (ok == false) DuoView.ACCENT else DuoView.INK).apply { gravity = Gravity.END; setLineSpacing(0f, 1.25f) }, LinearLayout.LayoutParams(0, -2, 1f))
        }, b)
    }

    /** 一行接一行浮上来。 */
    private fun rise(v: View, to: LinearLayout) {
        to.addView(v, LinearLayout.LayoutParams(-1, -2))
        v.alpha = 0f; v.translationY = dp(12f).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(360).setStartDelay(minOf(step++, 16) * 24L).setInterpolator(slow)
    }

    private fun press(v: View) = v.setOnTouchListener { b, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> b.animate().scaleX(.95f).scaleY(.95f).setDuration(80)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> b.animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(slow)
        }
        false
    }

    private val back = Runnable { copy.text = "一键复制" }
    private fun grab() {
        val f = far
        thread(name = "duo-copy") {
            val t = DuoDiag.text(this, f)
            runOnUiThread {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("双机互联诊断", t))
                copy.text = "已复制"; copy.removeCallbacks(back); copy.postDelayed(back, 1600)
            }
        }
    }

    companion object { fun open(ctx: Context) = ctx.startActivity(Intent(ctx, DuoDiagView::class.java)) }
}
