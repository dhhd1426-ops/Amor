package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/**
 * 换整套记忆（MemSets.kt）：换上别人写的一套、再换回来，原来的一条不多、一条不少、一个字不变；
 * 人和规矩那几类、全局的、别人名下的从头到尾不动；她用着别人写的那一套时看不见大家共用的。
 * 改「整套」算哪些、怎么存，先改这里。
 */
class MemSetsTest {
    private fun mem(id: String, kind: String, at: Long) = Mem(id, "标题-$id", "原话-$id", at, "conv", "对话", kind, "her", diary = "正文-$id")
    private fun k(id: String, scope: String, aid: String, type: String = "instruction") =
        KMem(id, scope, if (scope == "assistant") aid else "", type, "内容-$id", created = 10L, updated = 20L)

    /** 她那本里算「整套」的只有她自己的三小类和周月年那几份；关于你、你喜欢的、关于我这些原地不动。 */
    @Test fun notebookSetIsOnlyHerOwnKinds() {
        val items = listOf(mem("a", "talk", 6), mem("b", "promise", 5), mem("c", "know", 4), mem("w", "week", 3), mem("r1", "about", 2), mem("r2", "pref", 1), mem("r3", "self", 0))
        assertEquals(listOf("a", "b", "c", "w"), MemSwap.herOut(items).map { it.id })
    }

    /** 换上一套、她又记了新的、再换回来：原来的全在且一个字没变，人和规矩那几类（连同中间新添的）都在，别人写的那套连同她新记的被拿走。 */
    @Test fun notebookRoundTripLosesNothing() {
        val real = listOf(mem("a", "talk", 6), mem("b", "promise", 5), mem("c", "know", 4), mem("w", "week", 3), mem("r1", "about", 2), mem("r2", "self", 1))
        val kept = MemSwap.herOut(real)
        val fake = listOf(mem("x", "talk", 9), mem("y", "know", 8))
        val withFake = MemSwap.herIn(real, fake)
        assertEquals(setOf("x", "y", "r1", "r2"), withFake.map { it.id }.toSet())

        val later = listOf(mem("n", "talk", 12), mem("r3", "pref", 11)) + withFake
        val takenOut = MemSwap.herOut(later)
        assertEquals(setOf("x", "y", "n"), takenOut.map { it.id }.toSet())

        val back = MemSwap.herIn(later, kept)
        assertEquals(setOf("a", "b", "c", "w", "r1", "r2", "r3"), back.map { it.id }.toSet())
        assertEquals(back.size, back.map { it.id }.toSet().size)
        real.forEach { r -> assertEquals(r, back.first { it.id == r.id }) }
        assertEquals(back.sortedByDescending { it.at }, back)
    }

    /** MemK 那一半：只动记在她名下的；全局的、别人名下的不动。放进去的没编号或者撞了编号就换新的，不丢。 */
    @Test fun sharedAndOthersEntriesNeverMove() {
        val items = listOf(k("g1", "global", ""), k("a1", "assistant", "amor"), k("a2", "assistant", "amor", "identity"), k("l1", "assistant", "lu"))
        val kept = MemSwap.kOut(items, "amor")
        assertEquals(listOf("a1", "a2"), kept.map { it.id })

        var n = 0
        val fake = listOf(k("", "assistant", "amor"), k("g1", "assistant", "amor", "identity"), k("f3", "assistant", "amor"))
        val withFake = MemSwap.kIn(items, "amor", fake) { "new${++n}" }
        assertEquals(listOf("g1", "l1"), withFake.take(2).map { it.id })
        assertEquals(5, withFake.size)
        assertEquals(5, withFake.map { it.id }.toSet().size)
        assertTrue(withFake.drop(2).all { !it.global && it.aid == "amor" })
        assertEquals(listOf("内容-", "内容-g1", "内容-f3"), withFake.drop(2).map { it.content })

        val back = MemSwap.kIn(withFake, "amor", kept) { "new${++n}" }
        assertEquals(setOf("g1", "l1", "a1", "a2"), back.map { it.id }.toSet())
        items.forEach { e -> assertEquals(e, back.first { it.id == e.id }) }
    }

    /** 她用着别人写的那一套时，大家共用的记忆她看不见，记在她名下的照常；别人不受影响。 */
    @Test fun sharedMemoryIsHiddenWhileOnSomeoneElsesSet() {
        val shared = k("g", "global", "")
        val own = k("o", "assistant", "amor")
        assertTrue(shared.seenBy("amor"))
        assertTrue(own.seenBy("amor"))
        MemSets.live["amor"] = "lu"
        try {
            assertTrue(MemSets.on("amor"))
            assertFalse(shared.seenBy("amor"))
            assertTrue(own.seenBy("amor"))
            assertTrue(shared.seenBy("lu"))
            assertFalse(own.seenBy("lu"))
        } finally {
            MemSets.live.remove("amor")
        }
        assertFalse(MemSets.on("amor"))
        assertFalse(MemSets.on(""))
    }

    /** 新建的助理（AsstExt.own）：看不见大家共用的，只看得见自己名下的；没设置过的、原来那几位照旧。 */
    @Test fun newAssistantStartsEmpty() {
        val shared = k("g", "global", "")
        AssistantExt.of("fresh").own = true
        assertTrue(MemK.alone("fresh"))
        assertFalse(shared.seenBy("fresh"))
        assertTrue(k("o", "assistant", "fresh").seenBy("fresh"))
        assertFalse(MemK.alone("old"))
        assertTrue(shared.seenBy("old"))
    }

    /** 收着的那一套存下去再读回来不走样：和记忆本、MemK 自己存盘用的是同一份读写。 */
    @Test fun keptSetSurvivesStorage() {
        val m = Mem("id1", "标题", "原话", 123L, "c1", "对话名", "promise", "you", diary = "正文\n第二段", pin = true, done = true, under = "wk", till = 456L)
        assertEquals(m, Memory.memOf(org.json.JSONObject(Memory.memJson(m).toString())))
        val e = KMem("mem_1a2b3c4d", "assistant", "amor", "identity", "住在海边", "archived", "tool", listOf("mem_x"), 11L, 22L, listOf("mig1"))
        assertEquals(e, MemK.entryOf(org.json.JSONObject(MemK.entryJson(e).toString())))
        val g = KMem("mem_9z", "global", "", "voice", "说话慢一点", created = 5L, updated = 6L)
        assertEquals(g, MemK.entryOf(org.json.JSONObject(MemK.entryJson(g).toString())))
        assertNull(MemK.entryOf(org.json.JSONObject().put("id", "").put("t", "voice")))
        assertNull(MemK.entryOf(org.json.JSONObject().put("id", "x").put("t", "nope")))
    }
}
