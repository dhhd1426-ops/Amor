package com.fuguang.lueying

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * 每位助理照 Kelivo（2026-11-19 192a6a8 的 core/models/assistant.dart）多出来的设置。
 * Persona 里已有的（名字、提示词、温度、Top P、上下文条数、记忆开关）不搬，这里只放 Kelivo 有、原来没有的。
 * 存在设置 "assistant-ext"：{ 助理 id: {...} }。
 */
class PhraseItem(val title: String, val content: String)
class KvItem(val key: String, val value: String)
class PresetMsg(val role: String, val text: String)

/** 正则规则（Kelivo assistant_regex.dart）：visualOnly 只改显示；replaceOnly 只改发出去的；都不勾 = 改存下来的。 */
class RegexRule(
    val id: String, val name: String, val pattern: String, val replacement: String,
    val user: Boolean, val assistant: Boolean, val visualOnly: Boolean, val replaceOnly: Boolean, val enabled: Boolean,
)

class AsstExt {
    /** null = 不限（Kelivo：null 不带 max_tokens）。 */
    var maxTokens by mutableStateOf<Int?>(null)
    var useAvatar by mutableStateOf(true)
    var useName by mutableStateOf(true)
    var stream by mutableStateOf(true)
    /** 这位助理默认的聊天模型 "供应商id|型号"；null = 跟着全局。 */
    var chatModel by mutableStateOf<String?>(null)
    /** 聊天背景（图片 uri）；null = 跟着主题。 */
    var background by mutableStateOf<String?>(null)
    /** 这位助理的思考默认档（Effort 的值）；null = 跟随模型默认。按型号选过的优先（Kelivo selectReasoningRequest）。 */
    var think by mutableStateOf<String?>(null)

    var template by mutableStateOf("{{ message }}")
    val presets = mutableStateListOf<PresetMsg>()
    var perConvSys by mutableStateOf(false)
    var perConvInject by mutableStateOf(false)

    var autoOrganize by mutableStateOf(true)
    var organizeEvery by mutableStateOf(5)
    /** 照 Kelivo 的记忆页（MemK.kt）：全量注入类型、去重方式（batched 合并 / perItem 逐条）、记忆写入范围、生成会话摘要、摘要更新频率。 */
    val fullTypes = mutableStateListOf<String>().apply { addAll(MemK.TYPES) }
    var smartMode by mutableStateOf("batched")
    var writeScope by mutableStateOf("alwaysGlobal")
    /** 记忆只归她自己：大家共用的偏好、基本情况、画像她看不见，新记的只记在她名下（MemK.alone）。新建的助理默认开，原来那几位不变。 */
    var own by mutableStateOf(false)
    var genSummary by mutableStateOf(false)
    var sumEvery by mutableStateOf(5)

    /** 本地工具里关掉的那几样（LocalTools 的 key）。Kelivo 默认不带；这里沿用你原来全开、新加的 6 样默认关。 */
    val toolsOff = mutableStateListOf<String>()
    var allSkills by mutableStateOf(true)
    val skills = mutableStateListOf<String>()
    var mcpPerConv by mutableStateOf(false)
    /** null = 全部已启用的 MCP；否则只用这几个。 */
    var mcpIds by mutableStateOf<List<String>?>(null)

    val phrases = mutableStateListOf<PhraseItem>()
    val headers = mutableStateListOf<KvItem>()
    val bodies = mutableStateListOf<KvItem>()
    val regex = mutableStateListOf<RegexRule>()
    /** 这位助理用的世界书（WorldBooks 的 id）。 */
    val worldBooks = mutableStateListOf<String>()
}

object AssistantExt {
    private const val KEY = "assistant-ext"
    /** 换助理时切到她的默认聊天模型（AssistantStore 接上）。 */
    @Volatile var useModel: ((String) -> Unit)? = null
    private var prefs: Prefs? = null
    private val map = HashMap<String, AsstExt>()

    fun init(p: Prefs) {
        prefs = p
        runCatching {
            val o = JSONObject(p.string(KEY) ?: return@runCatching)
            o.keys().forEach { id -> map[id] = read(o.getJSONObject(id)) }
        }
        // 天气卡上线（2026-12-24）：原来默认关着的天气给每位打开一次，之后关不关听你的
        if (p.string("wx-on") == null) { map.values.forEach { it.toolsOff.remove(LocalTools.WEATHER) }; p.putString("wx-on", "1"); if (map.isNotEmpty()) save() }
    }

    fun of(p: Persona): AsstExt = of(p.id)
    /** 只看不建：没有设置过的就是和大家共用。 */
    fun own(id: String): Boolean = map[id]?.own == true
    fun of(id: String): AsstExt = map.getOrPut(id) { AsstExt().apply { toolsOff.addAll(LocalTools.NEW_DEFAULT_OFF) } }

    /** 删了某个自建供应商：设了它的助理退回「使用全局默认」。 */
    fun dropProvider(pid: String) {
        var changed = false
        map.values.forEach { x -> if (x.chatModel?.startsWith("$pid|") == true) { x.chatModel = null; changed = true } }
        if (changed) save()
    }

    fun save() {
        val o = JSONObject()
        map.forEach { (id, x) -> o.put(id, write(x)) }
        prefs?.putString(KEY, o.toString())
    }

    /** 单独导出 / 导入一位（OnePack）。 */
    internal fun json(id: String): JSONObject = write(of(id))
    internal fun put(id: String, o: JSONObject?) { if (o == null) map.remove(id) else map[id] = read(o); save() }

    private fun write(x: AsstExt) = JSONObject().apply {
        x.maxTokens?.let { put("maxTokens", it) }
        put("useAvatar", x.useAvatar).put("useName", x.useName).put("stream", x.stream)
        x.chatModel?.let { put("chatModel", it) }
        x.background?.let { put("background", it) }
        x.think?.let { put("think", it) }
        put("template", x.template)
        put("presets", JSONArray(x.presets.map { JSONObject().put("role", it.role).put("text", it.text) }))
        put("perConvSys", x.perConvSys).put("perConvInject", x.perConvInject)
        put("autoOrganize", x.autoOrganize).put("organizeEvery", x.organizeEvery)
        put("fullTypes", JSONArray(x.fullTypes.toList())).put("fullAll", true).put("smartMode", x.smartMode).put("writeScope", x.writeScope).put("own", x.own).put("genSummary", x.genSummary).put("sumEvery", x.sumEvery)
        put("toolsOff", JSONArray(x.toolsOff.toList())).put("allSkills", x.allSkills).put("skills", JSONArray(x.skills.toList()))
        put("mcpPerConv", x.mcpPerConv)
        x.mcpIds?.let { put("mcpIds", JSONArray(it)) }
        put("phrases", JSONArray(x.phrases.map { JSONObject().put("title", it.title).put("content", it.content) }))
        put("headers", JSONArray(x.headers.map { JSONObject().put("key", it.key).put("value", it.value) }))
        put("bodies", JSONArray(x.bodies.map { JSONObject().put("key", it.key).put("value", it.value) }))
        put("regex", JSONArray(x.regex.map {
            JSONObject().put("id", it.id).put("name", it.name).put("pattern", it.pattern).put("replacement", it.replacement)
                .put("user", it.user).put("assistant", it.assistant).put("visualOnly", it.visualOnly).put("replaceOnly", it.replaceOnly).put("enabled", it.enabled)
        }))
        put("worldBooks", JSONArray(x.worldBooks.toList()))
    }

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    private fun read(o: JSONObject) = AsstExt().apply {
        maxTokens = if (o.has("maxTokens")) o.optInt("maxTokens").takeIf { it > 0 } else null
        useAvatar = o.optBoolean("useAvatar", true); useName = o.optBoolean("useName", true); stream = o.optBoolean("stream", true)
        chatModel = o.optString("chatModel").ifBlank { null }
        background = o.optString("background").ifBlank { null }
        think = o.optString("think").ifBlank { null }
        template = o.optString("template", "{{ message }}")
        o.optJSONArray("presets")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { presets += PresetMsg(it.optString("role", "user"), it.optString("text")) } }
        perConvSys = o.optBoolean("perConvSys"); perConvInject = o.optBoolean("perConvInject")
        autoOrganize = o.optBoolean("autoOrganize", true); organizeEvery = o.optInt("organizeEvery", 5).coerceIn(1, 20)
        // 第 578 版起四类默认都带全文（旧版记忆的人和规矩就是一直带着正文的；Kelivo 默认每类只带最近 10 条，其余她看不见）。
        // 之前存下的设置没有 fullAll 这个记号：统一改成全带一次，之后在「全量注入类型」里改成什么就是什么。
        if (o.optBoolean("fullAll")) { fullTypes.clear(); fullTypes.addAll(strings(o.optJSONArray("fullTypes")).filter { it in MemK.TYPES }) }
        smartMode = if (o.optString("smartMode") == "perItem") "perItem" else "batched"
        writeScope = o.optString("writeScope").let { if (it == "alwaysAssistant" || it == "toolDefaultGlobal" || it == "toolDefaultAssistant") it else "alwaysGlobal" }
        own = o.optBoolean("own")
        genSummary = o.optBoolean("genSummary"); sumEvery = o.optInt("sumEvery", 5).coerceAtLeast(1)
        toolsOff.addAll(strings(o.optJSONArray("toolsOff"))); allSkills = o.optBoolean("allSkills", true); skills.addAll(strings(o.optJSONArray("skills")))
        mcpPerConv = o.optBoolean("mcpPerConv")
        mcpIds = o.optJSONArray("mcpIds")?.let { strings(it) }
        o.optJSONArray("phrases")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { phrases += PhraseItem(it.optString("title"), it.optString("content")) } }
        o.optJSONArray("headers")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { headers += KvItem(it.optString("key"), it.optString("value")) } }
        o.optJSONArray("bodies")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { bodies += KvItem(it.optString("key"), it.optString("value")) } }
        o.optJSONArray("regex")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.let {
                regex += RegexRule(it.optString("id"), it.optString("name"), it.optString("pattern"), it.optString("replacement"),
                    it.optBoolean("user", true), it.optBoolean("assistant", true), it.optBoolean("visualOnly"), it.optBoolean("replaceOnly"), it.optBoolean("enabled", true))
            }
        }
        worldBooks.addAll(strings(o.optJSONArray("worldBooks")))
    }

    // ───────── Kelivo PromptTransformer / MemoryPrompts.formatCurrentTimeTag ─────────

    private val weekday = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private fun p2(n: Int) = n.toString().padStart(2, '0')

    /**
     * 每条用户消息末尾都带的发送时刻：<current_time>EEE yyyy-MM-dd HH:mm:ss</current_time>（Kelivo 的默认格式，当地时间）。
     * 标配，没有开关（用户定的）。跟着消息走、发出后不再变，所以不碰 Prompt 缓存；别把时刻写进 system。
     */
    fun timeTag(at: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = at }
        val y = c.get(Calendar.YEAR).toString().padStart(4, '0'); val mo = p2(c.get(Calendar.MONTH) + 1); val d = p2(c.get(Calendar.DAY_OF_MONTH))
        val h = p2(c.get(Calendar.HOUR_OF_DAY)); val mi = p2(c.get(Calendar.MINUTE)); val s = p2(c.get(Calendar.SECOND))
        val dow = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7 // 周一 = 0
        return "<current_time>${weekday[dow]} $y-$mo-$d $h:$mi:$s</current_time>"
    }

    /** 聊天内容模板：{{ role }}、{{ message }}、{{ time }}、{{ date }}。 */
    fun applyTemplate(template: String, role: String, message: String, at: Long): String {
        val t = template.ifBlank { "{{ message }}" }
        val c = Calendar.getInstance().apply { timeInMillis = at }
        val date = "${c.get(Calendar.YEAR).toString().padStart(4, '0')}-${p2(c.get(Calendar.MONTH) + 1)}-${p2(c.get(Calendar.DAY_OF_MONTH))}"
        val time = "${p2(c.get(Calendar.HOUR_OF_DAY))}:${p2(c.get(Calendar.MINUTE))}"
        val vars = mapOf("role" to role, "message" to message, "time" to time, "date" to date)
        return Regex("\\{\\{\\s*(\\w+)\\s*\\}\\}").replace(t) { m -> vars[m.groupValues[1]] ?: m.value }
    }

    /** 系统提示词里的变量（Kelivo buildPlaceholders）。 */
    fun placeholders(p: Persona, modelId: String, battery: Int?): Map<String, String> {
        val c = Calendar.getInstance()
        val date = "${c.get(Calendar.YEAR).toString().padStart(4, '0')}-${p2(c.get(Calendar.MONTH) + 1)}-${p2(c.get(Calendar.DAY_OF_MONTH))}"
        val time = "${p2(c.get(Calendar.HOUR_OF_DAY))}:${p2(c.get(Calendar.MINUTE))}"
        return mapOf(
            "{cur_date}" to date, "{cur_time}" to time, "{cur_datetime}" to "$date $time",
            "{model_id}" to modelId, "{model_name}" to modelId,
            "{locale}" to java.util.Locale.getDefault().toLanguageTag(),
            "{timezone}" to TimeZone.getDefault().getDisplayName(TimeZone.getDefault().inDaylightTime(java.util.Date()), TimeZone.SHORT),
            "{system_version}" to "android ${android.os.Build.VERSION.RELEASE}",
            "{device_info}" to "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            "{battery_level}" to (battery?.let { "$it%" } ?: "unknown"),
            "{nickname}" to Memory.userName.trim(),
            "{assistant_name}" to p.name,
        )
    }

    fun fillVars(text: String, vars: Map<String, String>): String { var out = text; vars.forEach { (k, v) -> out = out.replace(k, v) }; return out }

    // ───────── 正则（Kelivo utils/assistant_regex.dart） ─────────

    enum class Target { PERSIST, VISUAL, SEND }

    private val cache = HashMap<String, Regex?>()

    fun applyRegex(x: AsstExt, input: String, assistantRole: Boolean, target: Target): String {
        if (input.isEmpty() || x.regex.isEmpty()) return input
        var out = input
        for (r in x.regex) {
            if (!r.enabled) continue
            if (if (assistantRole) !r.assistant else !r.user) continue
            val t = when { r.visualOnly -> Target.VISUAL; r.replaceOnly -> Target.SEND; else -> Target.PERSIST }
            if (t != target) continue
            val pat = r.pattern.trim()
            if (pat.isEmpty()) continue
            if (cache.size > 64 && !cache.containsKey(pat)) cache.clear()
            val re = cache.getOrPut(pat) { runCatching { Regex(pat) }.getOrNull() } ?: continue
            out = re.replace(out) { m ->
                Regex("\\$(\\d{1,2})").replace(r.replacement) { g ->
                    val i = g.groupValues[1].toInt()
                    if (i <= m.groupValues.lastIndex) m.groupValues[i] else g.value
                }
            }
        }
        return out
    }

    // ───────── 自定义请求（Kelivo CustomRequestMerger） ─────────

    /** Body 值按 JSON 解析（对象、数组、数字、true/false/null），解析不了就当字符串。 */
    private fun parseValue(raw: String): Any? {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return runCatching {
            when {
                t.startsWith("{") -> JSONObject(t)
                t.startsWith("[") -> JSONArray(t)
                t == "true" -> true; t == "false" -> false; t == "null" -> JSONObject.NULL
                t.toLongOrNull() != null -> t.toLong()
                t.toDoubleOrNull() != null -> t.toDouble()
                t.startsWith("\"") && t.endsWith("\"") && t.length >= 2 -> t.substring(1, t.length - 1)
                else -> t
            }
        }.getOrDefault(t)
    }

    /** 自定义 Body 合进请求体：同名对象往里合，thinking / reasoning / thinkingConfig 整个替换。 */
    fun mergeBody(x: AsstExt, body: JSONObject) {
        x.bodies.forEach { kv ->
            val k = kv.key.trim().ifEmpty { return@forEach }
            val v = parseValue(kv.value)
            val old = body.opt(k)
            if (v is JSONObject && old is JSONObject && k !in setOf("thinking", "reasoning", "thinkingConfig")) deepMerge(old, v) else body.put(k, v)
        }
    }

    private fun deepMerge(target: JSONObject, patch: JSONObject) {
        patch.keys().forEach { k ->
            val a = target.opt(k); val b = patch.opt(k)
            if (a is JSONObject && b is JSONObject) deepMerge(a, b) else target.put(k, b)
        }
    }

    /** 自定义 Header（x-api-key、Authorization 这类认证头也能被盖掉，和 Kelivo 一样由用户负责）。 */
    fun applyHeaders(x: AsstExt, conn: java.net.HttpURLConnection) {
        x.headers.forEach { h -> val k = h.key.trim(); if (k.isNotEmpty()) conn.setRequestProperty(k, h.value) }
    }
}
