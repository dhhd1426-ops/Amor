package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/** 群聊：谁来回、每位读到的对话长什么样（GroupTalk.kt）。 */
class GroupTalkTest {
    private val members = listOf("a" to "Amor", "l" to "陆嘉静", "y" to "月下")
    private val names = mapOf("a" to "Amor", "l" to "陆嘉静", "y" to "月下")

    /** 没叫名字时每位按进群先后各回一句。 */
    @Test fun everyoneAnswersInJoinOrderWhenNobodyIsNamed() {
        assertEquals(listOf("a", "l", "y"), GroupTalk.speakers("周末去哪儿走走", members))
    }

    /** 话里叫到谁就只有她回。 */
    @Test fun onlyTheNamedOneAnswers() {
        assertEquals(listOf("l"), GroupTalk.speakers("陆嘉静，你怎么看", members))
        // 三个字的中文名，去掉姓也算叫到
        assertEquals(listOf("l"), GroupTalk.speakers("嘉静，你怎么看", members))
        assertEquals(listOf("y"), GroupTalk.speakers("月下你来说", members))
        // 英文名不分大小写
        assertEquals(listOf("a"), GroupTalk.speakers("amor 你先别说话", members))
    }

    /** 叫到两位时按进群先后回，不按话里的先后。 */
    @Test fun twoNamedAnswerInJoinOrder() {
        assertEquals(listOf("a", "y"), GroupTalk.speakers("月下和 Amor 各说一句", members))
    }

    /** 英文名要整词才算叫到。 */
    @Test fun latinNamesNeedWholeWord() {
        // amortize 里有 amor，但不是在叫她：谁也没叫到，照常每位都回
        assertEquals(listOf("a", "l", "y"), GroupTalk.speakers("how to amortize a loan", members))
        assertEquals(listOf("a"), GroupTalk.speakers("Amor，这个怎么算", members))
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
        // 别人都走了，但对话里还留着她们的话：仍要说明那些带名字的行是谁的
        val gone = GroupTalk.system("小宇", emptyList(), listOf("Amor"))
        assertTrue(gone.contains("Amor") && gone.contains("现在不在了") && gone.contains("「名字：」"))
    }
}
