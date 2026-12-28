package com.fuguang.lueying

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.IOException
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * 无线调试的另一台。走双机互联已经配好的那条路，证书和口令都沿用。
 *
 * 屏幕那台（role=screen）要办事：直接连主机，头一行 k="ab" 带着要办什么，回一行 JSON 就关；传文件的接着是原始字节。
 * 主机要办事：屏幕那台不开口子（插线、走外网时都只有它连得出来），所以由它先挂一条长连接 k="back"；
 * 主机在上面写一个号，它拿着号再连一条 k="bk" 回来，之后和上面一样，只是换主机先说话。长连接由 [AdbStay] 养着。
 *
 * 配对口令本来只能投屏、传图，加上这个就等于能改那台手机，所以被调的那台自己有开关（[given]），默认关，默认一小时自动关，
 * 开着时通知栏一直写着，命令到了也按 AdbRules 再查一遍。
 */
internal object AdbLink {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())

    /** 这台现在让不让另一台调。 */
    var given by mutableStateOf(false)
        private set
    /** 到什么时候自动关，0 是一直开着。 */
    @Volatile private var until = 0L
    /** 一小时后自动关。 */
    var hour by mutableStateOf(true)
        private set
    /** 剪贴板互通开着。 */
    var clipOn by mutableStateOf(false)
        private set
    /** 主机：屏幕那台的长连接在不在。屏幕那台：自己挂出去的在不在。 */
    var linked by mutableStateOf(false)
        internal set

    private const val CH = "adb-peer"
    private const val CH_ASK = "adb-ask"
    const val NOTE = 7471
    private const val NOTE_ASK = 7472
    const val HOUR = 3600_000L

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        hour = Duo.get("adb-always").isEmpty()
        until = Duo.get("adb-until").toLongOrNull() ?: 0
        given = Duo.get("adb-let").isNotEmpty() && (until == 0L || System.currentTimeMillis() < until)
        clipOn = Duo.get("adb-clip").isNotEmpty()
        if (given && until > 0) main.postDelayed(shut, until - System.currentTimeMillis())
    }

    val paired: Boolean get() = Duo.role == "host" && Duo.peer.isNotEmpty() || Duo.role == "screen" && Duo.get("code").isNotEmpty()
    /** 另一台的牌子。 */
    val peer: String get() = Duo.get("adb-brand").ifEmpty { Duo.get("up-brand") }.ifEmpty { Duo.peer.ifEmpty { "另一台" } }

    private val shut = Runnable { if (given && until > 0 && System.currentTimeMillis() >= until - 500) { allow(false); Adb.log("到一小时，另一台不能再调这台") } }

    fun allow(v: Boolean, once: Boolean = hour) {
        if (v) asked = 0
        main.removeCallbacks(shut)
        until = if (v && once) System.currentTimeMillis() + HOUR else 0
        given = v; Duo.put("adb-let", if (v) "1" else ""); Duo.put("adb-until", until.toString())
        if (v && until > 0) main.postDelayed(shut, HOUR)
        runCatching { (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTE_ASK) }
        sync()
    }
    fun hour(v: Boolean) { hour = v; Duo.put("adb-always", if (v) "" else "1"); if (given) allow(true) }
    /** 手机睡着时上面的定时不准，所以每次要用时再看一眼钟。 */
    fun let(): Boolean { if (given && until > 0 && System.currentTimeMillis() >= until) allow(false); return given && Adb.on }

    fun clip(v: Boolean) { if (v != clipOn) { clipOn = v; Duo.put("adb-clip", if (v) "1" else "") }; if (v) AdbClip.start() else AdbClip.stop(); sync() }

    /** 该挂着就挂着，不该就收：屏幕那台靠前台服务，主机靠双机互联那个服务，只补一条通知。 */
    fun sync() {
        if (!::app.isInitialized) return
        if (clipOn && Adb.on) AdbClip.start()
        val want = paired && (given || clipOn) && Adb.on
        if (Duo.role == "screen") {
            val i = Intent(app, AdbStay::class.java)
            if (want) runCatching { app.startForegroundService(i) }.onFailure { Adb.log("后台连接没起来：" + DuoHost.raw(it)) } else runCatching { app.stopService(i) }
        }
        val nm = app.getSystemService(NotificationManager::class.java)
        if (want) nm.notify(NOTE, card()) else nm.cancel(NOTE)
    }

    // ---- 通知 ----

    private fun tap(a: String) = PendingIntent.getBroadcast(app, a.hashCode(), Intent(app, AdbTap::class.java).setAction(a), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun home() = PendingIntent.getActivity(app, NOTE, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

    fun card(): Notification {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "另一台在调这台", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val ic = Icon.createWithResource(app, R.drawable.ic_notify)
        return Notification.Builder(app, CH).setSmallIcon(R.drawable.ic_notify).setOngoing(true).setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(home())
            .setContentTitle(if (given) "${peer}能调这台手机" else if (clipOn) "剪贴板和${peer}互通" else "无线调试").apply {
                if (given && clipOn) setContentText("剪贴板也互通着")
                if (given && until > 0) { setShowWhen(true); setWhen(until); setUsesChronometer(true); setChronometerCountDown(true) } else setShowWhen(false)
                if (given) addAction(Notification.Action.Builder(ic, "不让调了", tap("off")).build())
                if (clipOn) addAction(Notification.Action.Builder(ic, "不互通了", tap("clip")).build())
            }.build()
    }

    private fun askCard(who: String) {
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ASK, "另一台想调这台", NotificationManager.IMPORTANCE_HIGH))
        val ic = Icon.createWithResource(app, R.drawable.ic_notify)
        nm.notify(NOTE_ASK, Notification.Builder(app, CH_ASK).setSmallIcon(R.drawable.ic_notify).setContentTitle("让${who}调这台手机吗").setContentText("一小时后自动关").setContentIntent(home()).setAutoCancel(true).setTimeoutAfter(180_000)
            .addAction(Notification.Action.Builder(ic, "允许", tap("yes")).build()).addAction(Notification.Action.Builder(ic, "不允许", tap("no")).build()).build())
    }
    /** 对面在等：1 正在问、2 说了不。 */
    @Volatile private var asked = 0
    fun tapped(a: String?) {
        when (a) {
            "yes" -> { asked = 0; if (!Adb.on) Adb.set(true); allow(true, true) }
            "no" -> { asked = 2; app.getSystemService(NotificationManager::class.java).cancel(NOTE_ASK) }
            "off" -> allow(false)
            "clip" -> clip(false)
        }
    }

    // ---- 往外叫 ----

    private val ids = AtomicInteger()
    private val waits = ConcurrentHashMap<String, ArrayBlockingQueue<Socket>>()
    @Volatile private var back: Socket? = null

    /** 连上另一台，把要办的事说给它。返回的口子已经可以读回答了。 */
    fun reach(op: JSONObject): Socket {
        op.put("k", "ab").put("b", Duo.brand)
        if (Duo.role == "screen") return Duo.dial(Duo.parse(Duo.get("code")) ?: throw IOException("还没配对另一台"), op)
        val b = back ?: throw IOException("${peer}没连着，在它上面打开 Amor 的无线调试")
        val id = ids.incrementAndGet().toString(); val q = ArrayBlockingQueue<Socket>(1); waits[id] = q
        try {
            synchronized(b) { b.getOutputStream().apply { write((id + "\n").toByteArray()); flush() } }
            val s = q.poll(12, TimeUnit.SECONDS) ?: throw IOException("${peer}没有回应")
            s.getOutputStream().apply { write((op.toString() + "\n").toByteArray()); flush() }
            return s
        } finally { waits.remove(id) }
    }

    fun call(op: JSONObject, ms: Int = 30_000): JSONObject = reach(op).use { s ->
        s.soTimeout = ms
        val r = JSONObject(Duo.line(s.getInputStream()) ?: throw IOException("${peer}上的 Amor 太旧，或者连接断了"))
        r.optString("b").takeIf { it.isNotEmpty() }?.let { if (it != Duo.get("adb-brand")) Duo.put("adb-brand", it) }
        if (r.has("err")) throw IOException(r.getString("err"))
        r
    }

    /** 另一台上跑一句。 */
    fun sh(cmd: String, sec: Long = 20): Adb.Res = call(JSONObject().put("op", "sh").put("cmd", cmd).put("sec", sec), (sec * 1000).toInt() + 20_000).let { Adb.Res(it.optString("out"), it.optInt("code"), it.optBoolean("cut")) }

    /** 另一台现在怎么样：ok 能调、ask 它还没让调、no 刚点了不允许、grant 它让了但没授权、off 连不上（原因在后面）。 */
    fun peek(): Pair<String, String> = try {
        val r = call(JSONObject().put("op", "hi"), 25_000)
        (if (!r.optBoolean("let")) (if (r.optBoolean("no")) "no" else "ask") else if (!r.optBoolean("ready")) "grant" else "ok") to r.optString("note")
    } catch (e: Exception) { "off" to DuoHost.why(e) }

    // ---- 主机收着的长连接 ----

    /** DuoHost.greet：屏幕那台挂过来的。只留最新一条。 */
    fun hold(c: Socket) {
        val old = back; back = c; runCatching { old?.close() }
        linked = true; c.soTimeout = 45_000
        try { while (true) { Duo.line(c.getInputStream()) ?: break; synchronized(c) { c.getOutputStream().apply { write("pong\n".toByteArray()); flush() } } } }
        catch (_: IOException) {} finally { runCatching { c.close() }; if (back === c) { back = null; linked = false } }
    }

    /** DuoHost.greet：拿着号回来的那条。 */
    fun meet(id: String, c: Socket) { if (waits.remove(id)?.offer(c) != true) c.close() }

    // ---- 办事 ----

    /** 对面要办的事，两种角色都走这里。[o] 是头一行。 */
    fun serve(ctx: Context, c: Socket, o: JSONObject) {
        Adb.init(ctx); init(ctx); AdbMock.init(ctx)
        fun say(r: JSONObject) = c.getOutputStream().run { write((r.put("b", Duo.brand).toString() + "\n").toByteArray()); flush() }
        try {
            c.soTimeout = 30_000
            o.optString("b").takeIf { it.isNotEmpty() }?.let { if (it != Duo.get("adb-brand")) Duo.put("adb-brand", it.take(12)) }
            when (val op = o.optString("op")) {
                "hi" -> say(JSONObject().put("let", let()).put("no", asked == 2).put("ready", let() && Adb.ensure()).put("note", Adb.note))
                "ask" -> { asked = 1; askCard(o.optString("b").ifEmpty { "另一台" }.take(12)); say(JSONObject()) }
                "clip" -> { if (clipOn) AdbClip.take(o.optString("t")); say(JSONObject().put("on", clipOn)) }
                // 收文件：配过对就行，和传图、传视频一样；图片是从剪贴板来的，互通开着才收
                "put" -> if (o.optBoolean("clip") && !clipOn) say(JSONObject().put("err", "剪贴板没互通")) else AdbSend.take(app, c, o, ::say)
                else -> {
                    if (!let()) return say(JSONObject().put("err", "${Duo.brand.ifEmpty { "那台" }}没让调"))
                    when (op) {
                        "sh" -> {
                            val cmd = o.optString("cmd"); val v = AdbRules.check(cmd)
                            if (v.kind == AdbRules.REFUSE) return say(JSONObject().put("err", v.why))
                            if (v.kind == AdbRules.CHANGE) Adb.log("${peer}让跑：$cmd")
                            val r = Adb.sh(cmd, o.optLong("sec", 20).coerceIn(1, 600))
                            say(JSONObject().put("out", fit(r.out)).put("code", r.code).put("cut", r.cut))
                        }
                        "kit" -> { Adb.log("${peer}让做：${o.optString("name")}"); say(JSONObject().put("why", Adb.kit(o))) }
                        "clipon" -> { clip(o.optBoolean("on")); say(JSONObject().put("why", if (o.optBoolean("on")) AdbClip.wait() else "")) }
                        "clipset" -> { AdbClip.pics = o.optBoolean("pic"); AdbClip.secrets = o.optBoolean("key"); say(JSONObject()) }
                        "files" -> say(AdbFiles.pack(o.optString("q")))
                        "keep" -> say(JSONObject().put("why", AdbFiles.keep(o.optString("path"))))
                        "rm" -> { Adb.log("${peer}让删：${o.optString("path")}"); say(JSONObject().put("why", AdbFiles.remove(o.optString("path")))) }
                        "get" -> AdbSend.give(c, o, ::say)
                        else -> say(JSONObject().put("err", "${Duo.brand.ifEmpty { "那台" }}上的 Amor 太旧，先更新"))
                    }
                }
            }
        } catch (e: Exception) {
            Adb.log("替${peer}办「${o.optString("op")}」没成：" + DuoHost.raw(e))
            runCatching { say(JSONObject().put("err", DuoHost.why(e))) }
        } finally { runCatching { c.close() } }
    }

    /** 一行最多 64 KB，长的掐掉中间。 */
    private fun fit(s: String): String {
        if (s.toByteArray().size <= 40_000) return s
        var n = 20_000
        while (n > 1000 && (s.take(n).toByteArray().size > 26_000 || s.takeLast(n / 3).toByteArray().size > 12_000)) n -= 2000
        return s.take(n) + "\n……（中间太长，省了）……\n" + s.takeLast(n / 3)
    }

    fun diag() = if (!paired) "另一台没配对" else "另一台 $peer，让它调：${if (given) (if (until > 0) "到 ${java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(until)}" else "一直") else "否"}，剪贴板${if (clipOn) "互通（${AdbClip.state}）" else "不通"}，长连接${if (linked) "在" else "不在"}"
}

/** 通知上的按钮。 */
class AdbTap : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) { Adb.init(ctx); AdbLink.init(ctx); AdbMock.init(ctx); if (i.action == "mock-off") AdbMock.stop() else AdbLink.tapped(i.action) }
}

/** 屏幕那台：养着给主机用的长连接。让另一台调、或者剪贴板互通时才在，都关了就停。 */
class AdbStay : Service() {
    @Volatile private var quit = false
    @Volatile private var sock: Socket? = null
    private var up = false
    private val nudge = Object()
    private var net: ConnectivityManager.NetworkCallback? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        Adb.init(this); AdbLink.init(this)
        val ok = runCatching { if (Build.VERSION.SDK_INT >= 34) startForeground(AdbLink.NOTE, AdbLink.card(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(AdbLink.NOTE, AdbLink.card()) }.isSuccess
        if (!ok || !Adb.on || !(AdbLink.given || AdbLink.clipOn)) { stopSelf(); return START_NOT_STICKY }
        if (up) return START_STICKY
        up = true
        // 被系统杀掉又拉起来的：剪贴板那头也要接上
        if (AdbLink.clipOn) AdbClip.start()
        val cb = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(n: Network) { synchronized(nudge) { nudge.notifyAll() } } }
        runCatching { getSystemService(ConnectivityManager::class.java).registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), cb); net = cb }
        thread(name = "adb-back") { run() }
        return START_STICKY
    }

    private fun run() {
        var miss = 0
        while (!quit) {
            try {
                val s = Duo.dial(Duo.parse(Duo.get("code")) ?: return, JSONObject().put("k", "back").put("b", Duo.brand))
                sock = s; s.soTimeout = 45_000
                if (quit) { s.close(); return }
                val beat = thread(name = "adb-beat") { runCatching { while (!quit && sock === s) { synchronized(s) { s.getOutputStream().apply { write("ping\n".toByteArray()); flush() } }; Thread.sleep(15_000) } } }
                while (true) {
                    val l = Duo.line(s.getInputStream()) ?: break
                    // 头一声回应来了才算挂上：太旧的主机不认得，会直接关掉
                    if (l == "pong") { miss = 0; if (!AdbLink.linked) AdbLink.linked = true; continue }
                    thread(name = "adb-bk") { runCatching {
                        val c = Duo.dial(Duo.parse(Duo.get("code")) ?: return@thread, JSONObject().put("k", "bk").put("id", l))
                        c.soTimeout = 20_000
                        AdbLink.serve(this, c, JSONObject(Duo.line(c.getInputStream()) ?: return@thread c.close()))
                    }.onFailure { Adb.log("主机来叫，没接上：" + DuoHost.raw(it)) } }
                }
                beat.interrupt()
            } catch (e: Exception) { if (miss == 0) Adb.log("和${AdbLink.peer}的长连接断了：" + DuoHost.raw(e)) }
            sock?.let { runCatching { it.close() } }; sock = null; AdbLink.linked = false
            if (quit) return
            val rest = longArrayOf(1500, 3000, 8000, 20_000, 60_000)[miss.coerceAtMost(4)]; miss++
            synchronized(nudge) { if (!quit) nudge.wait(rest) }
        }
    }

    override fun onDestroy() {
        quit = true; AdbLink.linked = false
        synchronized(nudge) { nudge.notifyAll() }
        net?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        thread(name = "adb-bye") { runCatching { sock?.close() } }
        super.onDestroy()
    }
}
