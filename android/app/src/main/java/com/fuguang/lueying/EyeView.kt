package com.fuguang.lueying

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** 沙眼的样子：眉距、粗细、灵活、竖瞳还是圆瞳、瞳宽。默认值是用户在网页里最后一次存的。 */
internal data class EyeLook(val far: Int = 18, val fat: Int = 60, val live: Int = 80, val slit: Boolean = true, val wide: Int = 60)

/**
 * 会动的那只眼：自己眨、看手指、松手后往上往下各看一眼再回正、双击或长按出爱心。
 * 动作和网页原型同一套算法和数。没在动就不画，只留一个等下次眨眼的定时；[rest] 一叫就全停。
 */
@SuppressLint("ViewConstructor")
internal class EyeView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    var look = EyeLook()
        set(v) { val was = field; field = v; if (!love && was.slit != v.slit) turn(if (v.slit) SLIT else ROUND); kick() }
    /** 整只眼画多宽，像素。控件要比它大一圈，眉毛抬起来才不会被切。 */
    var size = 0f
        set(v) { field = v; invalidate() }

    private val shape = EyeShape()
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val heart = Path().apply { val h = EyeShape.HEART; moveTo(0f, 24f); for (i in 0 until 6) { val k = i * 6; cubicTo(h[k], h[k + 1], h[k + 2], h[k + 3], h[k + 4], h[k + 5]) }; close() }
    private val main = Handler(Looper.getMainLooper())

    private var live = false; private var running = false; private var last = 0L
    private var t = 0f; private var next = 1.6f; private val blinks = ArrayList<Float>(); private val swaps = ArrayList<Float>()
    private var kind = SLIT; private var then = -1
    private var love = false; private var loveEnd = 0f; private var beat = -9f
    private var gx = 0f; private var gy = 0f; private var vx = 0f; private var vy = 0f; private var tx = 0f; private var ty = 0f
    private var free = 9f; private var down = false; private val glance = ArrayList<FloatArray>()

    private val pace get() = look.live / 100f
    private val roll get() = .6f + .5f * pace

    init { gx = EyeShape.rest(.6f + .5f * .8f); tx = gx; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** 露面，从平时的样子开始。 */
    fun wake() { if (live) return; live = true; kind = if (look.slit) SLIT else ROUND; kick() }
    /** 藏起来：一帧都不画，也不定时。 */
    fun rest() {
        live = false; running = false; Choreographer.getInstance().removeFrameCallback(this); main.removeCallbacks(alarm); main.removeCallbacks(hold)
        down = false; love = false; then = -1; swaps.clear(); blinks.clear(); glance.clear(); beat = -9f; free = 9f; tapAt = 0L
        gx = EyeShape.rest(roll); tx = gx; gy = 0f; ty = 0f; vx = 0f; vy = 0f; next = t + 1.6f
    }
    override fun onDetachedFromWindow() { rest(); super.onDetachedFromWindow() }

    // —— 手指：给的是离眼睛多远（dp），和那边离屏幕边还有多远 ——
    private var tapAt = 0L; private var tapX = 0f; private var tapY = 0f; private var pressX = 0f; private var pressY = 0f
    private val hold = Runnable { heart() }
    fun touch(first: Boolean, dx: Float, dy: Float, w: Float, h: Float) {
        if (!live) return
        down = true; glance.clear(); tx = EyeShape.reach(dx, w, pace); ty = EyeShape.reach(dy, h, pace)
        if (first) {
            main.removeCallbacks(hold); val now = android.os.SystemClock.uptimeMillis(); pressX = dx; pressY = dy
            if (now - tapAt < 320 && hypot(dx - tapX, dy - tapY) < 40) { tapAt = 0; heart() } else { tapAt = now; tapX = dx; tapY = dy; main.postDelayed(hold, 480) }
        } else if (hypot(dx - pressX, dy - pressY) > 12) main.removeCallbacks(hold)
        kick()
    }
    fun lift() {
        main.removeCallbacks(hold); if (!down) return
        down = false; free = 0f; glance.clear(); val u = if (Random.nextBoolean()) -1f else 1f
        glance += floatArrayOf(.38f, -.4f + .8f * r(), u * (.8f + .2f * r())); glance += floatArrayOf(1.05f, -.8f + 1.1f * r(), -u * (.8f + .2f * r()))
        kick()
    }
    private fun r() = Random.nextFloat()

    // —— 眨眼：落得快、抬得慢；隔多久随机，偶尔连眨两下 ——
    fun blink(n: Int = 1) { blinks.clear(); blinks += t; if (n > 1) blinks += t + .34f; swaps.clear(); blinks.forEach { swaps += it + .115f }; next = t + 2.4f + 4.2f * r(); kick() }
    /** 换瞳孔：眨一下，闭着眼时换。 */
    private fun turn(k: Int) { if (!live) { kind = k; return }; then = k; blink() }
    /** 眨一下变爱心，跳两下，手松开后再眨一下变回来。 */
    private fun heart() { if (love || !live) return; love = true; loveEnd = t + 2.3f; turn(HEART); beat = t + .42f }
    private fun pump(k: Float) = if (k < 0 || k > .8f) 1f else 1 + .30f * max(0f, wave(k / .26f)) + (if (k > .34f) .22f * wave((k - .34f) / .30f) else 0f)
    private fun wave(k: Float) = sin(min(1f, k) * PI).toFloat()
    private fun ease(x: Float) = x * x * (3 - 2 * x)
    private fun shut(k: Float) = if (k < 0 || k > .40f) 0f else if (k < .10f) ease(k / .10f) else if (k < .135f) 1f else 1 - ease((k - .135f) / .265f)

    private fun step(dt: Float) {
        t += dt; var home = false
        if (!down) {
            free += dt
            while (glance.isNotEmpty() && free > glance[0][0]) { val g = glance.removeAt(0); tx = g[1]; ty = g[2] }
            if (love) { tx = 0f; ty = .05f }
            else if (free > 1.75f) { tx = EyeShape.rest(roll); ty = 0f; home = true }
        }
        // 眼珠像真眼那样跳过去：五十来毫秒到位，稍微冲过一点再稳住；没人碰了慢慢回正
        val w = if (home) 8f else 22 + 40 * pace; val z = if (home) 1f else .8f
        val n = ceil(dt / .004f).toInt().coerceAtLeast(1); val d = dt / n
        repeat(n) { vx += ((tx - gx) * w * w - 2 * z * w * vx) * d; vy += ((ty - gy) * w * w - 2 * z * w * vy) * d; gx += vx * d; gy += vy * d }
        if (love && t > loveEnd && !down) { love = false; turn(if (look.slit) SLIT else ROUND) }
        if (t > next && !love) blink(if (r() < .2f) 2 else 1)
        while (swaps.isNotEmpty() && t >= swaps[0]) { swaps.removeAt(0); if (then >= 0) { kind = then; then = -1 } }
    }
    private fun busy() = down || free < 1.8f || abs(vx) + abs(vy) > .002f || abs(tx - gx) + abs(ty - gy) > .002f || blinks.any { t - it < .42f } || love || t - beat < .85f

    private val alarm = Runnable { if (live && !running) { t = next + .001f; kick() } }
    private fun kick() { if (live && !running) { running = true; last = 0L; main.removeCallbacks(alarm); Choreographer.getInstance().postFrameCallback(this) } }
    override fun doFrame(now: Long) {
        if (!live) { running = false; return }
        step(if (last == 0L) 1 / 120f else ((now - last) / 1e9f).coerceIn(0f, .034f)); last = now
        invalidate()
        if (busy()) Choreographer.getInstance().postFrameCallback(this)
        else { running = false; main.removeCallbacks(alarm); main.postDelayed(alarm, (max(0f, next - t) * 1000).toLong()) }
    }

    override fun onDraw(c: Canvas) {
        if (size <= 0) return
        var s = 0f; for (b in blinks) s = max(s, shut(t - b))
        val open = (1 - s) * (1 - (if (gy > 0) .38f else .24f) * gy.coerceIn(-1f, 1f))   // 往下看眼皮跟着垂，往上看跟着抬
        val e = shape; e.set(open, gx, gy, look.far.toFloat(), look.fat / 100f, roll, look.wide.toFloat())
        val k = size / EyeShape.WIDE
        c.translate(width / 2f, height / 2f); c.scale(k, k); c.translate(-EyeShape.X0 - EyeShape.WIDE / 2, -EyeShape.Y0 - EyeShape.TALL / 2)
        c.drawPath(e.eye, white); c.drawPath(e.iris, black)
        if (kind == SLIT) c.drawPath(e.slit, white)
        c.drawPath(e.gap, black); c.drawPath(e.line, white); c.drawPath(e.lash, white); c.drawPath(e.brow, white)
        if (e.iris.isEmpty) return
        if (kind == ROUND && e.hr > 0) c.drawCircle(e.hx, e.hy, e.hr, white)
        if (kind == HEART) { val m = min(.62f, e.mk) * pump(t - beat); c.translate(e.mx, e.my); c.scale(m, m); c.drawPath(heart, white) }
    }

    private companion object { const val ROUND = 0; const val SLIT = 1; const val HEART = 2 }
}
