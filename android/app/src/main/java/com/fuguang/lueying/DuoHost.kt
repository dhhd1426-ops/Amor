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
import android.provider.MediaStore
import android.provider.Settings
import android.view.Display
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.android.AdbMdns
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.roundToInt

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
 * 这一场跟着这个服务，不跟着对面的连接：对面切走、断网、退出都接着挂，再连上还是原来那样；两边谁点「断开」才结束。
 * 授权也在这里：找到系统弹出的配对端口后发一条能直接填码的通知（人在系统设置里，切走配对码就没了）。
 */
class DuoHost : Service() {
    @Volatile private var server: ServerSocket? = null
    private var mdns: AdbMdns? = null
    private var reg: NsdManager.RegistrationListener? = null
    @Volatile private var session: Session? = null
    private val nm by lazy { getSystemService(NOTIFICATION_SERVICE) as NotificationManager }

    // 开一场要好几秒，两条连接同时来时排队
    private val gate = Any()
    @Volatile private var quit = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        Duo.init(this)
        nm.createNotificationChannel(NotificationChannel(CH, "双机互联", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CH_CODE, "双机互联配对码", NotificationManager.IMPORTANCE_HIGH))
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, status(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, status())
        }.isSuccess
        // 隐藏状态栏（HideBar）、无线调试（Adb）也借这里授权：那台不当主机，只配对，不等对面
        val host = Duo.role == "host" && Duo.awake
        val lend = (HideBar.asking || Adb.asking) && (i?.action == "pair" || i?.action == "code")
        if (!ok || !host && !lend) { stopSelf(); return START_NOT_STICKY }
        when (i?.action) {
            "pair" -> startPair()
            "code" -> takeCode(i)
            "off" -> { off(this); return START_NOT_STICKY }
        }
        if (!host) {
            android.os.Handler(mainLooper).postDelayed({ if ((HideBar.asking || Adb.asking) && !(Duo.role == "host" && Duo.awake)) { HideBar.asking = false; Adb.asking = false; BarPad.drop(); stopSelf() } }, 600_000)
            return START_NOT_STICKY
        }
        me = this
        // 头一回要造证书，慢的机器得好几秒，别占着界面
        thread(name = "duo-listen") { synchronized(this) { if (server == null && !quit) listen() } }
        runCatching { DuoGate.start() }
        return START_STICKY
    }

    override fun onDestroy() {
        quit = true
        session?.close("在这台上关掉", tellEnd = true)
        runCatching { mdns?.stop() }
        reg?.let { r -> runCatching { (getSystemService(NSD_SERVICE) as NsdManager).unregisterService(r) } }
        runCatching { server?.close() }
        thread(name = "duo-far") { DuoFar.stop() }
        server = null; Duo.port = 0; if (me === this) me = null
        nm.cancel(ID_CODE)
        // 无线调试那条连接也放掉；授权进程留着，它没活干时只是等着
        thread(name = "duo-rest") { Thread.sleep(1500); if (!Duo.awake) runCatching { DuoAdb.disconnect() } }
        super.onDestroy()
    }

    private fun pi(action: String, mutable: Boolean = false) = PendingIntent.getService(this, action.hashCode(), Intent(this, DuoHost::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (mutable) 0 else PendingIntent.FLAG_IMMUTABLE)

    private fun status(): Notification = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_notify)
        .setContentTitle(if (HideBar.asking) "隐藏状态栏" else if (Adb.asking) "无线调试" else if (Duo.live) "正在 ${Duo.peer.ifEmpty { "另一台" }} 上使用" else "双机互联")
        .setOngoing(true).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentIntent(PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
        .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notify), "关闭", pi("off")).build())
        .build()

    // ---- 授权 ----

    private fun startPair() {
        runCatching { mdns?.stop() }; pairPort = 0
        Duo.pairNote = "等你点写着「配对码」的那一行"
        mdns = AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { host, port ->
            if (host != null && port > 0) { pairHost = host.hostAddress.orEmpty(); pairPort = port; if (!pad()) askCode("输入配对码") }
            else if (port < 0) { pairPort = 0 }   // 弹窗关了，那个端口作废
        }.also { it.start() }
    }

    /** 隐藏状态栏那边有小窗可以填，不用通知。 */
    private fun pad() = (HideBar.asking || Adb.asking) && BarPad.can

    private fun askCode(title: String) {
        Duo.pairNote = "在通知里填配对码"
        val input = RemoteInput.Builder("code").setLabel("6 位配对码").build()
        nm.notify(ID_CODE, Notification.Builder(this, CH_CODE).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notify), "填配对码", pi("code", true)).addRemoteInput(input).build()).build())
    }

    private fun takeCode(i: Intent) {
        // 开着无障碍时 HideBar 自己从屏幕上读到码和端口，直接带过来
        val code = i.getStringExtra("read") ?: RemoteInput.getResultsFromIntent(i)?.getCharSequence("code")?.filter { it.isDigit() }?.toString().orEmpty()
        val port = i.getIntExtra("port", 0).takeIf { it > 0 } ?: pairPort
        val host = i.getStringExtra("host") ?: pairHost
        if (port <= 0) { nm.cancel(ID_CODE); if (pad()) BarPad.fail("没找到弹窗，再填一次"); return }
        fun say(s: String) = nm.notify(ID_CODE, Notification.Builder(this, CH_CODE).setSmallIcon(R.drawable.ic_notify).setContentTitle(s).setOnlyAlertOnce(true).setTimeoutAfter(6000).build())
        say("正在配对")
        thread(name = "duo-pair") {
            val r = runCatching { DuoAdb.pair(host, port, code) }
            if (r.isFailure) { if (pad()) { nm.cancel(ID_CODE); BarPad.fail("没配上，再填一次"); HideBar.log("没配上：" + why(r.exceptionOrNull())) } else askCode("配对码不对，再填一次"); Duo.note("配对失败：" + why(r.exceptionOrNull())); return@thread }
            runCatching { mdns?.stop() }; mdns = null; pairPort = 0
            Duo.grant(true); Duo.pairNote = ""
            say("已授权")
            runCatching { DuoAdb.settle(this) }.onFailure { Duo.note("授权后试连：" + why(it)) }
            if (HideBar.asking || Adb.asking) {
                say(if (HideBar.asking) HideBar.paired() else Adb.paired())
                Thread.sleep(3000)
                if (Duo.role != "host" || !Duo.awake) stopSelf()
            }
        }
    }

    // ---- 等对面 ----

    private fun listen() {
        val s = runCatching { Duo.bindPort(Duo.serverContext()) }.getOrElse { Duo.note("端口没开起来：" + why(it)); return }
        if (quit) { runCatching { s.close() }; return }
        server = s; Duo.port = s.localPort
        if (DuoFar.on) DuoFar.start()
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
        if (hi.optString("k").let { it == "who" || it == "pair" }) return Duo.welcome(c, hi) { ready }
        if (!Duo.tokenOk(hi.optString("t"))) return c.close()
        c.soTimeout = 0
        fun reply(o: JSONObject) { c.getOutputStream().apply { write((o.toString() + "\n").toByteArray()); flush() } }
        when (val k = hi.optString("k")) {
            // 一键更新（AmorUp.kt）：问现在是哪版、装到哪了；收安装包，收全了自己装
            "uq" -> { reply(AmorUp.tell(this)); c.close() }
            "u" -> {
                c.soTimeout = 15_000
                runCatching { AmorUp.receive(this, c, hi) { reply(it) } }.onFailure { e -> Duo.note("收安装包停了：" + raw(e)); if (e !is IOException) runCatching { reply(JSONObject().put("err", why(e))) } }
                c.close()
            }
            // 无线调试（AdbLink.kt）：替对面跑一句；对面挂的长连接，这台要办事时从它回来
            "ab" -> AdbLink.serve(this, c, hi)
            "back" -> { Adb.init(this); AdbLink.init(this); AdbLink.hold(c) }
            "bk" -> AdbLink.meet(hi.optString("id"), c)
            "auth" -> { reply(JSONObject().put("ok", ready)); c.close() }
            "end" -> { c.close(); session?.close("对面断开") }
            // 对面把服务器地址和密钥交过来（出门也能连）
            "far" -> { reply(JSONObject().put("ok", DuoFar.take(hi.getJSONObject("far")))); c.close() }
            "bye" -> { Duo.link(""); c.close() }
            "open" -> {
                val s = synchronized(gate) {
                    session?.also { it.resize(hi.optInt("w"), hi.optInt("h")) } ?: run {
                        val n = Session(hi.optInt("w"), hi.optInt("h"), hi.optInt("dpi"), hi.optBoolean("hevc") && DuoCodec.hevc(true, hi.optInt("w"), hi.optInt("h")))
                        session = n
                        try { n.start(); n } catch (e: Exception) {
                            Duo.note("没开起来：" + why(e))
                            runCatching { reply(JSONObject().put("err", why(e))) }
                            n.close("没开起来"); return c.close()
                        }
                    }
                }
                reply(JSONObject().put("sid", s.sid).put("pics", true))   // 图片也能走「f」，带进度、断了能续
                s.serve(c, hi.optInt("far"))
            }
            "p" -> {
                val s = session?.takeIf { it.sid == hi.optString("sid") } ?: return c.close()
                c.soTimeout = 15_000
                reply(runCatching { JSONObject().put("ok", s.take(c.getInputStream(), hi.optLong("len"), hi.optString("mime"))) }
                    .getOrElse { Duo.note("传图没成：" + raw(it)); JSONObject().put("err", why(it)) })
                c.close()
            }
            // 视频：先回收到哪儿了，从那儿接着传；"x" 是不传了
            "f" -> {
                val s = session?.takeIf { it.sid == hi.optString("sid") } ?: return c.close()
                c.soTimeout = 15_000
                runCatching { s.film(c, hi) { reply(it) } }.onFailure { e -> Duo.note("传视频停了：" + raw(e)); if (e !is IOException) runCatching { reply(JSONObject().put("err", why(e))) } }
                c.close()
            }
            "x" -> { session?.scrap(hi.optString("id")); c.close() }
            "v", "a", "c" -> session?.takeIf { it.sid == hi.optString("sid") }?.attach(k, c, hi.optInt("far")) ?: c.close()
            else -> c.close()
        }
    }

    /** 一场：从第一次连上到有人点「断开」。结束时 scrcpy-server 跟着退，它自己会把主屏亮度还原。 */
    private inner class Session(private var w: Int, private var h: Int, private val dpi: Int, private val hevc: Boolean) {
        val sid = java.lang.Long.toHexString(SecureRandom().nextLong())
        private val scid = SecureRandom().nextInt() and 0x7fffffff
        private var proc: DuoPipe? = null
        @Volatile private var gone = false   // 组件退了
        private var ctl: DuoPipe? = null
        private val relays = HashMap<String, Relay>()
        // 现在连着的对面，没有就是它离开了
        @Volatile private var cmd: Socket? = null
        @Volatile private var felt = System.nanoTime() - 60_000_000_000L   // 上次收到触摸
        @Volatile private var vd = -1
        // 虚拟屏落在哪个显示组：0 是主屏那组，-1 没读到
        @Volatile private var group = -1
        @Volatile private var lastErr = ""
        @Volatile private var closed = false
        private val gotVd = CountDownLatch(1)
        private val over = CountDownLatch(1)
        fun stay() = over.await()
        private val began = System.currentTimeMillis()
        private var blacks = 0
        private val dm = getSystemService(DISPLAY_SERVICE) as DisplayManager
        private val pm = getSystemService(POWER_SERVICE) as PowerManager
        // 兜里熄着屏：处理器不能睡。Wi-Fi 锁在息屏后多半不算数，见 warm
        private val cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "amor:duo").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        private val wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "amor:duo")

        fun start() {
            Duo.logStart()
            Duo.note("${Build.MODEL} 安卓 ${Build.VERSION.RELEASE}，虚拟屏 ${w}x$h/$dpi")
            require(w in 320..8192 && h in 320..8192 && dpi in 80..900) { "屏幕尺寸不对" }
            cpu.acquire(3600_000L); wifi.acquire()
            DuoSh.ensure(this@DuoHost)
            thread(name = "duo-hold") { hold() }
            // shell 读得到 App 的外部目录，拷到 /data/local/tmp 再跑（scrcpy 的规矩位置，别的 App 改不了）
            val src = File(getExternalFilesDir(null), "scrcpy-server")
            assets.open("duo/scrcpy-server").use { i -> src.outputStream().use { i.copyTo(it) } }
            val jar = "/data/local/tmp/amor-scrcpy-${"%08x".format(scid)}.jar"
            val cp = DuoSh.shell("cp '${src.path}' $jar && echo done")
            if (!cp.endsWith("done")) throw IOException("组件放不进去：" + cp.take(80))
            val p = DuoSh.open("shell:exec env CLASSPATH=$jar app_process / com.genymobile.scrcpy.Server ${Duo.SCRCPY} scid=${"%08x".format(scid)} log_level=info tunnel_forward=true " +
                "send_dummy_byte=false send_device_meta=false video_codec=${if (hevc) "h265" else "h264"} video_bit_rate=20000000 video_codec_options=frame-rate:int=120,operating-rate:int=120 max_fps=120 audio_codec=raw " +
                "new_display=${w}x$h/$dpi flex_display=true vd_name=Amor vd_system_decorations=false display_ime_policy=local keep_active=true clipboard_autosync=false")
            proc = p
            thread(name = "duo-log") { readLog(p) }
            // 连的次序就是组件那边认的次序：画面、声音、控制
            val v = tap(); val a = tap(); val c = tap()
            relays["v"] = Relay(v, true); relays["a"] = Relay(a, false); ctl = c
            // 控制通道回来的东西（剪贴板之类）这版不用，读掉
            thread(name = "duo-drain") { runCatching { val b = ByteArray(4096); while (c.input.read(b, 0, b.size) >= 0) Unit } }
            // 第一次要先登记虚拟设备，慢几秒
            if (!gotVd.await(20, TimeUnit.SECONDS) || vd < 0) throw IOException(lastErr.ifEmpty { "虚拟屏没开起来" })
            Duo.note(if (group > 0) "虚拟屏有自己的电源（第 $group 组）" else "虚拟屏和主屏共用电源（第 $group 组），主屏得一直醒着")
            home()
            Duo.live = true; DuoPower.reset(); DuoPower.mark(this@DuoHost)
            DuoDiag.session = { listOf(
                DuoDiag.Row("连接", if (cmd != null) "连着，已用 ${(System.currentTimeMillis() - began) / 60_000} 分钟" else "对面不在，这边挂着", cmd != null),
                DuoDiag.Row("虚拟屏", (if (group > 0) "自己的电源" else "和主屏共用电源") + "，现在${name(dm.getDisplay(vd)?.state)}，黑过 $blacks 次", blacks == 0),
                DuoDiag.Row("出帧节拍", hz.ifEmpty { "还没量" }, if (hz.contains("限在")) false else null)) }
            nm.notify(ID, status())
            thread(name = "duo-watch") { runCatching { watch() }.onFailure { if (!closed) Duo.note("看守停了：" + why(it)) } }
        }

        /**
         * 让 shell 一直拉着 Amor 的手（占着 DuoDoor 的一次调用不放），整场都算「正在被系统前台的人用」。
         * 只靠前台服务不够：桌面和最近任务是 Amor 自己的界面，点开别的应用的那一刻 Amor 从最前面退下来，
         * 正是系统收拾后台的时候，画面和命令又都从 Amor 这里过，被冻住就整个停下、断开。
         */
        private fun hold() {
            while (!closed) {
                runCatching { DuoSh.open("shell:content call --uri content://$packageName.duo --method hold").let { p -> try { val b = ByteArray(256); while (p.input.read(b, 0, b.size) >= 0) Unit } finally { p.close() } } }
                if (!closed) Thread.sleep(2000)
            }
        }

        /** 服务端要一会儿才把口子开出来，没开之前连会被拒，隔 100 毫秒再试。 */
        private fun tap(): DuoPipe {
            var last: Exception? = null
            repeat(80) {
                if (gone) throw IOException(lastErr.ifEmpty { "组件启动后就退了" })
                try { return DuoSh.open("localabstract:scrcpy_" + "%08x".format(scid)) } catch (e: java.net.ConnectException) { last = e; Thread.sleep(100) }
            }
            throw last ?: IOException("组件没有应答")
        }

        /** 给组件的控制口发一条。对面的触摸和这边自己要做的共用一个口，整条整条地写。 */
        fun control(vararg b: Byte) { val c = ctl ?: return; runCatching { synchronized(c) { c.output.write(b); c.output.flush() } } }

        // 画质：插线管够，无线留余地；网跟不上就先降，一分钟没再堵再升回去
        @Volatile private var away = false   // 对面从外网连着
        private var rate = 20; @Volatile private var top = 20; @Volatile private var jam = 0L
        private fun speed(v: Int) { if (v != rate) { rate = v; control(120, v.toByte()) } }
        /** 对面换了屏（折叠屏展开、合上）：虚拟屏跟着改大小，应用不关，像在折叠屏上那样自己重排。 */
        fun resize(nw: Int, nh: Int) {
            if (nw !in 320..8192 || nh !in 320..8192 || nw == w && nh == h) return
            w = nw; h = nh; Duo.note("对面换了屏，虚拟屏改成 ${w}x$h")
            control(21, (w shr 8).toByte(), w.toByte(), (h shr 8).toByte(), h.toByte())
        }
        private fun choke() { val t = System.currentTimeMillis(); if (t - jam > 2000) { jam = t; speed((rate / 2).coerceAtLeast(if (away) 1 else 6)); Duo.note("网跟不上，画质降到 $rate 兆") } }
        private fun ease() { if (rate < top && System.currentTimeMillis() - jam > 60_000) speed(top) }

        /**
         * 画面或声音：一直从组件那边读。对面在就整包转给它，不在就丢掉，不让组件堵住。
         * 新来的先补上格式和尺寸，画面再等下一个完整帧。
         */
        private inner class Relay(p: DuoPipe, private val video: Boolean) {
            private val i = DataInputStream(p.input.buffered(256 * 1024))
            private var id: ByteArray? = null
            private var size: ByteArray? = null
            private var csd: ByteArray? = null
            private var out: Sink? = null
            private var skip = true
            private var on = true
            private var asked = 0L
            private var still = 0   // 声音连着多少包是空的

            init { thread(name = if (video) "duo-v" else "duo-a") { Duo.rush(); runCatching { read() } } }

            private fun read() {
                val n = ByteArray(4); i.readFully(n)
                synchronized(this) { id = n; out?.put(n) }
                val head = ByteArray(12)
                while (true) {
                    i.readFully(head)
                    val flags = head[0].toInt()
                    if (video && flags < 0) { val m = head.copyOf(); synchronized(this) { size = m; out?.put(m) }; continue }
                    val len = ByteBuffer.wrap(head).getInt(8)
                    if (len !in 0..16_000_000) throw IOException("组件的数据不对")
                    val b = head.copyOf(12 + len); i.readFully(b, 12, len)
                    synchronized(this) {
                        if (flags and 0x40 != 0) { csd = b; out?.put(b); return@synchronized }
                        val o = out?.takeIf { on } ?: return@synchronized
                        // 好几秒没声了就不发，两台都省电；一有声接着发。先多发一会儿，让对面有数停下播放器
                        if (!video) { still = if ((12 until b.size).any { b[it].toInt() != 0 }) 0 else still + 1; if (still > 300) return@synchronized }
                        if (skip && flags and 0x20 == 0) return@synchronized
                        skip = false
                        // 网跟不上：攒着的全扔，从新的完整帧接着来，不让画面越拖越晚
                        val p = if (!video && slim) DuoPcm.pack(b, 12).let { z -> head.copyOf(12 + z.size).also { ByteBuffer.wrap(it).putInt(8, z.size); z.copyInto(it, 12) } } else b
                        if (!o.put(p)) { o.clear(); if (video) { prime(); choke(); ask() } }
                    }
                }
            }

            private fun prime() { size?.let { out?.put(it) }; csd?.let { out?.put(it) }; skip = video }
            private fun ask() { val t = System.currentTimeMillis(); if (t - asked > 800) { asked = t; control(17) } }

            private var slim = false   // 走外网，声音压过再发
            fun join(c: Socket, far: Int) {
                // 外网那条路也是从本机的口进来的，不能当成数据线。系统替它攒的要少，不然网一慢画面越拖越晚
                if (far > 0) runCatching { c.sendBufferSize = 64 * 1024 }
                if (video) { away = far > 0; top = if (away) far.coerceIn(1, 20) else if (c.inetAddress.isLoopbackAddress) 40 else 20; speed(top) }
                // 旁边连着时也别让系统替它攒：没发出去的超过 64 KB 就先等着，画面晚了在 Sink 里看得见
                if (video && far == 0) lean(c)
                val s = Sink(c, if (video) 40 else 60, if (video && far == 0) 250 else 0)
                val old = synchronized(this) { val o = out; out = s; slim = far > 0; on = true; id?.let { s.put(it) }; prime(); o }
                old?.end()
                if (video) control(17)
                s.run()
                synchronized(this) { if (out === s) out = null }
            }

            fun show(v: Boolean) { synchronized(this) { on = v; if (v) prime() }; if (v && video) control(17) }
            fun drop() { synchronized(this) { val o = out; out = null; o }?.end() }
        }

        /** TCP_NOTSENT_LOWAT：系统手里还没发出去的不超过 64 KB，多的留在我们自己的队里。设不上就照旧。 */
        private fun lean(c: Socket) { runCatching { android.os.ParcelFileDescriptor.fromSocket(c).use { android.system.Os.setsockoptInt(it.fileDescriptor, android.system.OsConstants.IPPROTO_TCP, 25, 64 * 1024) } }.onFailure { Duo.note("发送队列没收短：" + raw(it)) } }

        /** 往对面发的队：读组件的线程只管往里放，写网络在自己的线程。 */
        private inner class Sink(private val c: Socket, max: Int, private val stale: Int) {
            private val q = LinkedBlockingQueue<ByteArray>(max)
            @Volatile private var done = false
            @Volatile private var gone = System.nanoTime()   // 上一包发出去、或者队空着的时候
            /** 塞不下，或者排着队已经 [stale] 毫秒一包都没发出去：不收了，让外面清掉重来。0 是不看时间。 */
            fun put(b: ByteArray): Boolean {
                if (q.isEmpty()) gone = System.nanoTime()
                else if (stale > 0 && System.nanoTime() - gone > stale * 1_000_000L) { gone = System.nanoTime(); return false }
                return q.offer(b)
            }
            fun clear() = q.clear()
            fun run() {
                Duo.rush()
                runCatching { val o = c.getOutputStream(); while (!done) { val b = q.poll(1, TimeUnit.SECONDS) ?: continue; o.write(b); gone = System.nanoTime(); if (q.isEmpty()) o.flush() } }
                runCatching { c.close() }
            }
            fun end() { done = true; thread(name = "duo-bye") { runCatching { c.close() } } }
        }

        private fun readLog(p: DuoPipe) {
            val b = ByteArray(4096); var rest = ""; val tail = ArrayDeque<String>()
            runCatching {
                while (true) {
                    val n = p.input.read(b, 0, b.size); if (n < 0) break
                    val parts = (rest + String(b, 0, n, Charsets.UTF_8)).split('\n'); rest = parts.last()
                    for (raw in parts.dropLast(1)) {
                        val s = raw.trim().removePrefix("[server] ")
                        if (s.isEmpty() || s.startsWith("at ")) continue
                        tail.addLast(s.take(90)); if (tail.size > 3) tail.removeFirst()
                        if (s.startsWith("ERROR")) lastErr = s.removePrefix("ERROR: ").take(120)
                        Regex("""Display group: (-?\d+)""").find(s)?.let { group = it.groupValues[1].toInt() }
                        Regex("""New display: .*\(id=(\d+)\)""").find(s)?.let { vd = it.groupValues[1].toInt(); gotVd.countDown() }
                        if (s.startsWith("ERROR") || s.startsWith("WARN") || s.contains("isplay") || s.startsWith("INFO: Retrying")) Duo.note("组件：" + s.take(160))
                    }
                }
            }
            gone = true; gotVd.countDown()
            if (!closed) { Duo.note("组件退出了，最后说的是：" + tail.joinToString(" / ")); close("组件退出") }
        }

        /** 回到桌面：Amor 自己画的应用列表（系统在虚拟屏上给不给桌面说不准）。[recents] 是在桌面上摊开最近任务。 */
        fun home(recents: Boolean = false) {
            val r = DuoSh.shell("am start --display $vd -n $packageName/${DuoDesk::class.java.name}" + if (recents) " --ez recents true" else "")
            if (r.contains("Error") || r.contains("Exception")) Duo.note("桌面没打开：" + r.takeLast(160))
        }

        /** 开着的应用叫什么。 */
        fun names(): List<String> = tasks().map { t -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(t.pkg, 0)).toString() }.getOrDefault(t.pkg) }

        private fun recents() {
            DuoDesk.tasks = tasks()
            DuoDesk.onKill = { id -> thread(name = "duo-kill") { runCatching { DuoSh.shell("am stack remove $id") }.onSuccess { if (it.isNotEmpty()) Duo.note("没关掉：" + it.take(120)) } } }
            home(true)
        }

        /** 这块屏上开着的应用，最近用的在前。 */
        private fun tasks(): List<DuoDesk.Task> {
            val list = ArrayList<DuoDesk.Task>(); var root = -1; var here = false
            for (l in DuoSh.shell("am stack list").lines()) {
                Regex("""^\s*(?:RootTask|Stack) id=(\d+).*displayId=(\d+)""").find(l)?.let { root = it.groupValues[1].toInt(); here = it.groupValues[2].toInt() == vd }
                val t = Regex("""taskId=(\d+): ([\w.]+)/""").find(l) ?: continue
                if (here && t.groupValues[2] != packageName && list.none { it.pkg == t.groupValues[2] }) list += DuoDesk.Task(root, t.groupValues[2])
            }
            return list
        }

        /**
         * 收一张图：先存进相册，再放进剪贴板，往正开着的应用里按一下「粘贴」。
         * 输入框没点开、或者那个应用不收图，粘贴就没有反应，从相册选就是。
         */
        fun take(i: java.io.InputStream, len: Long, type: String): Boolean {
            require(len in 1..80_000_000 && type.startsWith("image/")) { "这张图传不了" }
            val r = contentResolver
            val v = android.content.ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "Amor_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", java.util.Locale.US).format(java.util.Date()))
                put(MediaStore.Images.Media.MIME_TYPE, type); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/双机互联"); put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val u = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: throw IOException("相册存不进去")
            try {
                (r.openOutputStream(u) ?: throw IOException("相册存不进去")).use { o ->
                    val b = ByteArray(64 * 1024); var left = len
                    while (left > 0) { val n = i.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) throw IOException("传到一半断了"); o.write(b, 0, n); left -= n }
                }
                r.update(u, android.content.ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) { runCatching { r.delete(u, null, null) }; throw e }
            return paste(u, "图片")
        }

        /** 已经在相册里了，粘贴成不成都不算失败。 */
        private fun paste(u: android.net.Uri, name: String) = runCatching {
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newUri(contentResolver, name, u))
            Thread.sleep(150)
            press(279)   // KEYCODE_PASTE
        }.onFailure { Duo.note("${name}存好了，没粘贴：" + raw(it)) }.isSuccess

        /** 收到一半的视频。断了留着，同一个再来就接着写。 */
        private inner class Part(val u: android.net.Uri, val len: Long) { var at = 0L; @Volatile var c: Socket? = null; @Volatile var dead = false }
        private val parts = java.util.concurrent.ConcurrentHashMap<String, Part>()

        fun film(c: Socket, hi: JSONObject, reply: (JSONObject) -> Unit) {
            val id = hi.optString("id"); val len = hi.optLong("len"); val type = hi.optString("mime")
            require(id.length in 8..40 && len > 0 && (type.startsWith("video/") || type.startsWith("image/"))) { "这个传不了" }
            val r = contentResolver; val still = type.startsWith("image/")
            val p = synchronized(parts) { parts[id] ?: run {
                check(android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes > len + 200_000_000) { "三星空间不够了" }
                val u = r.insert(if (still) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI, android.content.ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "Amor_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", java.util.Locale.US).format(java.util.Date()))
                    put(MediaStore.Video.Media.MIME_TYPE, type); put(MediaStore.Video.Media.RELATIVE_PATH, if (still) "Pictures/双机互联" else "Movies/双机互联"); put(MediaStore.Video.Media.IS_PENDING, 1)
                }) ?: error("相册存不进去")
                Part(u, len).also { parts[id] = it }
            } }
            // 上一条断得不干净的先关掉，等它放手
            p.c?.let { o -> runCatching { o.close() } }
            synchronized(p) {
                if (p.dead) return
                p.c = c; reply(JSONObject().put("at", p.at))
                (r.openFileDescriptor(p.u, "rw") ?: error("相册存不进去")).use { f ->
                    java.io.FileOutputStream(f.fileDescriptor).use { o ->
                        o.channel.position(p.at)
                        val i = c.getInputStream(); val b = ByteArray(64 * 1024)
                        while (p.at < p.len) { val n = i.read(b, 0, minOf(p.len - p.at, b.size.toLong()).toInt()); if (n < 0) throw IOException("传到一半断了"); o.write(b, 0, n); p.at += n }
                    }
                }
                r.update(p.u, android.content.ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                parts.remove(id)
            }
            reply(JSONObject().put("ok", paste(p.u, if (still) "图片" else "视频")))
        }

        /** 不传了：收到一半的删掉。 */
        fun scrap(id: String) { val p = parts.remove(id) ?: return; p.dead = true; runCatching { p.c?.close() }; synchronized(p) { runCatching { contentResolver.delete(p.u, null, null) } } }

        private fun press(key: Int) { for (a in 0..1) control(*ByteBuffer.allocate(14).put(0).put(a.toByte()).putInt(key).putInt(0).putInt(0).array()) }

        fun attach(k: String, c: Socket, far: Int) {
            if (k != "c") { (relays[k] ?: return c.close()).join(c, far); return }
            Duo.rush()
            runCatching { val i = c.getInputStream(); val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; felt = System.nanoTime(); control(*b.copyOf(n)) } }
            runCatching { c.close() }
        }

        /** 命令通道。断了只是对面离开，这一场接着挂；说 end 才结束。 */
        fun serve(c: Socket, far: Int) {
            val old = cmd; cmd = c
            if (old != null) thread(name = "duo-old") { runCatching { old.close() } } else Duo.note("${Duo.peer} 连上了" + if (far > 0) "，从外网" else "")
            // 兜里那台要黑着：连上就把主屏面板关掉
            thread(name = "duo-dark") { Thread.sleep(700); if (cmd === c && !closed) control(10, 0) }
            eyes = true
            thread(name = "duo-hz") { runCatching { quick(true); Thread.sleep(1500); beat() } }
            c.soTimeout = 40_000
            if (far > 0 || !c.inetAddress.isLoopbackAddress) thread(name = "duo-warm") { warm(c) }
            var spots = ""; var n = 0
            runCatching {
                while (true) when (val s = Duo.line(c.getInputStream()) ?: break) {
                    "ping" -> { tell(c, "pong"); ease(); if (n % 10 == 0) thread(name = "duo-sam") { runCatching { tell(c, "sam " + self()) } }; if (n++ % 5 == 0) Duo.myIps().joinToString(",").let { if (it != spots) { spots = it; tell(c, "at $it") } } }
                    "diag" -> tell(c, "diag " + android.util.Base64.encodeToString(DuoDiag.pack(this@DuoHost).toByteArray(), android.util.Base64.NO_WRAP))
                    // 这两样要跑命令，慢的时候好几秒，不能挡着回话
                    "home" -> thread(name = "duo-home") { runCatching { home() } }
                    "recents" -> thread(name = "duo-recents") { runCatching { recents() } }
                    "apps" -> thread(name = "duo-names") { tell(c, "apps " + android.util.Base64.encodeToString(runCatching { names() }.getOrDefault(emptyList()).joinToString("\n").toByteArray(), android.util.Base64.NO_WRAP)) }
                    "undo" -> DuoDesk.away()
                    "hide" -> { relays["v"]?.show(false); eyes = false; thread(name = "duo-hz") { runCatching { rest(); quick(false) } } }
                    "show" -> { relays["v"]?.show(true); eyes = true; thread(name = "duo-hz") { runCatching { quick(true); beat() } } }
                    "slow" -> choke()
                    "clock" -> tell(c, "clock ${System.nanoTime() / 1000}")   // 对表：小米拿它换算这边每一帧是几点出的
                    "end" -> { close("对面断开"); return }
                    else -> if (s.startsWith("size ")) s.split(' ').mapNotNull { it.toIntOrNull() }.let { if (it.size == 2) resize(it[0], it[1]) }
                        else if (s.startsWith("bat ")) s.drop(4).toIntOrNull()?.let { n -> thread(name = "duo-power") { runCatching { DuoPower.balance(this@DuoHost, n) { cmd === c } } } }
                        else if (s.startsWith("note ")) { Duo.note(s.drop(5).take(220)); if (s.startsWith("note 流畅度")) thread(name = "duo-beat") { runCatching { beat() } } }   // 对面量的流畅度，记在这边方便看
                }
            }
            runCatching { c.close() }
            if (cmd === c) { cmd = null; relays.values.forEach { it.drop() }; if (!closed) Duo.note("${Duo.peer} 离开了，这边接着挂"); eyes = false; runCatching { rest(); quick(false) } }
        }

        /**
         * 走无线时，手刚动过的几秒里一直有小包出去，不让 Wi-Fi 打盹：三星息屏后系统不认 Wi-Fi 锁（安卓 14 起只给亮屏的前台应用），
         * 打着盹时一下点按要等下一个信标，一百毫秒往上。没人动就停，不多费电。
         */
        private fun warm(c: Socket) {
            while (!closed && cmd === c) { if (System.nanoTime() - felt < 5_000_000_000L) { tell(c, "."); Thread.sleep(50) } else Thread.sleep(200) }
        }

        private fun tell(c: Socket, s: String) { runCatching { synchronized(c) { c.getOutputStream().apply { write((s + "\n").toByteArray()); flush() } } } }

        private fun name(s: Int?) = when (s) { null -> "看不到"; Display.STATE_OFF -> "灭"; Display.STATE_ON -> "亮"; Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> "息屏显示"; else -> "$s" }

        // ---- 刷新率 ----

        /** 三星这会儿按多少赫兹叫应用出帧，诊断用。 */
        @Volatile private var hz = ""

        /** 对面看着的时候，不让三星把刷新率往下降：主屏是黑的，只是出帧的节拍快。原来的值记着，不看了就还回去。 */
        @Synchronized private fun quick(v: Boolean) {
            if (v == Duo.get("hz").isNotEmpty()) return
            if (v) {
                val top = dm.getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes?.maxOfOrNull { it.refreshRate } ?: return
                if (top < 90f) return
                Duo.put("hz", DuoSh.shell("settings get system min_refresh_rate").trim().ifEmpty { "null" })
                DuoSh.shell("settings put system min_refresh_rate $top")
            } else calm()
        }

        /**
         * 系统实际给的节拍。安卓在主屏关掉以后可能改用固定的 60 赫兹假节拍（SurfaceFlinger 的 synthetic），
         * 那样应用再快也只有 60 帧，是系统的上限，和传输、画质没关系。
         * 碰上了就让组件建一块 16×16 的空屏把真节拍叫回来（duo-server/Beat.java），再量一次，前后都记下。没叫回来就拆掉，这一场不再试。
         */
        @Synchronized private fun beat() {
            if (!eyes || closed) return
            if (!pulse()) return
            // 解开过又被限住（主屏自己睡下去那一下会这样）：再报一次
            if (up) { control(121, step); return }
            if (lifted) return
            lifted = true
            Duo.note("三星的屏：" + DuoSh.shell("dumpsys SurfaceFlinger --displays | grep -oE '(powerMode|optimizationPolicy)=[^ ]+'").lines().joinToString(" ").take(160))
            for (n in 1..2) {
                // 第二招只在主屏真睡着、虚拟屏有自己的电源时用：醒着换档会把画面亮出来
                if (n == 2 && (Duo.get("full") != "1" || group <= 0 || pm.isInteractive)) break
                step = n.toByte(); control(121, step); up = true; Thread.sleep(1200)
                if (!pulse()) { hz += "，原来只有 60，第 $n 招解开的"; Duo.note("节拍叫回来了：$hz"); return }
                Duo.note("第 $n 招没把节拍叫回来")
            }
            control(121, 0); up = false; hz += "，没解开" + if (Duo.get("full") != "1") "，可以在三星的双机互联页打开「熄屏跑满帧」再试" else ""
        }
        @Volatile private var eyes = false   // 对面正看着画面
        private var lifted = false   // 这次看着的时候试过了
        @Volatile private var up = false   // 空屏这会儿在
        private var step: Byte = 0   // 用到第几招
        @Synchronized private fun rest() { if (!eyes && lifted) { control(121, 0); lifted = false; up = false } }

        /** 开关动了：先都还回去，正看着就从头再试一遍。 */
        fun again() { thread(name = "duo-beat") { runCatching { synchronized(this@Session) { if (up) control(121, 0); up = false; lifted = false; hz = "" }; Thread.sleep(700); beat() } } }

        /** 量一次节拍，回来的是有没有被限住。 */
        private fun pulse(): Boolean {
            val fake = Regex("app: state=.*(?:\\n.*)?").findAll(DuoSh.shell("dumpsys SurfaceFlinger --events | grep -A1 'state='")).any { it.value.contains("synthetic") }
            val r = Regex("renderRate=([\\d.]+)").findAll(DuoSh.shell("dumpsys SurfaceFlinger --scheduler | grep renderRate")).map { it.groupValues[1].toFloat().roundToInt() }.toSet()
            val s = if (fake) "主屏关着，系统限在 60 赫兹" else if (r.isEmpty()) "没读到" else r.joinToString("、") + " 赫兹"
            if (!hz.startsWith(s)) { hz = s; Duo.note("三星出帧节拍：$s") }
            return fake
        }

        /** 这台的电量、上网用的那张卡是几G、几格：小米全屏时画在右上角。没插卡或读不到的写 -。 */
        private fun self(): String {
            val sub = android.telephony.SubscriptionManager.getDefaultDataSubscriptionId(); val slot = android.telephony.SubscriptionManager.getSlotIndex(sub)
            val none = "${battery()} - -1"
            if (slot < 0) return none
            val bars = runCatching { (getSystemService(TELEPHONY_SERVICE) as android.telephony.TelephonyManager).createForSubscriptionId(sub).signalStrength?.level }.getOrNull() ?: return none
            // 几G要电话权限才读得到，shell 看得见。每张卡一段，认准上网的那张
            val t = DuoSh.shell("dumpsys telephony.registry | grep -E 'Phone Id=|mTelephonyDisplayInfo='").substringAfter("Phone Id=$slot", "").substringBefore("Phone Id=")
            val net = Regex("network=(\\w+)").find(t)?.groupValues?.get(1).orEmpty(); val over = Regex("overrideNetwork=(\\w+)").find(t)?.groupValues?.get(1).orEmpty()
            val g = when { net == "NR" || over.startsWith("NR") -> "5G"; net.startsWith("LTE") || net == "IWLAN" -> "4G"; net in setOf("UMTS", "HSDPA", "HSUPA", "HSPA", "HSPAP", "TD_SCDMA") || net.startsWith("EVDO") -> "3G"; net in setOf("GPRS", "EDGE", "GSM", "CDMA") -> "2G"; else -> "-" }
            return "${battery()} $g $bars"
        }

        /** 叫醒系统、熄屏时间调到最长，再把主屏面板关掉：看着是黑的，系统其实醒着。 */
        private fun stayUp() {
            if (Duo.get("timeout").isEmpty()) {
                val old = DuoSh.shell("settings get system screen_off_timeout").toLongOrNull()
                if (old != null) { Duo.put("timeout", old.toString()); DuoSh.shell("settings put system screen_off_timeout 2147483647") }
            }
            DuoSh.shell("input keyevent 224")
            Thread.sleep(500)
            control(10, 0)
        }

        /**
         * 每秒看一眼两块屏。主屏自己睡（到点、误按电源键）不要紧，只要虚拟屏还亮着就不动它，和 DeX 一样；
         * 虚拟屏跟着灭了才救：叫醒、再把主屏面板关掉，并把系统的熄屏时间调到最长，免得半分钟后又来一遍。
         */
        private fun watch() {
            // 电源没分开：主屏一睡虚拟屏就跟着黑，只能让系统醒着、把主屏面板关掉
            if (group <= 0) runCatching { stayUp() }
            var was = ""; var fixed = 0L; var tick = 0; var beat = android.os.SystemClock.elapsedRealtime()
            while (!closed) {
                val gap = android.os.SystemClock.elapsedRealtime() - beat; beat += gap
                if (gap > 6000) Duo.note("Amor 停了 ${gap / 1000} 秒没动，像是被系统冻住了")
                val v = dm.getDisplay(vd)?.state; val m = dm.getDisplay(Display.DEFAULT_DISPLAY)?.state; val awake = pm.isInteractive
                val now = "主屏${name(m)}，系统${if (awake) "醒着" else "睡了"}，虚拟屏${name(v)}"
                if (now != was) { Duo.note(now); was = now }
                val dark = v == Display.STATE_OFF || v == Display.STATE_DOZE || v == Display.STATE_DOZE_SUSPEND || (v == null && !awake)
                if (dark && System.currentTimeMillis() - fixed > 4000) {
                    blacks += 1; fixed = System.currentTimeMillis()
                    Duo.note("虚拟屏黑了，第 $blacks 次，正在叫醒")
                    runCatching { stayUp() }.onFailure { Duo.note("没叫醒：" + why(it)) }
                }
                if (tick % 10 == 0) DuoPower.taste(this@DuoHost, if (!eyes) null else if (up) "空屏在" else "空屏不在")
                if (tick % 1200 == 0) cpu.acquire(3600_000L)
                if (++tick % 300 == 0) Duo.note("已用 ${tick / 60} 分钟，$now，电量 ${battery()}%")
                Thread.sleep(1000)
            }
        }

        private fun battery() = (getSystemService(BATTERY_SERVICE) as android.os.BatteryManager).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)

        fun close(reason: String, tellEnd: Boolean = false) {
            synchronized(this) { if (closed) return; closed = true }
            over.countDown()
            Duo.note("结束：$reason，共 ${(System.currentTimeMillis() - began) / 60_000} 分钟，黑过 $blacks 次")
            if (session === this) { session = null; DuoDiag.session = null; Duo.live = false; if (!quit) nm.notify(ID, status()) }
            // 断开按钮在主线程上点，连接的事放后台做
            thread(name = "duo-end") {
                cmd?.let { c -> if (tellEnd) tell(c, "end"); runCatching { c.close() } }
                relays.values.forEach { it.drop() }
                control(121, 0)
                runCatching { ctl?.close() }
                parts.keys.toList().forEach { scrap(it) }
                Thread.sleep(300)
                runCatching { proc?.close() }
                runCatching { Duo.get("timeout").takeIf { it.isNotEmpty() }?.let { DuoSh.shell("settings put system screen_off_timeout $it"); Duo.put("timeout", "") } }
                runCatching { quick(false) }
                runCatching { if (cpu.isHeld) cpu.release() }
                runCatching { if (wifi.isHeld) wifi.release() }
            }
        }
    }

    companion object {
        private const val CH = "duo"
        /** 把刷新率设置还成原来的。中途被杀掉的，下次起来时还。 */
        fun calm() {
            val old = Duo.get("hz").ifEmpty { return }
            DuoSh.shell(if (old == "null") "settings delete system min_refresh_rate" else "settings put system min_refresh_rate $old"); Duo.put("hz", "")
        }
        private const val CH_CODE = "duo-code"
        private const val ID = 4310
        private const val ID_CODE = 4311
        // 和 duo-server/VirtualDevice.java 里的 MAC 一样
        private const val VD_MAC = "02:61:6d:6f:72:01"
        // 服务可能在人填码时被重建，端口放在进程里
        @Volatile private var pairHost = "127.0.0.1"
        @Volatile private var pairPort = 0
        /** 系统广播过配对端口了。 */
        val heard: Boolean get() = pairPort > 0

        /** 这一场没结束就不返回，给 [DuoDoor] 用。没有在用就马上返回。 */
        fun stay() { me?.session?.stay() }

        /** 给人看的原因。系统给的英文换成中文，原文留在记录里（[raw]）。 */
        fun why(e: Throwable?): String {
            val all = generateSequence(e) { it.cause }.take(6).toList(); val s = raw(e)
            return when {
                s.any { it in '一'..'鿿' } -> s
                Duo.refused(e) -> "这台手机的系统拦住了 Amor，没让它连旁边的手机"
                all.any { it is java.net.SocketTimeoutException } -> "另一台没有回应"
                all.any { it is javax.net.ssl.SSLException && it.message.orEmpty().contains("ert") } -> "配对对不上，解除配对再连一次"
                all.any { it is java.net.ConnectException || it is java.net.NoRouteToHostException || it is java.net.UnknownHostException } -> "找不到另一台，看看它的双机互联开没开，线插没插"
                all.any { it is IOException } -> "连接断了"
                else -> "出错了：$s"
            }
        }
        // 系统的报错里带两头的地址：诊断说好不收地址，留着还会把后面的错误码挤掉
        private val ADDR = Regex(" (to|from) [^ ]*/[^ ]* \\(port \\d+\\)")
        fun raw(e: Throwable?): String = generateSequence(e) { it.cause }.mapNotNull { it.message?.takeIf { m -> m.isNotBlank() } }.firstOrNull()?.replace(ADDR, "")?.take(120) ?: e?.javaClass?.simpleName ?: "不知道"

        fun read(ctx: Context, code: String, host: String?, port: Int) { runCatching { ctx.startForegroundService(Intent(ctx, DuoHost::class.java).setAction("code").putExtra("read", code).putExtra("host", host).putExtra("port", port)) } }
        fun go(ctx: Context, action: String? = null) { runCatching { ctx.startForegroundService(Intent(ctx, DuoHost::class.java).setAction(action)) } }
        /** 解除配对：停掉，忘掉另一台，顺手删掉登记过的虚拟设备。 */
        fun forget(ctx: Context) {
            stop(ctx); Duo.forget()
            thread(name = "duo-forget") { runCatching { DuoSh.ensure(ctx.applicationContext); DuoSh.shell("cmd companiondevice disassociate 0 com.android.shell $VD_MAC") }; DuoGate.quit() }
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, DuoHost::class.java)) }
        fun on(ctx: Context) { Duo.wake(true); go(ctx) }
        /** 总开关关掉：服务、通知、锁都停，开着的应用一起关。授权和配对留着。 */
        fun off(ctx: Context) { Duo.wake(false); stop(ctx) }
        @Volatile private var me: DuoHost? = null
        /** 「熄屏跑满帧」：小空屏不灵时，让三星主屏停在息屏显示那一档。默认关，多耗电、兜里会不会误触由他定。 */
        fun full(v: Boolean) { Duo.put("full", if (v) "1" else ""); me?.session?.again() }
        /** 开虚拟屏要的授权在不在：常驻小进程连着，或者授权过无线调试。 */
        val ready: Boolean get() = DuoGate.ready || Duo.granted
        /** 三星上现在开着哪些应用的名字。要跑命令，别在主线程上叫。 */
        fun apps(): List<String> = runCatching { me?.session?.names() }.getOrNull().orEmpty()
        /** App 打开时：总开关开着才把服务带起来，关着什么都不启动。 */
        fun sync(ctx: Context) {
            Duo.init(ctx)
            if (Duo.role == "host") { if (Duo.peer.isNotEmpty()) { if (Duo.awake) go(ctx) else runCatching { DuoGate.start() } } }   // 口子留着，授权进程连上就不用反复来找
            else if (Duo.role == "screen" && Duo.hold) DuoStay.go(ctx)
        }
    }
}
