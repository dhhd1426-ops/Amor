package com.fuguang.lueying

/**
 * App 上次是怎么没的，这笔账算不算在官方引擎头上。不碰安卓接口，单元测试直接测（WeExitTest）。
 *
 * 记号（we-official-run/<壁纸 id>）还留着，只说明「引擎在画的时候 App 没了」，没说是谁干的：
 * 装新版、被系统收走、别处闪退、用户划掉，进程都是这么没的。第 573 版以前一律算引擎崩，
 * 结果每次装新版，这张壁纸就被换成自带渲染器。现在问系统记下的退出原因：记号之后有过原生崩溃才算。
 */
internal object WeExit {
    /** android.app.ApplicationExitInfo.REASON_CRASH_NATIVE */
    const val CRASH_NATIVE = 5
    /** 记号的写入时刻和系统记的退出时刻，容这么多毫秒的出入 */
    private const val SLACK = 2000L

    /** 一次退出：系统记的原因编号、时刻（毫秒） */
    data class Exit(val reason: Int, val at: Long)

    /**
     * [sdk] 安卓版本号；[exits] 系统记下的主进程最近几次退出；[markedAt] 记号最后一次写下的时刻。
     * 安卓 10 没有退出记录，分不出来，照旧算崩。
     */
    fun blame(sdk: Int, exits: List<Exit>, markedAt: Long): Boolean =
        if (sdk < 30) true else exits.any { it.reason == CRASH_NATIVE && it.at >= markedAt - SLACK }

    /** 退出原因的名字，诊断框里用（编号照 ApplicationExitInfo.REASON_*） */
    fun name(reason: Int): String = when (reason) {
        1 -> "自己退出"
        2 -> "被信号杀掉"
        3 -> "内存不够被收走"
        4 -> "闪退（不是原生的）"
        5 -> "原生崩溃"
        6 -> "没响应"
        7 -> "启动失败"
        8 -> "权限变了"
        9 -> "太耗资源被收走"
        10 -> "用户划掉或系统要求"
        11 -> "用户停用"
        12 -> "依赖的程序没了"
        13 -> "被系统收走"
        14 -> "冻结时被收走"
        15 -> "应用状态变了"
        16 -> "装新版"
        else -> "不明（$reason）"
    }
}
