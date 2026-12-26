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
            x.setOnClickListener {
                x.isEnabled = false; onKill?.invoke(t.id); tasks = tasks - t
                animate().translationY(-dp(90).toFloat()).alpha(0f).setDuration(220).withEndAction { row.removeView(this); if (row.childCount == 0) hide() }
            }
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
