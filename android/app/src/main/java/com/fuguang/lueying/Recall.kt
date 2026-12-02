package com.fuguang.lueying

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 跨聊天回忆：开着时，她能翻看你们以前的对话。
 * 她自己找：用 [TOOL] 按关键词搜，搜到的每段带编号和小结；不够细就用 [OPEN] 打开那段原话（时间线「正在回忆」→「回忆起那段聊天」）。
 * 第 363 版的「自动对上」（你每说一句，App 拿这句里的词去比所有旧聊天，对上的把小结塞到这句话前面）已砍：
 * 按字面两个字一组去比，常对到不相干的旧聊天，她就照旧聊天的内容答偏了。
 */
object Recall {
    /** 那段聊了什么：以前写好的摘要；没有就用那段的前情（第 394 版聊天摘要废弃，不再新写）。 */
    private fun gist(c: Conv) = c.gist.ifBlank { Fold.gist(c) }

    const val TOOL = "recall_chats"
    const val OPEN = "open_chat"
    /** 旧对话里存下的「想起之前聊过的」那一步（自动对上已砍，不再新记；留着名字，旧对话的时间线才认得它）。 */
    const val AUTO = "recall_auto"

    val spec = ToolSpec(
        TOOL,
        "按关键词搜你和他以前的聊天（不含这一段）。每段带编号（id）、小结（gist，那段聊了什么、细节都在里面）和原话里命中的句子。" +
            "他说起以前的事时用。关键词可以有多个，用空格分开，宁可短（「蓝色 衣服」比「蓝色衣服品牌」好找）；空字符串返回最近的几段。",
        JSONObject().put("type", "object")
            .put("properties", JSONObject().put("query", JSONObject().put("type", "string").put("description", "关键词")))
            .put("required", JSONArray().put("query")),
    )

    val openSpec = ToolSpec(
        OPEN,
        "打开以前的一段聊天，看原话。小结不够细、要核对你们当时具体怎么说的时候用。id 是那段聊天的编号；" +
            "query 写要找的词（比如「蓝色」），会从说到它的地方前后取一段，不写就取最后一段。",
        JSONObject().put("type", "object")
            .put("properties", JSONObject()
                .put("id", JSONObject().put("type", "string").put("description", "那段聊天的编号"))
                .put("query", JSONObject().put("type", "string").put("description", "要找的词，可以不写")))
            .put("required", JSONArray().put("id")),
    )

    fun system(): String =
        "你们以前的聊天也在手边，每段都有小结。他说起以前的事，用 $TOOL 按关键词搜；看小结够答就直接答，要核对原话用 $OPEN 打开那段。" +
            "他没提以前的事就不用翻，也不要主动提。想起来了就像自己记得一样自然地说；找不到就照实说记不清，不编。"

    private fun day(t: Long) = SimpleDateFormat("M月d日", Locale.CHINA).format(Date(t))
    private fun who(role: String) = if (role == "user") Memory.userCall else "你"

    /* ---------- 打开原话 ---------- */

    /** 刚打开的那段：时间线上展开看的内容（「换季的外套 · 第 3–8 句」+ 原话）。 */
    var lastOpen = ""
        private set

    fun open(store: ConvStore, a: JSONObject): ToolOut {
        lastOpen = ""
        val id = a.optString("id").trim().removePrefix("编号").trim().trim('[', ']')
        val c = store.get(id)?.takeIf { it.who == Memory.activeId } ?: return ToolOut("没有编号是 $id 的聊天。")
        val q = a.optString("query").trim()
        val words = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        val at = c.msgs.indices.firstOrNull { i -> words.any { w -> c.msgs[i].text.contains(w, ignoreCase = true) } }
        val from = if (at == null) maxOf(0, c.msgs.size - 30) else maxOf(0, at - 6)
        val to = minOf(c.msgs.size, from + 30)
        val lines = (from until to).filter { c.msgs[it].text.isNotBlank() }.map { i -> "第 ${i + 1} 句 " + who(c.msgs[i].role) + "：" + c.msgs[i].text.take(800) }
        lastOpen = "${c.title} · 第 ${from + 1}–$to 句" + (if (at == null && words.isNotEmpty()) "（没找到「$q」，看的是最后一段）" else "") +
            "\n\n" + (from until to).filter { c.msgs[it].text.isNotBlank() }.joinToString("\n") { i -> (if (c.msgs[i].role == "user") Memory.userCall else (Memory.get(c.who)?.name ?: "她")) + "：" + c.msgs[i].text.replace("\n", " ").take(300) }
        return ToolOut(
            "${day(c.updated)}「${c.title}」第 ${from + 1}–$to 句（共 ${c.msgs.size} 句）" + (if (at == null && words.isNotEmpty()) "，原话里没找到「$q」，给的是最后一段" else "") + "：\n" + lines.joinToString("\n"),
        )
    }

    /* ---------- 她自己搜 ---------- */

    /** 搜以前的对话：每段对话里命中的句子，带上前后各一句。 */
    fun run(store: ConvStore, current: String?, query: String): ToolOut {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val convs = store.of().filter { it.id != current }.sortedByDescending { it.updated }
        if (convs.isEmpty()) return ToolOut("你们以前还没有别的聊天。")
        val out = JSONArray()
        if (words.isEmpty()) {
            convs.take(6).forEach { c ->
                out.put(JSONObject().put("id", c.id).put("date", day(c.updated)).put("title", c.title)
                    .apply { if (gist(c).isNotBlank()) put("gist", gist(c)) }
                    .put("last", c.msgs.takeLast(2).joinToString(" / ") { who(it.role) + "：" + it.text.take(120) }))
            }
        } else {
            for (c in convs) {
                val hits = c.msgs.indices.filter { i -> words.any { w -> c.msgs[i].text.contains(w, ignoreCase = true) } }
                // 小结、标题里有也算：原话里的说法和他现在问的不一样时，小结常常能接上
                val inGist = words.any { w -> gist(c).contains(w, ignoreCase = true) || c.title.contains(w, ignoreCase = true) }
                if (hits.isEmpty() && !inGist) continue
                val lines = hits.take(3).joinToString(" … ") { i ->
                    (maxOf(0, i - 1)..minOf(c.msgs.lastIndex, i + 1)).joinToString(" / ") { k ->
                        who(c.msgs[k].role) + "：" + c.msgs[k].text.replace("\n", " ").take(160)
                    }
                }
                out.put(JSONObject().put("id", c.id).put("date", day(c.updated)).put("title", c.title)
                    .apply { if (gist(c).isNotBlank()) put("gist", gist(c)); if (lines.isNotEmpty()) put("found", lines) })
                if (out.length() >= 6) break
            }
            if (out.length() == 0) return ToolOut("以前的聊天里没找到「${query.trim()}」。")
        }
        return ToolOut(JSONObject().put("chats", out).toString())
    }

    /** 不支持工具时：最近几段对话的题目和日期。 */
    fun context(store: ConvStore, current: String?): String {
        val convs = store.of().filter { it.id != current }.sortedByDescending { it.updated }.take(6)
        if (convs.isEmpty()) return ""
        return "你们最近还聊过：" + convs.joinToString("；") { day(it.updated) + "「" + it.title + "」" } + "。他提起时接得上就好，不用主动提。"
    }
}
