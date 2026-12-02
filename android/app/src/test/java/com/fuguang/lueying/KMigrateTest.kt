package com.fuguang.lueying

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 旧版记忆迁到现在的记忆里（MemKMigrate.kt）：迁过的不重复、回得对不上会拆小重试、连不上就停下且已写的留着。 */
class KMigrateTest {
    private class Row(val scope: String, val aid: String, val type: String, val content: String, val mig: String)

    private fun inputs(n: Int) = (1..n).map { KMigrate.Input("l$it", "pa", "旧记忆第${it}条") }

    /** 一个听话的模型：照着输入的编号每条回一个身份类，内容前面加个记号。 */
    private fun reply(prompt: String, tag: String): String {
        val arr = JSONArray(prompt.substring(prompt.indexOf("[")))
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.put(JSONObject().put("id", o.getInt("id")).put("type", "identity").put("content", tag + o.getString("content")))
        }
        return out.toString()
    }

    private fun store(rows: MutableList<Row>) = { scope: String, aid: String, type: String, content: String, mig: String ->
        if (rows.any { it.mig == mig }) false else { rows += Row(scope, aid, type, content, mig); true }
    }

    /** 标题和正文各占一行；两样一样的只留一份。 */
    @Test fun titleAndBodyOnSeparateLines() {
        assertEquals("她怕打雷\n夏天夜里会醒", KMigrate.contentOf(" 她怕打雷 ", "夏天夜里会醒"))
        assertEquals("叫她年糕妈", KMigrate.contentOf("叫她年糕妈", "叫她年糕妈"))
        assertEquals("只有正文", KMigrate.contentOf("", "只有正文"))
    }

    /** 迁移标记：同样的输入一样；换去处、换助理、换内容都不一样。 */
    @Test fun migrationIdIsStablePerTarget() {
        val g = KMigrate.migrationId("pa", "x", true)
        assertEquals(g, KMigrate.migrationId(" pa ", " x ", true))
        assertTrue(g.startsWith("legacy_memory_v1:"))
        assertNotEquals(g, KMigrate.migrationId("pa", "x", false))
        assertNotEquals(g, KMigrate.migrationId("pb", "x", true))
        assertNotEquals(g, KMigrate.migrationId("pa", "y", true))
    }

    /** 回话按编号对上，顺序照给的。 */
    @Test fun replyMatchedById() {
        val got = KMigrate.parse("好的：\n```json\n[{\"id\":\"2\",\"type\":\"Voice\",\"content\":\"乙\"},{\"id\":1,\"type\":\"identity\",\"content\":\"甲\"}]\n```", listOf(1, 2), true)
        assertEquals(listOf("identity" to "甲", "voice" to "乙"), got)
        assertEquals(listOf("workflow" to ""), KMigrate.parse("[{\"id\":1,\"type\":\"workflow\"}]", listOf(1), false))
    }

    /** 回话对不上，报出是哪一种。 */
    @Test fun badRepliesAreNamed() {
        fun bad(f: () -> Unit) = try { f(); "" } catch (e: KMigrate.Bad) { e.message }
        assertEquals("legacy_memory_response_not_array", bad { KMigrate.parse("好的", listOf(1), true) })
        assertEquals("legacy_memory_response_incomplete", bad { KMigrate.parse("[{\"id\":1,\"type\":\"identity\",\"content\":\"a\"}]", listOf(1, 2), true) })
        assertEquals("legacy_memory_response_item_invalid", bad { KMigrate.parse("[{\"id\":1,\"type\":\"mood\",\"content\":\"a\"}]", listOf(1), true) })
        assertEquals("legacy_memory_response_item_invalid", bad { KMigrate.parse("[{\"id\":1,\"type\":\"identity\"}]", listOf(1), true) })
        assertEquals("legacy_memory_response_duplicate_id", bad { KMigrate.parse("[{\"id\":1,\"type\":\"identity\",\"content\":\"a\"},{\"id\":1,\"type\":\"voice\",\"content\":\"b\"}]", listOf(1), true) })
    }

    /** 七条按三条一批；迁过的再点一次全部跳过，不问模型。 */
    @Test fun batchesThenSkipsOnRerun() = runBlocking<Unit> {
        val rows = mutableListOf<Row>()
        var calls = 0
        val seen = mutableListOf<Int>()
        val first = KMigrate.migrate(inputs(7), false, false, 3, "{{items}}", emptySet(), { calls++; reply(it, "整理：") }, store(rows), { d, _ -> seen += d }, { })
        assertEquals(7, first.created); assertEquals(0, first.failed); assertEquals(3, calls)
        assertEquals(listOf(0, 3, 6, 7), seen)
        assertTrue(rows.all { it.scope == "assistant" && it.aid == "pa" && it.content.startsWith("整理：") })
        calls = 0
        val again = KMigrate.migrate(inputs(7), false, false, 3, "{{items}}", rows.map { it.mig }.toSet(), { calls++; reply(it, "") }, store(rows), { _, _ -> }, { })
        assertEquals(0, again.created); assertEquals(7, again.skipped); assertEquals(0, calls); assertEquals(7, rows.size)
    }

    /** 保留原文时内容原样；换成全局算新的去处。 */
    @Test fun preserveKeepsTextAndGlobalIsNewTarget() = runBlocking<Unit> {
        val rows = mutableListOf<Row>()
        KMigrate.migrate(inputs(2), false, false, 12, "{{items}}", emptySet(), { reply(it, "整理：") }, store(rows), { _, _ -> }, { })
        val out = KMigrate.migrate(inputs(2), true, true, 12, "{{items}}", rows.map { it.mig }.toSet(), { reply(it, "别用我") }, store(rows), { _, _ -> }, { })
        assertEquals(2, out.created)
        assertEquals(listOf("旧记忆第1条", "旧记忆第2条"), rows.filter { it.scope == "global" }.map { it.content })
        assertTrue(rows.filter { it.scope == "global" }.all { it.aid.isEmpty() })
    }

    /** 一批回得对不上：拆成两半，直到一条一条过。 */
    @Test fun badBatchSplitsUntilItPasses() = runBlocking<Unit> {
        val rows = mutableListOf<Row>()
        val out = KMigrate.migrate(inputs(4), false, false, 4, "{{items}}", emptySet(), { if (JSONArray(it).length() > 1) "我不会" else reply(it, "") }, store(rows), { _, _ -> }, { })
        assertEquals(4, out.created); assertEquals(0, out.failed); assertEquals(4, rows.size)
    }

    /** 连不上：这一批试三次就整个停下，已经写的留着。 */
    @Test fun networkErrorStopsRunKeepsWritten() = runBlocking<Unit> {
        val rows = mutableListOf<Row>()
        var calls = 0
        var waits = 0
        val out = KMigrate.migrate(inputs(7), false, false, 3, "{{items}}", emptySet(), { calls++; if (calls == 1) reply(it, "") else throw IllegalStateException("连不上") }, store(rows), { _, _ -> }, { waits++ })
        assertEquals(3, out.created); assertEquals(4, out.failed); assertEquals("连不上", out.error)
        assertEquals(4, calls); assertEquals(2, waits); assertEquals(3, rows.size)
    }

    /** 导出再导入：标题、多行正文、空行、以「- 」开头的正文行都原样回来。 */
    @Test fun exportThenParseKeepsEveryItem() {
        val groups = listOf(
            "小满" to listOf("只有标题", "标题\n正文第一行\n\n- 正文里的列表\n  缩进的一行", "## 像标题的内容"),
            "空的" to emptyList(),
            "阿澈" to listOf("一条"),
        )
        val text = KMigrate.exportText(groups, "2026-12-02 10:30")
        assertTrue(text.startsWith("# Amor 旧版记忆导出\n# 2026-12-02 10:30\n\n## 助手：小满\n- 只有标题\n- 标题\n  正文第一行\n"))
        val back = KMigrate.parseExport(text)
        assertEquals(listOf("小满", "阿澈"), back.map { it.first })
        assertEquals(groups[0].second, back[0].second)
        assertEquals(listOf("一条"), back[1].second)
    }

    /** Kelivo 导出的那种（每条一行、Windows 换行）也认；不是导出文件就什么都认不出。 */
    @Test fun parseAcceptsKelivoExport() {
        val back = KMigrate.parseExport("# Kelivo 旧版记忆导出\r\n# 2026-01-01 08:00\r\n\r\n## 助手：A\r\n- 喜欢茶\r\n- 住在杭州\r\n\r\n## Assistant: B\r\n- likes tea\r\n")
        assertEquals(listOf("A" to listOf("喜欢茶", "住在杭州"), "B" to listOf("likes tea")), back.map { it.first to it.second.toList() })
        assertTrue(KMigrate.parseExport("随便一段话\n- 没有助理的一条\n").isEmpty())
    }

    @Test fun splitContentIsTitleThenBody() {
        assertEquals("标题" to "正文\n第二行", KMigrate.splitContent("标题\n正文\n第二行"))
        assertEquals("只有一行" to "", KMigrate.splitContent(" 只有一行 "))
        val (t, b) = KMigrate.splitContent("标题\n正文")
        assertEquals("标题\n正文", KMigrate.contentOf(t, b))
    }

    /** 旧记忆的标题常是正文开头截下来的：交给模型的那份只留正文；标题和正文不一样的两行都留。 */
    @Test fun echoedTitleIsDropped() {
        val full = "小宇纠正：这次问“昨天睡眠怎么样”时，昨天是11月30日；以后按他说明的日期查询。"
        assertEquals(full, KMigrate.dropEcho("小宇纠正：这次问“昨天睡眠怎么样”时，昨天是11…\n$full"))
        assertEquals("她怕打雷\n夏天夜里打雷会醒。", KMigrate.dropEcho("她怕打雷\n夏天夜里打雷会醒。"))
        assertEquals("短…\n短的开头不算", KMigrate.dropEcho("短…\n短的开头不算"))
        assertEquals("一行", KMigrate.dropEcho(" 一行 "))
        // 迁移标记认的是原样拼的那份：改了它，迁过的会被当成没迁
        val input = KMigrate.Input("l1", "pa", "回答先给结论再展开…\n回答先给结论再展开，不要铺垫。")
        assertEquals("回答先给结论再展开，不要铺垫。", input.text)
        assertTrue(input.content.startsWith("回答先给结论再展开…\n"))
        assertTrue(!KMigrate.prompt(listOf(input), listOf(1), "{{items}}").contains("…"))
    }

    /** 旧记忆本里的常驻和纠正，以前每句话都照着做：模型分到哪一类都进指令；「保留原文」存下的也不重复带标题。 */
    @Test fun rulesAlwaysBecomeInstructions() = runBlocking<Unit> {
        val ins = listOf(
            KMigrate.Input("r1", "pa", "回答先给结论再展开…\n回答先给结论再展开，不要铺垫。", rule = true),
            KMigrate.Input("r2", "pa", "他养了一只猫\n叫年糕"),
        )
        val rows = ArrayList<Row>()
        KMigrate.migrate(ins, false, false, 12, "{{items}}", emptySet(), { reply(it, "") }, store(rows), { _, _ -> }, { })
        assertEquals(listOf("instruction", "identity"), rows.map { it.type })
        val kept = ArrayList<Row>()
        KMigrate.migrate(ins, false, true, 12, "{{items}}", emptySet(), { reply(it, "") }, store(kept), { _, _ -> }, { })
        assertEquals(listOf("回答先给结论再展开，不要铺垫。", "他养了一只猫\n叫年糕"), kept.map { it.content })
        assertEquals("instruction", kept[0].type)
    }
}
