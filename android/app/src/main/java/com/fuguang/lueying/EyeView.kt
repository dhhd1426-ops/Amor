package com.fuguang.lueying

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** 沙眼的样子：眉距、粗细、灵活、竖瞳还是圆瞳、瞳宽；[pair] 左边再挨着一只镜像的，[gap] 两只隔多远（一只眼宽的百分之几）。默认值是用户在网页里最后一次存的。 */
internal data class EyeLook(val far: Int = 18, val fat: Int = 60, val live: Int = 80, val slit: Boolean = true, val wide: Int = 60, val pair: Boolean = true, val gap: Int = 150)

/** 这会儿是什么情形，玩法照它来。没有的那几样保持默认，眼睛就和没玩法时一样。 */
internal class EyeMood {
    var bat = 100; var plug = false
    /** 助理：0 没事，1 在想，2 在说。 */ var mind = 0
    /** 多困，0 到 1。 */ var night = 0f
    /** 亮度 0 到 100，50 是平常；-1 不管。 */ var lux = -1f
    /** 在下东西，0 到 100；-1 没有。 */ var prog = -1f
    /** rain、snow、sun，空的不管。 */ var sky = ""
    /** 1 放着歌，2 副歌。 */ var song = 0
    /** 在别的应用上头：慢悠悠的少画几帧，充电不再一呼一吸。 */ var lite = false
}

/**
 * 会动的那只眼：自己眨、看手指、松手后往上往下各看一眼再回正、双击或长按出爱心。
 * 动作和网页原型同一套算法和数，十七个玩法也是：一直在的看 [mood]，一下子的叫 [news]、[pet] 那几个。
 * 慢悠悠的那些（充电、下雨、听歌）一秒三十帧就够。没在动就不画，只留一个等下次眨眼的定时；[rest] 一叫就全停。
 */
@SuppressLint("ViewConstructor")
internal class EyeView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    var look = EyeLook()
        set(v) { val was = field; field = v; if (was.pair != v.pair) { act = -1; gx2 = gx; gy2 = gy; free = 1f; if (live) blink() }; if (!love && was.slit != v.slit) turn(if (v.slit) SLIT else ROUND); kick() }
    /** 整只眼画多宽，像素。控件要比它大一圈，眉毛抬起来才不会被切。 */
    var size = 0f
        set(v) { field = v; invalidate() }
    /** 设置里的预览：一对时缩到装得下。 */
    var fit = false
    private fun wide(w: Int) = if (fit && look.pair) min(size, w / (1.1f + look.gap / 100f)) else size
    /** 两只眼正中隔多远，像素；一只时是 0。 */
    fun span(w: Int = width) = if (look.pair) wide(w) * look.gap / 100f else 0f

    var mood = EyeMood()
    /** 情形变了，叫它看一眼。 */
    fun stir() = kick()
    /** 自己眨眼的时候叫一声，桌面那边借这一下看要不要犯困、偷看，不另外定时。 */
    var idle: (() -> Unit)? = null
    /** 双击、长按出来的是什么；过节会换。 */
    var charm = HEART

    /** 底下是浅色页面（状态栏的字也变黑了）：睫毛、眼线、眉毛换成黑的，眼白照旧。趁眨眼闭上的那一下换。 */
    var dark = false
        set(v) { if (field == v) return; field = v; if (live && visibility == VISIBLE) { if (blinks.none { t - it < .1f }) blink(); kick() } else ink(v) }
    private var inked = false
    private fun ink(v: Boolean) { inked = v; line.color = if (v) Color.BLACK else Color.WHITE; invalidate() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private val shape = EyeShape(); private val twin by lazy { EyeShape() }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val marks by lazy { listOf(EyeShape.HEART, EyeShape.STAR, EyeShape.FIRE, EyeShape.CAKE).map { PathParser().parsePathString(it).toPath().asAndroidPath() } }
    private val sea = Path(); private val wet = Path()
    private val main = Handler(Looper.getMainLooper())

    private var live = false; private var running = false; private var last = 0L
    private var t = 0f; private var next = 1.6f; private val blinks = ArrayList<Float>(); private val swaps = ArrayList<Float>()
    private var kind = SLIT; private var then = -1
    private var love = false; private var loveEnd = 0f; private var beat = -9f
    private var gx = 0f; private var gy = 0f; private var vx = 0f; private var vy = 0f; private var tx = 0f; private var ty = 0f
    private var free = 9f; private var down = false; private val glance = ArrayList<FloatArray>()

    // 玩法：哪一下是什么时候开始的，-9 是没有
    private var shock = -9f; private var peek = -9f; private var glow = -9f; private var frown = -9f; private var dizzy = -9f; private var ring = -9f
    private var wink = -9f; private var arch = -9f; private var aim = -9f; private var spin = -9f; private var caught = -9f; private var doze = -9f; private var sneak = -9f
    // 左边那只：看哪都按它自己的来，负是朝鼻梁。[duo] 是右眼皮、左眼皮、右眉、左眉各多加多少
    private var gx2 = 0f; private var gy2 = 0f; private var vx2 = 0f; private var vy2 = 0f; private var tx2 = 0f; private var ty2 = 0f
    private val eyed = floatArrayOf(9f, 9f, 0f, 0f); private val duo = floatArrayOf(1f, 1f, 0f, 0f); private val goal = FloatArray(8)
    private var act = -1; private var actAt = 0f
    private val pets = ArrayList<Float>(); private var spotX = 0f; private var spotY = 0f
    private var lid = 1f; private var lidTo = 1f; private var droop = 0f; private var puff = 0f; private var puffWas = 0f; private var wideNow = 60f; private var wideWas = 60f
    private var jolt = 0f; private var over = 0f; private var knit = 0f; private var hop = 0f; private var gone = 0f
    private class Flake(var x: Float, var y: Float, val r: Float, val to: Float, var v: Float, val p: Float) { var s = 0; var w = 0f }
    private val snow = ArrayList<Flake>(); private var rainAt = 0f

    private val pace get() = look.live / 100f
    private val roll get() = .6f + .5f * pace

    /** 没人碰时看哪。一对时更靠中间，不然像斗鸡眼。 */
    private fun home() = if (look.pair) REST else EyeShape.rest(roll)

    init { gx = home(); tx = gx; gx2 = gx; tx2 = gx; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** 露面，从平时的样子开始。 */
    fun wake() { if (live) return; live = true; if (inked != dark) ink(dark); kind = if (look.slit) SLIT else ROUND; wideNow = look.wide.toFloat(); wideWas = wideNow; rainAt = t; kick() }
    /** 藏起来：一帧都不画，也不定时。 */
    fun rest() {
        live = false; running = false; Choreographer.getInstance().removeFrameCallback(this); main.removeCallbacks(alarm); main.removeCallbacks(hold); main.removeCallbacks(calm)
        down = false; love = false; then = -1; swaps.clear(); blinks.clear(); glance.clear(); beat = -9f; free = 9f; tapAt = 0L
        shock = -9f; peek = -9f; glow = -9f; frown = -9f; dizzy = -9f; ring = -9f; wink = -9f; arch = -9f; aim = -9f; spin = -9f; caught = -9f; doze = -9f; sneak = -9f
        pets.clear(); snow.clear(); lid = 1f; lidTo = 1f; droop = 0f; puff = 0f; puffWas = 0f; jolt = 0f; over = 0f; knit = 0f; hop = 0f
        act = -1; gx = home(); tx = gx; gx2 = gx; tx2 = gx; gy2 = 0f; ty2 = 0f; vx2 = 0f; vy2 = 0f; duo[0] = 1f; duo[1] = 1f; duo[2] = 0f; duo[3] = 0f; gy = 0f; ty = 0f; vx = 0f; vy = 0f; t = 0f; next = 1.6f; rainAt = 0f   // 从头计时，不然几天下来秒数太大，小数不够用
    }
    override fun onDetachedFromWindow() { rest(); super.onDetachedFromWindow() }

    // —— 手指：给的是离眼睛多远（dp），和那边离屏幕边还有多远；[lx]、[lw] 是左边那只的，[all] 整块屏多宽 ——
    private var tapAt = 0L; private var tapX = 0f; private var tapY = 0f; private var pressX = 0f; private var pressY = 0f
    private val hold = Runnable { heart() }
    fun touch(first: Boolean, dx: Float, dy: Float, w: Float, h: Float, lx: Float = dx, lw: Float = w, all: Float = 400f) {
        if (!live) return
        if (first) poke()
        down = true; glance.clear(); tx = EyeShape.reach(dx, w, pace); ty = EyeShape.reach(dy, h, pace)
        if (look.pair) {
            // 两只各看各的；往中间凑多少看手指离得多近：近了对眼，远了一起斜过去
            val b = EyeShape.reach(lx, lw, pace); val c = (tx + b) / 2; val q = dy / (all * .55f); val v = (b - tx) / 2 / (1 + q * q)
            tx = c - v; tx2 = -(c + v); ty2 = ty; eyed[0] = tx; eyed[1] = ty; eyed[2] = tx2; eyed[3] = ty2
        }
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

    // —— 玩法里一下子的那些。时间都是秒，数都照网页 ——
    private fun hold(s: Float) { free = -s; glance.clear() }
    /** 被碰了：打瞌睡的惊醒，偷看的马上看别处。 */
    private fun poke() { if (doze >= 0) { doze = -9f; shock = t }; if (sneak >= 0) caught = t }
    /** 来消息：一睁、瞳孔一缩、眉毛一挑，往下瞟一眼；重要的人再眨成爱心。 */
    fun news(vip: Boolean) { if (!live) return; act = -1; if (doze >= 0) doze = -9f; shock = t; glance.clear(); if (!down) { tx = -.1f; ty = -.2f }; free = -.42f; glance += floatArrayOf(-.12f, -.25f, 1f); if (vip) peek = t + .62f; kick() }
    /** 摸一下：眯起来享受，两秒半里摸到第四下翻白眼。 */
    fun pet() { if (!live) return; act = -1; poke(); pets.removeAll { t - it >= 2.5f }; pets += t; if (pets.size >= 4 && t - spin > 2) { spin = t; pets.clear() }; free = 0f; glance.clear(); kick() }
    fun dizzy() { if (!live) return; act = -1; doze = -9f; sneak = -9f; dizzy = t; hold(1.5f); kick() }
    fun plugged() { if (!live) return; shock = t - .1f; blink(if (mood.bat >= 100) 2 else 1) }
    fun linked() { if (!live) return; act = -1; glow = t; shock = t; frown = -9f; kick() }
    fun cut() { if (!live) return; act = -1; frown = t; hold(.6f); kick() }
    fun ring() { if (!live) return; act = -1; doze = -9f; sneak = -9f; ring = t; hold(2f); kick() }
    fun wink() { if (!live) return; if (look.pair) { play(WINK); return }; wink = t; free = .2f; glance.clear(); kick() }
    fun arch() { if (!live) return; act = -1; arch = t; free = .2f; glance.clear(); kick() }
    fun doze() { if (!live) return; act = -1; doze = t; kick() }
    fun sneak() { if (!live) return; act = -1; sneak = t; caught = -9f; kick() }
    /** 一对才有的戏。 */
    fun play(k: Int) { if (!live || !look.pair || down || love) return; act = k; actAt = t; doze = -9f; sneak = -9f; glance.clear(); free = 1f; kick() }
    /** 答完了：眨一下，看你一眼再回去。 */
    fun done() { if (!live) return; blink(); free = .9f; glance.clear(); glance += floatArrayOf(.9f, 0f, .05f) }
    /** 点了个图标：手松开了还盯着那儿一小会儿。 */
    fun aim() { if (!live || !down || love) return; main.removeCallbacks(hold); down = false; spotX = tx; spotY = ty; aim = t; hold(.2f); kick() }
    private fun pop(k: Float) = if (k < 0 || k > .62f) 0f else if (k < .07f) ease(k / .07f) else if (k < .3f) 1f else 1 - ease((k - .3f) / .32f)
    private fun tired() = if (mood.plug) 0f else max(0f, (20 - mood.bat) / 20f)
    /** 鼓点：自带的节奏，不是从歌里听出来的。 */
    private fun drum(): Float { val p = t * (if (mood.song == 2) 2.13f else 1.9f) % 1; return if (p < .12f) ease(p / .12f) else exp(-(p - .12f) * 6) }
    private fun near(v: Float, to: Float, k: Float) = v + (to - v) * (1 - exp(-gone * k))
    private fun inOut(q: Float, a: Float, from: Float, b: Float) = ease(min(1f, q / a)) * (1 - ease(((q - from) / b).coerceIn(0f, 1f)))

    // —— 眨眼：落得快、抬得慢；隔多久随机，偶尔连眨两下 ——
    fun blink(n: Int = 1) { blinks.clear(); blinks += t; if (n > 1) blinks += t + .34f; swaps.clear(); blinks.forEach { swaps += it + .115f }; next = t + 2.4f + 4.2f * r(); kick() }
    /** 换瞳孔：眨一下，闭着眼时换。 */
    private fun turn(k: Int) { if (!live) { kind = k; return }; then = k; blink() }
    /** 眨一下变爱心，跳两下，手松开后再眨一下变回来。 */
    private fun heart() = show(charm)
    fun show(k: Int) { if (love || !live) return; love = true; aim = -9f; loveEnd = t + when (k) { STAR -> 2.8f; FIRE -> 4f; CAKE -> 3.4f; else -> 2.3f }; turn(k); beat = t + .42f }
    private fun pump(k: Float) = if (k < 0 || k > .8f) 1f else 1 + .30f * max(0f, wave(k / .26f)) + (if (k > .34f) .22f * wave((k - .34f) / .30f) else 0f)
    private fun wave(k: Float) = sin(min(1f, k) * PI).toFloat()
    private fun ease(x: Float) = x * x * (3 - 2 * x)
    private fun shut(k: Float) = if (k < 0 || k > .40f) 0f else if (k < .10f) ease(k / .10f) else if (k < .135f) 1f else 1 - ease((k - .135f) / .265f)

    /** 这会儿眼皮该开多少、眼睛该看哪；手指在的时候眼睛归手指。 */
    private fun feel() {
        val m = mood; var k = 8f; var l = 1 - .40f * m.night
        if (m.night > 0 && !down && free > 1.75f && m.mind == 0) ty = .4f * m.night
        if (doze >= 0 && t - doze > 13.2f) doze = -9f
        if (doze >= 0 && !down) {
            val q = (t - doze) % 4.4f; val f = q < 3.2f
            l = if (f) l * (1 - .94f * ease(q / 3.2f)) else if (q < 3.5f) .62f else .62f - .1f * (q - 3.5f); k = if (f) 9f else 26f; tx = -.3f; ty = if (f) .3f + .7f * ease(q / 3.2f) else .1f
        }
        if (pets.isNotEmpty() && t - pets.last() < 1 && t - spin > 1.6f) { l = .36f; k = 13f; if (!down) { tx = -.1f; ty = .25f } }
        var q = t - spin; over = near(over, if (q > .15f && q < 1.25f) 1f else 0f, 14f)
        if (q < 1.6f) { l = .92f; k = 12f; if (!down) { tx = if (q < .3f) -.7f else if (q < 1.25f) .15f else 0f; ty = if (q < .15f || q >= 1.25f) 0f else -1f } }
        q = t - dizzy
        if (q < 2.9f) {
            val a = if (q < 1.9f) 1 - .35f * q / 1.9f else .65f * exp(-(q - 1.9f) * 3); val w = if (q < 1.9f) 12.5f * q - 1.6f * q * q else 18 + 9 * (q - 1.9f)
            l = .8f + .12f * sin(q * 9); if (!down) { tx = .75f * a * cos(w); ty = .95f * a * sin(w) }; if (q > 2.8f) { dizzy = -9f; blink(2) }
        }
        if (sneak >= 0) {
            q = t - caught
            if (q < 1.5f) { l = 1.06f; k = 16f; tx = .7f; ty = -.75f + .12f * sin(q * 5) }
            else if (caught > sneak || t - sneak > 7.2f) sneak = -9f
            else if (!down) { q = (t - sneak) % 3.6f; val f = q < 1.4f; l = if (f) .2f else .44f; k = 7f; tx = if (f) -.8f else 0f; ty = if (f) .5f else .15f }
        }
        val f = t - frown < 1.7f; knit = near(knit, if (f) 1f else 0f, if (f) 14f else 5f); if (f) { l *= .7f; if (!down) { tx = -.1f; ty = .1f } }
        // 天气、眼神、到点、听歌、图标
        var n = 1f; var b = 0f; val wi = t - wink; val ar = t - arch; val ri = t - ring; val ai = t - aim
        if (m.sky == "sun") n = .5f
        if (wi < 1.4f) { n *= 1 - inOut(wi, .28f, .62f, .5f); b -= 10 * n; if (!down) { tx = .35f; ty = .1f } }
        if (ar < 1.4f) { val p = inOut(ar, .16f, 1f, .35f); b += 26 * p; n *= 1 - .22f * p; if (!down) { tx = .15f; ty = .05f } }
        if (ri < 3.2f) { if (!down) { tx = 0f; ty = .12f }; n *= 1.1f; b += 8; if (blinks.none { t - it < .44f }) { blinks.clear(); blinks += t } }
        if (love && !down) { tx = 0f; ty = .05f }
        if (ai < .75f && !down) { tx = spotX; ty = spotY; if (ai < .5f) n *= .86f }
        if (m.song > 0) { val d = drum(); val hi = m.song == 2; n *= 1 - (if (hi) .10f else .2f) * d; if (hi) b += 12 * d; if (!down && free > 1.75f && !love) { tx = .12f + .3f * sin(t * 1.5f); ty = .12f * d - .05f } }
        if (n != 1f) k = max(k, 30f)
        l *= n; hop = near(hop, b, 22f); lidTo = l; lid = near(lid, l, k)
    }
    private fun part(q: Float, a: Float, b: Float) = ease(((q - a) / (b - a)).coerceIn(0f, 1f))
    /** 演到第 [q] 秒：[goal] 里依次是右眼皮、左眼皮、右眉、左眉、右眼左眼往哪看（横、横、竖、竖）。演完回 false。数都照网页。 */
    private fun scene(q: Float): Boolean {
        fun put(vararg v: Float) = v.copyInto(goal)
        when (act) {
            CROSS -> { if (q > 2.3f) return false; val k = part(q, 0f, .35f); val j = if (q > 1.1f) .05f * sin(q * 34) * min(1f, (q - 1.1f) * 3) else 0f; put(1.05f, 1.05f, 10 * k, 10 * k, -k + j, -k - j, .12f, .12f) }
            WINK -> { if (q > 1.5f) return false; val k = inOut(q, .13f, .55f, .32f); put(1 - .97f * k, 1 - .1f * k, -12 * k, 16 * k, -.1f, -.2f, .05f, .05f) }
            DOUBT -> { if (q > 3.2f) return false; val k = inOut(q, .3f, 2.7f, .4f); val x = if (q < 1.3f) 0f else .55f * part(q, 1.3f, 1.5f) * (if (q < 2.2f) 1f else -.2f); put(1 - .56f * k, 1 + .08f * k, -20 * k, 34 * k, -.15f + x, -.15f - x, .05f, .05f) }
            else -> {
                if (q > 7.2f) return false
                val r = if (q < 2.6f) 1 - .68f * part(q, .6f, 2.5f) else if (q < 4.3f) .86f - .62f * part(q, 2.75f, 4.2f) else if (q < 6.1f) .7f - .67f * part(q, 4.45f, 5.9f) else if (q < 6.5f) .03f else .03f + 1.02f * part(q, 6.5f, 6.6f)
                val l = if (q < 6.55f) 1 - .96f * part(q, .2f, 1.7f) else .04f + 1.01f * part(q, 6.55f, 6.7f)
                put(r, l, if (q > 2.6f && q < 3 || q > 4.3f && q < 4.7f) 14f else -6f, -10f, -.2f, -.2f, .5f, .6f)
            }
        }
        return true
    }
    /** 电量低于两成，左边那只先一点点合上，右边的硬撑着。 */
    private fun shy() = 1 - .97f * tired()
    /** 左边那只看哪、两只各演什么。 */
    private fun duet() {
        if (tx == eyed[0] && ty == eyed[1]) { tx2 = eyed[2]; ty2 = eyed[3] } else if (tx == REST) { tx2 = REST; ty2 = ty } else { tx2 = -tx; ty2 = ty }
        if (love) { tx = -.25f; tx2 = -.25f }
        goal[0] = 1f; goal[1] = 1f; goal[2] = 0f; goal[3] = 0f; val fast = act >= 0
        if (fast) {
            val was = act
            if (!down && scene(t - actAt)) { blinks.removeAll { it >= actAt }; tx = goal[4]; tx2 = goal[5]; ty = goal[6]; ty2 = goal[7]; next = t + 1.6f; free = 1f }
            else { act = -1; goal[0] = 1f; goal[1] = 1f; goal[2] = 0f; goal[3] = 0f; if (was == CROSS && !down) blink(2); if (was == NOD) shock = t }
        }
        goal[1] *= shy(); goal[3] -= 14 * tired()
        for (i in 0..3) duo[i] = near(duo[i], goal[i], if (fast) 34f else 12f)
    }
    private fun special() = act >= 0 ||  doze >= 0 || sneak >= 0 || t - dizzy < 2.9f || t - spin < 1.6f || t - frown < 1.7f || mood.song > 0 || t - wink < 1.4f || t - arch < 1.4f || t - ring < 3.2f || t - aim < .75f || love

    private fun step(dt: Float) {
        t += dt; gone = dt; var home = false; val m = mood
        if (!down) {
            free += dt
            while (glance.isNotEmpty() && free > glance[0][0]) { val g = glance.removeAt(0); tx = g[1]; ty = g[2] }
            if (love) { tx = 0f; ty = .05f }
            else if (free > 1.75f) {
                tx = home(); ty = 0f; home = true
                if (m.mind == 1) { tx = .1f + .55f * sin(t * 1.1f); ty = -.86f + .1f * sin(t * 2.3f) } else if (m.mind == 2) { tx = 0f; ty = .06f * sin(t * 5.2f) } else ty = .45f * tired()
            }
        }
        feel(); if (look.pair) duet(); if (special()) home = false
        // 眼珠像真眼那样跳过去：五十来毫秒到位，稍微冲过一点再稳住；没人碰了慢慢回正
        val w = if (home) 8f else 22 + 40 * pace; val z = if (home) 1f else .8f
        val n = ceil(dt / .004f).toInt().coerceAtLeast(1); val d = dt / n
        repeat(n) { vx += ((tx - gx) * w * w - 2 * z * w * vx) * d; vy += ((ty - gy) * w * w - 2 * z * w * vy) * d; gx += vx * d; gy += vy * d }
        // 左边那只慢一点点，两只不完全同步才像活的
        if (look.pair) { val u = w * .92f; repeat(n) { vx2 += ((tx2 - gx2) * u * u - 2 * z * u * vx2) * d; vy2 += ((ty2 - gy2) * u * u - 2 * z * u * vy2) * d; gx2 += vx2 * d; gy2 += vy2 * d } }
        if (love && t > loveEnd && !down) { love = false; turn(if (look.slit) SLIT else ROUND) }
        if (t > next && !love) { blink(if (r() < .2f) 2 else 1); idle?.invoke() }
        while (swaps.isNotEmpty() && t >= swaps[0]) { swaps.removeAt(0); if (inked != dark) ink(dark); if (then >= 0) { kind = then; then = -1 } }
        if (peek > 0 && t >= peek) { peek = -9f; show(HEART) }
        droop = near(droop, .46f * tired(), 5f); jolt = pop(t - shock)
        // 瞳孔：暗处、充着电、在说话、副歌放大，亮处、大太阳收成线
        val w0 = look.wide.toFloat(); val full = if (m.plug) m.bat / 100f else 0f; val hum = if (m.bat < 100 && !m.lite) sin(t * 2.4f) else 0f
        val lux = if (m.lux < 0) 0f else (50 - m.lux) / 50; val base = if (lux > 0) w0 + (150 - w0) * lux else w0 + (w0 - 12) * lux
        wideWas = wideNow; puffWas = puff; puff = near(puff, .09f * lux + full * (.10f + .012f * hum) + (if (m.mind == 2) .03f else 0f), 4f)
        wideNow = near(wideNow, (base + (150 - base) * full * (.92f + .08f * hum)) * (if (m.mind == 2) 1.25f else if (m.mind == 1) .7f else 1f) * (if (m.sky == "sun") .3f else if (m.song == 2) 1.7f + .5f * drum() else 1f), if (m.song == 2) 20f else 6f)
        if (m.sky == "snow" || snow.isNotEmpty()) fall(dt)
    }

    /** 雪：落到睫毛上积着，一眨眼抖掉些。 */
    private fun fall(dt: Float) {
        val on = mood.sky == "snow"
        if (on && snow.size < 46 && r() < dt * 13) { val u = r(); snow += Flake(-140 + 230 * u, -150 - 30 * r(), 2 + 3 * r(), -32 - 38 * sin(PI.toFloat() * min(1f, u * 1.12f + .03f)) + 7 * r(), 44 + 26 * r(), r() * 6) }
        val shake = blinks.any { t - it > .08f && t - it < .16f }
        for (f in snow) when (f.s) {
            0 -> { f.y += f.v * dt; f.x += sin(t * 2 + f.p) * 9 * dt; if (f.y >= f.to) f.s = 1 }
            1 -> if (shake && r() < .5f || !on) { f.s = 2; f.v = -20 - 30 * r(); f.w = -30 + 60 * r() }
            else -> { f.v += 240 * dt; f.y += f.v * dt; f.x += f.w * dt }
        }
        snow.removeAll { it.y >= 150 }
    }
    /** 一下子的动作在演，要一帧不落。 */
    private fun quick() = act >= 0 || down || free < 1.8f || blinks.any { t - it < .46f } || love || t - beat < .85f || t - shock < .7f || peek > 0 || t - glow < .7f || t - frown < 1.8f || t - dizzy < 2.9f || t - spin < 1.7f ||
        t - ring < 3.4f || t - wink < 1.5f || t - arch < 1.5f || t - aim < .9f || pets.isNotEmpty() && t - pets.last() < 1.1f
    /** 一直在慢慢动的。 */
    private fun slow() = mood.plug && mood.bat < 100 && !mood.lite || mood.mind > 0 || mood.song > 0 || mood.sky == "rain" || snow.isNotEmpty() || mood.sky == "snow" || mood.prog in 0f..99.9f || doze >= 0 || sneak >= 0
    /** 还没停稳。 */
    private fun settling() = abs(vx) + abs(vy) > .002f || abs(tx - gx) + abs(ty - gy) > .002f || abs(droop - .46f * tired()) > .002f || abs(wideNow - wideWas) + abs(puff - puffWas) * 99 > .05f || abs(hop) > .05f || abs(lid - lidTo) > .002f || knit > .01f || over > .01f ||
        look.pair && (abs(vx2) + abs(vy2) > .002f || abs(tx2 - gx2) + abs(ty2 - gy2) > .002f || abs(duo[0] - 1) + abs(duo[1] - shy()) > .004f || abs(duo[2]) + abs(duo[3] + 14 * tired()) > .2f)

    private val alarm = Runnable { if (live && !running) { t = next + .001f; kick() } }
    private fun kick() { if (live && !running) { running = true; last = 0L; main.removeCallbacks(alarm); Choreographer.getInstance().postFrameCallback(this) } }
    override fun doFrame(now: Long) {
        if (!live) { running = false; return }
        step(if (last == 0L) 1 / 120f else ((now - last) / 1e9f).coerceIn(0f, .1f)); last = now; if (!live) return
        invalidate()
        if (quick()) Choreographer.getInstance().postFrameCallback(this)
        else if (slow()) Choreographer.getInstance().postFrameCallbackDelayed(this, if (mood.lite) 60 else 26)
        else if (settling()) Choreographer.getInstance().postFrameCallback(this)
        else { running = false; main.removeCallbacks(alarm); main.postDelayed(alarm, (max(0f, next - t) * 1000).toLong()) }
    }

    override fun onDraw(c: Canvas) = paint(c, width, height)

    /** 这一刻的样子画成一张图，散成沙用。 */
    fun snap(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { paint(Canvas(it), w, h) }

    private fun paint(c: Canvas, w: Int, h: Int) {
        if (size <= 0) return
        val g = span(w) / 2
        c.save(); c.translate(w / 2f + g, h / 2f); one(c, wide(w), false); c.restore()
        if (look.pair) { c.save(); c.translate(w / 2f - g, h / 2f); c.scale(-1f, 1f); one(c, wide(w), true); c.restore() }
    }

    /** 画一只，原点在它正中。[left] 是左边那只，画布已经翻过来了。 */
    private fun one(c: Canvas, size: Float, left: Boolean) {
        val gx = if (left) gx2 else gx; val gy = if (left) gy2 else gy; val pair = look.pair
        var s = 0f; for (b in blinks) s = max(s, shut(t - b - if (left) .028f else 0f))
        val open = (1 - s) * (1 - droop) * lid * (1 + .2f * jolt) * (1 - (if (gy > 0) .38f else .24f) * gy.coerceIn(-1f, 1f)) * (if (!pair) 1f else if (left) duo[1] else duo[0])   // 往下看眼皮跟着垂，往上看跟着抬
        val e = if (left) twin else shape; e.set(open, gx, gy, look.far + 30 * jolt - 14 * droop - 8 * (1 - min(1f, lid)) - 15 * knit + hop + (if (!pair) 0f else if (left) duo[3] else duo[2]), look.fat / 100f, roll, wideNow * (1 - .55f * jolt), puff - .05f * jolt, over)
        val k = size / EyeShape.WIDE
        c.scale(k, k); c.translate(-EyeShape.X0 - EyeShape.WIDE / 2, -EyeShape.Y0 - EyeShape.TALL / 2)
        val lit = pop(t - glow); if (lit > 0) { white.setShadowLayer(26 * lit, 0f, 0f, Color.WHITE); line.setShadowLayer(26 * lit, 0f, 0f, line.color) }
        // 在下东西时眼白淡下去，像水一样从下往上涨满
        val p = mood.prog
        if (p > 0 && p < 100) {
            white.alpha = 66; c.drawPath(e.eye, white); white.alpha = 255
            val y = 49 - 80 * p / 100; sea.rewind(); sea.moveTo(-215f, 80f)
            for (i in 0..30) { val x = -215 + i * 10.5f; sea.lineTo(x, y + 2.6f * sin(x * .05f + t * 3.4f) + 1.4f * sin(x * .11f - t * 2.2f)) }
            sea.lineTo(100f, 80f); sea.close(); c.save(); c.clipPath(sea); c.drawPath(e.eye, white); c.restore()
        } else c.drawPath(e.eye, white)
        c.drawPath(e.iris, black)
        if (kind == SLIT) c.drawPath(e.slit, white)
        c.drawPath(e.gap, black); c.drawPath(e.line, line); c.drawPath(e.lash, line)
        c.save(); c.rotate(-9 * knit, 60f, -90f); c.drawPath(e.brow, line); c.restore()
        if (lit > 0) { white.clearShadowLayer(); line.clearShadowLayer() }
        if (mood.sky == "rain") tear(c)
        for (f in snow) c.drawCircle(f.x, f.y, f.r, line)
        if (e.iris.isEmpty) return
        if (kind == ROUND && e.hr > 0) c.drawCircle(e.hx, e.hy, e.hr, white)
        if (kind >= HEART) {
            val m = min(.62f, e.mk) * pump(t - beat); c.translate(e.mx, e.my); c.scale(m, m)
            if (kind == FIRE) { val q = t - beat; c.rotate(q * 40); val z = .55f + .45f * min(1f, max(0f, q % .9f) / .3f); c.scale(z, z) }
            c.drawPath(marks[kind - HEART], white)
        }
    }

    /** 眼角滚下来的一滴泪。 */
    private fun tear(c: Canvas) {
        val p = (t - rainAt) % 2.8f; val f = max(0f, p - 1.1f); val y = 54 + 4 * min(1f, p / 1.1f) + 150 * f * f; val x = -186f
        val r = 9 * ease(min(1f, p / 1.1f)) * (if (f > .75f) max(0f, 1 - (f - .75f) * 5) else 1f); val l = 1.9f + min(1.2f, f * 2.2f); if (r < .4f) return
        wet.rewind(); wet.moveTo(x, y - r * l); wet.cubicTo(x + r * .35f, y - r * .9f, x + r, y - r * .35f, x + r, y); wet.arcTo(x - r, y - r, x + r, y + r, 0f, 180f, false)
        wet.cubicTo(x - r, y - r * .35f, x - r * .35f, y - r * .9f, x, y - r * l); wet.close(); c.drawPath(wet, line)
    }

    /** 设置里点一个玩法，当场演一遍。 */
    fun demo(n: String) {
        val m = EyeMood(); mood = m; main.removeCallbacks(calm)
        when (n) {
            "电量" -> m.bat = 4; "消息" -> news(true); "助理" -> m.mind = 1; "会困" -> { m.night = 1f; doze() }; "看光" -> m.lux = 0f; "摸它" -> { pet(); pet(); pet(); pet() }; "摇晕" -> dizzy(); "偷看" -> sneak()
            "双机" -> linked(); "进度" -> m.prog = 55f; "天气" -> { m.sky = "rain"; rainAt = t }; "到点" -> ring(); "听歌" -> m.song = 2; "养熟" -> wink(); "节日" -> show(FIRE)
            "对眼" -> play(CROSS); "媚眼" -> play(WINK); "怀疑" -> play(DOUBT); "硬撑" -> play(NOD); else -> blink(2)
        }
        kick(); main.postDelayed(calm, if (n == "硬撑") 7400 else if (n == "会困") 5200 else 3600)
    }
    private val calm = Runnable { mood = EyeMood(); doze = -9f; sneak = -9f; kick() }

    companion object { private const val ROUND = 0; private const val SLIT = 1; const val HEART = 2; const val STAR = 3; const val FIRE = 4; const val CAKE = 5
        const val CROSS = 0; const val WINK = 1; const val DOUBT = 2; const val NOD = 3; private const val REST = -.3f }
}
