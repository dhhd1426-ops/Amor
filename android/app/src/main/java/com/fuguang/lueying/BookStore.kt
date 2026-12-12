package com.fuguang.lueying

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 书源和下下来的书（引擎在 BsCore / BsRule / BsWeb）：
 * - 书源存在 files/booksources.json（Legado 导出的格式原样，多一个 enabled）；
 * - 仓库是几份公开的书源合集，「加入」= 整份导入；
 * - 书一本一个文件夹 files/books/<id>/：meta.json、toc.json、c/<章号>.txt，断了能接着下；
 * - 导出 txt / epub 存到 下载/浮光掠影。
 */
/**
 * 书源那边会卡住线程的一步（连接、读网页）：外面一取消（点了停止、超时）就把连接掐断，不等它自己超时。
 * 光靠 runInterruptible 打断线程不够：卡在 socket 上的读写不认打断。
 */
private suspend fun <T> held(block: () -> T): T = coroutineScope {
    val ab = BsAbort()
    val watch = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { ab.kill() } }
    try { runInterruptible { BsAbort.now.set(ab); try { block() } finally { BsAbort.now.set(null) } } } finally { watch.cancel() }
}

object BookStore {
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val io = Mutex()

    fun init(ctx: Context) {
        app = ctx.applicationContext
        threads = prefs().getInt("threads", 8).coerceIn(1, 64)
        scope.launch { loadBooks(); runCatching { load() } }
    }

    // ───────── 书源 ─────────

    /** 书源页上的一行：只放界面要的几样；整份 JSON 在 [srcs] 里。 */
    class Row(val url: String, val name: String, val host: String, val group: String, on: Boolean) { var on by mutableStateOf(on) }

    val rows = mutableStateListOf<Row>()
    private val srcs = LinkedHashMap<String, BsSource>()
    var loaded by mutableStateOf(false); private set
    /** 刚加进来的书源：书源页打开时亮一下。 */
    var fresh by mutableStateOf<Set<String>>(emptySet())

    private fun srcFile() = File(app.filesDir, "booksources.json")

    suspend fun load() = io.withLock {
        if (loaded) return@withLock
        withContext(Dispatchers.IO) {
            val arr = runCatching { JSONArray(srcFile().readText()) }.getOrNull() ?: JSONArray()
            var list = jsonArr(arr).map { BsSource(it) }.filter { it.bookSourceUrl.isNotEmpty() }
            // 内置番茄书源只装一次：标记文件在就不再装（用户删了不回来）
            val seed = File(app.filesDir, "booksources.fanqie")
            val seeding = !seed.exists()
            if (seeding && list.none { it.bookSourceUrl == BsFanqie.URL }) list = listOf(BsSource(BsFanqie.json())) + list
            withContext(Dispatchers.Main) {
                srcs.clear(); rows.clear()
                list.forEach { s -> srcs[s.bookSourceUrl] = s; rows.add(Row(s.bookSourceUrl, s.bookSourceName, host(s.bookSourceUrl), group(s), s.json.optBoolean("enabled", true))) }
                loaded = true
            }
            if (seeding) { saveSources(); seed.writeText("1") }
        }
    }

    private fun host(u: String) = runCatching { java.net.URL(u.substringBefore("#").substringBefore(",{")).host.removePrefix("www.") }.getOrDefault(u).take(40)

    private fun group(s: BsSource) = if (s.bookSourceUrl == BsFanqie.URL) "内置" else s.groupName

    private suspend fun saveSources() {
        // 先在主线程把当前这一份抄下来（测试书源时会一边删一边存），再去写盘
        val snap = withContext(Dispatchers.Main) { val on = rows.associate { it.url to it.on }; srcs.values.map { it.json to (on[it.bookSourceUrl] ?: true) } }
        withContext(Dispatchers.IO) {
            val arr = JSONArray()
            snap.forEach { (j, on) -> arr.put(JSONObject(j.toString()).put("enabled", on)) }
            val tmp = File(app.filesDir, "booksources.json.tmp")
            tmp.writeText(arr.toString())
            tmp.renameTo(srcFile())
        }
    }

    fun source(url: String): BsSource? = srcs[url]
    fun enabled(): List<BsSource> { val on = rows.filter { it.on }.map { it.url }.toSet(); return srcs.values.filter { it.bookSourceUrl in on } }
    fun count() = rows.size
    fun onCount() = rows.count { it.on }

    fun toggle(r: Row) { r.on = !r.on; scope.launch { saveSources() } }

    fun remove(r: Row) {
        rows.remove(r); srcs.remove(r.url); BsJs.forget(r.url)
        scope.launch { saveSources() }
    }

    /** 多选里的「启用」「停用」，和组头上的整组开关。 */
    fun setOn(urls: Collection<String>, on: Boolean) {
        val set = urls.toSet()
        rows.forEach { if (it.url in set) it.on = on }
        scope.launch { saveSources() }
    }

    /** 批量删掉的那些：原来排第几、哪一行、整份书源，「撤销」时照原位放回去。 */
    class Cut(val at: List<Triple<Int, Row, BsSource>>)

    fun removeAll(urls: Collection<String>): Cut {
        val set = urls.toSet()
        val at = rows.withIndex().filter { it.value.url in set }.mapNotNull { v -> srcs[v.value.url]?.let { Triple(v.index, v.value, it) } }
        rows.removeAll { it.url in set }
        set.forEach { srcs.remove(it); BsJs.forget(it) }
        scope.launch { saveSources() }
        return Cut(at)
    }

    fun restore(c: Cut) {
        c.at.forEach { (i, r, s) -> if (!srcs.containsKey(r.url)) { srcs[r.url] = s; rows.add(i.coerceAtMost(rows.size), r) } }
        scope.launch { saveSources() }
    }

    /** 能搜书的那些（开着的文字书源）；only 写了就只留名字或网址里带这些字的。 */
    fun pick(only: List<String>): List<BsSource> = bsPick(enabled().filter { it.searchUrl != null && it.bookSourceType == 0 }, only)

    /** 读一段书源：JSON 数组、单个对象，或者合集网页里包着的那种（{"bookSourceList":[…]}）。 */
    fun parse(text: String): List<JSONObject> {
        val t = text.trim().removePrefix("﻿")
        val any = runCatching { if (t.startsWith("[")) JSONArray(t) else JSONObject(t) }.getOrNull() ?: return emptyList()
        val list = when (any) {
            is JSONArray -> jsonArr(any)
            is JSONObject -> any.optJSONArray("bookSourceList")?.let { jsonArr(it) } ?: listOf(any)
            else -> emptyList()
        }
        return list.filter { it.optString("bookSourceUrl").isNotBlank() && it.has("searchUrl").or(it.has("ruleSearch")) }
    }

    /** 加进来（同一个地址的换成新的），返回这次加进来的地址。 */
    suspend fun add(list: List<JSONObject>, test: Boolean = true): List<String> {
        load()
        val urls = ArrayList<String>()
        withContext(Dispatchers.Main) {
            list.forEach { o ->
                val s = BsSource(o)
                if (s.bookSourceUrl.isEmpty()) return@forEach
                val had = srcs.containsKey(s.bookSourceUrl)
                srcs[s.bookSourceUrl] = s
                BsJs.forget(s.bookSourceUrl)
                if (had) rows.removeAll { it.url == s.bookSourceUrl }
                rows.add(0, Row(s.bookSourceUrl, s.bookSourceName, host(s.bookSourceUrl), group(s), true))
                urls.add(s.bookSourceUrl)
            }
            fresh = urls.toSet()
        }
        saveSources()
        // 新加进来的自动测一遍，没用的直接删（她找书源那条路已经试过了，不再测）
        if (test) test(urls)
        return urls
    }

    /** 导入框里贴的：链接就去拿，JSON 就直接读。 */
    suspend fun importText(text: String): Result<List<String>> = runCatching {
        val t = text.trim()
        fun link(l: String) = l.startsWith("http://") || l.startsWith("https://") || l.startsWith("legado://")
        // 可以一次贴几条链接，一行一条；哪条没读出来写明是哪条
        val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val list = if (lines.isNotEmpty() && lines.all { link(it) }) lines.flatMap { l ->
            parse(fetchText(l)).ifEmpty { throw IllegalArgumentException("这条链接里没读出书源（要直接返回 Legado 书源 JSON 的那种）：$l") }
        } else parse(t)
        if (list.isEmpty()) throw IllegalArgumentException("没读出书源：不是 Legado 的书源 JSON")
        add(list)
    }

    /** 把 legado://import/bookSource?src=… 这种一键导入的链接也认下来。 */
    private suspend fun fetchText(link: String): String = withContext(Dispatchers.IO) {
        val url = if (link.startsWith("legado://")) java.net.URLDecoder.decode(link.substringAfter("src="), "UTF-8") else link
        BsHttp.fetch(BsHttp.Req(url, headers = mapOf("User-Agent" to BsHttp.UA))).also { if (!it.isSuccessful()) throw IllegalStateException("打不开（${it.code()}）：$url") }.body().orEmpty()
    }

    // ───────── 测试书源：没用的直接删 ─────────

    var testing by mutableStateOf(false); private set
    var testTotal by mutableIntStateOf(0); private set
    var testDone by mutableIntStateOf(0); private set
    var testCut by mutableIntStateOf(0); private set
    /** 测完的一句话（「测了 22 个，留下 9 个」「网络不通，没测」）；看过几秒后界面清掉。 */
    var testNote by mutableStateOf("")
    /** 删了哪些、各是什么原因（书源页「已装」顶上的诊断框）。 */
    var testDiag by mutableStateOf(""); private set
    private val testQueue = ArrayDeque<String>()

    /** 把这些书源排进去测；正在测就接在后面。在后台跑，关了书源页也接着测。 */
    fun test(urls: List<String>) {
        scope.launch(Dispatchers.Main) {
            // 内置的番茄书源不测不删
            testQueue.addAll(urls.filter { it != BsFanqie.URL && it !in testQueue })
            if (testing) { testTotal = testDone + testQueue.size + testRunning; return@launch }
            if (testQueue.isEmpty()) return@launch
            testing = true; testDone = 0; testCut = 0; testRunning = 0; testTotal = testQueue.size; testNote = ""; testDiag = ""
            // 先看手机能不能上网：不通就不测，不然一断网所有书源都会被当成没用的删掉
            val online = withContext(Dispatchers.IO) { listOf("https://www.baidu.com", "https://www.qq.com").any { u -> runCatching { BsHttp.fetch(BsHttp.Req(u, headers = mapOf("User-Agent" to BsHttp.UA))).code() < 500 }.getOrDefault(false) } }
            if (!online) { testQueue.clear(); testing = false; testNote = "网络不通，没测"; return@launch }
            val cut = ArrayList<Pair<String, String>>()
            val gate = Semaphore(16)
            coroutineScope {
                while (true) {
                    val url = testQueue.removeFirstOrNull() ?: if (testRunning > 0) { kotlinx.coroutines.delay(200); continue } else break
                    val src = source(url)
                    if (src == null) { testDone++; continue }
                    testRunning++
                    gate.acquire()
                    launch {
                        val why = try {
                            if (src.searchUrl == null || src.bookSourceType != 0) null   // 不是文字搜索类的（发现页、有声、漫画）：测不了，留着
                            else withContext(Dispatchers.IO) { withTimeoutOrNull(30_000) { runCatching { held { check(src) } }.getOrElse { "出错：" + brief(it) } } ?: "30 秒没走完：" }.ifEmpty { null }
                        } finally { gate.release() }
                        if (why != null) {
                            rows.removeAll { it.url == url }; srcs.remove(url); BsJs.forget(url)
                            cut.add(src.bookSourceName to why); testCut++
                        }
                        testDone++; testRunning--
                        if (testDone % 40 == 0) saveSources()
                    }
                }
            }
            saveSources()
            val total = testDone
            testing = false
            testNote = "测了 $total 个，留下 ${total - cut.size} 个"
            if (cut.isNotEmpty()) testDiag = buildString {
                append("测试书源：测了 $total 个，删了 ${cut.size} 个（拿「$PROBE」搜 → 目录 → 第一章）\n")
                cut.groupBy { it.second.substringBefore("：") }.entries.sortedByDescending { it.value.size }.forEach { (k, v) ->
                    append("$k × ${v.size}\n")
                    v.take(12).forEach { (name, w) -> append("  · $name" + w.substringAfter("：", "").take(90).let { if (it.isBlank()) "" else "：$it" } + "\n") }
                    if (v.size > 12) append("  · …还有 ${v.size - 12} 个\n")
                }
                append(footer())
            }
        }
    }
    private var testRunning = 0
    /** 和 Legado 自带的校验一样用「我的」：绝大多数站都能搜出书，不挑男频女频。 */
    private const val PROBE = "我的"

    /** 一个书源有没有用：搜得出书、目录有章、第一章正文像样。有用回 ""，没用回「卡在哪一步：原因」。 */
    private fun check(s: BsSource): String {
        val found = try { BsWeb.search(s, PROBE) } catch (e: Exception) { return "搜索出错：" + brief(e) }
        val b = found.firstOrNull() ?: return "搜不出书："
        val toc = try { BsWeb.info(s, b); BsWeb.toc(s, b) } catch (e: Exception) { return "目录出错：" + brief(e) }
        val first = toc.firstOrNull { !it.isVolume } ?: return "目录出错：没有章节"
        val text = try { BsWeb.content(s, b, first, toc.getOrNull(first.index + 1)?.url) } catch (e: Exception) { return "正文出错：" + brief(e) }
        return if (readable(text)) "" else "正文不像样：" + text.filterNot { it.isWhitespace() }.take(40)
    }

    // ───────── 仓库：公开的书源合集（aoaostar/legado 每天同步的那几份 + XIU2/Yuedu） ─────────

    class Repo(val id: String, val name: String, val urls: List<String>, var size: Int) { var joined by mutableStateOf(false); var busy by mutableStateOf(false) }

    val repos = listOf(
        Repo("xiu2", "XIU2 精品", listOf("https://legado.aoaostar.com/sources/71e56d4f.json", "https://jsd.onmicrosoft.cn/gh/XIU2/Yuedu/shuyuan", "https://cdn.jsdmirror.com/gh/XIU2/Yuedu/shuyuan"), 22),
        Repo("pobing", "破冰", listOf("https://legado.aoaostar.com/sources/4dc410d1.json"), 128),
        Repo("guaner", "关耳女频", listOf("https://legado.aoaostar.com/sources/e3e5d620.json"), 86),
        Repo("dahuilang", "大灰狼", listOf("https://legado.aoaostar.com/sources/e29e19ee.json"), 939),
        Repo("sanwu", "三舞", listOf("https://legado.aoaostar.com/sources/2a1f129b.json"), 1554),
        Repo("kaiyuan", "开源阅读合集", listOf("https://legado.aoaostar.com/sources/3bb7b751.json"), 2117),
    )

    private fun joinedFile() = File(app.filesDir, "bookrepos.json")
    private fun loadJoined() { runCatching { JSONArray(joinedFile().readText()) }.getOrNull()?.let { a -> val ids = (0 until a.length()).map { a.optString(it) }.toSet(); repos.forEach { it.joined = it.id in ids } } }
    private fun saveJoined() { runCatching { joinedFile().writeText(JSONArray(repos.filter { it.joined }.map { it.id }).toString()) } }

    /** 拿一份合集：几个镜像挨个试。 */
    suspend fun fetchRepo(r: Repo): List<JSONObject> = withContext(Dispatchers.IO) {
        var last: Throwable? = null
        for (u in r.urls) {
            val got = runCatching { parse(fetchText(u)) }.onFailure { last = it }.getOrNull()
            if (!got.isNullOrEmpty()) { r.size = got.size; return@withContext got }
        }
        throw IllegalStateException("「${r.name}」拿不到：${last?.message ?: "内容是空的"}")
    }

    suspend fun join(r: Repo): Result<Int> {
        if (r.busy) return Result.failure(IllegalStateException("正在加"))
        r.busy = true
        return try {
            runCatching {
                val n = add(fetchRepo(r)).size
                r.joined = true; saveJoined(); n
            }
        } finally { r.busy = false }
    }

    // ───────── 搜书 ─────────

    class Hit(val src: BsSource, val book: BsBook)
    class Found(val name: String, val author: String, val hits: List<Hit>) {
        val latest get() = hits.firstNotNullOfOrNull { it.book.latestChapterTitle?.takeIf { s -> s.isNotBlank() } }
        val intro get() = hits.firstNotNullOfOrNull { it.book.intro?.takeIf { s -> s.isNotBlank() } }
        val kind get() = hits.firstNotNullOfOrNull { it.book.kind?.takeIf { s -> s.isNotBlank() } }
    }

    /** 搜书同时跑几个书源：默认 8；她按他的话、或自己看书源多少来改（1–64），存下来一直用到再改。 */
    var threads by mutableIntStateOf(8); private set
    private fun prefs() = app.getSharedPreferences("books", Context.MODE_PRIVATE)
    fun useThreads(n: Int) { threads = if (n <= 0) 8 else n.coerceIn(1, 64); prefs().edit().putInt("threads", threads).apply() }
    fun threadsFor(sources: Int) = threads.coerceAtMost(sources.coerceAtLeast(1))

    class Searched(val found: List<Found>, val total: Int, val done: Int, val threads: Int, val early: Boolean)

    /**
     * 开着的文字书源一起搜：协程 + 信号量，同时最多 [threadsFor] 个在联网，一个搜完下一个补上；
     * 每个书源最多等 15 秒，整体最多 40 秒。已经有 [ENOUGH] 个书源搜到书名对得上的就提前收（下载只挑目录最全的一个，够比了）。
     * 结果按书名 + 作者合并。
     */
    suspend fun search(key: String, author: String?, onFound: ((List<Found>) -> Unit)? = null, only: List<String> = emptyList(), onProgress: (done: Int, total: Int, hit: Int) -> Unit): Searched {
        load()
        val list = pick(only)
        if (list.isEmpty()) return Searched(emptyList(), 0, 0, 0, false)
        val n = threadsFor(list.size)
        val gate = Semaphore(n)
        var done = 0; var hit = 0; var exact = 0
        val lock = Mutex()
        val all = ArrayList<Hit>()
        val k = norm(key)
        val a = author?.let { norm(it) }.orEmpty()
        var early = false
        withTimeoutOrNull(40_000) {
            try {
                coroutineScope {
                    val group = this
                    list.forEach { s ->
                        launch(Dispatchers.IO) {
                            gate.withPermit {
                                val r = withTimeoutOrNull(15_000) { runCatching { held { BsWeb.search(s, key) } }.getOrNull() }.orEmpty()
                                val stop = lock.withLock {
                                    done++
                                    if (r.isNotEmpty()) hit++
                                    r.forEach { b -> all.add(Hit(s, b)) }
                                    if (r.any { norm(it.name) == k && (a.isEmpty() || norm(it.author).contains(a) || a.contains(norm(it.author))) }) exact++
                                    onProgress(done, list.size, hit)
                                    // 找书页：有新结果就把合并好的一份递过去，结果一本本进来
                                    if (r.isNotEmpty() && onFound != null) onFound(merge(all.toList(), k, a))
                                    exact >= ENOUGH
                                }
                                if (stop) { early = true; group.cancel(EnoughException()) }
                            }
                        }
                    }
                }
            } catch (e: java.util.concurrent.CancellationException) { if (!early) throw e }
        }
        val found = merge(lock.withLock { all.toList() }, k, a)
        return Searched(found, list.size, lock.withLock { done }, n, early)
    }

    private fun merge(all: List<Hit>, k: String, a: String): List<Found> = all
        .filter { a.isEmpty() || norm(it.book.author).contains(a) || a.contains(norm(it.book.author)) }
        .groupBy { norm(it.book.name) + "\u0000" + norm(it.book.author) }
        .values.map { hs -> Found(hs[0].book.name, hs[0].book.author, hs.distinctBy { it.src.bookSourceUrl }) }
        .sortedWith(compareByDescending<Found> { norm(it.name) == k }.thenByDescending { norm(it.name).contains(k) }.thenByDescending { it.hits.size })
        .take(10)

    /** 找书页的详情：这个书源上这本书的详情和目录（45 秒拿不到算失败，原因抛出去）。 */
    suspend fun tocOf(h: Hit): Pick = withContext(Dispatchers.IO) {
        withTimeoutOrNull(45_000) { held { BsWeb.info(h.src, h.book); Pick(h.src, h.book, BsWeb.toc(h.src, h.book)) } } ?: throw IllegalStateException("45 秒没拿到目录")
    }

    /** 找书页在线看：取一章正文（30 秒）。 */
    suspend fun chapterText(p: Pick, c: BsChapter): String = withContext(Dispatchers.IO) {
        withTimeoutOrNull(30_000) { held { BsWeb.content(p.src, p.book, c, p.toc.getOrNull(c.index + 1)?.url) } } ?: throw IllegalStateException("30 秒没拿到正文")
    }

    /** 这本书在这个书源上是不是已经在下 / 下过。 */
    fun dlOf(p: Pick): Dl? = books.values.firstOrNull { it.origin == p.src.bookSourceUrl && it.book.bookUrl == p.book.bookUrl }

    private const val ENOUGH = 5
    /** 搜够了：拿它把还在搜的一组一起取消（不是出错）。 */
    private class EnoughException : java.util.concurrent.CancellationException("够了")

    private fun norm(s: String) = s.replace(Regex("[\\s《》()（）【】\\[\\]·:：]"), "").lowercase()

    // ───────── 下载 ─────────

    /** 一本在下 / 下好的书：卡片上看的就是它。 */
    class Dl(val id: String) {
        var name by mutableStateOf("")
        var author by mutableStateOf("")
        var origin by mutableStateOf("")
        var originName by mutableStateOf("")
        var total by mutableIntStateOf(0)
        var got by mutableIntStateOf(0)
        /** 0 在下、1 下好了、2 停了（没下全或出错）。 */
        var state by mutableIntStateOf(0)
        var why by mutableStateOf("")
        var diag by mutableStateOf("")
        var exported by mutableStateOf<Set<String>>(emptySet())
        internal var job: Job? = null
        internal var book = BsBook()
        internal var toc: List<BsChapter> = emptyList()
    }

    val books = mutableStateMapOf<String, Dl>()

    private fun dir(id: String) = File(app.filesDir, "books/$id")

    private suspend fun loadBooks() {
        loadJoined()
        val root = File(app.filesDir, "books")
        val got = root.listFiles()?.mapNotNull { d -> runCatching { readMeta(d.name) }.getOrNull() }.orEmpty()
        withContext(Dispatchers.Main) { got.forEach { books[it.id] = it } }
    }

    private fun readMeta(id: String): Dl {
        val m = JSONObject(File(dir(id), "meta.json").readText())
        return Dl(id).apply {
            name = m.optString("name"); author = m.optString("author"); origin = m.optString("origin"); originName = m.optString("originName")
            total = m.optInt("total"); got = m.optInt("got"); why = m.optString("why")
            // 上次没下完（App 被关了）：停着，卡上点「继续」接着下
            state = if (m.optInt("state") == 1) 1 else 2
            if (state == 2 && why.isEmpty()) why = "上次没下完"
            book = bookFrom(m.optJSONObject("book") ?: JSONObject())
        }
    }

    private fun bookTo(b: BsBook) = JSONObject().put("name", b.name).put("author", b.author).put("intro", b.intro).put("kind", b.kind).put("coverUrl", b.coverUrl)
        .put("bookUrl", b.bookUrl).put("tocUrl", b.tocUrl).put("origin", b.origin).put("originName", b.originName).put("vars", JSONObject(b.getVariableMap()))
    private fun bookFrom(o: JSONObject) = BsBook().apply {
        name = o.optString("name"); author = o.optString("author"); intro = o.optString("intro").ifEmpty { null }; kind = o.optString("kind").ifEmpty { null }
        coverUrl = o.optString("coverUrl").ifEmpty { null }; bookUrl = o.optString("bookUrl"); tocUrl = o.optString("tocUrl")
        origin = o.optString("origin"); originName = o.optString("originName")
        o.optJSONObject("vars")?.let { v -> v.keys().forEach { k -> putVariable(k, v.optString(k)) } }
    }

    private fun saveMeta(d: Dl) = runCatching {
        dir(d.id).mkdirs()
        File(dir(d.id), "meta.json").writeText(JSONObject().put("name", d.name).put("author", d.author).put("origin", d.origin).put("originName", d.originName)
            .put("total", d.total).put("got", d.got).put("state", d.state).put("why", d.why).put("book", bookTo(d.book)).toString())
    }

    private fun saveToc(d: Dl) = runCatching {
        File(dir(d.id), "toc.json").writeText(JSONArray(d.toc.map { c -> JSONObject().put("t", c.title).put("u", c.url).put("b", c.baseUrl).put("v", c.isVolume).put("vars", JSONObject(c.getVariableMap())) }).toString())
    }

    private fun loadToc(d: Dl): List<BsChapter> = runCatching {
        jsonArr(JSONArray(File(dir(d.id), "toc.json").readText())).mapIndexed { i, o ->
            BsChapter().apply { title = o.optString("t"); url = o.optString("u"); baseUrl = o.optString("b"); isVolume = o.optBoolean("v"); index = i; o.optJSONObject("vars")?.let { v -> v.keys().forEach { k -> putVariable(k, v.optString(k)) } } }
        }
    }.getOrDefault(emptyList())

    /** 一个候选：这个书源上这本书的目录。 */
    class Pick(val src: BsSource, val book: BsBook, val toc: List<BsChapter>)

    /**
     * 挑书源：最多同时看 6 个，拿详情和目录，章节最多的排前面；再试读第一章，正文像样才用它。
     * [say] 把进行到哪告诉聊天里那一行。
     */
    suspend fun choose(f: Found, say: (String) -> Unit): Pick? = coroutineScope {
        say("比对目录 · ${f.hits.size} 个书源")
        val why = java.util.Collections.synchronizedList(ArrayList<String>())
        chooseWhy = ""
        val cands = f.hits.take(6).map { h ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(45_000) {
                    runCatching {
                        held {
                            val b = h.book
                            BsWeb.info(h.src, b)
                            Pick(h.src, b, BsWeb.toc(h.src, b))
                        }
                    }.onFailure { why.add("${h.src.bookSourceName}：目录出错 " + brief(it)) }.getOrNull()
                } ?: null.also { why.add("${h.src.bookSourceName}：45 秒没拿到目录") }
            }
        }.awaitAll().filterNotNull().filter { p -> p.toc.count { !it.isVolume } > 0 }
            .sortedByDescending { p -> p.toc.count { !it.isVolume } }
        if (cands.isEmpty()) { chooseWhy = why.joinToString("\n"); return@coroutineScope null }
        val best = cands[0]
        say("比对目录 · ${best.src.bookSourceName} ${best.toc.count { !it.isVolume }} 章最全")
        for (p in cands) {
            say("试读第一章 · ${p.src.bookSourceName}")
            val first = p.toc.firstOrNull { !it.isVolume } ?: continue
            val next = p.toc.getOrNull(first.index + 1)?.url
            val text = withTimeoutOrNull(30_000) { runCatching { held { BsWeb.content(p.src, p.book, first, next) } }.onFailure { why.add("${p.src.bookSourceName}：正文出错 " + brief(it)) }.getOrNull() }
            if (text != null && readable(text)) { say("试读第一章 · ${p.src.bookSourceName} 正文完整"); return@coroutineScope p }
            if (text != null) why.add("${p.src.bookSourceName}：正文不像样 " + text.filterNot { it.isWhitespace() }.take(60))
        }
        chooseWhy = why.joinToString("\n")
        null
    }

    /** 上一次挑书源没挑出来：每个书源卡在哪（给她照实说）。 */
    @Volatile var chooseWhy = ""; private set

    /** 正文像不像样：够长，中文和标点占大多数（乱码、验证页、「请关闭广告拦截」都过不了）。 */
    fun readable(t: String): Boolean {
        val s = t.filterNot { it.isWhitespace() }
        if (s.length < 80) return false
        val good = s.count { it in '一'..'鿿' || it in "，。！？、；：“”‘’…—（）《》" || it.isLetterOrDigit() }
        return good >= s.length * 0.85
    }

    /** 开始下一本：先落一张卡，后台一章章下（同时 3 章，每章最多试 3 次）。 */
    fun start(p: Pick): Dl {
        val id = "b" + Integer.toHexString((p.src.bookSourceUrl + p.book.bookUrl).hashCode()) + System.currentTimeMillis().toString(36).takeLast(4)
        val d = Dl(id).apply {
            name = p.book.name; author = p.book.author; origin = p.src.bookSourceUrl; originName = p.src.bookSourceName
            book = p.book; toc = p.toc; total = p.toc.size
        }
        books[id] = d
        dir(id).mkdirs()
        saveToc(d); saveMeta(d)
        go(d)
        return d
    }

    fun resume(d: Dl) {
        if (d.state == 0) return
        if (d.toc.isEmpty()) d.toc = loadToc(d)
        d.state = 0; d.why = ""; d.diag = ""
        go(d)
    }

    private fun go(d: Dl) {
        d.job?.cancel()
        d.job = scope.launch {
            load()
            val src = source(d.origin)
            if (src == null) { stop(d, "书源「${d.originName}」已经删了", ""); return@launch }
            if (d.toc.isEmpty()) d.toc = loadToc(d)
            val cdir = File(dir(d.id), "c").apply { mkdirs() }
            val missing = d.toc.filter { !File(cdir, "${it.index}.txt").exists() }
            withContext(Dispatchers.Main) { d.got = d.total - missing.size }
            val gate = Semaphore(3)
            var lastErr = ""
            val fails = java.util.concurrent.atomic.AtomicInteger()
            coroutineScope {
                missing.map { c ->
                    async {
                        gate.withPermit {
                            if (!isActive) return@withPermit
                            val next = d.toc.getOrNull(c.index + 1)?.url
                            var text: String? = null
                            for (attempt in 0 until 3) {
                                text = withTimeoutOrNull(40_000) {
                                    runCatching { held { BsWeb.content(src, d.book, c, next) } }.onFailure { lastErr = it.message ?: it.javaClass.simpleName }.getOrNull()
                                }
                                if (text != null) break
                            }
                            if (text == null) { fails.incrementAndGet(); return@withPermit }
                            File(cdir, "${c.index}.txt").writeText(text)
                            withContext(Dispatchers.Main) { d.got++ }
                            if (d.got % 20 == 0) saveMeta(d)
                        }
                    }
                }.awaitAll()
            }
            if (fails.get() > 0) stop(d, "有 ${fails.get()} 章没下到", "书：${d.name}\n书源：${d.originName}（${d.origin}）\n没下到：${fails.get()} / ${d.total} 章\n最后一次报错：$lastErr\n" + footer())
            else { withContext(Dispatchers.Main) { d.state = 1 }; saveMeta(d) }
        }
    }

    private suspend fun stop(d: Dl, why: String, diag: String) {
        withContext(Dispatchers.Main) { d.state = 2; d.why = why; d.diag = diag }
        saveMeta(d)
    }

    // ───────── 导出 ─────────

    private fun chapters(d: Dl): List<Pair<String, String>> {
        if (d.toc.isEmpty()) d.toc = loadToc(d)
        val cdir = File(dir(d.id), "c")
        return d.toc.map { c -> c.title to (File(cdir, "${c.index}.txt").takeIf { it.exists() }?.readText().orEmpty()) }
    }

    /** 存到 下载/浮光掠影，返回给人看的位置。 */
    suspend fun export(d: Dl, fmt: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val chs = chapters(d)
            val name = (d.name.ifBlank { "未命名" } + "." + fmt).replace(Regex("[\\\\/:*?\"<>|\\n]"), "_")
            val bytes = if (fmt == "epub") epub(d, chs) else txt(d, chs).toByteArray()
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, if (fmt == "epub") "application/epub+zip" else "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/浮光掠影")
            }
            val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException("系统没给存的地方")
            app.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
            withContext(Dispatchers.Main) { d.exported = d.exported + fmt }
            "下载/浮光掠影/$name"
        }
    }

    private fun txt(d: Dl, chs: List<Pair<String, String>>) = buildString {
        append(d.name).append("\n作者：").append(d.author).append("\n")
        d.book.intro?.takeIf { it.isNotBlank() }?.let { append("\n").append(it.trim()).append("\n") }
        chs.forEach { (t, c) -> append("\n\n").append(t).append("\n\n").append(c.trimEnd()) }
        append("\n")
    }

    /** EPUB 3（带 EPUB 2 的 toc.ncx，老阅读器也认）：mimetype 不压缩放第一个。 */
    private fun epub(d: Dl, chs: List<Pair<String, String>>): ByteArray {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val uid = "urn:uuid:" + java.util.UUID.nameUUIDFromBytes((d.origin + d.book.bookUrl).toByteArray())
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            val mt = "application/epub+zip".toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = mt.size.toLong(); compressedSize = mt.size.toLong(); crc = CRC32().apply { update(mt) }.value })
            z.write(mt); z.closeEntry()
            fun put(path: String, s: String) { z.putNextEntry(ZipEntry(path)); z.write(s.toByteArray()); z.closeEntry() }
            put("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            val css = "body{margin:0 5%;line-height:1.75;font-family:serif}h2{font-size:1.2em;margin:2em 0 1em}p{text-indent:2em;margin:.4em 0}"
            put("OEBPS/style.css", css)
            val items = StringBuilder(); val spine = StringBuilder(); val nav = StringBuilder(); val ncx = StringBuilder()
            chs.forEachIndexed { i, (t, c) ->
                val f = "c$i.xhtml"
                val body = c.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("") { "<p>${esc(it)}</p>" }
                put("OEBPS/$f", """<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml" xml:lang="zh-CN"><head><title>${esc(t)}</title><link rel="stylesheet" href="style.css"/></head><body><h2>${esc(t)}</h2>$body</body></html>""")
                items.append("""<item id="c$i" href="$f" media-type="application/xhtml+xml"/>""")
                spine.append("""<itemref idref="c$i"/>""")
                nav.append("""<li><a href="$f">${esc(t)}</a></li>""")
                ncx.append("""<navPoint id="n$i" playOrder="${i + 1}"><navLabel><text>${esc(t)}</text></navLabel><content src="$f"/></navPoint>""")
            }
            put("OEBPS/nav.xhtml", """<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE html><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>目录</title></head><body><nav epub:type="toc"><h1>目录</h1><ol>$nav</ol></nav></body></html>""")
            put("OEBPS/toc.ncx", """<?xml version="1.0" encoding="UTF-8"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head><meta name="dtb:uid" content="$uid"/></head><docTitle><text>${esc(d.name)}</text></docTitle><navMap>$ncx</navMap></ncx>""")
            val now = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date())
            put("OEBPS/content.opf", """<?xml version="1.0" encoding="UTF-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid" xml:lang="zh-CN"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="uid">$uid</dc:identifier><dc:title>${esc(d.name)}</dc:title><dc:creator>${esc(d.author)}</dc:creator><dc:language>zh-CN</dc:language>${d.book.intro?.let { "<dc:description>${esc(it)}</dc:description>" }.orEmpty()}<meta property="dcterms:modified">$now</meta></metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="css" href="style.css" media-type="text/css"/>$items</manifest><spine toc="ncx">$spine</spine></package>""")
        }
        return out.toByteArray()
    }

    // ───────── 找书源：拿合集来，挨个试，能用的才留 ─────────

    class Tried(val tested: Int, val candidates: Int, val added: List<String>, val why: String)

    /** 上一次找书源一个都没装上时的诊断（书源页「已装」顶上出诊断框）；装上了就清。 */
    var findDiag by mutableStateOf("")

    /**
     * 候选：她给的链接（她自己上网查到的合集），没给就用还没加入的那几份仓库（综合的在前）。
     * 要网页内核的不试（跑不了）。每个候选拿 [probe] 搜一次 → 详情 → 目录 → 第一章，正文像样才算能用；
     * 同时 10 个，最多试 60 个、每个 30 秒、整体 3 分钟。没成的按卡在哪一步记下来。
     */
    suspend fun find(urls: List<String>, probe: String, say: (String) -> Unit): Tried = coroutineScope {
        load()
        say("拿书源合集")
        val pool = ArrayList<JSONObject>()
        val fetchErr = ArrayList<String>()
        if (urls.isNotEmpty()) urls.forEach { u -> runCatching { parse(fetchText(u)) }.onFailure { fetchErr.add("$u：${it.message}") }.getOrNull()?.let { pool.addAll(it) } }
        else for (r in repos.filter { !it.joined }) { runCatching { fetchRepo(r) }.onFailure { fetchErr.add(it.message.orEmpty()) }.getOrNull()?.let { pool.addAll(it) }; if (pool.size >= 150) break }
        val have = srcs.keys
        val cands = pool.distinctBy { it.optString("bookSourceUrl") }
            .filter { it.optString("bookSourceUrl") !in have && it.optInt("bookSourceType", 0) == 0 && it.optString("searchUrl").isNotBlank() && it.optBoolean("enabled", true) && !it.toString().contains("webView") }
            .take(60)
        say("${cands.size} 个候选")
        if (cands.isEmpty()) {
            val why = "找书源：没拿到候选\n" + (if (fetchErr.isEmpty()) "合集里的都装过了" else fetchErr.joinToString("\n")) + "\n" + footer()
            withContext(Dispatchers.Main) { findDiag = why }
            return@coroutineScope Tried(0, 0, emptyList(), why)
        }
        val gate = Semaphore(10)
        val ok = java.util.Collections.synchronizedList(ArrayList<JSONObject>())
        val bad = java.util.Collections.synchronizedList(ArrayList<Pair<String, String>>())
        val tested = java.util.concurrent.atomic.AtomicInteger()
        withTimeoutOrNull(180_000) {
            cands.map { o ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        val s = BsSource(o)
                        val why = withTimeoutOrNull(30_000) { runCatching { held { works(s, probe) } }.getOrElse { "出错：" + brief(it) } } ?: "30 秒没走完"
                        if (why == null) ok.add(o) else bad.add(s.bookSourceName to why)
                        val n = tested.incrementAndGet()
                        say("逐个试搜 $probe · ${cands.size} 个里试了 $n 个，${ok.size} 个能用")
                    }
                }
            }.awaitAll()
        }
        val added = if (ok.isEmpty()) emptyList() else add(ok.toList(), test = false)
        // 卡在哪一步的各有几个，每种带两个例子
        val groups = bad.toList().groupBy { it.second.substringBefore("：") }.entries.sortedByDescending { it.value.size }
        val why = buildString {
            append("找书源：${cands.size} 个候选拿「$probe」试了 ${tested.get()} 个，${ok.size} 个能用\n")
            groups.forEach { (k, v) -> append("$k × ${v.size}\n"); v.take(2).forEach { (name, w) -> append("  · $name：${w.substringAfter("：", "").take(140)}\n") } }
            append(footer())
        }
        withContext(Dispatchers.Main) { findDiag = if (added.isEmpty()) why else "" }
        say("${cands.size} 个里试了 ${tested.get()} 个，${ok.size} 个能用" + groups.take(3).joinToString("") { " · ${it.key} ${it.value.size}" })
        Tried(tested.get(), cands.size, added, why)
    }

    private fun brief(t: Throwable): String = (t.javaClass.simpleName + " " + (t.message ?: "")).replace('\n', ' ').take(160)

    /** 一个书源能不能用：搜得到、目录有章、第一章正文像样。能用回 null，不能用回「卡在哪一步：原因」。 */
    private fun works(s: BsSource, probe: String): String? {
        val found = try { BsWeb.search(s, probe) } catch (e: Exception) { return "搜索出错：" + brief(e) }
        val b = found.firstOrNull { it.name.contains(probe) || probe.contains(it.name) } ?: return "没搜到这本书：" + if (found.isEmpty()) "结果是空的" else "搜到的是 " + found.take(3).joinToString("、") { it.name }
        val toc = try { BsWeb.info(s, b); BsWeb.toc(s, b) } catch (e: Exception) { return "目录出错：" + brief(e) }
        val first = toc.firstOrNull { !it.isVolume } ?: return "目录出错：没有章节"
        val text = try { BsWeb.content(s, b, first, toc.getOrNull(first.index + 1)?.url) } catch (e: Exception) { return "正文出错：" + brief(e) }
        return if (readable(text)) null else "正文不像样：" + text.filterNot { it.isWhitespace() }.take(60)
    }

    /** 诊断框末尾：App 版本、机型、系统。 */
    private fun footer(): String {
        val ver = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "?"
        return "App：$ver\n手机：${Build.MANUFACTURER} ${Build.MODEL} · 安卓 ${Build.VERSION.RELEASE}"
    }
}
