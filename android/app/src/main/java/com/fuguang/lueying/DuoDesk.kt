package com.fuguang.lueying

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * 虚拟屏上的桌面：主机里装的应用，点一个就在这块屏上打开。
 * 最近任务也画在这上面（系统的最近任务只管主屏）。
 * 只有 shell（scrcpy 那条路）能打开它，见清单里的 permission。
 */
class DuoDesk : Activity() {
    private class App(val name: String, val icon: Drawable, val intent: Intent)
    private var apps = emptyList<App>()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.statusBarColor = Color.TRANSPARENT
        val grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT; columnWidth = dp(82); stretchMode = GridView.STRETCH_COLUMN_WIDTH; verticalSpacing = dp(18)
            clipToPadding = false; setPadding(dp(14), dp(8), dp(14), dp(40)); isVerticalScrollBarEnabled = false; setSelector(android.R.color.transparent)
            adapter = ad
            // 底下是手势条的地方，最后一排别压在上面
            setOnApplyWindowInsetsListener { v, i -> @Suppress("DEPRECATION") v.setPadding(dp(14), dp(8), dp(14), dp(40) + i.systemWindowInsetBottom); i }
            setOnItemClickListener { _, _, i, _ -> open(apps[i]) }
        }
        deck = FrameLayout(this).apply { setBackgroundColor(0xD9121422.toInt()); visibility = View.GONE; setOnClickListener { shut() } }
        root = FrameLayout(this)
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF27345A.toInt(), 0xFF5A5F8C.toInt(), 0xFFA97F86.toInt(), 0xFF38405C.toInt()))
            addView(TextClock(this@DuoDesk).apply { format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = 56f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, dp(56), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
            addView(TextClock(this@DuoDesk).apply { format24Hour = "M月d日 EEEE"; format12Hour = "M月d日 EEEE"; textSize = 15f; setTextColor(0xDDFFFFFF.toInt()); gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(26)) }, LinearLayout.LayoutParams(-1, -2))
            addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        root.addView(deck, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        now = this
        look(intent)
        thread(name = "duo-apps") {
            val pm = packageManager
            val list = runCatching {
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).mapNotNull { r ->
                    val a = r.activityInfo
                    runCatching { App(r.loadLabel(pm).toString(), r.loadIcon(pm), Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(a.packageName, a.name)) }.getOrNull()
                }.filter { it.intent.component?.packageName != packageName }.sortedWith(compareBy(java.text.Collator.getInstance(java.util.Locale.CHINA)) { it.name })
            }.getOrDefault(emptyList())
            runOnUiThread { apps = list; ad.notifyDataSetChanged() }
        }
        // 已经是最底下一层，返回键不做事
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { shut() }
    }

    @Deprecated("安卓 13 以前走这里") override fun onBackPressed() = shut()
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); look(i) }
    override fun onDestroy() { if (now === this) now = null; super.onDestroy() }

    // ---- 最近任务 ----

    class Task(val id: Int, val pkg: String)
    private lateinit var root: FrameLayout
    private lateinit var deck: FrameLayout

    private fun look(i: Intent) {
        if (!i.getBooleanExtra("recents", false)) { if (deck.visibility == View.VISIBLE) hide(); return }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(40), 0, dp(40), 0) }
        for (t in tasks) row.addView(card(t, row), LinearLayout.LayoutParams(dp(220), -2).apply { marginEnd = dp(16) })
        deck.removeAllViews()
        if (tasks.isEmpty()) deck.addView(TextView(this).apply { text = "没有开着的应用"; textSize = 16f; setTextColor(Color.WHITE) }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        else deck.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; clipToPadding = false; addView(row, FrameLayout.LayoutParams(-2, -1)) }, FrameLayout.LayoutParams(-1, -1))
        deck.animate().cancel(); deck.visibility = View.VISIBLE; deck.alpha = 0f; deck.animate().alpha(1f).setDuration(220).withEndAction(null)
        row.translationY = dp(26).toFloat(); row.animate().translationY(0f).setDuration(380).setInterpolator(android.view.animation.PathInterpolator(.05f, .7f, .1f, 1f))
        // 点卡片之间的空处也是退出
        row.setOnClickListener { shut() }
    }

    private fun card(t: Task, row: LinearLayout): View {
        val info = runCatching { packageManager.getApplicationInfo(t.pkg, 0) }.getOrNull()
        val face = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isClickable = true
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(0xFF2C3148.toInt()) }, null)
            addView(ImageView(context).apply { info?.let { setImageDrawable(it.loadIcon(packageManager)) } }, LinearLayout.LayoutParams(dp(72), dp(72)))
            addView(TextView(context).apply { text = info?.loadLabel(packageManager) ?: t.pkg; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; maxLines = 1 }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            setOnClickListener { packageManager.getLaunchIntentForPackage(t.pkg)?.let { open(App("", ColorDrawable(0), it)) } }
        }
        val x = TextView(this).apply {
            text = "✕"; textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; contentDescription = "关掉"
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x24FFFFFF) }, null)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(face, LinearLayout.LayoutParams(-1, dp(340))); addView(x, LinearLayout.LayoutParams(dp(48), dp(48)).apply { topMargin = dp(16) })
            x.setOnClickListener { leave(this, t, row, 0f) }
            swipe(face, this, t, row)
        }
    }

    private val ease = android.view.animation.PathInterpolator(.05f, .7f, .1f, 1f)

    /** 卡片上滑关掉那个应用：跟着手指走，过了四分之一或者甩得够快就关，不够就弹回来。横着滑还是翻卡片。 */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun swipe(face: View, box: View, t: Task, row: LinearLayout) {
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var x0 = 0f; var y0 = 0f; var from = 0f; var drag = false; var v: VelocityTracker? = null
        face.setOnTouchListener { _, e ->
            if (box.tag != null) return@setOnTouchListener true   // 正在飞走
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // 还在弹回的路上又按住：从现在的位置接着走
                    box.animate().cancel(); x0 = e.rawX; y0 = e.rawY; from = box.translationY; drag = false
                    v?.recycle(); v = VelocityTracker.obtain()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - y0
                    if (!drag && abs(dy) > slop && abs(dy) > abs(e.rawX - x0)) {
                        drag = true; y0 = e.rawY; row.parent.requestDisallowInterceptTouchEvent(true)
                        // 已经是滑动，别再当成点开
                        MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL; face.onTouchEvent(this); recycle() }
                    }
                    if (drag) lift(box, from + e.rawY - y0)
                }
            }
            // 卡片自己在动，速度按屏幕上的位置算
            MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY); v?.addMovement(this); recycle() }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                v?.computeCurrentVelocity(1000); val speed = v?.yVelocity ?: 0f; v?.recycle(); v = null
                val go = drag && e.actionMasked == MotionEvent.ACTION_UP && speed < dp(300) && (box.translationY < -face.height / 4f || speed < -dp(800))
                if (go) leave(box, t, row, speed) else if (box.translationY != 0f) box.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(ease).withEndAction(null)
            }
            drag
        }
    }

    /** 往下拉给阻力，往上越远越淡。 */
    private fun lift(box: View, y: Float) {
        box.translationY = if (y > 0) y * .2f else y
        box.alpha = 1f - .5f * (-y / dp(340)).coerceIn(0f, 1f)
    }

    /** 飞出去、关掉，后面的卡片滑过来补上。 */
    private fun leave(box: View, t: Task, row: LinearLayout, speed: Float) {
        if (box.tag != null) return
        box.tag = t; onKill?.invoke(t.id); tasks = tasks - t
        val end = -(box.bottom + dp(20)).toFloat()
        val ms = if (speed < 0) ((box.translationY - end) / -speed * 1000 * 1.6f).toLong().coerceIn(140, 260) else 260L
        box.animate().translationY(end).alpha(0f).setDuration(ms).setInterpolator(android.view.animation.PathInterpolator(.3f, .3f, .6f, 1f)).withEndAction {
            val rest = (0 until row.childCount).map { row.getChildAt(it) }.filter { it !== box }
            fun at(w: View) = IntArray(2).also { w.getLocationOnScreen(it) }[0]
            val was = rest.map { at(it) }
            row.removeView(box)
            if (rest.isEmpty()) return@withEndAction hide()
            row.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    row.viewTreeObserver.removeOnPreDrawListener(this)
                    rest.forEachIndexed { i, w ->
                        val d = (was[i] - at(w)).toFloat()
                        // 只补横向，正被手指拖着的那张竖向不受影响
                        if (d != 0f) android.animation.ObjectAnimator.ofFloat(w, View.TRANSLATION_X, w.translationX + d, 0f).apply { duration = 340; interpolator = ease; setAutoCancel(true); start() }
                    }
                    return true
                }
            })
        }
    }

    private fun hide() { deck.animate().alpha(0f).setDuration(180).withEndAction { deck.visibility = View.GONE } }
    /** 最近任务上按返回：回到刚才的应用；没有就回桌面。桌面上按返回不做事。 */
    private fun shut() {
        if (deck.visibility != View.VISIBLE) return
        if (tasks.isNotEmpty()) moveTaskToBack(true)
        hide()
    }

    private fun open(a: App) {
        val here = if (android.os.Build.VERSION.SDK_INT >= 30) display?.displayId ?: 0 else @Suppress("DEPRECATION") windowManager.defaultDisplay.displayId
        runCatching {
            startActivity(Intent(a.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), ActivityOptions.makeBasic().setLaunchDisplayId(here).toBundle())
        }.onFailure { Duo.init(this); Duo.note("${a.name} 打不开：${it.message?.take(100)}") }
    }

    companion object {
        @Volatile var tasks = emptyList<Task>()
        @Volatile var onKill: ((Int) -> Unit)? = null
        @Volatile private var now: DuoDesk? = null
        /** 刚回了桌面又后悔：让到后面去，露出刚才那个应用。 */
        fun away() { now?.let { d -> d.runOnUiThread { d.moveTaskToBack(true) } } }
    }

    private val ad = object : BaseAdapter() {
        override fun getCount() = apps.size
        override fun getItem(i: Int): Any = apps[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val v = old as? LinearLayout ?: LinearLayout(this@DuoDesk).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(ImageView(context), LinearLayout.LayoutParams(dp(56), dp(56)))
                addView(TextView(context).apply { textSize = 12.5f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setShadowLayer(4f, 0f, 1f, 0x66000000) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }
            (v.getChildAt(0) as ImageView).setImageDrawable(apps[i].icon)
            (v.getChildAt(1) as TextView).text = apps[i].name
            return v
        }
    }
}
