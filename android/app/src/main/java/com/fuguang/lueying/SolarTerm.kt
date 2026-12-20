package com.fuguang.lueying

import java.time.LocalDate
import kotlin.math.floor
import kotlin.math.sin

/**
 * 二十四节气落在哪一天（北京时间）。以前写死「冬至 = 12 月 21 日」再前后放宽一天：2026 年冬至是 22 日，20 日就叫她说「今天冬至」。
 * 现在按太阳黄经算（Meeus《天文算法》第 25 章的简式，误差一刻钟上下）：太阳每走 15 度一个节气，走过整度的那天就是。
 */
object SolarTerm {
    /** 从黄经 0 度起，每 15 度一个。 */
    private val NAMES = listOf(
        "春分", "清明", "谷雨", "立夏", "小满", "芒种", "夏至", "小暑", "大暑", "立秋", "处暑", "白露",
        "秋分", "寒露", "霜降", "立冬", "小雪", "大雪", "冬至", "小寒", "大寒", "立春", "雨水", "惊蛰",
    )

    /** 这一天是什么节气；不是就是 null。 */
    fun of(d: LocalDate): String? {
        val a = floor(longitude(d) / 15).toInt()
        val b = floor(longitude(d.plusDays(1)) / 15).toInt()
        return if (a == b) null else NAMES[b % 24]
    }

    /** 给她看的一句：今天就是才说今天，前后的写清楚是哪天。离得远是 null。 */
    fun line(d: LocalDate): String? {
        of(d)?.let { return "今天是$it" }
        of(d.plusDays(1))?.let { return "明天才是$it，今天还不是" }
        of(d.plusDays(2))?.let { return "后天才是$it，今天还不是" }
        of(d.minusDays(1))?.let { return "昨天是$it，今天已经过了" }
        return null
    }

    /** 北京时间这一天 0 点，太阳的视黄经（0–360 度）。 */
    private fun longitude(d: LocalDate): Double {
        // 儒略日：1970-01-01 是 2440587.5；北京比世界时早 8 小时；再加力学时和世界时差的约 70 秒
        val t = (d.toEpochDay() + 2440587.5 - 8 / 24.0 + 70 / 86400.0 - 2451545.0) / 36525
        fun s(deg: Double) = sin(Math.toRadians(deg))
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val c = (1.914602 - t * (0.004817 + 0.000014 * t)) * s(m) + (0.019993 - 0.000101 * t) * s(2 * m) + 0.000289 * s(3 * m)
        val l = 280.46646 + t * (36000.76983 + 0.0003032 * t) + c - 0.00569 - 0.00478 * s(125.04 - 1934.136 * t)
        return ((l % 360) + 360) % 360
    }
}
