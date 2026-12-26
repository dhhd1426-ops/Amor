package com.fuguang.lueying

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** 三块踏脚石：按噪声算好明暗存成小图，用的时候再按天光染色。算一次大约半秒，放后台线程。 */
internal object CookRock {
    var maps by mutableStateOf<List<Bitmap>>(emptyList())
        private set
    private var asked = false
    fun load() {
        if (asked) return; asked = true
        Thread({ val l = (1..3).map { sd -> Bitmap.createBitmap(paint(sd), W, H, Bitmap.Config.ARGB_8888) }; maps = l }, "cook-rock").start()
    }
    const val W = 240; const val H = 120

    private fun sm(a: Double, b: Double, x: Double): Double { val k = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return k * k * (3 - 2 * k) }
    private fun paint(sd: Int): IntArray {
        fun h(a: Double, b: Double): Double { val v = sin(a * 127.1 + b * 311.7 + sd * 74.7) * 43758.5453; return v - floor(v) }
        fun n(a: Double, b: Double): Double {
            val i = floor(a); val j = floor(b); val u = sm(0.0, 1.0, a - i); val v = sm(0.0, 1.0, b - j); val p = h(i, j); val q = h(i, j + 1)
            val x = p + (h(i + 1, j) - p) * u; val y = q + (h(i + 1, j + 1) - q) * u; return x + (y - x) * v
        }
        fun f(a: Double, b: Double) = n(a, b) * .5 + n(a * 2.1 + 5, b * 2.1) * .27 + n(a * 4.3, b * 4.3 + 9) * .15 + n(a * 9, b * 9) * .08
        fun mix(a: Double, b: Double, k: Double) = a + (b - a) * k
        val out = IntArray(W * H)
        for (j in 0 until H) for (i in 0 until W) {
            val x = (i - 119.5) / 114; val y = (j - 58) / 56.0; val e = 1 + (f(x * 1.5 + 9, y * 1.2) - .5) * .26
            val a = sm(1.03, .97, abs(x / e).pow(2.5) + abs((y + .02) / (.92 * e)).pow(2.3)); if (a <= 0) continue
            val rim = -.34 + .46 * sqrt(max(0.0, 1 - x * x * .96)) + (f(x * 3, 3.0) - .5) * .26; val top = sm(rim + .05, rim - .05, y); val g = f(x * 5, y * 9); val g2 = f(x * 13 + 4, y * 26)
            val mo = sm(.55, .70, f(x * 3 + 30, y * 5)) * (.35 + .5 * top); val sl = (f(x * 5 + .12, y * 9 - .16) - g) * 2.6
            var l = mix(.13 + .46 * g + .20 * g2 * (1 - y), .66 + .36 * g + .20 * g2 + sl * .5 - .10 * (y + .5), top); l += .22 * exp(-((y - rim) / .05).pow(2)) * (1 - abs(x)); l *= mix(1.0, .45, sm(.45, .95, y))
            fun c(p: Double, q: Double) = (mix(p, q, mo) * l).coerceIn(0.0, 255.0).toInt()
            out[j * W + i] = Color.argb((a * 255).toInt(), c(172.0, 112.0), c(164.0, 128.0), c(152.0, 72.0))
        }
        return out
    }
}

/**
 * 步骤卡上的踏脚石、石灯和白鹭（原型里 stones、egret 两段逐句搬过来）。坐标是 dp。
 * 白鹭在第几块石头上、每盏灯亮到几分，都在这里自己追：聊天里那张和悬浮那张共用一份，升起来时它还站在原处。
 */
internal class CookFx {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path(); private val box = RectF(); private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private var pos = -1f; private var vel = 0f; private var dir = 1; private var last = -1f; private val lamp = FloatArray(CookData.MAX_STEPS + 2)

    private fun argb(r: Float, g: Float, b: Float, a: Float = 1f) = Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
    private fun argb(c: FloatArray, a: Float = 1f) = argb(c[0], c[1], c[2], a)
    /** 天光落在石头和羽毛上的颜色：日落的暖橙到入夜的蓝。 */
    private fun dusk(h: Float) = Wx.mix(floatArrayOf(255f, 196f, 158f), floatArrayOf(92f, 116f, 172f), Wx.sm(17.6f, 19.4f, h))
    private fun oval(c: Canvas, x: Float, y: Float, rx: Float, ry: Float, q: Paint) { box.set(x - rx, y - ry, x + rx, y + ry); c.drawOval(box, q) }

    private fun glow(c: Canvas, x: Float, y: Float, r: Float, a: Float) {
        if (a <= .004f || r < .5f) return
        p.xfermode = add; p.color = Color.BLACK; p.shader = RadialGradient(x, y, r, intArrayOf(argb(255f, 190f, 104f, a), argb(255f, 150f, 66f, a * .30f), argb(255f, 130f, 50f, 0f)), floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(x - r, y - r, x + r, y + r, p); p.shader = null; p.xfermode = null
    }

    /** s 是身高的百分之一；fly 飞着；dip 低头喝水（0..1）；al 透明度。 */
    private fun egret(c: Canvas, x: Float, y: Float, s: Float, fly: Boolean, t: Float, hour: Float, dip: Float, al: Float) {
        val d = dusk(hour); val w = FloatArray(3) { min(255f, d[it] * .62f + 104f) }; val sh = FloatArray(3) { d[it] * .50f + 26f }; val white = argb(w, al); val shade = argb(sh, al); val leg = argb(27f, 26f, 30f, al); val beak = argb(226f, 162f, 60f, al)
        val wash = LinearGradient(0f, -96f, 0f, -30f, intArrayOf(white, white, shade), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        c.save(); c.translate(x, y); c.scale(dir * s, s)
        fun stroke(col: Int, wd: Float, body: Path.() -> Unit) { path.rewind(); path.body(); line.color = col; line.strokeWidth = wd; c.drawPath(path, line) }
        fun fill(col: Int, body: Path.() -> Unit) { path.rewind(); path.body(); path.close(); p.color = col; c.drawPath(path, p) }
        fun washed(q: Paint, act: () -> Unit) { q.color = Color.BLACK; q.shader = wash; act(); q.shader = null }
        if (!fly) {
            stroke(leg, 2.1f) { moveTo(-3f, -36f); lineTo(-1f, -18f); lineTo(-3f, 0f); moveTo(3f, -37f); lineTo(6f, -19f); lineTo(4f, 0f) }
            stroke(leg, 1.5f) { moveTo(-3f, 0f); lineTo(4f, 1f); moveTo(4f, 0f); lineTo(11f, 1f) }
            val hx = 17 + dip * 16; val hy = -94 + dip * 40
            path.rewind(); path.moveTo(9f, -55f); path.cubicTo(24 + dip * 8, -62 + dip * 6, 2 + dip * 18, -78 + dip * 20, hx - 4, hy + 1); line.strokeWidth = 6.4f; washed(line) { c.drawPath(path, line) }
            path.rewind(); path.moveTo(14f, -58f); path.cubicTo(15f, -44f, 3f, -33f, -12f, -34f); path.cubicTo(-22f, -34f, -30f, -29f, -36f, -24f); path.cubicTo(-32f, -40f, -22f, -56f, -6f, -61f); path.cubicTo(4f, -64f, 13f, -65f, 14f, -58f); washed(p) { c.drawPath(path, p) }
            for (i in 0 until 3) stroke(argb(sh, al * .55f), 1.1f) { moveTo(4f - i * 4, -52f + i * 5); quadTo(-12f - i * 2, -46f + i * 4, -29f + i * 2, -31f + i * 1.5f) }
            p.color = white; c.save(); c.rotate(dip * 28.6f, hx, hy); oval(c, hx, hy, 6f, 4.3f, p); c.restore()
            fill(beak) { moveTo(hx + 4, hy - 2); lineTo(hx + 23, hy + 2 + dip * 10); lineTo(hx + 4, hy + 2.3f) }
            p.color = argb(21f, 20f, 26f, al); c.drawCircle(hx + 2.8f, hy - .8f, .95f, p)
            stroke(white, 1f) { moveTo(hx - 4, hy - 1); quadTo(hx - 13, hy + 2, hx - 17, hy + 10) }
        } else {
            val f = sin(t * 15)
            fun wing(k: Float, col: Int) = fill(col) { moveTo(12f, -52f); cubicTo(8f, -60 - f * 26 * k, -4f, -72 - f * 34 * k, -14f, -60 - f * 58 * k); cubicTo(-24f, -54 - f * 40 * k, -20f, -50 - f * 8, -14f, -46f) }
            wing(.8f, shade); stroke(leg, 2f) { moveTo(-22f, -45f); lineTo(-52f, -39f) }
            c.save(); c.rotate(-3.4f, -2f, -49f); washed(p) { oval(c, -2f, -49f, 23f, 7.5f, p) }; c.restore()
            stroke(white, 6f) { moveTo(16f, -52f); quadTo(29f, -46f, 28f, -56f) }
            p.color = white; oval(c, 31f, -58f, 6f, 4.2f, p); fill(beak) { moveTo(35f, -60f); lineTo(54f, -56f); lineTo(35f, -55.5f) }; wing(1.1f, white)
        }
        c.restore()
    }

    /**
     * n 几步；i、k 正在哪一步、这一步过了几分；end 全做完了；fin 这一步等完了；still 系统关了动画：直接站到位。
     * t 是秒，一直往前走。
     */
    fun draw(c: Canvas, w: Float, h: Float, t: Float, n: Int, i: Int, k: Float, end: Boolean, fin: Boolean, hour: Float, still: Boolean) {
        val to = (if (end) n else i).toFloat(); val dt = if (last < 0) 0f else (t - last).coerceIn(0f, .05f); last = t
        if (pos < 0) { pos = to; for (j in 0..n) lamp[j] = lit(j, n, i, k, end, fin) }
        if (still) { pos = to; vel = 0f } else {
            vel += (-(pos - to) * 34 - vel * 11.5f) * dt; pos += vel * dt; if (abs(pos - to) < .004f && abs(vel) < .02f) { pos = to; vel = 0f }
            pos = pos.coerceIn(0f, n + .2f)
        }
        val at = pos; val hz = (1 - HZ) * h
        fun d(j: Int) = .60f / (1 + .44f * (j - at * .78f))
        fun sx(j: Int) = (.635f + sin(j * 1.35f + .5f) * .125f * min(1.2f, d(j))) * w
        fun sy(j: Int) = hz + HZ * h * d(j)
        fun ss(j: Int) = w * (.094f * d(j) + .004f) * (if (j == n) 1.5f else 1f)
        val rocks = CookRock.maps; val sky = dusk(hour); pic.colorFilter = PorterDuffColorFilter(argb(sky), PorterDuff.Mode.MULTIPLY)
        for (j in n downTo 0) {
            val want = lit(j, n, i, k, end, fin); lamp[j] = if (still) want else Wx.lerp(lamp[j], want, 1 - exp(-dt * 5)); val lv = lamp[j]
            if (j < at * .78f - 1.9f) continue
            val q = d(j); if (q > 1.25f || q < 0) continue
            val a = Wx.sm(1.02f, .80f, q); val z = ss(j); val x = sx(j); val y = sy(j); val hh = z * .80f; val fk = lv * (.93f + .07f * sin(t * 7 + j * 2) * sin(t * 3.3f + j)); if (a <= .01f) continue
            val b = rocks.getOrNull((j * 7 + 1) % 3)
            // 倒影和水线
            if (b != null) { c.save(); c.translate(x, y + hh * .52f); c.scale(1f, -.80f); box.set(-z, -hh * .5f, z, hh * .5f); pic.alpha = (a * 127).toInt(); c.drawBitmap(b, null, box, pic); c.restore() }
            p.color = argb(8f, 12f, 24f, .45f * a); oval(c, x, y + hh * .34f, z * 1.02f, hh * .20f, p)
            if (b != null) { box.set(x - z, y - hh * .54f, x + z, y + hh * .46f); pic.alpha = (a * 255).toInt(); c.drawBitmap(b, null, box, pic) }
            line.color = argb(235f, 240f, 255f, .22f * a); line.strokeWidth = max(.5f, z * .022f); val rx = z * (1.03f + .02f * sin(t * 1.3f + j)); box.set(x - rx, y - hh * .10f, x + rx, y + hh * .54f); c.drawArc(box, 14.3f, 151.8f, false, line)
            // 石灯
            val u = z * .030f; val lx = x - z * .50f; val ly = y - hh * .30f; val ld = FloatArray(3) { sky[it] * .30f }
            if (lv > .01f) {
                c.save(); path.rewind(); box.set(x - z * .96f, y - hh * .48f, x + z * .96f, y + hh * .44f); path.addOval(box, Path.Direction.CW); c.clipPath(path); glow(c, lx, ly, z * 1.5f, .62f * a * fk * .55f); c.restore()
                for (m in 0 until 11) {
                    val yy = y + hh * .46f + m * z * .085f; val wd = (1.5f + m * .36f + sin(m * 1.9f - t * 3) * .9f) * u; val cx = lx + sin(m * .9f - t * 2.6f) * u * .9f
                    p.color = argb(255f, 184f, 96f, a * fk * .42f * (1 - m / 11f) * (.7f + .3f * sin(m * 1.3f + t * 5))); c.drawRect(cx - wd, yy, cx + wd, yy + max(.8f, z * .030f), p)
                }
            }
            fun bar(col: Int, x0: Float, y0: Float, bw: Float, bh: Float) { p.color = col; c.drawRect(lx + x0 * u, ly + y0 * u, lx + (x0 + bw) * u, ly + (y0 + bh) * u, p) }
            val stone = argb(ld, a); bar(stone, -1.5f, -5f, 3f, 5.5f); bar(stone, -4f, -6.2f, 8f, 1.5f); bar(stone, -2.8f, -1f, 5.6f, 1.8f)
            bar(argb(Wx.lerp(ld[0] * .8f, 255f, lv), Wx.lerp(ld[1] * .8f, 206f, lv), Wx.lerp(ld[2] * .8f, 128f, lv), a), -3f, -12f, 6f, 5.9f)
            bar(stone, -3.3f, -12f, .9f, 6f); bar(stone, 2.4f, -12f, .9f, 6f); bar(stone, -.4f, -12f, .8f, 6f)
            path.rewind(); path.moveTo(lx - 6.4f * u, ly - 11.6f * u); path.quadTo(lx - 3 * u, ly - 13.2f * u, lx - 1.3f * u, ly - 16 * u); path.lineTo(lx + 1.3f * u, ly - 16 * u); path.quadTo(lx + 3 * u, ly - 13.2f * u, lx + 6.4f * u, ly - 11.6f * u); path.close()
            p.color = stone; c.drawPath(path, p); c.drawCircle(lx, ly - 16.6f * u, 1.3f * u, p)
            if (lv > .01f) glow(c, lx, ly - 9 * u, z * (.55f + .75f * fk), .72f * fk * a)
            // 它站的这块，水面一圈圈荡开
            if (!still && j.toFloat() == to && abs(at - to) < .5f) for (m in 0 until 2) {
                val f = (t * .32f + m * .5f) % 1f; line.color = argb(240f, 244f, 255f, .34f * (1 - f) * min(1f, f * 6)); line.strokeWidth = .9f; oval(c, x, y + hh * .24f, z * (1.05f + f * .95f), hh * (.36f + f * .36f), line)
            }
        }
        val a0 = floor(at).toInt(); val f = at - a0; val fly = abs(at - to) > .05f && !still; val sa = ss(a0); val sb = ss(a0 + 1); val z = Wx.lerp(sa, sb, f)
        val x = Wx.lerp(sx(a0) + sa * .24f, sx(a0 + 1) + sb * .24f, f); val y = Wx.lerp(sy(a0) - sa * .27f, sy(a0 + 1) - sb * .27f, f) - sin(f * PI.toFloat()) * z * 1.25f
        if (fly && abs(vel) > .01f) dir = (if (sx(a0 + 1) > sx(a0)) 1 else -1) * (if (vel >= 0) 1 else -1)
        val cy = t % 9; val dip = if (fly || still) 0f else Wx.sm(5f, 5.5f, cy) * (1 - Wx.sm(6.3f, 6.9f, cy)); val s = z * .0235f
        if (!fly) { c.save(); c.translate(0f, 2 * (sy(a0) + sa * .30f)); c.scale(1f, -1f); egret(c, x, y - z * .12f, s, false, t, hour, dip, .18f); c.restore() }
        egret(c, x, y, s, fly, t, hour, dip, 1f)
    }

    private fun lit(j: Int, n: Int, i: Int, k: Float, end: Boolean, fin: Boolean) = if (end || j < i) 1f else if (j == i && j < n) (if (fin) 1f else .30f + .70f * k) else 0f

    companion object {
        /** 水面到哪：卡高的一半多一点。 */
        const val HZ = .52f
        /** 从日落走到入夜：做得越靠后天越黑、灯越亮。 */
        fun hour(done: Float, n: Int) = 17.35f + 2.3f * min(1f, done / n)
    }
}
