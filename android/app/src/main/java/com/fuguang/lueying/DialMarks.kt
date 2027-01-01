package com.fuguang.lueying

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 聊天刻度（ChatDial.kt）的换算，不带界面，DialMarksTest 守着。
 * [at] 是每一句话滚到顶时的滚动位置，一句分 [STEP] 小格，中间按比例走：长回复、短回复在刻度上一样长。
 */
class DialMarks(val at: FloatArray) {
    val end: Float get() = ((at.size - 1) * STEP).coerceAtLeast(0).toFloat()

    /** 刻度 → 滚动位置。 */
    fun toY(p: Float): Float {
        if (at.size < 2) return at.firstOrNull() ?: 0f
        val q = (p / STEP).coerceIn(0f, (at.size - 1).toFloat())
        val i = min(q.toInt(), at.size - 2)
        return at[i] + (at[i + 1] - at[i]) * (q - i)
    }

    /** 滚动位置 → 刻度。 */
    fun toP(y: Float): Float {
        if (at.size < 2) return 0f
        var i = 0
        while (i < at.size - 2 && at[i + 1] <= y) i++
        return (i + ((y - at[i]) / max(1f, at[i + 1] - at[i])).coerceIn(0f, 1f)) * STEP
    }

    /** 离得最近的长刻度。 */
    fun near(p: Float): Float = ((p.coerceIn(0f, end) / STEP).roundToInt() * STEP).toFloat()

    /** 松手停在格子上；离长刻度只差一格就吸过去。 */
    fun settle(p: Float): Float { val q = p.coerceIn(0f, end); val m = near(q); return if (abs(q - m) <= 1.2f) m else q.roundToInt().toFloat() }

    companion object {
        const val STEP = 5

        /** [tops] 每句的位置；[max] 能滚到的最底；最后一句下面还有超过 [tail] 的，底上再加一根。 */
        fun of(tops: List<Float>, max: Float, tail: Float): DialMarks {
            if (tops.isEmpty()) return DialMarks(FloatArray(0))
            val out = ArrayList<Float>(tops.size + 1)
            tops.forEachIndexed { i, t -> out += if (i == 0) 0f else t.coerceIn(out.last(), max(out.last(), max)) }
            if (max - out.last() > tail) out += max else if (out.size > 1) out[out.lastIndex] = max(out[out.lastIndex - 1], max)
            return DialMarks(out.toFloatArray())
        }

        /** 自动走的快慢（dp / 秒）：推出 8dp 起走，往外 100dp 从 24 加到 1500。往下推是往前翻，和拖动同向。 */
        fun pace(d: Float): Float {
            val u = ((abs(d) - 8f) / 100f).coerceIn(0f, 1f)
            return if (u <= 0f) 0f else -sign(d) * (24f + 1476f * u.pow(2.2f))
        }

        fun glide(p: Float, to: Float, dt: Float, tau: Float): Float = to + (p - to) * exp(-dt / tau)
    }
}
