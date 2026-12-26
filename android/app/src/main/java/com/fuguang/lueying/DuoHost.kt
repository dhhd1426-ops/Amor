package com.fuguang.lueying

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import io.github.muntashirakon.adb.android.AdbMdns
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 主机给自己用的无线调试连接（libadb-android，做法同 Shizuku）。都在后台线程里调。 */
internal object DuoAdb : AbsAdbConnectionManager() {
    override fun getPrivateKey() = Duo.identity.key
    override fun getCertificate() = Duo.identity.cert
    override fun getDeviceName() = "Amor"

    init { setApi(Build.VERSION.SDK_INT); setTimeout(8, TimeUnit.SECONDS) }

    private const val SECURE = "android.permission.WRITE_SECURE_SETTINGS"

    @Synchronized fun ensure(ctx: Context) {
        if (isConnected) return
        runCatching { disconnect() }
        // 重启、换网络后系统会关掉无线调试：授权时拿到过写系统设置的权限，这里自己开回来
        if (ctx.checkSelfPermission(SECURE) == PackageManager.PERMISSION_GRANTED && Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0) == 0) {
            runCatching { Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", 1) }
            Duo.note("无线调试关着，已打开")
            Thread.sleep(1200)
        }
        val ok = try { connectTls(ctx, 8000) } catch (e: InterruptedException) { false }
        if (!ok) throw IOException("无线调试没连上")
        // 上次中途断掉、没来得及还原的熄屏时间
        Duo.get("timeout").takeIf { it.isNotEmpty() }?.let { shell("settings put system screen_off_timeout $it"); Duo.put("timeout", "") }
    }

    /** 跑一条命令，等它结束，最多 [sec] 秒。 */
    fun shell(cmd: String, sec: Long = 10): String {
        val s = openStream("shell:$cmd")
        val out = java.io.ByteArrayOutputStream()
        val t = thread(name = "duo-sh") {
            val b = ByteArray(4096)
            runCatching { while (true) { val n = s.read(b, 0, b.size); if (n < 0) break; synchronized(out) { out.write(b, 0, n) } } }
        }
        t.join(sec * 1000)
        runCatching { s.close() }
        return synchronized(out) { out.toString("UTF-8") }.trim()
    }

    /** 配对成功后：连一次，顺手给自己写系统设置的权限（下次自己开无线调试）。 */
    fun settle(ctx: Context) {
        ensure(ctx)
        val r = shell("pm grant ${ctx.packageName} $SECURE")
        if (r.isNotEmpty()) Duo.note("自动打开无线调试的权限没拿到：" + r.lines().first())
    }
}

/**
 * 放兜里这台的前台服务：等对面连进来，连上就开一场（[Session]）。
 * 授权也在这里：找到系统弹出的配对端口后发一条能直接填码的通知（人在系统设置里，切走配对码就没了）。
 */
class DuoHost : Service() {
    private var server: ServerSocket? = null
    private var mdns: AdbMdns? = null
    private var reg: NsdManager.RegistrationListener? = null
    @Volatile private var session: Session? = null
    private val nm by lazy { getSystemService(NOTIFICATION_SERVICE) as NotificationManager }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        Duo.init(this)
        nm.createNotificationChannel(NotificationChannel(CH, "双机互联", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CH_CODE, "双机互联配对码", NotificationManager.IMPORTANCE_HIGH))
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, status(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, status())
        }.isSuccess
        if (!ok || Duo.role != "host") { stopSelf(); return START_NOT_STICKY }
        when (i?.action) {
            "pair" -> startPair()
            "code" -> takeCode(i)
            "end" -> session?.close("在这台上收回")
        }
        if (server == null) listen()
        return START_STICKY
    }

    override fun onDestroy() {
        session?.close("服务停了")
        runCatching { mdns?.stop() }
        reg?.let { r -> runCatching { (getSystemService(NSD_SERVICE) as NsdManager).unregisterService(r) } }
        runCatching { server?.close() }
        server = null; Duo.port = 0
        nm.cancel(ID_CODE)
        super.onDestroy()
    }

    private fun pi(action: String, mutable: Boolean = false) = PendingIntent.getService(this, action.hashCode(), Intent(this, DuoHost::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (mutable) 0 else PendingIntent.FLAG_IMMUTABLE)

    private fun status(): Notification = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_notify)
        .setContentTitle(if (Duo.live) "正在 ${Duo.peer.ifEmpty { "另一台" }} 上使用" else "双机互联")
        .setOngoing(true).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentIntent(PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
        .apply { if (Duo.live) addAction(Notification.Action.Builder(Icon.createWithResource(this@DuoHost, R.drawable.ic_notify), "收回", pi("end")).build()) }
        .build()

    // ---- 授权 ----

    private fun startPair() {
        runCatching { mdns?.stop() }
        Duo.pairNote = "等你点「使用配对码配对设备」"
        mdns = AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { host, port ->
            if (host != null && port > 0) { pairHost = host.hostAddress.orEmpty(); pairPort = port; askCode("输入配对码") }
        }.also { it.start() }
    }

    private fun askCode(title: String) {
        Duo.pairNote = "在通知里填配对码"
        val input = RemoteInput.Builder("code").setLabel("6 位配对码").build()
        nm.notify(ID_CODE, Notification.Builder(this, CH_CODE).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notify), "填配对码", pi("code", true)).addRemoteInput(input).build()).build())
    }

    private fun takeCode(i: Intent) {
        val code = RemoteInput.getResultsFromIntent(i)?.getCharSequence("code")?.filter { it.isDigit() }?.toString().orEmpty()
        val host = pairHost; val port = pairPort
        if (port <= 0) { nm.cancel(ID_CODE); return }
        fun say(s: String) = nm.notify(ID_CODE, Notification.Builder(this, CH_CODE).setSmallIcon(R.drawable.ic_notify).setContentTitle(s).setOnlyAlertOnce(true).setTimeoutAfter(6000).build())
        say("正在配对")
        thread(name = "duo-pair") {
            val r = runCatching { DuoAdb.pair(host, port, code) }
            if (r.isFailure) { askCode("配对码不对，再填一次"); Duo.note("配对失败：" + why(r.exceptionOrNull())); return@thread }
            runCatching { mdns?.stop() }; mdns = null; pairPort = 0
            Duo.grant(true); Duo.pairNote = ""
            say("已授权")
            runCatching { DuoAdb.settle(this) }.onFailure { Duo.note("授权后试连：" + why(it)) }
        }
    }

    // ---- 等对面 ----

    private fun listen() {
        val s = runCatching { Duo.bindPort(Duo.serverContext()) }.getOrElse { Duo.note("端口没开起来：" + why(it)); return }
        server = s; Duo.port = s.localPort
        val info = NsdServiceInfo().apply { serviceName = Duo.nsdName(Duo.finger(Duo.identity.cert)); serviceType = Duo.SERVICE; port = s.localPort }
        val l = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
        }
        runCatching { (getSystemService(NSD_SERVICE) as NsdManager).registerService(info, NsdManager.PROTOCOL_DNS_SD, l); reg = l }
        thread(name = "duo-accept") {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: continue
                thread(name = "duo-conn") { runCatching { greet(c) }.onFailure { runCatching { c.close() } } }
            }
        }
    }

    private fun greet(c: Socket) {
        c.soTimeout = 8000; c.tcpNoDelay = true
        val hi = JSONObject(Duo.line(c.getInputStream()) ?: return c.close())
        if (!Duo.tokenOk(hi.optString("t"))) return c.close()
        c.soTimeout = 0
        fun reply(o: JSONObject) { c.getOutputStream().apply { write((o.toString() + "\n").toByteArray()); flush() } }
        when (val k = hi.optString("k")) {
            "hello" -> { Duo.link(hi.optString("n").take(40).ifBlank { "另一台" }); reply(JSONObject().put("n", Duo.myName)); c.close() }
            "bye" -> { Duo.link(""); c.close() }
            "open" -> {
                session?.close("对面重新连")
                val s = Session(c, hi.optInt("w"), hi.optInt("h"), hi.optInt("dpi"))
                session = s
                try { s.start() } catch (e: Exception) {
                    Duo.note("没开起来：" + why(e))
                    runCatching { reply(JSONObject().put("err", why(e))) }
                    s.close("没开起来"); return
                }
                reply(JSONObject().put("sid", s.sid))
                s.serve()
            }
            "v", "a", "c" -> session?.takeIf { it.sid == hi.optString("sid") }?.attach(k, c) ?: c.close()
            else -> c.close()
        }
    }

    /** 一场：从对面点「进入」到退出。命令通道断了就算结束，scrcpy-server 跟着退，它自己会把主屏亮度还原。 */
    private inner class Session(private val cmd: Socket, private val w: Int, private val h: Int, private val dpi: Int) : Closeable {
        val sid = java.lang.Long.toHexString(SecureRandom().nextLong())
        private val scid = SecureRandom().nextInt() and 0x7fffffff
        private var proc: AdbStream? = null
        private val streams = HashMap<String, AdbStream>()
        private val socks = ArrayList<Socket>()
        @Volatile private var vd = -1
        // 虚拟屏落在哪个显示组：0 是主屏那组，-1 没读到
        @Volatile private var group = -1
        @Volatile private var lastErr = ""
        @Volatile private var closed = false
        private val gotVd = CountDownLatch(1)
        private val began = System.currentTimeMillis()
        private var blacks = 0
        private val dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
        private val pm = getSystemService(POWER_SERVICE) as PowerManager
        // 兜里熄着屏：处理器和无线网都不能睡
        private val cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "amor:duo")
        @Suppress("DEPRECATION")
        private val wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "amor:duo")

        fun start() {
            Duo.logStart()
            Duo.note("${Build.MODEL} 安卓 ${Build.VERSION.RELEASE}，虚拟屏 ${w}x$h/$dpi")
            require(w in 320..8192 && h in 320..8192 && dpi in 80..900) { "屏幕尺寸不对" }
            cpu.acquire(12 * 3600_000L); wifi.acquire()
            DuoAdb.ensure(this@DuoHost)
            // shell 读得到 App 的外部目录，拷到 /data/local/tmp 再跑（scrcpy 的规矩位置，别的 App 改不了）
            val src = File(getExternalFilesDir(null), "scrcpy-server")
            assets.open("duo/scrcpy-server").use { i -> src.outputStream().use { i.copyTo(it) } }
            val jar = "/data/local/tmp/amor-scrcpy-${"%08x".format(scid)}.jar"
            val cp = DuoAdb.shell("cp '${src.path}' $jar && echo done")
            if (!cp.endsWith("done")) throw IOException("组件放不进去：" + cp.take(80))
            val p = DuoAdb.openStream("shell:CLASSPATH=$jar app_process / com.genymobile.scrcpy.Server ${Duo.SCRCPY} scid=${"%08x".format(scid)} log_level=info tunnel_forward=true " +
                "send_dummy_byte=false send_device_meta=false video_codec=h264 video_bit_rate=12000000 max_fps=60 audio_codec=raw " +
                "new_display=${w}x$h/$dpi vd_name=Amor vd_system_decorations=false display_ime_policy=local keep_active=true clipboard_autosync=false")
            proc = p
            thread(name = "duo-log") { readLog(p) }
            for (k in listOf("v", "a", "c")) streams[k] = tap("localabstract:scrcpy_" + "%08x".format(scid))
            // 控制通道回来的东西（剪贴板之类）这版不用，读掉
            thread(name = "duo-drain") { runCatching { val b = ByteArray(4096); val c = streams.getValue("c"); while (c.read(b, 0, b.size) >= 0) Unit } }
            // 第一次要先登记虚拟设备，慢几秒
            if (!gotVd.await(20, TimeUnit.SECONDS) || vd < 0) throw IOException(lastErr.ifEmpty { "虚拟屏没开起来" })
            Duo.note(if (group > 0) "虚拟屏有自己的电源（第 $group 组）" else "虚拟屏和主屏共用电源（第 $group 组），主屏得一直醒着")
            home()
            Duo.live = true
            nm.notify(ID, status())
            thread(name = "duo-watch") { runCatching { watch() }.onFailure { if (!closed) Duo.note("看守停了：" + why(it)) } }
        }

        /** 服务端要一会儿才把口子开出来，没开之前连会被拒，隔 100 毫秒再试。 */
        private fun tap(dst: String): AdbStream {
            var last: Exception? = null
            repeat(80) {
                if (proc?.isClosed == true) throw IOException(lastErr.ifEmpty { "组件启动后就退了" })
                try { return DuoAdb.openStream(dst) } catch (e: java.net.ConnectException) { last = e; Thread.sleep(100) }
            }
            throw last ?: IOException("组件没有应答")
        }

        private fun readLog(p: AdbStream) {
            val b = ByteArray(4096); var rest = ""
            runCatching {
                while (true) {
                    val n = p.read(b, 0, b.size); if (n < 0) break
                    val parts = (rest + String(b, 0, n, Charsets.UTF_8)).split('\n'); rest = parts.last()
                    for (raw in parts.dropLast(1)) {
                        val s = raw.trim().removePrefix("[server] ")
                        if (s.isEmpty() || s.startsWith("at ")) continue
                        if (s.startsWith("ERROR")) lastErr = s.removePrefix("ERROR: ").take(120)
                        Regex("""Display group: (-?\d+)""").find(s)?.let { group = it.groupValues[1].toInt() }
                        Regex("""New display: .*\(id=(\d+)\)""").find(s)?.let { vd = it.groupValues[1].toInt(); gotVd.countDown() }
                        if (s.startsWith("ERROR") || s.startsWith("WARN") || s.contains("isplay")) Duo.note("组件：" + s.take(160))
                    }
                }
            }
            gotVd.countDown()
            if (!closed) { Duo.note("组件退出了"); close("组件退出") }
        }

        /** 回到桌面：Amor 自己画的应用列表（系统在虚拟屏上给不给桌面说不准）。 */
        fun home() {
            val r = DuoAdb.shell("am start --display $vd -n $packageName/${DuoDesk::class.java.name}")
            if (r.contains("Error") || r.contains("Exception")) Duo.note("桌面没打开：" + r.takeLast(160))
        }

        fun attach(k: String, c: Socket) {
            val a = streams[k] ?: return c.close()
            synchronized(socks) { if (closed) return c.close(); socks += c }
            runCatching { if (k == "c") Duo.pump(c.getInputStream(), a.openOutputStream()) else Duo.pump(a.openInputStream(), c.getOutputStream()) }
            runCatching { c.close() }
        }

        /** 命令通道：对面说 home / end；断了就结束。 */
        fun serve() {
            runCatching {
                while (true) when (Duo.line(cmd.getInputStream()) ?: break) {
                    "home" -> home()
                    "end" -> { close("对面退出"); return }
                }
            }
            close("对面断开")
        }

        private fun tell(s: String) { runCatching { synchronized(cmd) { cmd.getOutputStream().apply { write((s + "\n").toByteArray()); flush() } } } }

        private fun name(s: Int?) = when (s) { null -> "看不到"; Display.STATE_OFF -> "灭"; Display.STATE_ON -> "亮"; Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> "息屏显示"; else -> "$s" }

        /** 叫醒系统、熄屏时间调到最长，再让对面把主屏面板关掉：看着是黑的，系统其实醒着。 */
        private fun stayUp() {
            if (Duo.get("timeout").isEmpty()) {
                val old = DuoAdb.shell("settings get system screen_off_timeout").toLongOrNull()
                if (old != null) { Duo.put("timeout", old.toString()); DuoAdb.shell("settings put system screen_off_timeout 2147483647") }
            }
            DuoAdb.shell("input keyevent 224")
            Thread.sleep(500)
            tell("dark")
        }

        /**
         * 每秒看一眼两块屏。主屏自己睡（到点、误按电源键）不要紧，只要虚拟屏还亮着就不动它，和 DeX 一样；
         * 虚拟屏跟着灭了才救：叫醒、让对面再把主屏面板关掉，并把系统的熄屏时间调到最长，免得半分钟后又来一遍。
         */
        private fun watch() {
            // 电源没分开：主屏一睡虚拟屏就跟着黑，只能让系统醒着、把主屏面板关掉
            if (group <= 0) stayUp()
            var was = ""; var fixed = 0L; var tick = 0
            while (!closed) {
                val v = dm.getDisplay(vd)?.state; val m = dm.getDisplay(Display.DEFAULT_DISPLAY)?.state; val awake = pm.isInteractive
                val now = "主屏${name(m)}，系统${if (awake) "醒着" else "睡了"}，虚拟屏${name(v)}"
                if (now != was) { Duo.note(now); was = now }
                val dark = v == Display.STATE_OFF || v == Display.STATE_DOZE || v == Display.STATE_DOZE_SUSPEND || (v == null && !awake)
                if (dark && System.currentTimeMillis() - fixed > 4000) {
                    blacks += 1; fixed = System.currentTimeMillis()
                    Duo.note("虚拟屏黑了，第 $blacks 次，正在叫醒")
                    stayUp()
                }
                if (++tick % 300 == 0) Duo.note("已用 ${tick / 60} 分钟，$now，电量 ${battery()}%")
                Thread.sleep(1000)
            }
        }

        private fun battery() = (getSystemService(BATTERY_SERVICE) as android.os.BatteryManager).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)

        override fun close() = close("")
        fun close(reason: String) {
            synchronized(socks) { if (closed) return; closed = true; socks.forEach { runCatching { it.close() } } }
            Duo.note("结束：$reason，共 ${(System.currentTimeMillis() - began) / 60_000} 分钟，黑过 $blacks 次")
            runCatching { cmd.close() }
            if (session === this) { session = null; Duo.live = false; nm.notify(ID, status()) }
            // 收回按钮在主线程上点，连接的事放后台做
            thread(name = "duo-end") {
                streams.values.forEach { runCatching { it.close() } }
                Thread.sleep(300)
                runCatching { proc?.close() }
                runCatching { Duo.get("timeout").takeIf { it.isNotEmpty() }?.let { DuoAdb.shell("settings put system screen_off_timeout $it"); Duo.put("timeout", "") } }
                runCatching { if (cpu.isHeld) cpu.release() }
                runCatching { if (wifi.isHeld) wifi.release() }
            }
        }
    }

    companion object {
        private const val CH = "duo"
        private const val CH_CODE = "duo-code"
        private const val ID = 4310
        private const val ID_CODE = 4311
        // 和 duo-server/VirtualDevice.java 里的 MAC 一样
        private const val VD_MAC = "02:61:6d:6f:72:01"
        // 服务可能在人填码时被重建，端口放在进程里
        @Volatile private var pairHost = "127.0.0.1"
        @Volatile private var pairPort = 0

        fun why(e: Throwable?): String = generateSequence(e) { it.cause }.mapNotNull { it.message?.takeIf { m -> m.isNotBlank() } }.firstOrNull()?.take(120) ?: e?.javaClass?.simpleName ?: "不知道"

        fun go(ctx: Context, action: String? = null) { runCatching { ctx.startForegroundService(Intent(ctx, DuoHost::class.java).setAction(action)) } }
        /** 解除配对：停掉，忘掉另一台，顺手删掉登记过的虚拟设备。 */
        fun forget(ctx: Context) {
            stop(ctx); Duo.forget()
            if (Duo.granted) thread(name = "duo-forget") { runCatching { DuoAdb.ensure(ctx.applicationContext); DuoAdb.shell("cmd companiondevice disassociate 0 com.android.shell $VD_MAC") } }
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, DuoHost::class.java)) }
        /** App 打开时：放兜里这台把服务带起来。 */
        fun sync(ctx: Context) { Duo.init(ctx); if (Duo.role == "host") go(ctx) }
    }
}
