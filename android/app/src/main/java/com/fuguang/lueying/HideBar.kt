package com.fuguang.lueying

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.Window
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
import kotlinx.coroutines.delay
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
    private const val SHOW = "cmd statusbar send-disable-flag none"
    // 时间、系统图标、通知图标三位（StatusBarManager 的 DISABLE_CLOCK、DISABLE_SYSTEM_INFO、DISABLE_NOTIFICATION_ICONS）
    private const val BITS = 0x920000L

    /** 授权过没有：自己配对过，或者以前拉起过授权进程（插线授权的）。 */
    val granted: Boolean get() = Duo.granted || DuoGate.ready || Duo.get("gate-port").isNotEmpty()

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
                object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) { if (on != wide) thread(name = "bar-wifi") { Thread.sleep(3000); run() } } },
            )
        }
    }

    /** 打开 Amor、开机时：该藏没藏、该还没还的补上。 */
    fun sync(ctx: Context) { if (!here) return; init(ctx); if (on != wide) thread(name = "bar-sync") { run() } }

    fun set(v: Boolean) { on = v; note = ""; Duo.put("bar-off", if (v) "" else "1"); thread(name = "bar-set") { run() } }

    private fun boot() = runCatching { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT).toString() }.getOrDefault("")

    /** 把系统那边改成和开关一样。会卡住，在后台线程里调。 */
    @Synchronized fun run() {
        val want = on
        if (want == wide || !granted) return
        busy = true
        try {
            DuoSh.ensure(app)
            val said = DuoSh.shell(if (want) HIDE else SHOW)
            // 命令成了不会说话，回头读一遍系统记着的
            val got = Regex("mDisabled1=0x([0-9a-fA-F]+)").find(DuoSh.shell("dumpsys statusbar | grep mDisabled1"))?.groupValues?.get(1)?.toLongOrNull(16)
            log("${if (want) "藏" else "还原"}：${said.ifEmpty { "没报错" }}，系统记着 ${got?.let { "0x%x".format(it) } ?: "没读到"}")
            val ok = if (got != null) (got and BITS == BITS) == want else said.isEmpty()
            if (!ok) throw java.io.IOException("系统没收这条命令" + said.lines().first().take(80).let { if (it.isEmpty()) "" else "：$it" })
            wide = want; note = ""
            Duo.put("bar-boot", if (want) boot() else "")
        } catch (e: Exception) {
            note = if (e is java.io.IOException && DuoHost.raw(e).any { it in '一'..'鿿' }) DuoHost.raw(e) else "没连上系统的无线调试，看看 Wi-Fi 和无线调试开着没有"
            log("没成：" + DuoHost.raw(e))
        } finally { busy = false }
        // 途中又拨了开关
        if (on != want) run()
    }

    /** DuoHost 配对成了：马上发命令。返回给通知上写的那句。 */
    fun paired(): String {
        asking = false
        log("配对成了，自动恢复${if (self()) "有" else "没有"}权限")
        run()
        return if (wide) "状态栏都藏好了" else note.ifEmpty { "没藏成，回 Amor 再试一次" }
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
    @Synchronized private fun log(s: String) = Duo.put("bar-log", (Duo.get("bar-log") + clock.format(Date()) + "  " + s + "\n").takeLast(3000))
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

    /** 头一次打开时问一次，之后都从「我的 › 功能」进。 */
    fun askOnce() {
        if (!here || !on || wide || granted || Duo.get("bar-asked").isNotEmpty()) return
        Duo.put("bar-asked", "1"); open(false)
    }
    fun open(diag: Boolean = true) = AppSheet.open { HideBarSheet(diag) }
}

@Composable
private fun HideBarSheet(diag: Boolean) {
    val ctx = LocalContext.current
    fun go() {
        HideBar.asking = true; HideBar.note = ""
        DuoHost.go(ctx, "pair")
        if (!develop(ctx, "toggle_adb_wireless")) {
            HideBar.note = "先在「关于手机」里连点 7 下「OS 版本号」，再回来点「去授权」"
            Toast.makeText(ctx, "连点 7 下「OS 版本号」，再回 Amor", Toast.LENGTH_LONG).show()
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) go() else HideBar.note = "要允许通知，配对码在通知里填" }
    // 开着这层时授权成了：看一眼结果就收
    val was = remember { HideBar.wide }
    LaunchedEffect(HideBar.wide) { if (HideBar.wide && !was && !diag) { delay(900); AppSheet.close() } }
    var again by remember { mutableStateOf(false) }
    val pair = !HideBar.granted || again
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(if (!HideBar.on) (if (HideBar.wide) "状态栏还没放出来" else "隐藏状态栏关着") else if (HideBar.wide) "都藏好了" else "桌面、锁屏、抖音也一起隐藏", Page.ink, 20.sp, Modifier.padding(top = 10.dp), weight = FontWeight.SemiBold, align = TextAlign.Center)
        val say = when {
            HideBar.busy -> "正在生效"
            HideBar.note.isNotEmpty() -> HideBar.note
            !HideBar.on -> ""
            HideBar.wide -> HideBar.after()
            pair -> "连着 Wi-Fi，在「无线调试」里点「使用配对码配对设备」，再下拉通知，把那 6 位码填进去"
            else -> "手机重启过，连上 Wi-Fi 会自己恢复"
        }
        if (say.isNotEmpty()) Txt(say, Page.muted, 14.sp, Modifier.padding(top = 8.dp), align = TextAlign.Center, lineHeight = 22.sp)
        if (pair && HideBar.on && !HideBar.wide) Txt("通知里点不动「填配对码」，就在系统的通知设置里换成原生样式", Page.muted, 12.sp, Modifier.padding(top = 6.dp), align = TextAlign.Center, lineHeight = 19.sp)
        if (HideBar.on != HideBar.wide) {
            val text = if (pair) "去授权" else "再试一次"
            PressSurface({
                if (HideBar.busy) return@PressSurface
                when {
                    !pair -> HideBar.sync(ctx)
                    Build.VERSION.SDK_INT < 30 -> HideBar.note = "这台系统太旧，要安卓 11 以上"
                    !HideBar.wifi() -> HideBar.note = "先连上一个 Wi-Fi，再点「去授权」"
                    Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else -> go()
                }
            }, Modifier.padding(top = 22.dp).fillMaxWidth().height(52.dp), fill = Skin.accent, pressedFill = Skin.accent, pressScale = .97f, label = text) {
                Txt(text, Skin.onAccent, 16.sp, Modifier.align(Alignment.Center), weight = FontWeight.SemiBold)
            }
            val low = if (pair) "先只隐藏 Amor" else "重新授权"
            PressSurface({ if (pair) AppSheet.close() else { again = true; HideBar.note = "" } }, Modifier.padding(top = 4.dp).fillMaxWidth().height(46.dp), fill = Color.Transparent, label = low) {
                Txt(low, Page.muted, 14.5.sp, Modifier.align(Alignment.Center))
            }
        }
        if (diag) { Spacer(Modifier.height(18.dp)); DiagBox(HideBar.diag()) }
    }
}
