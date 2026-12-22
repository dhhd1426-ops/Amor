package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/**
 * 他说「记」，她答「记下了」，却没调用写记忆的工具（2026-12 真机）。
 * 守的规矩：他明说让她记、她也答应了，这一轮就得真记上；没记上就得被提醒一次，去写或者改口明说。
 */
class ClaimsTest {
    private fun nudge(asked: String) = NoteNudge(Claims.asksNote(asked), MemK.UPDATE)

    @Test fun saidNotedButWroteNothing() {
        val n = nudge("记")
        val note = n.beforeFinish("记下了。")
        assertNotNull(note)
        assertTrue(note!!.contains(MemK.UPDATE))
        // 一轮只提醒一次
        assertNull(n.beforeFinish("记下了。"))
    }

    @Test fun reallyWroteNeedsNoReminder() {
        val n = nudge("记住我不吃香菜")
        n.did(MemK.UPDATE)
        assertNull(n.beforeFinish("记下了，以后不放香菜。"))
    }

    @Test fun readingMemoryIsNotWriting() {
        val n = nudge("帮我记一下")
        n.did(MemK.READ); n.did(MemK.SEARCH); n.did(Steps.TOOL)
        assertNotNull(n.beforeFinish("嗯，我记住了。"))
    }

    @Test fun alarmPactAndWorldBookCountAsNoted() {
        for (tool in listOf(ClockTools.ALARM, ClockTools.ADD, Pacts.SET, WbTools.WRITE, MemK.EDIT, MemK.PROFILE, Memory.REMEMBER, Memory.WRITE)) {
            val n = nudge("别忘了周五交房租")
            n.did(tool)
            assertNull(tool, n.beforeFinish("记下了。"))
        }
    }

    @Test fun honestRefusalIsLeftAlone() {
        val n = nudge("记住我的银行卡密码是 123456")
        assertNull(n.beforeFinish("密码我不记，这类东西不该存在我这儿。"))
        assertNull(nudge("记").beforeFinish("这会儿记不了，记忆关着。"))
        assertNull(nudge("记").beforeFinish("我这儿不存这种话，说完就过去了。"))
    }

    @Test fun onlyAnExplicitAskCounts() {
        // 没让她记：她自己说一句「记住了」不追
        assertNull(nudge("今天好累").beforeFinish("辛苦了，我记住了你今天加班。"))
        // 问她记了没有、说她没记，都不是让她记
        for (q in listOf("你记住了吗", "记下了没", "没有记", "你怎么老记不住", "你还记得我说的吗", "记得明天叫我")) assertFalse(q, Claims.asksNote(q))
        for (q in listOf("记", "记。", " 记！ ", "记住我不吃香菜", "帮我记一下，周五交房租", "别忘了我对花生过敏", "把这个写进记忆", "Remember that I am vegetarian")) assertTrue(q, Claims.asksNote(q))
    }

    @Test fun longPasteIsNotAnAsk() {
        assertFalse(Claims.asksNote("他对她说：记住这句话。" + "字".repeat(300)))
    }

    @Test fun whatCountsAsSayingNoted() {
        for (s in listOf("记下了。", "嗯，我记住了", "已经记下，以后照这个来", "已记好", "我会记住的", "记在心里了", "我记着呢", "好，存下了")) assertTrue(s, Claims.saysNoted(s))
        for (s in listOf("我没记下", "其实我没有记下了", "这个我记不住", "这会儿记不了", "你还记得吗", "这个不会记住的", "还没记上", "明白了，你以为我在记，其实我没有")) assertFalse(s, Claims.saysNoted(s))
    }
}
