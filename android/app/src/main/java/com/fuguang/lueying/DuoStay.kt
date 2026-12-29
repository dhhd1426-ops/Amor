package com.fuguang.lueying

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 拿手上这台的连接，像音乐软件那样一直挂在后台：切去别的应用、锁屏都不断，断网了自己接着连，点「断开」才停。
 * 画面在 [DuoView]，它不在前台时这里只留声音，画面让主机先别发。协议照 scrcpy 5.1 的 Streamer（视频、声音）。
 *
 * 声音和别的应用讲礼貌：对面真出声了才去要音频焦点；被抖音之类拿走就静音，它停了再接着响。
 */
class DuoStay : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val nm by lazy { getSystemService(NOTIFICATION_SERVICE) as NotificationManager }
    private val am by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private var link: Link? = null
    private var tries = 0
    private var ever = false
    private var quit = false
    private var seen = false
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var net: ConnectivityManager.NetworkCallback? = null
    private val again = Runnable { if (link == null) connect() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        Duo.init(this)
        nm.createNotificationChannel(NotificationChannel(CH, "双机互联操控", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, card(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, card())
        }.isSuccess
        if (!ok || Duo.role != "screen" || Duo.get("code").isEmpty() || (i == null && !Duo.hold)) { stopSelf(); return START_NOT_STICKY }
        when (i?.action) {
            "end" -> { end(); return START_NOT_STICKY }
            "mute" -> if (me === this) { mute(); return START_STICKY }
        }
        if (me !== this) begin()
        if (link == null) { tries = 0; main.removeCallbacks(again); connect() }
        return START_STICKY
    }

    private fun begin() {
        me = this; Duo.keep(true); DuoUsb.start(this); DuoPower.mark(this); ever = Duo.get("sid").isNotEmpty()
        cpu = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "amor:duo-stay").apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "amor:duo-stay").apply { setReferenceCounted(false); acquire() }
        renew()
        // 网一回来马上重连，不等下一次定时
        net = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { main.post { if (!quit && link == null) { tries = 1; main.removeCallbacks(again); main.postDelayed(again, 500) } } }
            // Wi-Fi 一断（出门了）马上换外网，不等十秒没动静。盯的是 Wi-Fi 本身：连着没流量的热点时，默认网络一直是流量，那个不算
            override fun onLost(n: Network) { main.post { if (!quit && DuoFar.set && phase == "on" && !wired && !DuoFar.via) swap() } }
        }
        // 只盯 Wi-Fi，不要求能上网：三星开的热点没流量时，系统不把它当默认网络，但照样能连
        runCatching { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), net!!) }
        // 只有流量时也要能重连；换到 Wi-Fi 就看看三星是不是在旁边
        near = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { main.post { if (!quit && link == null) { main.removeCallbacks(again); main.postDelayed(again, 500) }; main.removeCallbacks(home); main.postDelayed(home, 1500) } }
        }
        runCatching { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).registerDefaultNetworkCallback(near!!) }
        am.registerAudioPlaybackCallback(others, main)
    }

    private var near: ConnectivityManager.NetworkCallback? = null
    private var seeking = false
    /** 走着外网时，隔一会儿看看三星回没回到旁边，在就换回来，不白走流量。 */
    private val home: Runnable = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            if (quit || !DuoFar.via) return
            main.postDelayed(this, 60_000)
            if (seeking || phase != "on") return
            val h = Duo.parse(Duo.get("code")) ?: return
            seeking = true
            thread(name = "duo-seek") {
                val ok = runCatching { Duo.near(h, JSONObject().put("k", "auth")).close() }.isSuccess
                main.post { seeking = false; if (ok && !quit && DuoFar.via && phase == "on") swap() }
            }
        }
    }

    private fun renew() { cpu?.acquire(3600_000L); main.postDelayed({ if (!quit) renew() }, 1800_000L) }

    override fun onDestroy() {
        quit = true; main.removeCallbacksAndMessages(null)
        link?.close(); link = null
        if (me === this) {
            me = null; phase = ""
            runCatching { net?.let { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) } }
            runCatching { near?.let { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) } }
            DuoFar.via = false; thread(name = "duo-far") { DuoFar.stop() }
            runCatching { am.unregisterAudioPlaybackCallback(others) }
            am.abandonAudioFocusRequest(focus)
            runCatching { cpu?.release() }; runCatching { wifi?.release() }
            if (!Duo.hold) DuoUsb.stop()
        }
        super.onDestroy()
    }

    // ---- 通知 ----

    private fun pi(action: String) = PendingIntent.getService(this, action.hashCode(), Intent(this, DuoStay::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun act(name: String, action: String) = Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notify), name, pi(action)).build()

    private fun card(): Notification = Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_notify)
        .setContentTitle(Duo.peer.ifEmpty { "双机互联" })
        .apply { if (phase == "lost") setContentText("正在重连") }
        .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC).setCategory(Notification.CATEGORY_TRANSPORT)
        .setContentIntent(PendingIntent.getActivity(this, ID, Intent(this, DuoView::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        .addAction(act(if (quiet) "打开声音" else "静音", "mute")).addAction(act("关闭", "end"))
        .build()

    private fun tell(p: String = phase, w: String = why) {
        phase = p; why = w
        if (!quit) runCatching { nm.notify(ID, card()) }
        face?.sync()
    }

    // ---- 连接 ----

    private fun connect() {
        if (quit) return
        val host = Duo.parse(Duo.get("code")) ?: return end()
        if (phase != "lost") tell("go", "")
        val l = Link(host)
        link = l
        l.start()
    }

    /** 断了：连成过就一直试，越隔越久；一次都没连成过，试几次就停下来说原因。 */
    private fun lost(l: Link, w: String) = main.post {
        if (quit || link !== l) return@post
        link = null; l.close(); tries += 1; halt()
        DuoUsb.check()
        if (!ever && tries >= 4) { tell("fail", w); return@post }
        tell("lost", w)
        main.postDelayed(again, when (tries) { 1 -> 400L; 2 -> 2000L; in 3..5 -> 4000L; in 6..12 -> 10_000L; else -> 30_000L })
    }

    private fun up() = main.post { wired = DuoUsb.port != 0; Duo.note("连上了，走" + way); tries = 0; ever = true; tell("on", "")
        main.removeCallbacks(home)
        if (DuoFar.via) main.postDelayed(home, 60_000)
        else if (DuoFar.set) thread(name = "duo-far") {
            // 在旁边：外网那条路收掉省电；三星还没配的补上
            DuoFar.stop()
            if (!DuoFar.given) runCatching { DuoFar.share() }.onFailure { Duo.note("三星还没配上出门也能连：" + DuoHost.raw(it)) }
        }
    }

    /** 断开：告诉主机这一场结束，它那边的应用也关掉。 */
    fun end() {
        if (quit) return
        quit = true; Duo.keep(false); Duo.put("sid", "")
        films.forEach { it.gone = true; it.close() }; films.clear(); halt()
        // 正断着网时说不上话：单独去说一声，免得那边一直挂着
        if (phase == "on") link?.say("end")
        else Duo.parse(Duo.get("code"))?.let { h -> thread(name = "duo-end") { runCatching { Duo.dial(h, JSONObject().put("k", "end")).close() } } }
        tell("", ""); face?.over()
        main.postDelayed({ stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }, 250)
    }

    fun retry() { if (link == null) { tries = 0; main.removeCallbacks(again); tell("go", ""); connect() } }

    /** 换路（插上了线）：断掉重连，主机那边是同一场，应用都还在。 */
    private fun swap() = main.post { val l = link ?: return@post retry(); link = null; l.close(); halt(); tries = 0; tell("lost", ""); connect() }

    fun see(v: Boolean) { seen = v; link?.say(if (v) "show" else "hide") }
    fun say(s: String) { link?.say(s) }
    private var fitted = ""
    /** 这台换了屏：让三星的虚拟屏跟着改成一样大。旧版三星不认这句，画面照旧居中。 */
    fun fit() {
        val s = Duo.get("size"); if (phase != "on" || s == fitted) return
        val (w, h) = s.split(',').takeIf { it.size == 3 } ?: return
        fitted = s; link?.say("size $w $h")
    }
    fun send(b: ByteArray) { link?.send(b) }

    // ---- 传视频 ----

    /** 一个要传的视频或一张图。文件一直开着：断了从三星收到的地方接着传，离开这一页也不影响。 */
    class Film(private val fd: android.os.ParcelFileDescriptor, val len: Long, val type: String, val face: android.graphics.Bitmap?) {
        val id = java.util.UUID.randomUUID().toString().replace("-", "")
        val file = java.io.FileInputStream(fd.fileDescriptor)
        @Volatile var sent = 0L
        @Volatile var gone = false
        fun close() { runCatching { file.close() }; runCatching { fd.close() } }
    }
    private val lane = Object()
    @Volatile private var pipe: Socket? = null
    @Volatile private var hauling = false
    private fun halt() { pipe?.let { p -> thread(name = "duo-halt") { runCatching { p.close() } } } }

    /** 排上队，一次传一个。 */
    fun haul(f: Film) {
        films += f; face?.film()
        synchronized(lane) { if (hauling) return; hauling = true }
        thread(name = "duo-film") {
            while (true) {
                val n = synchronized(lane) { films.firstOrNull().also { if (it == null) hauling = false } } ?: break
                val r = runCatching { push(n) }
                n.close(); films.remove(n)
                main.post { face?.film(); if (!n.gone && !quit) face?.carried(r) }
            }
        }
    }

    /** 不传了。三星那边收到一半的也删掉。 */
    fun drop(f: Film) {
        f.gone = true; if (films.firstOrNull() === f) halt() else { films.remove(f); f.close() }
        face?.film()
        val host = Duo.parse(Duo.get("code")) ?: return
        thread(name = "duo-drop") { runCatching { Duo.dial(host, JSONObject().put("k", "x").put("id", f.id)).close() } }
    }

    private fun push(f: Film): Boolean {
        var bad = 0; var last = -1L
        while (!f.gone && !quit) {
            if (phase != "on") { Thread.sleep(300); continue }
            try {
                val host = Duo.parse(Duo.get("code")) ?: throw IOException("还没连上另一台")
                Duo.dial(host, JSONObject().put("k", "f").put("sid", Duo.get("sid")).put("id", f.id).put("len", f.len).put("mime", f.type)).use { s ->
                    pipe = s; s.soTimeout = 20_000
                    val a = JSONObject(Duo.line(s.inputStream) ?: throw IOException("另一台没收到"))
                    if (a.has("err")) throw IllegalStateException(a.getString("err"))
                    var at = a.getLong("at"); f.file.channel.position(at); f.sent = at
                    // 小块送：同一根线上还走着手指和画面，别让它们排在大块后面
                    val b = ByteArray(32 * 1024); val o = s.outputStream; var told = 0L
                    while (at < f.len) {
                        if (f.gone) return false
                        val n = f.file.read(b, 0, minOf(f.len - at, b.size.toLong()).toInt()); if (n < 0) throw IllegalStateException("没读全")
                        o.write(b, 0, n); at += n; f.sent = at
                        val now = System.nanoTime(); if (now - told > 60_000_000) { told = now; main.post { face?.carry(f) } }
                    }
                    o.flush(); main.post { face?.carry(f) }
                    val r = JSONObject(Duo.line(s.inputStream) ?: throw IOException("另一台没收到"))
                    if (r.has("err")) throw IllegalStateException(r.getString("err"))
                    return r.optBoolean("ok")
                }
            } catch (e: IOException) {
                if (f.gone || quit) break
                // 有进展就不算数，原地连着断五次才放弃
                if (f.sent > last) { bad = 0; last = f.sent } else if (phase == "on" && ++bad >= 5) throw e
                Thread.sleep(800)
            } finally { pipe = null }
        }
        return false
    }

    // ---- 声音 ----

    @Volatile private var playing = false
    @Volatile private var held = false      // 焦点在手里
    @Volatile private var pushed = false    // 被别的应用挤下来了
    private var asking = false

    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(ATTR).setOnAudioFocusChangeListener({ c ->
            when (c) {
                AudioManager.AUDIOFOCUS_GAIN -> { held = true; pushed = false; refresh() }
                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { held = c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT; pushed = true; refresh() }
            }
        }, main).build()
    }

    // 焦点被长期拿走后系统不会还回来：看别的应用都不出声了，过一秒半自己接着响
    private val others = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(c: MutableList<AudioPlaybackConfiguration>) { main.removeCallbacks(calm); if (pushed && !held) main.postDelayed(calm, 1500) }
    }
    private val calm = Runnable {
        val n = am.activePlaybackConfigurations.count { it.audioAttributes.usage.let { u -> u == AudioAttributes.USAGE_MEDIA || u == AudioAttributes.USAGE_GAME || u == AudioAttributes.USAGE_UNKNOWN } }
        if (pushed && !held && n - (if (playing) 1 else 0) <= 0) { pushed = false; refresh() }
    }

    private fun refresh() { quiet = muted || pushed; tell() }

    fun mute() {
        // 现在没声：打开，并且把焦点要回来；现在有声：静音，焦点让出去
        if (quiet) { muted = false; pushed = false; held = false } else { muted = true; held = false; am.abandonAudioFocusRequest(focus) }
        refresh()
    }

    /** 对面刚出声：去要焦点。要不到（正在打电话之类）就先静着。 */
    private fun claim() {
        if (asking || held || quiet) return
        asking = true
        main.post {
            asking = false
            if (quit || held || quiet) return@post
            held = am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (!held) { pushed = true; refresh() }
        }
    }

    /** 一条连接：命令、视频、声音、控制各一个口。 */
    private inner class Link(val host: JSONObject) {
        private val socks = ArrayList<Socket>()
        private val out = LinkedBlockingQueue<ByteArray>(400)
        private val words = LinkedBlockingQueue<String>(50)
        @Volatile var closed = false
        @Volatile var video: DuoCodec? = null

        private fun open(k: JSONObject): Socket = Duo.dial(host, k).also { s -> synchronized(socks) { if (closed) { s.close(); throw IOException("已退出") }; socks += s } }
        private fun run(name: String, f: () -> Unit) = thread(name = "duo-$name") { try { f(); fail("主机断开了") } catch (e: Exception) { if (!closed) Duo.note("断了（$name）：" + DuoHost.raw(e)); fail(DuoHost.why(e)) } }
        private fun fail(s: String) { if (!closed) lost(this, s) }

        fun start() = run("cmd") {
            val (w, h, dpi) = Duo.get("size").also { fitted = it }.split(',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 3 } ?: throw IOException("屏幕尺寸没拿到")
            val c = open(JSONObject().put("k", "open").put("w", w).put("h", h).put("dpi", dpi).put("hevc", DuoCodec.hevc(false, w, h)).put("sid", Duo.get("sid")))
            c.soTimeout = 45_000
            val r = JSONObject(Duo.line(c.getInputStream()) ?: throw IOException("主机没有应答"))
            if (r.has("err")) throw IOException(r.getString("err"))
            val sid = r.getString("sid")
            Duo.put("sid", sid); pics = r.optBoolean("pics")
            val ctl = open(JSONObject().put("k", "c").put("sid", sid))
            run("ctl") { val o = ctl.getOutputStream(); val l = ArrayList<ByteArray>()
                Duo.rush()
                while (!closed) {
                    l.clear(); l += out.poll(1, TimeUnit.SECONDS) ?: continue; out.drainTo(l)
                    // 攒了好几个位置时只发最新的，别让三星追着旧位置跑
                    val b = java.io.ByteArrayOutputStream()
                    for (n in l.indices) if (n + 1 == l.size || !passed(l[n], l[n + 1])) b.write(l[n])
                    o.write(b.toByteArray()); o.flush()
                }
            }
            val v = open(JSONObject().put("k", "v").put("sid", sid))
            run("video") { video(DataInputStream(v.getInputStream().buffered(256 * 1024))) }
            val a = open(JSONObject().put("k", "a").put("sid", sid))
            thread(name = "duo-audio") { runCatching { audio(DataInputStream(a.getInputStream().buffered(32 * 1024))) } }
            // 每 3 秒问一声，对面没了好早点知道
            run("say") {
                val o = c.getOutputStream(); var last = 0L; var bat = System.currentTimeMillis() - 55_000   // 连上五秒后报第一次电量
                while (!closed) {
                    val s = words.poll(1, TimeUnit.SECONDS)
                    val now = System.currentTimeMillis()
                    // 一分钟报一次电量，三星拿它决定谁给谁供电
                    if (wired && now - bat > 60_000) { bat = now; o.write("bat ${DuoPower.level(this@DuoStay)}\n".toByteArray()); o.flush() }
                    if (s != null) { o.write((s + "\n").toByteArray()); o.flush() } else if (now - last > 3000) { last = now; rung = System.nanoTime(); o.write("ping\nclock\n".toByteArray()); o.flush() }
                }
            }
            if (!seen) say("hide")
            up(); main.post { fit() }   // 连的这会儿他可能又展开、合上了
            c.soTimeout = 10_000   // 三秒问一声，十秒没动静就当断了，赶紧重接
            while (true) {
                val t = Duo.line(c.getInputStream()) ?: break
                if (t == "end") { main.post { if (link === this) end() }; return@run }
                if (t == "pong") {
                    trip = (System.nanoTime() - rung) / 1_000_000
                    // 外网堵了：来回一秒往上，让三星先降画质
                    if (DuoFar.via && trip > 1000) say("slow")
                }
                if (t.startsWith("clock ")) t.drop(6).toLongOrNull()?.let { sync(it) }
                if (t.startsWith("diag ")) far?.offer(t.drop(5))
                if (t.startsWith("apps ")) names?.offer(String(android.util.Base64.decode(t.drop(5), android.util.Base64.NO_WRAP)))
                if (t.startsWith("sam ")) t.split(' ').let { a -> if (a.size == 4) { sam = Sam(a[1].toIntOrNull() ?: -1, a[2].takeIf { it != "-" }.orEmpty(), a[3].toIntOrNull() ?: -1); main.post { face?.sam() } } }
                if (t.startsWith("at ")) Duo.spot(t.drop(3))
            }
        }

        /** 同一根手指的两次移动，前一次可以不发。 */
        private fun passed(a: ByteArray, b: ByteArray) = a.size == 32 && b.size == 32 && a[0].toInt() == 2 && b[0].toInt() == 2 && a[1].toInt() == 2 && b[1].toInt() == 2 && (2..9).all { a[it] == b[it] }

        @Volatile private var rung = 0L
        @Volatile private var trip = -1L
        // 流畅度：动着的时候一秒几帧、三星那头出帧断了几次、路上耽搁了几次
        private var n = 0; private var busy = 0L; private var bytes = 0L; private var thin = 0; private var late = 0; private var pts = 0L; private var at = 0L
        // 手指一直在划的那段：这时画面该一帧接一帧，断了才算真掉帧。光标闪、打字、加载圈本来就慢，不算在里面
        @Volatile private var slid = 0L; @Volatile private var since = 0L
        private val steps = ArrayList<Long>()

        // 跟手：手指划出去一小截（应用这时才开始滚）到下一帧真画出来隔多久，和三星出帧到小米收到隔多久
        @Volatile private var poke = 0L; @Volatile private var came = 0L
        private var px = 0; private var py = 0; private var armed = false
        private val slop = (Duo.get("size").substringAfterLast(',').toIntOrNull() ?: 420) / 20   // 8dp
        private val hands = java.util.concurrent.ConcurrentLinkedQueue<Long>()
        private val roads = ArrayList<Long>()
        // 两台的钟差多少（微秒）：取来回最快的那次，十次里挑
        @Volatile private var skew = Long.MIN_VALUE; private var best = Long.MAX_VALUE; private var asks = 0
        private fun sync(host: Long) {
            val now = System.nanoTime() / 1000; val round = now - rung / 1000
            if (asks++ % 10 == 0) best = Long.MAX_VALUE
            if (round in 0 until best) { best = round; skew = host - now + round / 2 }
        }
        /** 这一帧画到屏幕上了。 */
        fun painted() { val p = poke; if (p != 0L && came > p) { poke = 0; val t = System.nanoTime() / 1000 - p; if (t < 500_000 && hands.size < 500) hands += t } }
        private fun mid(l: List<Long>) = l.sorted()[l.size / 2] / 1000

        /** 每收一帧量一下，动了大约半分钟记一条到三星的「最近一次」。停着不动的时候不出帧，不算。 */
        private fun gauge(p: Long, size: Int, hevc: Boolean) {
            val now = System.nanoTime() / 1000; val far = p - pts; val near = now - at
            if (pts != 0L && far in 1..90_000) {
                n++; busy += far; bytes += size
                if (far > 34_000) thin++
                if (near - far > 25_000) late++
                if (now - slid < 40_000 && at - since > 60_000 && steps.size < 4000) steps += far
            }
            pts = p; at = now
            if (poke != 0L) came = now
            if (skew != Long.MIN_VALUE && now - slid < 40_000 && roads.size < 4000) (now + skew - p).let { if (it in -100_000..2_000_000) roads += it.coerceAtLeast(0) }   // 离谱的是钟没对上，不算
            if (busy > 20_000_000) {
                val d = video?.cost() ?: 0
                val run = steps.sum(); val mid = if (steps.isEmpty()) 0L else steps.sorted()[steps.size / 2]
                // 比平常隔得久一半以上算掉帧
                // 路上老是耽搁：让三星先把画质降下来，保顺滑
                if (late * 10 > n) say("slow")
                val drew = drawn.getAndSet(0)
                val hand = if (run < 1_000_000) "" else "滑动时每秒 ${steps.size * 1_000_000L / run} 帧，掉帧 ${steps.count { it > mid * 3 / 2 }} 次，最长停 ${steps.max() / 1000} 毫秒；"
                smooth = "${hand}全部每秒 ${n * 1_000_000L / busy} 帧，慢过 34 毫秒的 $thin 次，路上耽搁 $late 次，小米解码 $d 毫秒、画出 ${(drew * 100 / n).coerceAtMost(100)}%、屏幕 $panel 赫兹，来回 $trip 毫秒"
                sharp = "${vw}×$vh，${if (hevc) "H.265" else "H.264"}，动着时每秒 ${bytes * 8 / busy} 兆"
                val h = ArrayList<Long>(); while (true) h += hands.poll() ?: break
                if (h.isNotEmpty()) brisk = "手指划开到画面动 ${mid(h)} 毫秒（${h.size} 次的中间值）" + if (roads.isEmpty()) "" else "，其中三星压好、传到小米 ${mid(roads)} 毫秒"
                roads.clear()
                for (t in listOfNotNull("流畅度：$smooth", brisk.takeIf { h.isNotEmpty() }?.let { "跟手：$it" }, "画质：$sharp")) { say("note $t"); Duo.note(t) }
                n = 0; busy = 0; bytes = 0; thin = 0; late = 0; steps.clear()
            }
        }

        private fun video(i: DataInputStream) {
            Duo.rush()
            val id = i.readInt()
            val hevc = id == 0x68323635
            if (!hevc && id != 0x68323634) throw IOException("主机没有画面")
            var sw = 0; var sh = 0; var csd: ByteArray? = null; var on: Surface? = null
            while (!closed) {
                val head = i.readLong(); val size = i.readInt()
                if (head < 0) { sw = (head and 0xffffffffL).toInt(); sh = size; main.post { vw = sw; vh = sh; face?.sync() }; continue }   // 新尺寸：标记 4 字节、宽 4 字节、高 4 字节
                if (size !in 1..16_000_000) throw IOException("画面数据不对")
                val data = ByteArray(size); i.readFully(data)
                if (head and (1L shl 62) != 0L) { csd = data; video?.stop(); video = null; continue }
                val key = head and (1L shl 61) != 0L
                val s = surface; val cfg = csd
                if (s == null || cfg == null) { video?.stop(); video = null; continue }
                var d = video?.takeIf { it.alive && on === s }
                if (d == null) {
                    video?.stop(); video = null
                    if (!key) continue   // 等关键帧再开
                    d = runCatching { DuoCodec(s, sw, sh, cfg, hevc) }.getOrElse { if (surface !== s) null else throw it } ?: continue
                    video = d; on = s
                    main.post { face?.shown() }
                }
                val p = head and ((1L shl 61) - 1)
                gauge(p, size, hevc); d.feed(data, p)
            }
        }

        private fun audio(i: DataInputStream) {
            if (i.readInt() != 0x00726177) return   // 主机录不到声音，只看画面
            val fmt = AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
            val least = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack.Builder().setAudioFormat(fmt).setBufferSizeInBytes(maxOf(least * 2, 48000 * 4 / 12)).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).setAudioAttributes(ATTR).build()
            var still = 0   // 连着多少包没声
            val slim = DuoFar.via   // 走外网时三星先压过
            try {
                while (!closed) {
                    val head = i.readLong(); val size = i.readInt()
                    if (size !in 1..1_000_000) return
                    var b = ByteArray(size); i.readFully(b)
                    if (head and (1L shl 62) != 0L) continue
                    still = if (b.any { it.toInt() != 0 }) 0 else still + 1
                    if (still == 0) claim()
                    if (slim) b = DuoPcm.open(b)
                    // 静音或者好一阵没声：停下播放器，别占着系统的声音
                    val go = held && !quiet && still < 150
                    if (go != playing) { if (go) t.play() else { t.pause(); t.flush() }; playing = go }
                    if (go) t.write(b, 0, b.size, AudioTrack.WRITE_NON_BLOCKING)   // 塞不下就丢，不让声音越拖越晚
                }
            } finally { playing = false; runCatching { t.stop() }; t.release() }
        }

        fun send(b: ByteArray) {
            if (b.size == 32 && b[0].toInt() == 2) {
                val i = java.nio.ByteBuffer.wrap(b); val x = i.getInt(10); val y = i.getInt(14)
                if (b[1].toInt() == 0) { px = x; py = y; armed = true; poke = 0 }
                else if (armed && b[1].toInt() == 2 && kotlin.math.abs(x - px) + kotlin.math.abs(y - py) > slop) { armed = false; came = 0; poke = System.nanoTime() / 1000 }
            }
            if (b.size == 32 && b[0].toInt() == 2 && b[1].toInt() == 2) { val t = System.nanoTime() / 1000; if (t - slid > 40_000) since = t; slid = t }
            out.offer(b)
        }
        fun say(s: String) { words.offer(s) }

        fun close() {
            synchronized(socks) { if (closed) return; closed = true }
            // 关 TLS 会发数据，不能在主线程
            thread { video?.stop(); synchronized(socks) { socks.forEach { runCatching { it.close() } } } }
        }
    }

    /** 画面要被收走了：等解码器放手再回去。 */
    private fun letGo() { link?.video?.stop() }

    companion object {
        private const val CH = "duo-stay"
        private const val ID = 4312
        private val ATTR = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()

        @Volatile var me: DuoStay? = null
            private set
        /** 主线程上用。 */
        var face: DuoView? = null
        /** "" 没连、go 正在连、on 连着、lost 断了在重连、fail 没连上。 */
        var phase by mutableStateOf("")
            private set
        var why by mutableStateOf("")
            private set
        /** 现在有没有声：自己静音的，或者被别的应用挤下来的。 */
        @Volatile var quiet = false
            private set
        @Volatile private var muted = false
        @Volatile var vw = 0
            private set
        @Volatile var vh = 0
            private set
        /** 三星的电量、几G、几格；读不到的是 -1 或空。 */
        class Sam(val level: Int, val net: String, val bars: Int)
        @Volatile var sam: Sam? = null
            private set
        /** 正在传和排着队的视频，头一个是正在传的。 */
        val films = java.util.concurrent.CopyOnWriteArrayList<Film>()
        @Volatile private var surface: Surface? = null
        /** 现在走的是数据线。 */
        @Volatile var wired = false
            private set
        /** 走的哪条路，给人看。 */
        val way: String get() = if (wired) "数据线" else if (DuoFar.via) DuoFar.route()?.let { if (it == "直连") "外网直连" else "服务器" } ?: "服务器" else "同一个网"
        /** 最近一次量的流畅度。 */
        /** 小米真正画到屏幕上的帧，和这会儿屏幕的刷新率。 */
        val drawn = java.util.concurrent.atomic.AtomicInteger()
        @Volatile var panel = 0
        @Volatile var smooth = ""
            private set
        /** 手指到画面隔多久。 */
        @Volatile var brisk = ""
            private set
        fun painted() { drawn.incrementAndGet(); me?.link?.painted() }
        /** 画面多大、怎么压的、用了多少流量。 */
        @Volatile var sharp = ""
            private set
        private var far: java.util.concurrent.ArrayBlockingQueue<String>? = null

        /** 向三星要一份诊断，最多等 5 秒；没连着或者没回应就是空的。别在主线程上叫。 */
        @Synchronized internal fun ask(): Pair<List<DuoDiag.Row>, String>? {
            val q = java.util.concurrent.ArrayBlockingQueue<String>(1); far = q
            if (phase == "on") me?.say("diag")
            val t = if (phase == "on") q.poll(5, TimeUnit.SECONDS) else null
            if (t == null) return DuoUsb.diag()?.let(DuoDiag::unpack)   // 断着，但线还通：从线上直接问
            return runCatching { DuoDiag.unpack(String(android.util.Base64.decode(t, android.util.Base64.NO_WRAP))) }.getOrNull()
        }

        private var names: java.util.concurrent.ArrayBlockingQueue<String>? = null
        /** 三星上开着哪些应用；两秒没回应就是 null。别在主线程上叫。 */
        fun apps(): List<String>? {
            if (phase != "on") return null
            val q = java.util.concurrent.ArrayBlockingQueue<String>(1); names = q
            me?.say("apps") ?: return null
            return q.poll(2, TimeUnit.SECONDS)?.lines()?.filter { it.isNotEmpty() }
        }

        /** 三星那边认不认图片带进度传：旧版只认视频。 */
        @Volatile var pics = false

        /** 把一张图送过去，回来的是有没有替他按「粘贴」；失败会抛。别在主线程上叫。 */
        fun give(ctx: Context, u: android.net.Uri): Boolean {
            val host = Duo.parse(Duo.get("code")) ?: throw IOException("还没连上另一台")
            val b = (ctx.contentResolver.openInputStream(u) ?: throw IOException("这张图打不开")).use { it.readBytes() }
            val type = ctx.contentResolver.getType(u)?.takeIf { it.startsWith("image/") } ?: "image/png"
            Duo.dial(host, JSONObject().put("k", "p").put("sid", Duo.get("sid")).put("len", b.size).put("mime", type)).use { s ->
                s.soTimeout = 20_000
                s.outputStream.apply { write(b); flush() }
                val r = JSONObject(Duo.line(s.inputStream) ?: throw IOException("另一台没收到"))
                if (r.has("err")) throw IOException(r.getString("err"))
                return r.optBoolean("ok")
            }
        }

        fun show(s: Surface?) { surface = s; if (s == null) me?.letGo() else me?.say("show") }
        fun go(ctx: Context, action: String? = null) { runCatching { ctx.startForegroundService(Intent(ctx, DuoStay::class.java).setAction(action)) } }
        fun stop(ctx: Context) { me?.end() ?: run { ctx.stopService(Intent(ctx, DuoStay::class.java)); DuoUsb.stop() }; Duo.keep(false) }
        fun moved() { me?.swap() }
    }
}
