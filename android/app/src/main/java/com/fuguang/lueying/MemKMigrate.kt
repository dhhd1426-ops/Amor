package com.fuguang.lueying

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * 旧版记忆迁到现在的记忆里，照 Kelivo lib/core/services/memory/legacy_memory_migration.dart。
 *
 * 一批一批交给记忆模型：每条定一个类型（身份 / 工作流 / 语气 / 指令）；「模型整理」时顺手把「标题 + 正文」收成一句自包含的话，
 * 「保留原文」时内容原样留着。写进去的每条带一个迁移标记（旧助理 + 内容 + 去处算出来的），所以中途断了再点一次只补没迁的，
 * 迁过的不会重复。旧版那边一条不动。
 *
 * 这个文件不碰 MemK 和安卓：要读的、要写的都从外面递进来，单元测试（KMigrateTest）直接跑。
 */
object KMigrate {
    /**
     * [content] 是「标题 + 正文」原样拼的，迁移标记和导出都认它，不能改。[text] 是交给模型、也是「保留原文」时存下的那份：
     * 标题只是正文开头截下来的就不重复带。[rule]：旧记忆本里的「常驻」和「纠正」，以前每句话都照着做，迁过来固定进指令。
     */
    class Input(val legacyId: String, val aid: String, val content: String, val rule: Boolean = false) {
        val text: String get() = dropEcho(content)
    }
    class Outcome(val created: Int, val skipped: Int, val failed: Int = 0, val error: String? = null)

    /** 界面看的进度：running 时 processed / total 在走；跑完 outcome 有值。 */
    class State(val running: Boolean = false, val processed: Int = 0, val total: Int = 0, val outcome: Outcome? = null)
    var state by mutableStateOf(State())

    val BATCHES = listOf(6, 8, 12, 16, 24)
    private const val MAX_ATTEMPTS = 3
    private val TYPES = setOf("identity", "workflow", "voice", "instruction")

    /** 一条旧记忆交给模型的文字：标题一行，正文另起一行。 */
    fun contentOf(title: String, body: String): String {
        val t = title.trim(); val b = body.trim()
        return if (b.isEmpty() || b == t) t else if (t.isEmpty()) b else "$t\n$b"
    }

    /** 要迁的旧记忆：每位助理记忆本里的每一件。按周、月、年收拢的那几份是别的条目的缩写，不迁。 */
    fun inputs(personas: List<Persona>): List<Input> = personas.flatMap { p ->
        p.items.filter { !it.span }.map { Input(it.id, p.id, contentOf(it.text, it.diary.ifBlank { it.detail }), it.pin || it.kind == "lesson") }.filter { it.content.isNotBlank() }
    }

    /** 第一行只是后面正文的开头（旧记忆的标题常是正文截出来的，末尾带「…」）：这一行不算内容，只留正文。 */
    fun dropEcho(content: String): String {
        val c = content.trim()
        val i = c.indexOf('\n')
        if (i < 0) return c
        val rest = c.substring(i + 1).trim()
        val stem = c.substring(0, i).trim().trimEnd('…', '.', '。', ' ')
        return if (stem.length >= 4 && rest.startsWith(stem)) rest else c
    }

    /* ---------- 导出、导入（旧版记忆页右上角） ---------- */

    const val EXPORT_TITLE = "Amor 旧版记忆导出"

    /**
     * 导出成一份文字，格式照 Kelivo legacy_memory_page.dart 的 buildExportText：两行抬头，每位助理一段「## 助手：名字」，每条一行「- 内容」。
     * Kelivo 的内容都是一行；Amor 的旧记忆有标题有正文，正文接在下面、每行缩进两格，导入时才分得回来。
     */
    fun exportText(groups: List<Pair<String, List<String>>>, stamp: String): String = buildString {
        append("# ").append(EXPORT_TITLE).append('\n').append("# ").append(stamp).append("\n\n")
        for ((name, items) in groups) {
            if (items.isEmpty()) continue
            append("## 助手：").append(name.replace('\n', ' ')).append('\n')
            for (c in items) {
                val lines = c.trim().split('\n')
                append("- ").append(lines.first().trimEnd()).append('\n')
                lines.drop(1).forEach { append("  ").append(it.trimEnd()).append('\n') }
            }
            append('\n')
        }
    }.trimEnd()

    /** 读回导出的那份文字（Kelivo 导出的也认）：每位助理的名字和她名下的一条条内容。认不出一条就返回空表。 */
    fun parseExport(text: String): List<Pair<String, List<String>>> {
        val out = ArrayList<Pair<String, MutableList<String>>>()
        var cur: StringBuilder? = null
        fun flush() {
            val c = cur?.toString()?.trim('\n')?.trimEnd().orEmpty()
            if (c.isNotBlank()) out.lastOrNull()?.second?.add(c)
            cur = null
        }
        for (raw in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val line = raw.trimEnd()
            when {
                line.startsWith("## ") -> {
                    flush()
                    val name = line.removePrefix("## ").trim().let { n -> listOf("助手：", "助手:", "Assistant: ", "Assistant:").firstOrNull { n.startsWith(it) }?.let { n.removePrefix(it) } ?: n }.trim()
                    out += name to ArrayList()
                }
                line.startsWith("- ") && out.isNotEmpty() -> { flush(); cur = StringBuilder(line.removePrefix("- ")) }
                line.startsWith("#") && cur == null -> {}
                cur != null && (line.isEmpty() || raw.startsWith("  ")) -> cur!!.append('\n').append(if (line.isEmpty()) "" else raw.substring(2).trimEnd())
                else -> {}
            }
        }
        flush()
        return out.filter { it.second.isNotEmpty() }
    }

    /** 导入时一条内容拆回「标题、正文」：第一行是标题，其余是正文。 */
    fun splitContent(content: String): Pair<String, String> {
        val c = content.trim()
        val i = c.indexOf('\n')
        return if (i < 0) c to "" else c.substring(0, i).trim() to c.substring(i + 1).trim()
    }

    private fun sha(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** 同一位助理的同一段内容，迁到同一个去处，标记就一样。 */
    fun migrationId(aid: String, content: String, global: Boolean): String {
        val a = aid.trim()
        val id = JSONArray().put(a).put(sha(content.trim())).put(if (global) "global" else "assistant").put(if (global) JSONObject.NULL else a).toString()
        return "legacy_memory_v1:" + sha(id)
    }

    fun prompt(batch: List<Input>, ids: List<Int>, template: String): String {
        require(batch.size == ids.size) { "batch and ids must have the same length" }
        val items = JSONArray()
        batch.forEachIndexed { i, b -> items.put(JSONObject().put("id", ids[i]).put("content", b.text)) }
        return template.replaceFirst("{{items}}", items.toString())
    }

    /** 模型回得对不上（不是数组、缺条、类型不认）：这种错拆成两半重试往往就好了。 */
    class Bad(message: String) : Exception(message)
    private class Stop(message: String) : Exception(message)

    private fun array(response: String): JSONArray? {
        var text = response.trim()
        Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(text)?.let { text = it.groupValues[1].trim() }
        val a = text.indexOf('['); val b = text.lastIndexOf(']')
        if (a < 0 || b <= a) return null
        return runCatching { JSONArray(text.substring(a, b + 1)) }.getOrNull()
    }

    /** 每个 id 一条，类型四选一；[expectContent] 时还得有内容。返回的顺序和 [ids] 一样：（类型，内容）。 */
    fun parse(response: String, ids: List<Int>, expectContent: Boolean): List<Pair<String, String>> {
        val arr = array(response) ?: throw Bad("legacy_memory_response_not_array")
        val by = HashMap<Int, Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: throw Bad("legacy_memory_response_item_invalid")
            val id = when (val v = o.opt("id")) { is Number -> v.toInt(); is String -> v.trim().toIntOrNull(); else -> null }
            val type = o.optString("type").trim().lowercase()
            val content = if (o.isNull("content")) "" else o.optString("content").trim()
            if (id == null || type !in TYPES || (expectContent && content.isEmpty())) throw Bad("legacy_memory_response_item_invalid")
            if (by.containsKey(id)) throw Bad("legacy_memory_response_duplicate_id")
            by[id] = type to content
        }
        if (by.size != ids.size || ids.any { it !in by }) throw Bad("legacy_memory_response_incomplete")
        return ids.map { by.getValue(it) }
    }

    private class Run(val budget: Int) {
        var calls = 0
        var stopped = false
        var reason: String? = null
        val has: Boolean get() = !stopped && calls < budget
    }
    private class Pending(val promptId: Int, val input: Input, val scope: String, val aid: String, val mig: String)
    private class Out(val created: Int, val skipped: Int, val failed: Int, val error: String? = null)

    private val SPLIT_HINTS = listOf(
        "legacy_memory_response", "payload too large", "context_length", "context length", "too many tokens",
        "maximum context", "max context", "http 413", "status code 413", "status: 413",
    )
    private fun splittable(e: Throwable): Boolean = e is Bad || e.toString().lowercase().let { s -> SPLIT_HINTS.any { it in s } }
    private fun backoff(failedAttempt: Int): Long = (when (failedAttempt) { 1 -> 1000L; 2 -> 2000L; else -> 4000L }) + (0..200).random()

    /**
     * [known]：已经迁过的标记。[write]：写一条，返回 false 表示这个标记已经有了（算跳过）。[llm]：问记忆模型。
     * 一批最多试三次；回得对不上就拆成两半各自再试；连不上这类错试完三次就整个停下，已经写进去的留着。
     */
    suspend fun migrate(
        inputs: List<Input>, global: Boolean, preserve: Boolean, batchSize: Int, template: String, known: Set<String>,
        llm: suspend (String) -> String,
        write: (scope: String, aid: String, type: String, content: String, mig: String) -> Boolean,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
        pause: suspend (Long) -> Unit = { delay(it) },
    ): Outcome {
        if (inputs.isEmpty()) return Outcome(0, 0)
        val size = batchSize.coerceIn(1, 24)
        val seen = HashSet(known)
        val pending = ArrayList<Pending>()
        var skipped = 0
        inputs.forEachIndexed { i, input ->
            val mig = migrationId(input.aid, input.content, global)
            if (seen.add(mig)) pending += Pending(i + 1, input, if (global) "global" else "assistant", if (global) "" else input.aid, mig) else skipped++
        }
        var created = 0
        var failed = 0
        var error: String? = null
        var processed = skipped
        onProgress(processed, inputs.size)
        if (pending.isEmpty()) return Outcome(0, skipped)

        val run = Run(pending.size * 3)
        var start = 0
        while (start < pending.size) {
            if (run.stopped) {
                failed += pending.size - start
                if (error == null) error = run.reason
                onProgress(inputs.size, inputs.size)
                break
            }
            val batch = pending.subList(start, minOf(start + size, pending.size))
            val o = convert(batch, run, preserve, template, llm, write, pause)
            created += o.created; skipped += o.skipped; failed += o.failed
            if (o.error != null) error = o.error
            processed += batch.size
            onProgress(processed, inputs.size)
            start += size
        }
        return Outcome(created, skipped, failed, error)
    }

    private suspend fun convert(
        batch: List<Pending>, run: Run, preserve: Boolean, template: String, llm: suspend (String) -> String,
        write: (String, String, String, String, String) -> Boolean, pause: suspend (Long) -> Unit,
    ): Out {
        if (batch.isEmpty()) return Out(0, 0, 0)
        if (!run.has) {
            run.stopped = true
            if (run.reason == null) run.reason = "legacy_memory_request_budget_exceeded"
            return Out(0, 0, batch.size, run.reason)
        }
        var last: Throwable? = null
        var split = false
        for (attempt in 1..MAX_ATTEMPTS) {
            try {
                return once(batch, run, preserve, template, llm, write)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Stop) {
                run.stopped = true; run.reason = e.message
                return Out(0, 0, batch.size, run.reason)
            } catch (e: Exception) {
                last = e
                split = splittable(e)
                if (split && attempt >= 2 && batch.size > 1) return halves(batch, run, preserve, template, llm, write, pause)
                if (attempt < MAX_ATTEMPTS) pause(backoff(attempt))
            }
        }
        if (split && batch.size > 1) return halves(batch, run, preserve, template, llm, write, pause)
        val text = last?.message ?: last?.javaClass?.simpleName
        if (!split) { run.stopped = true; run.reason = text }
        return Out(0, 0, batch.size, text)
    }

    private suspend fun halves(
        batch: List<Pending>, run: Run, preserve: Boolean, template: String, llm: suspend (String) -> String,
        write: (String, String, String, String, String) -> Boolean, pause: suspend (Long) -> Unit,
    ): Out {
        val mid = batch.size / 2
        val l = convert(batch.subList(0, mid), run, preserve, template, llm, write, pause)
        val r = convert(batch.subList(mid, batch.size), run, preserve, template, llm, write, pause)
        return Out(l.created + r.created, l.skipped + r.skipped, l.failed + r.failed, r.error ?: l.error)
    }

    private suspend fun once(
        batch: List<Pending>, run: Run, preserve: Boolean, template: String, llm: suspend (String) -> String,
        write: (String, String, String, String, String) -> Boolean,
    ): Out {
        if (!run.has) throw Stop("legacy_memory_request_budget_exceeded")
        run.calls++
        val ids = batch.map { it.promptId }
        val got = parse(llm(prompt(batch.map { it.input }, ids, template)), ids, expectContent = !preserve)
        var created = 0
        var skipped = 0
        batch.forEachIndexed { i, b ->
            if (write(b.scope, b.aid, if (b.input.rule) "instruction" else got[i].first, if (preserve) b.input.text else got[i].second, b.mig)) created++ else skipped++
        }
        return Out(created, skipped, 0)
    }

    /** 报错码换成人话（界面那一行用）；认不出的原样给。 */
    fun label(error: String?): String = when {
        error == null -> ""
        error.startsWith("legacy_memory_response") -> "模型回的格式对不上"
        error == "legacy_memory_request_budget_exceeded" -> "重试次数用完了"
        else -> error
    }
}
