package com.fuguang.lueying

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.easytier.jni.EasyTierJNI
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * 出门也能连（原型 T2FFQGMMkK6SEWEyJNGVPt）：两台不在一个网时，经用户自己买的服务器碰头，碰上后能直接连就直接连，不能就由服务器转。
 *
 * 用 EasyTier（LGPL-3.0）的「不建网卡」模式：不占系统的 VPN。小米这边它开一个本机的口，连上去就等于连到三星的 [Duo.port]，
 * 上面照旧是 Duo 自己的 TLS 和口令，所以服务器转的是密文，看不到画面。
 *
 * 小米只在旁边找不到三星时才开它；三星那边开关打开时一直开着等。服务器怎么装见 [DuoFarSsh]。
 */
internal object DuoFar {
    private const val NAME = "amor"
    private const val HOST = "10.144.0.2"
    private const val HOSTNAME = "amor-host"
    private const val SERVER = "amor-server"
    private lateinit var app: Context

    /** 配好了的服务器和密钥，两台一样；空的就是没配。登录密码不在里面。 */
    private var conf: JSONObject? = null
    var set by mutableStateOf(false)
        private set
    /** 小米：三星也配好了。 */
    var given by mutableStateOf(false)
        private set
    /** 三星：开关。 */
    var on by mutableStateOf(false)
        private set
    /** 出门画质：清楚还是省流量。 */
    var clear by mutableStateOf(false)
        private set
    /** 小米：这会儿走的是外网。 */
    @Volatile var via = false
    val ip: String get() = conf?.optString("ip").orEmpty()
    /** 走外网时画面用多少兆。 */
    val rate: Int get() = if (clear) 8 else 3

    fun init(ctx: Context) {
        app = ctx.applicationContext
        conf = runCatching { JSONObject(Duo.get("far")) }.getOrNull()?.takeIf(::fine)
        set = conf != null; given = set && Duo.get("fargiven") == conf!!.getString("s"); on = set && Duo.get("faron") != "0"; clear = Duo.get("farclear") == "1"
    }

    private val WORD = Regex("[A-Za-z0-9_-]{4,80}")
    /** 填的地址能不能用：只认 IP 或域名，不带网址那些零碎。 */
    fun address(s: String) = s.trim().removePrefix("https://").removePrefix("http://").trimEnd('/').takeIf { it.length < 200 && Regex("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?").matches(it) && '.' in it }
    // 三星收到的也要过一遍，要拼进配置里
    private fun fine(o: JSONObject) = address(o.optString("ip")) == o.optString("ip") && WORD.matches(o.optString("n")) && WORD.matches(o.optString("s"))

    fun quality(v: Boolean) { clear = v; Duo.put("farclear", if (v) "1" else "0") }

    /** 解除配对、换服务器：都忘掉。 */
    fun forget() { stop(); via = false; conf = null; set = false; given = false; on = false; for (k in listOf("far", "fargiven", "faron")) Duo.put(k, "") }

    // ---- 配置 ----

    private fun word(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }.let { android.util.Base64.encodeToString(it, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING) }

    /**
     * 小米：登上服务器装好，配好这台；[both] 再配三星，最后真连一次。在后台线程里叫，哪步坏了就抛。
     * [step]：0 登上服务器、1 装好服务器、2 配好小米、3 配好三星、4 试连一次，说的是正在做哪步。
     */
    fun setup(address: String, pw: String, both: Boolean, step: (Int) -> Unit) {
        val at = address(address) ?: throw IOException("地址不对，填阿里云给的公网 IP")
        step(0)
        val o = JSONObject().put("ip", at).put("n", "amor-" + word(6)).put("s", word(32))
        DuoFarSsh.install(at, 22, pw, o.getString("n"), o.getString("s"), { app.assets.open("duo/easytier-core") }) { if (it == 0) step(1) }
        // 登得上 22 不等于 443 也通：防火墙关着的话在这儿就说清楚
        try { Socket().use { it.connect(InetSocketAddress(at, 443), 6000) } } catch (e: IOException) { throw IOException("服务器装好了，但 443 口进不去，去服务器的防火墙放行 TCP 443", e) }
        step(2)
        stop()
        conf = o; Duo.put("far", o.toString()); Duo.put("fargiven", ""); set = true; given = false
        if (both) { step(3); share() }
        step(4)
        try {
            start()
            val end = System.currentTimeMillis() + 20_000
            while (if (both) route() == null else !met()) { if (System.currentTimeMillis() > end) throw IOException(if (both) "两台都配好了，但没在服务器上碰到头" else "配好了，但没连上服务器"); Thread.sleep(300) }
            if (both) open(host(), JSONObject().put("k", "auth")).use { s -> s.soTimeout = 8000; Duo.line(s.inputStream) ?: throw IOException("三星没有应答") }
        } finally { if (!via) stop() }
    }

    private fun host() = Duo.parse(Duo.get("code")) ?: throw IOException("还没连上另一台")

    /** 小米：把服务器地址和连接密钥交给三星，走的是两台之间原来的加密连接。 */
    fun share() {
        val o = conf ?: return
        // 只在旁边的时候给：这时候外网那条路三星还没有
        Duo.near(host(), JSONObject().put("k", "far").put("far", o)).use { s ->
            s.soTimeout = 8000
            val r = Duo.line(s.inputStream) ?: throw IOException("三星上的 Amor 要先更新")
            if (!JSONObject(r).optBoolean("ok")) throw IOException("三星没收下")
        }
        Duo.put("fargiven", o.getString("s")); given = true
    }

    /** 三星：收下。 */
    fun take(o: JSONObject): Boolean {
        if (!fine(o)) return false
        stop()
        conf = JSONObject().put("ip", o.getString("ip")).put("n", o.getString("n")).put("s", o.getString("s"))
        Duo.put("far", conf.toString()); Duo.put("faron", ""); set = true; on = true
        start(); return true
    }

    /** 三星的开关。 */
    fun turn(v: Boolean) { on = v && set; Duo.put("faron", if (v) "" else "0"); if (on && Duo.awake) thread(name = "duo-far") { start() } else thread(name = "duo-far") { stop() } }

    // ---- 跑着 ----

    @Volatile private var live = false
    @Volatile private var port = 0
    private var net: ConnectivityManager.NetworkCallback? = null
    private var cpu: PowerManager.WakeLock? = null
    @Volatile var bad = ""
        private set

    private fun toml(o: JSONObject): String {
        val host = Duo.role == "host"
        val dst = if (host) Duo.port else Duo.parse(Duo.get("code"))?.optInt("port") ?: 0
        return """
            |instance_name = "$NAME"
            |hostname = "${if (host) HOSTNAME else "amor-screen"}"
            |ipv4 = "${if (host) HOST else "10.144.0.3"}/24"
            |listeners = []
            |tcp_whitelist = [${if (host) "\"$dst\"" else ""}]
            |udp_whitelist = []
            |stun_servers = ["stun.miwifi.com", "stun.chat.bilibili.com", "stun.hitv.com"]
            |
            |[network_identity]
            |network_name = "${o.getString("n")}"
            |network_secret = "${o.getString("s")}"
            |
            |[[peer]]
            |uri = "tcp://${o.getString("ip")}:443"
            |""".trimMargin() + (if (host) "" else """
            |
            |[[port_forward]]
            |bind_addr = "127.0.0.1:$port"
            |dst_addr = "$HOST:$dst"
            |proto = "tcp"
            |""".trimMargin()) + """
            |
            |[flags]
            |no_tun = true
            |private_mode = true
            |""".trimMargin()
    }

    /** 开起来，已经开着就不动。会等一小会儿，别在主线程上叫。 */
    @Synchronized fun start() {
        val o = conf ?: return
        if (live || Duo.role == "host" && Duo.port == 0) return
        if (Duo.role != "host") port = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        try {
            if (EasyTierJNI.runNetworkInstance(toml(o)) != 0) throw IOException(EasyTierJNI.getLastError() ?: "没起来")
        } catch (e: Throwable) {   // 库没装进来也落到这儿
            bad = e.message ?: e.javaClass.simpleName; Duo.note("外网那条路没开起来：$bad"); return
        }
        live = true; bad = ""
        watch()
        // 三星熄着屏等人来：处理器睡了就收不到，关掉开关才放它睡
        if (Duo.role == "host") cpu = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "amor:duo-far").apply { setReferenceCounted(false); acquire() }
    }

    @Synchronized fun stop() {
        net?.let { n -> runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(n) } }; net = null
        runCatching { cpu?.release() }; cpu = null
        if (!live) return
        live = false
        runCatching { EasyTierJNI.deleteNetworkInstance(NAME) }
    }

    /** 换了网（Wi-Fi 换流量）：旧的连接都废了，重开比等它自己发现快。 */
    private fun watch() {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        var cur: Network? = cm.activeNetwork
        val c = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { val old = cur; cur = n; if (n != old) thread(name = "duo-far") { again(this) } }
        }
        net = c
        runCatching { cm.registerDefaultNetworkCallback(c) }
    }
    @Synchronized private fun again(c: ConnectivityManager.NetworkCallback) { if (net === c && live) { stop(); start() } }

    // ---- 现在怎么样 ----

    private fun info(): JSONObject? = if (!live) null else runCatching { JSONObject(EasyTierJNI.collectNetworkInfos(4) ?: return null).optJSONObject("map")?.optJSONObject(NAME) }.getOrNull()
    private fun find(name: String): JSONObject? = info()?.optJSONArray("routes")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("hostname") == name } }
    /** 连上服务器了。 */
    fun met() = find(SERVER) != null
    /** 到对面那台怎么走："直连"、"服务器"，还没碰上就是空的。 */
    fun route(): String? = find(if (Duo.role == "host") "amor-screen" else HOSTNAME)?.let { if (it.optInt("cost") == 1) "直连" else "服务器" }

    /** 诊断里的一行。 */
    fun line(): Pair<String, Boolean?>? = when {
        !set -> null
        bad.isNotEmpty() -> "没开起来：$bad" to false
        Duo.role == "host" && !on -> "关着" to null
        !live -> (if (Duo.role == "host") "没在跑" else "配好了，现在用不着") to null
        else -> route()?.let { (if (it == "直连") "和另一台直接连着" else "经服务器连着另一台") to true } ?: if (met()) "连着服务器，另一台没来" to null else "连不上服务器" to false
    }

    /** 小米：从外网连三星。刚开起来要几秒才碰得上。 */
    fun open(host: JSONObject, hello: JSONObject): Socket {
        if (conf == null) throw IOException("找不到主机")
        start()
        if (!live) throw IOException("外网那条路没开起来")
        val end = System.currentTimeMillis() + 12_000
        while (route() == null) {
            if (System.currentTimeMillis() > end) throw IOException(if (met()) "三星不在，看看它的「出门也能连」开没开" else "连不上服务器")
            Thread.sleep(150)
        }
        return Duo.open("127.0.0.1", port, host.getString("fp"), host, hello.put("far", rate))
    }
}
