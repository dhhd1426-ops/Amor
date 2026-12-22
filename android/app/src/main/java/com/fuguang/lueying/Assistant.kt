package com.fuguang.lueying

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 一个模型供应商的固定信息。kind = "openai"（OpenAI 兼容接口）或 "anthropic"。 */
data class Provider(
    val id: String,
    val name: String,
    val kind: String,
    val base: String,
    val path: String,
    val letter: String,
    val note: String = "",
    val hasBalance: Boolean = false,
    /** 用户在「添加供应商」里自己加的（照 Kelivo add_provider_sheet：OpenAI 兼容 / Claude），可删。 */
    val custom: Boolean = false,
)

val BUILTIN_PROVIDERS = listOf(
    Provider("deepseek", "DeepSeek", "openai", "https://api.deepseek.com/v1", "/chat/completions", "D", hasBalance = true),
    Provider("claude", "Claude", "anthropic", "https://api.anthropic.com/v1", "/messages", "C", note = "Anthropic 接口"),
    Provider("gemini", "Gemini", "openai", "https://generativelanguage.googleapis.com/v1beta/openai", "/chat/completions", "G"),
    Provider("openai", "OpenAI", "openai", "https://api.openai.com/v1", "/chat/completions", "O"),
    Provider("grok", "Grok", "openai", "https://api.x.ai/v1", "/chat/completions", "X", note = "xAI"),
    Provider("kimi", "月之暗面 Kimi", "openai", "https://api.moonshot.cn/v1", "/chat/completions", "月"),
    Provider("siliconflow", "硅基流动", "openai", "https://api.siliconflow.cn/v1", "/chat/completions", "硅"),
    // 阿里云百炼的 OpenAI 兼容接口；Key 是哪个地域开的就用哪个地域的地址（QwenSearch.REGIONS）
    Provider("qwen", "通义千问", "openai", "https://dashscope.aliyuncs.com/compatible-mode/v1", "/chat/completions", "千", note = "阿里云百炼"),
    // 用 ChatGPT 账号的套餐额度（Gpt.kt）：没有 Key，登录在「功能 › GPT 控制台」；不出现在供应商设置里
    Provider(Gpt.ID, "ChatGPT", "openai", Gpt.BASE, "/responses", "G", note = "账号套餐"),
)

/** 用户自己加的供应商；AssistantStore 读写。 */
val CUSTOM_PROVIDERS = mutableStateListOf<Provider>()

/** 内置的几家 + 用户自己加的。 */
val PROVIDERS: List<Provider> get() = BUILTIN_PROVIDERS + CUSTOM_PROVIDERS

fun provider(id: String): Provider = PROVIDERS.firstOrNull { it.id == id } ?: BUILTIN_PROVIDERS.first()

/** 用户对某个供应商的设置，只存在本机。 */
data class ProviderConfig(
    val name: String,
    val key: String = "",
    val base: String,
    val path: String,
    val enabled: Boolean = false,
    val balance: Boolean = false,
    val models: List<String> = emptyList(),
) {
    val configured get() = key.isNotBlank()

    companion object {
        fun default(p: Provider) = ProviderConfig(
            name = p.name, base = p.base, path = p.path, balance = p.hasBalance,
            models = DEFAULT_MODELS[p.id].orEmpty(),
        )

        /** 各家现在的主力型号（2026 年 10 月查的官方文档）；以后有新的，在配置页「获取模型」也能拉到。 */
        val DEFAULT_MODELS = mapOf(
            "deepseek" to listOf("deepseek-flash", "deepseek-v4-pro"),
            "claude" to listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5", "claude-fable-5-1"),
            "gemini" to listOf("gemini-4-argon", "gemini-3.8-flash", "gemini-3.5-flash-lite"),
            "openai" to listOf("gpt-6.1-sol", "gpt-6-luna"),
            "grok" to listOf("grok-4.7", "grok-4.3"),
            "kimi" to listOf("kimi-k3", "kimi-k2.6"),
            // 官方文本生成页（2026-11 查）：旗舰 / 均衡 / 轻量。百炼没写列模型的接口，拉不到时就用这几个，别的手动加
            "qwen" to listOf("qwen3.8-max", "qwen3.7-plus", "qwen3.8-flash"),
        )
    }
}

/** 助理设置：名称、各供应商配置、当前用哪个供应商的哪个模型。保存在本机 SharedPreferences。 */
class AssistantStore(private val prefs: Prefs) {
    var name by mutableStateOf("Amor")
    var activeProvider by mutableStateOf("deepseek")
    var activeModel by mutableStateOf("deepseek-flash")
    /** 每个型号选的思考档（「供应商|型号」→ 发出去的原值，见 Effort）；没选过用这家的默认档。 */
    val efforts = mutableStateMapOf<String, String>()
    /** 每个型号开没开模型自带的搜索（「供应商|型号」→ 开着）；没记过是关（QwenSearch）。 */
    val searches = mutableStateMapOf<String, Boolean>()
    /** 最近用过的三个（「供应商|型号」，新的在前），选择模型面板最上面那组。 */
    val recent = mutableStateListOf<String>()
    val configs = mutableStateMapOf<String, ProviderConfig>()
    /** 最近一次查到的余额，只在本次打开 App 期间显示。 */
    val balances = mutableStateMapOf<String, String>()
    /** 供应商的排列顺序（长按拖动调整），存的是 id。 */
    val order = mutableStateListOf<String>().apply { addAll(PROVIDERS.map { it.id }) }

    init {
        PROVIDERS.forEach { configs[it.id] = ProviderConfig.default(it) }
        runCatching {
            val raw = prefs.string(KEY) ?: return@runCatching
            val o = JSONObject(raw)
            name = o.optString("name", "Amor").ifBlank { "Amor" }
            activeProvider = o.optString("provider", "deepseek")
            activeModel = o.optString("model", "deepseek-flash")
            o.optJSONObject("efforts")?.let { e -> e.keys().forEach { k -> efforts[k] = e.optString(k) } }
            o.optJSONObject("searches")?.let { e -> e.keys().forEach { k -> searches[k] = e.optBoolean(k) } }
            o.optJSONArray("recent")?.let { a -> repeat(a.length()) { recent.add(a.getString(it)) } }
            o.optJSONArray("custom")?.let { a ->
                CUSTOM_PROVIDERS.clear()
                repeat(a.length()) { i ->
                    val c = a.optJSONObject(i) ?: return@repeat
                    val id = c.optString("id").takeIf { it.isNotBlank() && BUILTIN_PROVIDERS.none { b -> b.id == it } } ?: return@repeat
                    val kind = if (c.optString("kind") == "anthropic") "anthropic" else "openai"
                    val p = Provider(id, c.optString("name").ifBlank { "自定义" }, kind, c.optString("base"), c.optString("path").ifBlank { defaultPath(kind) },
                        c.optString("letter").ifBlank { "#" }, custom = true)
                    CUSTOM_PROVIDERS += p
                    configs[id] = ProviderConfig.default(p).copy(models = emptyList())
                }
                order.addAll(CUSTOM_PROVIDERS.map { it.id }.filter { it !in order })
            }
            o.optJSONArray("order")?.let { a ->
                val saved = List(a.length()) { a.getString(it) }.filter { id -> PROVIDERS.any { it.id == id } }.distinct()
                order.clear(); order.addAll(saved + PROVIDERS.map { it.id }.filter { it !in saved })
            }
            val cs = o.optJSONObject("configs") ?: JSONObject()
            PROVIDERS.forEach { p ->
                val c = cs.optJSONObject(p.id) ?: return@forEach
                val d = ProviderConfig.default(p)
                configs[p.id] = ProviderConfig(
                    name = c.optString("name", d.name),
                    key = c.optString("key", ""),
                    base = c.optString("base", d.base),
                    path = c.optString("path", d.path),
                    enabled = c.optBoolean("enabled", false),
                    balance = c.optBoolean("balance", d.balance),
                    // 以前存的是空列表（那时只有 DeepSeek 带默认型号）：补上现在的默认型号
                    models = c.optJSONArray("models")?.let { a -> List(a.length()) { a.getString(it) } }?.takeIf { it.isNotEmpty() || p.custom } ?: d.models,
                )
            }
        }
        if (recent.isEmpty()) recent.add("$activeProvider|$activeModel")
        // ChatGPT 这一家不看存下来的设置，只看 Gpt 自己的登录状态
        Gpt.init(prefs.app); Gpt.fill(this)
    }

    // 思考写法按这家现在填的地址认（中转站、自建代理）
    init {
        Effort.baseOf = { config(it).base }
        // 换到设了默认聊天模型的助理：模型跟着换（Kelivo 助理的 chatModel）
        AssistantExt.useModel = { s -> s.split("|", limit = 2).takeIf { it.size == 2 }?.let { (pid, m) -> if (PROVIDERS.any { it.id == pid }) use(pid, m) } }
    }

    fun config(id: String): ProviderConfig = configs[id] ?: ProviderConfig.default(provider(id))

    fun update(id: String, c: ProviderConfig) { configs[id] = c; save() }

    fun use(providerId: String, model: String) {
        activeProvider = providerId; activeModel = model
        val k = "$providerId|$model"
        recent.remove(k); recent.add(0, k); while (recent.size > 3) recent.removeAt(recent.lastIndex)
        val c = config(providerId)
        if (!c.enabled && c.configured) configs[providerId] = c.copy(enabled = true)
        save()
    }

    fun rename(v: String) { name = v; save() }

    /** 添加供应商：返回新的 id。名字没填用接口类型的默认名；id 不和已有的重。 */
    fun addProvider(kind: String, name: String, key: String, base: String, path: String, enabled: Boolean): String {
        val k = if (kind == "anthropic") "anthropic" else "openai"
        val shown = name.trim().ifBlank { if (k == "anthropic") "Claude" else "OpenAI" }
        val stem = "custom-" + (shown.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "p" })
        var id = stem; var n = 2
        while (PROVIDERS.any { it.id == id }) id = "$stem-${n++}"
        val p = Provider(id, shown, k, base.trim().trimEnd('/'), path.trim().ifBlank { defaultPath(k) }, shown.take(1).uppercase(), custom = true)
        CUSTOM_PROVIDERS += p
        configs[id] = ProviderConfig(name = shown, key = key.trim(), base = p.base, path = p.path, enabled = enabled)
        order += id
        save()
        return id
    }

    /** 删掉自己加的供应商；正在用它的全局模型、助理的默认模型一起退回去。 */
    fun removeProvider(id: String) {
        if (CUSTOM_PROVIDERS.none { it.id == id }) return
        CUSTOM_PROVIDERS.removeAll { it.id == id }
        configs.remove(id); order.remove(id); balances.remove(id)
        recent.removeAll { it.startsWith("$id|") }
        AssistantExt.dropProvider(id)
        if (activeProvider == id) {
            val next = ready().firstOrNull() ?: BUILTIN_PROVIDERS.first()
            activeProvider = next.id; activeModel = config(next.id).models.firstOrNull().orEmpty()
        }
        save()
    }

    private fun effortKey(pid: String, model: String) = pid + "|" + model.trim().lowercase()

    /** 这个型号现在用哪一档（原值）；没档位可选的型号是 null。 */
    fun effort(pid: String = activeProvider, model: String = activeModel): String? {
        val spec = Effort.spec(pid, model)
        if (spec.levels.isEmpty()) return null
        // 照 Kelivo selectReasoningRequest：这个型号选过的 → 助理设置里的思考默认档 → 型号默认
        val v = efforts[effortKey(pid, model)] ?: AssistantExt.of(Memory.active).think?.let { Effort.fit(spec, it) }
        return spec.levels[spec.index(v)].value
    }

    fun setEffort(value: String, pid: String = activeProvider, model: String = activeModel) { efforts[effortKey(pid, model)] = value; save() }

    /** 这个型号这一轮用不用它自带的搜索：型号得支持、没被拒过、而且开着。 */
    fun search(pid: String = activeProvider, model: String = activeModel): Boolean =
        QwenSearch.offered(pid, model) && searches[effortKey(pid, model)] == true

    fun setSearch(on: Boolean, pid: String = activeProvider, model: String = activeModel) { searches[effortKey(pid, model)] = on; save() }

    /** 按用户排好的顺序。 */
    fun ordered(): List<Provider> = order.mapNotNull { id -> PROVIDERS.firstOrNull { it.id == id } }

    fun move(from: Int, to: Int) {
        if (from == to || from !in order.indices || to !in order.indices) return
        order.add(to, order.removeAt(from)); save()
    }

    /** 填了密钥的供应商，按列表顺序。 */
    fun ready(): List<Provider> = ordered().filter { config(it.id).configured }

    fun save() {
        val cs = JSONObject()
        configs.forEach { (id, c) ->
            cs.put(id, JSONObject().apply {
                put("name", c.name); put("key", c.key); put("base", c.base); put("path", c.path)
                put("enabled", c.enabled); put("balance", c.balance); put("models", JSONArray(c.models))
            })
        }
        prefs.putString(KEY, JSONObject().apply {
            put("name", name); put("provider", activeProvider); put("model", activeModel); put("efforts", JSONObject(efforts.toMap())); put("searches", JSONObject(searches.toMap())); put("recent", JSONArray(recent.toList())); put("configs", cs); put("order", JSONArray(order.toList()))
            put("custom", JSONArray(CUSTOM_PROVIDERS.map { JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind).put("base", it.base).put("path", it.path).put("letter", it.letter) }))
        }.toString())
    }

    companion object {
        private const val KEY = "assistant-config"
        fun defaultPath(kind: String) = if (kind == "anthropic") "/messages" else "/chat/completions"
    }
}

/** 联网：列出模型、测试某个模型、查 DeepSeek 余额。失败时返回一句能看懂的中文原因。 */
object AssistantApi {
    private fun trim(base: String) = base.trim().trimEnd('/')

    private fun open(url: String, c: ProviderConfig, p: Provider, method: String = "GET"): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 12_000
        conn.readTimeout = 20_000
        if (p.kind == "anthropic") {
            conn.setRequestProperty("x-api-key", c.key.trim())
            conn.setRequestProperty("anthropic-version", "2023-06-01")
        } else {
            conn.setRequestProperty("Authorization", "Bearer " + c.key.trim())
        }
        conn.setRequestProperty("Accept", "application/json")
        return conn
    }

    private fun read(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
            throw IllegalStateException(
                when (code) {
                    401, 403 -> "密钥不对或没有权限（$code）"
                    402 -> "账户余额不足（402）"
                    404 -> "地址不对，找不到接口（404）"
                    429 -> "请求太频繁或额度用完（429）"
                    else -> "出错了（$code）" + (msg?.takeIf { it.isNotBlank() }?.let { "：" + it.take(80) } ?: "")
                },
            )
        }
        return body
    }

    private fun friendly(e: Throwable): String = when (e) {
        is IllegalStateException -> e.message ?: "出错了"
        is java.net.UnknownHostException -> "连不上服务器，检查网络或地址"
        is java.net.SocketTimeoutException -> "连接超时，稍后再试"
        is java.net.MalformedURLException -> "地址格式不对"
        else -> "连接失败：" + (e.message ?: e.javaClass.simpleName).take(60)
    }

    /** 列型号，回「通了的地址 to 型号」：填的地址不通就补上 /v1 再试（ApiBase），调用的人把通了的那个存下。 */
    suspend fun models(p: Provider, c: ProviderConfig): Result<Pair<String, List<String>>> = withContext(Dispatchers.IO) {
        runCatching {
            if (p.id == Gpt.ID) return@runCatching c.base to Gpt.models.map { it.slug }
            if (c.key.isBlank()) throw IllegalStateException("先填 API Key")
            var bad: Throwable? = null
            for (b in ApiBase.candidates(c.base)) {
                val r = runCatching { b to list(p, c, b) }
                r.getOrNull()?.let { return@runCatching it }
                // 说得最准的留下：密钥、余额这类比「地址不对」有用
                val e = r.exceptionOrNull()!!
                if (bad == null || bad is NotApi || bad.message.orEmpty().contains("404")) bad = e
            }
            throw bad ?: IllegalStateException("地址格式不对")
        }.recoverCatching { throw IllegalStateException(friendly(it)) }
    }

    /** 回的不是接口的样子（多半是网站自己的网页）。 */
    private class NotApi : IllegalStateException("地址不对，对方回的是网页，不是接口")

    private fun list(p: Provider, c: ProviderConfig, base: String): List<String> {
        val body = read(open(trim(base) + "/models", c, p))
        val arr = runCatching { JSONObject(body) }.getOrNull()?.optJSONArray("data") ?: throw NotApi()
        // 有的家在列表里写了窗口多大：记下来，前情按它算什么时候整理（第 394 版）
        for (k in 0 until arr.length()) arr.optJSONObject(k)?.let { o ->
            val n = listOf("context_length", "context_window", "max_context_length", "max_input_tokens", "max_model_len").firstNotNullOfOrNull { key -> o.optInt(key, 0).takeIf { it > 0 } }
            if (n != null) CtxWin.know(p.id, o.optString("id"), n)
        }
        return List(arr.length()) { arr.getJSONObject(it).optString("id") }.filter { it.isNotBlank() }
    }

    /** 发一条极短的消息，确认这个模型能用。 */
    suspend fun ping(p: Provider, c: ProviderConfig, model: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (p.id == Gpt.ID) { Gpt.ask(model, "", "hi"); return@runCatching }
            if (c.key.isBlank()) throw IllegalStateException("先填 API Key")
            val path = c.path.trim().let { if (it.startsWith("/")) it else "/$it" }
            val conn = open(trim(c.base) + path, c, p, "POST")
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            val payload = JSONObject().apply {
                put("model", model)
                put("max_tokens", 1)
                if (p.id == "deepseek") put("thinking", JSONObject().put("type", "disabled"))
                if (p.id == "qwen") put("enable_thinking", false)
                put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray()) }
            read(conn)
            Unit
        }.recoverCatching { throw IllegalStateException(friendly(it)) }
    }

    /** DeepSeek 余额：返回“余额 ¥4.70 · 赠送 0.00 · 充值 4.70”。 */
    suspend fun balance(p: Provider, c: ProviderConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (c.key.isBlank()) throw IllegalStateException("先填 API Key")
            val root = trim(c.base).removeSuffix("/v1")
            val body = read(open("$root/user/balance", c, p))
            val info = JSONObject(body).optJSONArray("balance_infos")?.optJSONObject(0)
                ?: throw IllegalStateException("没查到余额")
            val sign = if (info.optString("currency") == "USD") "$" else "¥"
            "余额 $sign${info.optString("total_balance")} · 赠送 ${info.optString("granted_balance")} · 充值 ${info.optString("topped_up_balance")}"
        }.recoverCatching { throw IllegalStateException(friendly(it)) }
    }
}

/** 一条聊天消息。role = "user" / "assistant"。 */
/** files：你发来的照片和文件（Attach.kt 的引用）。imgs：这条回复里的图片引用（SentPics 的 "pic:…"）。works：这条回复里做的作品 id，workAt：每张卡插在正文第几个字后面（照她做的先后，旧记录没有就都在最后）。steps：这轮用过的工具（思考过程时间线）。 */
data class ChatMsg(val role: String, val text: String, val think: String = "", val imgs: List<String> = emptyList(), val at: Long = System.currentTimeMillis(), val works: List<String> = emptyList(), val steps: List<ToolStep> = emptyList(), val clips: List<String> = emptyList(), val files: List<String> = emptyList(), val workAt: List<Int> = emptyList(),
    /** 这条是哪家答的（定思考样式）；旧记录是空的。 */ val pid: String = "",
    /** 想了多久（毫秒）；旧记录是 0。 */ val thinkMs: Long = 0,
    /** 这一轮之后她记下的做事经验（Mem.id，Lessons.kt）；回复下面多一行「记住了一件事」。 */ val lesson: String = "",
    /** 她按约定主动来找你说的这句（Pacts.kt）：约定的名字；回复上面一行小字「早报 · 按约定」。 */ val pact: String = "",
    /** Durable partial reply; never treated as a successfully finished turn. */ val interrupted: Boolean = false,
    /** 群聊里这条是谁说的（Persona.id，Groups.kt）；空的 = 这段对话自己的那位。 */ val by: String = "")

/** 把思考原文切成段：按空行分；只有一段时按句号分成几小段。 */
fun thinkSegments(raw: String): List<String> {
    val t = raw.trim()
    if (t.isEmpty()) return emptyList()
    val paras = t.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
    if (paras.size > 1) return paras
    val sents = Regex("[^。！？!?\\n]+[。！？!?]?").findAll(t).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
    return sents.chunked(3).map { it.joinToString("") }
}

/** 一段话的第一句，最多 n 个字。 */
fun firstSentence(s: String, n: Int = 28): String {
    val one = Regex("[^。！？!?\\n]+").find(s.trim())?.value?.trim().orEmpty()
    return if (one.length > n) one.take(n) + "…" else one
}

/** 思考里最新的一句（正在写的那句）。 */
fun latestSentence(raw: String, n: Int = 28): String {
    val parts = Regex("[^。！？!?\\n]+").findAll(raw).map { it.value.trim() }.filter { it.length > 1 }.toList()
    val last = parts.lastOrNull().orEmpty()
    return if (last.length > n) "…" + last.takeLast(n) else last
}

/** 思考结束后的一句总结：取最后一段的第一句。 */
fun thinkSummary(raw: String): String = thinkSegments(raw).lastOrNull()?.let { firstSentence(it, 32) }.orEmpty()

/** 这一轮对话可以用的工具：工具说明、怎么执行、执行时告诉界面一声。 */
class Tools(
    val specs: List<ToolSpec>,
    val run: suspend (String, JSONObject) -> ToolOut,
    val onUse: suspend (String) -> Unit,
    /** 每做完一步工具问一声：你在她做事时又发来的话（没有就是 null），她接着做时一起看到。 */
    val inbox: suspend () -> String? = { null },
    /** 做作品的参数还在流式来：名字、已写多少字、开头一段（取标题）。 */
    val onDraft: (String, Int, String) -> Unit = { _, _, _ -> },
    val onEffort: (suspend (String?) -> Unit)? = null,
    val finished: () -> Boolean = { false },
    val maxRounds: Int = 10,
    val imageHistoryBatches: Int = 0,
    val beforeFinish: suspend () -> String? = { null },
    /** 这个工具的旧调用（比如后台一稿稿 make_work 的整页 HTML）只留最新一次的参数，前面的换成一句话，每轮少发几万字。 */
    val keepLatest: String? = null,
)

/**
 * 她说「做好了」却没调用工具时用（2026-10 DeepSeek 真机：先说「写好了，卡在下面」，作品没做）。
 * 只看这一轮最后那段正文；整轮里调用过 make_work / edit_work 就不管。
 */
/** 一轮里最多连着用几次工具（看素材、看原稿、交代作品、上网查都算一次）。2026-10 以前是 5，看 6 件素材再看原稿就用完了。 */
private const val MAX_ROUNDS = 10
private const val CAP_NOTE = "（这是 App 的提醒，不是对方说的话：这一轮能用工具的次数用完了，现在不能再动手。如实告诉对方做到了哪一步，还没做的就说还没做，等他说一声你再接着做。别说已经做好。）"

object Claims {
    private val DONE = Regex("(写|做|改|弄|搭|画|排)(好|完)了|已经(写|做|改|弄|搭|生成)(好|完|出来)|生成好了|做出来了|卡(片)?(就)?(在|放在)下面|(在|放在)下面(的卡|那张)")
    fun saysDone(text: String) = DONE.containsMatchIn(text)
    const val NUDGE = "（这是 App 的提醒，不是对方说的话：你刚才说作品做好了 / 改好了，可这一轮你没有调用 make_work 或 edit_work，作品卡并没有出现。" +
        "要做就现在真的调用工具去做，等它回来再说；如果你其实没打算做作品，就自然地接着聊。不要提这条提醒，也不用道歉。）"

    /** 他明说让她记：单一个「记」字，或「记住 / 记一下 / 别忘了 / 写进记忆」这类话。 */
    private val ASK = Regex("^\\s*记[。.!！~～]*\\s*\$|记(住|下|着|好|牢|一下|到|进)|(别|不要|不许|不准)忘|(写|存|加|放)(进|到|入)记忆|remember", RegexOption.IGNORE_CASE)
    /** 是在问她记了没有、或在说没记，不是让她记。 */
    private val ASK_NOT = Regex("记(住|下|好|牢|着)(来)?了?(吗|没|嘛|么)|记(不|没)(住|下|得)|没有?记")
    /** 长长一段（贴进来的小说、资料）里碰巧有「记住」不算，只认短话。 */
    fun asksNote(said: String) = said.length <= 200 && ASK.containsMatchIn(said) && !ASK_NOT.containsMatchIn(said)

    private val NOTED = Regex("(?<!没有)(?<![没未不别])(记|存)(下|住|好|牢|上)(来)?了|(?<![没未不])已经?(记|存)(下|住|好|牢|上)|(?<!不)会(一直|好好)?记(住|着|下|好)|记在心(里|上)|记着(呢|了)")
    fun saysNoted(text: String) = NOTED.containsMatchIn(text)
    fun noteNudge(tool: String) = "（这是 App 的提醒，不是对方说的话：他刚才让你记住一件事，你也答应了，可这一轮你没有调用 $tool，这件事并没有记上。" +
        "要记就现在调用 $tool 把它写下来，写完不用把答应的话再说一遍；这件事不该记、或者你不打算记，就照实告诉他没记上和原因。不要提这条提醒，也不用道歉。）"
}

/**
 * 他明说让她记，她嘴上答应了，这一轮却什么都没记（2026-12 真机：他说「记」，她答「记下了」，没调用工具，记忆页没多东西）。
 * 每轮一个：她要收尾时核对一次，提醒她真去写，或者改口照实说没记上。和上面作品那条是同一类事。
 */
class NoteNudge(private val asked: Boolean, private val tool: String) {
    private var kept = false
    private var sent = false

    /** 这一轮做成的工具：写记忆、改记忆、改画像、记约定、写世界书、定闹钟、记日历，都算真记了。 */
    fun did(name: String) { if (name in KEEPS) kept = true }

    fun beforeFinish(said: String): String? {
        if (sent || !asked || kept || !Claims.saysNoted(said)) return null
        sent = true
        return Claims.noteNudge(tool)
    }

    private companion object {
        val KEEPS = setOf(MemK.UPDATE, MemK.EDIT, MemK.PROFILE, Memory.REMEMBER, Memory.WRITE, Pacts.SET, WbTools.WRITE, ClockTools.ALARM, ClockTools.ADD, ClockTools.EDIT)
    }
}

/** 做事中途收到的话，放进工具结果后面给她看。 */
private fun midTurn(q: String) = "（你在忙的时候，${Memory.userCall}又说：）\n$q\n\n（把这句也放在心上，接着做。）"

/** 工具结果：文字，加上要给模型看的图片。 */
class ToolOut(val text: String, val images: List<ToolImage> = emptyList(), val failed: Boolean = false)

/** 给模型的一个工具：名字、说明、参数的 JSON Schema。 */
class ToolSpec(val name: String, val description: String, val schema: org.json.JSONObject)
class ToolImage(val mime: String, val base64: String, val caption: String = "")

/**
 * 流式对话：OpenAI 兼容接口（stream=true 的 SSE）或 Anthropic messages 接口。
 * 每收到一段正文调 onText，收到思考过程调 onThink（只用来显示“正在思考”）。
 * 带工具时：模型要用工具 → 执行 → 把结果发回去 → 继续写，最多来回几轮。
 */
object ChatApi {
    private fun trim(base: String) = base.trim().trimEnd('/')

    /** 这家不认思考参数或工具（400 / 422）。 */
    private class Rejected : Exception()
    /** 报错点名了某个参数，已经记进 ModelFit：去掉它重新发。 */
    private class Adapted : Exception()

    private class Call(var id: String = "", val name: StringBuilder = StringBuilder(), val args: StringBuilder = StringBuilder()) { var told = -1 }

    /** 做作品的参数还在一段段来：告诉聊天页卡片该占位了、写到多少字（每 400 字一次）。 */
    private suspend fun draft(tools: Tools?, call: Call) {
        if (tools == null || call.name.isEmpty() || (call.told >= 0 && call.args.length - call.told < 400)) return
        val n = call.name.toString(); if (n != Works.MAKE && n != Works.EDIT) return
        call.told = call.args.length
        val len = call.args.length; val head = call.args.substring(0, minOf(len, 800))
        withContext(Dispatchers.Main) { tools.onDraft(n, len, head) }
    }

    /** 一次请求的结果。 */
    private class Round(val text: String, val reasoning: String, val calls: List<Call>, val blocks: JSONArray)

    /** 这一轮聊天用的温度和 Top P；null = 不带，交给供应商默认。 */
    @Volatile var temperature: Float? = null
    @Volatile var topP: Float? = null
    /** 这一轮聊天的助理设置（Kelivo）：最大 Token 数、自定义 Header / Body；null = 没有（后台任务等）。 */
    @Volatile var ext: AsstExt? = null
    /** 这一轮里 App 认出的岔子（Lessons.CLAIM 说做好了没动手、Lessons.CAP 工具用到顶）；每次 stream 开始时清空。 */
    val slips: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    /** 这一轮第一次发出去，供应商说用了多少 token（usage；没回就是 0）。前情按它算要不要整理（第 394 版）。 */
    @Volatile var firstInput = 0

    suspend fun stream(
        p: Provider,
        c: ProviderConfig,
        model: String,
        system: String,
        history: List<ChatMsg>,
        /** 这一档发出去的原值（Effort）：Effort.OFF 是关掉思考；null 是什么思考参数都不带。 */
        effort: String?,
        onThink: suspend (String) -> Unit,
        tools: Tools? = null,
        /** 模型不支持工具时，放进 system 提示的补充内容。 */
        fallback: (suspend () -> String)? = null,
        /** 只在真的带上工具时才拼进 system 的说明：工具被去掉了还写着「你有笔」，她会说做好了其实没做。 */
        toolNote: String = "",
        /** 不是 null：这一轮用模型自带的搜索（QwenSearch），真查了就叫它一声。 */
        search: (() -> Unit)? = null,
        onRoundEnd: suspend () -> Unit = {},
        onText: suspend (String) -> Unit,
    ) {
        slips.clear()
        firstInput = 0
        // 先按 ModelFit 认这个模型（认过 / 学过的参数一开始就不带）；报错点名了哪个参数就记下、去掉重发（最多 5 次）；思考档位先一档档往下退，退到底才不带。
        repeat(5) {
            // 自带搜索被拒过（ModelFit 记了 search），这一轮就不带
            val s = search?.takeIf { QwenSearch.offered(p.id, model) }
            try { return tiers(p, c, model, system, history, effort, onThink, tools, fallback, toolNote, s, onRoundEnd, onText) } catch (_: Adapted) { }
        }
        tiers(p, c, model, system, history, effort, onThink, tools, fallback, toolNote, search?.takeIf { QwenSearch.offered(p.id, model) }, onRoundEnd, onText)
    }

    private suspend fun tiers(
        p: Provider, c: ProviderConfig, model: String, system: String, history: List<ChatMsg>, effort: String?,
        onThink: suspend (String) -> Unit, tools: Tools?, fallback: (suspend () -> String)?, toolNote: String, search: (() -> Unit)?, onRoundEnd: suspend () -> Unit, onText: suspend (String) -> Unit,
    ) {
        // 报错没点名时：先怀疑工具，再怀疑思考参数，逐个去掉再发；null = 什么思考参数都不带
        val hasTools = tools != null && !ModelFit.drops(p.id, model, "tools")
        val tries = listOf(effort to hasTools, effort to false, null to hasTools, null to false).distinct()
        // 关闭时就算模型自己想了也不显示
        val show: suspend (String) -> Unit = if (effort == Effort.OFF) ({ }) else onThink
        tries.forEachIndexed { i, (lv, useTools) ->
            try {
                val sys = when {
                    tools == null -> system
                    useTools -> system + toolNote
                    else -> system + "\n\n这一会儿你手边那些本事用不上：记不了事，也做不了作品。没真做出来的东西，别说已经做好了；他让你记什么，照实说这会儿记不了，别说记下了。" +
                        (fallback?.let { "\n\n" + runCatching { it() }.getOrDefault("") } ?: "")
                }
                conversation(p, c, model, sys, history, lv, if (useTools) tools else null, show, search, onRoundEnd, onText)
                // 去掉思考参数、工具留着就通了：这个模型不收思考参数，记下来，下次直接不带
                if (lv == null && effort != null && useTools == hasTools) ModelFit.learn(p.id, model, "think")
                return
            } catch (e: Rejected) {
                if (i == tries.lastIndex) throw IllegalStateException("出错了（400）")
            }
        }
    }

    private suspend fun conversation(
        p: Provider, c: ProviderConfig, model: String, system: String, history: List<ChatMsg>,
        effort: String?, tools: Tools?, onThink: suspend (String) -> Unit, search: (() -> Unit)?, onRoundEnd: suspend () -> Unit, onText: suspend (String) -> Unit,
    ) {
        val anthropic = p.kind == "anthropic"
        val msgs = JSONArray()
        if (!anthropic) msgs.put(JSONObject().put("role", "system").put("content", system))
        // 要回传思考的型号（Kelivo 的 replay：DeepSeek、Kimi、GLM、MiMo…）思考模式下带工具：每一条回复的思考都要带回去，没想过的也要带一个空的，
        // 少一条就 400，然后会退成不带工具再发，她就只能嘴上说「做好了」（作品卡丢失的根子）
        val echo = Effort.echoes(p, model) && tools != null && effort != Effort.OFF
        // 做事中途收到新消息时，那一段回复可能没有正文：空的不带，免得供应商报错
        // 你发来的照片、文件：最近两条带东西的原样带上，更早的只说一句
        val withFiles = history.indices.filter { history[it].role == "user" && history[it].files.isNotEmpty() }.takeLast(2).toSet()
        val sees = Attach.vision(p.id, model)
        val textMax = Attach.textMax(CtxWin.window(p.id, model))
        // 读照片、PDF 转 base64、渲染 PDF 页：放到后台线程（以前在主线程，发带图的消息时界面会顿一下）
        withContext(Dispatchers.IO) { history.forEachIndexed { i, it ->
            if (it.role == "assistant" && it.text.isBlank()) return@forEachIndexed
            val body: Any = when {
                it.role == "assistant" -> ToolText.clean(it.text)
                it.files.isNotEmpty() -> Attach.content(it, anthropic, sees, i in withFiles, textMax)
                else -> it.text
            }
            val m = JSONObject().put("role", it.role).put("content", body)
            if (echo && it.role == "assistant") m.put(Effort.echoField(p, model), it.think)
            msgs.put(m)
        } }
        val maxRounds = tools?.maxRounds?.coerceIn(1, 40) ?: MAX_ROUNDS
        var round = 0
        var worked = false
        var nudged = false
        while (true) {
            // 工具次数到顶：以前是悄悄收走工具，她还以为能动手，写了调用也被丢掉，只能嘴上说「做好了」。现在明说
            if (round == maxRounds && tools != null) {
                slips += Lessons.CAP
                val last = msgs.optJSONObject(msgs.length() - 1)
                val arr = last?.optJSONArray("content")
                if (anthropic && last?.optString("role") == "user" && arr != null) arr.put(JSONObject().put("type", "text").put("text", CAP_NOTE))
                else msgs.put(JSONObject().put("role", "user").put("content", CAP_NOTE))
            }
            ToolImages.trim(msgs, tools?.imageHistoryBatches ?: 0)
            tools?.keepLatest?.let { DraftTrim.trim(msgs, it) }
            val r = once(p, c, model, system, msgs, effort, if (round < maxRounds) tools else null, round == 0, onThink, search, onText)
            onRoundEnd()
            if (r.calls.any { it.name.toString() in setOf(Works.MAKE, Works.EDIT, WorkJobs.START) }) worked = true
            // 嘴上说「做好了 / 卡在下面」，这一轮却没真的调用做作品的工具：提醒她一次，接着真的去做
            if (r.calls.isEmpty() && tools != null && round < maxRounds && !nudged && !worked && Claims.saysDone(r.text)) {
                nudged = true; round++; slips += Lessons.CLAIM
                if (r.text.isNotBlank()) msgs.put(if (anthropic) JSONObject().put("role", "assistant").put("content", r.blocks) else JSONObject().put("role", "assistant").put("content", r.text).apply { if (Effort.echoes(p, model) && (echo || r.reasoning.isNotEmpty())) put(Effort.echoField(p, model), r.reasoning) })
                msgs.put(JSONObject().put("role", "user").put("content", Claims.NUDGE))
                continue
            }
            if (r.calls.isEmpty() && tools != null && round < maxRounds) {
                val followup = tools.inbox()?.let { midTurn(it) } ?: tools.beforeFinish()
                if (followup != null) {
                    if (r.text.isNotBlank()) msgs.put(if (anthropic) JSONObject().put("role", "assistant").put("content", r.blocks)
                        else JSONObject().put("role", "assistant").put("content", r.text).apply {
                            if (echo || (Effort.echoes(p, model) && r.reasoning.isNotEmpty())) put(Effort.echoField(p, model), r.reasoning)
                        })
                    msgs.put(JSONObject().put("role", "user").put("content", followup))
                    round++
                    continue
                }
            }
            if (r.calls.isEmpty() || tools == null || round >= maxRounds) return
            round++
            if (anthropic) {
                msgs.put(JSONObject().put("role", "assistant").put("content", r.blocks))
                val results = JSONArray()
                val outs: List<ToolOut> = if (r.calls.size > 1 && r.calls.all { it.name.toString() in READ_ONLY }) coroutineScope {
                    r.calls.map { call -> async { tools.onUse(call.name.toString()); tools.run(call.name.toString(), args(call)) } }.map { it.await() }
                } else r.calls.map { call -> tools.onUse(call.name.toString()); tools.run(call.name.toString(), args(call)) }
                r.calls.forEachIndexed { k, call ->
                    val out = outs[k]
                    val content: Any = if (out.images.isEmpty()) out.text else JSONArray().apply {
                        put(JSONObject().put("type", "text").put("text", out.text))
                        out.images.forEach { im ->
                            if (im.caption.isNotBlank()) put(JSONObject().put("type", "text").put("text", im.caption))
                            put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", im.mime).put("data", im.base64)))
                        }
                    }
                    results.put(JSONObject().put("type", "tool_result").put("tool_use_id", call.id).put("content", content))
                }
                tools.inbox()?.let { results.put(JSONObject().put("type", "text").put("text", midTurn(it))) }
                msgs.put(JSONObject().put("role", "user").put("content", results))
            } else {
                val tc = JSONArray()
                r.calls.forEachIndexed { k, call ->
                    if (call.id.isBlank()) call.id = "call_${round}_$k"
                    tc.put(
                        JSONObject().put("id", call.id).put("type", "function")
                            .put("function", JSONObject().put("name", call.name.toString()).put("arguments", call.args.toString().ifBlank { "{}" })),
                    )
                }
                val am = JSONObject().put("role", "assistant").put("content", r.text).put("tool_calls", tc)
                // DeepSeek 思考模式下用工具，要把这一轮的思考原样带回去
                if (echo || (Effort.echoes(p, model) && r.reasoning.isNotEmpty())) am.put(Effort.echoField(p, model), r.reasoning)
                msgs.put(am)
                // 工具消息只能放文字，图片另起一条放在后面给模型看
                val pics = JSONArray()
                // 只读的事（翻本事、找本事、上网查、翻聊天、看原稿）几件一起做；要动东西、要你点头的还是一件件来
                val outs: List<ToolOut> = if (r.calls.size > 1 && r.calls.all { it.name.toString() in READ_ONLY }) coroutineScope {
                    r.calls.map { call -> async { tools.onUse(call.name.toString()); tools.run(call.name.toString(), args(call)) } }.map { it.await() }
                } else r.calls.map { call -> tools.onUse(call.name.toString()); tools.run(call.name.toString(), args(call)) }
                r.calls.forEachIndexed { k, call ->
                    val out = outs[k]
                    msgs.put(JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", out.text))
                    out.images.forEach { im ->
                        if (im.caption.isNotBlank()) pics.put(JSONObject().put("type", "text").put("text", im.caption))
                        pics.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:${im.mime};base64,${im.base64}")))
                    }
                }
                if (pics.length() > 0) {
                    val content = JSONArray().put(JSONObject().put("type", "text").put("text", "（这些图片来自刚才的工具结果，按结果中的顺序排列）"))
                    for (k in 0 until pics.length()) content.put(pics.get(k))
                    msgs.put(JSONObject().put("role", "user").put("content", content))
                }
                tools.inbox()?.let { msgs.put(JSONObject().put("role", "user").put("content", midTurn(it))) }
            }
            if (tools.finished()) return
        }
    }

    /** 不流式、不思考的一次问答（整理记忆用），返回正文。 */
    suspend fun complete(p: Provider, c: ProviderConfig, model: String, system: String, user: String, maxTokens: Int = 1024, think: Boolean = false): String = withContext(Dispatchers.IO) {
        // ChatGPT 账号只收流式的 Responses 接口
        if (p.id == Gpt.ID) return@withContext Gpt.ask(model, system, user)
        val anthropic = p.kind == "anthropic"
        val url = if (anthropic) trim(c.base) + "/messages"
        else trim(c.base) + c.path.trim().let { if (it.startsWith("/")) it else "/$it" }
        val conn = URL(url).openConnection() as HttpURLConnection
        val usageKey = ModelUsage.modelKey(ModelUsage.accountKey(p, c), c, model)
        var accepted = false
        var usage = ModelUsage.Tokens(null, null)
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = if (think) 180_000 else 90_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (anthropic) {
                conn.setRequestProperty("x-api-key", c.key.trim())
                conn.setRequestProperty("anthropic-version", "2023-06-01")
            } else conn.setRequestProperty("Authorization", "Bearer " + c.key.trim())
            val msgs = JSONArray()
            if (!anthropic) msgs.put(JSONObject().put("role", "system").put("content", system))
            msgs.put(JSONObject().put("role", "user").put("content", user))
            val body = JSONObject().put("model", model).put("messages", msgs).put("stream", false)
            if (anthropic) body.put("system", system).put("max_tokens", if (think) maxOf(maxTokens, 16000) else maxTokens)
            // 记忆模型开了「启用思考」：按这个型号的默认档（多半是自动）；没开就关掉（关不掉的型号按它最低一档）
            val spec = Effort.spec(p.id, model)
            Effort.apply(p, model, if (think) spec.levels.getOrNull(spec.def)?.value ?: Effort.AUTO else Effort.OFF, body)
            ModelFit.strip(p.id, model, body)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            accepted = code in 200..299
            if (accepted || code == 429) runCatching { ModelUsage.receiveLimits(usageKey, conn) }
            if (!accepted) {
                val err = runCatching { conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } }.getOrNull().orEmpty()
                if (QwenSearch.audited(err)) throw IllegalStateException(QwenSearch.AUDIT)
                throw IllegalStateException("记忆整理失败（${conn.responseCode}）")
            }
            val o = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            usage = ModelUsage.merge(usage, o.optJSONObject("usage"), anthropic)
            if (anthropic) {
                val arr = o.optJSONArray("content") ?: JSONArray()
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }
            } else o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
        } finally {
            if (accepted) runCatching { ModelUsage.record(usageKey, usage) }
            runCatching { conn.disconnect() }
        }
    }

    /** 能一起并发着做的工具（只读、不问人）。 */
    internal fun isReadOnly(name: String) = name in READ_ONLY || name == "get_work_status"

    private val READ_ONLY = setOf(Fold.LOOK, Memory.READ, MemK.READ, MemK.SEARCH, Skills.OPEN, Skills.FIND, WebSearch.TOOL, Recall.TOOL, Works.READ, Materials.OPEN, Materials.LOOK, VideoParse.TOOL, PanTools.OPEN, ClockTools.NEXT, ClockTools.LIST)

    private fun args(call: Call) = runCatching { JSONObject(call.args.toString().ifBlank { "{}" }) }.getOrDefault(JSONObject())

    /** Retry only this unfinished model request, never the conversation/tool execution loop. */
    private suspend fun once(
        p: Provider, c: ProviderConfig, model: String, system: String, msgs: JSONArray,
        effort: String?, tools: Tools?, canReject: Boolean, onThink: suspend (String) -> Unit,
        search: (() -> Unit)?, onText: suspend (String) -> Unit,
    ): Round {
        var attempt = 0
        var received = false
        val tracked = tools?.let { t -> Tools(t.specs, t.run, t.onUse, t.inbox,
            onDraft = { name, len, head -> received = true; t.onDraft(name, len, head) },
            onEffort = t.onEffort, finished = t.finished) }
        while (true) {
            try {
                return readOnce(p, c, model, system, msgs, effort, tracked, canReject,
                    { received = true; onThink(it) }, search, { received = true; onText(it) })
            } catch (e: StreamTransportException) {
                if (!StreamRecovery.retry(attempt, received)) throw e
                ReplyRuntime.note("model_transport_retry attempt=${attempt + 1}")
                kotlinx.coroutines.delay(StreamRecovery.delayMillis(attempt++, kotlin.random.Random.nextDouble()))
            }
        }
    }

    private suspend fun readOnce(
        p: Provider,
        c: ProviderConfig,
        model: String,
        system: String,
        msgs: JSONArray,
        effort: String?,
        tools: Tools?,
        canReject: Boolean,
        onThink: suspend (String) -> Unit,
        search: (() -> Unit)?,
        onText: suspend (String) -> Unit,
    ): Round = withContext(Dispatchers.IO) {
        // ChatGPT 账号（Gpt.kt）：没有 Key，每次要一把没过期的访问令牌；请求和回来的事件由 GptWire 两头翻译，中间照旧
        val gpt = p.id == Gpt.ID
        if (!gpt && c.key.isBlank()) throw IllegalStateException("还没填 ${c.name} 的 API Key")
        val bearer = if (gpt) Gpt.token() else c.key.trim()
        val gkey = if (gpt) Gpt.cacheKey(model) else ""
        val gw = if (gpt) GptWire.Events() else null
        val anthropic = p.kind == "anthropic"
        val url = if (anthropic) trim(c.base) + "/messages"
        else trim(c.base) + c.path.trim().let { if (it.startsWith("/")) it else "/$it" }
        val conn = URL(url).openConnection() as HttpURLConnection
        val job = coroutineContext[Job]
        // A completion handler runs too late when readLine is blocked. This child closes
        // the socket as soon as cancellation starts, so explicit Stop releases the lease.
        val closer = CoroutineScope(coroutineContext).launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { runCatching { conn.disconnect() } }
        }
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val calls = sortedMapOf<Int, Call>()
        // Anthropic：按序号收集每一块（思考、正文、工具调用），用工具时要原样发回
        val blocks = sortedMapOf<Int, JSONObject>()
        val partial = mutableMapOf<Int, StringBuilder>()
        // DeepSeek 把工具调用写进正文时（DSML 标记）：不显示，抠出来照样去做
        val inline = ToolText()
        val boundary = StreamBoundary()
        val usageKey = ModelUsage.modelKey(ModelUsage.accountKey(p, c), c, model)
        var accepted = false
        var usage = ModelUsage.Tokens(null, null)
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 90_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "text/event-stream")
            if (anthropic) {
                conn.setRequestProperty("x-api-key", c.key.trim())
                conn.setRequestProperty("anthropic-version", "2023-06-01")
            } else conn.setRequestProperty("Authorization", "Bearer $bearer")
            if (gpt) conn.instanceFollowRedirects = false
            val ax = ext
            ax?.let { AssistantExt.applyHeaders(it, conn) }

            val body = JSONObject().put("model", model).put("messages", msgs).put("stream", true)
            // 做作品时一整张网页写在工具参数里，留足长度：助理设了最大 Token 数就用它，否则用型号自己的输出上限（Kelivo：认不出给 64000）
            if (anthropic) body.put("system", system).put("max_tokens", ax?.maxTokens ?: Effort.maxOutput(p, model))
            else ax?.maxTokens?.let { body.put(Effort.maxTokensKey(p, model), it) }
            // 这个模型学到的最高档：超过的按能到的最高一档发
            val spec = Effort.spec(p.id, model)
            val lv = effort?.let { e -> ModelFit.cap(p.id, model)?.takeIf { e != Effort.OFF && spec.index(it) < spec.index(e) } ?: e }
            val sentThink = Effort.apply(p, model, lv, body)
            // 回答的手感：温度、Top P 只在自己设了时带；这个型号这一档不收的拿掉（Kelivo 的 SamplingPolicy）
            temperature?.let { body.put("temperature", it.toDouble()) }
            topP?.let { body.put("top_p", it.toDouble()) }
            Effort.sampling(p, model, lv, body)
            if (tools != null) {
                val arr = JSONArray()
                tools.specs.forEach { t ->
                    arr.put(
                        if (anthropic) JSONObject().put("name", t.name).put("description", t.description).put("input_schema", t.schema)
                        else JSONObject().put("type", "function").put(
                            "function", JSONObject().put("name", t.name).put("description", t.description).put("parameters", t.schema),
                        ),
                    )
                }
                body.put("tools", arr)
            }
            if (search != null) QwenSearch.apply(body)
            // 要供应商在最后回一下用了多少（Anthropic 本来就回）；不认这个参数的，报错点名后 ModelFit 记下不带
            if (!anthropic && Effort.streamOptions(p, model)) body.put("stream_options", JSONObject().put("include_usage", true))
            // 助理的自定义 Body 最后合进去，能盖掉上面写的（Kelivo CustomRequestMerger）
            ax?.let { AssistantExt.mergeBody(it, body) }
            ModelFit.strip(p.id, model, body)
            conn.outputStream.use { it.write((if (gpt) Gpt.sent(GptWire.request(body, gkey)) else body).toString().toByteArray()) }

            val code = conn.responseCode
            accepted = code in 200..299
            if (gpt) Gpt.seen(conn)
            if (accepted || code == 429) runCatching { ModelUsage.receiveLimits(usageKey, conn) }
            if (code in 200..299) tools?.onEffort?.let { report -> withContext(Dispatchers.Main) { report(lv.takeIf { sentThink && !ModelFit.drops(p.id, model, "think") }) } }
            val err = if (code !in 200..299) conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "" else ""
            if (QwenSearch.audited(err)) throw IllegalStateException(QwenSearch.AUDIT)
            // 内容太长了：交给聊天页整理前情再发（第 394 版）
            if (code !in 200..299) CtxWin.overflow(err)?.let { throw ContextFull(it) }
            // ChatGPT 账号被拒：不悄悄去掉工具、思考再试（那样她会少了手却不知道），原样报出来，细节进 GPT 控制台的诊断
            if (gpt && code !in 200..299) {
                if (code in 500..599 || code == 408) throw StreamTransportException("服务器暂时不可用（$code）")
                throw IllegalStateException(Gpt.chatError(code, err, conn, model))
            }
            if (code == 400 || code == 422) {
                // 报错点名了哪个参数：记在这个模型名下，去掉重发
                ModelFit.blame(err, body)?.let { w ->
                    if (w == "think" && lv != null && lv != Effort.OFF) ModelFit.stepDown(p.id, model, Effort.lower(spec, lv)) else ModelFit.learn(p.id, model, w)
                    throw Adapted()
                }
                if (canReject && (sentThink || tools != null)) throw Rejected()
                // 思考、工具都退掉了还被拒、又带着自带搜索：就是它，记下、不带再发
                if (body.has("enable_search")) { ModelFit.learn(p.id, model, "search"); throw Adapted() }
            }
            if (code in 500..599 || code == 408) throw StreamTransportException("服务器暂时不可用（$code）")
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(err).optJSONObject("error")?.optString("message") }.getOrNull()
                throw IllegalStateException(
                    when (code) {
                        401, 403 -> "密钥不对或没有权限（$code）"
                        402 -> "账户余额不足（402）"
                        404 -> "地址或模型名不对（404）"
                        429 -> "请求太频繁或额度用完（429）"
                        else -> "出错了（$code）" + (msg?.takeIf { it.isNotBlank() }?.let { "：" + it.take(80) } ?: "")
                    },
                )
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                while (true) {
                    ensureActive()
                    // Responses 的流没有 [DONE] 那一行：收到 response.completed 就是完了
                    if (gw?.done == true) { Gpt.timed(model, body.optString("reasoning_effort"), gw); break }
                    val line = r.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") { boundary.stop(); break }
                    val raw = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    val o = if (gw == null) raw else (try { gw.map(raw) } catch (f: GptWire.Failed) { throw IllegalStateException(Gpt.streamError(f, model)) }) ?: continue
                    if (!anthropic && o.optJSONObject("error") != null)
                        throw IllegalStateException("模型服务返回流式错误，已保留收到的内容")
                    val reported = if (anthropic && o.optString("type") == "message_start")
                        o.optJSONObject("message")?.optJSONObject("usage") else o.optJSONObject("usage")
                    if (reported != null) usage = ModelUsage.merge(usage, reported, anthropic)
                    if (anthropic) {
                        when (o.optString("type")) {
                            "message_stop" -> boundary.stop()
                            "message_delta" -> boundary.finish(o.optJSONObject("delta")?.optString("stop_reason"))
                            "error" -> {
                                val em = o.optJSONObject("error")?.optString("message").orEmpty()
                                CtxWin.overflow(em)?.let { throw ContextFull(it) }
                                throw IllegalStateException("出错了：" + em.take(80))
                            }
                            "message_start" -> o.optJSONObject("message")?.optJSONObject("usage")?.let { u ->
                                val n = u.optInt("input_tokens") + u.optInt("cache_creation_input_tokens") + u.optInt("cache_read_input_tokens")
                                if (n > 0 && firstInput == 0) firstInput = n
                            }
                            "content_block_start" -> {
                                val i = o.optInt("index")
                                val cb = o.optJSONObject("content_block") ?: JSONObject()
                                blocks[i] = JSONObject(cb.toString())
                                if (cb.optString("type") == "tool_use") calls[i] = Call(cb.optString("id")).also { it.name.append(cb.optString("name")) }
                            }
                            "content_block_delta" -> {
                                val i = o.optInt("index")
                                val d = o.optJSONObject("delta") ?: continue
                                val b = blocks[i]
                                when (d.optString("type")) {
                                    "text_delta" -> d.optString("text").takeIf { it.isNotEmpty() }?.let {
                                        text.append(it); b?.put("text", b.optString("text") + it)
                                        inline.feed(it).takeIf { s -> s.isNotEmpty() }?.let { s -> withContext(Dispatchers.Main) { onText(s) } }
                                    }
                                    "thinking_delta" -> d.optString("thinking").takeIf { it.isNotEmpty() }?.let {
                                        b?.put("thinking", b.optString("thinking") + it)
                                        withContext(Dispatchers.Main) { onThink(it) }
                                    }
                                    "signature_delta" -> b?.put("signature", b.optString("signature") + d.optString("signature"))
                                    "input_json_delta" -> {
                                        val pj = d.optString("partial_json")
                                        partial.getOrPut(i) { StringBuilder() }.append(pj)
                                        calls[i]?.let { cl -> cl.args.append(pj); draft(tools, cl) }
                                    }
                                }
                            }
                        }
                    } else {
                        if (search != null && QwenSearch.searched(o)) search()
                        o.optJSONObject("usage")?.let { u -> val n = u.optInt("prompt_tokens", u.optInt("input_tokens")); if (n > 0 && firstInput == 0) firstInput = n }
                        val choice = o.optJSONArray("choices")?.optJSONObject(0) ?: continue
                        if (!choice.isNull("finish_reason")) boundary.finish(choice.optString("finish_reason"))
                        val d = choice.optJSONObject("delta") ?: continue
                        // 思考：reasoning_content，没有就看 reasoning（OpenRouter、vLLM、Ollama 用这个；照 Kelivo 的 decoder）
                        val rk = if (!d.isNull("reasoning_content")) "reasoning_content" else if (d.opt("reasoning") is String) "reasoning" else null
                        if (rk != null) d.optString(rk).takeIf { it.isNotEmpty() }?.let {
                            reasoning.append(it); withContext(Dispatchers.Main) { onThink(it) }
                        }
                        if (!d.isNull("content")) d.optString("content").takeIf { it.isNotEmpty() }?.let { s ->
                            inline.feed(s).takeIf { it.isNotEmpty() }?.let { withContext(Dispatchers.Main) { onText(it) } }
                        }
                        d.optJSONArray("tool_calls")?.let { arr ->
                            for (k in 0 until arr.length()) {
                                val tc = arr.optJSONObject(k) ?: continue
                                val call = calls.getOrPut(tc.optInt("index", k)) { Call() }
                                tc.optString("id").takeIf { it.isNotEmpty() && call.id.isEmpty() }?.let { call.id = it }
                                tc.optJSONObject("function")?.let { f ->
                                    if (!f.isNull("name")) call.name.append(f.optString("name"))
                                    if (!f.isNull("arguments")) call.args.append(f.optString("arguments"))
                                }
                                draft(tools, call)
                            }
                        }
                    }
                }
            }
            boundary.verify()
            if (!anthropic) {
                val (rest, all, found) = inline.finish()
                if (rest.isNotEmpty()) withContext(Dispatchers.Main) { onText(rest) }
                text.append(all)
                // 正规的 tool_calls 没有、正文里却写了调用：照着做
                if (tools != null && calls.isEmpty()) found.forEachIndexed { k, f ->
                    calls[k] = Call("inline_$k").also { it.name.append(f.name); it.args.append(f.args.toString()) }
                }
            } else inline.finish().first.takeIf { it.isNotEmpty() }?.let { withContext(Dispatchers.Main) { onText(it) } }
            // 整理成要发回去的内容块
            val out = JSONArray()
            blocks.forEach { (i, b) ->
                when (b.optString("type")) {
                    "text" -> if (b.optString("text").isNotEmpty()) out.put(b)
                    "tool_use" -> out.put(b.put("input", runCatching { JSONObject(partial[i]?.toString().orEmpty().ifBlank { "{}" }) }.getOrDefault(JSONObject())))
                    else -> out.put(b)
                }
            }
            Round(text.toString(), reasoning.toString(), calls.values.filter { it.name.isNotEmpty() }, out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Rejected) {
            throw e
        } catch (e: ContextFull) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            throw StreamTransportException("连不上服务器，检查网络或地址")
        } catch (e: java.net.SocketTimeoutException) {
            throw StreamTransportException("等太久没有回应，已保留收到的内容")
        } catch (e: java.io.IOException) {
            if (job?.isActive == false) throw CancellationException()
            throw StreamTransportException("连接中断，已保留收到的内容")
        } catch (e: Exception) {
            if (job?.isActive == false) throw CancellationException()
            throw IllegalStateException("连接中断：" + (e.message ?: e.javaClass.simpleName).take(60))
        } finally {
            closer.cancel()
            if (accepted) runCatching { ModelUsage.record(usageKey, usage) }
            runCatching { conn.disconnect() }
        }
    }
}





/**
 * 后台改稿时，每一稿 make_work 的参数是一整页 HTML（几万字），以前全留在对话里，32 轮每轮都重发一遍。
 * 现在只留最新一次调用的参数，前面的换成「第 N 次，已被后面那稿替换」（标题、种类留着）。两家格式都认：
 * Anthropic 是 assistant content 里的 tool_use.input；OpenAI 兼容是 tool_calls[].function.arguments（字符串）。
 */
internal object DraftTrim {
    private const val NOTE = "（这一稿的整页内容已省略：后面有更新的一稿，以最新那次为准）"

    fun trim(msgs: JSONArray, name: String) {
        // 找出这个工具的每一次调用：(消息下标, 块下标, 是不是 Anthropic)
        val hits = mutableListOf<Triple<Int, Int, Boolean>>()
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            if (m.optString("role") != "assistant") continue
            m.optJSONArray("content")?.let { arr ->
                for (k in 0 until arr.length()) {
                    val b = arr.optJSONObject(k) ?: continue
                    if (b.optString("type") == "tool_use" && b.optString("name") == name) hits += Triple(i, k, true)
                }
            }
            m.optJSONArray("tool_calls")?.let { arr ->
                for (k in 0 until arr.length()) {
                    val f = arr.optJSONObject(k)?.optJSONObject("function") ?: continue
                    if (f.optString("name") == name) hits += Triple(i, k, false)
                }
            }
        }
        hits.dropLast(1).forEachIndexed { n, (i, k, anthropic) ->
            val m = msgs.getJSONObject(i)
            if (anthropic) {
                val b = m.getJSONArray("content").getJSONObject(k)
                b.put("input", slim(b.optJSONObject("input") ?: JSONObject(), n + 1))
            } else {
                val f = m.getJSONArray("tool_calls").getJSONObject(k).getJSONObject("function")
                val a = runCatching { JSONObject(f.optString("arguments").ifBlank { "{}" }) }.getOrDefault(JSONObject())
                f.put("arguments", slim(a, n + 1).toString())
            }
        }
    }

    private fun slim(a: JSONObject, n: Int): JSONObject {
        if (a.optString("note") == NOTE) return a
        return JSONObject().put("title", a.optString("title")).put("kind", a.optString("kind")).put("draft", n).put("note", NOTE)
    }
}
