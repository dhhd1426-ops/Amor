package com.fuguang.lueying

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * 更新 Amor 自己（原型 GRNey65kFGZfjYZtYD15ry）：从 GitHub 发布里找新版，下载、核对，双机互联配着对时先传给主机装好，最后装这台。
 * 装自己会被系统结束，所以这台一定排最后；装完由授权进程或 [UpBack] 把 Amor 带回来。
 * 签名钥匙就在公开仓库里，签名对得上不说明是自己发的，所以必须再核发布里的 sha256。
 */
internal object AmorUp {
    private const val API = "https://api.github.com/repos/dhhd1426-ops/amor/releases?per_page=30"
    private const val CH = "amor-up"
    private const val NOTE = 7461

    class Rel(val ver: Int, val url: String, val size: Long, val sha: String, val news: List<String>)
    /** 哪台没成（m 这台、s 另一台）和原因。 */
    private class Fail(val who: String, why: String) : Exception(why)
    private class Halt : Exception()

    private lateinit var app: Context
    private val sp by lazy { app.getSharedPreferences("up", Context.MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())

    var mine by mutableIntStateOf(0)
        private set
    var rel by mutableStateOf<Rel?>(null)
        private set
    /** 查新版：go 在查、bad 没查到。 */
    var seek by mutableStateOf("")
        private set
    /** 另一台的版本：0 没连上，-1 太旧、不会收更新。 */
    var peer by mutableIntStateOf(0)
        private set
    var peerName by mutableStateOf("")
        private set
    /** 走到哪一步："" 没开始、down 下载、send 传、cut 断了等着接、peer 对面在装、peerAsk 对面要点一下、peerOk 对面好了、mine 装这台、ask 系统在问、no 没同意、done、bad。 */
    var step by mutableStateOf("")
        private set
    var why by mutableStateOf("")
        private set
    var who by mutableStateOf("")
        private set
    var pm by mutableFloatStateOf(0f)
        private set
    var ps by mutableFloatStateOf(0f)
        private set

    val paired: Boolean get() = Duo.role == "screen" && Duo.peer.isNotEmpty()
    val fresh: Boolean get() = (rel?.ver ?: 0) > mine
    val needPeer: Boolean get() = paired && peer > 0 && peer < (rel?.ver ?: 0)
    val busy: Boolean get() = step in setOf("down", "send", "cut", "peer", "peerAsk", "peerOk", "mine")

    /** 界面是不是正看得见（MainActivity 起落时写；[Notify.foreground] 在只有后台的进程里也是真的，不能拿来判断）。 */
    @Volatile var seen = false
    @Volatile private var turn = 0
    @Volatile private var wire: java.io.Closeable? = null
    @Volatile private var asked = 0L

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        Duo.init(app)
        mine = runCatching { code(app.packageManager.getPackageInfo(app.packageName, 0)) }.getOrDefault(0)
        peerName = Duo.get("up-brand").ifEmpty { Duo.peer }
        // 装过的包不留
        thread(name = "up-tidy") { runCatching { dir().listFiles()?.forEach { f -> if ((f.name.substringBefore('-').toIntOrNull() ?: 0) <= mine) f.delete() } } }
    }

    private fun code(p: PackageInfo) = p.longVersionCode.toInt()
    private fun dir() = File(app.filesDir, "up").apply { mkdirs() }
    private fun file(ver: Int, sha: String) = File(dir(), "$ver-${sha.take(12)}.apk")

    // ---- 查 ----

    /** 「我的」那一行：半小时看一次。 */
    fun peek(ctx: Context) { init(ctx); if (System.currentTimeMillis() - asked > 1800_000L && seek != "go") find() }

    /** 打开更新页：重新查一遍，也问问另一台现在是哪版。 */
    fun look(ctx: Context) {
        init(ctx)
        if (busy || step == "ask") return
        if (step != "done") { step = ""; pm = 0f; ps = 0f }
        find()
        if (paired) thread(name = "up-peer") { runCatching { query() } }
    }

    private fun find() {
        if (seek == "go") return
        seek = "go"; asked = System.currentTimeMillis()
        thread(name = "up-find") {
            try {
                val c = URL(API).openConnection() as HttpURLConnection
                c.connectTimeout = 12_000; c.readTimeout = 15_000
                c.setRequestProperty("Accept", "application/vnd.github+json"); c.setRequestProperty("User-Agent", "Amor")
                val t = try { if (c.responseCode != 200) throw IOException("GitHub 回了 ${c.responseCode}"); c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } } finally { c.disconnect() }
                rel = pick(t) ?: throw IOException("发布里没有安装包")
                seek = ""
            } catch (e: Exception) { log("没查到新版：" + DuoHost.raw(e)); asked = 0; seek = "bad" }
        }
    }

    /** 发布都标着「预发布」，releases/latest 不给；列表也不按编号排，所以自己挑编号最大、带校验值的。 */
    fun pick(text: String): Rel? {
        val a = JSONArray(text)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val ver = o.optString("tag_name").removePrefix("app-build-").toIntOrNull() ?: return@mapNotNull null
            val fs = o.optJSONArray("assets") ?: return@mapNotNull null
            val f = (0 until fs.length()).map { fs.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") } ?: return@mapNotNull null
            val sha = f.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 } ?: return@mapNotNull null
            Rel(ver, f.getString("browser_download_url"), f.getLong("size"), sha, news(o.optString("body")))
        }.maxByOrNull { it.ver }
    }

    /** 更新说明：有「- 」的按行列，没有就按句号断开；写给打包看的那几句不要。 */
    private fun news(body: String): List<String> {
        val rows = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val dots = rows.filter { it.startsWith("- ") }.map { it.drop(2) }
        return dots.ifEmpty { rows.flatMap { it.split('。') } }.map { it.trim().trimEnd('。') }
            .filter { it.isNotEmpty() && "check 分支" !in it && "构建记录" !in it }.take(6)
    }

    /** 问另一台：哪一版、装到哪了。连不上返回 null。 */
    private fun query(): JSONObject? {
        val host = Duo.parse(Duo.get("code")) ?: return null
        val a = try {
            Duo.dial(host, JSONObject().put("k", "uq")).use { s -> s.soTimeout = 8000; Duo.line(s.inputStream)?.let { JSONObject(it) } ?: JSONObject().put("ver", -1) }
        } catch (e: Exception) { if (!busy) peer = 0; return null }
        peer = a.optInt("ver")
        a.optString("brand").takeIf { it.isNotEmpty() }?.let { peerName = it; Duo.put("up-brand", it) }
        return a
    }

    // ---- 更新 ----

    fun start(withPeer: Boolean) {
        val r = rel ?: return
        if (busy) return
        val my = ++turn
        val other = withPeer && needPeer
        why = ""; who = ""; if (!other) ps = 0f
        step = "down"
        thread(name = "up-go") {
            try {
                val f = fetch(r, my)
                pm = 1f
                wrong(f, r.size, r.sha, r.ver)?.let { f.delete(); pm = 0f; throw Fail("m", it) }
                live(my)
                if (other) give(r, f, my)
                live(my)
                if (r.ver > mine) {
                    step = "mine"
                    Thread.sleep(1200); live(my)
                    sp.edit().putInt("back", r.ver).putBoolean("front", seen).commit()
                    install(f, r.ver, false)
                    main.postDelayed({ if (turn == my && step == "mine") bad("m", "系统没有回应") }, 120_000)
                } else step = "done"
            } catch (_: Halt) {
            } catch (e: Exception) { if (my == turn) { log("没成：" + DuoHost.raw(e)); bad((e as? Fail)?.who ?: "m", DuoHost.raw(e)) } }
        }
    }

    private fun bad(w: String, s: String) { who = w; why = s; step = "bad" }

    /** 只有下载和传的时候能停；下到一半的留着，下次接着来。 */
    fun cancel() { if (step !in setOf("down", "send", "cut")) return; turn++; step = ""; pm = 0f; ps = 0f; val w = wire; thread(name = "up-halt") { runCatching { w?.close() } } }

    private fun live(my: Int) { if (my != turn) throw Halt() }

    private fun fetch(r: Rel, my: Int): File {
        val f = file(r.ver, r.sha)
        dir().listFiles()?.forEach { if (it != f) it.delete() }
        if (f.length() > r.size) f.delete()
        if (dir().usableSpace < r.size - f.length() + r.size + 100_000_000L) throw Fail("m", "空间不够")
        var miss = 0; var last = -1L
        while (f.length() < r.size) {
            live(my)
            try {
                val had = f.length()
                val c = URL(r.url).openConnection() as HttpURLConnection
                wire = java.io.Closeable { c.disconnect() }
                try {
                    c.connectTimeout = 15_000; c.readTimeout = 20_000; c.setRequestProperty("User-Agent", "Amor")
                    if (had > 0) c.setRequestProperty("Range", "bytes=$had-")
                    val k = c.responseCode
                    if (k == 416) { f.delete(); continue }
                    if (k != 200 && k != 206) throw IOException("下载地址回了 $k")
                    var at = if (k == 206) had else 0L
                    c.inputStream.use { i ->
                        FileOutputStream(f, k == 206).use { o ->
                            val b = ByteArray(64 * 1024)
                            while (true) { val n = i.read(b); if (n < 0) break; live(my); o.write(b, 0, n); at += n; (at.toFloat() / r.size).coerceAtMost(1f).let { if (abs(it - pm) >= .004f || it == 1f) pm = it } }
                        }
                    }
                    if (at > r.size) { f.delete(); throw Fail("m", "安装包大小不对，没有装") }
                } finally { wire = null; c.disconnect() }
                if (f.length() < r.size) throw IOException("下到一半断了")
            } catch (e: IOException) {
                live(my); log("下载：" + DuoHost.raw(e))
                if (f.length() > last) { last = f.length(); miss = 0 } else if (++miss >= 5) throw Fail("m", "网络不通，下载停了")
                Thread.sleep(1200)
            }
        }
        return f
    }

    /** 包对不对：大小、校验值、包名、版本、签名。对就返回 null。 */
    private fun wrong(f: File, size: Long, sha: String, ver: Int): String? {
        if (f.length() != size) return "安装包没收全，没有装"
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(256 * 1024); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
        val got = d.digest().joinToString("") { "%02x".format(it) }
        if (!got.equals(sha, true)) { log("校验值不对：要 ${sha.take(12)}，得到 ${got.take(12)}"); return "安装包和发布的对不上，没有装" }
        val pm = app.packageManager; val k = PackageManager.GET_SIGNING_CERTIFICATES
        val p = pm.getPackageArchiveInfo(f.path, k) ?: return "安装包打不开，没有装"
        if (p.packageName != app.packageName || code(p) != ver || ver <= mine) return "不是新版 Amor，没有装"
        fun signs(x: PackageInfo) = x.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        val own = signs(pm.getPackageInfo(app.packageName, k))
        if (own.isEmpty() || signs(p) != own) return "签名不对，没有装"
        return null
    }

    // ---- 传给另一台 ----

    private fun give(r: Rel, f: File, my: Int) {
        val host = Duo.parse(Duo.get("code")) ?: throw Fail("s", "还没连上")
        step = "send"; ps = 0f
        var last = -1L; var since = System.currentTimeMillis()
        while (true) {
            live(my)
            var at = 0L
            try {
                Duo.dial(host, JSONObject().put("k", "u").put("ver", r.ver).put("len", r.size).put("sha", r.sha)).use { s ->
                    wire = s; live(my); s.soTimeout = 20_000
                    val a = JSONObject(Duo.line(s.inputStream) ?: throw IOException("没有回应"))
                    if (a.has("err")) throw Fail("s", a.getString("err"))
                    if (!a.optBoolean("done")) {
                        step = "send"; at = a.getLong("at")
                        RandomAccessFile(f, "r").use { i ->
                            i.seek(at); val b = ByteArray(32 * 1024); val o = s.outputStream
                            while (at < r.size) { val n = i.read(b); if (n < 0) throw Fail("m", "安装包读不全"); o.write(b, 0, n); at += n; (at.toFloat() / r.size).let { if (abs(it - ps) >= .004f || it == 1f) ps = it }; live(my) }
                            o.flush()
                        }
                        s.soTimeout = 90_000   // 那头要先核对一遍
                        val e = JSONObject(Duo.line(s.inputStream) ?: throw IOException("没有回应"))
                        if (e.has("err")) throw Fail("s", e.getString("err"))
                    }
                }
                break
            } catch (e: IOException) {
                live(my); log("传：" + DuoHost.raw(e))
                step = "cut"
                val now = System.currentTimeMillis()
                if (at > last) { last = at; since = now } else if (now - since > 300_000) throw Fail("s", "一直没连上")
                Thread.sleep(1500)
            } finally { wire = null }
        }
        ps = 1f; step = "peer"
        var end = System.currentTimeMillis() + 180_000
        var ask = false
        while (System.currentTimeMillis() < end) {
            Thread.sleep(1500); live(my)
            val a = query() ?: continue
            if (a.optInt("ver") >= r.ver) { step = "peerOk"; Thread.sleep(1100); return }
            when (a.optString("st")) {
                "bad" -> throw Fail("s", a.optString("why").ifEmpty { "系统没让装" })
                "no" -> throw Fail("s", "没有同意更新")
                "ask" -> if (!ask) { ask = true; step = "peerAsk"; end = System.currentTimeMillis() + 180_000 }
                "ing" -> if (ask) { ask = false; step = "peer" }
            }
        }
        throw Fail("s", "没有回应")
    }

    // ---- 主机这头：收下来，自己装 ----

    @Volatile private var st = ""      // ing 在装、ask 等人点、no 没同意、bad 没成
    @Volatile private var stWhy = ""
    @Volatile private var feed: Socket? = null
    private val take = Object()

    fun tell(ctx: Context): JSONObject { init(ctx); return JSONObject().put("ver", mine).put("brand", Duo.brand).put("st", st).put("why", stWhy) }

    fun receive(ctx: Context, c: Socket, hi: JSONObject, reply: (JSONObject) -> Unit) {
        init(ctx)
        val ver = hi.optInt("ver"); val len = hi.optLong("len"); val sha = hi.optString("sha")
        if (ver <= mine) return reply(JSONObject().put("done", true))
        require(len in 1..1_000_000_000L && Regex("[0-9a-fA-F]{64}").matches(sha)) { "这个包收不了" }
        // 上一条断得不干净的先关掉，等它放手
        feed?.let { o -> runCatching { o.close() } }
        synchronized(take) {
            feed = c
            if (st == "ing") return reply(JSONObject().put("done", true))   // 已经在装了，那头接着等
            val f = file(ver, sha)
            dir().listFiles()?.forEach { if (it != f) it.delete() }
            if (f.length() > len) f.delete()
            if (dir().usableSpace < len - f.length() + len + 100_000_000L) return reply(JSONObject().put("err", "空间不够"))
            st = ""; stWhy = ""
            var at = f.length()
            reply(JSONObject().put("at", at))
            FileOutputStream(f, true).use { o ->
                val i = c.getInputStream(); val b = ByteArray(64 * 1024)
                while (at < len) { val n = i.read(b, 0, minOf(len - at, b.size.toLong()).toInt()); if (n < 0) throw IOException("传到一半断了"); o.write(b, 0, n); at += n }
            }
            wrong(f, len, sha, ver)?.let { f.delete(); log(it); return reply(JSONObject().put("err", it)) }
            st = "ing"
            reply(JSONObject().put("ok", true))
            Duo.note("收到第 $ver 版，开始装")
            thread(name = "up-host") { Thread.sleep(300); runCatching { install(f, ver, true) }.onFailure { result("bad", DuoHost.raw(it)) } }
        }
    }

    // ---- 装 ----

    @Volatile private var pack: File? = null
    @Volatile private var packVer = 0
    @Volatile private var viaShell = false
    @Volatile private var far = false      // 替另一台装的（主机），答复交给它来问
    @Volatile private var sid = -1

    /**
     * 先走系统给「App 更新自己」的那条路：安卓 12 起不用人点，也不用无线调试。
     * 系统要人点时，主机有授权就改用 shell 装，不然弹系统的确认框。
     */
    private fun install(f: File, ver: Int, forPeer: Boolean) {
        pack = f; packVer = ver; viaShell = false; far = forPeer; sid = -1
        val p = app.packageName
        runCatching { DuoGate.start() }
        if (DuoGate.await(DuoGate.patience)) runCatching {
            DuoSh.shell("cmd appops set $p REQUEST_INSTALL_PACKAGES allow")
            // 装的时候 Amor 会被结束，由它在外面等着，装好就把 Amor 带回来。装自己的那台，人还在看着才弹到前面
            val back = if (forPeer) "content call --uri content://$p.duo --method back" else if (seen) "am start -n $p/com.fuguang.lueying.MainActivity" else "true"
            DuoSh.shell(loose("i=0; while [ \$i -lt 200 ]; do if cmd package list packages --show-versioncode $p | grep -q \"$p versionCode:$ver\\\$\"; then sleep 2; $back; exit; fi; i=\$((i+1)); sleep 1; done"))
        }
        val pi = app.packageManager.packageInstaller
        pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(p); setSize(f.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        log("开始装第 $ver 版，授权进程${if (DuoGate.ready) "在" else "不在"}")
        pi.openSession(id).use { s ->
            s.openWrite("amor.apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o, 256 * 1024) }; s.fsync(o) }
            val b = Intent(app, UpBack::class.java).setAction(UpBack.SAID)
            sid = id
            s.commit(PendingIntent.getBroadcast(app, id, b, PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)).intentSender)
        }
    }

    /** 在 shell 里脱开跑：Amor 一死，经它开的命令会被一起带走，所以要自成一组。[cmd] 里不能有单引号。 */
    private fun loose(cmd: String) = "trap '' HUP; setsid sh -c '$cmd' </dev/null >/dev/null 2>&1 & echo"

    /** 系统对这次安装的答复。 */
    fun said(i: Intent) {
        val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        if (s == PackageInstaller.STATUS_SUCCESS) return
        val id = i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (id != -1 && id != sid) return   // 前一次撤掉的
        log("系统答复 $s $msg")
        val f = pack
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (far && DuoGate.ready && f != null) {
                viaShell = true
                runCatching { app.packageManager.packageInstaller.abandonSession(id) }
                thread(name = "up-sh") { shell(f, packVer) }
                return
            }
            @Suppress("DEPRECATION") val go = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return result("bad", "系统没让装")
            result("ask", "")
            runCatching { app.startActivity(go) }
            if (!seen) note("更新 Amor", "点一下，再点「更新」", PendingIntent.getActivity(app, 2, go, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            return
        }
        // 撤掉旧的那次也会来一句「中止」，正改走 shell 时不算
        if (viaShell) return
        if (s == PackageInstaller.STATUS_FAILURE_ABORTED) return result("no", "")
        if (s != PackageInstaller.STATUS_FAILURE_STORAGE && DuoGate.ready && f != null) { viaShell = true; thread(name = "up-sh") { shell(f, packVer) }; return }
        result("bad", when (s) {
            PackageInstaller.STATUS_FAILURE_STORAGE -> "空间不够"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "被系统拦下了"
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "和现在装着的对不上"
            else -> "系统没让装"
        })
    }

    /** 用授权进程装。shell 读不到 Amor 自己的目录，先倒到它那边。 */
    private fun shell(f: File, ver: Int) {
        val to = "/data/local/tmp/amor_up.apk"; val out = "/data/local/tmp/amor_up.log"
        try {
            val p = DuoSh.open("shell:head -c ${f.length()} > $to && echo ok")
            try {
                f.inputStream().use { it.copyTo(p.output, 64 * 1024) }; p.output.flush()
                val b = ByteArray(16); if (p.input.read(b) < 2 || b[0] != 'o'.code.toByte()) throw IOException("包没放过去")
            } finally { p.close() }
            log("改用授权进程装第 $ver 版")
            DuoSh.shell(loose("pm install -r $to > $out 2>&1; echo end >> $out; rm -f $to"))
            val end = System.currentTimeMillis() + 120_000
            while (System.currentTimeMillis() < end) {
                Thread.sleep(1000)
                val t = runCatching { DuoSh.shell("cat $out") }.getOrDefault("")
                if (t.endsWith("end")) {
                    if ("Success" in t) return
                    log("授权进程装：" + t.take(300))
                    return result("bad", if ("USER_RESTRICTED" in t) "系统不让装，要在开发者选项里开「USB 安装」" else if ("STORAGE" in t) "空间不够" else "系统没让装")
                }
            }
            result("bad", "系统没有回应")
        } catch (e: Exception) { log("授权进程装：" + DuoHost.raw(e)); result("bad", "系统没让装") }
    }

    private fun result(s: String, w: String) {
        if (far) { st = s; stWhy = w; return }
        when (s) { "ask" -> step = "ask"; "no" -> step = "no"; else -> bad("m", w) }
    }

    // ---- 装完回来 ----

    /** 界面起来时：刚装好这一版就回到更新页。 */
    fun land(ctx: Context): Boolean {
        init(ctx)
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTE)
        val v = sp.getInt("back", 0)
        if (v == 0 || v > mine) return false
        sp.edit().remove("back").remove("front").apply()
        pm = 1f; ps = 1f; step = "done"
        log("第 $mine 版装好了")
        return true
    }

    /** 系统说 Amor 换过版了：主机接着等人连，这台回到前面；弹不出来就发一条通知。 */
    fun replaced(ctx: Context, done: () -> Unit) {
        init(ctx)
        if (Duo.role == "host") DuoHost.sync(app)
        if (sp.getInt("back", 0) != mine) return done()
        val go = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (sp.getBoolean("front", false)) runCatching { app.startActivity(go) }
        main.postDelayed({
            if (!seen) note("Amor 更新好了", "第 $mine 版", PendingIntent.getActivity(app, 3, go, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            done()
        }, 5000)
    }

    private fun note(title: String, text: String, tap: PendingIntent) = runCatching {
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH, "更新", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(NOTE, android.app.Notification.Builder(app, CH).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text).setContentIntent(tap).setAutoCancel(true).build())
    }

    // ---- 诊断 ----

    @Synchronized private fun log(s: String) { sp.edit().putString("log", (sp.getString("log", "") + SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date()) + "  " + s + "\n").takeLast(3000)).apply() }
    fun diag(): String = "${Build.MANUFACTURER} ${Build.MODEL} · 安卓 ${Build.VERSION.RELEASE} · ${Build.DISPLAY}\n第 $mine 版，新版 ${rel?.ver ?: "没查到"}，另一台 $peer，授权进程${if (DuoGate.ready) "在" else "不在"}，能装应用：${app.packageManager.canRequestPackageInstalls()}\n" + sp.getString("log", "").orEmpty().trim()
}

/** 系统的两种来信：安装的答复；Amor 换过版了。 */
class UpBack : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        AmorUp.init(ctx)
        if (i.action == SAID) AmorUp.said(i)
        else if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) { val p = goAsync(); AmorUp.replaced(ctx) { runCatching { p.finish() } } }
    }
    companion object { const val SAID = "com.fuguang.lueying.UP_SAID" }
}
