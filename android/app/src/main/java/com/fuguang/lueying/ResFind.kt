package com.fuguang.lueying

import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

/**
 * 找这一页的资源（右下角那颗胶囊，原型 2K82qr3ar6HdMqLgn7m3E9）：点一下才找，换页就清空。
 * 三处合起来：yt-dlp 认得的整页视频、嗅探到的视频（Sniffer）、网页里指向文件的链接。
 */
object ResFind {
    /** 一行。[sizes]：yt-dlp 给的各档大小。 */
    class Res(val name: String, val media: Sniffer.Media, val yt: YtDlp.Info? = null) {
        /** 要先选清晰度的：整页视频、分段的、画面声音分开的。 */
        val pick get() = media.kind != "file"
        val type get() = if (pick) "vid" else FileName.kind(FileName.ext(name)).let { if (it == "file" && media.mime.startsWith("video")) "vid" else it }
    }

    /** 0 还没找 · 1 在找 · 2 找到了 · 3 没找到（1.8 秒后回到 0） */
    var phase by mutableIntStateOf(0)
    val items = mutableStateListOf<Res>()
    /** 这一页里已经点了下载的：网址 → 那一条下载。 */
    val got = mutableStateMapOf<String, Dl>()
    /** 链接的大小：问网站要的，问不到就没有。 */
    val sizes = mutableStateMapOf<String, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var run = 0
    private var page = ""

    /** 换页了。同一页里只变 # 后面的不算。 */
    fun reset(u: String) {
        val k = u.substringBefore('#')
        if (k == page) return
        page = k; clear()
    }
    /** 刷新、关掉浏览器：不管网址变没变都重来。 */
    fun clear() { run++; phase = 0; items.clear(); got.clear(); sizes.clear() }

    fun find(web: WebView?, title: String, vsite: Boolean) {
        if (phase == 1 || phase == 2 || web == null) return
        val id = ++run; phase = 1
        val url = web.url.orEmpty(); val ua = web.settings.userAgentString.orEmpty()
        val t0 = System.currentTimeMillis()
        scope.launch {
            // <video> 的地址再认一遍：有的页面是点了播放才有
            Sniffer.fromPage(js(web, Sniffer.PROBE), url)
            val links = Sniffer.links(js(web, Sniffer.LINKS), url, ua)
            delay(60)
            if (id != run) return@launch
            val seen = Sniffer.found.toList()
            val name = title.ifBlank { FileName.host(url) }
            val videos = seen.mapIndexed { i, m ->
                val e = if (m.kind == "file") FileName.ext(FileName.fromUrl(m.url)).ifBlank { "mp4" } else "mp4"
                Res(FileName.safe(name.take(70) + (if (seen.size > 1) " ${i + 1}" else "") + "." + e), m)
            }.map { r -> if (r.media.kind == "file") Res(r.name, r.media.copy(name = r.name)) else r }
            val mine = videos + links.filter { l -> seen.none { it.url == l.url } }.map { Res(it.name, it) }
            // yt-dlp 要好几秒：像是有视频、或者别处什么都没找到时才问它
            val ask = if (url.startsWith("http") && (vsite || seen.isNotEmpty() || mine.isEmpty())) async {
                runCatching { YtDlp.info(url, seen.firstOrNull()?.headers.orEmpty()) }.getOrNull()?.let { info ->
                    Res(FileName.safe(info.title.ifBlank { name }.take(70) + ".mp4"), Sniffer.Media("ytdlp", url, headers = seen.firstOrNull()?.headers.orEmpty(), page = url), info)
                }
            } else null
            val whole = ask?.let { a -> withTimeoutOrNull(if (mine.isEmpty()) 40_000L else 9_000L) { a.await() } }
            // 转圈至少转 600ms，不然一闪而过
            delay((600 - (System.currentTimeMillis() - t0)).coerceAtLeast(0))
            if (id != run) return@launch
            items.clear(); items.addAll(listOfNotNull(whole) + mine)
            if (items.isEmpty()) { phase = 3; delay(1800); if (id == run) phase = 0; return@launch }
            phase = 2
            // 嗅探到的视频也要问：好几个同名的，靠大小才分得出哪个是正片
            val ask2 = items.filter { !it.pick }.map { it.media }
            ask2.forEach { m -> if (m.size > 0) sizes[m.url] = m.size }
            launch { measure(ask2.filter { it.size <= 0 }, id) }
            // 等得久的那一个晚到：补在最前面
            if (whole == null && ask != null) ask.await()?.let { if (id == run) items.add(0, it) }
        }
    }

    private suspend fun js(web: WebView, code: String): String? = withTimeoutOrNull(3000) { suspendCancellableCoroutine { k -> web.evaluateJavascript(code) { if (k.isActive) k.resume(it) } } }

    /** 问前 24 个有多大（先 HEAD，不给就只要第 1 个字节看 Content-Range；4 秒不回就算了）。 */
    private suspend fun measure(links: List<Sniffer.Media>, id: Int) {
        links.take(24).chunked(6).forEach { some ->
            if (id != run) return
            some.map { m -> scope.async { m.url to withContext(Dispatchers.IO) { head(m) } } }.awaitAll().forEach { (u, n) -> if (id == run && n > 0) sizes[u] = n }
        }
    }

    private fun head(m: Sniffer.Media): Long = ask(m, true).takeIf { it > 0 } ?: ask(m, false)

    /** 很多视频服务器不理 HEAD（405、403，或者不给长度），这时用 Range: bytes=0-0 问，总大小在 Content-Range 斜杠后面。 */
    private fun ask(m: Sniffer.Media, head: Boolean): Long = runCatching {
        val c = URL(m.url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = if (head) "HEAD" else "GET"; c.connectTimeout = 4000; c.readTimeout = 4000
            m.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            android.webkit.CookieManager.getInstance().getCookie(m.url)?.let { c.setRequestProperty("Cookie", it) }
            if (!head) c.setRequestProperty("Range", "bytes=0-0")
            val code = c.responseCode
            if (c.contentType?.startsWith("text/html") == true) 0L
            else if (code == 206) c.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: 0L
            else if (code == 200) c.contentLengthLong   // 不认 Range 的也会先报整个长度，读到就断开
            else 0L
        } finally { c.disconnect() }
    }.getOrDefault(0L)
}
