package com.fuguang.lueying

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 桌面沙眼（原型 BJtFJcF7xrMA2rT53MXPyF）：桌面右上角一只白眼睛，会眨，会看手指。默认到哪儿都在，也能改成只在桌面露面；锁屏、熄屏时不在。
 *
 * - 一个不接触摸的悬浮窗，在状态栏、通知栏的下面一层，下拉照常。形状在 EyeShape，动作在 EyeView。
 * - 悬浮窗收不到别的应用上的手指（系统抹成 0），所以靠授权进程里单跑的 DuoShell eye：它盯着最前面是谁，在桌面时才打开触摸屏旁听；[follow] 开着时别的应用里也听，下拉、锁屏、键盘出来就关。
 *   别的应用在前面时浓度压在 0.8，不然底下右上角的按钮点不动；页面是浅色的（状态栏的字变黑了）就把线条换成黑的。
 *   这边只拿位置来转眼珠，不记、不存、不往外传，诊断里也不写。
 * - 没授权或断着时，开着 Amor 无障碍就靠它认桌面，只眨眼、不跟手指。
 * - 十七个玩法：眼睛怎么动在 EyeView，从哪儿知道事情在 EyeSense，认人在 EyeEar，散成沙在 EyeSand。
 * - 能换成挨着的一对：左边那只是镜像，和右边的画在同一扇窗里，「离右」认的是右边那只。
 * - 三种屏（小米、展开、合上）各记各的位置和大小，默认值照网页里定的。
 */
internal object DeskEye {
    var on by mutableStateOf(false)
        private set
    /** 授权进程那头通着：认得出桌面，也看得到手指。 */
    var linked by mutableStateOf(false)
        private set
    var look by mutableStateOf(EyeLook())
        private set
    /** 位置、大小改过就加一，界面跟着刷。 */
    var tick by mutableIntStateOf(0)
        private set

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: EyeView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var shown = false
    private var screenOn = true
    private var home = false
    /** 停在桌面上（被下拉、锁屏盖住时还算）。 */
    private var desk = false
    /** 只在桌面露面。 */
    var only by mutableStateOf(false)
        private set
    /** 别的应用里也跟着手指转。 */
    private var follow = true
    private var typing = false; private var keys = false
    /** 前面那个应用的页面是浅色的。 */
    private var pale = false
    /** 正开着设置：在 Amor 里也露出来，好看着调。 */
    private var tuning = false

    // ---- 玩法：默认全开，关掉的记着 ----
    private var shut by mutableStateOf(emptySet<String>())
    fun plays(n: String) = n !in shut
    fun play(n: String, v: Boolean) { shut = if (v) shut - n else shut + n; sp().edit().putStringSet("shut", shut).apply(); if (shown) { EyeSense.off(); EyeSense.on(app, desk) } }
    /** 重要的人的名字，几个用逗号隔开；生日，月-日。 */
    var people by mutableStateOf("")
        private set
    var birthday by mutableStateOf("")
        private set
    fun name(v: String) { people = v; sp().edit().putString("people", v).apply() }
    fun born(v: String) { birthday = Regex("(\\d{1,2})\\D+(\\d{1,2})").find(v)?.let { "${it.groupValues[1].toInt()}-${it.groupValues[2].toInt()}" }.orEmpty(); sp().edit().putString("born", birthday).apply() }
    /** 从哪天开始养的。 */
    var since = 0L
        private set
    fun eye(): EyeView? = if (shown) view else null
    fun refresh() { tick++ }
    private var newsAt = 0L
    /** 来消息了。只在桌面上露着时看一眼，三秒里来几条算一次。 */
    fun news(vip: Boolean) = main.post { val now = android.os.SystemClock.uptimeMillis(); if (shown && (vip || now - newsAt > 3000)) { newsAt = now; view?.news(vip) } }

    private fun sp() = app.getSharedPreferences("eye", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext; wm = app.getSystemService(WindowManager::class.java)
        HideBar.init(app); Duo.init(app)
        val s = sp()
        // 小米上默认开着，别家要自己打开
        on = s.getBoolean("on", HideBar.here)
        val d = EyeLook()
        look = EyeLook(s.getInt("far", d.far), s.getInt("fat", d.fat), s.getInt("live", d.live), s.getBoolean("slit", d.slit), s.getInt("wide", d.wide), s.getBoolean("pair", d.pair), s.getInt("gap", d.gap))
        only = s.getBoolean("only", false); follow = s.getBoolean("follow", true)
        shut = s.getStringSet("shut", null)?.toSet() ?: emptySet(); people = s.getString("people", "").orEmpty(); birthday = s.getString("born", "").orEmpty()
        since = s.getLong("since", 0L).takeIf { it > 0 } ?: java.time.LocalDate.now().toEpochDay().also { s.edit().putLong("since", it).apply() }
        screenOn = app.getSystemService(PowerManager::class.java).isInteractive
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(c: Configuration) { main.post { place(); tick++ } }
            @Deprecated("") override fun onLowMemory() {}
        })
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                screenOn = i.action != Intent.ACTION_SCREEN_OFF
                tell(if (screenOn) '1' else '0')
                if (screenOn) nudge()
                show()
            }
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else app.registerReceiver(r, f)
    }

    /** 开着、也允许了悬浮窗：PactKeeper 据此常驻，不然 Amor 一被收走眼睛就没了。 */
    fun wanted(ctx: Context): Boolean { init(ctx); return on && DeskPet.canDraw(ctx) }

    /** 打开 Amor、开机、常驻服务起来、开关变了时叫。 */
    fun sync(ctx: Context) { init(ctx); main.post { if (wanted(app)) start() else stop(); show() } }

    fun turn(v: Boolean) { on = v; sp().edit().putBoolean("on", v).apply(); PactKeeper.sync(app); sync(app) }
    fun style(v: EyeLook) { look = v; view?.look = v; sp().edit().putInt("far", v.far).putInt("fat", v.fat).putInt("live", v.live).putBoolean("slit", v.slit).putInt("wide", v.wide).putBoolean("pair", v.pair).putInt("gap", v.gap).apply(); place() }
    fun desk(v: Boolean) { only = v; sp().edit().putBoolean("only", v).apply(); tell(if (all) 'a' else 'b'); show() }
    private val all get() = follow && !only
    private fun tell(c: Char) { val p = pipe ?: return; thread(name = "eye-say") { runCatching { synchronized(p) { p.output.write(c.code); p.output.flush() } } } }
    fun tune(v: Boolean) { tuning = v; show() }

    // ---- 摆在哪、多大：每种屏各记各的 ----

    private val d get() = app.resources.displayMetrics.density
    private fun screen(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) wm!!.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else @Suppress("DEPRECATION") android.graphics.Point().also { wm!!.defaultDisplay.getRealSize(it) }.let { it.x to it.y }
    private fun kind(): String { val (w, h) = screen(); val r = min(w, h).toFloat() / max(w, h); return if (r < .55f) "phone" else if (r < .7f) "fold" else "open" }

    /** 这块屏上：中心离右、离顶、多宽，都是 dp。 */
    fun spot(): IntArray {
        val k = kind()
        sp().getString("at-$k", null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 3 }?.let { return it.toIntArray() }
        return when (k) { "phone" -> intArrayOf(25, 22, 43); "fold" -> intArrayOf(130, 18, 33); else -> intArrayOf(136, 18, 33) }
    }
    fun move(i: Int, v: Int) { val p = spot(); p[i] = v; sp().edit().putString("at-" + kind(), p.joinToString(",")).apply(); tick++; place() }
    fun wide(): Int = (screen().first / d).roundToInt()

    private fun place() {
        val v = view ?: return; val p = lp ?: return
        val at = spot(); val s = at[2] * d; val (sw, _) = screen()
        v.size = s; p.width = (s * 1.2f + v.span()).roundToInt(); p.height = (s * .775f * 1.24f).roundToInt()
        p.x = (sw - at[0] * d + s * .6f - p.width).roundToInt(); p.y = (at[1] * d - p.height / 2f).roundToInt()
        // 安卓 12 起，不接触摸的窗浓过 0.8，底下的应用就点不动。整只在状态栏那一条里时，手指本来归状态栏，不用变淡
        val id = app.resources.getIdentifier("status_bar_height", "dimen", "android"); val bar = if (id > 0) app.resources.getDimensionPixelSize(id) else (24 * d).toInt()
        p.alpha = if (Build.VERSION.SDK_INT < 31 || desk && (at[1] + at[2] * .775f / 2) * d <= bar + 6 * d) 1f else .8f
        if (v.isAttachedToWindow) runCatching { wm?.updateViewLayout(v, p) }
    }

    private fun build(): EyeView? {
        view?.let { return it }
        val v = EyeView(app); v.look = look; v.mood = EyeSense.mood; v.idle = { EyeSense.idle() }; v.dark = pale && !desk
        if (Build.VERSION.SDK_INT >= 30) v.setOnApplyWindowInsetsListener { _, i -> val k = i.isVisible(android.view.WindowInsets.Type.ime()); if (k != typing) { typing = k; tell(if (k) 'k' else 'K'); if (k) v.lift() }; i }
        v.visibility = View.GONE
        @SuppressLint("InlinedApi")
        val p = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT; title = "Amor 沙眼"
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= 30) { fitInsetsTypes = 0; fitInsetsSides = 0 }
        }
        view = v; lp = p; place()
        val r = runCatching { wm!!.addView(v, p) }
        if (r.isFailure) { view = null; lp = null; log("悬浮窗加不上：" + r.exceptionOrNull()?.let { it.javaClass.simpleName + " " + it.message.orEmpty() }); return null }
        return v
    }

    /** 该露就露，该藏就藏。只在主线程里调。 */
    private fun show() {
        val was = desk; if (home) desk = true else if (!soft) desk = false
        val want = on && DeskPet.canDraw(app) && screenOn && (tuning || home || !only) && !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (want == shown) { if (shown && was != desk) shift(); return }
        val v = (if (want) build() else view) ?: return
        shown = want; v.animate().cancel(); val busy = sand != null; blow(); v.dark = pale && !desk
        if (want) {
            place()
            if (scattered && !busy && plays("沙化")) { v.visibility = View.INVISIBLE; v.alpha = 1f; v.wake(); EyeSense.on(app, desk); if (!drift(v, true)) v.visibility = View.VISIBLE }
            else { v.alpha = 0f; v.visibility = View.VISIBLE; v.wake(); v.animate().alpha(1f).setDuration(220).start(); EyeSense.on(app, desk) }
            scattered = false
            return
        }
        EyeSense.off()
        // 熄屏那一下看不见，亮屏解锁时补一段聚回来
        if (!screenOn) { v.rest(); v.visibility = View.GONE; scattered = true }
        // 只在桌面时：下拉只是盖住了，淡出就好；真去了别的地方才散成沙
        else if (!soft && !busy && plays("沙化") && drift(v, false)) scattered = true
        else v.animate().alpha(0f).setDuration(120).withEndAction { if (!shown) { v.rest(); v.visibility = View.GONE } }.start()
    }

    private var blewAt = 0L
    /** 一直露着，只是从桌面去了别处，或者回来了。去别处时散一下再聚起来，二十秒里只演一次。 */
    private fun shift() {
        val v = view ?: return; val now = android.os.SystemClock.uptimeMillis()
        place(); EyeSense.move(desk)
        if (!desk && sand == null && plays("沙化") && now - blewAt > 20_000 && drift(v, false)) blewAt = now
        if (desk) v.dark = false
    }

    private var soft = false; private var scattered = false; private var sand: EyeSand? = null
    private fun blow() { sand?.let { runCatching { wm?.removeView(it) } }; sand = null; if (shown) view?.visibility = View.VISIBLE }
    /** 散开或聚回来：另开一扇大一点的窗演，演完就撤。只露一秒多，不接触摸，浓度压在 0.8，不挡底下。 */
    private fun drift(v: EyeView, back: Boolean): Boolean {
        val p = lp ?: return false; val w = p.width; val h = p.height; if (w < 8 || h < 8) return false
        val l = (125 * d).roundToInt(); val top = min(p.y, (30 * d).roundToInt()).coerceAtLeast(0)
        val q = WindowManager.LayoutParams().apply { copyFrom(p); title = "Amor 沙"; width = l + w + (12 * d).roundToInt(); height = top + h + (90 * d).roundToInt(); x = p.x - l; y = p.y - top; alpha = min(p.alpha, .8f) }
        lateinit var me: EyeSand
        me = runCatching { EyeSand(app, v.snap(w, h), l, top, v.size, back, { if (!back) { if (shown) v.visibility = View.INVISIBLE else { v.rest(); v.visibility = View.GONE } } }) {
            if (sand === me) { if (back && shown) { v.visibility = View.VISIBLE; v.blink(); main.postDelayed({ if (sand === me) blow() }, 40) } else { blow(); if (!back && shown && !drift(v, true)) v.visibility = View.VISIBLE } }
        } }.getOrElse { return false }
        val ok = runCatching { wm!!.addView(me, q) }; if (ok.isFailure) { log("沙子的窗加不上：" + ok.exceptionOrNull()?.message.orEmpty()); return false }
        sand = me
        // 有的页面（系统设置、银行）不许别人浮在上面，窗被藏着就一直画不出下一帧，到点自己收
        main.postDelayed({ if (sand === me) { blow(); if (!shown) { v.rest(); v.visibility = View.GONE } } }, 1900)
        return true
    }

    private fun stop() {
        run++; linked = false; home = false; nudge()
        val p = pipe; pipe = null; if (p != null) thread(name = "eye-end") { p.close() }
        val v = view ?: return
        shown = false; EyeSense.off(); blow(); scattered = false; v.rest(); runCatching { wm?.removeView(v) }; view = null; lp = null
    }

    // ---- 授权进程那头 ----

    @Volatile private var pipe: DuoPipe? = null
    @Volatile private var run = 0
    @Volatile private var going = 0
    private val bell = Object()
    /** 现在就再接一次，别等了。 */
    fun nudge() { synchronized(bell) { bell.notifyAll() } }

    private fun reach() {
        if (DuoGate.ready) return
        if (!Duo.granted && Duo.get("gate-port").isEmpty()) throw IOException("还没授权")
        DuoGate.start(); if (DuoGate.await(DuoGate.patience)) return
        if (!Duo.granted) throw IOException("还没授权")
        DuoSh.ensure(app)
    }

    private fun start() {
        if (going != 0 && going == run) return
        val my = ++run; going = my
        thread(name = "eye-link") {
            var miss = 0; var why = ""
            while (my == run) {
                try {
                    reach()
                    val p = DuoSh.open("shell:pkill -f '^amor_eye'; exec env CLASSPATH='${app.applicationInfo.sourceDir}' app_process /system/bin --nice-name=amor_eye ${DuoShell::class.java.name} eye")
                    pipe = p
                    if (my != run) { p.close(); break }
                    runCatching { p.output.write(((if (screenOn) "1" else "0") + (if (all) "a" else "b") + (if (typing) "k" else "K")).toByteArray()); p.output.flush() }
                    val from = p.input.bufferedReader()
                    while (true) { val l = from.readLine() ?: break; if (l.startsWith("ok ")) { miss = 0; why = "" }; main.post { if (my == run) hear(l) } }
                    throw IOException("那头断了")
                } catch (e: Exception) { val s = DuoHost.raw(e); if (my == run && s != why) { why = s; log("没接上：$s") } }
                pipe?.close(); pipe = null
                main.post { if (my == run && linked) { linked = false; soft = true; home = false; view?.lift(); show() } }
                // 越等越久，最多十分钟；亮屏、连上 Wi-Fi、刚授权会提前叫醒。熄着屏不试
                if (my == run) synchronized(bell) { runCatching { bell.wait(if (screenOn) min(600_000L, 3000L shl min(miss++, 8)) else 600_000L) } }
            }
        }
    }

    private var pads = 0; private var launch = ""; private var felt = false

    /** 只认这几种话，见 DuoShell.eye。手指的位置只用来转眼珠，不进记录。 */
    private fun hear(l: String) {
        val p = l.split(" ")
        when (p[0]) {
            "ok" -> { keys = false; pads = p.getOrNull(1)?.toIntOrNull() ?: 0; launch = p.getOrNull(2).orEmpty(); linked = true; log("接上了：触摸屏 $pads 块，桌面 ${launch.ifEmpty { "没认出来" }}") }
            "h" -> { home = p.getOrNull(1) == "1"; soft = p.getOrNull(1) == "2"; if (!home) view?.lift(); show() }
            // 来了条通知，只说来了，不说是谁的；开了认人就由 EyeEar 管
            "n" -> if (plays("消息") && !(people.isNotBlank() && EyeEar.can(app))) news(false)
            "d", "m" -> { val x = p.getOrNull(1)?.toIntOrNull() ?: return; val y = p.getOrNull(2)?.toIntOrNull() ?: return; felt = true; if (shown) finger(p[0] == "d", x / 10000f, y / 10000f) }
            "u" -> up()
            "k" -> { keys = p.getOrNull(1) == "1"; if (keys) view?.lift() }
            "c" -> { pale = p.getOrNull(1) == "1"; view?.dark = pale && !desk }
            else -> log(l.take(160))
        }
    }

    /** 触摸屏报的是机身正着时的位置，屏幕转过来了要跟着转。 */
    private fun finger(first: Boolean, x: Float, y: Float) {
        val turn = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val (sw, sh) = screen(); val w = sw / d; val h = sh / d; val at = spot()
        val fx = when (turn) { Surface.ROTATION_90 -> y; Surface.ROTATION_180 -> 1 - x; Surface.ROTATION_270 -> 1 - y; else -> x }
        val fy = when (turn) { Surface.ROTATION_90 -> 1 - x; Surface.ROTATION_180 -> 1 - y; Surface.ROTATION_270 -> x; else -> y }
        val g = if (look.pair) at[2] * look.gap / 100f else 0f; val dx = fx * w - (w - at[0]); val lx = dx + g; val dy = fy * h - at[1]
        EyeSense.touch()
        // 摸在眼睛上不算看哪儿
        if (first) { onEye = plays("摸它") && min(abs(dx), abs(lx)) < at[2] / 2f + 6 && abs(dy) < at[2] * .39f + 8; downAt = android.os.SystemClock.uptimeMillis(); fromX = dx; fromY = dy; moved = false }
        if (hypot(dx - fromX, dy - fromY) > 12) moved = true
        if (onEye) return
        view?.touch(first, dx, dy, if (dx < 0) w - at[0] - 12 else max(24f, at[0].toFloat()), if (dy < 0) max(24f, at[1].toFloat()) else min(h - at[1], w * 1.3f), lx, if (lx < 0) max(24f, w - at[0] - g - 12) else at[0] + g, w)
    }

    private var onEye = false; private var moved = false; private var downAt = 0L; private var fromX = 0f; private var fromY = 0f
    private fun up() {
        if (onEye) { onEye = false; if (!moved) view?.pet(); return }
        // 点一下图标：眼睛先盯过去。点得快、没挪才算
        if (plays("图标") && !moved && android.os.SystemClock.uptimeMillis() - downAt < 300) view?.aim()
        view?.lift()
    }

    // ---- 没授权时靠无障碍认桌面 ----

    private var launcher: String? = null
    fun seen(e: AccessibilityEvent) {
        if (!::app.isInitialized || !on || linked || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val who = e.packageName?.toString() ?: return; val cls = e.className?.toString().orEmpty()
        if (who == "com.android.systemui" || cls.startsWith("android.widget.") || cls.startsWith("android.inputmethodservice.")) return
        val l = launcher ?: (runCatching { app.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName }.getOrNull().orEmpty()).also { launcher = it }
        val now = who == l; if (now != home) { home = now; soft = false; show() }
    }

    // ---- 诊断 ----

    private val lines = ArrayDeque<String>()
    var said by mutableIntStateOf(0)
        private set
    private fun log(s: String) { synchronized(lines) { lines.addLast(SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date()) + "  " + s); while (lines.size > 20) lines.removeFirst() }; main.post { said++ } }
    fun diag(ctx: Context): String {
        val (w, h) = screen(); val at = spot()
        return "机型：${Build.MANUFACTURER} ${Build.MODEL} · 安卓 ${Build.VERSION.RELEASE} · ${Build.DISPLAY}\n屏幕：$w×$h，密度 $d，${kind()}，离右 ${at[0]} 离顶 ${at[1]} 大小 ${at[2]}${if (look.pair) "，一对，间距 ${look.gap}" else "，一只"}\n" +
            "悬浮窗：${if (DeskPet.canDraw(ctx)) "允许" else "没允许"}，授权进程：${if (DuoGate.ready) "连着" else "没连着"}，看手指：${if (linked) (if (pads == 0) "没找到触摸屏" else if (felt) "收到过" else "还没收到") else "没接上"}，无障碍：${if (PhoneA11y.live != null) "开着" else "关着"}，${if (only) "只在桌面" else "到处都在"}，此刻在${if (desk) "桌面" else "别处"}，键盘${if (typing) "开着" else if (keys) "开着（授权进程看到的）" else "没开"}\n" +
            "玩法：${if (shut.isEmpty()) "全开" else "关了 " + shut.joinToString("、")}，读通知：${if (EyeEar.can(ctx)) "允许" else "没允许"}，此刻：电量 ${EyeSense.mood.bat}${if (EyeSense.mood.plug) " 充着" else ""}，光 ${EyeSense.mood.lux.roundToInt()}，困 ${(EyeSense.mood.night * 100).roundToInt()}%\n" +
            synchronized(lines) { lines.joinToString("\n") }
    }

    fun open() = AppSheet.open { DeskEyeSheet() }
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun DeskEyeSheet() {
    val ctx = LocalContext.current
    val can = remember(Keep.ver) { DeskPet.canDraw(ctx) }
    DisposableEffect(Unit) { DeskEye.tune(true); onDispose { DeskEye.tune(false) } }
    LaunchedEffect(can) { DeskEye.sync(ctx) }
    val s = DeskEye.look
    val at = remember(DeskEye.tick) { DeskEye.spot() }
    val wide = remember(DeskEye.tick) { DeskEye.wide() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // 大一号的，手指在上面划它就看过来
        var eye by remember { mutableStateOf<EyeView?>(null) }
        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF9FB1BF)).pointerInput(Unit) {
            awaitEachGesture {
                val f = awaitFirstDown(); f.consume()
                fun tell(first: Boolean, x: Float, y: Float) {
                    val v = eye ?: return; val g = v.span() / 2; val dx = x - size.width / 2f; val far = size.width / 2f
                    fun edge(q: Float, c: Float) = if (q < 0) far + c else far - c
                    v.touch(first, (dx - g) / density, (y - size.height / 2f) / density, edge(dx - g, g) / density, size.height / 2f / density, (dx + g) / density, edge(dx + g, -g) / density, size.width / density)
                }
                tell(true, f.position.x, f.position.y)
                while (true) { val c = awaitPointerEvent().changes.firstOrNull { it.id == f.id } ?: break; if (!c.pressed) break; c.consume(); tell(false, c.position.x, c.position.y) }
                eye?.lift()
            }
        }) {
            AndroidView({ c -> EyeView(c).also { it.look = DeskEye.look; it.fit = true; it.size = 150 * c.resources.displayMetrics.density; it.wake(); eye = it } }, Modifier.fillMaxSize(), update = { it.look = s; it.wake() })
        }
        Spacer(Modifier.height(14.dp))
        if (!can) Go("允许显示在桌面上") { DeskPet.askPermission(ctx) }
        else if (!DeskEye.linked && !HideBar.granted) {
            if (HideBar.here) Go("去授权，才看得见手指") { HideBar.open(false) }
            else Txt("先在「无线调试」里授权，才看得见手指", Page.muted, 14.sp, Modifier.padding(bottom = 10.dp), align = TextAlign.Center)
        }
        Two("到处都在", "只在桌面", DeskEye.only) { DeskEye.desk(it) }
        Spacer(Modifier.height(4.dp))
        Two("一只", "挨着一对", s.pair) { DeskEye.style(DeskEye.look.copy(pair = it)) }
        Spacer(Modifier.height(4.dp))
        Two("圆瞳", "竖瞳", s.slit) { DeskEye.style(DeskEye.look.copy(slit = it)) }
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (if (s.pair) EyeSense.NAMES + EyeSense.PAIR else EyeSense.NAMES).forEach { n ->
                val on = DeskEye.plays(n)
                PressSurface({ DeskEye.play(n, !on); if (!on) eye?.demo(n) }, Modifier.height(36.dp), shape = RoundedCornerShape(12.dp), fill = if (on) Skin.accent else CardBlock, label = n) {
                    Txt(n, if (on) Skin.onAccent else Page.ink, 14.sp, Modifier.align(Alignment.Center).padding(horizontal = 13.dp), maxLines = 1)
                }
            }
        }
        if (DeskEye.plays("消息")) {
            var who by remember { mutableStateOf(DeskEye.people) }
            CardField(who, { who = it; DeskEye.name(it) }, "重要的人，几个名字用逗号隔开", Modifier.padding(bottom = 8.dp))
            if (who.isNotBlank() && !remember(Keep.ver, DeskEye.tick) { EyeEar.can(ctx) }) Go("允许读通知，才认得出是谁") { EyeEar.ask(ctx) }
        }
        if (DeskEye.plays("节日")) {
            var day by remember { mutableStateOf(DeskEye.birthday) }
            CardField(day, { day = it; DeskEye.born(it) }, "生日，比如 3-14", Modifier.padding(bottom = 8.dp))
        }
        if (s.pair) Tune("间距", s.gap, 100, 260) { DeskEye.style(DeskEye.look.copy(gap = it)) }
        if (s.slit) Tune("瞳宽", s.wide, 20, 140) { DeskEye.style(DeskEye.look.copy(wide = it)) }
        Tune("眉距", s.far, 0, 60) { DeskEye.style(DeskEye.look.copy(far = it)) }
        Tune("粗细", s.fat, 40, 140) { DeskEye.style(DeskEye.look.copy(fat = it)) }
        Tune("灵活", s.live, 0, 100) { DeskEye.style(DeskEye.look.copy(live = it)) }
        Tune("大小", at[2], 20, 110) { DeskEye.move(2, it) }
        Tune("离右", at[0], 10, wide - 10) { DeskEye.move(0, it) }
        Tune("离顶", at[1], 8, 200) { DeskEye.move(1, it) }
        Spacer(Modifier.height(12.dp))
        DiagBox(remember(DeskEye.said, DeskEye.linked, can) { DeskEye.diag(ctx) })
    }
}

/** 二选一，[on] 是选了后面那个。 */
@Composable
private fun Two(a: String, b: String, on: Boolean, pick: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    listOf(a to false, b to true).forEach { (t, v) ->
        PressSurface({ pick(v) }, Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(15.dp), fill = if (on == v) Skin.accent else CardBlock, label = t) {
            Txt(t, if (on == v) Skin.onAccent else Page.ink, 15.sp, Modifier.align(Alignment.Center), weight = if (on == v) FontWeight.Medium else FontWeight.Normal)
        }
    }
}

@Composable
private fun Go(text: String, onClick: () -> Unit) = PressSurface(onClick, Modifier.padding(bottom = 12.dp).fillMaxWidth().height(50.dp), fill = Skin.accent, pressedFill = Skin.accent, pressScale = .97f, label = text) {
    Txt(text, Skin.onAccent, 16.sp, Modifier.align(Alignment.Center), weight = FontWeight.SemiBold)
}

@Composable
private fun Tune(name: String, v: Int, from: Int, to: Int, onChange: (Int) -> Unit) = Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
    Txt(name, Page.ink, 15.sp, Modifier.width(48.dp), maxLines = 1)
    TuneSlider(v.toFloat(), from.toFloat(), to.toFloat(), Modifier.weight(1f), { onChange(it.roundToInt()) }, {})
    Txt("$v", Page.muted, 14.sp, Modifier.width(42.dp), align = TextAlign.End, maxLines = 1)
}
