package com.fuguang.lueying

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 沙眼散成沙、聚回来（原型 BJtFJcF7xrMA2rT53MXPyF 的「沙化」，数一样）。
 * 眼睛这一刻的每个像素当一粒：从眼尾往眼角一层层松开，顺着风往左下飘；[back] 是倒着走，落得慢。
 * 几千粒按颜色和浓淡分成几堆，一堆一次画完。
 *
 * [left]、[top]：那张图摆在这个控件里的哪儿；[eye]：眼睛多宽，像素；[ready] 第一帧画出来了；[end] 演完了。
 */
@SuppressLint("ViewConstructor")
internal class EyeSand(ctx: Context, shot: Bitmap, private val left: Int, private val top: Int, eye: Float, private val back: Boolean, private val ready: () -> Unit, private val end: () -> Unit) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val far = (20 + eye / d * .45f) * d
    private val step: Int; private val n: Int
    // 一粒六个数：横、竖、几时松开、两个随机、原来多浓
    private val grain: FloatArray; private val pale: BooleanArray
    private val heap = Array(2 * LEVELS) { FloatArray(0) }; private val count = IntArray(2 * LEVELS)
    private val pen = Paint().apply { strokeCap = Paint.Cap.SQUARE }
    private var born = 0L; private var over = false

    init {
        val w = shot.width; val h = shot.height; val px = IntArray(w * h); shot.getPixels(px, 0, w, 0, 0, w, h)
        step = max(1, ceil(sqrt(px.count { it ushr 24 > 90 } / (if (w > 2 * h) 12000.0 else 7000.0))).toInt())
        val g = ArrayList<Float>(); val c = ArrayList<Boolean>()
        for (y in 0 until h step step) for (x in 0 until w step step) {
            val p = px[y * w + x]; if (p ushr 24 <= 90) continue
            val a = Random.nextFloat(); val b = Random.nextFloat(); val u = x / w.toFloat()
            g += x.toFloat(); g += y.toFloat(); g += max(0f, (1 - u) * .42f + a * .22f + .1f * sin(y / h.toFloat() * 9 + u * 5)); g += a; g += b; g += (p ushr 24) / 255f; c += p and 255 > 128
        }
        grain = g.toFloatArray(); pale = c.toBooleanArray(); n = pale.size
        for (i in heap.indices) heap[i] = FloatArray(2 * n)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis(); if (born == 0L) { born = now; post(ready) }
        val all = if (back) 1.25f else 1.35f; val run = (now - born) / 1000f; val v = if (back) max(0f, all - run) else run
        count.fill(0)
        for (i in 0 until n) {
            val o = i * 6; var x = grain[o]; var y = grain[o + 1]; val k = (v - grain[o + 2]) / .7f; if (k >= 1) continue
            var al = grain[o + 5]
            if (k > 0) {
                val a = grain[o + 3]; val b = grain[o + 4]; val e = if (back) k * k * k else k * k * (1.6f - .6f * k)
                x -= e * far * (.5f + 2.6f * a * a) + sin(y / d * .21f + k * 4 + b * 3) * far * .22f * k
                y += e * far * (.1f + 1.5f * b * b - .5f * a) + sin(k * 5 + grain[o] / d * .12f + b * 2) * far * .2f * k; al *= 1 - k * k
            }
            val q = min(LEVELS - 1, (al * LEVELS).toInt()) + if (pale[i]) 0 else LEVELS; val m = count[q]
            heap[q][m] = left + x + step / 2f; heap[q][m + 1] = top + y + step / 2f; count[q] = m + 2
        }
        for (q in heap.indices) if (count[q] > 0) {
            val l = q % LEVELS; pen.color = if (q < LEVELS) 0xFFFFFF else 0x0A0A0A; pen.alpha = if (l == LEVELS - 1) 255 else ((l + .5f) / LEVELS * 255).toInt(); pen.strokeWidth = step * 1.12f
            c.drawPoints(heap[q], 0, count[q], pen)
        }
        if (run < all) postInvalidateOnAnimation() else if (!over) { over = true; post(end) }
    }

    private companion object { const val LEVELS = 8 }
}
