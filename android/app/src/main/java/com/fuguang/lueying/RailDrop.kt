package com.fuguang.lueying

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * 导航选中底的「拉丝」切换（原型 VrxM48q42qHVeDWAtKKTXv）：宽屏左边一列竖着走，手机底部一排（[bar]）横着走。单位都是 dp。
 * 停着就是原来那块平涂胶囊（一列 60×44，底栏 78×48），途中也是同一块颜色：头先走，尾巴粘在原处、越拽越紧，离远了颈子拉细、断开，再追上来合成一块，晃两下。
 * 头尾两团水按距离平滑并成一个形状。形状沿走的方向两边对称，逐行求半宽连成路径，不用着色器，哪个安卓版本都一样。
 */
internal class RailDrop(sel: Int, private val bar: Boolean = false) {
    private class S(var x: Float) {
        var v = 0f
        fun step(to: Float, k: Float, z: Float, dt: Float) {
            v += (k * (to - x) - 2f * z * sqrt(k) * v) * dt
            x += v * dt
        }
        fun snap(t: Float) { x = t; v = 0f }
    }

    /** 每走一帧加一：画的地方读它，跟着重画。 */
    var tick by mutableIntStateOf(0)
        private set
    /** 按着别的格时往那边探一点。 */
    var lean = 0f

    /** 格距；半高；胶囊直边的一半（一列里横着，底栏里顺着走的方向）；距离门槛跟着格距放大多少。 */
    private val cell = if (bar) BAR_CELL else CELL
    private val half = if (bar) 24f else 22f
    private val flat = if (bar) 15f else 8f
    private val wide = if (bar) 1.5f else 1f

    /** 正被手指按着横滑（只有底栏）：头追手指，松手再 [go]。 */
    private var dragging = false
    private var to = at(sel)
    private var age = 9f
    private var landed = true
    private var apart = false
    private val head = S(to)
    private val tail = S(to)
    private val stretch = S(0f)
    private val pear = S(0f)

    private fun at(i: Int) = cell * (i + .5f)

    fun go(i: Int, still: Boolean) {
        // 横滑松手：滑的时候图标已经动过了，落回格子里就行
        if (dragging) {
            dragging = false
            to = at(i)
            if (still) { head.snap(to); tail.snap(to); tick++ }
            return
        }
        if (at(i) == to) return
        to = at(i)
        if (still) {
            head.snap(to); tail.snap(to); stretch.snap(0f); pear.snap(0f)
            landed = true; apart = false
            tick++
        } else { age = 0f; landed = false }
    }

    /** 手指横滑到了 [x]。 */
    fun follow(x: Float) {
        if (!dragging) { dragging = true; landed = true; age = 0f; lean = 0f }
        to = x
    }

    /** 点的就是当前这格：原地晃一下。 */
    fun poke() { stretch.v -= 1.5f }

    /** 逐帧走到停下为止；中途换了目标，外面取消重来，从当前位置接着走。[onLand] 在头刚到位时叫一次。 */
    suspend fun run(onLand: () -> Unit) {
        var last = 0L
        while (!quiet()) withFrameNanos { t ->
            val sec = (if (last == 0L) 1f / 60 else ((t - last) / 1e9f).coerceIn(.001f, .05f)) * FAST
            last = t
            val n = ceil(sec / .0025f).toInt()
            repeat(n) { step(sec / n) }
            if (!landed && abs(head.x - to) < 9f * wide) { landed = true; onLand() }
            tick++
        }
    }

    private fun quiet() = !dragging && landed && abs(head.x - to - lean) < .02f && abs(head.v) < .2f && abs(tail.x - head.x) < .02f &&
        abs(stretch.x) + abs(pear.x) < .0008f && abs(stretch.v) < .02f

    private fun step(dt: Float) {
        age += dt
        head.step(to + lean, 420f, .74f, dt)
        tail.step(head.x, 30f + 430f * smooth(.05f, .24f, age), .92f, dt)
        val sp = 1f - exp(-abs(head.v) / (620f * wide))
        val sep = abs(head.x - tail.x) / wide
        stretch.step(.17f * sp, 680f, .2f, dt)
        pear.step(-sign(head.v) * .075f * sp, 1150f, .22f, dt)
        // 断开的尾巴追上来合上那一下，推一把
        if (sep > 30f) apart = true
        else if (apart && sep < 16f) { apart = false; stretch.v -= (abs(tail.v - head.v) * .004f / wide).coerceAtMost(1.7f) }
    }

    /** 头盖住第 [i] 格多少：图标跟着从线框变实心。 */
    fun on(i: Int) = 1f - smooth(12f * wide, 32f * wide, abs(head.x - at(i)))

    /** 图标被水带着走多远。 */
    fun ride(i: Int) = (head.x - at(i)) * .22f * on(i)

    /** 图标跟着水拉长、压扁多少。 */
    fun squash(i: Int) = stretch.x * .55f * on(i)

    /** 当前形状，画在以 [mid] 为中线、第一格起边为 0 的坐标里。 */
    fun outline(path: Path, mid: Float) {
        path.reset()
        val sep = abs(head.x - tail.x) / wide
        val a = smooth(4f, 48f, sep)
        val rh = half * (1f - .07f * a)
        val rt = half * (1f - .5f * a + .07f * smooth(38f, 58f, sep) * (1f - smooth(82f, 110f, sep)))
        // 融合的宽度要随距离一直变大，中间掉下去会先断开又连上
        val k = if (bar) 26f * smooth(0f, 26f, sep) + 60f * smooth(38f, 54f, sep) * (1f - smooth(82f, 100f, sep))
        else 22f * smooth(0f, 26f, sep) + 44f * smooth(34f, 54f, sep) * (1f - smooth(82f, 100f, sep))
        // 底栏的直边顺着走的方向，途中收短，两头才圆得起来、中间才有腰
        val fh = if (bar) flat * (1f - .45f * a) else flat * rh / half
        val ft = if (bar) flat * (1f - .7f * a) else flat * rt / half
        val q = stretch.x
        val w = pear.x
        fun sd(x: Float, y: Float): Float {
            val m = ball(x, y, head.x, rh, fh, q, w)
            val n = ball(x, y, tail.x, rt, ft, q * (1f - a), w * (1f - a))
            val h = if (k > .001f) max(k - abs(m - n), 0f) / k else 0f
            return min(m, n) - h * h * k * .25f
        }
        // 底栏头尾叠着时，融合会把腰撑鼓：收回原来的高度（停着时 k = 0，不动）
        val cap = rh / sqrt(1f + q)
        val soft = min(k, 6f)
        fun slim(x: Float): Float {
            if (!bar || soft < .001f) return x
            val h = max(soft - abs(x - cap), 0f) / soft
            return min(x, cap) - h * h * soft * .25f
        }
        fun put(x: Float, y: Float, first: Boolean) {
            val px = if (bar) y else mid + x
            val py = if (bar) mid + x else y
            if (first) path.moveTo(px, py) else path.lineTo(px, py)
        }
        val far = half + 12f + if (bar) flat else 0f
        val hi = max(head.x, tail.x) + far + 1f
        var was = min(head.x, tail.x) - far
        var y = was + 1f
        var from = Float.NaN
        while (y <= hi) {
            val inside = sd(0f, y) < 0f
            if (inside && from.isNaN()) from = cut(y, was) { sd(0f, it) }
            else if (!inside && !from.isNaN()) {
                val end = cut(was, y) { sd(0f, it) }
                val side = FloatArray(ROWS + 1)
                val rows = FloatArray(ROWS + 1)
                for (i in 0..ROWS) {
                    // 两头密、中间疏，圆角处才顺
                    val v = (from + end) / 2f - (end - from) / 2f * cos(PI.toFloat() * i / ROWS) * .9999f
                    rows[i] = v
                    side[i] = slim(cut(0f, 48f) { sd(it, v) })
                }
                for (i in 0..ROWS) put(side[i], rows[i], i == 0)
                for (i in ROWS downTo 0) put(-side[i], rows[i], false)
                path.close()
                from = Float.NaN
            }
            was = y
            y += 1f
        }
    }

    /** 到一团水边上的距离，里面是负的。[y] 顺着走的方向，[x] 离中线多远；q 拉长多少，w 前圆后尖。 */
    private fun ball(x: Float, y: Float, cy: Float, r: Float, f: Float, q: Float, w: Float): Float {
        val sy = 1f + q
        val sx = 1f / sqrt(sy)
        val d = y - cy
        val a = max(abs(x) - if (bar) 0f else f, 0f) / sx
        val b = sign(d) * max(abs(d) - if (bar) f else 0f, 0f) / sy
        val l = sqrt(a * a + b * b)
        val c = b / max(l, .001f)
        return (l - r * (1f + w * (if (bar) c * c * c else 4f * c * c * c - 3f * c))) * min(sx, sy)
    }

    companion object {
        const val CELL = 52f
        const val BAR_CELL = 78f
        private const val FAST = 1.4f
        private const val ROWS = 48

        private fun smooth(a: Float, b: Float, x: Float): Float {
            val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        /** 二分找边：[inside] 在里面，[outside] 在外面。 */
        private inline fun cut(inside: Float, outside: Float, f: (Float) -> Float): Float {
            var a = inside
            var b = outside
            repeat(13) { val m = (a + b) / 2f; if (f(m) < 0f) a = m else b = m }
            return (a + b) / 2f
        }
    }
}
