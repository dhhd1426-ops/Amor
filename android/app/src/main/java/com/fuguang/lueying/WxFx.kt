package com.fuguang.lueying

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 画面上面那层：飞鸟、流星、雨点落到卡片底边溅开的水花和那层薄水、飘雪（照原型的 paint）。坐标是 dp，外面先把画布放大好。
 * 雨点只落在卡片底边，溅起来的水不出卡片；悬浮打开时底边不是玻璃边了，不溅。
 */
internal class WxFx {
    private class Fall(val x: Float, var y: Float, val v: Float, val z: Float)
    private class Bit(var x: Float, var y: Float, var vx: Float, var vy: Float, var r: Float) { var hop = false }

    private val rnd = Array(190) { i -> floatArrayOf(12.98f, 78.23f, 37.71f).map { n -> fr(sin(i * n + 7.0) * 43758.5) }.toFloatArray() }
    private var falls = ArrayList<Fall>(); private var bits = ArrayList<Bit>(); private var pt = -1f; private var carry = 0f
    private val nw = 90; private val wy = FloatArray(nw); private val wv = FloatArray(nw)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flake = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = RadialGradient(0f, 0f, 1f, intArrayOf(-1, 0xD9FFFFFF.toInt(), 0x00FFFFFF), floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP) }
    private val p = Path()

    private fun fr(v: Double) = (v - floor(v)).toFloat()
    private fun argb(a: Float, r: Int, g: Int, b: Int) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (r shl 16) or (g shl 8) or b
    private fun q() = Math.random().toFloat()

    /** 这一刻有没有东西在动；没有就不用每帧重画这一层。 */
    fun busy(l: WxLook) = l.r > .02f || l.sn > .03f || falls.isNotEmpty() || bits.isNotEmpty() || l.dk < .3f

    fun draw(c: Canvas, w: Float, h: Float, t: Float, live: WxLive, l: WxLook, open: Boolean) {
        val s = live.info.s; val night = l.l < .05f
        if (s.pl != ' ' && !s.photo && !night && l.l > .2f && l.r < .05f && l.sn < .05f && l.dk < .3f) {
            val k = (t + 9) % 34 / 26
            if (k < 1) {
                line.shader = null; line.color = if (l.du > .4f) argb(.8f, 38, 26, 44) else argb(.8f, 30, 42, 58)
                for (i in 0 until 17) {
                    val (a, b, z) = rnd[i + 40]; val u = .7f + z * .8f; val x = w * (.30f + k * .80f) - a * w * .17f + sin(t * .5f + i) * 3; val y = h * (.30f - k * .12f) + (b - .5f) * h * .17f + sin(t * .8f + i * 2) * 2
                    val f = sin(t * (7 + z * 3) + i * 1.7f) * u; line.strokeWidth = .5f + z * .25f
                    p.rewind(); p.moveTo(x - u * 1.7f, y - f); p.quadTo(x - u * .6f, y - u * .35f, x, y); p.quadTo(x + u * .6f, y - u * .35f, x + u * 1.7f, y - f); c.drawPath(p, line)
                }
            }
        }
        if (night && l.dk < .1f && !s.aur && s.vw != "city" && (s.n == "夜晚" || s.pl == 'L')) {
            val k = (t % 11 - 3) / .8f
            if (k > 0 && k < 1) {
                val r = rnd[(t / 11).toInt() % 190]; val x = w * (.30f + .25f * r[0]) + k * w * .26f; val y = h * (.08f + .14f * r[1]) + k * h * .26f; val z = sin(k * 3.1416f); val x2 = x - w * .11f * z; val y2 = y - h * .11f * z
                line.shader = LinearGradient(x, y, x2, y2, argb(.95f * z, 240, 247, 255), argb(0f, 190, 215, 255), Shader.TileMode.CLAMP); line.color = -1; line.strokeWidth = 1.3f; c.drawLine(x, y, x2, y2, line); line.shader = null
            }
        }
        val dt = if (pt < 0) 0f else (t - pt).coerceIn(0f, .034f); pt = t
        val film = min(1f, l.r * 2) * 4.5f; val edge = h - film; val near = .72f + .28f * l.l
        if (l.r > .2f && !open) { carry += l.r * 34 * dt; while (carry > 1) { carry--; falls.add(Fall(8 + q() * (w - 16), -20 - q() * 60, 720 + q() * 320, .6f + q() * .7f)) } }
        while (true) { val d = live.drips.poll() ?: break; if (!open) falls.add(Fall(d[0] * w, h, 1f, d[1])) }
        val keep = ArrayList<Fall>()
        for (o in falls) {
            o.y += o.v * dt; val y = min(o.y, edge); val y0 = y - 22 * o.z
            line.shader = LinearGradient(o.x, y0, o.x, y, argb(0f, 235, 243, 255), argb(.62f * near, 240, 247, 255), Shader.TileMode.CLAMP); line.color = -1; line.strokeWidth = 1.1f * o.z + .4f; c.drawLine(o.x + 1.5f, y0, o.x, y, line)
            if (o.y < edge) { keep.add(o); continue }
            if (open) continue
            val n = (o.x / w * (nw - 1)).toInt(); for (j in -5..5) if (n + j in 0 until nw) wv[n + j] += (-34 * exp(-j * j / 3f) + 17 * exp(-j * j / 9f)) * o.z
            val m = (5 + q() * 5 * o.z).toInt() + 1
            for (k in 0 until m) { val f = (k + .5f) / m * 2 - 1 + (q() - .5f) * .3f; val v = (52 + q() * 88) * o.z; bits.add(Bit(o.x + f * 2.5f, edge - 1, sin(f * 1.15f) * v * .95f, -cos(f * 1.05f) * v, .28f + q().pow(3) * .95f * o.z)) }
            if (q() < .4f) bits.add(Bit(o.x, edge - 1, (q() - .5f) * 8, -(95 + q() * 50) * o.z, o.z))
        }
        falls = keep; line.shader = null
        val left = ArrayList<Bit>()
        for (o in bits) {
            o.vy += 430 * dt; o.x += o.vx * dt; o.y += o.vy * dt
            if (o.x < 2 || o.x > w - 2) { o.x = o.x.coerceIn(2f, w - 2); o.vx *= -.4f }
            if (o.y > edge && o.vy > 0) { if (o.hop || o.r < .6f) continue; o.hop = true; o.y = edge; o.vy *= -.28f; o.vx *= .5f; o.r *= .7f }
            val v = hypot(o.vx, o.vy).coerceAtLeast(1f); val e = min(3.5f, v * .02f)
            line.color = argb((.45f + min(.5f, o.r * .5f)) * near, 243, 249, 255); line.strokeWidth = o.r * 1.7f; c.drawLine(o.x - o.vx / v * e, o.y - o.vy / v * e, o.x, o.y, line); left.add(o)
        }
        bits = left
        if (film > .3f && !open) {
            repeat(2) {
                for (j in 0 until nw) wv[j] += (wy[max(0, j - 1)] + wy[min(nw - 1, j + 1)] - 2 * wy[j]) * 1500 * dt / 2 - wy[j] * 60 * dt / 2
                for (j in 0 until nw) { wv[j] *= 1 - 4.5f * dt / 2; wy[j] = (wy[j] + wv[j] * dt / 2).coerceIn(-3f, 3f) }
            }
            for (j in 1 until nw - 1) wy[j] = wy[j] * .76f + (wy[j - 1] + wy[j + 1]) * .12f
            p.rewind(); for (j in 0 until nw) { val x = j / (nw - 1f) * w; val y = edge - wy[j] - sin(j * .32f + t * 1.3f) * .5f; if (j == 0) p.moveTo(x, y) else p.lineTo(x, y) }
            line.color = argb(.62f * near, 244, 249, 255); line.strokeWidth = 1f; c.drawPath(p, line)
            p.lineTo(w, h); p.lineTo(0f, h); p.close(); fill.color = argb(.26f * near, 200, 218, 240); c.drawPath(p, fill)
        }
        if (l.sn > .03f) for (i in 0 until (min(1f, l.sn) * 190).toInt()) {
            val (a, b, z) = rnd[i]; val y = fr((b + t * (.06f + z * z * .16f)).toDouble()) * (h + 24) - 12; val r = (1.8f + z * z * z * 8) / 2
            flake.alpha = ((if (z > .88f) .5f else .35f + z * .5f) * 255).toInt(); c.save(); c.translate(a * (w + 30) - 15 + sin(t * (.5f + z) + a * 30) * (4 + z * 12), y); c.scale(r, r); c.drawCircle(0f, 0f, 1f, flake); c.restore()
        }
    }
}
