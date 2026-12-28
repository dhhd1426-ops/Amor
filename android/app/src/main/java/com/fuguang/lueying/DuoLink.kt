package com.fuguang.lueying

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.muntashirakon.crypto.spake2.Spake2Context
import io.github.muntashirakon.crypto.spake2.Spake2Role
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * 双机互联：一台放兜里当主机，另一台显示它的独立虚拟屏并操作。
 *
 * 主机这边：Amor 用无线调试和自己配对（DuoAdb），或者插数据线由另一台授权（DuoUsb、DuoDoor），拿到 shell 权限后启动 scrcpy-server 5.1，它开虚拟屏、录屏、录声音、注入触摸（DuoHost）。
 * 屏幕这边：输主机上的 6 位码（或者插线），走 TLS 直连主机的 Amor，常驻后台解码、播声音（DuoStay），操控页在 DuoView。
 * 两台之间的证书是主机自己签的，配对时把指纹和口令交给对面：别的设备连不上，路上也看不见内容。
 *
 * 这里放两边共用的：身份、配对信息、连接、状态。只存本机（单独一个设置文件，不进备份：换了手机要重新配对）。
 */
object Duo {
    const val SERVICE = "_amorduo._tcp."
    const val SCRCPY = "5.1"
    private const val PORT = 47510
    private lateinit var app: Context
    private val sp by lazy { app.getSharedPreferences("duo", Context.MODE_PRIVATE) }

    /** "" 没选、host 放兜里、screen 拿手上。 */
    var role by mutableStateOf("")
        private set
    /** 主机：已经给自己授权过无线调试。 */
    var granted by mutableStateOf(false)
        private set
    /** 对面那台的名字；空的就是还没配对。 */
    var peer by mutableStateOf("")
        private set
    /** 主机：正在被对面使用。 */
    var live by mutableStateOf(false)
    /** 拿手上这台：没点过断开，就一直连着。 */
    var hold by mutableStateOf(false)
        private set
    /** 放兜里这台的总开关：关着就什么都不跑，只有自己点才打开。拿手上那台的开关就是 [hold]。 */
    var awake by mutableStateOf(false)
        private set
    /** 拿手上这台：码对上了，主机还没授权，等它插一次线。 */
    var need by mutableStateOf(false)
        private set
    /** 刚配上，界面看到了就直接进操控页。 */
    var fresh by mutableStateOf(false)
    /** 主机：监听端口，0 是还没起来。 */
    var port by mutableStateOf(0)
    /** 主机：授权走到哪一步，界面上显示。 */
    var pairNote by mutableStateOf("")
    /** 主机：最近一次的记录，一行一条。 */
    var log by mutableStateOf("")
        private set

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        role = sp.getString("role", "").orEmpty()
        granted = sp.getBoolean("granted", false)
        peer = sp.getString("peer", "").orEmpty()
        hold = sp.getBoolean("hold", false)
        awake = sp.getBoolean("awake", false)
        need = sp.getBoolean("need", false)
        log = runCatching { logFile.readText() }.getOrDefault("")
        DuoFar.init(app)
    }

    fun pick(r: String) { role = r; sp.edit().putString("role", r).apply() }
    fun grant(v: Boolean) { granted = v; sp.edit().putBoolean("granted", v).apply() }
    fun link(name: String) { peer = name; sp.edit().putString("peer", name).apply() }
    fun keep(v: Boolean) { hold = v; sp.edit().putBoolean("hold", v).apply() }
    fun wake(v: Boolean) { awake = v; sp.edit().putBoolean("awake", v).apply() }
    fun lack(v: Boolean) { need = v; sp.edit().putBoolean("need", v).apply() }
    fun get(k: String): String = sp.getString(k, "").orEmpty()
    fun put(k: String, v: String) = sp.edit().putString(k, v).apply()

    /** 解除配对：口令换新的，旧的那台再也连不上。 */
    fun forget() {
        DuoFar.forget()
        sp.edit().remove("role").remove("peer").remove("token").remove("code").remove("hold").remove("sid").remove("awake").remove("need").apply()
        role = ""; peer = ""; hold = false; awake = false; need = false; paired = false
    }

    val myName: String get() = Build.MODEL.let { m -> runCatching { android.provider.Settings.Global.getString(app.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() } ?: m }

    // ---- 记录 ----

    private val logFile get() = File(app.filesDir, "duo-log.txt")
    private val clock = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
    /** 新的一场。以前的留着：断线往往要对着前一场看。 */
    @Synchronized fun logStart() = note("—— 新的一场 ——")
    @Synchronized fun note(s: String) {
        log = log + clock.format(Date()) + "  " + s + "\n"
        if (log.length > 24_000) log = log.takeLast(24_000).substringAfter('\n')   // 切在半行上的那条不要，不然看着像刚发生的
        runCatching { logFile.writeText(log) }
    }

    // ---- 身份 ----

    class Identity(val key: PrivateKey, val cert: X509Certificate)

    private val pass = "amor-duo".toCharArray()
    val identity: Identity by lazy {
        val f = File(app.noBackupFilesDir, "duo.p12")
        val ks = KeyStore.getInstance("PKCS12")
        val old = runCatching {
            f.inputStream().use { ks.load(it, pass) }
            Identity(ks.getKey("duo", pass) as PrivateKey, ks.getCertificate("duo") as X509Certificate)
        }.getOrNull()
        old ?: run {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
            val who = X500Name("CN=Amor")
            val now = System.currentTimeMillis()
            val b = JcaX509v3CertificateBuilder(who, BigInteger(64, SecureRandom()).add(BigInteger.ONE), Date(now - 86_400_000L), Date(now + 20L * 365 * 86_400_000L), who, pair.public)
            val cert = JcaX509CertificateConverter().getCertificate(b.build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private)))
            ks.load(null, null)
            ks.setKeyEntry("duo", pair.private, pass, arrayOf(cert))
            f.outputStream().use { ks.store(it, pass) }
            // 身份换了，以前的授权和配对都不算数
            grant(false)
            Identity(pair.private, cert)
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun finger(c: X509Certificate) = hex(MessageDigest.getInstance("SHA-256").digest(c.encoded))
    val token: String get() = get("token").ifEmpty { hex(ByteArray(16).also { SecureRandom().nextBytes(it) }).also { put("token", it) } }
    fun tokenOk(t: String) = MessageDigest.isEqual(t.toByteArray(), token.toByteArray())

    fun serverContext(): SSLContext {
        val ks = KeyStore.getInstance("PKCS12").apply { load(null, null); setKeyEntry("duo", identity.key, pass, arrayOf(identity.cert)) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, pass) }
        return SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, SecureRandom()) }
    }

    // ---- 主机的地址和口令 ----

    /** 这台手机在局域网（或自己开的热点）里的地址。 */
    fun myIps(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.name.startsWith("rmnet") && !it.name.startsWith("tun") && !it.name.startsWith("dummy") }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { n -> n.inetAddresses.toList().filter { it is Inet4Address && it.isSiteLocalAddress }.mapNotNull { it.hostAddress } }
    }.getOrDefault(emptyList())

    /** 给对面记着的：地址、端口、证书指纹、口令、名字。 */
    fun code(): String = JSONObject().put("amor", 1).put("ip", myIps().joinToString(",")).put("port", port)
        .put("fp", finger(identity.cert)).put("t", token).put("n", myName).toString()

    fun parse(text: String): JSONObject? = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.optInt("amor") == 1 && it.optString("fp").length == 64 && it.optString("t").isNotEmpty() }

    // ---- 连接 ----

    fun bindPort(ctx: SSLContext): java.net.ServerSocket =
        runCatching { ctx.serverSocketFactory.createServerSocket(PORT) }.getOrElse { ctx.serverSocketFactory.createServerSocket(0) }

    /** 主机的地址变了（换了 Wi-Fi、开了热点）：记下来，拔了线马上就能接上。 */
    fun spot(ips: String) {
        val o = parse(get("code")) ?: return
        if (ips.isNotEmpty() && o.optString("ip") != ips) put("code", o.put("ip", ips).toString())
    }

    /** 现在连着的 Wi-Fi，不算 VPN。没有就是空的。 */
    @Suppress("DEPRECATION")
    private fun wifi(): Network? = runCatching {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks.firstOrNull { n -> cm.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true }
    }.getOrNull()

    /** Wi-Fi 的网关。连的是主机开的热点时，网关就是主机。 */
    private fun gate(n: Network): String? = runCatching {
        app.getSystemService(ConnectivityManager::class.java).getLinkProperties(n)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
    }.getOrNull()

    /**
     * 屏幕这边连主机：插着线先走线，再试记着的地址，再试网关（主机开的热点），都不通才在局域网里找（路由器换了地址）。[hello] 是第一行。
     * 同一条连接要开四个口，通了的地址排到最前，后面几个不用再把死地址等一遍。
     */
    fun dial(host: JSONObject, hello: JSONObject): Socket {
        val pick = hello.optString("k").let { it == "open" || it == "auth" || it == "ab" || it == "back" || it == "bk" }
        // 一场里的几个口走同一条路，走哪条由打头的 open 定
        if (DuoFar.via && !pick && DuoUsb.port == 0) return DuoFar.open(host, hello)
        return try { near(host, hello).also { if (hello.optString("k") == "open") DuoFar.via = false } } catch (e: Exception) {
            if (!DuoFar.set || !pick) throw e
            DuoFar.open(host, hello).also { if (hello.optString("k") == "open") DuoFar.via = true }
        }
    }

    /** 和这台手机在同一段地址里。 */
    private fun beside(ip: String) = myIps().any { it.substringBeforeLast('.') == ip.substringBeforeLast('.') }

    /** 旁边那台：数据线、同一个网。配了外网的，明摆着不在旁边的地址就不等了，早点改走外网。 */
    fun near(host: JSONObject, hello: JSONObject): SSLSocket {
        val fp = host.getString("fp")
        val spots = host.optString("ip").split(',').filter { it.isNotBlank() && (!DuoFar.set || hello.optString("k") == "far" || beside(it)) }.map { it to host.getInt("port") }
        var err: Exception? = null
        DuoUsb.port.let { if (it > 0) try { return open("127.0.0.1", it, fp, host, hello) } catch (e: Exception) { err = e } }
        val net = wifi()
        val near = net?.let { gate(it) }?.takeIf { g -> spots.none { it.first == g } }?.let { listOf(it to host.getInt("port")) }.orEmpty()
        for ((ip, p) in spots + near) try {
            return open(ip, p, fp, host, hello, net).also { lastHow = ""; host.put("ip", (listOf(ip) + host.optString("ip").split(',').filter { it.isNotBlank() && it != ip }).joinToString(",")) }
        } catch (e: Exception) { err = e }
        if (DuoFar.set && net == null && myIps().isEmpty()) throw (err ?: java.io.IOException("找不到主机"))
        val found = find(nsdName(fp), if (DuoFar.set) 2 else 5) ?: throw (err ?: java.io.IOException("找不到主机"))
        val s = open(found.first, found.second, fp, host, hello, net)
        // 记下新地址
        host.put("ip", found.first).put("port", found.second)
        if (get("code").isNotEmpty()) put("code", host.toString())
        return s
    }

    /** 先认准 Wi-Fi 走：开着 VPN、或者热点不能上网系统改走流量时，不指定就到不了旁边那台。走不了再按系统的路走。 */
    private fun reach(ip: String, port: Int, net: Network?): Socket {
        var first: Exception? = null
        if (net != null) {
            val s = Socket()
            try { net.bindSocket(s); s.connect(InetSocketAddress(ip, port), 2500); return s } catch (e: Exception) { runCatching { s.close() }; first = e }
        }
        val s = Socket()
        try { s.connect(InetSocketAddress(ip, port), if (net == null) 2500 else 1200); return s } catch (e: Exception) {
            runCatching { s.close() }
            // 两条路各是怎么断的都要留：一条等不到回应、一条被拒，和两条都被拒，不是一回事
            val how = if (first == null) kind(e) else "认准 Wi-Fi ${kind(first)}，按系统的路 ${kind(e)}"
            if (how != lastHow) { lastHow = how; note("没够着另一台：$how") }
            // 认准 Wi-Fi 那次能发出去只是没人应，就按没人应报，别说成本机拒绝
            throw if (first != null && refused(e) && !refused(first)) first else e
        }
    }
    @Volatile private var lastHow = ""

    private fun errno(e: Throwable?) = generateSequence(e) { it.cause }.take(6).filterIsInstance<android.system.ErrnoException>().firstOrNull()?.errno
    /** 这台手机自己的系统不让连，包没发出去。对面没开、不在，不会是这两个码。 */
    fun refused(e: Throwable?) = errno(e).let { it == android.system.OsConstants.EACCES || it == android.system.OsConstants.EPERM }
    private fun kind(e: Exception) = errno(e)?.let { android.system.OsConstants.errnoName(it) } ?: if (e is java.net.SocketTimeoutException) "没回应" else e.javaClass.simpleName

    internal fun open(ip: String, port: Int, fp: String, host: JSONObject, hello: JSONObject, net: Network? = null): SSLSocket {
        val raw = reach(ip, port, net)
        try {
            raw.tcpNoDelay = true
            val s = clientContext(fp).socketFactory.createSocket(raw, ip, port, true) as SSLSocket
            s.soTimeout = 8000
            s.startHandshake()
            s.soTimeout = 0
            hello.put("t", host.getString("t"))
            s.outputStream.apply { write((hello.toString() + "\n").toByteArray()); flush() }
            return s
        } catch (e: Exception) { runCatching { raw.close() }; throw e }
    }

    /** 只认配对时记下的那张证书。[fp] 空着是还没配对，谁都先连上，真假由配对码来验。 */
    @android.annotation.SuppressLint("CustomX509TrustManager")
    private fun clientContext(fp: String?) = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) { throw CertificateException() }
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { if (c.isEmpty() || fp != null && finger(c[0]) != fp) throw CertificateException("不是配对过的那台") }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }), SecureRandom())
    }

    @Suppress("DEPRECATION")
    private fun find(name: String, wait: Long = 5): Pair<String, Int>? {
        val nsd = app.getSystemService(Context.NSD_SERVICE) as NsdManager
        val got = AtomicReference<Pair<String, Int>?>(null)
        val done = CountDownLatch(1)
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { done.countDown() }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceLost(i: NsdServiceInfo) {}
            override fun onServiceFound(i: NsdServiceInfo) {
                if (!i.serviceName.startsWith(name)) return
                nsd.resolveService(i, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, e: Int) {}
                    override fun onServiceResolved(i: NsdServiceInfo) { i.host?.hostAddress?.let { got.set(it to i.port) }; done.countDown() }
                })
            }
        }
        runCatching { nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { return null }
        done.await(wait, TimeUnit.SECONDS)
        runCatching { nsd.stopServiceDiscovery(l) }
        return got.get()
    }

    // ---- 配对码 ----
    //
    // 主机亮 6 位码，对面输。用 SPAKE2（安卓无线调试配对也是它）：码不在路上走，错一次只能当一次猜，抓包也算不出来。
    // 双方再拿算出来的钥匙给主机的证书指纹盖章，中间有人冒充，指纹就对不上。

    /** 主机现在亮着的码。 */
    var pin by mutableStateOf("")
        private set
    private var tried = 0
    /** 主机：这次是输码配上的，还没授权就马上叫人插线，不用等。 */
    @Volatile var paired = false
        private set

    @Synchronized fun freshPin() { tried = 0; pin = "%06d".format(SecureRandom().nextInt(1_000_000)) }
    /** 有人来试一次。试满五次换一个新码。 */
    @Synchronized private fun guess(): String { val p = pin; if (++tried >= 5) freshPin(); return p }

    /** 哪家的手机，界面上好认。 */
    val brand: String get() = when (Build.MANUFACTURER.lowercase()) { "samsung" -> "三星"; "xiaomi" -> "小米"; "huawei" -> "华为"; "honor" -> "荣耀"; "oppo" -> "OPPO"; "vivo" -> "vivo"; else -> "" }

    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
    private fun put(s: Socket, o: JSONObject) { s.getOutputStream().apply { write((o.toString() + "\n").toByteArray()); flush() } }
    private fun spake(host: Boolean) = "amor-duo screen".toByteArray().let { a -> "amor-duo host".toByteArray().let { b ->
        if (host) Spake2Context(Spake2Role.Bob, b, a) else Spake2Context(Spake2Role.Alice, a, b) } }

    /** 主机：还没配对的人来了。问名字的就答，来配对的走一遍码。[ready] 是这台授权过没有。 */
    fun welcome(c: Socket, hi: JSONObject, ready: () -> Boolean) {
        // 配好了就不再理陌生人
        if (role != "host" || !awake || peer.isNotEmpty() || pin.isEmpty()) return c.close()
        if (hi.optString("k") == "who") { put(c, JSONObject().put("n", myName).put("b", brand)); return c.close() }
        val x = spake(true)
        try {
            val mine = x.generateMessage(guess().toByteArray())
            val key = x.processMessage(unb64(hi.getString("m"))) ?: return c.close()
            put(c, JSONObject().put("m", b64(mine)))
            val fp = finger(identity.cert)
            val r = JSONObject(line(c.getInputStream()) ?: return c.close())
            if (!DuoShell.same(r.optString("c"), DuoShell.sign(key, "screen$fp"))) { Thread.sleep(600); put(c, JSONObject().put("bad", true)); return c.close() }
            put(c, JSONObject().put("c", DuoShell.sign(key, "host$fp")).put("code", code()).put("ok", ready()))
            paired = true; pin = ""
            link(hi.optString("n").take(40).ifBlank { "另一台" })
        } finally { x.destroy(); runCatching { c.close() } }
    }

    /** 找到的主机。 */
    class Spot(val ip: String, val port: Int, val name: String, val brand: String, internal val net: Network?)
    class WrongPin : Exception("不对，再看一眼主机上的码")

    private fun knock(ip: String, port: Int, net: Network?, hello: JSONObject): SSLSocket {
        val raw = reach(ip, port, net)
        try {
            val s = clientContext(null).socketFactory.createSocket(raw, ip, port, true) as SSLSocket
            s.soTimeout = 8000; s.startHandshake(); put(s, hello)
            return s
        } catch (e: Exception) { runCatching { raw.close() }; throw e }
    }

    /** 找正亮着码的主机：先看网关（主机开的热点），再在局域网里找。没有就是空的。在后台线程里叫。 */
    fun scout(): Spot? {
        val net = wifi()
        fun ask(ip: String, port: Int) = runCatching { knock(ip, port, net, JSONObject().put("k", "who")).use { s -> JSONObject(line(s.inputStream) ?: return null).let { Spot(ip, port, it.optString("n").take(40), it.optString("b").take(8), net) } } }.getOrNull()
        return net?.let { gate(it) }?.let { ask(it, PORT) } ?: find("amor-")?.let { ask(it.first, it.second) }
    }

    /** 输码配对。码不对抛 [WrongPin]。成了就记下主机，没授权的等插线。 */
    fun join(s: Spot, code: String) {
        val x = spake(false)
        try {
            val mine = x.generateMessage(code.toByteArray())
            knock(s.ip, s.port, s.net, JSONObject().put("k", "pair").put("n", myName).put("m", b64(mine))).use { c ->
                val key = x.processMessage(unb64(JSONObject(line(c.inputStream) ?: throw java.io.IOException("主机没有应答")).getString("m"))) ?: throw WrongPin()
                val fp = finger(c.session.peerCertificates[0] as X509Certificate)
                put(c, JSONObject().put("c", DuoShell.sign(key, "screen$fp")))
                val r = JSONObject(line(c.inputStream) ?: throw java.io.IOException("主机没有应答"))
                if (r.has("bad") || !DuoShell.same(r.optString("c"), DuoShell.sign(key, "host$fp"))) throw WrongPin()
                val host = parse(r.getString("code"))?.takeIf { it.getString("fp") == fp } ?: throw java.io.IOException("主机回的不对")
                host.put("ip", (listOf(s.ip) + host.optString("ip").split(',').filter { it.isNotBlank() && it != s.ip }).joinToString(","))
                put("code", host.toString()); lack(!r.optBoolean("ok"))
                if (!need) fresh = true
                link(host.optString("n").ifBlank { s.name })
            }
        } finally { x.destroy() }
    }

    /** 等授权的时候问主机一声好了没有（那边也可能走的无线调试）。 */
    fun granted(host: JSONObject): Boolean = runCatching { dial(host, JSONObject().put("k", "auth")).use { s -> s.soTimeout = 5000; JSONObject(line(s.inputStream) ?: return false).optBoolean("ok") } }.getOrDefault(false)

    fun nsdName(fp: String) = "amor-" + fp.take(16)

    /** 一个字节一个字节读到换行：后面紧跟着的是音视频原始数据，不能多读。 */
    fun line(i: InputStream): String? {
        val b = java.io.ByteArrayOutputStream()
        while (true) {
            val c = i.read()
            if (c < 0) return null
            if (c == '\n'.code) return b.toString("UTF-8")
            if (b.size() > 64 * 1024) return null
            b.write(c)
        }
    }

    /** 画面和触摸经过的线程排在前面，别的活不挡它。 */
    fun rush() { runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY) } }

    fun pump(i: InputStream, o: java.io.OutputStream) {
        val b = ByteArray(64 * 1024)
        while (true) { val n = i.read(b); if (n < 0) return; if (n > 0) { o.write(b, 0, n); o.flush() } }
    }
}
