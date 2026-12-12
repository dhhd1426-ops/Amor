package com.fuguang.lueying

import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.WrapFactory
import org.mozilla.javascript.Wrapper
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * 书源（Legado 格式）的底层：书源 / 书 / 章节三种数据、跑书源里的 JS（Rhino）、联网、解析请求地址。
 * 写法照 Legado 的 BookSource、Book、BookChapter、RhinoScriptEngine、JsExtensions、AnalyzeUrl，只留书源实际会用到的那部分；
 * 这一层不碰安卓 API，CI 的单元测试（BookSourceTest）在电脑上直接跑。
 * 下面几个类里给 JS 用的方法必须是 public（internal 的成员名会被改写，书源脚本调不到）。
 */

/** 一个书源：原样留着导入时的 JSON，规则按 Legado 的字段名取。 */
class BsSource(val json: JSONObject) {
    val bookSourceUrl: String = json.optString("bookSourceUrl").trim()
    val bookSourceName: String = json.optString("bookSourceName").trim().ifEmpty { bookSourceUrl }
    val bookSourceGroup: String = json.optString("bookSourceGroup").trim()
    /** 书源页按它折叠：Legado 的分组可以写好几个（逗号、分号隔开），取第一个；没写的归「未分组」。 */
    val groupName: String get() = bookSourceGroup.split(',', '，', ';', '；').firstOrNull { it.isNotBlank() }?.trim() ?: "未分组"
    val bookSourceType: Int = json.optInt("bookSourceType", 0)
    val searchUrl: String? = str(json, "searchUrl")
    val header: String? = str(json, "header")
    val jsLib: String? = str(json, "jsLib")
    val bookUrlPattern: String? = str(json, "bookUrlPattern")

    /** @put 存的、JS 里 source.put 的：跟着书源走（Legado 存在 CacheManager 里，这里只放内存）。 */
    private val vars = ConcurrentHashMap<String, String>()

    fun getKey(): String = bookSourceUrl
    fun getTag(): String = bookSourceName
    fun put(key: String, value: String): String { vars[key] = value; return value }
    fun get(key: String): String = vars[key].orEmpty()
    fun getVariable(): String = JSONObject(vars as Map<*, *>).toString()
    fun setVariable(v: String?) { vars.clear(); v?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { o -> o.keys().forEach { k -> vars[k] = o.optString(k) } } }
    fun getLoginInfo(): String = ""
    fun getLoginInfoMap(): Map<String, String>? = null
    fun getLoginHeader(): String = ""
    fun getLoginHeaderMap(): Map<String, String>? = null

    /** 某一组规则里的一条：ruleSearch / ruleBookInfo / ruleToc / ruleContent；空的算没有。 */
    fun rule(group: String, key: String): String? {
        val g = json.opt(group)
        val o = when (g) {
            is JSONObject -> g
            is String -> runCatching { JSONObject(g) }.getOrNull()
            else -> null
        } ?: return null
        return str(o, key)
    }

    /** 请求头：header 可以是 JSON，也可以是 @js: / <js> 算出来的 JSON。 */
    fun headerMap(js: (String) -> Any?): MutableMap<String, String> {
        val out = LinkedHashMap<String, String>()
        header?.let { h ->
            runCatching {
                val text = when {
                    h.startsWith("@js:", true) -> js(h.substring(4)).toString()
                    h.startsWith("<js>", true) -> js(h.substring(4, h.lastIndexOf("<"))).toString()
                    else -> h
                }
                val o = JSONObject(text)
                o.keys().forEach { k -> out[k] = o.optString(k) }
            }
        }
        if (out.keys.none { it.equals("User-Agent", true) }) out["User-Agent"] = BsHttp.UA
        return out
    }

    companion object {
        internal fun str(o: JSONObject, k: String): String? = if (o.isNull(k)) null else o.optString(k).takeIf { it.isNotBlank() }
    }
}

/** 规则里能存变量的那几样（书、章节、搜索结果）共用的一份。 */
open class BsVars {
    private val variableMap = LinkedHashMap<String, String>()
    fun putVariable(key: String, value: String?): Boolean { if (value == null) variableMap.remove(key) else variableMap[key] = value; return true }
    fun getVariable(key: String): String = variableMap[key].orEmpty()
    fun getVariable(): String = JSONObject(variableMap as Map<*, *>).toString()
    fun getVariableMap(): Map<String, String> = variableMap
    fun putBigVariable(key: String, value: String?) = putVariable(key, value)
    fun getBigVariable(key: String): String = getVariable(key)
}

/** 一本书（搜到的、详情页补全的）。字段名和 Legado 的 Book 一样，书源 JS 里 book.xxx 读得到。 */
class BsBook : BsVars() {
    var name = ""
    var author = ""
    var kind: String? = null
    var intro: String? = null
    var coverUrl: String? = null
    var bookUrl = ""
    var tocUrl = ""
    var latestChapterTitle: String? = null
    var wordCount: String? = null
    var origin = ""
    var originName = ""
    var infoHtml: String? = null
    var tocHtml: String? = null
    var type = 0
    fun getRealAuthor(): String = author
    fun getDisplayIntro(): String? = intro
}

/** 目录里的一章。 */
class BsChapter : BsVars() {
    var title = ""
    var url = ""
    var baseUrl = ""
    var index = 0
    var isVolume = false
    var isVip = false
    var isPay = false
    var tag: String? = null

    fun getAbsoluteURL(): String {
        if (url.startsWith(title) && isVolume) return baseUrl
        val m = BsUrl.paramPattern.matcher(url)
        val before = if (m.find()) url.substring(0, m.start()) else url
        val abs = BsHttp.absolute(baseUrl, before)
        return if (before.length == url.length) abs else "$abs," + url.substring(m.end())
    }
}

/**
 * 一次请求的结果：书源里 java.connect 拿到的是它；java.get / java.post / java.head 在 Legado 里回的是 jsoup 的 Connection.Response，
 * 脚本会接着调 .cookie("名字")、.header("token")、.statusCode()，所以那一套方法这里也有。
 */
class BsResp(private val u: String, private val b: String?, private val c: Int = 200, private val h: Map<String, String> = emptyMap(), private val ck: Map<String, String> = emptyMap()) {
    fun body(): String? = b
    fun url(): String = u
    fun code(): Int = c
    fun statusCode(): Int = c
    fun statusMessage(): String = ""
    fun header(name: String): String? = h.entries.firstOrNull { it.key.equals(name, true) }?.value
    fun headers(): Map<String, String> = h
    fun hasHeader(name: String): Boolean = header(name) != null
    /** 这一次回应里 Set-Cookie 带下来的。 */
    fun cookie(name: String): String? = ck[name]
    fun cookies(): Map<String, String> = ck
    fun hasCookie(name: String): Boolean = ck.containsKey(name)
    fun contentType(): String? = header("Content-Type")
    fun charset(): String? = contentType()?.let { Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
    fun bodyAsBytes(): ByteArray = b.orEmpty().toByteArray()
    fun isSuccessful(): Boolean = c in 200..299
    override fun toString(): String = b.orEmpty()
}

/** JS 里的 cookie：按主域名记。 */
object BsCookie {
    private val jar = ConcurrentHashMap<String, MutableMap<String, String>>()
    fun domain(url: String): String {
        val host = runCatching { URL(url.substringBefore(",{")).host }.getOrNull() ?: url
        val parts = host.split('.')
        return if (parts.size <= 2 || host.matches(Regex("[\\d.]+"))) host else parts.takeLast(2).joinToString(".")
    }
    fun getCookie(url: String): String = jar[domain(url)]?.entries?.joinToString("; ") { "${it.key}=${it.value}" }.orEmpty()
    fun getKey(url: String, key: String): String = jar[domain(url)]?.get(key).orEmpty()
    fun setCookie(url: String, cookie: String?) {
        val m = jar.getOrPut(domain(url)) { ConcurrentHashMap() }
        cookie.orEmpty().split(';').forEach { kv -> val i = kv.indexOf('='); if (i > 0) m[kv.substring(0, i).trim()] = kv.substring(i + 1).trim() }
    }
    fun replaceCookie(url: String, cookie: String?) { jar.remove(domain(url)); setCookie(url, cookie) }
    fun removeCookie(url: String) { jar.remove(domain(url)) }
    internal fun take(url: String, setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        val m = jar.getOrPut(domain(url)) { ConcurrentHashMap() }
        setCookies.forEach { sc -> val kv = sc.substringBefore(';'); val i = kv.indexOf('='); if (i > 0) m[kv.substring(0, i).trim()] = kv.substring(i + 1).trim() }
    }
}

/** JS 里的 cache：只在内存里，App 重开就没了。 */
object BsCache {
    private val m = ConcurrentHashMap<String, String>()
    fun put(key: String, value: Any?): Unit { if (value == null) m.remove(key) else m[key] = value.toString() }
    fun put(key: String, value: Any?, saveTime: Int): Unit = put(key, value)
    fun get(key: String): String? = m[key]
    fun getInt(key: String): Int? = m[key]?.toIntOrNull()
    fun getLong(key: String): Long? = m[key]?.toLongOrNull()
    fun putMemory(key: String, value: Any?): Unit = put(key, value)
    fun getFromMemory(key: String): Any? = m[key]
    fun deleteMemory(key: String) { m.remove(key) }
    fun delete(key: String) { m.remove(key) }
}

/** 联网：HttpURLConnection（Downloads.kt 也是它），自己处理 gzip、编码、cookie、跳转。 */
/** 他点名「只用番茄」这种：名字或网址里带其中一个词的留下（不分大小写）；没写词就全留。 */
fun bsPick(list: List<BsSource>, only: List<String>): List<BsSource> {
    val keys = only.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    if (keys.isEmpty()) return list
    return list.filter { s -> keys.any { k -> s.bookSourceName.lowercase().contains(k) || s.bookSourceUrl.lowercase().contains(k) } }
}

/**
 * 正在走的那次请求挂在这上面：外面一取消（点了停止、超时），kill() 把连接掐断，
 * 卡在连接 / 读取上的线程马上抛异常出来，不等它自己的 15 / 20 秒（OkHttp `Call.cancel()` 的路子）。
 */
class BsAbort {
    @Volatile private var closer: (() -> Unit)? = null
    @Volatile var dead = false
        private set
    fun hold(c: () -> Unit) { closer = c; if (dead) runCatching(c) }
    fun drop() { closer = null }
    fun kill() { dead = true; closer?.let { runCatching(it) } }
    companion object {
        /** 这条线程现在替谁干活（BookStore.held 进来时放上，出去时拿走）。 */
        val now = ThreadLocal<BsAbort?>()
        fun check() { if (now.get()?.dead == true) throw java.io.InterruptedIOException("已取消") }
    }
}

object BsHttp {
    const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    class Req(val url: String, val method: String = "GET", val headers: Map<String, String> = emptyMap(), val body: ByteArray? = null, val charset: String? = null)

    /** 测试里换成假的：不出网。 */
    @Volatile var fetcher: (Req) -> BsResp = ::real

    fun fetch(r: Req): BsResp = fetcher(r)

    private class Raw(val code: Int, val headers: List<Pair<String, String>>, val body: ByteArray)

    private fun real(r: Req): BsResp {
        var url = r.url
        var method = r.method
        var body = r.body
        repeat(6) {
            val h = LinkedHashMap(r.headers)
            if (h.keys.none { it.equals("Accept-Encoding", true) }) h["Accept-Encoding"] = "gzip"
            if (h.keys.none { it.equals("Cookie", true) }) BsCookie.getCookie(url).takeIf { it.isNotEmpty() }?.let { h["Cookie"] = it }
            val raw = if (url.startsWith("http://", true)) plain(url, method, h, body) else secure(url, method, h, body)
            BsCookie.take(url, raw.headers.filter { it.first.equals("Set-Cookie", true) }.map { it.second })
            fun head(n: String) = raw.headers.firstOrNull { it.first.equals(n, true) }?.second
            val loc = head("Location")
            if (raw.code in 300..399 && loc != null) {
                url = URL(URL(url), loc).toString()
                if (raw.code != 307 && raw.code != 308) { method = "GET"; body = null }
                return@repeat
            }
            val enc = head("Content-Encoding")?.lowercase().orEmpty()
            val data = runCatching {
                when { "gzip" in enc -> GZIPInputStream(raw.body.inputStream()).use { it.readBytes() }; "deflate" in enc -> InflaterInputStream(raw.body.inputStream()).use { it.readBytes() }; else -> raw.body }
            }.getOrDefault(raw.body)
            val set = LinkedHashMap<String, String>()
            raw.headers.filter { it.first.equals("Set-Cookie", true) }.forEach { (_, v) -> val kv = v.substringBefore(';'); val i = kv.indexOf('='); if (i > 0) set[kv.substring(0, i).trim()] = kv.substring(i + 1).trim() }
            return BsResp(url, decode(data, r.charset, head("Content-Type")), raw.code, raw.headers.groupBy({ it.first }, { it.second }).mapValues { it.value.joinToString(", ") }, set)
        }
        throw IllegalStateException("跳转太多次：$url")
    }

    private fun secure(url: String, method: String, headers: Map<String, String>, body: ByteArray?): Raw {
        BsAbort.check()
        val c = URL(url).openConnection() as HttpURLConnection
        val ab = BsAbort.now.get()
        try {
            ab?.hold { c.disconnect() }
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.requestMethod = method
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null && method == "POST") { c.doOutput = true; c.outputStream.use { it.write(body) } }
            val code = c.responseCode
            val data = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes() } ?: ByteArray(0)
            return Raw(code, c.headerFields.entries.filter { it.key != null }.flatMap { e -> e.value.map { v -> e.key to v } }, data)
        } finally {
            ab?.drop()
            c.disconnect()
        }
    }

    /**
     * http:// 的书源站：App 的网络安全配置只对本机放开明文（内置浏览器的隐私保证，不能全局打开），
     * HttpURLConnection 会被系统拦下，所以这一种自己用 Socket 说最简单的 HTTP/1.1（Connection: close，认 chunked）。
     */
    private fun plain(url: String, method: String, headers: Map<String, String>, body: ByteArray?): Raw {
        val u = URL(url)
        BsAbort.check()
        val ab = BsAbort.now.get()
        java.net.Socket().use { sock ->
            ab?.hold { sock.close() }
            sock.connect(java.net.InetSocketAddress(u.host, if (u.port > 0) u.port else 80), 15_000)
            sock.soTimeout = 20_000
            val path = (u.path.ifEmpty { "/" }) + (u.query?.let { "?$it" } ?: "")
            val head = StringBuilder("$method $path HTTP/1.1\r\nHost: ${u.host}${if (u.port > 0 && u.port != 80) ":" + u.port else ""}\r\nConnection: close\r\n")
            headers.forEach { (k, v) -> if (!k.equals("Host", true) && !k.equals("Connection", true) && !k.equals("Content-Length", true)) head.append(k).append(": ").append(v.replace("\r", "").replace("\n", "")).append("\r\n") }
            val data = if (method == "POST") body ?: ByteArray(0) else null
            if (data != null) head.append("Content-Length: ").append(data.size).append("\r\n")
            head.append("\r\n")
            val out = sock.getOutputStream()
            out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (data != null) out.write(data)
            out.flush()
            return parsePlain(sock.getInputStream().readBytes())
        }
    }

    /** 整段原始回应 → 状态码、头、正文（chunked 的拼起来）。单独放着，测试直接喂字节。 */
    internal fun parsePlainForTest(all: ByteArray) = parsePlain(all).let { Triple(it.code, it.headers, it.body) }

    private fun parsePlain(all: ByteArray): Raw {
        var cut = -1
        for (i in 0 until all.size - 3) if (all[i] == 13.toByte() && all[i + 1] == 10.toByte() && all[i + 2] == 13.toByte() && all[i + 3] == 10.toByte()) { cut = i; break }
        if (cut < 0) throw IllegalStateException("对方回的不是 HTTP")
        val lines = String(all, 0, cut, Charsets.ISO_8859_1).split("\r\n")
        val code = lines[0].split(' ').getOrNull(1)?.toIntOrNull() ?: throw IllegalStateException("对方回的不是 HTTP：" + lines[0].take(40))
        val hs = lines.drop(1).mapNotNull { l -> val i = l.indexOf(':'); if (i > 0) l.substring(0, i).trim() to l.substring(i + 1).trim() else null }
        var body = all.copyOfRange(cut + 4, all.size)
        if (hs.any { it.first.equals("Transfer-Encoding", true) && it.second.contains("chunked", true) }) {
            val o = ByteArrayOutputStream()
            var p = 0
            while (p < body.size) {
                var q = p
                while (q < body.size - 1 && !(body[q] == 13.toByte() && body[q + 1] == 10.toByte())) q++
                val n = String(body, p, q - p, Charsets.ISO_8859_1).substringBefore(';').trim().toIntOrNull(16) ?: break
                if (n == 0) break
                val from = q + 2
                val to = minOf(from + n, body.size)
                o.write(body, from, to - from)
                p = to + 2
            }
            body = o.toByteArray()
        }
        return Raw(code, hs, body)
    }

    /** 编码：书源指定的 → 响应头 → 网页 meta → UTF-8（UTF-8 解出乱码再试 GBK）。 */
    fun decode(raw: ByteArray, forced: String?, contentType: String?): String {
        val cs = forced?.takeIf { it.isNotBlank() }
            ?: contentType?.let { Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
            ?: Regex("<meta[^>]+charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(String(raw, 0, minOf(raw.size, 4096), Charsets.ISO_8859_1))?.groupValues?.get(1)
        if (cs != null) return runCatching { String(raw, Charset.forName(cs)) }.getOrElse { String(raw, Charsets.UTF_8) }
        val dec = Charsets.UTF_8.newDecoder()
        return runCatching { dec.decode(java.nio.ByteBuffer.wrap(raw)).toString() }.getOrElse { String(raw, Charset.forName("GBK")) }
    }

    fun absolute(base: String?, rel: String): String {
        val r = rel.trim()
        if (base.isNullOrEmpty()) return r
        if (r.startsWith("http://", true) || r.startsWith("https://", true) || r.startsWith("data:")) return r
        if (r.startsWith("javascript")) return ""
        return runCatching { URL(URL(base.substringBefore(",")), r).toString() }.getOrDefault(r)
    }

    fun baseOf(url: String): String? {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return null
        val i = url.indexOf('/', 9)
        return if (i == -1) url else url.substring(0, i)
    }
}

/**
 * 书源脚本：Rhino 解释执行（安卓上不能生成字节码）。标准对象和 Legado 一样带 Packages / JavaImporter（不少书源写 java.lang.String、org.jsoup.Jsoup），
 * 但能碰的 Java 类只放行字符串、集合、编码、jsoup、xpath 和这里的几个类，读文件、反射、开进程一律看不见。单次最多跑 20 秒。
 */
object BsJs {
    private const val LIMIT_MS = 20_000L
    private val t0 = ThreadLocal<Long>()

    private val shutter = ClassShutter { n ->
        n.startsWith("com.fuguang.lueying.Bs") || n.startsWith("org.jsoup.") || n.startsWith("org.seimicrawler.xpath.") ||
            (n.startsWith("java.util.") && !n.startsWith("java.util.concurrent") && !n.startsWith("java.util.zip") && !n.startsWith("java.util.jar") && !n.startsWith("java.util.logging") && !n.startsWith("java.util.prefs") && !n.startsWith("java.util.spi") && !n.startsWith("java.util.ServiceLoader")) ||
            n in SAFE || n.startsWith("kotlin.collections.") || n.startsWith("org.json.")
    }
    private val SAFE = setOf(
        "java.lang.String", "java.lang.Integer", "java.lang.Long", "java.lang.Double", "java.lang.Float", "java.lang.Boolean", "java.lang.Character",
        "java.lang.Byte", "java.lang.Short", "java.lang.Number", "java.lang.Object", "java.lang.Math", "java.lang.StringBuilder", "java.lang.CharSequence",
        "java.net.URLEncoder", "java.net.URLDecoder", "java.text.SimpleDateFormat", "java.text.DateFormat",
        "java.lang.Exception", "java.lang.RuntimeException", "java.lang.IllegalStateException", "java.lang.IllegalArgumentException", "java.lang.Throwable",
    )

    private val wrap = WrapFactory().apply { isJavaPrimitiveWrap = false }

    private val factory = object : ContextFactory() {
        override fun makeContext(): Context = super.makeContext().apply {
            languageVersion = Context.VERSION_ES6
            setInterpretedMode(true)
            instructionObserverThreshold = 10_000
            wrapFactory = wrap
            setClassShutter(shutter)
        }
        // 动态作用域：jsLib 里定义的函数也能用到这一次的 java、book、source（共用作用域是每次作用域的原型）
        // Map 按键取：书源脚本里 map.key 直接读 Java 的 Map（Legado 同样打开）
        override fun hasFeature(cx: Context, featureIndex: Int): Boolean = when (featureIndex) {
            Context.FEATURE_DYNAMIC_SCOPE, Context.FEATURE_ENABLE_JAVA_MAP_ACCESS -> true
            else -> super.hasFeature(cx, featureIndex)
        }
        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            val s = t0.get() ?: return
            if (System.currentTimeMillis() - s > LIMIT_MS) throw Error("书源脚本跑了 20 秒还没完，停了")
        }
    }

    private var std: ScriptableObject? = null
    private val libScopes = ConcurrentHashMap<String, Scriptable>()

    private fun <T> run(block: (Context) -> T): T {
        val outer = t0.get() == null
        if (outer) t0.set(System.currentTimeMillis())
        try {
            return factory.call { cx -> block(cx) }
        } finally {
            if (outer) t0.remove()
        }
    }

    private fun std(cx: Context): ScriptableObject = std ?: synchronized(this) {
        std ?: cx.initStandardObjects(null, true).also { std = it }
    }

    /** 书源的 jsLib：每个书源算一次，放在一层共用作用域里，规则里的 JS 都能调到里面的函数。 */
    private fun libScope(cx: Context, src: BsSource?): Scriptable {
        val base = std(cx)
        val lib = src?.jsLib ?: return base
        return libScopes.getOrPut(src.bookSourceUrl) {
            val s = cx.newObject(base)
            s.prototype = base
            s.parentScope = null
            if (!lib.trim().startsWith("{")) runCatching { cx.evaluateString(s, lib, "jsLib", 1, null) }
            s
        }
    }

    fun forget(sourceUrl: String) { libScopes.remove(sourceUrl) }

    fun eval(js: String, binds: Map<String, Any?>, src: BsSource?): Any? = run { cx ->
        val top = libScope(cx, src)
        val scope = cx.newObject(top)
        scope.prototype = top
        scope.parentScope = null
        binds.forEach { (k, v) -> ScriptableObject.putProperty(scope, k, Context.javaToJS(v, scope)) }
        unwrap(cx.evaluateString(scope, js, "source", 1, null))
    }

    /** JS 的结果换成 Kotlin 能用的：数组 → List，包着的 Java 对象拆开，undefined → null。 */
    fun unwrap(v: Any?): Any? = when (v) {
        null -> null
        is Undefined -> null
        is Wrapper -> v.unwrap()
        is NativeArray -> v.toArray().map { unwrap(it) }
        is CharSequence -> v.toString()
        else -> v
    }
}

/**
 * 书源 JS 里的 `java`：照 Legado JsExtensions，留书源常用的那些。
 * 子类：规则解析（[BsRule]，多了 getString / getElements 这些）、请求地址（[BsUrl]）。
 */
abstract class BsJava(@JvmField protected val src: BsSource?) {
    abstract fun put(key: String, value: String): String
    abstract fun get(key: String): String

    fun getSource(): BsSource? = src

    fun ajax(url: Any?): String? {
        val u = if (url is List<*>) url.firstOrNull().toString() else url.toString()
        return runCatching { BsUrl(u, source = src, book = ruleBook()).fetch().body() }.getOrElse { it.toString() }
    }
    fun ajaxAll(urls: Array<String>): Array<BsResp?> = urls.map { u -> runCatching { BsUrl(u, source = src, book = ruleBook()).fetch() }.getOrNull() }.toTypedArray()
    fun connect(url: String): BsResp = runCatching { BsUrl(url, source = src, book = ruleBook()).fetch() }.getOrElse { BsResp(url, it.toString(), 500) }
    fun connect(url: String, header: String?): BsResp {
        val h = header?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { o -> o.keys().asSequence().associateWith { k -> o.optString(k) } }
        return runCatching { BsUrl(url, source = src, book = ruleBook(), headers = h).fetch() }.getOrElse { BsResp(url, it.toString(), 500) }
    }
    fun get(url: String, headers: Map<String, String>): BsResp = BsHttp.fetch(BsHttp.Req(url, headers = ua(headers)))
    fun post(url: String, body: String, headers: Map<String, String>): BsResp = BsHttp.fetch(BsHttp.Req(url, "POST", ua(headers), body.toByteArray()))
    fun head(url: String, headers: Map<String, String>): BsResp = BsHttp.fetch(BsHttp.Req(url, "HEAD", ua(headers)))
    /** 脚本给的头（JS 对象，值可能不是字符串）理成字符串；没带 UA 的补上书源自己的。 */
    private fun ua(headers: Map<*, *>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        headers.forEach { (k, v) -> if (k != null && v != null) out[k.toString()] = v.toString() }
        if (out.keys.none { it.equals("User-Agent", true) }) out["User-Agent"] = BsHttp.UA
        return out
    }
    fun importScript(path: String): String = if (path.startsWith("http")) ajax(path).orEmpty() else ""

    protected open fun ruleBook(): BsBook? = null

    fun log(msg: Any?): Any? = msg
    fun logType(any: Any?) {}
    fun toast(msg: Any?) {}
    fun longToast(msg: Any?) {}
    fun randomUUID(): String = UUID.randomUUID().toString()
    fun androidId(): String = "0000000000000000"

    fun base64Decode(str: String?): String = str?.let { String(b64(it), Charsets.UTF_8) }.orEmpty()
    fun base64Decode(str: String?, charset: String): String = str?.let { String(b64(it), Charset.forName(charset)) }.orEmpty()
    fun base64DecodeToByteArray(str: String?): ByteArray? = str?.let { b64(it) }
    fun base64Encode(str: String?): String? = str?.let { Base64.getEncoder().encodeToString(it.toByteArray()) }
    private fun b64(s: String): ByteArray = runCatching { Base64.getMimeDecoder().decode(s) }.getOrElse { Base64.getUrlDecoder().decode(s.trim()) }

    fun md5Encode(str: String): String = hex(MessageDigest.getInstance("MD5").digest(str.toByteArray()))
    fun md5Encode16(str: String): String = md5Encode(str).substring(8, 24)
    fun digestHex(data: String, algorithm: String): String = hex(MessageDigest.getInstance(algorithm).digest(data.toByteArray()))
    fun hexDecodeToByteArray(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    fun hexDecodeToString(hex: String): String = String(hexDecodeToByteArray(hex))
    fun hexEncodeToString(utf8: String): String = hex(utf8.toByteArray())
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    fun encodeURI(str: String): String = runCatching { URLEncoder.encode(str, "UTF-8") }.getOrDefault("")
    fun encodeURI(str: String, enc: String): String = runCatching { URLEncoder.encode(str, enc) }.getOrDefault("")
    fun utf8ToGbk(str: String): String = String(str.toByteArray(Charset.forName("GBK")), Charset.forName("GBK"))
    fun strToBytes(str: String): ByteArray = str.toByteArray()
    fun strToBytes(str: String, charset: String): ByteArray = str.toByteArray(Charset.forName(charset))
    fun bytesToStr(bytes: ByteArray): String = String(bytes)
    fun bytesToStr(bytes: ByteArray, charset: String): String = String(bytes, Charset.forName(charset))
    fun t2s(text: String): String = text
    fun s2t(text: String): String = text
    fun htmlFormat(str: String): String = BsText.format(str)

    fun timeFormat(time: Long): String = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(time))
    fun timeFormatUTC(time: Long, format: String, sh: Int): String =
        SimpleDateFormat(format, Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("UTC").also { it.rawOffset = sh } }.format(Date(time))

    fun getCookie(tag: String): String = BsCookie.getCookie(tag)
    fun getCookie(tag: String, key: String?): String = if (key == null) BsCookie.getCookie(tag) else BsCookie.getKey(tag, key)

    fun aesDecodeToString(str: String, key: String, transformation: String, iv: String): String? = runCatching { String(aes(Cipher.DECRYPT_MODE, hexOrB64(str), key, transformation, iv)) }.getOrNull()
    fun aesBase64DecodeToString(str: String, key: String, transformation: String, iv: String): String? = runCatching { String(aes(Cipher.DECRYPT_MODE, b64(str), key, transformation, iv)) }.getOrNull()
    fun aesEncodeToString(data: String, key: String, transformation: String, iv: String): String? = runCatching { String(aes(Cipher.ENCRYPT_MODE, data.toByteArray(), key, transformation, iv)) }.getOrNull()
    fun aesEncodeToBase64String(data: String, key: String, transformation: String, iv: String): String? = runCatching { Base64.getEncoder().encodeToString(aes(Cipher.ENCRYPT_MODE, data.toByteArray(), key, transformation, iv)) }.getOrNull()
    private fun hexOrB64(s: String): ByteArray = if (s.matches(Regex("[0-9a-fA-F]+")) && s.length % 2 == 0) hexDecodeToByteArray(s) else b64(s)
    private fun aes(mode: Int, data: ByteArray, key: String, transformation: String, iv: String): ByteArray {
        val c = Cipher.getInstance(transformation)
        val k = SecretKeySpec(key.toByteArray(), "AES")
        if (transformation.contains("ECB", true) || iv.isEmpty()) c.init(mode, k) else c.init(mode, k, IvParameterSpec(iv.toByteArray()))
        return c.doFinal(data)
    }

    fun webView(html: String?, url: String?, js: String?): String? = throw UnsupportedOperationException("这个书源要用网页内核（webView），Amor 暂不支持")
    fun startBrowser(url: String, title: String) { throw UnsupportedOperationException("这个书源要打开浏览器验证，Amor 暂不支持") }
    fun startBrowserAwait(url: String, title: String): BsResp = throw UnsupportedOperationException("这个书源要打开浏览器验证，Amor 暂不支持")
    fun getVerificationCode(imageUrl: String): String = throw UnsupportedOperationException("这个书源要输验证码，Amor 暂不支持")
}

/** 正文、简介里的 HTML 收成纯文字（照 Legado HtmlFormatter.format）。 */
object BsText {
    private val nbsp = "(&nbsp;)+".toRegex()
    private val esp = "(&ensp;|&emsp;)".toRegex()
    private val noPrint = "(&thinsp;|&zwnj;|&zwj;| |‌|‍)".toRegex()
    private val wrap = "</?(?:div|p|br|hr|h\\d|article|dd|dl)[^>]*>".toRegex()
    private val comment = "<!--[^>]*-->".toRegex()
    private val other = "</?[a-zA-Z]+(?=[ >])[^<>]*>".toRegex()
    private val indent1 = "\\s*\\n+\\s*".toRegex()
    private val indent2 = "^[\\n\\s]+".toRegex()
    private val last = "[\\n\\s]+$".toRegex()
    fun format(html: String?): String {
        html ?: return ""
        return html.replace(nbsp, " ").replace(esp, " ").replace(noPrint, "").replace(wrap, "\n").replace(comment, "").replace(other, "")
            .replace(indent1, "\n　　").replace(indent2, "　　").replace(last, "")
    }
    fun unescape(s: String): String = if (s.indexOf('&') > -1) org.jsoup.parser.Parser.unescapeEntities(s, false) else s
    private val nameRegex = Regex("\\s+作\\s*者.*|\\s+\\S+\\s+著")
    private val authorRegex = Regex("^\\s*作\\s*者[:：\\s]+|\\s+著")
    fun bookName(s: String) = s.replace(nameRegex, "").trim()
    fun bookAuthor(s: String) = s.replace(authorRegex, "").trim()
}

/**
 * 请求地址（照 Legado AnalyzeUrl）：`地址,{"method":"POST","body":"…","charset":"gbk","headers":{…}}`，
 * 里面可以有 {{key}} {{page}} {{js}}、<1,2,3> 分页、@js: / <js></js>。
 */
class BsUrl(
    mUrl: String,
    private val key: String? = null,
    private val page: Int? = null,
    baseUrl: String = "",
    source: BsSource? = null,
    private val book: BsBook? = null,
    private val chapter: BsChapter? = null,
    headers: Map<String, String>? = null,
) : BsJava(source) {
    var ruleUrl = ""; private set
    var url = ""; private set
    private var baseUrl: String = baseUrl
    val headerMap = LinkedHashMap<String, String>()
    private var body: String? = null
    private var urlNoQuery = ""
    private var encodedForm: String? = null
    private var encodedQuery: String? = null
    private var charset: String? = null
    private var method = "GET"
    private var retry = 0
    var type: String? = null; private set

    init {
        val m = paramPattern.matcher(this.baseUrl)
        if (m.find()) this.baseUrl = this.baseUrl.substring(0, m.start())
        headerMap.putAll(headers ?: source?.headerMap { evalJS(it) } ?: mapOf("User-Agent" to BsHttp.UA))
        ruleUrl = mUrl
        analyzeJs()
        replaceKeyPageJs()
        analyzeUrl()
    }

    override fun ruleBook(): BsBook? = book

    private fun analyzeJs() {
        var start = 0
        val jm = BsRule.JS_PATTERN.matcher(ruleUrl)
        var result = ruleUrl
        while (jm.find()) {
            if (jm.start() > start) ruleUrl.substring(start, jm.start()).trim().let { if (it.isNotEmpty()) result = it.replace("@result", result) }
            result = evalJS(jm.group(2) ?: jm.group(1), result).toString()
            start = jm.end()
        }
        if (ruleUrl.length > start) ruleUrl.substring(start).trim().let { if (it.isNotEmpty()) result = it.replace("@result", result) }
        ruleUrl = result
    }

    private fun replaceKeyPageJs() {
        if (ruleUrl.contains("{{") && ruleUrl.contains("}}")) {
            val u = RuleAnalyzer(ruleUrl).innerRule("{{", "}}") {
                when (val v = evalJS(it)) {
                    null -> ""
                    is String -> v
                    is Double -> if (v % 1.0 == 0.0) String.format(Locale.ROOT, "%.0f", v) else v.toString()
                    else -> v.toString()
                }
            }
            if (u.isNotEmpty()) ruleUrl = u
        }
        page?.let { p ->
            val m = pagePattern.matcher(ruleUrl)
            while (m.find()) {
                val pages = m.group(1)!!.split(",")
                ruleUrl = ruleUrl.replace(m.group(), (if (p < pages.size) pages[p - 1] else pages.last()).trim())
            }
        }
    }

    private fun analyzeUrl() {
        val m = paramPattern.matcher(ruleUrl)
        val noOption = if (m.find()) ruleUrl.substring(0, m.start()) else ruleUrl
        url = BsHttp.absolute(baseUrl, noOption)
        BsHttp.baseOf(url)?.let { baseUrl = it }
        if (noOption.length != ruleUrl.length) {
            runCatching { JSONObject(ruleUrl.substring(m.end())) }.getOrNull()?.let { o ->
                if (o.optString("method").equals("POST", true)) method = "POST"
                when (val h = o.opt("headers")) {
                    is JSONObject -> h.keys().forEach { k -> headerMap[k] = h.optString(k) }
                    is String -> runCatching { JSONObject(h) }.getOrNull()?.let { j -> j.keys().forEach { k -> headerMap[k] = j.optString(k) } }
                }
                if (!o.isNull("body")) body = o.opt("body")?.toString()
                type = BsSource.str(o, "type")
                charset = BsSource.str(o, "charset")
                retry = o.optInt("retry", 0)
                BsSource.str(o, "js")?.let { js -> evalJS(js, url)?.toString()?.let { url = it } }
            }
        }
        urlNoQuery = url
        if (method == "GET") {
            val pos = url.indexOf('?')
            if (pos != -1) { encodedQuery = encodeParams(url.substring(pos + 1), charset, true); urlNoQuery = url.substring(0, pos) }
        } else body?.let { b ->
            val t = b.trim()
            val structured = t.startsWith("{") || t.startsWith("[") || t.startsWith("<")
            if (!structured && headerMap.keys.none { it.equals("Content-Type", true) }) encodedForm = encodeParams(b, charset, false)
        }
    }

    private fun encodeParams(params: String, charset: String?, isQuery: Boolean): String {
        val cs = when { charset.isNullOrEmpty() -> Charsets.UTF_8; charset == "escape" -> null; else -> Charset.forName(charset) }
        val sb = StringBuilder()
        params.split('&').forEach { kv ->
            if (sb.isNotEmpty()) sb.append('&')
            val i = kv.indexOf('=')
            if (i < 0) sb.append(enc(kv, cs, charset.isNullOrEmpty())) else sb.append(enc(kv.substring(0, i), cs, charset.isNullOrEmpty())).append('=').append(enc(kv.substring(i + 1), cs, charset.isNullOrEmpty()))
        }
        return sb.toString()
    }

    private fun enc(v: String, cs: Charset?, checkEncoded: Boolean): String {
        if (checkEncoded && encoded.matcher(v).matches()) return v
        if (cs == null) return v.map { ch -> if (ch.code < 128 && (ch.isLetterOrDigit() || ch in "*@-_+./")) ch.toString() else if (ch.code < 256) "%%%02X".format(ch.code) else "%%u%04X".format(ch.code) }.joinToString("")
        return URLEncoder.encode(v, cs.name())
    }

    fun evalJS(js: String, result: Any? = null): Any? = BsJs.eval(js, mapOf(
        "java" to this, "baseUrl" to baseUrl, "cookie" to BsCookie, "cache" to BsCache, "page" to page, "key" to key,
        "book" to book, "chapter" to chapter, "source" to src, "result" to result,
    ), src)

    override fun put(key: String, value: String): String { (chapter ?: book)?.putVariable(key, value) ?: src?.put(key, value); return value }
    override fun get(key: String): String = when {
        key == "bookName" && book != null -> book.name
        key == "title" && chapter != null -> chapter.title
        else -> chapter?.getVariable(key)?.takeIf { it.isNotEmpty() } ?: book?.getVariable(key)?.takeIf { it.isNotEmpty() } ?: src?.get(key).orEmpty()
    }

    fun fetch(): BsResp {
        var last: Exception? = null
        repeat(retry + 1) {
            try {
                return if (method == "POST") {
                    val (data, ct) = when {
                        encodedForm != null -> encodedForm!!.toByteArray() to "application/x-www-form-urlencoded; charset=${charset ?: "UTF-8"}"
                        else -> (body ?: "").toByteArray(charset?.let { Charset.forName(it) } ?: Charsets.UTF_8) to (if (body?.trim()?.startsWith("{") == true || body?.trim()?.startsWith("[") == true) "application/json; charset=UTF-8" else "text/plain; charset=UTF-8")
                    }
                    val h = LinkedHashMap(headerMap)
                    if (h.keys.none { it.equals("Content-Type", true) }) h["Content-Type"] = ct
                    BsHttp.fetch(BsHttp.Req(urlNoQuery, "POST", h, data, charset))
                } else {
                    BsHttp.fetch(BsHttp.Req(if (encodedQuery != null) "$urlNoQuery?$encodedQuery" else urlNoQuery, "GET", headerMap, null, charset))
                }
            } catch (e: Exception) { last = e }
        }
        throw last ?: IllegalStateException("请求失败：$url")
    }

    companion object {
        val paramPattern: Pattern = Pattern.compile("\\s*,\\s*(?=\\{)")
        private val pagePattern: Pattern = Pattern.compile("<(.*?)>")
        private val encoded: Pattern = Pattern.compile("^([\\w!$'()*+,\\-./:;=?@~]|%[0-9A-Fa-f]{2})*$")
    }
}

internal fun jsonToMap(o: JSONObject): Map<String, String> = o.keys().asSequence().associateWith { o.optString(it) }
internal fun jsonArr(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
