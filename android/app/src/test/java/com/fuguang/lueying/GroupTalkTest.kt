package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/** 群聊：谁先谁后、她决定不出声时怎么认、每位读到的对话长什么样（GroupTalk.kt）。 */
class GroupTalkTest {
    private val members = listOf("a" to "Amor", "l" to "陆嘉静", "y" to "月下")
    private val names = mapOf("a" to "Amor", "l" to "陆嘉静", "y" to "月下")

    /** 你每说一句，群里每位都问到：没叫名字时按进群先后。 */
    @Test fun everyoneIsAskedInJoinOrder() {
        assertEquals(listOf("a", "l", "y"), GroupTalk.order("周末去哪儿走走", members))
    }

    /** 叫到名字的排前面，别人一个不少：说不说是她们自己定，代码不替谁闭嘴。 */
    @Test fun namedGoFirstAndNobodyIsDropped() {
        assertEquals(listOf("l", "a", "y"), GroupTalk.order("陆嘉静，你怎么看", members))
        // 三个字的中文名，去掉姓也算叫到
        assertEquals(listOf("l", "a", "y"), GroupTalk.order("嘉静，你怎么看", members))
        assertEquals(listOf("y", "a", "l"), GroupTalk.order("月下你来说", members))
        // 叫到两位：两位之间按进群先后，不按话里的先后
        assertEquals(listOf("a", "y", "l"), GroupTalk.order("月下和 Amor 各说一句", members))
    }

    /** 2026-12 的毛病：「月下先不回答」以前只让月下一个人回。现在三位都问到，她读得懂「不」，自己不出声。 */
    @Test fun toldToHoldStillAsksEveryone() {
        assertEquals(listOf("y", "a", "l"), GroupTalk.order("月下先不回答", members))
        assertEquals(listOf("a", "l", "y"), GroupTalk.order("amor 你先别说话", members))
    }

    /** 英文名要整词才算叫到。 */
    @Test fun latinNamesNeedWholeWord() {
        // amortize 里有 amor，但不是在叫她
        assertEquals(emptyList<String>(), GroupTalk.called("how to amortize a loan", members))
        assertEquals(listOf("a"), GroupTalk.called("Amor，这个怎么算", members))
        assertEquals(listOf("a", "l", "y"), GroupTalk.order("how to amortize a loan", members))
    }

    /** 她决定不出声：整句只写那几个字。括号全角半角、带不带句号都认；带括号的后面又跟了字，整句都不要。 */
    @Test fun quietMarkIsRecognised() {
        for (t in listOf(GroupTalk.QUIET, "(不出声)", "  （不出声）\n", "（ 不出声 ）", "不出声", "不出声。", "（不出声）好的，我先听着。"))
            assertTrue("「$t」该算不出声", GroupTalk.isQuiet(t))
    }

    /** 正经说话不会被当成不出声：只是提到这三个字、或者以它开头接着往下说。 */
    @Test fun realWordsAreNotQuiet() {
        for (t in listOf("", "好，我不出声。", "不出声的话，我就当你默认了。", "（笑）那我先不出声", "不行，这句我得说。"))
            assertFalse("「$t」不该算不出声", GroupTalk.isQuiet(t))
    }

    /** 一段一段喂进门：返回一路上显示出来的字、收尾时是不是不出声。 */
    private fun stream(s: String, step: Int): Pair<String, Boolean> {
        val g = GroupTalk.Gate()
        val shown = StringBuilder()
        s.chunked(step).forEach { shown.append(g.feed(it)) }
        val quiet = g.quiet
        shown.append(g.rest())
        return shown.toString() to quiet
    }

    /** 流式时那几个字一个都不露出来，不管怎么断开。 */
    @Test fun quietMarkNeverShowsWhileStreaming() {
        for (t in listOf(GroupTalk.QUIET, "(不出声)", "不出声。", "（不出声）\n\n好的，我先听着。")) for (step in 1..6) {
            val (shown, quiet) = stream(t, step)
            assertEquals("「$t」每 $step 个字一段时露出了字", "", shown)
            assertTrue(quiet)
        }
    }

    /** 她开口说的话一个字不少，哪怕开头像那几个字。 */
    @Test fun realWordsPassTheGateWhole() {
        for (t in listOf("不行，这句我得说。", "不", "（笑）好啊，周六见。", "不出声的话，我就当你默认了。", "河边那段步道这个季节刚好。")) for (step in 1..6) {
            val (shown, quiet) = stream(t, step)
            assertEquals(t, shown)
            assertFalse(quiet)
        }
    }

    /** 没记名的回复算这段对话自己的那位。 */
    @Test fun unsignedReplyBelongsToTheHost() {
        assertEquals("a", GroupTalk.speaker(ChatMsg("assistant", "你好"), "a"))
        assertEquals("l", GroupTalk.speaker(ChatMsg("assistant", "我来了", by = "l"), "a"))
    }

    private val talk = listOf(
        ChatMsg("user", "你好", at = 1),
        ChatMsg("assistant", "你好，小宇。", at = 2),
        ChatMsg("user", "周末去哪儿走走", at = 3, files = listOf("pic.jpg")),
        ChatMsg("assistant", "我先说两句。", at = 4, by = "a"),
        ChatMsg("assistant", "我补一点。", at = 5, by = "l"),
        ChatMsg("user", "月下呢", at = 6),
    )

    /** 轮到她时别人的话带着名字放在你这一边，她自己的话还是她的。 */
    @Test fun othersLinesGoToUserSideWithNames() {
        val v = GroupTalk.view(talk, "l", "a") { names[it].orEmpty() }
        assertEquals(listOf("user", "assistant", "user"), v.map { it.role })
        // 拉人进来之前没记名的那条是 Amor 说的
        assertTrue(v[0].text.contains("你好") && v[0].text.contains("Amor：你好，小宇。") && v[0].text.contains("Amor：我先说两句。"))
        assertEquals("我补一点。", v[1].text)
        assertEquals("月下呢", v[2].text)
    }

    /** 发出去的对话里不会连着两条同一边。 */
    @Test fun neverTwoSameRoleInARow() {
        for (who in listOf("a", "l", "y")) {
            val v = GroupTalk.view(talk, who, "a") { names[it].orEmpty() }
            v.zipWithNext().forEach { (x, y) -> assertNotEquals("$who 读到的对话里连着两条 ${x.role}", x.role, y.role) }
            assertEquals("最后一条得是你这一边的，她才好接话", "user", v.last().role)
        }
    }

    /** 并在一起时你发的照片还在，别人空着的回复不占一行。 */
    @Test fun mergedKeepsPhotosAndSkipsBlank() {
        val v = GroupTalk.view(talk + ChatMsg("assistant", "  ", by = "l"), "y", "a") { names[it].orEmpty() }
        assertEquals(1, v.size)
        assertEquals(listOf("pic.jpg"), v[0].files)
        assertTrue(v[0].text.contains("陆嘉静：我补一点。"))
        assertTrue(v[0].text.endsWith("月下呢"))
    }

    /** 她在开头写了自己的名字，存之前去掉。 */
    @Test fun ownNamePrefixIsDropped() {
        assertEquals("我觉得可以。", GroupTalk.unname("陆嘉静：我觉得可以。", "陆嘉静"))
        assertEquals("ok", GroupTalk.unname("amor: ok", "Amor"))
        // 别人的名字、句子中间的名字不动
        assertEquals("Amor：你先说。", GroupTalk.unname("Amor：你先说。", "陆嘉静"))
        assertEquals("我是陆嘉静：你好", GroupTalk.unname("我是陆嘉静：你好", "陆嘉静"))
    }

    /** 告诉她还有谁在；只剩她一位、也没人来过就不用说。 */
    @Test fun systemNoteNamesTheOthers() {
        assertEquals("", GroupTalk.system("小宇", emptyList(), emptyList()))
        val s = GroupTalk.system("小宇", listOf("Amor", "月下"), emptyList())
        assertTrue(s.contains("Amor、月下") && s.contains("小宇") && s.contains("「名字：」"))
        // 说不说她自己定：告诉她不出声时写什么。写给她的那几个字得和代码认的是同一样
        assertTrue(s.contains("由你自己定") && s.contains(GroupTalk.QUIET) && GroupTalk.isQuiet(GroupTalk.QUIET))
        // 别人都走了，但对话里还留着她们的话：仍要说明那些带名字的行是谁的
        val gone = GroupTalk.system("小宇", emptyList(), listOf("Amor"))
        assertTrue(gone.contains("Amor") && gone.contains("现在不在了") && gone.contains("「名字：」"))
        // 只剩她一位：没有不出声这回事，不提
        assertFalse(gone.contains(GroupTalk.QUIET))
    }
}
