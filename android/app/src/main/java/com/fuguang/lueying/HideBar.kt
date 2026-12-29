package com.fuguang.lueying

import android.Manifest
import android.app.Activity
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 小米上自动隐藏状态栏（原型 NqLCNuJ7jX4LYCf742esYJ）。别家的手机什么都不做。
 *
 * 没授权：只藏 Amor 自己这一页，走系统给应用的全屏接口，内容还停在原来的高度（要让开前摄）。
 * 授权过（和双机互联同一套，DuoSh）：用 shell 发一条系统命令，桌面、锁屏、别的应用一起藏。
 * 那条命令记在系统进程里，切应用、锁屏、Amor 退出都不掉，手机重启才没，所以每次开机要再发一次。
 * 藏掉的是时间、信号、电量、通知图标，那一条的高度还在；下拉通知栏照常。
 */
internal object HideBar {
    /** 小米、Redmi、POCO 的厂商名都是 Xiaomi。 */
    val here: Boolean = Build.MANUFACTURER.equals("xiaomi", ignoreCase = true)

    var on by mutableStateOf(false)
        private set
    /** 系统那条命令现在生效着：桌面、锁屏、别的应用也藏着。 */
    var wide by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var note by mutableStateOf("")
    /** 正在为这个走无线调试授权，DuoHost 看它决定要不要放行。 */
    @Volatile var asking = false

    /** 只藏 Amor 自己。全局生效时不用，不然在 Amor 里要滑两次才拉得下通知栏。 */
    val alone: Boolean get() = here && on && !wide

    private lateinit var app: Context
    private const val HIDE = "cmd statusbar send-disable-flag system-icons clock notification-icons"
    private const val BARLOG = "/data/local/tmp/amor-bar.log"
    private const val SHOW = "cmd statusbar send-disable-flag none"
    // 时间、系统图标、通知图标三位（StatusBarManager 的 DISABLE_CLOCK、DISABLE_SYSTEM_INFO、DISABLE_NOTIFICATION_ICONS）
    private const val BITS = 0x920000L

    /** 授权过没有：自己配对过，或者授权进程正连着（插线授权的）。记着的 gate-port 不算，双机互联开过一次口子就有它，没授权也有。 */
    val granted: Boolean get() = Duo.granted || DuoGate.ready

    fun init(ctx: Context) {
        if (!here || ::app.isInitialized) return
        app = ctx.applicationContext
        Duo.init(app)
        on = Duo.get("bar-off").isEmpty()
        wide = Duo.get("bar-boot").let { it.isNotEmpty() && it == boot() }
        // 重启后无线调试要连着 Wi-Fi 才开得起来：等到 Wi-Fi 就补发。不要求能上网，连的可能是没网的热点
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) { DeskEye.nudge(); if (due()) thread(name = "bar-wifi") { Thread.sleep(3000); run() } } },
            )
        }
    }

    /** 打开 Amor、开机时：该藏没藏、该还没还的补上。 */
    fun sync(ctx: Context) { if (!here) return; init(ctx); BarJob.plan(app, on); thread(name = "bar-sync") { mend() } }

    private var mendAt = 0L
    /** 该补的补上；以为藏着的也去核一遍：系统那边的标记可能被清掉，常驻进程可能被杀。会卡住，在后台线程里调。 */
    fun mend() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (on && !due() && granted && (mendAt == 0L || now - mendAt > 300_000)) {
            runCatching { DuoGate.start(); DuoGate.await(DuoGate.patience) }
            if (DuoGate.ready) runCatching {
                mendAt = now
                val s = DuoSh.shell("echo pid=$(pidof amor_bar); dumpsys statusbar | grep mDisabled1")
                val bits = Regex("mDisabled1=0x([0-9a-fA-F]+)").find(s)?.groupValues?.get(1)?.toLongOrNull(16)
                if (s.contains("pid=") && !Regex("pid=\\d").containsMatchIn(s)) { log("常驻进程没了，重新拉"); Duo.put("bar-lock", "") }
                if (bits != null && bits and BITS != BITS) { log("系统把标记清了，重新藏"); wide = false; Duo.put("bar-boot", "") }
            }
        }
        run()
    }

    fun set(v: Boolean) { on = v; note = ""; Duo.put("bar-off", if (v) "" else "1"); BarJob.plan(app, v); thread(name = "bar-set") { run() } }

    private fun boot() = runCatching { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT).toString() }.getOrDefault("")

    /** 锁屏那个开关这次开机发过了没有。旧版升上来的只发过第一条，也要补。 */
    private fun due() = on != wide || on && Duo.get("bar-lock") != boot() + LOCK
    // 常驻进程的活变了就加一，升级后换掉还在跑的旧的
    private const val LOCK = "#2"

    /** 把系统那边改成和开关一样。会卡住，在后台线程里调。 */
    @Synchronized fun run() {
        val want = on
        if (!due()) return
        if (!granted) {
            // 插线授权过的，Amor 重启后那个小进程要一会儿才找回来；没来就是没授权，不当成出错
            if (Duo.get("gate-port").isEmpty()) return
            runCatching { DuoGate.start() }
            if (!DuoGate.await(DuoGate.patience)) return
        }
        busy = true
        try {
            DuoSh.ensure(app)
            // 关的时候先停常驻的，不然它正好在重藏，会把刚还原的又藏回去
            if (!want) lock(false)
            val said = DuoSh.shell(if (want) HIDE else SHOW)
            // 命令成了不会说话，回头读一遍系统记着的
            val got = Regex("mDisabled1=0x([0-9a-fA-F]+)").find(DuoSh.shell("dumpsys statusbar | grep mDisabled1"))?.groupValues?.get(1)?.toLongOrNull(16)
            log("${if (want) "藏" else "还原"}：${said.ifEmpty { "没报错" }}，系统记着 ${got?.let { "0x%x".format(it) } ?: "没读到"}")
            val ok = if (got != null) (got and BITS == BITS) == want else said.isEmpty()
            if (!ok) throw java.io.IOException("系统没收这条命令" + said.lines().first().take(80).let { if (it.isEmpty()) "" else "：$it" })
            if (want) lock(true)
            extra(want)
            wide = want; note = ""
            Duo.put("bar-boot", if (want) boot() else "")
        } catch (e: Exception) {
            if (want != wide) note = if (e is java.io.IOException && DuoHost.raw(e).any { it in '一'..'鿿' }) DuoHost.raw(e) else "没连上系统的无线调试，看看 Wi-Fi 和无线调试开着没有"
            log("没成：" + DuoHost.raw(e))
        } finally { busy = false }
        // 途中又拨了开关
        if (on != want) run()
    }

    /**
     * 澎湃的锁屏是小米自己画的（MiuiKeyguardStatusBarView），真机上第一条命令藏住了桌面、没藏住锁屏。
     * 安卓原版的锁屏还认第二个开关，一起发；澎湃认不认要看真机。成不成都只记一次，不反复试。
     */
    private fun lock(want: Boolean) {
        val said = DuoSh.shell("pkill -f '^amor_bar'; " + if (want) "trap '' HUP; CLASSPATH='${app.applicationInfo.sourceDir}' nohup setsid app_process /system/bin --nice-name=amor_bar ${DuoShell::class.java.name} bar </dev/null >$BARLOG 2>&1 & sleep 2; head -c 300 $BARLOG; dumpsys statusbar | grep mDisabled2" else "echo ok")
        log("锁屏开关${if (want) "开" else "关"}：${said.replace('\n', ' ').take(200)}")
        Duo.put("bar-lock", if (want) boot() + LOCK else "")
    }

    /** 常驻进程这阵子做了什么，给诊断用。会卡一下，在后台线程里调。 */
    fun tail(): String = if (!wide || !DuoGate.ready) "" else runCatching { DuoSh.shell("tail -n 14 $BARLOG", 3) }.getOrDefault("")

    // ---- 收起控制中心后又冒出来的 ----

    private val ICON = Regex("battery|wifi|mobile|signal|clock|network_speed", RegexOption.IGNORE_CASE)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var tries = 0
    private val check = Runnable { PhoneA11y.live?.let { s -> s.beside { left(s) } } }

    /** 系统界面有动静：等它停下 0.8 秒再看一眼。常驻进程先藏，这里只补它没藏住的。 */
    fun stir() { if (here && wide) { main.removeCallbacks(check); main.postDelayed(check, 800) } }

    /** 在 PhoneA11y.beside 那条线程上看，不占界面线程。 */
    private fun left(s: PhoneA11y) {
        if (!wide || s.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != false) return
        val h = s.resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) s.resources.getDimensionPixelSize(it) else return }
        val box = android.graphics.Rect(); val seen = LinkedHashSet<String>()
        for (w in runCatching { s.windows }.getOrDefault(emptyList())) {
            val r = w.root ?: continue
            if (r.packageName != "com.android.systemui") continue
            w.getBoundsInScreen(box)
            // 通知栏或控制中心还拉开着
            if (box.height() > s.resources.displayMetrics.heightPixels / 2) { tries = 0; return }
            if (box.top > 0 || box.height() > h * 2) continue
            val all = ArrayList<AccessibilityNodeInfo>(); walk(r, all)
            for (n in all) { val id = n.viewIdResourceName?.substringAfter('/') ?: continue; n.getBoundsInScreen(box); if (n.childCount == 0 && n.isVisibleToUser && !box.isEmpty && ICON.containsMatchIn(id)) seen += id }
        }
        // 每收起一次最多补两回：有的系统藏了也报看得见，不能没完没了
        if (seen.isEmpty() || tries >= 2 || !DuoGate.ready) return
        tries++; log("又冒出来：${seen.joinToString("、").take(120)}，再藏一遍")
        thread(name = "bar-again") { runCatching { DuoSh.open("localabstract:amor_bar").close() }.onFailure { log("没敲开常驻进程：" + DuoHost.raw(it)) }; main.postDelayed(check, 1200) }
    }

    private var sawAt = 0L
    /** 锁屏上顶上那一条还剩什么，记进诊断。只记控件的名字，不记上面写的字。 */
    fun peek(s: PhoneA11y) {
        val now = android.os.SystemClock.uptimeMillis()
        if (!here || !wide || sawAt != 0L && now - sawAt < 600_000) return
        if (!s.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked || !s.getSystemService(android.os.PowerManager::class.java).isInteractive) return
        val h = s.resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) s.resources.getDimensionPixelSize(it) else return }
        val box = android.graphics.Rect(); val seen = LinkedHashSet<String>()
        for (r in runCatching { s.windows.mapNotNull { it.root } }.getOrDefault(emptyList())) {
            if (r.packageName != "com.android.systemui") continue
            val all = ArrayList<AccessibilityNodeInfo>(); walk(r, all)
            for (n in all) { n.getBoundsInScreen(box); if (n.isVisibleToUser && !box.isEmpty && box.bottom <= h * 3 / 2) seen += n.viewIdResourceName?.substringAfter('/') ?: n.className?.toString()?.substringAfterLast('.').orEmpty() }
        }
        if (seen.isEmpty()) return
        sawAt = now; log("锁屏顶上还有：" + seen.joinToString("、").take(300))
        // 前两招没藏住锁屏：第三招自己加上，不用人点
        if (!hasMore && seen.any { ICON.containsMatchIn(it) }) more()
    }

    /** DuoHost 配对成了：马上发命令。返回给通知上写的那句。 */
    fun paired(): String {
        asking = false
        log("配对成了，自动恢复${if (self()) "有" else "没有"}权限")
        run()
        // 人还停在系统设置里：带回来看结果。没开无障碍时系统不让从后台打开，就停在那儿，通知上会写
        PhoneA11y.live?.let { s -> runCatching { s.startActivity(Intent(s, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ BarPad.drop() }, 1500)
        DeskEye.nudge()
        return if (wide) "状态栏都藏好了" else note.ifEmpty { "没藏成，回 Amor 再试一次" }
    }

    // ---- 还看得见时再加的两招 ----

    // 澎湃上有人和那条命令一起用（Elnix90/StatusBar-Hider）。写进系统设置里，卸载 Amor 也不会自己还原，所以只在人说还看得见时才加，关开关时还回去
    private const val SLOTS = "clock,alarm_clock,battery,mobile,data_connection,phone_signal,wifi,airplane,bluetooth,volume,mute,zen,dnd,nfc,vpn,hotspot,location,headset,cast,ethernet,volte,vowifi,ims_volte,nosim,managed_profile,secure,speakerphone,tty,sync_active,privacy_mode"

    fun more() { Duo.put("bar-more", "1"); note = ""; thread(name = "bar-more") { synchronized(this) { busy = true; try { DuoSh.ensure(app); extra(on) } catch (e: Exception) { log("那两招没加上：" + DuoHost.raw(e)) } finally { busy = false } } } }
    val hasMore: Boolean get() = Duo.get("bar-more").isNotEmpty()

    private fun extra(want: Boolean) {
        if (!hasMore) return
        // 原来的值只在还没换成我们的时候记
        if (want && Duo.get("bar-old").isEmpty()) Duo.put("bar-old", DuoSh.shell("settings get secure icon_blacklist").ifEmpty { "null" })
        val old = Duo.get("bar-old")
        val said = if (want) DuoSh.shell("settings put global policy_control 'immersive.status=*'; settings put secure icon_blacklist $SLOTS")
            else DuoSh.shell("settings delete global policy_control >/dev/null; " + if (old.isEmpty() || old == "null") "settings delete secure icon_blacklist >/dev/null" else "settings put secure icon_blacklist '${old.filter { it.isLetterOrDigit() || it in ",_-." }}'")
        if (!want && said.isEmpty()) { Duo.put("bar-old", ""); Duo.put("bar-more", "") }
        log("加的两招${if (want) "写上" else "还原"}：${said.lines().first().take(160).ifEmpty { "没报错" }}")
    }

    // ---- 自己读配对码 ----

    private var opened = false
    private var tapped = false
    private var tried = ""
    private var lookAt = 0L
    @Volatile private var waits = 0
    private val relook = Runnable { if (asking || Adb.asking) PhoneA11y.live?.relook() }
    private fun later(ms: Long) { main.removeCallbacks(relook); main.postDelayed(relook, ms) }
    /** [bar] 为假是无线调试借这一套去配对（Adb）。 */
    fun begin(bar: Boolean = true) { asking = bar; note = ""; opened = false; tapped = false; tried = "" }

    /**
     * 人点了「去授权」、又开着 Amor 的无障碍：在系统设置里替他点进「无线调试」、点「使用配对码配对设备」，把弹窗上的码和端口读出来直接配。
     * 无线调试的开关和系统的确认框留给人自己点。只在 [asking] 时看，只看系统设置。
     */
    fun look(s: PhoneA11y) {
        val now = android.os.SystemClock.uptimeMillis()
        // 弹窗出来时的最后一下动静可能正好落在这 200 毫秒里，后面再没有新的：记着回头再看，不能丢
        if (now - lookAt < 200) return later(250)
        lookAt = now
        val roots = runCatching { s.windows.mapNotNull { it.root } }.getOrDefault(emptyList()).filter { it.packageName == "com.android.settings" }
        for (r in roots) {
            val all = ArrayList<AccessibilityNodeInfo>(); walk(r, all)
            val at = all.indexOfFirst { CODE.matches(words(it)) }
            if (at >= 0) {
                val code = words(all[at]).filter { it.isDigit() }
                // 底下那一页也写着一个地址，端口不一样：只认和码同一个窗口、排在码后面的
                val spot = all.drop(at + 1).firstNotNullOfOrNull { SPOT.matchEntire(words(it)) }
                val key = code + (spot?.value ?: "")
                if (key == tried || spot == null && !DuoHost.heard) return
                tried = key; log("读到配对码${if (spot != null) "和端口" else "，没读到端口"}")
                DuoHost.read(s, code, spot?.groupValues?.get(1), spot?.groupValues?.get(2)?.toIntOrNull() ?: 0)
                return
            }
            if (!tapped && tap(all) { PAIR.matches(it) }) { tapped = true; waits = 0; log("点了用配对码配对"); return later(600) }
            if (!opened && !tapped && tap(all) { it == "无线调试" || it == "Wireless debugging" }) { opened = true; log("点进了无线调试"); return later(600) }
        }
        // 点了以后弹窗还没画出来：再等几回
        if (tapped && tried.isEmpty() && waits++ < 12) later(800)
    }

    // 安卓 16 写「使用配对码配对设备」，17 改成「输入配对码配对设备」，厂商还可能再改：只认里面有这几个词
    private val PAIR = Regex(".*配对码.*设备|Pair .*with .*pairing code|Enter .*pairing code.*", RegexOption.IGNORE_CASE)
    private val CODE = Regex("\\d{3}[ -]?\\d{3}")
    private val SPOT = Regex("(\\d{1,3}(?:\\.\\d{1,3}){3}):(\\d{2,5})")
    private fun words(n: AccessibilityNodeInfo) = n.text?.toString()?.trim().orEmpty()
    private fun walk(n: AccessibilityNodeInfo, to: ArrayList<AccessibilityNodeInfo>) { if (to.size > 600) return; to += n; for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, to) } }
    /** 找到写着这几个字的那一行，点它能点的那一层。灰着的不点。 */
    private fun tap(all: List<AccessibilityNodeInfo>, hit: (String) -> Boolean): Boolean {
        for (n in all) {
            if (!hit(words(n))) continue
            var p: AccessibilityNodeInfo? = n; var up = 0
            while (p != null && !p.isClickable && up++ < 5) p = p.parent
            if (p != null && p.isClickable && p.isEnabled && n.isEnabled) return p.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        return false
    }

    /** 重启后能不能自己把无线调试开回来。 */
    private fun self() = app.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun wifi(): Boolean = runCatching {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }.getOrDefault(false)

    /** 能自己恢复就空着，不能就说怎么办。 */
    fun after(): String = if (self()) "" else "这台重启后要再授权一次。想让它自己恢复，在开发者选项里打开「USB 调试（安全设置）」，再重新授权"

    private val clock = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    // 单独一把锁：[run] 占着 HideBar 自己那把跑命令，能跑十几秒，界面线程来记一笔就会等在外面
    private val noting = Any()
    fun log(s: String) = synchronized(noting) { Duo.put("bar-log", (Duo.get("bar-log") + clock.format(Date()) + "  " + s + "\n").takeLast(3000)) }
    fun diag(): String = "机型：${Build.MANUFACTURER} ${Build.MODEL} · 安卓 ${Build.VERSION.RELEASE} · ${Build.DISPLAY}\n" +
        "开关：${if (on) "开" else "关"}，全局：${if (wide) "生效" else "没生效"}，授权进程：${if (DuoGate.ready) "连着" else "没连着"}，配对过：${if (Duo.granted) "是" else "否"}，重启自动恢复：${if (self()) "可以" else "不行"}\n" + Duo.get("bar-log").trim()

    // ---- Amor 自己这一页 ----

    private var full = false

    /** 看视频之类的全屏：两条都收；退出来时状态栏该藏还藏着。 */
    fun full(w: Window, v: Boolean) { full = v; wear(w) }

    fun wear(w: Window) {
        val c = WindowCompat.getInsetsController(w, w.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (full) c.hide(WindowInsetsCompat.Type.systemBars())
        else { c.show(WindowInsetsCompat.Type.navigationBars()); if (alone) c.hide(WindowInsetsCompat.Type.statusBars()) else c.show(WindowInsetsCompat.Type.statusBars()) }
        ViewCompat.requestApplyInsets(w.decorView)
    }

    /**
     * 状态栏藏了以后系统会说它的高度是 0，各页的标题就全顶到前摄上去。在最外面这层改回原来的高度，里面的页面一处都不用动。
     * 键盘升降的每一帧另走一条路送进来，也要改，不然键盘一动标题就跳。
     */
    fun guard(a: Activity) {
        if (!here) return
        val v: View = a.findViewById(android.R.id.content) ?: return
        ViewCompat.setOnApplyWindowInsetsListener(v) { _, i -> keep(i) }
        ViewCompat.setWindowInsetsAnimationCallback(v, object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            override fun onProgress(insets: WindowInsetsCompat, running: MutableList<WindowInsetsAnimationCompat>) = keep(insets)
        })
    }

    private fun keep(i: WindowInsetsCompat): WindowInsetsCompat {
        if (!alone || full) return i
        val t = WindowInsetsCompat.Type.statusBars()
        return WindowInsetsCompat.Builder(i).setInsets(t, i.getInsetsIgnoringVisibility(t)).build()
    }

    // ---- 授权 ----

    /** 还没授权时打开 Amor 问一句，最多三回；点了「先只隐藏 Amor」就不再问，之后从「我的 › 功能」进。 */
    fun askOnce() {
        val n = if (here && on && !wide && !granted) Duo.get("bar-ask").toIntOrNull() ?: 0 else return
        if (n < 3) { Duo.put("bar-ask", "${n + 1}"); open(false) }
    }
    fun enough() = Duo.put("bar-ask", "3")
    fun open(diag: Boolean = true) = AppSheet.open { HideBarSheet(diag) }
}

@Composable
private fun HideBarSheet(diag: Boolean) {
    val ctx = LocalContext.current
    fun go() {
        HideBar.begin()
        BarPad.show()
        DuoHost.go(ctx, "pair")
        if (!develop(ctx, "toggle_adb_wireless")) {
            HideBar.note = "先在「关于手机」里连点 7 下「OS 版本号」，再回来点「去授权」"
            Toast.makeText(ctx, "连点 7 下「OS 版本号」，再回 Amor", Toast.LENGTH_LONG).show()
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) go() else HideBar.note = "要允许通知，配对码在通知里填" }
    // 开着这层时授权成了：看一眼结果就收
    val was = remember { HideBar.wide }
    val more by produceState("", HideBar.wide) { if (diag) value = withContext(Dispatchers.IO) { HideBar.tail() } }
    LaunchedEffect(HideBar.wide) { if (HideBar.wide && !was && !diag) { delay(900); AppSheet.close() } }
    var again by remember { mutableStateOf(false) }
    val eyes = remember(Keep.ver) { PhoneA11y.live != null }
    val pair = !HideBar.granted || again
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(if (!HideBar.on) (if (HideBar.wide) "状态栏还没放出来" else "隐藏状态栏关着") else if (HideBar.wide) "都藏好了" else "桌面、锁屏、抖音也一起隐藏", Page.ink, 20.sp, Modifier.padding(top = 10.dp), weight = FontWeight.SemiBold, align = TextAlign.Center)
        val say = when {
            HideBar.busy -> "正在生效"
            HideBar.note.isNotEmpty() -> HideBar.note
            !HideBar.on -> ""
            HideBar.wide -> HideBar.after()
            pair && eyes -> "在「无线调试」里把开关打开，别的 Amor 自己点、自己填"
            pair -> "连着 Wi-Fi，在「无线调试」里点写着「配对码」的那一行，弹窗别关，下拉通知，把那 6 位码填进去"
            else -> "手机重启过，连上 Wi-Fi 会自己恢复"
        }
        if (say.isNotEmpty()) Txt(say, Page.muted, 14.sp, Modifier.padding(top = 8.dp), align = TextAlign.Center, lineHeight = 22.sp)
        if (pair && !eyes && HideBar.on && !HideBar.wide) PressSurface({ runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, Modifier.padding(top = 6.dp), fill = Color.Transparent, label = "打开无障碍，让 Amor 自己填") {
            Txt("打开无障碍，让 Amor 自己填", Skin.accent, 14.sp, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        }
        if (HideBar.on && HideBar.wide && !HideBar.busy && !HideBar.hasMore) PressSurface({ HideBar.more() }, Modifier.padding(top = 10.dp), label = "还看得见") {
            Txt("还看得见，再试一招", Page.ink, 14.sp, Modifier.padding(horizontal = 18.dp, vertical = 11.dp))
        }
        if (HideBar.on != HideBar.wide) {
            val text = if (pair) "去授权" else "再试一次"
            PressSurface({
                if (HideBar.busy) return@PressSurface
                when {
                    !pair -> HideBar.sync(ctx)
                    Build.VERSION.SDK_INT < 30 -> HideBar.note = "这台系统太旧，要安卓 11 以上"
                    !HideBar.wifi() -> HideBar.note = "先连上一个 Wi-Fi，再点「去授权」"
                    !eyes && Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else -> go()
                }
            }, Modifier.padding(top = 22.dp).fillMaxWidth().height(52.dp), fill = Skin.accent, pressedFill = Skin.accent, pressScale = .97f, label = text) {
                Txt(text, Skin.onAccent, 16.sp, Modifier.align(Alignment.Center), weight = FontWeight.SemiBold)
            }
            val low = if (pair) "先只隐藏 Amor" else "重新授权"
            PressSurface({ if (pair) { HideBar.enough(); AppSheet.close() } else { again = true; HideBar.note = "" } }, Modifier.padding(top = 4.dp).fillMaxWidth().height(46.dp), fill = Color.Transparent, label = low) {
                Txt(low, Page.muted, 14.5.sp, Modifier.align(Alignment.Center))
            }
        }
        if (diag) { Spacer(Modifier.height(18.dp)); DiagBox(HideBar.diag() + if (more.isEmpty()) "" else "\n常驻进程：\n$more") }
    }
}

/**
 * 重启后靠它补：要连着 Wi-Fi 才开得起无线调试，开机那一下往往还没连上，进程又可能不在。
 * 每小时在连着 Wi-Fi 时看一眼，好着就只花一条命令。重启后系统会接着排。
 */
class BarJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        HideBar.init(this)
        thread(name = "bar-job") { runCatching { HideBar.mend() }; jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: JobParameters) = false

    companion object {
        private const val ID = 7317
        fun plan(ctx: Context, on: Boolean) = runCatching {
            val js = ctx.getSystemService(JobScheduler::class.java)
            if (!on) js.cancel(ID)
            else if (js.getPendingJob(ID) == null) js.schedule(JobInfo.Builder(ID, ComponentName(ctx, BarJob::class.java)).setPeriodic(3600_000L).setPersisted(true)
                .setRequiredNetwork(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()).build())
        }
    }
}
