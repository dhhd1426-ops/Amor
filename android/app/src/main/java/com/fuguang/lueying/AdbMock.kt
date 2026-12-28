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
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 虚拟定位。用安卓自带的「模拟位置」：GPS、网络、融合三路每秒报同一个点，被别的应用顶掉就补回来。
 * 做法参考 Aplus-Nexus/Locanion（MIT）。坐标一律是手机定位用的 WGS-84，国内地图的先在 AdbRules.toGps 换过来。
 * App 能认出是模拟的，也可能自己看 Wi-Fi 和基站，这里不藏也不绕。
 */
internal object AdbMock {
    /** 三档走法：公里每小时、最远离开起点多少米。 */
    val PACE = listOf(Triple("不动", 0, 0), Triple("走路", 5, 400), Triple("开车", 40, 3000))
    private lateinit var app: Context
    /** 正在用的地方叫什么，空的是没开。 */
    var place by mutableStateOf("")
        internal set
    @Volatile var lat = 0.0; @Volatile var lng = 0.0; @Volatile var pace = 0
    /** 真停在哪一步，诊断用。 */
    @Volatile internal var said = ""
    @Volatile internal var fixes = 0

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        // 上次没停就被杀了：接着报，不然扫描关着、位置却回去了
        Duo.get("adb-mock").takeIf { it.isNotEmpty() && Adb.on }?.let { s -> runCatching { JSONObject(s).let { lat = it.getDouble("a"); lng = it.getDouble("o"); pace = it.optInt("p"); place = it.getString("n") }; app.startForegroundService(Intent(app, AdbSpot::class.java)) }.onFailure { place = "" } }
    }

    /** 开起来，等三路都认了。返回空的是成了。 */
    fun start(name: String, a: Double, o: Double, p: Int): String {
        lat = a; lng = o; pace = p; said = ""; fixes = 0
        place = name.ifBlank { "选的点" }
        Duo.put("adb-mock", JSONObject().put("a", a).put("o", o).put("p", p).put("n", place).toString())
        remember(place, a, o)
        val r = runCatching { app.startForegroundService(Intent(app, AdbSpot::class.java)) }
        if (r.isFailure) { place = ""; Duo.put("adb-mock", ""); return "后台服务没起来，回到 Amor 再点一次" }
        repeat(50) { if (said.isNotEmpty() || fixes > 1) return@repeat; Thread.sleep(120) }
        if (said.isNotEmpty() || fixes < 2) { val w = said.ifEmpty { "系统没收这个位置" }; stop(); return w }
        // 读回来看一眼是不是真在那儿
        val got = runCatching { app.getSystemService(LocationManager::class.java).getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
        if (got != null && AdbRules.far(a, o, got.latitude, got.longitude) > 200 && p == 0) Adb.log("虚拟定位：读回来差了 ${AdbRules.far(a, o, got.latitude, got.longitude).toInt()} 米")
        return ""
    }

    fun stop() { if (!::app.isInitialized) return; val was = place.isNotEmpty(); place = ""; Duo.put("adb-mock", ""); app.stopService(Intent(app, AdbSpot::class.java)); if (was) { Adb.log("虚拟定位停了"); thread(name = "adb-mock-off") { AdbJob.mockOff() } } }

    // ---- 地方 ----

    class Spot(val name: String, val lat: Double, val lng: Double)
    /** 用过的几处，新的在前。 */
    fun spots(): List<Spot> = runCatching { JSONArray(Duo.get("adb-spots")).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { Spot(it.getString("n"), it.getDouble("a"), it.getDouble("o")) } } } }.getOrDefault(emptyList())
    private fun remember(n: String, a: Double, o: Double) {
        if (n == "选的点") return
        val l = (listOf(Spot(n, a, o)) + spots().filter { it.name != n }).take(4)
        Duo.put("adb-spots", JSONArray().apply { l.forEach { put(JSONObject().put("n", it.name).put("a", it.lat).put("o", it.lng)) } }.toString())
    }

    /** 地名找坐标，用 OpenStreetMap 的公开搜索。找不到、没网返回 null，用她给的那个。 */
    fun find(q: String): Spot? = runCatching {
        val c = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&accept-language=zh-CN&q=" + URLEncoder.encode(q, "UTF-8")).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 6000; c.setRequestProperty("User-Agent", "Amor-Android")
        val t = try { if (c.responseCode != 200) throw IOException("${c.responseCode}"); c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
        JSONArray(t).optJSONObject(0)?.let { Spot(q, it.getString("lat").toDouble(), it.getString("lon").toDouble()) }
    }.getOrNull()

    /** 现在真的在哪，只看系统记着的。没给过定位权限就没有。 */
    fun here(): Spot? = runCatching {
        val m = app.getSystemService(LocationManager::class.java)
        m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) }.filter { if (Build.VERSION.SDK_INT >= 31) !it.isMock else @Suppress("DEPRECATION") !it.isFromMockProvider }.maxByOrNull { it.time }?.let { Spot("", it.latitude, it.longitude) }
    }.getOrNull()

    fun diag() = if (place.isEmpty()) "虚拟定位没开" else "虚拟定位在 ${"%.3f".format(lat)},${"%.3f".format(lng)}，报了 $fixes 次" + if (said.isEmpty()) "" else "，$said"
}

/** 一直在后台报位置的服务。 */
class AdbSpot : Service() {
    @Volatile private var quit = false
    private var up = false
    private val lm by lazy { getSystemService(LocationManager::class.java) }
    private var lock: PowerManager.WakeLock? = null
    private val ways = buildList { add(LocationManager.GPS_PROVIDER); add(LocationManager.NETWORK_PROVIDER); if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        Adb.init(this); AdbMock.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("adb-mock", "虚拟定位", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val off = PendingIntent.getBroadcast(this, 7, Intent(this, AdbTap::class.java).setAction("mock-off"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "adb-mock").setSmallIcon(R.drawable.ic_notify).setContentTitle("虚拟定位在${AdbMock.place}").setOngoing(true).setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(this, 7, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notify), "停下", off).build()).build()
        val ok = runCatching { if (Build.VERSION.SDK_INT >= 34) startForeground(7473, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7473, n) }.isSuccess
        if (!ok || AdbMock.place.isEmpty()) { stopSelf(); return START_NOT_STICKY }
        if (up) return START_STICKY
        up = true
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "amor:spot").apply { setReferenceCounted(false) }
        thread(name = "adb-spot") { run() }
        return START_STICKY
    }

    private fun add(p: String) {
        runCatching { lm.removeTestProvider(p) }
        if (Build.VERSION.SDK_INT >= 31) lm.addTestProvider(p, ProviderProperties.Builder().setHasAltitudeSupport(true).setHasSpeedSupport(true).setHasBearingSupport(true).setPowerUsage(ProviderProperties.POWER_USAGE_LOW).setAccuracy(ProviderProperties.ACCURACY_FINE).build())
        else @Suppress("DEPRECATION") lm.addTestProvider(p, false, false, false, false, true, true, true, 1, 1)
        lm.setTestProviderEnabled(p, true)
    }

    private fun run() {
        var x = 0.0; var y = 0.0; var head = Random.nextDouble() * 2 * PI   // 离起点多少米
        var from = AdbMock.lat to AdbMock.lng; var bad = 0; var n = 0
        val had = HashSet<String>()
        while (!quit) {
            if (n++ % 1200 == 0) lock?.acquire(3600_000L)
            // 换了地方就从新的那儿重新走
            (AdbMock.lat to AdbMock.lng).let { if (it != from) { from = it; x = 0.0; y = 0.0 } }
            val (_, kmh, far) = AdbMock.PACE[AdbMock.pace.coerceIn(0, 2)]; val v = kmh / 3.6
            if (v > 0) {
                head += (Random.nextDouble() - .5) * .5
                if (Math.hypot(x, y) > far) head = Math.atan2(-y, -x) + (Random.nextDouble() - .5) * .6
                x += cos(head) * v; y += sin(head) * v
            }
            // 站着不动也有一两米的晃，和真的 GPS 一样
            val ex = x + Random.nextDouble() * 1.6 - .8; val ey = y + Random.nextDouble() * 1.6 - .8
            val a = from.first + ey / 111_320.0; val o = from.second + ex / (111_320.0 * cos(from.first * PI / 180).coerceAtLeast(.01))
            var any = false; var why = ""
            for (p in ways) try {
                if (p !in had) { add(p); had += p }
                lm.setTestProviderLocation(p, Location(p).apply {
                    latitude = a; longitude = o; altitude = 12.0; accuracy = if (p == LocationManager.NETWORK_PROVIDER) 18f else 4f; speed = v.toFloat(); bearing = ((90 - head * 180 / PI) % 360 + 360).toFloat() % 360
                    verticalAccuracyMeters = 3f; speedAccuracyMetersPerSecond = .3f; bearingAccuracyDegrees = 10f
                    time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                }); if (p == LocationManager.GPS_PROVIDER) any = true
            } catch (e: Exception) { had -= p; if (p == LocationManager.GPS_PROVIDER) why = if (e is SecurityException) "系统没让 Amor 模拟位置" else DuoHost.raw(e) }   // 下一秒重新登记
            if (any) { AdbMock.fixes += 1; bad = 0 } else if (++bad == 3) { AdbMock.said = why; Adb.log("虚拟定位报不出去：$why") }
            Thread.sleep(1000)
        }
        for (p in ways) { runCatching { lm.setTestProviderEnabled(p, false) }; runCatching { lm.removeTestProvider(p) } }
        runCatching { if (lock?.isHeld == true) lock?.release() }
    }

    override fun onDestroy() { quit = true; super.onDestroy() }
}
