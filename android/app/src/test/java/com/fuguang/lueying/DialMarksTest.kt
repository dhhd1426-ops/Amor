package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/** 聊天刻度的换算（DialMarks.kt）。 */
class DialMarksTest {
    private val m = DialMarks.of(listOf(8f, 100f, 1100f), 3000f, 180f)

    @Test fun marksAreTopsPlusTheBottom() {
        assertArrayEquals(floatArrayOf(0f, 100f, 1100f, 3000f), m.at, 0f)
        assertEquals(15f, m.end, 0f)
        // 最后一句已经能滚到顶：不多加一根，直接落在最底
        assertArrayEquals(floatArrayOf(0f, 520f), DialMarks.of(listOf(0f, 500f), 520f, 180f).at, 0f)
    }

    @Test fun roundTrip() {
        for (y in listOf(0f, 40f, 100f, 777f, 1100f, 2999f, 3000f)) assertEquals(y, m.toY(m.toP(y)), .05f)
        assertEquals(5f, m.toP(100f), 0f)
        assertEquals(0f, m.toY(-3f), 0f)
        assertEquals(3000f, m.toY(99f), 0f)
    }

    @Test fun shortOrEmptyChatDoesNotBreak() {
        assertEquals(0f, DialMarks.of(emptyList(), 0f, 180f).toP(50f), 0f)
        assertEquals(0f, DialMarks.of(listOf(0f), 0f, 180f).toY(3f), 0f)
        // 位置还没量全、最大滚动先变小：不会倒着排
        val a = DialMarks.of(listOf(0f, 900f, 300f), 400f, 180f).at
        for (i in 1 until a.size) assertTrue(a[i] >= a[i - 1])
    }

    @Test fun settlesOnTicksAndSnapsToSentences() {
        assertEquals(5f, m.settle(6.1f), 0f)
        assertEquals(7f, m.settle(7.2f), 0f)
        assertEquals(15f, m.settle(40f), 0f)
    }

    @Test fun paceFollowsTheFinger() {
        assertEquals(0f, DialMarks.pace(7f), 0f)
        assertTrue(DialMarks.pace(30f) < 0f)
        assertTrue(DialMarks.pace(-30f) > 0f)
        assertTrue(DialMarks.pace(-90f) > DialMarks.pace(-30f))
        assertEquals(1500f, DialMarks.pace(-400f), .1f)
    }
}
