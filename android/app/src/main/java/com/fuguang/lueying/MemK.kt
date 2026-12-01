package com.fuguang.lueying

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一条记忆，照 Kelivo 最新源码（Chevey339/kelivo 提交 d96bd65，lib/core/models/memory_entry.dart）。
 * 四类之一：identity 身份 / workflow 工作流 / voice 语气 / instruction 指令；全局或只属于一位助理；能归档。
 */
data class KMem(
    val id: String,
    /** global = 所有助理都看得见；assistant = 只有 [aid] 那位看得见。 */
    val scope: String,
    val aid: String,
    val type: String,
    val content: String,
    /** active 在用 / archived 已归档 */
    val status: String = "active",
    /** manual 手动 / tool 工具 / extracted 提取 / distilled 蒸馏 */
    val source: String = "manual",
    val related: List<String> = emptyList(),
    val created: Long = System.currentTimeMillis(),
    val updated: Long = created,
) {
    val global: Boolean get() = scope == "global"
    val active: Boolean get() = status == "active"
    fun seenBy(assistant: String): Boolean = global || aid == assistant
}

/**
 * 照 Kelivo lib/core/services/memory 搬的记忆：注入（memory_block_builder）、五个记忆工具（memory_tools）、
 * 守门 → 提取 → 去重（memory_gatekeeper / memory_extractor / memory_smart_add / memory_pipeline）、会话摘要（home_view_model）。
 * 提示词和工具说明的原文在 [MemKText]。
 *
 * Amor 原来那套（Memory.kt 的目录和记忆本、MemoryLearn.kt 的回想）算「旧版记忆」：[legacy] 开着时原样接着用，这里的不参与；
 * 关着（默认）时聊天只带这里的记忆，旧的一条不动，随时能切回去。
 * 还没搬的：用户画像和提炼、流程追踪、提示词模板编辑、旧版迁移。
 */
object MemK {
    private const val KEY = "memk-v1"
    val TYPES = listOf("identity", "workflow", "voice", "instruction")

    const val READ = "memory_read"
    const val UPDATE = "memory_update"
    const val SEARCH = "memory_search_profile"
    const val EDIT = "memory_edit"
    const val DELETE = "memory_delete"

    private var prefs: Prefs? = null
    private var loaded = false
    private var ver = "?"

    val items = mutableStateListOf<KMem>()
    /** 使用旧版记忆（全局）：开着就全走 Amor 原来那套。 */
    var legacy by mutableStateOf(false)
    /** 每类注入条数。 */
    var maxItems by mutableIntStateOf(10)
    /** 提示词语言：auto / zh / en。界面是中文，auto 就是中文。 */
    var lang by mutableStateOf("auto")

    /** 每段对话整理到第几条（照 lastMemoryExtractedOrder，-1 = 还没整理过）。 */
    private val marks = HashMap<String, Int>()
    /** 每段对话的摘要写到第几条（照 lastSummarizedMessageCount）。 */
    private val sums = HashMap<String, Int>()

    /** 上次整理的时间和结果那半句（状态行用）；[diag] 是失败时给诊断框的整段。 */
    var lastAt by mutableLongStateOf(0L)
    var lastNote by mutableStateOf("")
    var diag by mutableStateOf("")
    var busy by mutableStateOf(false)

    private val zh: Boolean get() = lang != "en"

    fun init(p: Prefs) {
        prefs = p
        if (loaded) return
        loaded = true
        ver = runCatching { p.app.packageManager.getPackageInfo(p.app.packageName, 0).versionName }.getOrNull() ?: "?"
        runCatching {
            val o = JSONObject(p.string(KEY) ?: return@runCatching)
            legacy = o.optBoolean("legacy")
            maxItems = o.optInt("max", 10).coerceIn(1, 100)
            lang = o.optString("lang", "auto").let { if (it == "zh" || it == "en") it else "auto" }
            lastAt = o.optLong("lastAt")
            lastNote = o.optString("lastNote")
            o.optJSONArray("items")?.let { a ->
                for (i in 0 until a.length()) {
                    val e = a.optJSONObject(i) ?: continue
                    val type = e.optString("t")
                    val id = e.optString("id")
                    if (id.isEmpty() || type !in TYPES || items.any { it.id == id }) continue
                    val rel = e.optJSONArray("r")?.let { r -> (0 until r.length()).map { r.optString(it) }.filter { it.isNotEmpty() } }.orEmpty()
                    val scope = if (e.optString("s") == "assistant") "assistant" else "global"
                    items += KMem(
                        id, scope, if (scope == "assistant") e.optString("a") else "", type, e.optString("c"),
                        if (e.optString("st") == "archived") "archived" else "active", e.optString("src", "manual"), rel, e.optLong("ca"), e.optLong("ua"),
                    )
                }
            }
            o.optJSONObject("marks")?.let { m -> m.keys().forEach { k -> marks[k] = m.optInt(k, -1) } }
            o.optJSONObject("sums")?.let { m -> m.keys().forEach { k -> sums[k] = m.optInt(k) } }
        }
    }

    fun save() {
        val a = JSONArray()
        items.forEach { e ->
            a.put(
                JSONObject().put("id", e.id).put("s", e.scope).put("a", e.aid).put("t", e.type).put("c", e.content)
                    .put("st", e.status).put("src", e.source).put("r", JSONArray(e.related)).put("ca", e.created).put("ua", e.updated),
            )
        }
        val o = JSONObject().put("legacy", legacy).put("max", maxItems).put("lang", lang).put("lastAt", lastAt).put("lastNote", lastNote)
            .put("items", a).put("marks", JSONObject(marks as Map<*, *>)).put("sums", JSONObject(sums as Map<*, *>))
        prefs?.putString(KEY, o.toString())
    }

    /* ---------- 查 ---------- */

    private val ORDER = compareBy<KMem>({ if (it.global) 0 else 1 }, { it.created }, { it.id })

    /** 这位助理看得见的：全局在前，再按写下的先后（照 queryVisibleMemories）。[archived] 为真时连归档的一起。 */
    fun visible(aid: String, type: String? = null, archived: Boolean = false): List<KMem> =
        items.filter { it.seenBy(aid) && (archived || it.active) && (type == null || it.type == type) }.sortedWith(ORDER)

    fun archivedFor(aid: String): List<KMem> = items.filter { it.seenBy(aid) && !it.active }.sortedWith(ORDER)

    fun byId(id: String): KMem? = items.firstOrNull { it.id == id }

    /* ---------- 改（照 memory_repository.dart） ---------- */

    private fun newId(): String {
        val r = java.security.SecureRandom()
        while (true) {
            val id = "mem_" + CharArray(8) { "0123456789abcdef"[r.nextInt(16)] }.concatToString()
            if (items.none { it.id == id }) return id
        }
    }

    fun create(scope: String, aid: String, type: String, content: String, source: String): KMem {
        val now = System.currentTimeMillis()
        val m = KMem(newId(), scope, if (scope == "assistant") aid else "", type, content.trim(), source = source, created = now, updated = now)
        items.add(m)
        save()
        return m
    }

    private fun swap(id: String, f: (KMem) -> KMem): KMem? {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return null
        val n = f(items[i])
        if (n != items[i]) { items[i] = n; save() }
        return n
    }

    fun updateContent(id: String, content: String): KMem? = swap(id) { it.copy(content = content.trim(), updated = System.currentTimeMillis()) }
    fun updateType(id: String, type: String): KMem? = swap(id) { it.copy(type = type, updated = System.currentTimeMillis()) }
    fun updateScope(id: String, scope: String, aid: String): KMem? =
        swap(id) { it.copy(scope = scope, aid = if (scope == "assistant") aid else "", updated = System.currentTimeMillis()) }
    fun archive(id: String): Boolean = swap(id) { if (it.active) it.copy(status = "archived", updated = System.currentTimeMillis()) else it } != null
    fun restore(id: String): Boolean = swap(id) { if (it.active) it else it.copy(status = "active", updated = System.currentTimeMillis()) } != null

    /** 彻底删掉；返回它和原来的位置，给撤销用。 */
    fun remove(id: String): Pair<KMem, Int>? {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return null
        val m = items.removeAt(i)
        save()
        return m to i
    }

    fun putBack(m: KMem, i: Int) {
        if (items.any { it.id == m.id }) return
        items.add(i.coerceIn(0, items.size), m)
        save()
    }

    private fun link(a: String, b: String) {
        if (a == b || byId(a) == null || byId(b) == null) return
        swap(a) { if (b in it.related) it else it.copy(related = it.related + b) }
        swap(b) { if (a in it.related) it else it.copy(related = it.related + a) }
    }

    /* ---------- 注入（照 memory_block_builder.dart） ---------- */

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun flat(s: String) = s.replace(Regex("\\s+"), " ").trim()
    fun day(t: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(t))

    /** 四类各一块；某类超过 [maxItems] 又没选全量注入，就只列最近的几条并标 mode="summary"。 */
    fun block(aid: String, full: Collection<String> = emptyList()): String {
        val vis = visible(aid)
        val sb = StringBuilder()
        for (type in TYPES) {
            val list = vis.filter { it.type == type }
            if (list.isEmpty()) { sb.append("<user_memory type=\"").append(type).append("\"/>\n"); continue }
            val summary = type !in full && list.size > maxItems
            val picked = if (!summary) list else list.sortedWith(compareByDescending<KMem> { it.updated }.thenBy { it.id }).take(maxItems)
            val sel = picked.sortedWith(ORDER)
            sb.append("<user_memory type=\"").append(type).append('"')
            if (summary) sb.append(" mode=\"summary\" total=\"").append(list.size).append("\" shown=\"").append(sel.size).append('"')
            sb.append(">\n")
            for (e in sel) sb.append("- [").append(day(e.updated)).append("] ").append(if (e.global) "" else "(assistant) ").append(flat(esc(e.content))).append('\n')
            if (summary) sb.append(if (zh) MemKText.MORE_ZH else MemKText.MORE_EN).append('\n')
            sb.append("</user_memory>\n")
        }
        return sb.toString()
    }

    /** 用户画像还没搬；「你的称呼」填了就当 preferred_name（记忆规则里按它称呼）。 */
    private fun profile(): String {
        val n = Memory.userName.trim()
        return if (n.isEmpty()) "<user_profile/>\n" else "<user_profile>\n<preferred_name>${esc(n)}</preferred_name>\n</user_profile>\n"
    }

    /** 放进 system 的那一段：记忆规则 + 整份快照（照 buildFullSnapshotPrefix）。每轮重拼，所以总是最新的。 */
    fun system(p: Persona): String =
        (if (zh) MemKText.RULES_ZH else MemKText.RULES_EN) + "\n\n" + (if (zh) MemKText.INTRO_ZH else MemKText.INTRO_EN) + "\n" +
            profile() + block(p.id, AssistantExt.of(p).fullTypes.toList()) + "\n"

    /* ---------- 记忆工具（照 memory_tools.dart） ---------- */

    fun isTool(n: String): Boolean = n == READ || n == UPDATE || n == SEARCH || n == EDIT || n == DELETE

    private fun d(i: Int): String = (if (zh) MemKText.TOOL_ZH else MemKText.TOOL_EN)[i]
    private fun prop(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)
    private fun typeProp(desc: String) = prop("string", desc).put("enum", JSONArray(TYPES))
    private fun schema(props: JSONObject, vararg required: String) =
        JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(required.toList()))

    fun specs(x: AsstExt): List<ToolSpec> {
        val update = JSONObject().put("type", typeProp(d(5))).put("content", prop("string", d(6)))
        if (x.writeScope.startsWith("toolDefault")) update.put("scope", prop("string", d(7)).put("enum", JSONArray(listOf("global", "assistant"))))
        return listOf(
            ToolSpec(
                READ, d(0),
                schema(
                    JSONObject().put("type", typeProp(d(1))).put("include_archived", prop("boolean", d(2)))
                        .put("limit", prop("integer", d(3)).put("minimum", 1).put("maximum", 100)).put("offset", prop("integer", d(4)).put("minimum", 0)),
                ),
            ),
            ToolSpec(
                SEARCH, d(9),
                schema(
                    JSONObject().put("query", prop("string", d(10))).put("type", typeProp(d(11))).put("limit", prop("integer", d(12)).put("minimum", 1).put("maximum", 20)),
                    "query",
                ),
            ),
            ToolSpec(UPDATE, d(8), schema(update, "type", "content")),
            ToolSpec(EDIT, d(13), schema(JSONObject().put("id", prop("string", d(14))).put("content", prop("string", d(15))), "id", "content")),
            ToolSpec(DELETE, d(16), schema(JSONObject().put("id", prop("string", d(17))), "id")),
        )
    }

    private fun err(error: String, message: String, tool: String, instruction: String? = null): ToolOut {
        val o = JSONObject().put("type", "tool_error").put("error", error).put("message", message).put("tool", tool)
        if (instruction != null) o.put("instruction", instruction)
        return ToolOut(o.toString(), failed = true)
    }

    private fun brief(e: KMem, status: Boolean): JSONObject {
        val o = JSONObject().put("id", e.id).put("type", e.type).put("scope", e.scope)
        if (status) o.put("status", e.status)
        return o.put("content", e.content).put("updatedAt", day(e.updated))
    }

    private fun asBool(v: Any?): Boolean? = when (v) {
        is Boolean -> v
        is String -> when (v.lowercase()) { "true" -> true; "false" -> false; else -> null }
        else -> null
    }

    private fun asInt(v: Any?): Int? = when (v) {
        is Number -> v.toInt()
        is String -> v.toIntOrNull()
        else -> null
    }

    /** 没写 type 返回 (null, 好)；写了但不是四类之一返回 (null, 坏)。 */
    private fun typeArg(a: JSONObject): Pair<String?, Boolean> {
        if (!a.has("type") || a.isNull("type")) return null to true
        val s = a.optString("type")
        return if (s in TYPES) s to true else null to false
    }

    fun writeScope(policy: String, arg: String?): String = when (policy) {
        "alwaysAssistant" -> "assistant"
        "toolDefaultGlobal" -> if (arg == "assistant") "assistant" else "global"
        "toolDefaultAssistant" -> if (arg == "global") "global" else "assistant"
        else -> "global"
    }

    private const val FIND_ID = "Use memory_read or memory_search_profile to obtain a valid id"

    suspend fun runTool(p: Persona, name: String, a: JSONObject): ToolOut {
        val x = AssistantExt.of(p)
        when (name) {
            READ -> {
                val (type, ok) = typeArg(a)
                if (!ok) return err("invalid_memory_type", "type must be one of: identity, workflow, voice, instruction.", READ)
                val archived = asBool(a.opt("include_archived")) ?: false
                val limit = (asInt(a.opt("limit")) ?: 50).coerceIn(1, 100)
                val offset = (a.opt("offset") ?: 0).toString().toIntOrNull()
                if (offset == null || offset < 0) return err("invalid_memory_offset", "offset must be a non-negative integer.", READ)
                val all = visible(p.id, type, archived)
                val start = offset.coerceIn(0, all.size)
                val end = start + limit.coerceIn(0, all.size - start)
                val more = end < all.size
                return ToolOut(
                    JSONObject().put("total", all.size).put("returned", end - start).put("offset", offset).put("limit", limit)
                        .put("has_more", more).put("next_offset", if (more) end else JSONObject.NULL)
                        .put("entries", JSONArray(all.subList(start, end).map { brief(it, true) })).toString(),
                )
            }
            SEARCH -> {
                val query = a.optString("query")
                if (query.isBlank()) return err("invalid_query", "query must not be empty.", SEARCH)
                val (type, ok) = typeArg(a)
                if (!ok) return err("invalid_memory_type", "type must be one of: identity, workflow, voice, instruction.", SEARCH)
                val limit = (asInt(a.opt("limit")) ?: 10).coerceIn(1, 20)
                val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
                val matched = search(p.id, tokens, type, true, limit)
                val ids = matched.map { it.id }.toSet()
                val via = LinkedHashMap<String, String>()
                for (m in matched) for (rid in m.related) if (rid !in ids && rid !in via) via[rid] = m.id
                val related = via.keys.mapNotNull { byId(it) }.filter { it.active && it.seenBy(p.id) }
                    .sortedWith(compareByDescending<KMem> { it.updated }.thenBy { it.id }).take(10)
                return ToolOut(
                    JSONObject().put("query", query).put("matched", JSONArray(matched.map { brief(it, false) }))
                        .put(
                            "related",
                            JSONArray(related.map { e -> JSONObject().put("id", e.id).put("viaId", via[e.id]).put("type", e.type).put("content", e.content).put("updatedAt", day(e.updated)) }),
                        ).toString(),
                )
            }
            UPDATE -> {
                val (type, _) = typeArg(a)
                if (type == null) return err("invalid_memory_type", "type is required and must be one of: identity, workflow, voice, instruction.", UPDATE)
                val content = a.optString("content")
                if (content.isBlank()) return err("invalid_memory_content", "Memory content must not be empty.", UPDATE)
                val scope = writeScope(x.writeScope, if (a.has("scope") && !a.isNull("scope")) a.optString("scope") else null)
                val r = addOne(Item(type, content, scope, if (scope == "assistant") p.id else ""), p.id, "tool", ::ask)
                return ToolOut(r.json().toString())
            }
            EDIT -> {
                val id = a.optString("id").trim()
                val content = a.optString("content")
                if (id.isEmpty()) return err("invalid_memory_id", "id is required (e.g. mem_a1b2c3d4).", EDIT)
                if (content.isBlank()) return err("invalid_memory_content", "Memory content must not be empty.", EDIT)
                val hint = "$FIND_ID, or call memory_update to write a new entry instead of editing a missing one."
                val e = byId(id)
                if (e == null || !e.active || !e.seenBy(p.id)) return err("memory_not_found", "No active visible memory was found for id $id.", EDIT, hint)
                val n = updateContent(id, content) ?: return err("memory_not_found", "No active visible memory was found for id $id.", EDIT, hint)
                return ToolOut(JSONObject().put("action", "EDIT").put("id", n.id).put("content", n.content).toString())
            }
            DELETE -> {
                val id = a.optString("id").trim()
                if (id.isEmpty()) return err("invalid_memory_id", "id is required (e.g. mem_a1b2c3d4).", DELETE)
                val hint = "$FIND_ID, or skip archiving a missing memory."
                val e = byId(id)
                if (e == null || !e.seenBy(p.id) || !archive(id)) return err("memory_not_found", "No visible memory was found for id $id.", DELETE, hint)
                return ToolOut(JSONObject().put("action", "ARCHIVE").put("id", id).toString())
            }
        }
        return err("unsupported_tool", "Unsupported memory tool.", name)
    }

    /* ---------- 问记忆模型 ---------- */

    private suspend fun ask(prompt: String): String =
        MemModel.ask("You are a helpful assistant.", prompt, 2000) ?: throw IllegalStateException(MemModel.lastError.ifBlank { "记忆模型没有回应" })

    /* ---------- 去重（照 memory_smart_add.dart、memory_tokenizer.dart） ---------- */

    private class Item(val type: String, val content: String, val scope: String, val aid: String)
    private class Decision(val action: String, val target: String? = null, val merged: String? = null, val related: List<String> = emptyList(), val degraded: Boolean = false)

    class AddResult(val action: String, val id: String? = null, val content: String? = null, val reason: String? = null) {
        fun json(): JSONObject = when (action) {
            "SKIP" -> JSONObject().put("action", "SKIP").apply { if (reason != null) put("reason", reason); if (id != null) put("id", id) }
            "CONFLICT" -> JSONObject().put("action", "CONFLICT").put("id", id).put("content", content).apply { if (reason != null) put("archivedId", reason) }
            else -> JSONObject().put("action", action).put("id", id).put("content", content)
        }
    }

    private fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ").lowercase()

    private val CJK_STOP = listOf("用户", "的", "了", "是", "在", "和", "与", "会", "要", "对", "这", "那", "他", "她", "它")
    private val EN_STOP = setOf("the", "a", "an", "of", "to", "and", "or", "in", "on", "for", "with", "user", "users", "prefer", "prefers")
    private val LATIN = Regex("[a-z0-9]{2,}")
    private fun cjk(c: Char) = c in '\u3040'..'\u30ff' || c in '\u3400'..'\u9fff' || c in '\uf900'..'\ufaff'

    /** 最多 8 个词：中文按两个字一组（带停用字的不要），英文数字按词。 */
    fun tokenize(text: String): List<String> {
        val s = text.lowercase()
        val out = LinkedHashSet<String>()
        var i = 0
        while (i < s.length && out.size < 8) {
            val st = i
            if (cjk(s[i])) {
                while (i < s.length && cjk(s[i])) i++
                val run = s.substring(st, i)
                var k = 0
                while (k < run.length - 1 && out.size < 8) {
                    val g = run.substring(k, k + 2)
                    if (CJK_STOP.none { g.contains(it) }) out += g
                    k++
                }
            } else {
                while (i < s.length && !cjk(s[i])) i++
                for (m in LATIN.findAll(s.substring(st, i))) {
                    if (out.size >= 8) break
                    if (m.value !in EN_STOP) out += m.value
                }
            }
        }
        return out.toList()
    }

    private fun findExact(aid: String, type: String, n: String): KMem? =
        items.firstOrNull { it.active && it.seenBy(aid) && it.type == type && norm(it.content) == n }

    /** 按词找：[all] 要求每个词都在；否则有一个就算，命中多的在前。 */
    private fun search(aid: String, tokens: List<String>, type: String?, all: Boolean, limit: Int): List<KMem> {
        if (tokens.isEmpty() || limit <= 0) return emptyList()
        val hit = items.filter { it.active && it.seenBy(aid) && (type == null || it.type == type) }.mapNotNull { e ->
            val n = norm(e.content)
            val c = tokens.count { n.contains(it) }
            if (if (all) c == tokens.size else c > 0) e to c else null
        }
        val sorted = if (all) hit.sortedWith(compareByDescending<Pair<KMem, Int>> { it.first.updated }.thenBy { it.first.id })
        else hit.sortedWith(compareByDescending<Pair<KMem, Int>> { it.second }.thenByDescending { it.first.updated }.thenBy { it.first.id })
        return sorted.take(limit).map { it.first }
    }

    /** 拿去和新信息比的已有记忆，最多 5 条：先按词找，不够用同类里最近改过的补。 */
    private fun candidates(aid: String, type: String, info: String): List<KMem> {
        val base = search(aid, tokenize(info), type, false, 5).toMutableList()
        if (base.size >= 5) return base
        val seen = base.map { it.id }.toMutableSet()
        for (e in visible(aid, type).sortedWith(compareByDescending<KMem> { it.updated }.thenBy { it.id })) {
            if (base.size >= 5) break
            if (seen.add(e.id)) base += e
        }
        return base
    }

    /** 模型回的字里找出那段 JSON：先剥掉 ``` 围栏，再取第一个括号到最后一个括号。 */
    private fun extractJson(response: String): Any? {
        var text = response.trim()
        Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(text)?.let { text = it.groupValues[1].trim() }
        val so = text.indexOf('{')
        val sa = text.indexOf('[')
        if (so < 0 && sa < 0) return null
        val start = if (so < 0) sa else if (sa < 0) so else minOf(so, sa)
        val end = maxOf(text.lastIndexOf('}'), text.lastIndexOf(']'))
        if (end <= start) return null
        val cut = text.substring(start, end + 1)
        return runCatching { if (cut.startsWith("{")) JSONObject(cut) else JSONArray(cut) }.getOrNull()
    }

    private fun action(raw: Any?): String? = raw?.toString()?.trim()?.uppercase()?.takeIf { it == "NEW" || it == "MERGE" || it == "CONFLICT" || it == "SKIP" }

    private fun decision(o: JSONObject): Decision? {
        val act = action(o.opt("action")) ?: return null
        val rel = o.optJSONArray("relatedIds")?.let { r -> (0 until r.length()).mapNotNull { i -> r.opt(i)?.toString()?.takeIf { it.isNotEmpty() && it != "null" } } }.orEmpty()
        val target = if (o.isNull("targetId")) null else o.optString("targetId").takeIf { it.isNotEmpty() && it != "null" }
        val merged = if (o.isNull("mergedContent")) null else o.optString("mergedContent")
        return Decision(act, target, merged, rel)
    }

    private fun parseBatch(response: String, count: Int): List<Decision?>? {
        val o = extractJson(response) as? JSONObject ?: return null
        val results = o.optJSONArray("results") ?: return null
        val byIndex = HashMap<Int, Decision>()
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val idx = asInt(item.opt("index")) ?: continue
            if (idx < 1 || idx > count) continue
            byIndex[idx] = decision(item) ?: continue
        }
        return (1..count).map { byIndex[it] }
    }

    /** 模型没给出能用的判断时：一字不差的算重复，否则当新的。 */
    private fun degrade(aid: String, type: String, content: String): Decision {
        val exact = findExact(aid, type, norm(content))
        return if (exact != null) Decision("SKIP", exact.id, degraded = true) else Decision("NEW", degraded = true)
    }

    private fun apply(item: Item, raw: Decision, cand: Set<String>, mergeable: Set<String>, source: String): AddResult {
        var act = raw.action
        var target = raw.target
        var merged = raw.merged
        val related = raw.related.filter { it in cand }
        if ((act == "MERGE" || act == "CONFLICT") && (target == null || target !in mergeable)) { act = "NEW"; target = null; merged = null }
        if (act == "MERGE" && merged.isNullOrBlank()) return AddResult("SKIP", reason = "duplicate")
        when (act) {
            "SKIP" -> return AddResult("SKIP", target, reason = if (raw.degraded) "duplicate" else null)
            "MERGE" -> {
                val n = updateContent(target!!, merged!!.trim())
                return AddResult("MERGE", n?.id ?: target, n?.content ?: merged)
            }
            "CONFLICT" -> {
                val old = target!!
                archive(old)
                val n = create(item.scope, item.aid, item.type, item.content, source)
                link(n.id, old)
                related.forEach { if (it != old) link(n.id, it) }
                return AddResult("CONFLICT", n.id, n.content, old)
            }
        }
        val n = create(item.scope, item.aid, item.type, item.content, source)
        related.forEach { link(n.id, it) }
        return AddResult("NEW", n.id, n.content)
    }

    private fun mergeable(cands: List<KMem>, item: Item): Set<String> = cands.filter { it.scope == item.scope && it.aid == item.aid }.map { it.id }.toSet()

    /** 一条新信息：一字不差的直接跳过；否则把相近的已有记忆拿给模型判 NEW / MERGE / CONFLICT / SKIP。 */
    private suspend fun addOne(item: Item, aid: String, source: String, llm: (suspend (String) -> String)?): AddResult {
        findExact(aid, item.type, norm(item.content))?.let { return AddResult("SKIP", it.id, reason = "duplicate") }
        val cands = candidates(aid, item.type, item.content)
        val d = if (llm == null) degrade(aid, item.type, item.content) else try {
            val prompt = (if (zh) MemKText.SMART_ZH else MemKText.SMART_EN).replace("{{type}}", item.type).replace("{{newInfo}}", item.content)
                .replace("{{entriesText}}", cands.joinToString("\n") { "${it.id} ${it.content}" })
            (extractJson(llm(prompt)) as? JSONObject)?.let { decision(it) } ?: degrade(aid, item.type, item.content)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            degrade(aid, item.type, item.content)
        }
        return apply(item, d, cands.map { it.id }.toSet(), mergeable(cands, item), source)
    }

    /** 一批新信息。mode = perItem 逐条问；batched 把没有原样重复的并成一次问。 */
    private suspend fun addMany(list: List<Item>, aid: String, source: String, mode: String, llm: (suspend (String) -> String)?): List<AddResult> {
        if (list.isEmpty()) return emptyList()
        if (mode == "perItem" || llm == null) return list.map { addOne(it, aid, source, llm) }
        val cands = ArrayList<List<KMem>>()
        val union = LinkedHashMap<String, KMem>()
        val decisions = ArrayList<Decision?>()
        for (item in list) {
            val exact = findExact(aid, item.type, norm(item.content))
            if (exact != null) { cands.add(emptyList()); decisions.add(Decision("SKIP", exact.id)); continue }
            val c = candidates(aid, item.type, item.content)
            cands.add(c)
            c.forEach { union[it.id] = it }
            decisions.add(null)
        }
        val pending = list.indices.filter { decisions[it] == null }
        if (pending.isNotEmpty()) {
            val parsed = try {
                val prompt = (if (zh) MemKText.BATCH_ZH else MemKText.BATCH_EN)
                    .replace("{{itemsText}}", pending.mapIndexed { j, idx -> "[${j + 1}] ${list[idx].type} ${list[idx].content}" }.joinToString("\n"))
                    .replace("{{entriesText}}", union.values.joinToString("\n") { "${it.id} (${it.type}) ${it.content}" })
                parseBatch(llm(prompt), pending.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            pending.forEachIndexed { j, idx -> decisions[idx] = parsed?.get(j) ?: degrade(aid, list[idx].type, list[idx].content) }
        }
        return list.mapIndexed { i, item ->
            apply(item, decisions[i] ?: degrade(aid, item.type, item.content), cands[i].map { it.id }.toSet(), mergeable(cands[i], item), source)
        }
    }

    /* ---------- 整理（照 memory_pipeline.dart：守门 → 提取 → 去重） ---------- */

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lock = Mutex()
    private val fails = HashMap<String, Int>()
    private val SKIPPED = setOf("memory_disabled", "auto_organize_off", "below_threshold", "empty_window")
    private val LABELS = mapOf(
        "memory_disabled" to "该助手已关闭记忆", "auto_organize_off" to "自动整理已关闭", "below_threshold" to "新消息不足，暂不整理",
        "empty_window" to "没有新消息需要整理", "gate_request_failed" to "判断是否值得记忆时，无法请求记忆模型", "gate_parse_failed" to "判断是否值得记忆的回复无法解析",
        "extract_request_failed" to "提取记忆时，无法请求记忆模型", "extract_parse_failed" to "提取记忆的回复无法解析",
    )

    private class Result(val advanced: Boolean, val extracted: Int = 0, val error: String? = null, val gateSkip: Boolean = false)
    private class Win(val msgs: List<ChatMsg>, val end: Int)

    private fun mark(conv: String, size: Int): Int = (marks[conv] ?: -1).coerceIn(-1, size - 1)

    /** 上次整理之后新来的消息；第一次最多取最后 20 条；助理回复不够 [minTurns] 轮就先不整理。 */
    private fun window(conv: String, msgs: List<ChatMsg>, minTurns: Int): Win? {
        val wm = mark(conv, msgs.size)
        if (msgs.size - wm - 1 <= 0) return null
        var win = msgs.subList(wm + 1, msgs.size)
        if (wm == -1 && win.size > 20) win = win.subList(win.size - 20, win.size)
        if (win.count { it.role == "assistant" } < minTurns) return null
        return Win(win.toList(), msgs.size - 1)
    }

    /** 从最新一条往回拼，每条最多 2000 字，一共 12000 字上下（照 _MemoryPromptTail）。 */
    private fun talk(win: List<ChatMsg>): String {
        val lines = ArrayList<String>()
        var len = 0
        for (m in win.asReversed()) {
            val prefix = when (m.role) {
                "user" -> if (zh) "用户：" else "User: "
                "assistant" -> if (zh) "助手：" else "Assistant: "
                else -> continue
            }
            val text = m.text.trim()
            if (text.isEmpty()) continue
            val line = if (text.length > 2000) prefix + text.take(2000) + "…" else prefix + text
            len += (if (lines.isEmpty()) 0 else 2) + line.length
            lines += line
            if (len > 12000) break
        }
        val joined = lines.asReversed().joinToString("\n\n")
        return if (joined.length > 12000) "…" + joined.takeLast(12000) else joined
    }

    private fun advance(conv: String, end: Int) { marks[conv] = end; save() }

    /** 同一段窗口连着失败 3 次就跳过去，免得卡在同一处反复问。 */
    private fun fail(key: String, conv: String, end: Int, error: String): Result {
        val n = (fails[key] ?: 0) + 1
        fails[key] = n
        if (n < 3) return Result(false, error = error)
        advance(conv, end)
        fails.remove(key)
        return Result(true, error = error)
    }

    private fun parseExtract(response: String): List<Triple<String, String, String?>>? {
        if (!Regex("<extracted\\b", RegexOption.IGNORE_CASE).containsMatchIn(response)) return null
        val out = ArrayList<Triple<String, String, String?>>()
        for (m in Regex("<item\\b([^>]*)>([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE).findAll(response)) {
            if (out.size >= 10) break
            val body = m.groupValues[2].trim()
            if (body.isEmpty()) continue
            val type = Regex("type\\s*=\\s*[\"'](identity|workflow|voice|instruction)[\"']", RegexOption.IGNORE_CASE).find(m.groupValues[1])?.groupValues?.get(1)?.lowercase() ?: continue
            val scopeAttr = Regex("scope\\s*=\\s*[\"'](global|assistant)[\"']", RegexOption.IGNORE_CASE).find(m.groupValues[1])?.groupValues?.get(1)?.lowercase()
            out += Triple(type, body, scopeAttr)
        }
        return out
    }

    private suspend fun job(p: Persona, conv: String, msgs: List<ChatMsg>, force: Boolean): Result {
        val x = AssistantExt.of(p)
        if (!p.noteOn) return Result(false, error = "memory_disabled")
        if (!force && !x.autoOrganize) return Result(false, error = "auto_organize_off")
        val win = window(conv, msgs, if (force) 0 else x.organizeEvery.coerceIn(1, 20)) ?: return Result(false, error = if (force) "empty_window" else "below_threshold")
        val key = "$conv|${mark(conv, msgs.size)}|${win.end}"
        val text = talk(win.msgs)

        val gateRaw = try {
            ask((if (zh) MemKText.GATE_ZH else MemKText.GATE_EN).replace("{{conversation}}", text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(key, conv, win.end, "gate_request_failed:${e.message}")
        }
        val gate = Regex("<user_memory>\\s*(true|false)", RegexOption.IGNORE_CASE).find(gateRaw)?.groupValues?.get(1)?.lowercase()
            ?: return fail(key, conv, win.end, "gate_parse_failed:${gateRaw.take(300)}")
        if (gate == "false") {
            advance(conv, win.end)
            fails.remove(key)
            return Result(true, gateSkip = true)
        }

        var tpl = if (zh) MemKText.EXTRACT_ZH else MemKText.EXTRACT_EN
        if (x.writeScope.startsWith("toolDefault")) {
            val rule = if (zh) MemKText.EXTRACT_SCOPE_ZH else MemKText.EXTRACT_SCOPE_EN
            val marker = if (zh) "## 已有记忆" else "## Existing memory"
            tpl = if (tpl.contains(marker)) tpl.replaceFirst(marker, "$rule\n\n$marker") else "$tpl\n\n$rule"
        }
        val extractRaw = try {
            ask(tpl.replace("{{existingMemory}}", block(p.id)).replace("{{conversation}}", text))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(key, conv, win.end, "extract_request_failed:${e.message}")
        }
        val found = parseExtract(extractRaw) ?: return fail(key, conv, win.end, "extract_parse_failed:${extractRaw.take(300)}")
        if (found.isNotEmpty()) {
            val list = found.map { (type, content, scopeAttr) ->
                val s = writeScope(x.writeScope, scopeAttr)
                Item(type, content, s, if (s == "assistant") p.id else "")
            }
            addMany(list, p.id, "extracted", x.smartMode, ::ask)
        }
        advance(conv, win.end)
        fails.remove(key)
        return Result(true, extracted = found.size)
    }

    internal suspend fun organize(p: Persona, conv: String, msgs: List<ChatMsg>, force: Boolean) = lock.withLock {
        if (force) busy = true
        val r = try {
            job(p, conv, msgs, force)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result(false, error = "memory_execution_error:${e.message ?: e.javaClass.simpleName}")
        } finally {
            busy = false
        }
        val code = r.error?.substringBefore(':')
        lastAt = System.currentTimeMillis()
        lastNote = when {
            code != null && code in SKIPPED -> "已跳过：" + (LABELS[code] ?: code)
            code != null -> "失败：" + (LABELS[code] ?: code)
            r.gateSkip || r.extracted == 0 -> "无需记忆"
            else -> "提取 ${r.extracted} 条"
        }
        diag = if (code == null || code in SKIPPED) "" else
            "记忆整理 · ${LABELS[code] ?: code}\n哪一步：${if (code.startsWith("gate")) "守门判断" else if (code.startsWith("extract")) "提取" else "写入"}\n完整报错：${r.error}" +
                "\n助理：${p.name} · 对话 $conv · ${msgs.size} 条\nApp：第 ${ver.substringAfterLast('.')} 版\n手机：${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · 安卓 ${android.os.Build.VERSION.RELEASE}"
        save()
    }

    /**
     * 每轮回答完调一次（Chat.kt）：自动整理开着就看攒没攒够轮数；会话摘要开着就看要不要更新。都在后台，失败不打扰聊天。
     */
    fun after(p: Persona, store: ConvStore, conv: String, msgs: List<ChatMsg>) {
        if (conv.isEmpty()) return
        val x = AssistantExt.of(p)
        scope.launch {
            if (p.noteOn && x.autoOrganize) runCatching { organize(p, conv, msgs, false) }
            if (p.memOn && x.genSummary) runCatching { summarize(p, store, conv, msgs) }
        }
    }

    /** 「整理记忆」：不看轮数，马上整理一次。 */
    fun organizeNow(p: Persona, conv: String, msgs: List<ChatMsg>) {
        if (busy) return
        busy = true
        scope.launch { runCatching { organize(p, conv, msgs, true) }.onFailure { busy = false } }
    }

    /* ---------- 会话摘要（照 home_view_model.dart 的 _maybeGenerateSummaryFor） ---------- */

    /** 新消息攒够条数，就拿上一份摘要和这几条里用户说的话，让模型写一份新的；存在对话的 gist 上，跨会话搜索看的就是它。 */
    internal suspend fun summarize(p: Persona, store: ConvStore, conv: String, msgs: List<ChatMsg>) {
        val n = msgs.size
        val done = (sums[conv] ?: 0).coerceIn(0, n)
        if (n == 0 || n - done < AssistantExt.of(p).sumEvery.coerceAtLeast(1)) return
        val content = msgs.subList(done, n).filter { it.role == "user" && it.text.isNotBlank() }.joinToString("\n\n") { it.text.trim() }
        if (content.isEmpty()) return
        val prev = store.get(conv)?.gist.orEmpty().trim()
        val out = ask(MemKText.SUMMARY.replace("{previous_summary}", prev).replace("{user_messages}", content)).trim()
        if (out.isEmpty()) return
        store.setGist(conv, out)
        sums[conv] = n
        save()
    }
}
