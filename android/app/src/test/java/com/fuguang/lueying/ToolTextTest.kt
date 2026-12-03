package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/** 她写在回复里、不该给人看的东西（ToolText.kt）。 */
class ToolTextTest {
    /** 2026-12 真机那一行：她学着你每句话末尾的发送时刻，自己也写了一行。 */
    private val tag = "<current_time>Thu 2026-12-03 18:43:02</current_time>"

    /** 一段一段喂进去，返回一路上显示出来的每一段和最后存下来的全文。 */
    private fun stream(s: String, step: Int): Pair<List<String>, String> {
        val t = ToolText()
        val shown = s.chunked(step).map { t.feed(it) }.toMutableList()
        val (rest, all, _) = t.finish()
        shown += rest
        return shown to all
    }

    /** 回复末尾她自己写的时刻：不显示，也不存。 */
    @Test fun echoedTimeLineIsDropped() {
        assertEquals("早上好。", ToolText.clean("早上好。\n\n$tag"))
        assertEquals("早上好。", stream("早上好。\n\n$tag", 3).second)
    }

    /** 流式时不管怎么断开，这一行连半截都不露出来。 */
    @Test fun noPieceOfItShowsWhileStreaming() {
        for (step in 1..9) {
            val (shown, all) = stream("要不要先说说今天想学点什么，我陪你过。\n$tag", step)
            shown.forEach { assertFalse("每 $step 个字一段时露出了「$it」", it.contains('<') || it.contains("current") || it.contains("2026")) }
            assertEquals("要不要先说说今天想学点什么，我陪你过。", shown.joinToString("").trimEnd())
            assertEquals("要不要先说说今天想学点什么，我陪你过。", all)
        }
    }

    /** 写在中间的也去掉，后面的话一个字不少。 */
    @Test fun textAfterItIsKept() {
        for (step in 1..9) {
            val (shown, all) = stream("早。${tag}今天想学点什么？", step)
            assertEquals("早。今天想学点什么？", shown.joinToString(""))
            assertEquals("早。今天想学点什么？", all)
        }
    }

    /** 回复断在这一行里面：半截也不留。 */
    @Test fun cutOffInsideIsDropped() {
        assertEquals("好。", stream("好。\n<current_time>Thu 2026-12-03 18:4", 4).second)
        assertEquals("好。", stream("好。\n<current_time>Thu 2026-12-03 18:43:02</curr", 4).second)
    }

    /** 她只是在说这个词（后面没跟时刻），照常显示。 */
    @Test fun talkingAboutItIsNotTouched() {
        val s = "你每句话末尾的 <current_time> 是手机自动带上的，所以我知道现在几点。那一行 <current_time>"
        assertEquals(s, ToolText.clean(s))
        for (step in 1..9) {
            val (shown, all) = stream(s, step)
            assertEquals(s, shown.joinToString(""))
            assertEquals(s, all)
        }
    }

    /** 原来就有的：写在正文里的工具调用不显示，但要抠出来照做。 */
    @Test fun inlineToolCallStillParsed() {
        val s = "我去翻一下。<｜DSML｜function_calls><｜DSML｜invoke name=\"read_memory\"><｜DSML｜parameter name=\"id\" string=\"true\">3</｜DSML｜parameter></｜DSML｜invoke></｜DSML｜function_calls>"
        val t = ToolText()
        val shown = s.chunked(5).joinToString("") { t.feed(it) }
        val (rest, all, found) = t.finish()
        assertEquals("我去翻一下。", (shown + rest).trimEnd())
        assertEquals("我去翻一下。", all)
        assertEquals(listOf("read_memory"), found.map { it.name })
        assertEquals("3", found[0].args.optString("id"))
    }
}
