package com.fuguang.lueying

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** 节气按哪天算（SolarTerm）：她的问候靠这个，没到的日子不能说成今天。 */
class SolarTermTest {
    @Test fun `2026 年二十四个节气都落在对的那天`() {
        val want = listOf(
            "1-5 小寒", "1-20 大寒", "2-4 立春", "2-18 雨水", "3-5 惊蛰", "3-20 春分", "4-5 清明", "4-20 谷雨", "5-5 立夏", "5-21 小满", "6-5 芒种", "6-21 夏至",
            "7-7 小暑", "7-23 大暑", "8-7 立秋", "8-23 处暑", "9-7 白露", "9-23 秋分", "10-8 寒露", "10-23 霜降", "11-7 立冬", "11-22 小雪", "12-7 大雪", "12-22 冬至",
        )
        val start = LocalDate.of(2026, 1, 1)
        assertEquals(want, (0L until 365L).mapNotNull { i -> val d = start.plusDays(i); SolarTerm.of(d)?.let { "${d.monthValue}-${d.dayOfMonth} $it" } })
    }

    @Test fun `冬至前两天不说成今天`() {
        assertEquals("后天才是冬至，今天还不是", SolarTerm.line(LocalDate.of(2026, 12, 20)))
        assertEquals("明天才是冬至，今天还不是", SolarTerm.line(LocalDate.of(2026, 12, 21)))
        assertEquals("今天是冬至", SolarTerm.line(LocalDate.of(2026, 12, 22)))
        assertEquals("昨天是冬至，今天已经过了", SolarTerm.line(LocalDate.of(2026, 12, 23)))
        assertNull(SolarTerm.line(LocalDate.of(2026, 12, 15)))
        // 2025 年的冬至是 21 日，两年不在同一天
        assertEquals("冬至", SolarTerm.of(LocalDate.of(2025, 12, 21)))
    }
}
