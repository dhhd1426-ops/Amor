package com.fuguang.lueying

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 一个下载。state：0 排队 · 1 在下 · 2 合成 · 3 好了 · 4 没成 · 5 暂停 · 6 等 Wi-Fi */
class Dl(
    val id: String, val title: String, val media: Sniffer.Media, val quality: String, val variant: String?,
    val audioOnly: Boolean, val gallery: Boolean, val wifiOnly: Boolean, val at: Long = System.currentTimeMillis(),
) {
    var state by mutableIntStateOf(0)
    var done by mutableLongStateOf(0)
    var total by mutableLongStateOf(-1)
    var frac by mutableFloatStateOf(0f)
    var speed by mutableLongStateOf(0)
    var error by mutableStateOf("")
    var out by mutableStateOf("")      // 好了以后：content:// 或文件路径
    var file by mutableStateOf("")     // 存下来的文件名（带后缀）
    var main by mutableStateOf("")     // 磁力：下好以后 out 指的那个文件的真名（name 显示的是种子标题，不一定带后缀）
    var note by mutableStateOf("")     // 磁力：几个人在传 / 核对已下的部分 / 正在存进相册
    var job: Job? = null

    /** 显示用的名字：存好了就是文件名；没存好时，点的是文件就用它的名字，网页里认出的视频用网页标题。 */
    val name: String get() = file.ifBlank { media.name.ifBlank { if (media.kind == "file" && !media.mime.startsWith("video")) FileName.fromUrl(media.url).ifBlank { title } else title } }
    /** 认类型、打开、分享用的名字。 */
    val realName: String get() = main.ifBlank { name }
    /** app / zip / doc / mus / vid / pic / file（FileName.kind）：图标、按钮、下载页的分类照它来。磁力没下完前先当视频，好边下边看。 */
    val type: String get() = when {
        audioOnly -> "mus"
        media.kind == "magnet" -> if (state == 3 && main.isNotBlank()) FileName.kind(FileName.ext(main)) else "vid"
        else -> FileName.kind(FileName.ext(name)).let { if (it == "file" && (media.kind in setOf("ytdlp", "hls", "dash") || media.mime.startsWith("video"))) "vid" else it }
    }
    val plays: Boolean get() = type == "vid" || type == "mus"
}

/**
 * 下载（内置浏览器）：整段文件多线程分块下；m3u8 分段并发下、解开 AES-128、按顺序拼好再转成 mp4；
 * 画面和声音分开的（B 站 m4s）各自下完合成一个文件（Remux：先 ffmpeg，再 MediaMuxer，合完自己放一下确认能看）。加了版权保护（DRM）的不下。
 * 整个的文件原样存，名字和后缀由 FileName 定。
 * 在后台走：有在下的就开着前台服务，通知栏有进度；切页面、关浏览器都接着下。暂停后再继续，下过的不重下。
 */
object Downloads {
    var open by mutableStateOf(false)
    val list = mutableStateListOf<Dl>()
    val running: Int get() = list.count { it.state in setOf(0, 1, 2, 6) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    private var prefs: Prefs? = null
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"

    /** 读过一次了：换主题、换图标时页面重建会再走一遍 init（进程还在），不能再读一遍，不然每条下载多一份、下载页的列表 key 重复直接闪退；正在下的也会被旧记录顶掉。 */
    private var loaded = false

    fun init(ctx: Context, p: Prefs) {
        app = ctx.applicationContext; prefs = p
        if (loaded) return
        loaded = true
        Torrent.init(File(app.filesDir, "torrent"))
        com.xunlei.downloadlib.XLDownloadManager.ctx = app
        runCatching {
            val a = JSONArray(p.string("downloads") ?: return@runCatching)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                // 以前已经存成两份的：同一个 id 只留第一份
                if (list.any { it.id == o.optString("id") }) continue
                val hs = o.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { k -> h.optString(k) } }.orEmpty()
                val m = Sniffer.Media(o.optString("kind"), o.optString("url"), o.optString("audio").ifEmpty { null }, headers = hs, page = o.optString("page"), mime = o.optString("mime"), name = o.optString("name"), alts = o.optJSONArray("alts")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())
                list += Dl(o.getString("id"), o.optString("title"), m, o.optString("quality"), o.optString("variant").ifEmpty { null }, o.optBoolean("audioOnly"), o.optBoolean("gallery"), o.optBoolean("wifi"), o.optLong("at")).also {
                    it.out = o.optString("out"); it.file = o.optString("file"); it.main = o.optString("main"); it.total = o.optLong("total")
                    if (o.optInt("state", 3) == 3) { it.state = 3; it.done = it.total; it.frac = 1f }
                    else { it.state = 5; it.done = o.optLong("done"); it.frac = o.optDouble("frac", 0.0).toFloat() }
                }
            }
        }
        // 以前下好的磁力没记真名：到存的地方查一次，补上
        val old = list.filter { it.media.kind == "magnet" && it.state == 3 && it.main.isBlank() && it.out.isNotEmpty() }
        if (old.isNotEmpty()) scope.launch {
            val names = old.map { it to storedName(it) }
            withContext(Dispatchers.Main) { names.forEach { (d, n) -> d.main = n }; save() }
        }
    }

    /** 存好的那份叫什么；查不到是空串。 */
    private fun storedName(d: Dl): String = runCatching {
        if (d.out.startsWith("content://")) app.contentResolver.query(Uri.parse(d.out), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        else File(d.out).name.removePrefix("${d.id}-")
    }.getOrNull().orEmpty()

    private fun save() {
        val a = JSONArray()
        list.forEach { d ->
            a.put(JSONObject().put("id", d.id).put("title", d.title).put("kind", d.media.kind).put("url", d.media.url).put("audio", d.media.audio ?: "")
                .put("page", d.media.page).put("quality", d.quality).put("audioOnly", d.audioOnly).put("gallery", d.gallery).put("at", d.at).put("out", d.out).put("file", d.file).put("main", d.main).put("total", d.total)
                .put("state", if (d.state == 3) 3 else 5).put("done", d.done).put("frac", d.frac.toDouble()).put("variant", d.variant ?: "").put("wifi", d.wifiOnly)
                .put("headers", JSONObject(d.media.headers)).put("name", d.media.name).put("mime", d.media.mime).put("alts", JSONArray(d.media.alts)))
        }
        prefs?.putString("downloads", a.toString())
    }

    private fun dir() = File(app.filesDir, "downloads").apply { mkdirs() }
    private fun work(d: Dl) = File(app.cacheDir, "dl/${d.id}").apply { mkdirs() }

    /** 这一个视频有哪些清晰度：m3u8 主列表里的几档；别的就一档「原画」。 */
    suspend fun qualities(m: Sniffer.Media): List<Pair<String, String?>> = withContext(Dispatchers.IO) {
        if (m.kind != "hls") return@withContext listOf((if (m.kind == "dash") "当前画质" else "原画") to null)
        runCatching {
            val text = get(m.url, m.headers)
            if (!text.contains("#EXT-X-STREAM-INF")) return@runCatching listOf("原画" to null)
            val lines = text.lines()
            lines.mapIndexedNotNull { i, l ->
                if (!l.startsWith("#EXT-X-STREAM-INF")) return@mapIndexedNotNull null
                val res = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)
                val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0
                val u = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return@mapIndexedNotNull null
                Triple(res?.let { "${it}P" } ?: "${bw / 1000} kbps", resolve(m.url, u.trim()), bw)
            }.sortedByDescending { it.third }.distinctBy { it.first }.map { it.first to it.second }
        }.getOrDefault(listOf("原画" to null))
    }

    fun start(act: Activity?, title: String, m: Sniffer.Media, quality: String, variant: String?, audioOnly: Boolean, gallery: Boolean, wifiOnly: Boolean): Dl {
        // 一次下好几个（网盘一批）会落在同一毫秒：id 撞了下载页就闪退，撞了就往后挪
        var t = System.currentTimeMillis()
        while (list.any { it.id == t.toString(36) }) t++
        val d = Dl(t.toString(36), title.ifBlank { "视频" }.take(60), m, quality, variant, audioOnly, gallery, wifiOnly)
        list.add(0, d); save()
        // 通知栏进度：安卓 13 起要先问一声
        if (act != null && android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(act, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) ActivityCompat.requestPermissions(act, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 71)
        run(d)
        return d
    }

    fun pause(d: Dl) { if (d.media.kind == "ytdlp") YtDlp.stop(d.id); d.job?.cancel(); d.state = 5; d.speed = 0; save() }
    fun resume(d: Dl) { if (d.state == 5 || d.state == 4) run(d) }
    /** 删完的一句提示（相册那份删不掉时）；下载页底下浮出来。 */
    var note by mutableStateOf<String?>(null)

    /**
     * 删干净：正在放的先停；下载停下后等它真停了（线程、yt-dlp 进程不再写）再删临时文件夹；
     * 成品在相册的删相册那份，在 App 里的删文件。相册那份删不掉（重装过 App 就不归它管了）就如实说。
     */
    fun delete(d: Dl) {
        if (DlPlay.id == d.id) DlPlay.close()
        if (d.media.kind == "ytdlp") YtDlp.stop(d.id)
        val job = d.job
        job?.cancel(); list.remove(d); save()
        scope.launch { runCatching { job?.join() }; delay(600); runCatching { work(d).deleteRecursively() } }
        val gone = when {
            d.out.startsWith("content://") -> { val u = Uri.parse(d.out); runCatching { app.contentResolver.delete(u, null, null) }; missing(u) }
            d.out.isNotEmpty() -> File(d.out).let { it.delete(); !it.exists() }
            else -> true
        }
        if (!gone) note = "相册里那份删不掉，要到相册里自己删"
    }

    internal fun missing(u: Uri): Boolean = runCatching {
        app.contentResolver.query(u, arrayOf(android.provider.MediaStore.MediaColumns._ID), null, null, null)?.use { it.count == 0 } ?: true
    }.getOrDefault(true)

    /** 播放 / 分享用的地址。 */
    fun uri(d: Dl): Uri? = when {
        d.out.startsWith("content://") -> Uri.parse(d.out)
        d.out.isNotEmpty() -> runCatching { androidx.core.content.FileProvider.getUriForFile(app, app.packageName + ".files", File(d.out)) }.getOrNull()
        else -> null
    }

    private fun run(d: Dl) {
        d.error = ""; d.state = 0
        runCatching { ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java)) }
        d.job = scope.launch {
            try {
                while (d.wifiOnly && !wifi()) { d.state = 6; delay(10_000) }
                d.state = 1
                val w = work(d)
                // yt-dlp 认得的网站：交给它（它自己合成、转好格式）
                if (d.media.kind == "ytdlp") {
                    val f = YtDlp.download(d.id, d.media.url, d.media.headers, d.variant?.toIntOrNull() ?: 0, d.audioOnly, w) { p, line ->
                        d.frac = p * .97f
                        Regex("at\\s+([\\d.]+)\\s*([KMG]i?B)/s").find(line)?.let { m -> val v = m.groupValues[1].toDoubleOrNull() ?: 0.0
                            d.speed = (v * when (m.groupValues[2].first()) { 'G' -> 1073741824.0; 'M' -> 1048576.0; else -> 1024.0 }).toLong() }
                        Regex("of\\s+~?\\s*([\\d.]+)\\s*([KMG]i?B)").find(line)?.let { m -> val v = m.groupValues[1].toDoubleOrNull() ?: 0.0
                            d.total = (v * when (m.groupValues[2].first()) { 'G' -> 1073741824.0; 'M' -> 1048576.0; else -> 1024.0 }).toLong(); d.done = (d.total * p).toLong() }
                        if (line.contains("[Merger]") || line.contains("[ExtractAudio]")) d.state = 2
                    }
                    d.state = 2; d.speed = 0
                    d.total = f.length(); d.done = d.total; d.frac = 1f
                    d.out = place(d, f); runCatching { w.deleteRecursively() }; d.state = 3
                    withContext(Dispatchers.Main) { save() }
                    return@launch
                }
                // 磁力 / 种子：只下选中的文件，下完存好（视频进相册，别的进「下载」文件夹）
                if (d.media.kind == "magnet") {
                    // 先交给迅雷（国内的人和加速服务器都在它那张网里）；迅雷不肯下、下不动，再换 libtorrent
                    var files: List<Pair<File, String>>? = null
                    if (Thunder.ok() && !File(w, "bt-only").exists()) try {
                        val bytes = Torrent.metaBytes(d, w)
                        files = Thunder.download(d, w, bytes) { done, total, sp, line ->
                            d.done = done; d.total = total; d.speed = sp; d.frac = if (total > 0) done.toFloat() / total else 0f; d.note = line
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e
                    } catch (e: Throwable) {
                        // 迅雷不肯下、下不动、本机库出问题：都换回 libtorrent，不让 App 崩
                        File(w, "bt-only").writeText(e.toString()); d.note = (if (e is Thunder.Fallback) e.message else "迅雷出错") + "，换普通 BT"
                    }
                    if (files == null) files = Torrent.download(d, w) { st ->
                        d.total = st.totalWanted(); d.done = st.totalWantedDone(); d.speed = st.downloadPayloadRate().toLong()
                        d.frac = if (d.total > 0) d.done.toFloat() / d.total else 0f
                        d.note = Torrent.line(st)
                    }
                    if (files.isEmpty()) error("下完了，但没找到文件")
                    val saved: List<Pair<File, String>> = files
                    d.state = 2; d.speed = 0; d.note = "正在存进相册…"
                    // 点「打开」开哪个：第一个视频；没有视频就最大的那个（存完原文件就删了，大小要先量）
                    val lead = saved.indexOfFirst { Torrent.ext(it.second) in Torrent.VIDEO }.takeIf { it >= 0 } ?: saved.indices.maxBy { saved[it].first.length() }
                    val outs = saved.map { (f, name) -> if (Torrent.isMedia(name)) place(d, f, name) else placeFile(d, f, name) }
                    d.out = outs[lead]
                    d.file = ""; d.main = FileName.safe(saved[lead].second.substringAfterLast('/'))
                    d.total = saved.sumOf { it.first.length().coerceAtLeast(0) }.takeIf { it > 0 } ?: d.total; d.done = d.total; d.frac = 1f; d.note = ""
                    runCatching { w.deleteRecursively() }; d.state = 3
                    withContext(Dispatchers.Main) { save() }
                    return@launch
                }
                // 网盘里的一个文件（PanStore 拿好了地址和请求头）：原样下，不转格式；视频声音进相册，别的进「下载」
                if (d.media.kind == "pan") {
                    val name = d.media.name.ifBlank { d.title }
                    // 网盘：分块多路一起下（网盘按连接限速；百度普通账号只开一路）；不支持分段才走普通的
                    // PikPak：16 路只跑到节点带宽的一半（实测 8 MB/s 对 150 Mbps），开到 32 路；它嫌多会回 403 / 429，路数自己降
                    val lanes = PanBaiduLocate.lanes(d.media.url) ?: if ("pikpak" in FileName.host(d.media.url)) 32 else 16
                    val got = PanFetch.run(d, listOf(d.media.url) + d.media.alts, File(w, "a.bin"), lanes) { u, hh, r -> open(u, hh, r) }
                        ?: file(d, d.media.url, File(w, "a.bin"), share = 1f, base = 0f)
                    d.state = 2; d.speed = 0
                    d.total = got.length(); d.done = d.total; d.frac = 1f
                    d.out = if (d.gallery && Torrent.isMedia(name)) place(d, got, name) else placeFile(d, got, name)
                    runCatching { w.deleteRecursively() }; d.state = 3
                    withContext(Dispatchers.Main) { save() }
                    return@launch
                }
                val got: File = when (d.media.kind) {
                    "hls" -> hls(d, w)
                    "dash" -> dash(d, w)
                    else -> file(d, d.media.url, File(w, "a.bin"), share = 1f, base = 0f)
                }
                // 整个的文件：是什么就存成什么，不改格式（以前视频声音一律改名成 .mp4）。视频声音进相册，别的进「下载」文件夹
                if (d.media.kind == "file" && !d.audioOnly) {
                    val m = d.media
                    val want = m.name.ifBlank { if (m.mime.startsWith("video")) d.title else FileName.pick(null, m.url, m.mime) }
                    if (FileName.isPage(want, got)) { w.deleteRecursively(); error("网站给的是网页，不是文件，可能要先登录") }
                    val name = FileName.settle(want, m.mime, got)
                    d.state = 2; d.speed = 0; d.note = "正在存…"
                    d.total = got.length(); d.done = d.total; d.frac = 1f
                    d.out = if (Torrent.isMedia(name)) place(d, got, name) else placeFile(d, got, name)
                    d.note = ""; runCatching { w.deleteRecursively() }; d.state = 3
                    withContext(Dispatchers.Main) { save() }
                    return@launch
                }
                d.state = 2; d.speed = 0
                val ext = if (d.audioOnly) "m4a" else if (got.name.endsWith(".ts")) "ts" else "mp4"
                val final = File(w, "out.$ext")
                when {
                    d.audioOnly -> Remux.pack(app, listOf(got to "audio/"), final)
                    d.media.kind == "dash" -> got.renameTo(final)
                    d.media.kind == "hls" && got.name.endsWith(".ts") -> if (!runCatching { Remux.pack(app, listOf(got to ""), File(w, "out.mp4")) }.isSuccess) got.renameTo(final) else { got.delete() }
                    else -> got.renameTo(final)
                }
                val result = File(w, "out.mp4").takeIf { it.exists() && !d.audioOnly } ?: final
                d.total = result.length(); d.done = d.total; d.frac = 1f
                d.out = place(d, result)
                runCatching { w.deleteRecursively() }
                d.state = 3
                withContext(Dispatchers.Main) { save() }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                d.error = e.message?.take(60) ?: "没下成"; d.state = 4; d.speed = 0
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) { save() }
            }
        }
    }

    /** 放到最后的地方：存到相册（Movies/Amor 或 Music/Amor），或者留在 App 里。 */
    private fun place(d: Dl, f: File, named: String? = null): String {
        val name = FileName.safe(named ?: (d.title + "." + f.extension))
        d.file = name
        if (d.gallery) runCatching {
            val mime = Torrent.mime(name)
            val audio = mime.startsWith("audio")
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/Amor")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val col = if (audio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val uri = app.contentResolver.insert(col, cv)!!
            app.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o, 1 shl 16) } }
            cv.clear(); cv.put(MediaStore.MediaColumns.IS_PENDING, 0); app.contentResolver.update(uri, cv, null, null)
            f.delete()
            return uri.toString()
        }
        val dst = File(dir(), "${d.id}-$name")
        if (!f.renameTo(dst)) { f.copyTo(dst, true); f.delete() }
        return dst.absolutePath
    }

    private fun placeFile(d: Dl, f: File, named: String): String {
        val name = FileName.safe(named)
        d.file = name
        return runCatching {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, Torrent.mime(name))
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Amor")
            }
            val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)!!
            app.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o, 1 shl 16) } }
            f.delete(); uri.toString()
        }.getOrElse { val dst = File(dir(), "${d.id}-$name"); f.copyTo(dst, true); f.delete(); dst.absolutePath }
    }

    private fun wifi(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    // ———— 网络 ————

    private fun open(url: String, h: Map<String, String>, range: String? = null): HttpURLConnection {
        var u = url; var hops = 0
        while (true) {
            val c = (URL(u).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = false
                setRequestProperty("User-Agent", h.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: UA)
                h.forEach { (k, v) -> if (!k.equals("User-Agent", true) && !k.equals("Range", true)) setRequestProperty(k, v) }
                CookieManager.getInstance().getCookie(u)?.let { setRequestProperty("Cookie", it) }
                if (range != null) setRequestProperty("Range", range)
            }
            val code = c.responseCode
            if (code in 300..399 && hops < 6) { val loc = c.getHeaderField("Location"); c.disconnect(); u = resolve(u, loc ?: error("跳转没给地址")); hops++; continue }
            if (code == 403 || code == 401) { c.disconnect(); error("网站不让下（$code），可能要先登录") }
            if (code == 404) { c.disconnect(); error("地址失效了（404），回网页重新点一次") }
            if (code !in 200..299) { c.disconnect(); error("出错了（$code）") }
            return c
        }
    }

    private fun get(url: String, h: Map<String, String>): String = open(url, h).let { c -> try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() } }
    private fun bytes(url: String, h: Map<String, String>): ByteArray = open(url, h).let { c -> try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() } }

    private fun resolve(base: String, u: String): String = runCatching { URL(URL(base), u).toString() }.getOrDefault(u)

    /** 速度：每秒算一次。 */
    private class Meter(val d: Dl) { val n = AtomicLong(); var t0 = System.currentTimeMillis(); var b0 = 0L
        fun add(k: Long) { val v = n.addAndGet(k); val t = System.currentTimeMillis(); if (t - t0 >= 1000) { d.speed = (v - b0) * 1000 / (t - t0); b0 = v; t0 = t } } }

    /** 整段文件：支持分块就 4 块一起下（大于 8 MB 时），不支持就一条下；暂停后接着下。share/base：这一段在总进度里占多少。 */
    private suspend fun file(d: Dl, url: String, dst: File, share: Float, base: Float): File = withContext(Dispatchers.IO) {
        val h = d.media.headers
        val probe = open(url, h, "bytes=0-")
        val len = probe.getHeaderField("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: probe.contentLengthLong
        val ranges = probe.responseCode == 206
        probe.disconnect()
        val meter = Meter(d)
        if (ranges && len > 8L * 1024 * 1024) {
            val parts = 4; val step = len / parts
            RandomAccessFile(dst, "rw").use { it.setLength(len) }
            val doneParts = AtomicLong(0)
            (0 until parts).map { i ->
                async {
                    val from = i * step; val to = if (i == parts - 1) len - 1 else (i + 1) * step - 1
                    val mark = File(dst.parentFile, "${dst.name}.p$i")
                    var at = mark.takeIf { it.exists() }?.readText()?.toLongOrNull() ?: from
                    doneParts.addAndGet(at - from)
                    if (at > to) return@async
                    val c = open(url, h, "bytes=$at-$to")
                    try {
                        RandomAccessFile(dst, "rw").use { raf ->
                            raf.seek(at)
                            c.inputStream.use { ins ->
                                val buf = ByteArray(1 shl 16)
                                while (true) {
                                    ensureActive()
                                    val n = ins.read(buf); if (n < 0) break
                                    raf.write(buf, 0, n); at += n; meter.add(n.toLong())
                                    val all = doneParts.addAndGet(n.toLong())
                                    d.done = all; d.total = len; d.frac = base + share * all / len
                                    if (at % (1 shl 20) < n) mark.writeText("$at")
                                }
                            }
                        }
                    } finally { c.disconnect(); mark.writeText("$at") }
                }
            }.awaitAll()
        } else {
            var have = if (dst.exists()) dst.length() else 0L
            val c = open(url, h, if (have > 0 && ranges) "bytes=$have-" else null)
            if (c.responseCode != 206) have = 0
            try {
                java.io.FileOutputStream(dst, have > 0).use { o ->
                    c.inputStream.use { ins ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            ensureActive()
                            val n = ins.read(buf); if (n < 0) break
                            o.write(buf, 0, n); have += n; meter.add(n.toLong())
                            d.done = have; d.total = len; d.frac = if (len > 0) base + share * have / len else base
                        }
                    }
                }
            } finally { c.disconnect() }
        }
        dst
    }

    /** m3u8：选好那一档 → 分段并发下（6 条）→ 解开 AES-128 → 按顺序拼起来。 */
    private suspend fun hls(d: Dl, w: File): File = withContext(Dispatchers.IO) {
        val h = d.media.headers
        var listUrl = d.variant ?: d.media.url
        var text = get(listUrl, h)
        if (text.contains("#EXT-X-STREAM-INF")) {   // 没选档：拿最高的一档
            val lines = text.lines()
            val best = lines.mapIndexedNotNull { i, l -> if (l.startsWith("#EXT-X-STREAM-INF")) (Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0) to lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } else null }
                .filter { it.second != null }.maxByOrNull { it.first } ?: error("列表是空的")
            listUrl = resolve(listUrl, best.second!!.trim()); text = get(listUrl, h)
        }
        if (Regex("METHOD=SAMPLE-AES|KEYFORMAT=\"com\\.(widevine|apple|microsoft)|urn:uuid:").containsMatchIn(text)) error("这个视频有版权保护，下不了")
        class Seg(val i: Int, val url: String, val key: String?, val iv: ByteArray?)
        val segs = ArrayList<Seg>()
        var key: String? = null; var iv: ByteArray? = null; var map: String? = null
        var seq = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        text.lines().forEach { raw ->
            val l = raw.trim()
            when {
                l.startsWith("#EXT-X-KEY") -> {
                    val m = Regex("METHOD=([A-Z0-9-]+)").find(l)?.groupValues?.get(1)
                    key = if (m == "AES-128") resolve(listUrl, Regex("URI=\"([^\"]+)\"").find(l)!!.groupValues[1]) else null
                    iv = Regex("IV=0[xX]([0-9a-fA-F]+)").find(l)?.groupValues?.get(1)?.let { hex -> hex.padStart(32, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray() }
                }
                l.startsWith("#EXT-X-MAP") -> map = Regex("URI=\"([^\"]+)\"").find(l)?.groupValues?.get(1)?.let { resolve(listUrl, it) }
                l.isNotEmpty() && !l.startsWith("#") -> {
                    val segIv = iv ?: ByteArray(16).also { b -> var s = seq; for (k in 15 downTo 8) { b[k] = (s and 0xff).toByte(); s = s shr 8 } }
                    segs += Seg(segs.size, resolve(listUrl, l), key, if (key != null) segIv else null); seq++
                }
            }
        }
        if (segs.isEmpty()) error("列表里没有分段")
        val keys = HashMap<String, ByteArray>()
        val sem = Semaphore(6); val meter = Meter(d); val got = AtomicLong(segs.count { File(w, "s${it.i}").exists() }.toLong())
        d.total = -1
        segs.map { s ->
            async {
                val f = File(w, "s${s.i}")
                if (f.exists()) return@async
                sem.withPermit {
                    var tries = 0
                    while (true) {
                        ensureActive()
                        try {
                            var b = bytes(s.url, h)
                            if (s.key != null) {
                                val k = synchronized(keys) { keys[s.key] } ?: bytes(s.key, h).also { synchronized(keys) { keys[s.key] = it } }
                                b = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), IvParameterSpec(s.iv)) }.doFinal(b)
                            }
                            File(w, "s${s.i}.part").apply { writeBytes(b); renameTo(f) }
                            meter.add(b.size.toLong()); d.done += b.size
                            d.frac = got.incrementAndGet().toFloat() / segs.size * .95f
                            break
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (++tries >= 3) throw e; delay(800L * tries) }
                    }
                }
            }
        }.awaitAll()
        val out = File(w, if (map != null) "joined.mp4" else "joined.ts")
        out.outputStream().buffered(1 shl 16).use { o ->
            map?.let { o.write(bytes(it, h)) }
            segs.forEach { s -> File(w, "s${s.i}").inputStream().use { it.copyTo(o) } }
        }
        segs.forEach { File(w, "s${it.i}").delete() }
        out
    }

    /** 画面 + 声音分开的：各下各的，再合成一个 mp4。 */
    private suspend fun dash(d: Dl, w: File): File {
        val a = d.media.audio ?: error("没找到声音那一轨")
        if (d.audioOnly) return file(d, a, File(w, "a.m4s"), 1f, 0f)
        val v = file(d, d.media.url, File(w, "v.m4s"), .8f, 0f)
        val au = file(d, a, File(w, "a.m4s"), .2f, .8f)
        val out = File(w, "merged.mp4")
        Remux.pack(app, listOf(v to "video/", au to "audio/"), out)
        v.delete(); au.delete()
        return out
    }
}
