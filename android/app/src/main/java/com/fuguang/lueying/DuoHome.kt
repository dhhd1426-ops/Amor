package com.fuguang.lueying

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import androidx.core.graphics.PathParser
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 虚拟屏桌面的样子，照用户小米桌面的截图量的（原型 Xo9MTQTXF9uYcrFaV2f3Tz）：五列，列距是屏宽的 18.75%，图标 9.6%，不写名字，
 * 分页加圆点，底下五个常用的，图标能收进文件夹；头一页有时间和天气，第三页有内存。
 * 长按图标弹出「卸载」，点了只是从这个桌面上收走，长按空处的「已隐藏」里能找回来；手指一移动就变成拖着摆：放空格就搬过去，压在另一个图标正中就收成文件夹，偏一点就互换，拖到边上翻页。长按空处也能换壁纸。
 * 摆好的样子和壁纸只存在这台手机上。
 */
@SuppressLint("ViewConstructor")
internal class DuoHome(private val act: Activity, private val open: (Intent) -> Unit) : FrameLayout(act) {
    private class App(val id: String, val icon: Drawable, val name: String, val system: Boolean)
    /** 一个格子：[p] 第几页（-1 是底下那排）、[r] 行、[c] 列；[ids] 不止一个就是文件夹。 */
    private class Slot(var p: Int, var r: Int, var c: Int, val ids: ArrayList<String>)

    private val apps = HashMap<String, App>()
    private val slots = ArrayList<Slot>()
    /** 收走的：应用和它原来的格子（页,行,列），原来在文件夹里的是空的。 */
    private val hid = LinkedHashMap<String, String>().apply { runCatching { JSONObject(Duo.get("desk-hid").ifEmpty { "{}" }).let { o -> o.keys().forEach { put(it, o.getString(it)) } } } }
    private val tiles = HashMap<Slot, Tile>()
    private val back = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val pages = Pages()
    private val dots = Dots()
    private val dock = FrameLayout(act)
    private val slow = PathInterpolator(.05f, .7f, .1f, 1f)
    private val quick = PathInterpolator(.3f, 0f, .8f, .15f)
    private val std = PathInterpolator(.2f, 0f, 0f, 1f)

    // 横着的位置按屏宽，大小和竖着的位置按 g：小米这种长屏上 g 就是屏宽，Fold8 合上、展开屏矮，跟着高收
    private var w = 0f
    private var g = 0f
    private var h = 0f
    private var rows = 8
    private var key = "desk"
    private val u get() = g * .1875f
    private val step get() = (h - g * .675f) / (rows - 1)
    private fun cx(c: Int) = w * (.125f + .1875f * c)
    private fun cy(r: Int) = g * .242f + step * r
    private fun dx(i: Int, n: Int) = w / 2 + (i - (n - 1) / 2f) * w * .1955f
    private val dy get() = h - g * .176f

    init {
        paint()
        addView(back, LayoutParams(-1, -1)); addView(pages, LayoutParams(-1, -1)); addView(dock, LayoutParams(-1, -1)); addView(dots, LayoutParams(-1, -1))
        dock.clipChildren = false; clipChildren = false
    }

    override fun onSizeChanged(nw: Int, nh: Int, ow: Int, oh: Int) {
        super.onSizeChanged(nw, nh, ow, oh)
        // 长屏上横过来是横屏应用压在上面，不跟着重排；大屏本来就能横着用
        if (nw == 0 || nh <= nw && resources.configuration.smallestScreenWidthDp < 600 || nw.toFloat() == w && nh.toFloat() == h) return
        // 换屏时正拖着的放回去、开着的文件夹收掉，都按原来那套摆法存好
        if (w > 0f) {
            removeCallbacks(turn); grab = null
            drag?.let { d -> drag = null; removeView(d.view); if (d.folder != null && d.folder in slots) d.folder.ids += d.ids else slots += d.from; save() }
            while (shut()) {}
        }
        val was = key
        w = nw.toFloat(); h = nh.toFloat(); g = min(w, h * .53f)
        // 每种屏各记各的摆法，展开再合上还是原来的样子
        key = if (resources.configuration.smallestScreenWidthDp >= 600) "desk-open" else if (h < w * 1.8f) "desk-wide" else "desk"
        if (was != key) slots.clear()
        rows = (((h - g * .675f) / u).roundToInt() + 1).coerceIn(5, 12)
        post { dress(); fill(); build(); pages.stay() }
    }

    // ---- 应用 ----

    /** 每次回到前面都对一遍：新装的补到最后，卸掉的拿走。图标只读新的。 */
    fun refresh() {
        weather(); dress2()
        thread(name = "duo-apps") {
            val pm = act.packageManager
            val got = runCatching { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0) }.getOrNull() ?: return@thread
            val list = got.filter { it.activityInfo.packageName != act.packageName }.mapNotNull { r ->
                val a = r.activityInfo; val id = a.packageName + "/" + a.name
                apps[id] ?: runCatching { App(id, r.loadIcon(pm), r.loadLabel(pm).toString(), a.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) }.getOrNull()
            }.sortedWith(compareBy(java.text.Collator.getInstance(java.util.Locale.CHINA)) { it.name })
            val first = if (slots.isEmpty()) favs() else null
            act.runOnUiThread {
                if (drag != null) return@runOnUiThread   // 正拖着，下次回来再对
                val was = apps.keys.toSet()
                apps.clear(); list.forEach { apps[it.id] = it }
                if (was == apps.keys && slots.isNotEmpty()) return@runOnUiThread
                order = list.map { it.id }; if (first != null) likes = first
                fill(); build()
            }
        }
    }
    private var order = emptyList<String>()
    private var likes = emptyList<List<String>>()

    fun launch(id: String) = open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(id.substringBefore('/'), id.substringAfter('/')))

    /** 头一回摆的时候，底下那排和头一页放什么：包名，装了才算。 */
    private fun favs(): List<List<String>> {
        val pm = act.packageManager
        fun who(i: Intent) = runCatching { pm.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.takeIf { it != "android" } }.getOrNull()
        fun cat(c: String) = who(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, c))
        val sms = runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(act) }.getOrNull()
        return listOf(
            listOfNotNull(sms, who(Intent(Intent.ACTION_DIAL)), "com.anthropic.claude", who(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)), who(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com")))),
            listOfNotNull(cat(Intent.CATEGORY_APP_GALLERY) ?: "com.sec.android.gallery3d", cat(Intent.CATEGORY_APP_MUSIC), cat(Intent.CATEGORY_APP_CALENDAR), "com.samsung.android.app.notes", "com.sec.android.app.clockpackage", "com.android.settings"),
        )
    }

    // ---- 摆放 ----

    /** 小组件占着的格子。 */
    private fun held(p: Int, r: Int, c: Int) = p == 0 && (r < 2 || r == rows - 3 && c < 2) || p == 2 && r < 2 && c > 2
    private fun free(p: Int, r: Int, c: Int) = !held(p, r, c) && slots.none { it.p == p && it.r == r && it.c == c }
    private fun last() = max(2, slots.maxOfOrNull { it.p } ?: 0)

    /** 从 [from] 页起第一个空格。 */
    private fun room(from: Int): Triple<Int, Int, Int> {
        var p = max(0, from)
        while (true) { for (r in 0 until rows) for (c in 0..4) if (free(p, r, c)) return Triple(p, r, c); p++ }
    }
    private fun put(from: Int, ids: List<String>) { val (p, r, c) = room(from); slots += Slot(p, r, c, ArrayList(ids)) }

    private fun fill() {
        if (w == 0f || apps.isEmpty()) return
        if (slots.isEmpty()) load()
        if (slots.isEmpty()) first() else {
            slots.forEach { s -> s.ids.retainAll { it in apps && it !in hid } }; slots.removeAll { it.ids.isEmpty() }
            // 换了屏幕尺寸，行数少了的往里收
            for (s in slots.filter { it.p >= 0 && (it.r >= rows || held(it.p, it.r, it.c)) }) { slots -= s; put(s.p, s.ids) }
            val have = slots.flatMap { it.ids }.toSet()
            for (id in order) if (id !in have && id !in hid) put(last(), listOf(id))
        }
        tidy(); save()
    }

    private fun first() {
        val rest = LinkedHashSet(order)
        fun take(pkg: String) = rest.firstOrNull { it.startsWith("$pkg/") }?.also { rest -= it }
        likes.getOrNull(0).orEmpty().distinct().mapNotNull { take(it) }.take(5).forEachIndexed { i, id -> slots += Slot(-1, 0, i, arrayListOf(id)) }
        likes.getOrNull(1).orEmpty().distinct().mapNotNull { take(it) }.take(6).forEachIndexed { i, id -> slots += Slot(0, rows - 2 + i / 3, i % 3, arrayListOf(id)) }
        fun set(test: (String) -> Boolean) { val l = rest.filter(test); if (l.size > 1) { rest -= l.toSet(); put(1, l) } }
        set { apps[it]?.system == true }
        set { id -> SHOP.any { id.startsWith(it) } }
        set { id -> READ.any { id.startsWith(it) } }
        rest.forEach { put(1, listOf(it)) }
    }

    private fun tidy() { slots.filter { it.p < 0 }.sortedBy { it.c }.forEachIndexed { i, s -> s.c = i } }

    private fun load() = runCatching {
        val a = JSONArray(Duo.get(key).ifEmpty { Duo.get("desk") }.ifEmpty { return@runCatching })
        for (i in 0 until a.length()) a.getJSONObject(i).let { o -> val l = o.getJSONArray("a"); slots += Slot(o.getInt("p"), o.getInt("r"), o.getInt("c"), ArrayList(List(l.length()) { l.getString(it) })) }
    }.onFailure { slots.clear() }
    private fun save() = Duo.put(key, JSONArray(slots.map { JSONObject().put("p", it.p).put("r", it.r).put("c", it.c).put("a", JSONArray(it.ids)) }).toString())

    /** 照 [slots] 摆一遍。已经在屏幕上的滑过去，新的直接出现。 */
    private fun build(move: Boolean = false) {
        if (w == 0f) return
        pages.count(max(last() + 1, if (drag != null) pages.n else 0))
        val gone = tiles.keys - slots.toSet(); gone.forEach { s -> tiles.remove(s)?.let { (it.parent as? FrameLayout)?.removeView(it) } }
        val n = slots.count { it.p < 0 }
        for (s in slots) {
            val t = tiles.getOrPut(s) { Tile(s) }; val home = if (s.p < 0) dock else pages.page(s.p)
            val x = (if (s.p < 0) dx(s.c, n) else cx(s.c)) - t.size / 2; val y = (if (s.p < 0) dy else cy(s.r)) - t.size / 2
            t.look()
            if (t.parent !== home) { (t.parent as? FrameLayout)?.removeView(t); t.animate().cancel(); t.scaleX = 1f; t.scaleY = 1f; home.addView(t, LayoutParams(t.size.toInt(), t.size.toInt())); t.x = x; t.y = y }
            else if (move) t.animate().x(x).y(y).setDuration(320).setInterpolator(slow) else { t.x = x; t.y = y }
        }
        dots.invalidate()
    }

    // ---- 图标 ----

    private val glass = Paint(Paint.ANTI_ALIAS_FLAG)

    /** 一个图标或文件夹。看着是屏宽的 9.6%，手指能点的是一整格。 */
    @SuppressLint("ViewConstructor")
    private inner class Tile(val s: Slot) : View(act) {
        val size = u * .94f
        private var lit = 0f
        init {
            isClickable = true; isHapticFeedbackEnabled = true; look()
            setOnClickListener { if (s.ids.size > 1) unfold(this, s) else s.ids.firstOrNull()?.let { if (s.p == -2 && fold.let { it != null && it.slot == null }) show(this, it) else launch(it) } }
            setOnLongClickListener { hold(this); true }
        }
        fun look() { contentDescription = if (s.ids.size > 1) "文件夹" else apps[s.ids.firstOrNull()]?.name; invalidate() }
        /** 拖着的图标压在正中：鼓起来，松手就收到一起。 */
        fun ripe(v: Boolean) {
            val to = if (v) 1f else 0f; if (lit == to) return
            lit = to; animate().scaleX(1f + .18f * to).scaleY(1f + .18f * to).setDuration(180).setInterpolator(std); invalidate()
        }
        override fun drawableStateChanged() {
            super.drawableStateChanged()
            if (drag?.view === this || grab?.t === this || lit > 0f) return
            val down = isPressed; animate().scaleX(if (down) .88f else 1f).scaleY(if (down) .88f else 1f).setDuration(if (down) 70 else 200).setInterpolator(if (down) std else slow)
        }
        private fun icon(c: Canvas, id: String, l: Float, t: Float, k: Float) { apps[id]?.icon?.apply { setBounds(l.roundToInt(), t.roundToInt(), (l + k).roundToInt(), (t + k).roundToInt()); draw(c) } }
        override fun onDraw(c: Canvas) {
            val m = width / 2f
            if (s.ids.size == 1 && lit == 0f) { val k = g * .108f; icon(c, s.ids[0], m - k / 2, m - k / 2, k); return }
            val k = g * .108f; val l = m - k / 2; val r = k * .32f
            glass.style = Paint.Style.FILL; glass.color = 0x38FFFFFF; c.drawRoundRect(l, l, l + k, l + k, r, r, glass)
            glass.style = Paint.Style.STROKE; glass.strokeWidth = g * .002f; glass.color = 0x57FFFFFF; c.drawRoundRect(l, l, l + k, l + k, r, r, glass)
            val g = k * .26f; val gap = (k - g * 3) / 4 * .9f; val o = (k - g * 3 - gap * 2) / 2
            s.ids.take(9).forEachIndexed { i, id -> icon(c, id, l + o + (g + gap) * (i % 3), l + o + (g + gap) * (i / 3), g) }
        }
    }

    // ---- 翻页 ----

    private inner class Pages : FrameLayout(act) {
        var n = 0
            private set
        var at = 0
            private set
        private var run: ValueAnimator? = null
        private var x0 = 0f; private var y0 = 0f; private var s0 = 0; private var drags = false
        private var v: VelocityTracker? = null
        private val slop = ViewConfiguration.get(act).scaledTouchSlop
        private val press = Runnable { if (!drags) { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); offer() } }
        init { clipChildren = false }

        fun page(i: Int) = getChildAt(i) as FrameLayout
        fun count(k: Int) {
            while (childCount < k) addView(FrameLayout(act).apply { clipChildren = false })
            while (childCount > k) removeViewAt(childCount - 1)
            n = k; if (at >= k) go(k - 1)
        }
        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { for (i in 0 until childCount) getChildAt(i).layout(i * (r - l), 0, (i + 1) * (r - l), b - t) }
        /** 屏宽变了，停在原来那一页。 */
        fun stay() { run?.cancel(); scrollTo(at.coerceIn(0, max(0, n - 1)) * width, 0) }
        fun go(k: Int, speed: Float = 0f) {
            at = k.coerceIn(0, max(0, n - 1)); run?.cancel()
            val a = scrollX; val b = at * width; if (a == b) return
            run = ValueAnimator.ofInt(a, b).apply {
                duration = if (abs(speed) > 1f) (abs(b - a) / abs(speed) * 1000 * 2.2f).toLong().coerceIn(220, 420) else 420; interpolator = slow
                addUpdateListener { scrollTo(it.animatedValue as Int, 0) }; start()
            }
        }
        override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); dots.invalidate() }

        private fun eye(e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v?.recycle(); v = VelocityTracker.obtain(); x0 = e.x; y0 = e.y; s0 = scrollX
                    // 还在滑的时候按住：停下来接着走，不算点图标
                    drags = run?.isRunning == true; run?.cancel()
                }
                MotionEvent.ACTION_MOVE -> if (!drags && abs(e.x - x0) > slop && abs(e.x - x0) > abs(e.y - y0)) { drags = true; x0 = e.x; s0 = scrollX }
            }
            v?.addMovement(e)
            if (e.actionMasked != MotionEvent.ACTION_DOWN && (drags || abs(e.y - y0) > slop) || e.actionMasked == MotionEvent.ACTION_UP) removeCallbacks(press)
        }
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean { eye(e); if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) if (!drags) go(at); return drags }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { wall?.let { unoffer() }; postDelayed(press, 500); return true }
            eye(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> if (drags) { val x = s0 - (e.x - x0); val m = (n - 1f) * width; scrollTo((if (x < 0) x * .3f else if (x > m) m + (x - m) * .3f else x).roundToInt(), 0) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(press); v?.computeCurrentVelocity(1000); val s = v?.xVelocity ?: 0f; v?.recycle(); v = null
                    val near = scrollX / width.toFloat()
                    go(if (!drags) at else if (abs(s) > w * .5f) (if (s < 0) kotlin.math.floor(near).toInt() + 1 else kotlin.math.ceil(near).toInt() - 1) else near.roundToInt(), s)
                    drags = false
                }
            }
            return true
        }
        fun drop() = removeCallbacks(press)
    }

    private inner class Dots : View(act) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val gap get() = g * .0424f
        private fun x(i: Int) = w / 2 + (i - (pages.n - 1) / 2f) * gap
        private val mid get() = h - g * .303f
        override fun onDraw(c: Canvas) {
            if (w == 0f || pages.n < 2) return
            val at = pages.scrollX / w
            for (i in 0 until pages.n) { pen.alpha = (92 + 163 * (1 - abs(at - i)).coerceIn(0f, 1f)).toInt(); c.drawCircle(x(i), mid, g * .009f, pen) }
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (abs(e.y - mid) > g * .035f || abs(e.x - w / 2) > gap * (pages.n / 2f + .5f)) return false
            if (e.actionMasked == MotionEvent.ACTION_UP) pages.go(((e.x - x(0)) / gap).roundToInt())
            return true
        }
    }

    // ---- 文件夹 ----

    /** [slot] 是哪个文件夹；空的是「已隐藏」。 */
    private inner class Fold(val slot: Slot?) {
        lateinit var inner: FrameLayout
        val ids get() = slot?.ids ?: hid.keys.filter { it in apps }
        val veil = FrameLayout(act).apply { setBackgroundColor(0x57141624); alpha = 0f; setOnClickListener { shut() } }
        val pad = FrameLayout(act)
    }
    private var fold: Fold? = null

    /** 从那个格子长出来；点空处、按返回缩回去。 */
    private fun unfold(t: View, slot: Slot?) {
        if (fold != null) return
        val f = Fold(slot); fold = f
        val side = g * .72f; val inner = FrameLayout(act).apply { clipChildren = false }; f.inner = inner; lay(f)
        f.pad.background = GradientDrawable().apply { cornerRadius = g * .09f; setColor(0x33FFFFFF); setStroke(max(1, (g * .0016f).toInt()), 0x42FFFFFF) }
        f.pad.clipToOutline = true; f.pad.isClickable = true
        f.pad.addView(ScrollView(act).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER; addView(inner, LayoutParams(-1, -2)) }, LayoutParams(-1, -1))
        f.veil.addView(f.pad, LayoutParams(side.toInt(), side.toInt(), Gravity.CENTER)); addView(f.veil, LayoutParams(-1, -1))
        val a = IntArray(2); t.getLocationOnScreen(a); val b = IntArray(2); getLocationOnScreen(b)
        val k = g * .108f / side
        f.pad.tag = floatArrayOf(a[0] - b[0] + t.width / 2 - w / 2, a[1] - b[1] + t.height / 2 - h / 2, k)
        f.pad.translationX = (f.pad.tag as FloatArray)[0]; f.pad.translationY = (f.pad.tag as FloatArray)[1]; f.pad.scaleX = k; f.pad.scaleY = k; f.pad.alpha = .3f
        f.pad.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(380).setInterpolator(slow)
        f.veil.animate().alpha(1f).setDuration(260)
        icons(0f, 200)
        if (Build.VERSION.SDK_INT >= 31) back.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(g * .04f, g * .04f, android.graphics.Shader.TileMode.CLAMP))
    }
    /** 排文件夹里的图标。少了一个时，后面的滑过来补上。 */
    private fun lay(f: Fold) {
        val line = g * .21f; val ids = f.ids; val old = (0 until f.inner.childCount).map { f.inner.getChildAt(it) as Tile }
        old.filter { it.s.ids[0] !in ids }.forEach { f.inner.removeView(it) }
        ids.forEachIndexed { i, id ->
            val was = old.firstOrNull { it.s.ids[0] == id }; val k = was ?: Tile(Slot(-2, i / 3, i % 3, arrayListOf(id))).also { f.inner.addView(it, LayoutParams(it.size.toInt(), it.size.toInt())) }
            val x = g * .15f + line * (i % 3) - k.size / 2; val y = g * .15f + line * (i / 3) - k.size / 2
            if (was != null) k.animate().x(x).y(y).setDuration(320).setInterpolator(slow) else { k.x = x; k.y = y }
        }
        f.inner.minimumHeight = max(g * .72f, g * .3f + line * ((ids.size + 2) / 3 - 1)).toInt()
    }
    private fun icons(a: Float, ms: Long) { for (v in listOf(pages, dots, dock)) v.animate().alpha(a).setDuration(ms).setInterpolator(std) }

    /** 收起文件夹或者壁纸按钮。开着才算数。 */
    fun shut(): Boolean {
        if (menu != null) { unmenu(); return true }
        if (wall != null) { unoffer(); return true }
        val f = fold ?: return false; fold = null
        val g = f.pad.tag as FloatArray
        f.veil.isClickable = false; f.pad.isClickable = false
        f.pad.animate().translationX(g[0]).translationY(g[1]).scaleX(g[2]).scaleY(g[2]).alpha(0f).setDuration(200).setInterpolator(quick)
        f.veil.animate().alpha(0f).setDuration(200).withEndAction { removeView(f.veil) }
        icons(1f, 200); if (Build.VERSION.SDK_INT >= 31) back.setRenderEffect(null)
        return true
    }

    /** 按了桌面键：收起东西，回到头一页。 */
    fun home() { if (drag == null && !shut()) pages.go(0) }

    // ---- 拖着摆 ----

    private class Drag(val view: Tile, val ids: List<String>, val from: Slot, val folder: Slot?, val gx: Float, val gy: Float) { var over: Tile? = null }
    private var drag: Drag? = null
    private var fx = 0f
    private var fy = 0f
    private val turn = Runnable { flip() }
    private var side = 0

    // 长按以后：先弹「卸载」，手指动了再拖
    private class Grab(val t: Tile, val x: Float, val y: Float)
    private var grab: Grab? = null
    private var eat = false     // 这一下只是用来收起「卸载」
    private var menu: TextView? = null
    private var on: Tile? = null
    private val slop = ViewConfiguration.get(act).scaledTouchSlop

    private fun hold(t: Tile) {
        if (drag != null || pages.childCount == 0 || t.s.p == -2 && fold?.slot == null) return
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); pages.drop()
        grab = Grab(t, fx, fy)
        // 按着的那个收到「取消」，松手时才不会当成点开
        MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0).let { super.dispatchTouchEvent(it); it.recycle() }
        t.animate().scaleX(1.14f).scaleY(1.14f).setDuration(200).setInterpolator(slow)
        if (t.s.ids.size == 1) menu(t)
    }

    private fun menu(t: Tile) {
        unmenu(); on = t
        val a = IntArray(2); t.getLocationOnScreen(a); val b = IntArray(2); getLocationOnScreen(b)
        val cx = a[0] - b[0] + t.width / 2f; val cy = a[1] - b[1] + t.height / 2f
        val v = chip("卸载") { hide(t) }; menu = v
        v.measure(0, 0); val vw = v.measuredWidth; val vh = (g * .13f).toInt(); val m = g * .03f
        val x = (cx - vw / 2).coerceIn(m, w - vw - m); val up = cy - g * .092f - vh; val low = up < m
        addView(v, LayoutParams(vw, vh)); v.x = x; v.y = if (low) cy + g * .092f else up
        v.pivotX = cx - x; v.pivotY = if (low) 0f else vh.toFloat(); v.alpha = 0f; v.scaleX = .6f; v.scaleY = .6f
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(slow)
    }
    private fun unmenu() {
        on?.let { if (drag == null) it.animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(slow) }; on = null
        val v = menu ?: return; menu = null; v.isClickable = false
        v.animate().alpha(0f).scaleX(.86f).scaleY(.86f).setDuration(140).setInterpolator(quick).withEndAction { removeView(v) }
    }

    /** 从桌面上收走，应用还在手机里。记住原来的格子。 */
    private fun hide(t: Tile) {
        on = null; unmenu(); t.isClickable = false; val id = t.s.ids[0]; val f = fold
        t.animate().scaleX(.3f).scaleY(.3f).alpha(0f).setDuration(220).setInterpolator(quick).withEndAction {
            hid[id] = if (t.s.p >= 0) "${t.s.p},${t.s.r},${t.s.c}" else ""
            if (t.s.p == -2) f?.slot?.ids?.remove(id) else slots -= t.s
            settle(f)
        }
    }

    /** 「已隐藏」里点一下：回到原来的格子，被占了就放到眼前这一页的空处。 */
    private fun show(t: Tile, id: String) {
        t.isClickable = false; val f = fold
        t.animate().scaleX(.3f).scaleY(.3f).alpha(0f).setDuration(200).setInterpolator(quick).withEndAction {
            val at = hid.remove(id).orEmpty().split(',').mapNotNull { it.toIntOrNull() }
            if (at.size == 3 && at[1] < rows && free(at[0], at[1], at[2])) slots += Slot(at[0], at[1], at[2], arrayListOf(id)) else put(pages.at, listOf(id))
            settle(f)
        }
    }

    private fun settle(f: Fold?) {
        Duo.put("desk-hid", JSONObject(hid as Map<*, *>).toString())
        slots.removeAll { it.ids.isEmpty() }; tidy(); save(); build(true)
        if (f != null && f === fold) { lay(f); if (f.ids.isEmpty()) shut() }
    }

    private fun lift(t: Tile, px: Float, py: Float) {
        val a = IntArray(2); t.getLocationOnScreen(a); val b = IntArray(2); getLocationOnScreen(b)
        val x = (a[0] - b[0]).toFloat(); val y = (a[1] - b[1]).toFloat()
        val inside = t.s.p == -2; val folder = if (inside) fold?.slot else null
        val g = Tile(Slot(t.s.p, t.s.r, t.s.c, ArrayList(t.s.ids)))
        drag = Drag(g, t.s.ids.toList(), t.s, folder, px - x - t.size / 2, py - y - t.size / 2)
        on = null; unmenu()
        if (folder != null) { folder.ids.removeAll(t.s.ids.toSet()); t.visibility = INVISIBLE; shut() } else slots -= t.s
        build(true)
        addView(g, LayoutParams(g.size.toInt(), g.size.toInt())); g.x = x; g.y = y
        g.animate().scaleX(1.14f).scaleY(1.14f).setDuration(160).setInterpolator(std)
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        fx = e.x; fy = e.y
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { grab = null; eat = false; menu?.let { m -> if (e.x < m.x || e.x > m.x + m.width || e.y < m.y || e.y > m.y + m.height) { eat = true; unmenu() } } }
        val end = e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
        if (eat) { if (end) eat = false; return true }
        grab?.let { g ->
            if (e.actionMasked == MotionEvent.ACTION_MOVE && hypot(e.x - g.x, e.y - g.y) > slop) { grab = null; lift(g.t, g.x, g.y) }
            else { if (end) { grab = null; if (menu == null) g.t.animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(slow) }; return true }
        }
        val d = drag ?: return super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val x = e.x - d.gx; val y = e.y - d.gy
                d.view.x = x - d.view.size / 2; d.view.y = y - d.view.size / 2
                val o = under(x, y); if (o !== d.over) { d.over?.ripe(false); d.over = o; o?.ripe(true) }
                val s = if (x < w * .05f) -1 else if (x > w * .95f) 1 else 0
                if (s != side) { side = s; removeCallbacks(turn); if (s != 0) postDelayed(turn, 480) }
            }
            MotionEvent.ACTION_UP -> land(e.x - d.gx, e.y - d.gy)
            MotionEvent.ACTION_CANCEL -> land(null, 0f)
        }
        return true
    }

    /** 停在边上：翻一页，还停着就接着翻；最后一页再往右多给一页空的。 */
    private fun flip() {
        if (drag == null || side == 0) return
        val k = pages.at + side; if (k < 0 || k > 11) return
        if (k == pages.n) { if (slots.none { it.p == k - 1 }) return; pages.count(k + 1); dots.invalidate(); post { pages.go(k) } } else pages.go(k)
        postDelayed(turn, 760)
    }

    private fun low(y: Float) = y > dy - g * .1f
    /** 正中压着的那个。 */
    private fun under(x: Float, y: Float): Tile? {
        val n = slots.count { it.p < 0 }
        return slots.firstOrNull { s -> if (s.p < 0) hypot(dx(s.c, n) - x, dy - y) < u * .27f else s.p == pages.at && !low(y) && hypot(cx(s.c) - x, cy(s.r) - y) < u * .27f }?.let { tiles[it] }
    }

    private fun land(x: Float?, y: Float) {
        val d = drag ?: return
        removeCallbacks(turn); side = 0; val over = d.over; over?.ripe(false)
        val s = Slot(d.from.p, d.from.r, d.from.c, ArrayList(d.ids))
        /** 放回原处：文件夹里拿出来的回文件夹。 */
        fun undo() { if (d.folder != null && d.folder in slots) d.folder.ids += d.ids else { slots += s; if (s.p < 0) { slots.filter { it.p < 0 && it !== s && it.c >= s.c }.forEach { it.c++ } } } }
        /** 被挤开的那个去哪：拖的这个原来的位置；没有就找空格。 */
        fun cede(o: Slot) {
            if (d.folder == null && d.from.p >= 0) { o.p = d.from.p; o.r = d.from.r; o.c = d.from.c }
            else if (d.folder == null) { o.p = -1; o.r = 0; o.c = d.from.c }
            else room(pages.at).let { (p, r, c) -> o.p = p; o.r = r; o.c = c }
        }
        var into: Slot? = null
        if (x == null) undo()
        else if (over != null && over.s in slots) { over.s.ids += d.ids; into = over.s }
        else if (low(y)) {
            val row = slots.filter { it.p < 0 }.sortedBy { it.c }
            s.p = -1; s.r = 0
            if (row.size < 5) { val i = row.count { dx(it.c, row.size) < x }; row.forEach { if (it.c >= i) it.c++ }; s.c = i; slots += s }
            else { val o = row.minBy { abs(dx(it.c, row.size) - x) }; s.c = o.c; cede(o); slots += s }
        } else {
            val p = pages.at; val c = ((x - cx(0)) / (w * .1875f)).roundToInt().coerceIn(0, 4); val r = ((y - cy(0)) / step).roundToInt().coerceIn(0, rows - 1)
            val o = slots.firstOrNull { it.p == p && it.r == r && it.c == c }
            if (held(p, r, c)) {
                val near = (0 until rows).flatMap { a -> (0..4).map { a to it } }.filter { free(p, it.first, it.second) }.minByOrNull { hypot(cx(it.second) - x, cy(it.first) - y) }
                if (near == null) undo() else { s.p = p; s.r = near.first; s.c = near.second; slots += s }
            } else { if (o != null) cede(o); s.p = p; s.r = r; s.c = c; slots += s }
        }
        slots.removeAll { it.ids.isEmpty() }
        tidy(); save(); drag = null; build(true)
        // 影子落到位再换成真的
        val g = d.view; val real = tiles[into ?: s] ?: d.folder?.let { tiles[it] }
        if (real == null) { removeView(g); return }
        val a = IntArray(2); val b = IntArray(2); getLocationOnScreen(b); (real.parent as View).getLocationOnScreen(a)
        val n = slots.count { it.p < 0 }; val q = real.s
        val tx = a[0] - b[0] + (if (q.p < 0) dx(q.c, n) else cx(q.c)) - g.size / 2; val ty = a[1] - b[1] + (if (q.p < 0) dy else cy(q.r)) - g.size / 2
        val fresh = real.s === s; if (fresh) real.alpha = 0f
        g.animate().x(tx).y(ty).scaleX(if (fresh) 1f else .3f).scaleY(if (fresh) 1f else .3f).alpha(if (fresh) 1f else 0f).setDuration(260).setInterpolator(slow).withEndAction { real.alpha = 1f; removeView(g) }
    }

    // ---- 壁纸 ----

    private val file get() = File(act.filesDir, "duo-desk.jpg")
    private var wall: android.widget.LinearLayout? = null
    private val hush = Runnable { unoffer() }

    private fun paint() {
        back.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF27345A.toInt(), 0xFF5A5F8C.toInt(), 0xFFA97F86.toInt(), 0xFF38405C.toInt()))
        if (file.exists()) thread(name = "duo-wall") { val b = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull(); act.runOnUiThread { show(b) } }
    }
    private fun show(b: android.graphics.Bitmap?) { if (b == null) return; back.animate().cancel(); back.setImageBitmap(b); back.alpha = .4f; back.animate().alpha(1f).setDuration(320).setInterpolator(std) }

    /** 长按空处：露出「换壁纸」，收走过应用的旁边多一个「已隐藏」，四秒不点就收起来。 */
    private fun offer() {
        if (wall != null || w == 0f) return
        val v = android.widget.LinearLayout(act)
        fun add(c: TextView) = v.addView(c, android.widget.LinearLayout.LayoutParams(-2, -1).apply { if (v.childCount > 0) leftMargin = (g * .026f).toInt() })
        add(chip("换壁纸") { unoffer(); pick() })
        if (hid.keys.any { it in apps }) add(chip("已隐藏") {}.apply { setOnClickListener { val c = this; unoffer(); unfold(c, null) } })
        wall = v; addView(v, LayoutParams(-2, (g * .13f).toInt(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (g * .36f).toInt() })
        v.alpha = 0f; v.translationY = g * .05f; v.animate().alpha(1f).translationY(0f).setDuration(300).setInterpolator(slow); postDelayed(hush, 4000)
    }

    private fun chip(s: String, go: () -> Unit) = TextView(act).apply {
            text = s; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_PX, g * .038f); gravity = Gravity.CENTER; isClickable = true
            setPadding((g * .065f).toInt(), 0, (g * .065f).toInt(), 0)
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { cornerRadius = g * .07f; setColor(0xE6252528.toInt()) }, null)
            setOnClickListener { go() }
    }
    private fun unoffer() { removeCallbacks(hush); val v = wall ?: return; wall = null; for (i in 0 until v.childCount) v.getChildAt(i).isClickable = false; v.animate().alpha(0f).translationY(g * .03f).setDuration(180).setInterpolator(std).withEndAction { removeView(v) } }

    @Suppress("DEPRECATION")
    private fun pick() {
        val old = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        if (Build.VERSION.SDK_INT < 33 || runCatching { act.startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), WALL) }.isFailure) runCatching { act.startActivityForResult(old, WALL) }
    }

    /** 挑好了：缩到屏幕这么大存一份，原图之后删了也不影响。 */
    fun picked(u: android.net.Uri) {
        thread(name = "duo-wall") {
            val b = runCatching {
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(act.contentResolver, u)) { d, i, _ ->
                    d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val k = min(1f, max(w / i.size.width, h / i.size.height)); d.setTargetSize(max(1, (i.size.width * k).roundToInt()), max(1, (i.size.height * k).roundToInt()))
                }.also { b -> val t = File(file.path + ".new"); t.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }; t.renameTo(file) }
            }.onFailure { Duo.note("壁纸没换成：${it.message?.take(80)}") }.getOrNull()
            act.runOnUiThread { show(b) }
        }
    }

    // ---- 时间、天气、内存 ----

    private var sky: Sky? = null; private var skyText: TextView? = null
    private var card: FrameLayout? = null; private var big: TextView? = null; private var small: TextView? = null; private var mark: Sky? = null
    private var gb: TextView? = null; private var fire: DuoView.Glyph? = null

    private fun words(px: Float, color: Int = Color.WHITE) = TextView(act).apply { setTextSize(TypedValue.COMPLEX_UNIT_PX, px); setTextColor(color); includeFontPadding = false; maxLines = 1 }
    private fun at(l: Float, t: Float, lw: Int = -2, lh: Int = -2, g: Int = Gravity.TOP or Gravity.START) = LayoutParams(lw, lh, g).apply { if (g and Gravity.END == Gravity.END) marginEnd = l.toInt() else leftMargin = l.toInt(); if (g and Gravity.BOTTOM == Gravity.BOTTOM) bottomMargin = t.toInt() else topMargin = t.toInt() }

    /** 小组件只搭一次，尺寸变了重搭。 */
    private fun dress() {
        tiles.clear(); pages.removeAllViews(); dock.removeAllViews(); pages.count(max(3, last() + 1))
        val a = pages.page(0)
        fun clock(f: String, px: Float) = TextClock(act).apply { format24Hour = f; format12Hour = f; setTextSize(TypedValue.COMPLEX_UNIT_PX, px); setTextColor(Color.WHITE); includeFontPadding = false; setShadowLayer(g * .006f, 0f, g * .002f, 0x40000000) }
        a.addView(clock("HH:mm", g * .1f).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL); letterSpacing = -.03f }, at(w * .105f, g * .2f))
        a.addView(clock("M月d日 EEE a", g * .03f), at(w * .105f, g * .315f))
        sky = Sky(true).also { a.addView(it, at(w * .1675f - g * .0425f, g * .208f, (g * .085f).toInt(), (g * .085f).toInt(), Gravity.TOP or Gravity.END)) }
        skyText = words(g * .03f).also { it.gravity = Gravity.CENTER; it.setShadowLayer(g * .006f, 0f, g * .002f, 0x40000000); a.addView(it, at(w * .1675f - g * .1f, g * .315f, (g * .2f).toInt(), -2, Gravity.TOP or Gravity.END)) }
        card = FrameLayout(act).apply {
            background = GradientDrawable().apply { cornerRadius = g * .04f; setColor(0xEB201F21.toInt()) }
            big = words(g * .047f).also { it.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); addView(it, at(g * .026f, g * .016f)) }
            small = words(g * .023f, 0xFFB4B2AD.toInt()).also { addView(it, at(g * .026f, g * .068f)) }
            mark = Sky(false).also { addView(it, at(g * .022f, g * .014f, (g * .054f).toInt(), (g * .054f).toInt(), Gravity.TOP or Gravity.END)) }
        }.also { a.addView(it, at(w * .073f, cy(rows - 3) - g * .0525f, (g * .292f).toInt(), (g * .105f).toInt())) }
        pages.page(2).addView(memory(), at(w * .635f, g * .19f, (g * .292f).toInt(), (g * .292f).toInt()))
        weather(); dress2()
    }

    private fun memory() = FrameLayout(act).apply {
        background = GradientDrawable().apply { cornerRadius = g * .044f; setColor(0xFFF4F3F1.toInt()) }
        contentDescription = "清理内存"; isClickable = true
        gb = words(g * .06f, 0xFF2B2A28.toInt()).also { it.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); addView(it, at(g * .026f, g * .026f)) }
        addView(words(g * .023f, 0xFF8D8A84.toInt()).apply { text = "GB 可用内存" }, at(g * .027f, g * .1f))
        addView(FrameLayout(act).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }; clipToOutline = true
            fire = DuoView.Glyph(act).apply { set(ROCKET, 0xFFEE9A35.toInt()) }.also { addView(it, LayoutParams(-1, -1)) }
        }, at(g * .027f, g * .027f, (g * .106f).toInt(), (g * .106f).toInt(), Gravity.BOTTOM or Gravity.END))
        setOnTouchListener { v, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> v.animate().scaleX(.97f).scaleY(.97f).setDuration(70); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(slow) }; false }
        setOnClickListener { sweep() }
    }

    private fun avail() = ActivityManager.MemoryInfo().also { act.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem / 1073741824f
    private var shown = 0f
    private var busy = false
    private fun dress2() { val v = gb ?: return; if (!busy) { shown = avail(); v.text = "%.2f".format(java.util.Locale.US, shown) } }

    /** 请系统把退到后台、随时能收的进程收掉；正在响的、常驻的它自己会留着。 */
    private fun sweep() {
        if (busy) return
        busy = true; val f = fire ?: return; val d = f.height * 1.0f
        f.animate().translationY(d * .12f).setDuration(180).setInterpolator(std).withEndAction {
            f.animate().translationY(-d).setDuration(240).setInterpolator(quick).withEndAction { f.translationY = d; f.animate().translationY(0f).setDuration(340).setInterpolator(slow) }
        }
        thread(name = "duo-sweep") {
            runCatching { DuoSh.shell("am kill-all"); Thread.sleep(700) }.onFailure { Duo.note("内存没清成：${it.message?.take(80)}") }
            act.runOnUiThread {
                val to = avail()
                ValueAnimator.ofFloat(shown, to).apply { duration = 600; interpolator = slow; addUpdateListener { shown = it.animatedValue as Float; gb?.text = "%.2f".format(java.util.Locale.US, shown) }; start() }
                postDelayed({ busy = false }, 620)
            }
        }
    }

    /** 天气半小时查一次，用 App 记着的位置；没给过定位就不显示。 */
    private fun weather() {
        val o = runCatching { JSONObject(Duo.get("desk-wx")) }.getOrNull()
        fun put(o: JSONObject?) {
            val on = o != null && System.currentTimeMillis() - o.optLong("at") < 6 * 3600_000L
            for (v in listOf(sky, skyText, card)) v?.visibility = if (on) VISIBLE else GONE
            if (o == null || !on) return
            val k = Wx.kind(o.optInt("c")); sky?.set(k); mark?.set(k)
            skyText?.text = "${Wx.word(o.optInt("c"))} ${o.optInt("t")}°C"; big?.text = "${o.optInt("t")}°"; small?.text = "体感温度 ${o.optInt("f")}°"
        }
        put(o)
        if (asking || o != null && System.currentTimeMillis() - o.optLong("at") < 1800_000L) return
        asking = true
        thread(name = "duo-wx") {
            val n = runCatching { runBlocking { LocalTools.now(act) } }.getOrNull()
            act.runOnUiThread { asking = false; if (n != null) { Duo.put("desk-wx", n.toString()); put(n) } }
        }
    }
    private var asking = false

    /** 天气小图：[full] 是彩色的，不然是卡片里那种白线。 */
    private inner class Sky(private val full: Boolean) : View(act) {
        private var k = "sun"
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        fun set(v: String) { if (k != v) { k = v; invalidate() } }
        override fun onDraw(c: Canvas) {
            val s = width / 24f; c.scale(s, s)
            pen.style = if (full) Paint.Style.FILL else Paint.Style.STROKE; pen.strokeWidth = 1.5f
            if (k == "sun" || k == "part") {
                pen.color = if (full) 0xFFF8CD58.toInt() else Color.WHITE
                val o = if (k == "part") 3f else 0f; c.drawCircle(12f + o, 12f - o, if (full) 8f - o / 2 else 4f, pen)
                if (!full && k == "sun") for (i in 0 until 8) { c.save(); c.rotate(i * 45f, 12f, 12f); c.drawLine(12f, 3.2f, 12f, 5.2f, pen); c.restore() }
            }
            if (k != "sun") {
                if (full) { pen.color = 0xFFF4F3F0.toInt(); c.drawCircle(9f, 13f, 4.5f, pen); c.drawCircle(14f, 12f, 5f, pen); c.drawRoundRect(4f, 12f, 20.5f, 18f, 3f, 3f, pen) }
                else { pen.color = Color.WHITE; c.drawPath(CLOUD, pen) }
                pen.style = Paint.Style.STROKE; if (full) pen.color = if (k == "rain") 0xFF9CC7F2.toInt() else Color.WHITE
                if (k == "rain") for (x in 8..16 step 4) c.drawLine(x + .6f, 19.6f, x - .6f, 22.4f, pen)
                if (k == "snow") for (x in 8..16 step 4) c.drawPoint(x.toFloat(), 21f, pen)
                if (k == "fog") c.drawLine(6f, 21f, 18f, 21f, pen)
            }
        }
    }

    companion object {
        const val WALL = 41
        private const val ROCKET = "M12 2.500c3 2.200 4.200 5.400 4.200 9v5H7.800v-5C7.800 7.900 9 4.700 12 2.500M7.800 11.500L5 14.500V18l2.800 -1.500M16.200 11.500L19 14.500V18l-2.800 -1.500M12 8.500v0.010M10.500 19.200v2M13.500 19.200v2"
        private val CLOUD by lazy { PathParser.createPathFromPathData("M7.500 17.500a4 4 0 0 1 -0.300 -8a5.200 5.200 0 0 1 10 1a3.500 3.500 0 0 1 -0.200 7z") }
        // 头一回摆的时候归到一起的，两个以上才成文件夹
        private val SHOP = listOf("com.taobao.", "com.tmall.", "com.jingdong.", "com.xunmeng.", "com.alibaba.wireless", "com.achievo.vipshop", "com.shizhuang.", "com.cainiao.", "com.suning.", "com.smzdm.", "com.sankuai.", "me.ele")
        private val READ = listOf("com.tencent.weread", "com.dragon.read", "com.kmxs.reader", "com.qidian.", "com.amazon.kindle", "com.duokan.", "com.ximalaya.", "io.legado.", "com.zhihu.", "com.jjwxc.")
    }
}
