package com.fuguang.lueying

import com.fuguang.lueying.WeExit.Exit
import org.junit.Assert.*
import org.junit.Test

/** 官方引擎的记号还留着时，这次算不算引擎崩：只有记号之后的原生崩溃才算（2026-12-02「每次更新后壁纸就散了」）。 */
class WeExitTest {
    private val marked = 1_800_000_000_000L
    private val min = 60_000L
    private val android17 = 37

    @Test fun updateInstallIsNotACrash() {
        // 引擎正画着，装新版把进程收走了
        assertFalse(WeExit.blame(android17, listOf(Exit(16, marked + 10 * min)), marked))
    }

    @Test fun nativeCrashWhileDrawingIsBlamed() {
        assertTrue(WeExit.blame(android17, listOf(Exit(WeExit.CRASH_NATIVE, marked + 5_000)), marked))
    }

    @Test fun otherWaysToDieAreNotBlamed() {
        // 被信号杀掉、内存不够、别处闪退、没响应、用户划掉、被系统收走
        for (r in listOf(2, 3, 4, 6, 10, 13)) assertFalse("原因 $r", WeExit.blame(android17, listOf(Exit(r, marked + min)), marked))
    }

    @Test fun nativeCrashBeforeTheMarkIsSomeoneElses() {
        // 昨天别处原生崩过一次；今天引擎画着的时候装了新版
        val exits = listOf(Exit(16, marked + 60 * min), Exit(WeExit.CRASH_NATIVE, marked - 24 * 60 * min))
        assertFalse(WeExit.blame(android17, exits, marked))
    }

    @Test fun crashStillCountsWhenALaterExitHidesIt() {
        // 引擎崩了，常驻后台把进程拉起来，没开界面又装了新版：最近一条是装新版，崩的那条在它后面
        val exits = listOf(Exit(16, marked + 120 * min), Exit(WeExit.CRASH_NATIVE, marked + 60 * min))
        assertTrue(WeExit.blame(android17, exits, marked))
    }

    @Test fun noRecordIsNotACrash() {
        // 关机、断电：系统没记这次退出
        assertFalse(WeExit.blame(android17, emptyList(), marked))
    }

    @Test fun android10KeepsTheOldRule() {
        // 安卓 10 没有退出记录，分不出来，照旧算崩
        assertTrue(WeExit.blame(29, emptyList(), marked))
    }
}
