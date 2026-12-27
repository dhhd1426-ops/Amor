package com.fuguang.lueying

/**
 * 走外网时声音先压成四分之一（IMA ADPCM）：原样发一小时要 0.7 GB，压完不到 0.2 GB，听不太出差别，几乎不占时间。
 * 每包自己带起点，丢了哪包都不影响后面的。一包：左右声道的起点各 4 字节（样本 2、档位 1、空 1），后面每字节是左右各半个。
 */
internal object DuoPcm {
    private val STEP = intArrayOf(7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767)
    private val MOVE = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

    private class Side(var v: Int, var at: Int) {
        fun step(n: Int) {
            val s = STEP[at]
            var d = s shr 3
            if (n and 4 != 0) d += s
            if (n and 2 != 0) d += s shr 1
            if (n and 1 != 0) d += s shr 2
            v = (if (n and 8 != 0) v - d else v + d).coerceIn(-32768, 32767)
            at = (at + MOVE[n and 7]).coerceIn(0, 88)
        }
        fun code(x: Int): Int {
            val s = STEP[at]; var d = x - v; var n = 0
            if (d < 0) { n = 8; d = -d }
            if (d >= s) { n = n or 4; d -= s }
            if (d >= s shr 1) { n = n or 2; d -= s shr 1 }
            if (d >= s shr 2) n = n or 1
            step(n); return n
        }
    }

    private fun at(b: ByteArray, i: Int) = (b[i].toInt() and 0xff) or (b[i + 1].toInt() shl 8)

    /** 16 位双声道，从 [from] 起。 */
    fun pack(b: ByteArray, from: Int): ByteArray {
        val n = (b.size - from) / 4
        if (n == 0) return ByteArray(0)
        val o = ByteArray(8 + n - 1)
        val side = Array(2) { c ->
            val x = at(b, from + c * 2)
            // 起手的档位照第一步的落差挑，免得每包开头糊一下
            val d = if (n > 1) Math.abs(at(b, from + 4 + c * 2) - x) else 0
            val k = STEP.indexOfFirst { it >= d }.let { if (it < 0) 88 else it }
            o[c * 4] = x.toByte(); o[c * 4 + 1] = (x shr 8).toByte(); o[c * 4 + 2] = k.toByte()
            Side(x, k)
        }
        for (i in 1 until n) o[7 + i] = (side[0].code(at(b, from + i * 4)) or (side[1].code(at(b, from + i * 4 + 2)) shl 4)).toByte()
        return o
    }

    fun open(b: ByteArray): ByteArray {
        if (b.size < 8) return ByteArray(0)
        val n = b.size - 7
        val o = ByteArray(n * 4)
        val side = Array(2) { c -> Side(at(b, c * 4), (b[c * 4 + 2].toInt() and 0xff).coerceAtMost(88)) }
        for (i in 0 until n) {
            if (i > 0) { val x = b[7 + i].toInt(); side[0].step(x and 15); side[1].step(x shr 4 and 15) }
            for (c in 0..1) { val v = side[c].v; o[i * 4 + c * 2] = v.toByte(); o[i * 4 + c * 2 + 1] = (v shr 8).toByte() }
        }
        return o
    }
}
