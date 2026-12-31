package com.fuguang.lueying

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 砍掉的四种卡（OldCards.kt）：旧消息里存着的引用都读得成字，记录不丢。引用是照当时写进消息的格式抄的。 */
class OldCardsTest {
    private val z = ZoneId.of("Asia/Shanghai")
    private val at = LocalDateTime.parse("2026-12-25T21:30:00").atZone(z).toInstant().toEpochMilli()
    private fun line(l: String): String { assertTrue(OldCards.isRef(l)); return OldCards.read(l, z)!!.line }

    @Test fun weather() {
        val rest = """"p":[0,0,0,0,0,0,0,0,0,0,0,0],"c":[61,0,0,0,0,0,0,0,0,0,0,0],"w":[[2,1,9],[61,3,8]],"wd":5,"r":6.9,"e":17.1,"at":$at}"""
        assertEquals("杭州 天气 · 12月26日 8 点，小雨，4°，体感 1°，全天 3° 到 8°", line("""wx:{"s":"小雨","g":"杭州","h":8,"d":1,"n":false,"f":1,"t":[4,5,5,5,5,5,5,5,5,5,5,5],$rest"""))
        assertEquals("天气 · 12月25日 21 点，小雨，4°，体感 1°，全天 1° 到 9°", line("""wx:{"s":"小雨","g":"","h":21,"d":0,"n":true,"f":1,"t":[4,5,5,5,5,5,5,5,5,5,5,5],$rest"""))
    }

    @Test fun rings() {
        val a = Ring("a", false, "起床", h = 7, date = "2026-12-26", made = at)
        assertEquals("闹钟 · 12月26日 7:00 起床", line("ring:" + a.json())); assertEquals("关掉了闹钟 · 工作日早上 7:00 起床", line("ring:" + a.copy(date = "", days = listOf(1, 2, 3, 4, 5), on = false).json()))
        val t = Ring("t", true, "领活动券", total = 180_000, left = 180_000, endAt = at + 180_000, made = at)
        assertEquals("倒计时 3分 · 领活动券", line("ring:" + t.json())); assertEquals("停掉了倒计时 3分", line("ring:" + t.copy(label = "3分", endAt = 0).json()))
        assertEquals("闹钟 · 明天 7:00 起床", line("""alarm:{"t":"7:00","w":"明天","l":"起床"}""")); assertEquals("关掉了闹钟 · 吃药", line("""alarm:{"t":"吃药","w":"","l":"","off":true}"""))
    }

    @Test fun steps() {
        val l = """cook:{"id":"ck1","n":"葱花饼","tb":"食材","u":"张","c":2,"e":"开吃","el":"","w":"p","at":$at,"s":[{"n":"和面","s":0,"h":"","d":"水分两次加","b":"","y":""},{"n":"醒面","s":1800,"h":"","d":"盖上布","b":"","y":""}],"i":[{"n":"面粉","u":"克","a":250},{"n":"盐","u":"少许"}]}"""
        val n = OldCards.read(l, z)!!
        assertEquals("步骤 · 葱花饼", n.line); assertEquals("食材（2 张）：面粉 250 克、盐 少许\n1. 和面：水分两次加\n2. 醒面（30分）：盖上布", n.more)
        assertTrue("面粉 250 克" in OldCards.note(listOf("https://v.douyin.com/x", l))); assertEquals("", OldCards.note(listOf("wx:{}")))
    }

    @Test fun others() { assertFalse(OldCards.isRef("https://v.douyin.com/x")); assertFalse(OldCards.isRef("cal:{}")); assertEquals(null, OldCards.read("wx:{坏的", z)); assertEquals(null, OldCards.read("cook:{}", z)) }
}
