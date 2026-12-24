package com.fuguang.lueying

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.coroutines.resume

/**
 * PikPak 分享。
 * 打开、列目录不用登录；下载要登录：分享页对大文件只放出一截、对压缩包不给地址，所以一律转存进他自己的盘，
 * 拿那一份的地址来下。地址跟着那一份走，所以整批下完（或放弃）才把它扔进回收站（[cleanup]）。
 * 登录读的是内置浏览器里 mypikpak.com 的 localStorage「credentials_…」，不碰密码。
 * 磁力也走这里（[cloud]）：交给 PikPak 在云端存进他的盘，存好了列出来直接下，不靠手机连 DHT。
 * 接口写法对照 OpenList drivers/pikpak、pikpak_share 和 TeamBreakerr/gopeed-extension-pikpak（转存那一段）。
 * 域名用 .com 不用 .net：有的分流名单把 .net 当成国内域名直连。
 */
object PanPikpak : PanApi {
    private const val API = "https://api-drive.mypikpak.com"
    private const val USER = "https://user.mypikpak.com"
    private const val FILTER = """{"phase":{"eq":"PHASE_TYPE_COMPLETE"},"trashed":{"eq":false}}"""
    private val ORIGINS = listOf("https://mypikpak.com/", "https://mypikpak.net/")

    private var app: Context? = null
    fun init(ctx: Context) { app = ctx.applicationContext }

    /** 有没有能用的登录。按钮上写「下载」还是「登录并下载」看它。 */
    var logged by mutableStateOf(false)
        private set

    /** key 是它在 localStorage 里的名字，raw 是整个 JSON：刷新后要原样写回去，不然官网那边的登录会失效。 */
    private class Tok(val origin: String, val key: String, val raw: JSONObject, val device: String) {
        val access: String = raw.optString("access_token")
        val refresh: String = raw.optString("refresh_token")
        val user: String = raw.optString("sub")
        val client: String = key.substringAfter("credentials_").ifEmpty { PIK_CLIENT }
    }

    @Volatile private var tok: Tok? = null
    /** 已经确认作废的 refresh_token：它还留在网页存储里，不能再当成登好了。 */
    @Volatile private var dead = ""
    @Volatile private var captcha = ""
    private val guest = md5("amor" + System.nanoTime() + Math.random())
    private val lock = Mutex()

    private fun device() = tok?.device?.ifEmpty { null } ?: guest

    // ———— 诊断 ————

    private val steps = ArrayDeque<String>()
    private fun note(s: String) = synchronized(steps) { steps.addLast(s); while (steps.size > 12) steps.removeFirst() }

    /** 最近走过的几步，不含令牌。 */
    fun diag(e: PanError?): String {
        val ver = app?.let { a -> runCatching { a.packageManager.getPackageInfo(a.packageName, 0).versionName }.getOrNull() } ?: "?"
        return "PikPak：${e?.why}\n${e?.code}\n登录：${if (logged) "有" else "没有"}\n" + synchronized(steps) { steps.joinToString("\n") } +
            "\n${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · App $ver"
    }

    // ———— 登录 ————

    private const val READ = "(function(){var k='',c='';for(var i=0;i<localStorage.length;i++){var n=localStorage.key(i);" +
        "if(n&&n.indexOf('credentials_')===0&&(!k||n.indexOf('$PIK_CLIENT')>0)){k=n;c=localStorage.getItem(n)}}" +
        "return JSON.stringify({k:k,c:c,d:localStorage.getItem('deviceid')||''})})()"

    /**
     * 看看登上了没有。[live] 是正开着登录页的那个 WebView，有就直接问它；没有就开一个看不见的，
     * 只借 mypikpak.com 这个源读存储，不真的去加载网站。
     */
    suspend fun probe(live: WebView? = null): Boolean {
        val t = withContext(Dispatchers.Main) {
            if (live != null) {
                val o = ORIGINS.firstOrNull { live.url?.startsWith(it) == true }
                if (o == null) null else parse(o, withTimeoutOrNull(3000) { eval(live, READ) })
            } else ORIGINS.firstNotNullOfOrNull { o -> parse(o, web(o, READ)) }
        }
        if (t != null && t.access != tok?.access) { tok = t; captcha = "" }
        if (t == null && live == null) tok = null
        logged = tok != null
        return logged
    }

    private fun parse(origin: String, r: String?): Tok? = runCatching {
        val o = JSONObject(JSONTokener(r.orEmpty()).nextValue() as String)
        val c = JSONObject(o.optString("c"))
        // deviceid 长这样：wdi10.<32 位设备号><签名>
        val d = o.optString("d").let { if ('.' in it) it.substringAfter('.').take(32) else it }
        Tok(origin, o.optString("k"), c, d).takeIf { it.access.isNotEmpty() && (it.refresh.isEmpty() || it.refresh != dead) }
    }.getOrNull()

    private suspend fun eval(w: WebView, js: String): String? = suspendCancellableCoroutine { k ->
        w.evaluateJavascript(js) { r -> if (k.isActive) k.resume(r) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun web(origin: String, js: String): String? {
        val ctx = app ?: return null
        return withContext(Dispatchers.Main) {
            val wv = WebView(ctx)
            try {
                wv.settings.javaScriptEnabled = true
                wv.settings.domStorageEnabled = true
                withTimeoutOrNull(8000) {
                    suspendCancellableCoroutine<Unit> { k ->
                        wv.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) { if (k.isActive) k.resume(Unit) }
                            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { if (k.isActive) k.cancel(); return true }
                        }
                        wv.loadDataWithBaseURL(origin, "<html></html>", "text/html", "utf-8", null)
                    }
                    eval(wv, js)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                kotlinx.coroutines.currentCoroutineContext().let { c -> if (c[kotlinx.coroutines.Job]?.isActive == false) throw e }
                null
            } finally {
                wv.stopLoading()
                wv.destroy()
            }
        }
    }

    private fun noLogin(code: String) = PanError(PanError.Kind.LOGIN, "PikPak 要登录一次", "PIKPAK · $code")

    /** access_token 过期：先看官网自己刷新过没有，没有就拿 refresh_token 换，换到的写回去。 */
    private suspend fun renew(old: Tok): Unit = lock.withLock {
        if (tok !== old && tok != null) return@withLock
        probe()
        val t = tok
        if (t == null) throw noLogin("没有登录")
        if (t.access != old.access) return@withLock
        // 网页端是公开客户端，不能带 client_secret
        val r = Pan.http("$USER/v1/auth/token?client_id=${t.client}",
            mapOf("X-Client-ID" to t.client, "X-Device-ID" to device()),
            JSONObject().put("client_id", t.client).put("grant_type", "refresh_token").put("refresh_token", t.refresh).toString(), json = true)
        val j = runCatching { JSONObject(r.body) }.getOrNull() ?: JSONObject()
        note("POST auth/token → ${r.code} · ${j.optInt("error_code")} ${j.optString("error")}")
        if (j.optString("access_token").isEmpty()) {
            if (r.code >= 500 || r.code == 429) throw PanError(PanError.Kind.NET, "PikPak 这会儿没理人，过一会儿再试", "PIKPAK · token ${r.code}")
            dead = t.refresh; tok = null; logged = false; captcha = ""
            throw noLogin("登录过期 ${j.optInt("error_code")}")
        }
        val raw = t.raw
        for (k in listOf("access_token", "refresh_token", "expires_in", "token_type", "sub")) if (j.has(k)) raw.put(k, j.get(k))
        val till = System.currentTimeMillis() + j.optLong("expires_in", 7200) * 1000
        if (raw.has("expires_at")) raw.put("expires_at", if (raw.opt("expires_at") is Number) till else Instant.ofEpochMilli(till).toString())
        tok = Tok(t.origin, t.key, raw, t.device); captcha = ""
        val back = web(t.origin, "localStorage.setItem(${JSONObject.quote(t.key)},${JSONObject.quote(raw.toString())});'ok'")
        if (back == null) note("新登录没写回网页存储")
    }

    // ———— 请求 ————

    /** 每个接口都要带的 captcha_token；按要调的接口去领，一般不会真的弹验证。 */
    private suspend fun shield(action: String) {
        val ts = System.currentTimeMillis().toString()
        val d = device()
        val meta = JSONObject().put("captcha_sign", pikSign(d, ts)).put("client_version", PIK_VERSION)
            .put("package_name", PIK_PACKAGE).put("user_id", tok?.user.orEmpty()).put("timestamp", ts)
        val b = JSONObject().put("action", action).put("captcha_token", captcha).put("client_id", PIK_CLIENT).put("device_id", d)
            .put("meta", meta).put("redirect_uri", "xlaccsdk01://xbase.cloud/callback?state=harbor")
        val r = Pan.http("$USER/v1/shield/captcha/init?client_id=$PIK_CLIENT", mapOf("X-Client-ID" to PIK_CLIENT, "X-Device-ID" to d), b.toString(), json = true)
        val j = runCatching { JSONObject(r.body) }.getOrNull() ?: JSONObject()
        note("captcha（$action）→ ${r.code} · ${j.optInt("error_code")} ${j.optString("error")}${if (j.optString("url").isNotEmpty()) " 要人机验证" else ""}")
        captcha = j.optString("captcha_token")
        if (captcha.isEmpty()) throw PanError(PanError.Kind.OTHER, "PikPak 没放行，换个节点或过一会儿再试", "PIKPAK · captcha ${r.code} ${j.optInt("error_code")}")
    }

    private suspend fun call(method: String, path: String, vararg q: Pair<String, Any?>, body: JSONObject? = null): JSONObject {
        var shields = 0; var renewed = false
        val url = "$API/drive/v1/$path" + Pan.form(*q.filter { it.second != "" }.toTypedArray()).let { if (it.isEmpty()) "" else "?$it" }
        while (true) {
            if (captcha.isEmpty()) shield("$method:/drive/v1/$path")
            val t = tok
            val h = HashMap<String, String>()
            h["X-Client-ID"] = PIK_CLIENT; h["X-Device-ID"] = device(); h["X-Captcha-Token"] = captcha
            if (t != null) h["Authorization"] = "Bearer ${t.access}"
            val r = Pan.http(url, h, body?.toString(), json = true, method = method)
            val j = runCatching { JSONObject(r.body) }.getOrNull()
            val ec = j?.optInt("error_code") ?: -1
            note("$method $path → ${r.code} · $ec ${j?.optString("error").orEmpty()}")
            when {
                ec == 9 && shields < 2 -> { shields++; shield("$method:/drive/v1/$path") }
                t != null && !renewed && (ec == 16 || ec == 4121 || ec == 4122 || r.code == 401) -> { renewed = true; renew(t) }
                j == null -> throw PanError(PanError.Kind.NET, "PikPak 回的东西看不懂，换个节点再试", "PIKPAK · HTTP ${r.code}")
                ec != 0 || r.code >= 400 -> throw fail(ec, r.code, j.optString("error"), j.optString("error_description"))
                else -> return j
            }
        }
    }

    private fun fail(ec: Int, http: Int, err: String, desc: String): PanError {
        val c = "PIKPAK · $ec $err"
        val m = "$err $desc".lowercase()
        return when {
            ec == 16 || ec == 4121 || ec == 4122 || http == 401 -> {
                // 刚换过还是不认：这份登录作废，不然会一直当成登着，进不了登录页
                tok?.let { t -> dead = t.refresh }
                tok = null; logged = false; captcha = ""
                noLogin("$ec $err")
            }
            ec == 8 || "space" in m -> PanError(PanError.Kind.LIMIT, "你的 PikPak 空间不够，腾点地方再试", c)
            ec == 10 || "frequent" in m || http == 429 -> PanError(PanError.Kind.LIMIT, "PikPak 说太频繁了，过一会儿再试", c)
            listOf("limit", "quota", "exceed", "vip").any { it in m } -> PanError(PanError.Kind.LIMIT, "你的 PikPak 账号今天的额度用完了", c)
            ec == 5 || "not_found" in m -> PanError(PanError.Kind.GONE, "这个文件已经没了", c)
            else -> PanError(PanError.Kind.OTHER, "PikPak 没答应：${desc.ifEmpty { err.ifEmpty { "没说原因" } }.take(60)}", c)
        }
    }

    /** 分享本身的状态：接口回 200，原因写在 share_status 里。 */
    private fun check(j: JSONObject, s: PanShare) {
        val st = j.optString("share_status")
        if (st.isEmpty() || st == "OK") return
        val c = "PIKPAK · $st"
        throw when {
            st.startsWith("PASS_CODE") -> PanError(PanError.Kind.CODE, if (s.code.isEmpty()) "这个分享要提取码" else "提取码不对", c)
            st == "PROHIBITED" -> PanError(PanError.Kind.NET, "PikPak 不让现在这个网络看，换个节点再试", c)
            else -> PanError(PanError.Kind.GONE, j.optString("share_status_text").ifEmpty { "这个分享已经取消或过期了" }, c)
        }
    }

    // ———— 分享 ————

    override suspend fun open(s: PanShare): PanRoot {
        probe()
        if (s.state["magnet"] != null) return cloud(s)
        s.state.remove("pass")
        val info = call("GET", "share", "share_id" to s.id, "pass_code" to s.code, "thumbnail_size" to "SIZE_LARGE", "limit" to 100)
        check(info, s)
        s.state["pass"] = info.optString("pass_code_token")
        val files = list(s, PanFile("", "", 0, true, path = ""))
        return PanRoot(info.optString("title").ifEmpty { files.firstOrNull()?.name ?: "PikPak 分享" }, files, info.optJSONObject("user_info")?.optString("nickname").orEmpty())
    }

    override suspend fun list(s: PanShare, dir: PanFile): List<PanFile> {
        if (s.state["magnet"] != null) return mine(dir)
        val out = ArrayList<PanFile>()
        // 转存时要报文件在分享里的上级文件夹
        val up = listOf(dir.extra["up"].orEmpty(), dir.id).filter { it.isNotEmpty() }.joinToString(",")
        var page = ""
        do {
            val j = call("GET", "share/detail", "share_id" to s.id, "parent_id" to dir.id, "pass_code_token" to s.state["pass"].orEmpty(),
                "thumbnail_size" to "SIZE_LARGE", "with_audit" to "true", "limit" to 100, "page_token" to page, "filters" to FILTER)
            check(j, s)
            val a = j.optJSONArray("files") ?: JSONArray()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val name = o.optString("name")
                out += PanFile(o.optString("id"), name, o.optString("size").toLongOrNull() ?: -1, o.optString("kind") == "drive#folder",
                    path = if (dir.path.isEmpty()) name else "${dir.path}/$name", extra = mapOf("up" to up))
            }
            page = j.optString("next_page_token")
        } while (page.isNotEmpty() && out.size < 5000)
        return out
    }

    override suspend fun direct(s: PanShare, f: PanFile): Direct {
        if (tok == null && !probe()) throw noLogin("没有登录")
        val t0 = System.currentTimeMillis()
        val magnet = s.state["magnet"] != null
        val own = if (magnet) f.id else restore(s, f)
        // 刚转存好的那一份偶尔要等一下才有地址
        repeat(5) { i ->
            val j = call("GET", "files/$own", "_magic" to "2021", "usage" to "FETCH", "thumbnail_size" to "SIZE_LARGE")
            if (i == 0 && !magnet) {
                // 只清理这次新存进去的；建立时间更早的是他盘里本来就有的，不能动
                val born = runCatching { OffsetDateTime.parse(j.optString("created_time")).toInstant().toEpochMilli() }.getOrNull()
                if (born != null && born > t0 - 600_000) s.state["tmp"] = listOf(s.state["tmp"].orEmpty(), own).filter { it.isNotEmpty() }.joinToString(",")
                else note("那一份不像刚存的，留着不清（${j.optString("created_time")}）")
            }
            val url = j.optString("web_content_link").ifEmpty { j.optJSONArray("medias")?.optJSONObject(0)?.optJSONObject("link")?.optString("url").orEmpty() }
            if (url.startsWith("http")) return Direct(url, mapOf("User-Agent" to Pan.PC_UA), j.optString("size").toLongOrNull() ?: f.size)
            delay(1000)
        }
        throw PanError(PanError.Kind.OTHER, "PikPak 没给下载地址，过会儿再试", "PIKPAK · 没有地址")
    }

    // ———— 磁力：交给 PikPak 在云端存 ————

    /**
     * 把磁力交给 PikPak 存进他的盘，存好了回里面的文件。任务号记在 s.state 里：没存完就超时的，再打开接着等，不重复建。
     * 走到哪一步写进 [PanShare.cloud]，弹层照着画。冷门的要等很久：头一分半两秒问一次，之后五秒，过五分钟十五秒，半小时才先停。
     * 存下来的留在他盘里，不清。接口照 OpenList drivers/pikpak 的 OfflineDownload / OfflineList。
     */
    private suspend fun cloud(s: PanShare): PanRoot {
        if (tok == null) throw noLogin("没有登录")
        val c = s.cloud
        var task = s.state["task"].orEmpty()
        var file = s.state["file"].orEmpty()
        if (task.isEmpty()) {
            val b = JSONObject().put("kind", "drive#file").put("upload_type", "UPLOAD_TYPE_URL").put("url", JSONObject().put("url", s.link)).put("folder_type", "DOWNLOAD")
            Torrent.nameOf(s.link).takeIf { it.isNotEmpty() }?.let { b.put("name", it) }
            val t = call("POST", "files", body = b).optJSONObject("task") ?: throw PanError(PanError.Kind.OTHER, "PikPak 没接下这条磁力", "PIKPAK · 没有任务")
            task = t.optString("id"); file = t.optString("file_id")
            s.state["task"] = task; s.state["file"] = file
            c.begin()
        }
        c.step = 1
        var done = false
        var lost = 0
        val t0 = CloudProgress.now()
        while (true) {
            val gone = CloudProgress.now() - t0
            if (gone > 30 * 60_000L) break
            val every = if (gone < 90_000) 2000L else if (gone < 300_000) 5000L else 15_000L
            val a = try { call("GET", "tasks", "type" to "offline", "thumbnail_size" to "SIZE_SMALL", "limit" to 100,
                "filters" to """{"phase":{"in":"PHASE_TYPE_RUNNING,PHASE_TYPE_ERROR,PHASE_TYPE_COMPLETE,PHASE_TYPE_PENDING"}}""").optJSONArray("tasks") ?: JSONArray() }
                // 等的时间长，中间断一两下网不算失败
                catch (e: PanError) { if (e.kind != PanError.Kind.NET || ++lost > 5) throw e; delay(every); continue }
            lost = 0
            var m: JSONObject? = null
            for (k in 0 until a.length()) { val o = a.optJSONObject(k) ?: continue; if (o.optString("id") == task) { m = o; break } }
            if (m != null) {
                m.optString("file_size").toLongOrNull()?.takeIf { it > 0 }?.let { c.size = it }
                m.optString("file_id").takeIf { it.isNotEmpty() }?.let { file = it; s.state["file"] = it }
                when (m.optString("phase")) {
                    "PHASE_TYPE_COMPLETE" -> done = true
                    "PHASE_TYPE_ERROR" -> {
                        s.state.remove("task"); s.state.remove("file")
                        throw PanError(PanError.Kind.OTHER, "PikPak 没存下来：${m.optString("message").ifEmpty { "没说原因" }.take(60)}", "PIKPAK · 云端任务出错")
                    }
                    else -> c.frac = maxOf(c.frac, m.optInt("progress").coerceIn(0, 99) / 100f)
                }
            } else if (file.isNotEmpty()) done = true   // 任务清单里没有它了：当作存好了，下面去看那一份在不在
            if (done) break
            delay(every)
        }
        if (!done || file.isEmpty()) { c.late = true; throw PanError(PanError.Kind.OTHER, "PikPak 还在云端存，过一会儿回来接着等", "PIKPAK · 云端还没存完") }
        c.step = 2
        val f = try { call("GET", "files/$file", "_magic" to "2021", "usage" to "FETCH", "thumbnail_size" to "SIZE_LARGE") }
            catch (e: PanError) { if (e.kind == PanError.Kind.GONE) { s.state.remove("task"); s.state.remove("file") }; throw e }
        val name = f.optString("name")
        val files = if (f.optString("kind") == "drive#folder") mine(PanFile(file, name, 0, true, path = ""))
            else listOf(PanFile(file, name, f.optString("size").toLongOrNull() ?: -1, false))
        c.step = 3
        return PanRoot(name.ifEmpty { Torrent.nameOf(s.link) }, files)
    }

    /** 列他自己盘里的一个文件夹。 */
    private suspend fun mine(dir: PanFile): List<PanFile> {
        val out = ArrayList<PanFile>()
        var page = ""
        do {
            val j = call("GET", "files", "parent_id" to dir.id, "thumbnail_size" to "SIZE_LARGE", "with_audit" to "true", "limit" to 100, "page_token" to page, "filters" to FILTER)
            val a = j.optJSONArray("files") ?: JSONArray()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val name = o.optString("name")
                out += PanFile(o.optString("id"), name, o.optString("size").toLongOrNull() ?: -1, o.optString("kind") == "drive#folder",
                    path = if (dir.path.isEmpty()) name else "${dir.path}/$name")
            }
            page = j.optString("next_page_token")
        } while (page.isNotEmpty() && out.size < 5000)
        return out
    }

    /** 转存一个文件，回它在他盘里的编号。 */
    private suspend fun restore(s: PanShare, f: PanFile): String {
        val b = JSONObject().put("share_id", s.id).put("pass_code_token", s.state["pass"].orEmpty())
            .put("file_ids", JSONArray().put(f.id)).put("params", JSONObject().put("trace_file_ids", f.id))
        f.extra["up"]?.takeIf { it.isNotEmpty() }?.let { b.put("ancestor_ids", JSONArray(it.split(','))) }
        val j = call("POST", "share/restore", body = b)
        check(j, s)
        fun id(p: JSONObject?) = runCatching { JSONObject(p?.optString("trace_file_ids").orEmpty()).optString(f.id) }.getOrDefault("")
        if (j.optString("restore_status") == "RESTORE_COMPLETE") id(j.optJSONObject("params")).takeIf { it.isNotEmpty() }?.let { return it }
        val task = j.optString("restore_task_id")
        if (task.isNotEmpty()) for (i in 0 until 60) {
            delay(1000)
            val t = call("GET", "tasks/$task")
            val p = t.optJSONObject("params")
            val bad = p?.optString("error_detail").orEmpty()
            if (t.optString("phase") == "PHASE_TYPE_ERROR" || bad.isNotEmpty()) throw fail(0, 200, "restore", t.optString("message").ifEmpty { bad })
            if (t.optString("phase") == "PHASE_TYPE_COMPLETE") { id(p).takeIf { it.isNotEmpty() }?.let { return it }; break }
        }
        throw PanError(PanError.Kind.OTHER, "没能存进你的 PikPak，过会儿再试", "PIKPAK · restore ${j.optString("restore_status")}")
    }

    override suspend fun cleanup(s: PanShare) {
        val ids = s.state.remove("tmp")?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
        if (ids.isEmpty() || tok == null) return
        try { call("POST", "files:batchTrash", body = JSONObject().put("ids", JSONArray(ids))) } catch (_: PanError) { }   // 失败记在诊断里
    }
}

// ———— 签名 ————

internal const val PIK_CLIENT = "YUMx5nI8ZU8Ap8pm"
internal const val PIK_VERSION = "2.0.0"
internal const val PIK_PACKAGE = "mypikpak.com"
private val PIK_SALT = listOf(
    "C9qPpZLN8ucRTaTiUMWYS9cQvWOE", "+r6CQVxjzJV6LCV", "F", "pFJRC", "9WXYIDGrwTCz2OiVlgZa90qpECPD6olt", "/750aCr4lm/Sly/c", "RB+DT/gZCrbV", "",
    "CyLsf7hdkIRxRm215hl", "7xHvLi2tOYP0Y92b", "ZGTXXxu8E/MIWaEDB+Sm/", "1UI3", "E7fP5Pfijd+7K+t6Tg/NhuLq0eEUVChpJSkrKxpO", "ihtqpG6FMt65+Xk+tWUH2", "NhXXU9rg4XXdzo7u5o",
)

private fun md5(s: String): String = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** captcha_sign：官网前端的算法，一串盐挨个接上去做 MD5。官网换了盐，这里要跟着换（抄 OpenList 的 WebAlgorithms）。 */
internal fun pikSign(device: String, ts: String): String =
    "1." + PIK_SALT.fold(PIK_CLIENT + PIK_VERSION + PIK_PACKAGE + device + ts) { a, salt -> md5(a + salt) }
