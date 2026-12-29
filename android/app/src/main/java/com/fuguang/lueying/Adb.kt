package com.fuguang.lueying

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 无线调试：她自己写命令调手机（原型 PYbPXZtqea1RoPJhgjsVE8）。入口「我的 › 功能 › 无线调试」（AdbPage.kt）。
 *
 * 这里是这台手机自己的那一半：开关、授权、跑命令、几样现成的本事（开无障碍）。授权和双机互联、隐藏状态栏共用一个小进程（DuoSh），不另开。
 * 命令过不过由 AdbRules 说了算；聊天里的卡在 AdbJob、AdbCard；另一台在 AdbLink。
 */
internal object Adb {
    private lateinit var app: Context
    val ctx: Context get() = app

    var on by mutableStateOf(false)
        private set
    /** "" 没连、go 正在连、ok 连着、need 还没授权、bad 没连上（原因在 [note]）。 */
    var state by mutableStateOf("")
        private set
    var note by mutableStateOf("")
    /** 正在为这个走授权，DuoHost 看它决定要不要放行。 */
    @Volatile var asking = false

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        Duo.init(app); AdbLog.init(app)
        on = Duo.get("adb-on").isNotEmpty()
        watch()
    }

    /** App 打开、开机时：开着就连一下，该盯的接着盯。 */
    fun sync(c: Context) {
        init(c)
        AdbLink.init(app); AdbMock.init(app)
        if (on) connect()
        AdbLink.sync()
    }

    fun set(v: Boolean) {
        on = v; note = ""; shutAt = if (v) 0 else System.currentTimeMillis()
        Duo.put("adb-on", if (v) "1" else "")
        log(if (v) "开关打开" else "开关关上")
        if (v) connect() else { state = ""; asking = false; AdbLink.allow(false); AdbLink.clip(false); AdbMock.stop() }
    }

    /** 列表和设置页右边那两个字。 */
    fun word() = if (!on) "关着" else when (state) { "ok" -> "已连接"; "go" -> "正在连接"; "need" -> "还没授权"; else -> "没连上" }

    val granted: Boolean get() = Duo.granted || DuoGate.ready
    val mi: Boolean get() = Build.MANUFACTURER.equals("xiaomi", true)
    val name: String get() = Duo.brand.ifEmpty { "这台" }

    private val gate = Any()
    /** 刚关上的十几秒里还让跑：虚拟定位停掉的扫描要还回去。 */
    @Volatile private var shutAt = 0L
    private val open: Boolean get() = on || shutAt > 0 && System.currentTimeMillis() - shutAt < 15_000
    fun connect() { if (state == "go") return; state = if (DuoGate.ready) "ok" else "go"; if (state == "go") thread(name = "adb-link") { ensure() } }

    /** 等到能跑命令。连不上返回 false，原因在 [note]。 */
    fun ensure(): Boolean = synchronized(gate) {
        if (!open) return false
        if (DuoGate.ready && state == "ok") return true
        state = "go"
        try {
            DuoSh.ensure(app); note = ""; state = if (on) "ok" else ""; true
        } catch (e: Exception) {
            log("没连上：" + DuoHost.raw(e))
            state = if (!granted) "need" else "bad"
            note = if (!granted) "" else if (!HideBar.wifi()) "手机重启过，连上一次 Wi-Fi 就好" else "没连上，看看系统里的「无线调试」开着没有"
            false
        }
    }

    // ---- 授权 ----

    fun begin() { HideBar.begin(false); asking = true; note = "" }
    /** DuoHost 配对成了，返回给通知上写的那句。 */
    fun paired(): String {
        asking = false
        val ok = ensure()
        DeskEye.nudge()
        PhoneA11y.live?.let { s -> runCatching { s.startActivity(Intent(s, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } }
        Handler(Looper.getMainLooper()).postDelayed({ BarPad.drop() }, 1500)
        return if (ok) "无线调试连上了" else note.ifEmpty { "没连上，回 Amor 再试一次" }
    }

    // ---- 跑命令 ----

    /** [cut] 到时间还没跑完。 */
    class Res(val out: String, val code: Int, val cut: Boolean) { val ok: Boolean get() = code == 0 && !cut }
    private const val END = "\u0001amor:"

    /** 在这台上跑一句。只给自己人用，[AdbRules.check] 由叫它的地方先过。会卡住，在后台线程里调。 */
    fun sh(cmd: String, sec: Long = 20): Res {
        if (!open) throw IOException("无线调试关着")
        if (!ensure()) throw IOException(note.ifEmpty { "无线调试还没授权" })
        // 换行接着写，原来那句里有 || 之类也不会把尾巴带歪
        val t = DuoSh.shell("$cmd\necho \"$(printf '\\001')amor:$?\"", sec)
        val i = t.lastIndexOf(END)
        return if (i < 0) Res(t, -1, true) else Res(t.substring(0, i).trim(), t.substring(i + END.length).trim().toIntOrNull() ?: -1, false)
    }

    /** 失败的原因，给人看。 */
    fun why(out: String): String {
        val s = out.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("at ") }.orEmpty()
        return when {
            out.contains("WRITE_SECURE_SETTINGS") || out.contains("INJECT_EVENTS") || mi && out.contains("SecurityException") -> SAFE
            out.contains("SecurityException") || out.contains("ermission denied") -> "系统不让改"
            out.contains("DELETE_FAILED_USER_RESTRICTED") || out.contains("DELETE_FAILED_INTERNAL") -> "系统不让卸"
            out.contains("Unknown package") || out.contains("Unknown target package") || out.contains("not installed for") || out.contains("No such package") -> "没装这个 App"
            s.isEmpty() -> "系统没收"
            else -> "系统没收：" + s.removePrefix("Error: ").replace(Regex("^([\\w.]+(Exception|Error): )+"), "").take(60)
        }
    }
    const val SAFE = "差「USB 调试（安全设置）」，在开发者选项里打开"

    // ---- 开无障碍 ----

    private val eye get() = "${app.packageName}/${PhoneA11y::class.java.name}"
    private const val LIST = "enabled_accessibility_services"
    private fun eyes(): List<String> = runCatching { Settings.Secure.getString(app.contentResolver, LIST) }.getOrNull().orEmpty().split(':').filter { it.isNotBlank() && it != "null" }
    private fun mine(s: String) = s == eye || s == "${app.packageName}/.PhoneA11y"
    val seeing: Boolean get() = PhoneA11y.live != null

    /** 直接打开或关掉 Amor 自己的无障碍，别的应用的一个不动。返回空的是成了。 */
    fun eye(v: Boolean): String {
        // Android 13 起侧载的应用要先放开「受限制的设置」
        if (v) sh("cmd appops set ${app.packageName} ACCESS_RESTRICTED_SETTINGS allow")
        fun put(l: List<String>) = sh("settings put secure $LIST ${AdbRules.quote(l.joinToString(":"))}" + if (l.isEmpty()) "; settings put secure accessibility_enabled 0" else "; settings put secure accessibility_enabled 1")
        self = System.currentTimeMillis()
        val rest = eyes().filter { !mine(it) }
        if (!v) { val r = put(rest); return if (r.ok && r.out.isEmpty()) "" else why(r.out) }
        // 设置里写着有、服务却没连上，是系统那边卡住了：先拿掉，等两秒再写回去
        if (eyes().any(::mine) && !seeing) { put(rest); Thread.sleep(2000); self = System.currentTimeMillis() }
        val r = put(rest + eye)
        if (r.out.isNotEmpty() || !r.ok) return why(r.out)
        repeat(40) { if (seeing) return ""; Thread.sleep(200) }
        return if (eyes().none(::mine)) (if (Build.VERSION.SDK_INT >= 37) "系统马上又关掉了，看看「高级保护」是不是开着" else "系统马上又关掉了") else "写进去了，系统还没把它叫起来"
    }

    /** 被系统关掉就再打开。人自己关的不管。 */
    var keep: Boolean
        get() = Duo.get("adb-eye").isNotEmpty()
        set(v) { Duo.put("adb-eye", if (v) "1" else ""); tries.clear() }
    @Volatile private var self = 0L
    /** 最近一次看见人停在系统设置里：那时候没了，是人关的。 */
    @Volatile var inSettings = 0L
    private val tries = ArrayDeque<Long>()

    /** 人在 Amor 里或者系统设置里亲手关了：以后不替他开。 */
    fun byHand() { if (keep) { keep = false; log("无障碍是人关的，不再自动开") } }

    private fun watch() {
        val h = Handler(Looper.getMainLooper())
        app.contentResolver.registerContentObserver(Settings.Secure.getUriFor(LIST), false, object : ContentObserver(h) {
            override fun onChange(s: Boolean, u: Uri?) {
                val now = System.currentTimeMillis()
                if (!keep || now - self < 6000 || eyes().any(::mine)) return
                if (now - inSettings < 15_000) return byHand()
                h.postDelayed({ heal() }, 1500)
            }
        })
        // 设置里还写着，服务却崩了没起来：打开 App 一会儿后看一眼
        h.postDelayed({ if (keep && !seeing) heal() }, 12_000)
    }

    private fun heal() {
        if (!keep || seeing) return
        val now = System.currentTimeMillis()
        while (tries.isNotEmpty() && now - tries.first() > 600_000) tries.removeFirst()
        if (tries.size >= 3) { log("十分钟里已经替它开了三次，先不开了"); return }
        tries.addLast(now)
        thread(name = "adb-eye") {
            val r = runCatching { eye(true) }.getOrElse { DuoHost.raw(it) }
            log(if (r.isEmpty()) "无障碍被系统关掉，已经打开" else "无障碍被系统关掉，没打开：$r")
        }
    }

    // ---- 诊断 ----

    private val clock = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
    @Synchronized fun log(s: String) = Duo.put("adb-log", (Duo.get("adb-log") + clock.format(Date()) + "  " + s.replace('\n', ' ').take(260) + "\n").takeLast(6000))
    fun diag(): String = buildString {
        append("${Build.MANUFACTURER} ${Build.MODEL} · 安卓 ${Build.VERSION.RELEASE} · ${Build.DISPLAY}\n")
        append("Amor ").append(runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "?").append("，开关").append(if (on) "开" else "关").append("，").append(state.ifEmpty { "没连" })
        append("，授权进程").append(if (DuoGate.ready) "连着" else "没连着").append("，配对过：").append(if (Duo.granted) "是" else "否")
        append("，自己开无线调试：").append(if (app.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) "可以" else "不行").append('\n')
        append("无障碍：").append(if (seeing) "连着" else "没连").append(if (keep) "，盯着" else "").append("；").append(AdbLink.diag()).append("；").append(AdbMock.diag()).append('\n')
        append("还没恢复的改动：").append(AdbLog.live().size).append(" 笔\n")
        append(Duo.get("adb-log").trim())
        Stall.diag(app).let { if (it.isNotEmpty()) append("\n").append(it) }
    }

    /** 几样现成的本事，两台都能叫：a11y 开无障碍、keep 自动再开。返回空的是成了。 */
    fun kit(o: JSONObject): String = when (o.optString("name")) {
        "a11y" -> eye(o.optBoolean("on")).also { if (it.isEmpty() && !o.optBoolean("on")) keep = false }
        "keep" -> { keep = o.optBoolean("on"); "" }
        else -> "这个版本还不会"
    }
}
