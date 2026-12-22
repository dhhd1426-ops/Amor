package com.fuguang.lueying

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * 虚拟屏上的桌面：主机里装的应用，点一个就在这块屏上打开。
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
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF27345A.toInt(), 0xFF5A5F8C.toInt(), 0xFFA97F86.toInt(), 0xFF38405C.toInt()))
            addView(TextClock(this@DuoDesk).apply { format24Hour = "HH:mm"; format12Hour = "HH:mm"; textSize = 56f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, dp(56), 0, 0) }, LinearLayout.LayoutParams(-1, -2))
            addView(TextClock(this@DuoDesk).apply { format24Hour = "M月d日 EEEE"; format12Hour = "M月d日 EEEE"; textSize = 15f; setTextColor(0xDDFFFFFF.toInt()); gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(26)) }, LinearLayout.LayoutParams(-1, -2))
            addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        })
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
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { }
    }

    @Deprecated("安卓 13 以前走这里") override fun onBackPressed() {}

    private fun open(a: App) {
        val here = if (android.os.Build.VERSION.SDK_INT >= 30) display?.displayId ?: 0 else @Suppress("DEPRECATION") windowManager.defaultDisplay.displayId
        runCatching {
            startActivity(Intent(a.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), ActivityOptions.makeBasic().setLaunchDisplayId(here).toBundle())
        }.onFailure { Duo.init(this); Duo.note("${a.name} 打不开：${it.message?.take(100)}") }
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
