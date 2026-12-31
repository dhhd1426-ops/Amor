package com.fuguang.lueying

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 倒计时响铃页上的乌篷船（原型里 lake2、hull 两段逐句搬过来）。坐标是 dp，卡宽 280 时船长约 60。 */
internal class LifeFx {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path(); private val box = RectF()
    private val ink = 0xFF0B0D14.toInt()
    private fun warm(r: Int, g: Int, b: Int, a: Float) = Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), r, g, b)
    private fun oval(c: Canvas, x: Float, y: Float, rx: Float, ry: Float) { box.set(x - rx, y - ry, x + rx, y + ry); c.drawOval(box, p) }

    private fun glow(c: Canvas, x: Float, y: Float, r: Float, a: Float) {
        p.shader = RadialGradient(x, y, max(1f, r), intArrayOf(warm(255, 186, 96, a), warm(255, 150, 64, a * .32f), warm(255, 130, 50, 0f)), floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP); c.drawRect(x - r, y - r, x + r, y + r, p); p.shader = null
    }

    private fun hull(c: Canvas, s: Float, lit: Float) {
        p.color = ink; path.rewind(); path.moveTo(-30 * s, -6.4f * s); path.quadTo(-20 * s, -1.2f * s, -8 * s, -1 * s); path.lineTo(12 * s, -1 * s); path.quadTo(23 * s, -1.6f * s, 32 * s, -7.6f * s); path.quadTo(25 * s, 3 * s, 16 * s, 3.6f * s); path.lineTo(-17 * s, 3.6f * s); path.quadTo(-26 * s, 2.6f * s, -30 * s, -6.4f * s); c.drawPath(path, p)
        p.color = Color.BLACK; p.shader = LinearGradient(-13 * s, 0f, 12 * s, 0f, intArrayOf(0xFF141620.toInt(), 0xFF2B2320.toInt(), 0xFF7A4A24.toInt()), floatArrayOf(0f, .75f, 1f), Shader.TileMode.CLAMP); path.rewind(); path.moveTo(-14 * s, -1 * s); path.cubicTo(-14 * s, -13 * s, 10 * s, -13 * s, 11 * s, -1 * s); path.close(); c.drawPath(path, p); p.shader = null
        line.color = 0x99000000.toInt(); line.strokeWidth = .6f * s
        for (x in intArrayOf(-8, -2, 4)) { path.rewind(); path.moveTo(x * s, -1 * s); path.quadTo((x + .4f) * s, -7 * s, (x + .8f) * s, -9.4f * s); c.drawPath(path, line) }
        p.color = warm(255, 178, 84, .9f * lit); oval(c, 10.6f * s, -3.6f * s, 1.5f * s, 3.4f * s)
        // 船头的灯
        line.color = ink; line.strokeWidth = s; path.rewind(); path.moveTo(19 * s, -2 * s); path.quadTo(19.5f * s, -13 * s, 23 * s, -14 * s); c.drawPath(path, line)
        p.color = warm(255, (196 + 30 * lit).toInt().coerceAtMost(255), (110 + 40 * lit).toInt().coerceAtMost(255), .35f + .65f * lit); oval(c, 23 * s, -10.6f * s, 2.1f * s, 2.7f * s)
        // 撑船的人
        p.color = ink; path.rewind(); path.moveTo(-23.5f * s, -3 * s); path.lineTo(-22.8f * s, -12 * s); path.quadTo(-21 * s, -14 * s, -19.4f * s, -12 * s); path.lineTo(-18.8f * s, -3 * s); path.close(); c.drawPath(path, p)
        c.drawCircle(-21 * s, -15.5f * s, 1.7f * s, p); path.rewind(); path.moveTo(-24.6f * s, -16 * s); path.lineTo(-21 * s, -18.8f * s); path.lineTo(-17.4f * s, -16 * s); path.close(); c.drawPath(path, p)
    }

    /** x：船在卡宽的哪儿；run：在走；done：靠岸了。 */
    fun boat(c: Canvas, w: Float, h: Float, t: Float, x0: Float, run: Boolean, done: Boolean) {
        val s = w / 300f * 1.02f; val x = x0 * w; val y = h * .865f + sin(t * 1.1f) * .7f * s; val f = if (done) 1.25f else if (run) .92f + .08f * sin(t * 7) * sin(t * 3.1f) else .62f
        c.save(); c.clipRect(0f, y + 2 * s, w, h)
        var j = 0f; while (j < h - y) {
            val n = sin(j * .9f - t * 3.2f) * 1.1f + sin(j * .37f + t * 2.1f) * 1.4f; val wd = (2.4f + j * .13f) * s; p.color = warm(255, 182, 92, max(0f, .62f - j / (h - y) * .45f) * f * (.65f + .35f * sin(j * 1.7f + t * 5)))
            val cx = x + 23 * s + n * s * .8f; c.drawRect(cx - wd, y + 3 * s + j, cx + wd, y + 3 * s + j + 1f, p); j += 1.5f
        }
        // 倒影：整条船翻过来、淡一点
        val k = c.saveLayerAlpha(0f, y, w, h, 107); c.translate(x, y + 6 * s); c.scale(1f, -.72f); hull(c, s, f); c.restoreToCount(k); c.restore()
        c.save(); c.translate(x, y); c.rotate(sin(t * .9f + 1) * 1.03f)
        val q = sin(t * 1.25f); line.color = ink; line.strokeWidth = .9f * s; c.drawLine((-17 + q * 3) * s, -21 * s, (-29 - q * 4) * s, 4 * s, line)
        hull(c, s, f); glow(c, 23 * s, -10.6f * s, 38 * s * f, .75f * min(1f, f)); c.restore()
        // 对岸的木码头
        p.color = ink; val e = w * .985f; c.drawRect(e - 15 * s, y - 2 * s, e + 25 * s, y + .2f * s, p); for (d in intArrayOf(-12, -3)) c.drawRect(e + d * s, y - 6 * s, e + (d + 1.6f) * s, y + 5 * s, p)
        if (done) { glow(c, e - 11.2f * s, y - 9 * s, 30 * s, .7f); p.color = 0xFFFFD9A0.toInt(); c.drawCircle(e - 11.2f * s, y - 8 * s, 1.9f * s, p) }
    }
}
