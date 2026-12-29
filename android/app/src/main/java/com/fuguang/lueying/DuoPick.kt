package com.fuguang.lueying

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 操控页里挑图的相册：图和视频混在一起，新的在前，点一张就传。
 * 自己画是为了三种屏：系统的选图页展开时也盖满整屏，这个靠右竖一块，左边的画面照样看得见；展开、合上当场换摆法，不关。
 * 窄于 440dp 从底下上来、三列；440 到 640 四列；再宽靠右。没给看相册时不走这里，用系统的（DuoView.choose）。
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class DuoPick(private val act: Activity, private val low: () -> Int, private val done: (Uri?) -> Unit) : FrameLayout(act) {
    private class Item(val uri: Uri, val at: Long, val long: Long)
    private var all = emptyList<Item>()
    private var docked = false
    private var cell = 0
    private var gone = false
    private val pool = Executors.newFixedThreadPool(3)
    private val kept = object : LruCache<Uri, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(k: Uri, b: Bitmap) = b.allocationByteCount }
    private val slow = PathInterpolator(.05f, .7f, .1f, 1f)
    private val quit = PathInterpolator(.3f, 0f, .8f, .15f)
    private val std = PathInterpolator(.2f, 0f, 0f, 1f)
    private fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()

    private val dim = View(act).apply { setBackgroundColor(Color.BLACK); alpha = 0f; setOnClickListener { close() } }
    private val grid = GridView(act).apply {
        stretchMode = GridView.STRETCH_COLUMN_WIDTH; horizontalSpacing = dp(6f); verticalSpacing = dp(6f); isVerticalScrollBarEnabled = false
        selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT); overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false
        setOnItemClickListener { _, _, i, _ -> if (!gone) { val u = all[i].uri; close(u) } }
        // 按下当帧缩一点，松开或者滚起来就回去；点中和滚动还是网格自己管
        var x = 0f; var y = 0f; var on: View? = null
        fun up() { on?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(180)?.setInterpolator(slow); on = null }
        setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { up(); x = e.x; y = e.y; val i = pointToPosition(x.toInt(), y.toInt()); on = if (i < 0) null else getChildAt(i - firstVisiblePosition); on?.animate()?.scaleX(.95f)?.scaleY(.95f)?.setDuration(70)?.setInterpolator(std) }
                MotionEvent.ACTION_MOVE -> if (kotlin.math.hypot(e.x - x, e.y - y) > dp(8f)) up()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> up()
            }
            false
        }
    }
    private val none = TextView(act).apply { text = "相册是空的"; textSize = 15f; setTextColor(DuoView.MUTE); gravity = Gravity.CENTER; visibility = GONE }
    private val sheet = FrameLayout(act).apply {
        isClickable = true; contentDescription = "相册"; clipToOutline = true
        addView(grid, LayoutParams(-1, -1)); addView(none, LayoutParams(-1, -1))
    }

    private fun read(from: Uri, film: Boolean): List<Item> = runCatching {
        val cols = if (film) arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED, MediaStore.Video.Media.DURATION) else arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED)
        act.contentResolver.query(from, cols, null, null, null)?.use { c -> List(c.count) { c.moveToPosition(it); Item(ContentUris.withAppendedId(from, c.getLong(0)), c.getLong(1), if (film) c.getLong(2) else -1) } }
    }.getOrNull().orEmpty()

    /** 照现在的宽高摆。头一回摆好了再滑进来；之后是换了屏，直接到位。 */
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w == 0 || h == 0 || gone) return
        val wide = w / resources.displayMetrics.density; docked = wide >= 640
        val n = if (wide >= 440 && !docked) 4 else 3; val r = dp(28f).toFloat(); val b = low()
        val sw = if (docked) min((w * .44f).toInt(), dp(400f)) else w
        cell = (sw - dp(20f) - dp(6f) * (n - 1)) / n
        sheet.background = GradientDrawable().apply { setColor(0xFF252528.toInt()); cornerRadii = if (docked) FloatArray(8) { r } else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        sheet.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, if (docked) v.height else v.height + r.toInt(), r) }
        sheet.elevation = if (docked) dp(16f).toFloat() else 0f
        grid.numColumns = n; grid.setPadding(dp(10f), dp(14f), dp(10f), if (docked) dp(12f) else b + dp(12f))
        // 尺寸变化正在排版里头，改布局参数放到这一轮之后
        post {
            if (gone) return@post
            sheet.layoutParams = if (docked) LayoutParams(sw, -1, Gravity.END).apply { setMargins(0, dp(12f), dp(12f), dp(12f)) } else LayoutParams(-1, (h * if (n == 4) .66f else .62f).toInt(), Gravity.BOTTOM)
            pics.notifyDataSetChanged()
            val first = sheet.visibility != VISIBLE; val d = if (docked) .28f else .55f
            sheet.animate().cancel(); dim.animate().alpha(d).setDuration(260).setInterpolator(std)
            if (first) { sheet.visibility = VISIBLE; if (docked) sheet.translationX = sw + dp(20f).toFloat() else sheet.translationY = h * .68f; sheet.animate().translationX(0f).translationY(0f).setDuration(420).setInterpolator(slow) }
            else { sheet.translationX = 0f; sheet.translationY = 0f }
        }
    }

    fun close(u: Uri? = null) {
        if (gone) return
        gone = true; dim.isClickable = false; pool.shutdownNow(); done(u)
        val a = sheet.animate().setDuration(260).setInterpolator(quit)
        if (docked) a.translationX(sheet.width + dp(20f).toFloat()) else a.translationY(sheet.height + dp(8f).toFloat())
        dim.animate().alpha(0f).setDuration(260).setInterpolator(std).withEndAction { (parent as? ViewGroup)?.removeView(this) }
    }
    /** 滑走的时候手指已经归下面的画面了。 */
    override fun dispatchTouchEvent(e: MotionEvent) = if (gone) false else super.dispatchTouchEvent(e)

    private class Cell(act: Activity) : FrameLayout(act) { val face = ImageView(act); val time = TextView(act); var uri: Uri? = null }

    private val pics = object : BaseAdapter() {
        override fun getCount() = all.size
        override fun getItem(i: Int) = all[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, box: ViewGroup): View {
            val c = old as? Cell ?: Cell(act).apply {
                clipToOutline = true; setBackgroundColor(0xFF333337.toInt())
                outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(14f).toFloat()) }
                face.scaleType = ImageView.ScaleType.CENTER_CROP; addView(face, LayoutParams(-1, -1))
                time.textSize = 12f; time.setTextColor(Color.WHITE); time.fontFeatureSettings = "tnum"; time.setShadowLayer(dp(3f).toFloat(), 0f, dp(1f).toFloat(), 0x99000000.toInt())
                addView(time, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(8f), dp(6f)) })
            }
            val it = all[i]; val h = cell * 4 / 3
            if (c.layoutParams?.height != h) c.layoutParams = android.widget.AbsListView.LayoutParams(-1, h)
            c.contentDescription = if (it.long < 0) "图片" else "视频"
            c.time.text = if (it.long < 0) "" else (it.long / 1000).let { s -> "%d:%02d".format(s / 60, s % 60) }
            if (c.uri != it.uri) { c.uri = it.uri; c.face.animate().cancel(); val b = kept.get(it.uri); c.face.setImageBitmap(b); c.face.alpha = 1f; if (b == null) load(c, it.uri) }
            return c
        }
    }

    private fun load(c: Cell, u: Uri) = runCatching { pool.execute {
        if (c.uri != u) return@execute   // 滑过去了
        val b = runCatching { act.contentResolver.loadThumbnail(u, Size(cell, cell * 4 / 3), null) }.getOrNull() ?: return@execute
        act.runOnUiThread { kept.put(u, b); if (c.uri == u) { c.face.setImageBitmap(b); c.face.alpha = 0f; c.face.animate().alpha(1f).setDuration(140) } }
    } }

    init {
        addView(dim, LayoutParams(-1, -1)); addView(sheet, LayoutParams(-1, -1)); sheet.visibility = INVISIBLE
        grid.adapter = pics
        thread(name = "duo-album") {
            val got = (read(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false) + read(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)).sortedByDescending { it.at }
            act.runOnUiThread { all = got; pics.notifyDataSetChanged(); none.visibility = if (got.isEmpty()) VISIBLE else GONE }
        }
    }
}
