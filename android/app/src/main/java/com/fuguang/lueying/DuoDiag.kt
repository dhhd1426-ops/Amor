package com.fuguang.lueying

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

/**
 * 双机互联的诊断：两台各收一份状态，拼成一段能复制的文字。
 * 只收状态和断线记录，不收屏幕内容、聊天、网络地址、口令和证书。
 */
internal object DuoDiag {
    /** [ok] 空的是只说明情况，不分好坏。 */
    class Row(val name: String, val value: String, val ok: Boolean? = null)

    /** 主机那场的情况，由 DuoHost 填。 */
    @Volatile var session: (() -> List<Row>)? = null

    fun mine(ctx: Context): List<Row> {
        Duo.init(ctx)
        val out = ArrayList<Row>()
        fun add(name: String, ok: Boolean? = null, f: () -> String?) { runCatching(f).getOrNull()?.takeIf { it.isNotEmpty() }?.let { out += Row(name, it, ok) } }
        val host = Duo.role == "host"
        val pm = ctx.getSystemService(PowerManager::class.java)
        add("手机") { "${Build.MODEL}，安卓 ${Build.VERSION.RELEASE}" }
        add("Amor") { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { "第 ${if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong()} 版，" + if (host) "放兜里" else "拿手上" } }
        if (host) {
            val s = runCatching { session?.invoke() }.getOrNull()
            if (s == null) out += Row("连接", "没人在用", null) else out += s
            out += Row("授权进程", if (DuoGate.ready) "在" else "不在", DuoGate.ready)
            out += Row("重启后", if (Duo.granted) "连上 Wi-Fi 能自己恢复" else "要再插一次线")
            val dbg = Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
            out += Row("USB 调试", if (dbg) "开着" else "关着", dbg)
        } else {
            val p = DuoStay.phase
            out += Row("连接", when (p) { "on" -> "连着，走" + DuoStay.way; "go" -> "正在连"; "lost" -> "断了，正在重连：" + DuoStay.why; "fail" -> "没连上：" + DuoStay.why; else -> "没连" }, if (p == "") null else p == "on")
            DuoStay.smooth.takeIf { it.isNotEmpty() }?.let { out += Row("流畅度", it) }
            DuoStay.brisk.takeIf { it.isNotEmpty() }?.let { out += Row("跟手", it) }
            DuoStay.sharp.takeIf { it.isNotEmpty() }?.let { out += Row("画质", it) }
        }
        DuoFar.line()?.let { out += Row("出门也能连", it.first, it.second) }
        DuoUsb.state(ctx, host).let { out += Row("数据线", it.first, it.second) }
        add("屏幕") {
            val d = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.state
            (if (d == Display.STATE_ON) "亮着" else if (d == Display.STATE_OFF) "黑着" else "息屏显示") + "，系统" + if (pm.isInteractive) "醒着" else "睡了"
        }
        val free = pm.isIgnoringBatteryOptimizations(ctx.packageName)
        out += Row("后台耗电", if (free) "不受限制" else "受限制，可能被系统关掉", free)
        if (pm.isPowerSaveMode) out += Row("省电模式", "开着，会变卡", false)
        add("电量") { DuoPower.line(ctx) }
        if (host) add("供电") { DuoPower.way }
        if (host) add("操控时耗电") { DuoPower.split() }
        add("网络") {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val c = cm.getNetworkCapabilities(cm.activeNetwork)
            when { c == null -> "没有"; c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"; c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "流量，没连 Wi-Fi"; else -> "其他" } +
                if (c?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) "，开着 VPN" else if (@Suppress("DEPRECATION") cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }) "，手机开着 VPN，Amor 没走它" else ""
        }
        // 走的是 2.4 还是 5：2.4 又挤又和蓝牙抢，跟手全看它
        if (!host && DuoStay.phase == "on" && !DuoStay.wired && !DuoFar.via) runCatching {
            @Suppress("DEPRECATION") val w = ctx.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java).connectionInfo
            if (w.frequency > 0) out += Row("无线频段", when { w.frequency < 3000 -> "2.4"; w.frequency < 5925 -> "5"; else -> "6" } + " GHz，速率 ${w.linkSpeed} 兆，信号 ${w.rssi}" + if (w.frequency < 3000) "，把三星热点改成 5 GHz 会更跟手" else "", w.frequency > 3000)
        }
        // 安卓 17 起连旁边的手机要「附近设备」；升级后有的小米界面上写着允许、底下记的是不许，两处都看
        if (Build.VERSION.SDK_INT >= 37) runCatching {
            val on = ctx.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == android.content.pm.PackageManager.PERMISSION_GRANTED
            val op = runCatching { ctx.getSystemService(android.app.AppOpsManager::class.java).unsafeCheckOpNoThrow("android:access_local_network", android.os.Process.myUid(), ctx.packageName) }.getOrNull()
            val ok = on && (op == null || op == android.app.AppOpsManager.MODE_ALLOWED || op == android.app.AppOpsManager.MODE_FOREGROUND)
            out += Row("连旁边的手机", if (ok) "系统允许" else if (on) "写着允许，底下没放行" else "没允许", ok)
        }
        // Amor 前几次是怎么没的：系统清掉的、崩的、自己划掉的，这里看得出来
        if (Build.VERSION.SDK_INT >= 30) add("Amor 上次退出") {
            ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(ctx.packageName, 0, 16)
                // 网页的隔离进程用完就被系统收走，也记在 Amor 名下，不是 Amor 退了
                .filter { it.processName == ctx.packageName }.take(3)
                .joinToString("；") { clock.format(Date(it.timestamp)) + " " + exit(it.reason) + if (it.reason == 13) it.description?.let { d -> "：" + d.take(60) } ?: "" else "" }
        }
        return out
    }

    private val clock get() = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
    private fun exit(r: Int) = when (r) { 1 -> "自己退的"; 2 -> "被系统清掉"; 3 -> "内存不够被清"; 4, 5 -> "崩了"; 6 -> "没反应"; 9 -> "占用太多被清"; 10 -> "用户划掉"; 11 -> "用户停掉"; 14 -> "被冻结后清掉"; 16 -> "装了新版"; 13 -> "系统收走"; else -> "其他（$r）" }

    fun pack(ctx: Context): String = JSONObject().put("r", JSONArray().apply { mine(ctx).forEach { put(JSONArray().put(it.name).put(it.value).put(when (it.ok) { null -> 0; true -> 1; false -> -1 })) } }).put("l", tail()).toString()

    fun unpack(s: String): Pair<List<Row>, String>? = runCatching {
        val o = JSONObject(s); val a = o.getJSONArray("r")
        (0 until a.length()).map { a.getJSONArray(it).let { r -> Row(r.getString(0), r.getString(1), when (r.getInt(2)) { 0 -> null; 1 -> true; else -> false }) } } to o.getString("l")
    }.getOrNull()

    private fun tail() = Duo.log.trim().lines().takeLast(60).joinToString("\n")

    /** 整段文字。[far] 是另一台的那份，没拿到就写明。 */
    fun text(ctx: Context, far: Pair<List<Row>, String>?): String = buildString {
        fun part(rows: List<Row>, log: String) { rows.forEach { append(if (it.ok == false) "✗ " else "· ").append(it.name).append("：").append(it.value).append('\n') }; if (log.isNotEmpty()) append("记录\n").append(log).append('\n') }
        append("双机互联诊断 ").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(Date())).append("\n\n【这台】\n")
        part(mine(ctx), tail())
        if (Duo.role == "host") return@buildString   // 问不到对面，要两台的就在拿手上那台点
        append("\n【另一台】\n")
        if (far == null) append("没有回应，拿不到\n") else part(far.first, far.second)
    }
}
