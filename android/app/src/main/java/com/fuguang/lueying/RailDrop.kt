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
 * 停着就是原来那块平涂胶囊（一列 60×44，底栏 78×48），途中只在深色壁纸上透亮一点（[wet]）：头先走，尾巴粘在原处、越拽越紧，离远了颈子拉细，但一直连着，再收成一块。
 * 到位就停：弹簧全是临界阻尼，不回弹、不晃（用户：「最后停住后不要像果冻一样颤」）。
 * 头尾两团水按距离平滑并成一个形状。形状沿走的方向两边对称，逐行求半宽连成路径，不用着色器，哪个安卓版本都一样。
 */
internal class RailDrop(sel: Int, private val bar: Boolean = false) {
    private class S(var x: Float) {
        var v = 0f
        /** 临界阻尼：最快到位，不冲过头。 */
        fun step(to: Float, k: Float, dt: Float) {
            v += (k * (to - x) - 2f * sqrt(k) * v) * dt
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
    /** 选中哪格；每格图标许不许亮：只有出发和到达的两格会亮，路过的不变。 */
    private var goal = sel
    private val lit = FloatArray(4) { if (it == sel) 1f else 0f }
    private var age = 9f
    private var landed = true
    private var stamp = 0L
    private val head = S(to)
    private val tail = S(to)
    private val stretch = S(0f)
    private val pear = S(0f)
    private val side = FloatArray(ROWS + 1)
    private val rows = FloatArray(ROWS + 1)

    private fun at(i: Int) = cell * (i + .5f)

    fun go(i: Int, still: Boolean) {
        goal = i
        if (still) for (j in lit.indices) lit[j] = if (j == i) 1f else 0f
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
            landed = true
            tick++
        } else { age = 0f; landed = false }
    }

    /** 手指横滑到了 [x]。 */
    fun follow(x: Float) {
        if (!dragging) { dragging = true; landed = true; age = 0f; lean = 0f }
        to = x
    }

    /** 逐帧走到停下为止；中途换了目标，外面取消重来，从当前位置接着走。[onLand] 在头快到位时叫一次：图标的动作和水一起收住，不在停稳以后再动。 */
    suspend fun run(onLand: () -> Unit) {
        while (!quiet()) withFrameNanos { t ->
            // 掉了帧就慢一点点，不跳过去；打断重来时接着上一帧的时间算
            val gap = (t - stamp) / 1e9f
            val sec = (if (gap > .1f) 1f / 120 else gap.coerceIn(0f, .02f)) * FAST
            stamp = t
            val n = ceil(sec / .0025f).toInt().coerceAtLeast(1)
            repeat(n) { step(sec / n) }
            if (!landed && abs(head.x - to) < 30f * wide) { landed = true; onLand() }
            tick++
        }
    }

    private fun quiet() = !dragging && landed && abs(head.x - to - lean) < .02f && abs(head.v) < .2f && abs(tail.x - head.x) < .02f &&
        abs(stretch.x) + abs(pear.x) < .0008f && abs(stretch.v) < .02f &&
        lit.indices.all { abs(lit[it] - if (it == goal) 1f else 0f) < .004f }

    private fun step(dt: Float) {
        age += dt
        head.step(to + lean, 520f, dt)
        tail.step(head.x, 40f + 460f * smooth(.08f, .34f, age), dt)
        val sp = 1f - exp(-abs(head.v) / (620f * wide))
        stretch.step(.12f * sp, 900f, dt)
        pear.step(-sign(head.v) * .075f * sp, 900f, dt)
        val f = 1f - exp(-dt / .04f)
        // 横滑时手指到哪格哪格亮
        for (i in lit.indices) lit[i] += ((if (dragging || i == goal) 1f else 0f) - lit[i]) * f
    }

    /** 第 [i] 格图标从线框变实心多少：头盖过来才亮，只是路过的不亮。 */
    fun on(i: Int) = lit[i] * (1f - smooth(12f * wide, 32f * wide, abs(head.x - at(i))))

    /** 水拉开了多少：颜色跟着它慢慢变，停下是 0。 */
    fun wet() = smooth(0f, 34f, abs(head.x - tail.x) / wide)

    /** 图标被水带着走多远。 */
    fun ride(i: Int) = (head.x - at(i)) * .22f * on(i)

    /** 图标跟着水拉长、压扁多少。 */
    fun squash(i: Int) = stretch.x * .55f * on(i)

    /** 当前形状，画在以 [mid] 为中线、第一格起边为 0 的坐标里。 */
    fun outline(path: Path, mid: Float) {
        path.reset()
        val sep = abs(head.x - tail.x) / wide
        val a = smooth(2f, 40f, sep)
        val rh = half * (1f - .16f * a)
        val rt = half * (1f - .46f * a)
        // 底栏的直边顺着走的方向，途中收短，两头才圆得起来、中间才有腰
        val fh = if (bar) flat * (1f - .8f * a) else flat * rh / half
        val ft = if (bar) flat * (1f - .95f * a) else flat * rt / half
        // 融合的宽度跟着缝隙走：拉得再远中间也连着，不会断开再接上
        val near = smooth(0f, 26f, sep)
        val gap = abs(head.x - tail.x) - rh - rt - if (bar) fh + ft else 0f
        val k = max(24f * near, 2f * gap + 26f * near)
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
        // 一直是一整块：两头各找一次边，中间逐行求半宽
        // 头尾中间收出颈子，离得越远越细，最细留四分之一
        val span = head.x - tail.x
        val thin = .74f * smooth(10f, 44f, sep)
        fun neck(v: Float): Float {
            if (thin <= 0f) return 1f
            val t = ((v - tail.x) / span).coerceIn(0f, 1f)
            val b = 4f * t * (1f - t)
            return 1f - thin * b * b
        }
        val far = half + 12f + if (bar) flat else 0f
        val lo = min(head.x, tail.x)
        val hi = max(head.x, tail.x)
        val from = cut(lo, lo - far) { sd(0f, it) }
        val end = cut(hi, hi + far) { sd(0f, it) }
        for (i in 0..ROWS) {
            val v = (from + end) / 2f - (end - from) / 2f * SPREAD[i]
            rows[i] = v
            side[i] = slim(cut(0f, 48f) { sd(it, v) }) * neck(v)
        }
        for (i in 0..ROWS) put(side[i], rows[i], i == 0)
        for (i in ROWS downTo 0) put(-side[i], rows[i], false)
        path.close()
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
        /** 两头密、中间疏，圆角处才顺。 */
        private val SPREAD = FloatArray(ROWS + 1) { cos(PI.toFloat() * it / ROWS) * .9999f }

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
