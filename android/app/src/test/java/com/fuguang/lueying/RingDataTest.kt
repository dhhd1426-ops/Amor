package com.fuguang.lueying

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 闹钟和倒计时（RingData.kt）：下次什么时候响、过了会不会又响、存了再读还是那件、卡上的字。2026-12-25 是周五。 */
class RingDataTest {
    private val z = ZoneId.of("Asia/Shanghai")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()
    private val now = ms("2026-12-25T21:30:00")
    private fun alarm(h: Int, m: Int = 0, days: List<Int> = emptyList(), date: String = "") = Ring("a", false, "起床", h = h, m = m, days = days, date = date)

    @Test fun oneShot() {
        val r = RingData.settle(alarm(7), now, z)
        assertEquals("2026-12-26", r.date); assertEquals(ms("2026-12-26T07:00:00"), RingData.next(r, now, z))
        // 响过那一刻以后不会第二天又响
        assertEquals(0L, RingData.next(r, ms("2026-12-26T07:00:00"), z))
        // 今天还没到的就是今天
        assertEquals("2026-12-25", RingData.settle(alarm(22), now, z).date)
        // 写明了哪天就是哪天，过了的才往后挪
        assertEquals("2026-12-28", RingData.settle(alarm(7, date = "2026-12-28"), now, z).date)
        assertEquals("2026-12-26", RingData.settle(alarm(7, date = "2026-12-25"), now, z).date)
        assertEquals(LocalDate.of(2026, 12, 26), RingData.nearest(21, 30, null, now, z))
    }

    @Test fun weekly() {
        assertEquals(ms("2026-12-28T07:00:00"), RingData.next(alarm(7, days = listOf(1, 2, 3, 4, 5)), now, z))
        // 就这一天、而且今天的刚过：下周同一天
        assertEquals(ms("2027-01-01T07:00:00"), RingData.next(alarm(7, days = listOf(5)), now, z))
        assertEquals(ms("2026-12-25T22:00:00"), RingData.next(alarm(22, days = listOf(5)), now, z))
        assertEquals(0L, RingData.next(alarm(7, days = listOf(1)).copy(on = false), now, z))
    }

    @Test fun nap() {
        val r = alarm(7).copy(on = false, again = now + Rings.NAP)
        assertEquals(now + 600_000, RingData.next(r, now, z)); assertEquals(0L, RingData.next(r, now + 600_000, z))
        assertEquals(0L, RingData.settle(r, now, z).again)
    }

    @Test fun timer() {
        val r = Ring("t", true, "王者荣耀领活动券", "领活动券", total = 180_000, left = 180_000, endAt = now + 180_000)
        assertEquals(now + 180_000, RingData.next(r, now, z)); assertEquals(120_000L, RingData.left(r, now + 60_000)); assertEquals(0L, RingData.left(r, now + 999_000))
        val stop = r.copy(endAt = 0, left = 90_000); assertEquals(0L, RingData.next(stop, now, z)); assertEquals(90_000L, RingData.left(stop, now + 60_000))
        assertFalse(RingData.stale(stop, now + 90L * 86_400_000)); assertTrue(RingData.stale(r.copy(done = true), now + 90L * 86_400_000))
    }

    @Test fun keep() {
        val r = Ring("x1", false, "吃药", "", "把药吃了。", 8, 5, listOf(1, 3), "", true, 2, again = 5, who = "p", made = 9)
        assertEquals(r, RingData.parse(RingData.ref(r))); assertTrue(RingData.isRef(RingData.ref(r))); assertEquals(null, RingData.parse("ring:坏的"))
    }

    @Test fun words() {
        assertEquals("明天早上", RingData.whenWord(alarm(7, date = "2026-12-26"), now, z)); assertEquals("今天晚上", RingData.whenWord(alarm(22, date = "2026-12-25"), now, z))
        assertEquals("工作日早上", RingData.whenWord(alarm(7, days = listOf(5, 4, 3, 2, 1)), now, z)); assertEquals("周一、三早上", RingData.whenWord(alarm(7, days = listOf(3, 1)), now, z))
        assertEquals("1月3日下午", RingData.whenWord(alarm(15, date = "2027-01-03"), now, z))
        assertEquals("9 小时 30 分", RingData.span(ms("2026-12-26T07:00:00") - now)); assertEquals("不到 1 分", RingData.span(30_000)); assertEquals("1 小时", RingData.span(3_600_000)); assertEquals("2 天 3 小时", RingData.span(51 * 3_600_000L))
        assertEquals("3分", RingData.length(180)); assertEquals("45秒", RingData.length(45).replace(" ", "")); assertEquals("1分30秒", RingData.length(90)); assertEquals("7:05", RingData.hm(7, 5))
        assertEquals("3分", RingData.timerName(" ", 180)); assertEquals("关火", RingData.timerName("关火", 180))
    }

    /** 每个钟点都取得到两幅湖景，跨过半夜不跳。 */
    @Test fun light() {
        for (i in 0..480) { val (a, b, k) = Life.plates(i / 10f); assertTrue(a in 0..11 && b in 0..11 && k in 0f..1f); assertTrue(Life.panel(i / 10f, 0f).all { it in 0f..150f }) }
        for (n in 0..2) for (j in 0..2) assertEquals(Life.tint(23.99f, n)[j], Life.tint(24.01f, n)[j], 2f)
        assertEquals(1f, Life.night(2f), .01f); assertEquals(0f, Life.night(12f), .01f)
    }
}
