package com.fuguang.lueying

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * 手机操控的「手和眼」（原型 Ji1ECkG3itQXY9u7LJR3w7）。这一层不认识任何模型，只提供固定的几样本事：
 *
 * 眼：[PhoneEye.tree] 读控件树、[PhoneEye.shot] 截图。
 * 手：[PhoneHand] 点、长按、输入、滚动、系统键、按坐标点和滑。
 * 系统意图那只手在 `PhoneTools.kt`（不用无障碍）。
 *
 * 以后加别的路（屏幕视频流、直接调 App 功能、Shell）：各写一个 object，在 `Phone.ways` 里加一行，这里已有的不用动。
 *
 * 读屏的写法照 DSH Go（ccch1mneyyy/dsh-Go，AGPL-3.0）`phone/a11y/ScreenFormat.kt` 的规矩：一行一个元素带编号，
 * 能点的行把里面不能点的字收成自己的名字，密码框的内容不出现。点按照它的 `Actuator.kt`（原出处 CikeSeven，MIT）：
 * 先让控件自己响应点击，不行找能点的上一层，再不行才在那个位置落手指。
 */
class PhoneA11y : AccessibilityService() {
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { PhoneTools.halt("熄屏了") }
    }

    override fun onServiceConnected() {
        Phone.init(this)
        live = this
        Phone.note("无障碍服务连上了")
        HideBar.sync(this)   // 开机后系统会先拉起无障碍，趁这时等 Wi-Fi 补发
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
            else registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e != null) DeskEye.seen(e)
        if (e != null) changedAt = android.os.SystemClock.uptimeMillis()
        if (e != null && e.packageName == "com.android.settings") Adb.inSettings = System.currentTimeMillis()
        if (e?.packageName == "com.android.settings") set = true
        if (HideBar.asking || Adb.asking || HideBar.wide && e?.packageName == "com.android.systemui") aside()
        if (HideBar.wide && e?.packageName == "com.android.systemui") HideBar.stir()
    }

    private val side = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "a11y-look").apply { isDaemon = true } }
    private val busy = java.util.concurrent.atomic.AtomicBoolean()
    @Volatile private var more = false
    @Volatile private var set = false
    /**
     * 看别的窗口要问那个应用，它停着不动时每个窗口最多等 5 秒，所以不在界面线程上看（小窗里没响应那次查出来的）。
     * 正看着又来了新的就记一笔，看完再看一遍，不排长队。
     */
    fun aside() {
        more = true
        if (!busy.compareAndSet(false, true)) return
        runCatching { side.execute {
            try { while (more) {
                more = false
                val s = set; set = false
                if (HideBar.asking || Adb.asking) { if (s) runCatching { HideBar.look(this) }; runCatching { BarPad.follow(this) } }
                if (HideBar.wide) runCatching { HideBar.peek(this) }
            } } finally { busy.set(false); if (more && live === this) aside() }
        } }.onFailure { busy.set(false) }
    }

    /** 没有新动静也再看一眼系统设置。 */
    fun relook() { set = true; aside() }

    /** 也在那条线程上看，排在 [aside] 后面。 */
    fun beside(f: () -> Unit) { runCatching { side.execute { runCatching(f) } } }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        gone()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        gone()
        super.onDestroy()
    }

    // ---- 双机互联锁手势 ----

    private var taker: Any? = null
    private var waiter: android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener? = null

    /**
     * 手指先交给 [to]，系统的上滑、侧滑、下拉都收不到；给 null 就还回去。安卓 13 起。
     * 靠的是「触摸探索」加接管触摸：开关打开后系统要一会儿才备好，早挂的回调会丢（手指被拦住却没人收到），所以等它说好了再挂。
     */
    fun hold(to: ((android.view.MotionEvent) -> Unit)?) {
        if (Build.VERSION.SDK_INT < 33) return
        val am = getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        val c = getTouchInteractionController(Display.DEFAULT_DISPLAY)
        waiter?.let { am.removeTouchExplorationStateChangeListener(it) }; waiter = null
        (taker as? android.accessibilityservice.TouchInteractionController.Callback)?.let { runCatching { c.unregisterCallback(it) } }; taker = null
        val bits = android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE or android.accessibilityservice.AccessibilityServiceInfo.FLAG_SEND_MOTION_EVENTS
        val info = serviceInfo ?: return
        if (to == null) { if (info.flags and bits != 0) { info.flags = info.flags and bits.inv(); serviceInfo = info }; return }
        val cb = object : android.accessibilityservice.TouchInteractionController.Callback {
            override fun onMotionEvent(e: android.view.MotionEvent) = to(e)
            override fun onStateChanged(s: Int) {}
        }
        taker = cb
        val h = android.os.Handler(mainLooper)
        fun hook() { h.postDelayed({ if (taker === cb) runCatching { c.registerCallback(mainExecutor, cb) }.onFailure { Duo.note("手势没锁住：${it.message?.take(80)}") } }, 150) }
        if (am.isTouchExplorationEnabled) hook()
        else waiter = android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener { on -> if (on) { waiter?.let { am.removeTouchExplorationStateChangeListener(it) }; waiter = null; hook() } }.also { am.addTouchExplorationStateChangeListener(it) }
        info.flags = info.flags or bits; serviceInfo = info
    }

    private fun gone() {
        if (live !== this) return
        DuoView.freed()
        runCatching { unregisterReceiver(screenOff) }
        PhoneTools.halt("无障碍服务断开了")
        PhoneOverlay.drop()
        side.shutdown()
        live = null
        Phone.note("无障碍服务断开了")
    }

    companion object {
        @Volatile var live: PhoneA11y? = null
        /** 屏幕上最近一次有变化的时刻（开机以来的毫秒）：动作之后等它安静下来再读屏。 */
        @Volatile var changedAt = 0L
    }
}

/** 读屏读到的一个元素。[kind]：0 普通、1 输入框、2 列表。 */
class PhoneEl(
    val id: Int, val node: AccessibilityNodeInfo, val pkg: String, val kind: Int, val label: String,
    val box: Rect, val viewId: String, val secret: Boolean,
)

/** 一次读屏：屏幕号、最前面那个应用、元素、给模型看的文字。 */
class PhoneScreen(val sid: String, val pkg: String, val els: List<PhoneEl>, val text: String, val w: Int, val h: Int)

object PhoneEye {
    private var seq = 0
    private const val MAX_ELS = 140
    private const val BUDGET = 3000
    private const val CAP = 60

    fun size(svc: Context): Point {
        val p = Point()
        @Suppress("DEPRECATION")
        (svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealSize(p)
        return p
    }

    private fun clean(s: CharSequence?): String =
        PhoneGate.mask(s?.toString().orEmpty().replace('\n', ' ').trim()).let { if (it.length > CAP) it.take(CAP - 1) + "…" else it }

    private fun own(n: AccessibilityNodeInfo): String =
        clean(n.text).ifEmpty { clean(n.contentDescription) }.ifEmpty { clean(n.hintText) }

    private fun acts(n: AccessibilityNodeInfo) = n.isClickable || n.isLongClickable || n.isEditable || n.isCheckable

    /** 能点的行，把里面不能点的字收成自己的名字（读屏软件就是这么念的）。 */
    private fun inside(n: AccessibilityNodeInfo, into: ArrayList<String>, depth: Int) {
        if (depth > 6 || into.size >= 4) return
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            if (!c.isVisibleToUser || acts(c)) continue
            val t = clean(c.text).ifEmpty { clean(c.contentDescription) }
            if (t.isNotEmpty() && t !in into) into.add(t)
            if (into.size >= 4) return
            inside(c, into, depth + 1)
        }
    }

    private fun role(n: AccessibilityNodeInfo): String {
        val cls = n.className?.toString().orEmpty()
        return when {
            n.isEditable -> "输入框 "
            n.isCheckable -> if (cls.contains("Switch")) "开关 " else "勾选 "
            cls.endsWith("Button") || cls.endsWith("ImageView") && n.isClickable -> "按钮 "
            cls.contains("Tab") -> "标签 "
            n.isClickable || n.isLongClickable -> ""
            else -> "文字 "
        }
    }

    /**
     * 读当前屏幕。只看应用窗口和正拿着焦点的系统窗口，Amor 自己的悬浮条不算。
     * [detail] 每行后面带上位置（左,上,右,下）。
     */
    fun tree(svc: PhoneA11y, detail: Boolean = false): PhoneScreen {
        val size = size(svc)
        val roots = ArrayList<AccessibilityNodeInfo>()
        var keyboard = false
        var front = ""
        for (w in runCatching { svc.windows }.getOrDefault(emptyList())) {
            when (w.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> keyboard = true
                AccessibilityWindowInfo.TYPE_APPLICATION -> {
                    val r = runCatching { w.root }.getOrNull() ?: continue
                    val pkg = r.packageName?.toString().orEmpty()
                    if (pkg == svc.packageName) { if (front.isEmpty() && w.isActive) front = pkg; continue }
                    roots.add(r)
                    if (front.isEmpty() || w.isActive) front = pkg
                }
                AccessibilityWindowInfo.TYPE_SYSTEM -> if (w.isFocused) runCatching { w.root }.getOrNull()?.let { roots.add(it) }
                else -> {}
            }
        }
        if (roots.isEmpty() && front.isEmpty()) svc.rootInActiveWindow?.let { r ->
            front = r.packageName?.toString().orEmpty()
            if (front != svc.packageName) roots.add(r)
        }
        seq += 1
        val sid = "s$seq"
        val els = ArrayList<PhoneEl>()
        val lines = ArrayList<String>()
        val screen = Rect(0, 0, size.x, size.y)
        var zone = ""
        var dropped = 0
        var used = 0

        fun emit(n: AccessibilityNodeInfo, kind: Int, label: String, indent: Int, absorbed: Boolean) {
            val box = Rect()
            n.getBoundsInScreen(box)
            if (!box.intersect(screen) || box.width() < 2 || box.height() < 2) return
            if (kind == 0 && label.isEmpty() && !acts(n)) return
            if (absorbed && kind == 0 && !acts(n)) return
            if (els.size >= MAX_ELS || used > BUDGET) { dropped += 1; return }
            val viewId = n.viewIdResourceName.orEmpty()
            val secret = kind == 1 && PhoneGate.secret(label, viewId, n.isPassword)
            val id = els.size + 1
            els.add(PhoneEl(id, n, n.packageName?.toString().orEmpty(), kind, label, box, viewId, secret))
            val cy = box.centerY().toFloat() / size.y
            val z = if (cy < .14f) "顶部" else if (cy > .86f) "底部" else "中部"
            if (indent == 0 && z != zone) { zone = z; lines.add(z) }
            val sb = StringBuilder(" ".repeat(1 + indent)).append('[').append(id).append("] ")
            when (kind) {
                1 -> {
                    val name = clean(n.hintText).ifEmpty { clean(n.contentDescription) }
                    val value = if (n.isShowingHintText) "" else clean(n.text)
                    sb.append("输入框 \"").append(name).append("\" = \"").append(if (secret && value.isNotEmpty()) "••••" else value).append('"')
                    if (secret) sb.append(" · 密码")
                    if (n.isFocused) sb.append(" · 已聚焦")
                }
                2 -> {
                    sb.append("列表 \"").append(label).append('"')
                    val list = n.actionList.map { it.id }
                    if (AccessibilityNodeInfo.ACTION_SCROLL_FORWARD in list) sb.append(" · 可下滑")
                    if (AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD in list) sb.append(" · 可上滑")
                }
                else -> {
                    sb.append(role(n)).append(label.ifEmpty { viewId.substringAfterLast('/') })
                    if (n.isCheckable) sb.append(if (n.isChecked) " · 已开" else " · 已关")
                    if (n.isSelected) sb.append(" · 已选")
                    if (!n.isEnabled) sb.append(" · 不可用")
                    if (acts(n) && (PhoneGate.askWord(label) != null || PhoneGate.payWord(label) != null)) sb.append(" ⚠")
                }
            }
            if (detail) sb.append("  (").append(box.left).append(',').append(box.top).append(',').append(box.right).append(',').append(box.bottom).append(')')
            used += sb.length + 1
            lines.add(sb.toString())
        }

        fun walk(n: AccessibilityNodeInfo, indent: Int, absorbed: Boolean, depth: Int) {
            if (depth > 40 || !n.isVisibleToUser) return
            var inner = absorbed
            var next = indent
            when {
                n.isEditable -> emit(n, 1, own(n), indent, false)
                acts(n) -> {
                    var label = own(n)
                    if (label.isEmpty()) { val got = ArrayList<String>(); inside(n, got, 0); label = clean(got.joinToString(" · ")) }
                    emit(n, 0, label, indent, false)
                    inner = true
                }
                n.isScrollable -> { emit(n, 2, clean(n.contentDescription), indent, false); next = indent + 1 }
                else -> emit(n, 0, clean(n.text).ifEmpty { clean(n.contentDescription) }, indent, absorbed)
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, next, inner, depth + 1) }
        }

        roots.forEachIndexed { i, r ->
            if (i > 0) { lines.add("另一个窗口 · " + r.packageName); zone = "" }
            runCatching { walk(r, 0, false, 0) }
        }
        val head = StringBuilder("屏幕 ").append(sid).append(" · ").append(Phone.appName(svc, front).ifEmpty { front }).append(" · 共 ").append(els.size).append(" 项")
        if (keyboard) head.append(" · 键盘弹起")
        if (dropped > 0) lines.add("…另有 $dropped 项没列出")
        if (els.isEmpty()) lines.add(if (front == svc.packageName) "现在在 Amor 里：先用 phone_open 打开要操作的应用" else "这一屏读不到内容（游戏、自绘界面或受保护的页面）：可以 phone_screen 带 image:true 看截图")
        return PhoneScreen(sid, front, els, head.toString() + "\n" + lines.joinToString("\n"), size.x, size.y)
    }

    /** 截图：安卓 11 起才有。给回缩小后的 JPEG（最长边 1024）和缩小的倍数。 */
    suspend fun shot(svc: PhoneA11y): Pair<String, Float>? {
        if (Build.VERSION.SDK_INT < 30) return null
        val bmp = suspendCancellableCoroutine<Bitmap?> { c ->
            runCatching {
                svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                        val hb = r.hardwareBuffer
                        val b = runCatching { Bitmap.wrapHardwareBuffer(hb, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                        runCatching { hb.close() }
                        if (c.isActive) c.resume(b)
                    }
                    override fun onFailure(code: Int) { Phone.note("截图没成：系统给的错误码 $code"); if (c.isActive) c.resume(null) }
                })
            }.onFailure { Phone.note("截图没成：" + it.message); if (c.isActive) c.resume(null) }
        } ?: return null
        val long = maxOf(bmp.width, bmp.height)
        val k = if (long > 1024) 1024f / long else 1f
        val small = if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 72, out)
        if (small !== bmp) small.recycle()
        bmp.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP) to k
    }
}

object PhoneHand {
    /** 手指落下：悬浮条先让开，免得点到自己。 */
    private suspend fun stroke(svc: PhoneA11y, path: Path, ms: Long): Boolean {
        PhoneOverlay.pass(true)
        try {
            return suspendCancellableCoroutine { c ->
                val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
                val sent = runCatching {
                    svc.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(d: GestureDescription?) { if (c.isActive) c.resume(true) }
                        override fun onCancelled(d: GestureDescription?) { if (c.isActive) c.resume(false) }
                    }, null)
                }.getOrDefault(false)
                if (!sent && c.isActive) c.resume(false)
            }
        } finally {
            PhoneOverlay.pass(false)
        }
    }

    suspend fun tapAt(svc: PhoneA11y, x: Int, y: Int, long: Boolean): Boolean {
        val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return stroke(svc, p, if (long) ViewConfiguration.getLongPressTimeout() + 300L else 60L)
    }

    suspend fun swipe(svc: PhoneA11y, x1: Int, y1: Int, x2: Int, y2: Int, ms: Long = 350): Boolean {
        val p = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
        return stroke(svc, p, ms)
    }

    /** 点一个元素。先让它自己响应，再找能点的上一层，最后才在那个位置落手指。给回走的是哪条路，没成是空。 */
    suspend fun tap(svc: PhoneA11y, el: PhoneEl, long: Boolean): String {
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        fun able(n: AccessibilityNodeInfo) = n.isEnabled && if (long) n.isLongClickable else n.isClickable
        val n = el.node
        if (able(n) && n.performAction(action)) return "控件"
        if (!n.isEnabled) return ""
        val r = Rect()
        var up: AccessibilityNodeInfo? = n.parent
        var depth = 0
        while (up != null && depth < 4) {
            up.getBoundsInScreen(r)
            if (able(up) && r.contains(el.box.centerX(), el.box.centerY())) { if (up.performAction(action)) return "上一层"; break }
            up = up.parent
            depth += 1
        }
        return if (tapAt(svc, el.box.centerX(), el.box.centerY(), long)) "手指" else ""
    }

    /** 往输入框里写字，替换原来的内容。 */
    fun type(el: PhoneEl, text: String): Boolean {
        val n = el.node
        if (!n.isFocused) n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** 输入法上的回车 / 发送：安卓 11 起才有。 */
    fun enter(el: PhoneEl): Boolean =
        Build.VERSION.SDK_INT >= 30 && el.node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)

    /** 滚动。[dir] down = 看下面的内容（手指往上划）。[el] 是要滚的列表，没有就在屏幕中间划。 */
    suspend fun scroll(svc: PhoneA11y, el: PhoneEl?, dir: String, w: Int, h: Int): Boolean {
        if (el != null && (dir == "down" || dir == "up")) {
            val a = if (dir == "down") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (el.node.actionList.any { it.id == a } && el.node.performAction(a)) return true
        }
        // 避开状态栏和底下的手势条
        val area = Rect(el?.box ?: Rect(0, 0, w, h))
        if (!area.intersect(Rect(0, h / 20, w, h - h * 6 / 100)) || area.width() < 40 || area.height() < 40) return false
        val cx = area.centerX(); val cy = area.centerY()
        val dy = area.height() * 3 / 10; val dx = area.width() * 3 / 10
        return when (dir) {
            "down" -> swipe(svc, cx, cy + dy, cx, cy - dy)
            "up" -> swipe(svc, cx, cy - dy, cx, cy + dy)
            "right" -> swipe(svc, cx + dx, cy, cx - dx, cy)
            else -> swipe(svc, cx - dx, cy, cx + dx, cy)
        }
    }

    fun key(svc: PhoneA11y, key: String): Boolean = svc.performGlobalAction(when (key) {
        "home" -> AccessibilityService.GLOBAL_ACTION_HOME
        "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
        "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
        else -> AccessibilityService.GLOBAL_ACTION_BACK
    })
}
