package com.fuguang.lueying

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 语音页的底色，自己调（原型 LjayVufTprTdAYTbALBiK9 第 5 版）。字、按钮、状态色按底色深浅换到看得清：正文对比度 7，小字和彩字 4.6。
 * 存在 voice 这份设置里，备份会带上。
 */
internal object BallTone {
    val RICE = Color(0xFFEBE7DF)
    var bg by mutableStateOf(RICE); private set
    var dark by mutableStateOf(false); private set
    var ink by mutableStateOf(Color(0xFF2B2A2C)); private set
    var soft by mutableStateOf(Color(0xFF6A6562)); private set
    var teal by mutableStateOf(Color(0xFF00696B)); private set
    var red by mutableStateOf(Color(0xFFA11D22)); private set
    /** 你、在想、她 三种说话人的颜色。 */
    var who by mutableStateOf(listOf(Color(0xFF1E40BE), Color(0xFF00696B), Color(0xFFB0245C))); private set
    /** 在听、在想、在说、静音 的小圆点。 */
    var dot by mutableStateOf(listOf(Color(0xFF1E40BE), Color(0xFF00898B), Color(0xFFD8306C), Color(0xFF8D8783))); private set
    val fill get() = ink.copy(alpha = if (dark) .13f else .07f)
    val redFill get() = if (dark) Color(0xFFFF6060).copy(alpha = .16f) else Color(0xFFB22230).copy(alpha = .12f)

    // 手指在色板上的位置：淡色、亮色那头放得宽些，米白附近好微调
    var hue by mutableFloatStateOf(0f); private set
    var fx by mutableFloatStateOf(0f); private set
    var fy by mutableFloatStateOf(0f); private set
    private var app: Context? = null

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        set(Color(prefs()!!.getInt("bg", RICE.toArgb())), save = false)
    }
    private fun prefs() = app?.getSharedPreferences("voice", Context.MODE_PRIVATE)
    fun keep() { prefs()?.edit()?.putInt("bg", bg.toArgb())?.apply() }

    fun set(c: Color, save: Boolean = true) {
        val v = max(c.red, max(c.green, c.blue)); val d = v - min(c.red, min(c.green, c.blue))
        hue = if (d == 0f) 0f else (((when (v) { c.red -> (c.green - c.blue) / d; c.green -> 2 + (c.blue - c.red) / d; else -> 4 + (c.red - c.green) / d }) / 6 + 1) % 1f)
        fx = sqrt(if (v > 0f) d / v else 0f); fy = (1 - v).coerceAtLeast(0f).pow(1 / 1.5f)
        paint(c); if (save) keep()
    }
    fun pad(x: Float, y: Float) { fx = x.coerceIn(0f, 1f); fy = y.coerceIn(0f, 1f); paint(at(hue, fx, fy)) }
    fun turn(x: Float) { hue = x.coerceIn(0f, .9999f); paint(at(hue, fx, fy)) }

    fun at(h: Float, x: Float, y: Float): Color {
        val s = x * x; val v = 1 - y.pow(1.5f)
        fun f(n: Int): Float { val k = (n + h * 6) % 6; return (v - v * s * max(0f, min(k, min(4 - k, 1f)))).coerceIn(0f, 1f) }
        return Color(f(5), f(3), f(1))
    }
    private fun ratio(a: Color, b: Color): Float { val x = a.luminance(); val y = b.luminance(); return (max(x, y) + .05f) / (min(x, y) + .05f) }
    private fun mix(a: Color, b: Color, k: Float) = Color(a.red + (b.red - a.red) * k, a.green + (b.green - a.green) * k, a.blue + (b.blue - a.blue) * k)

    private fun paint(c: Color) {
        val dk = ratio(c, Color.White) > ratio(c, Color.Black); val pole = if (dk) Color.White else Color.Black
        // 往黑或白那头推，推到够清楚为止
        fun fit(v: Long, need: Float): Color { val a = Color(v); var k = 0f; while (k < 1f && ratio(mix(a, pole, k), c) < need) k += .04f; return mix(a, pole, min(1f, k)) }
        bg = c; dark = dk
        ink = fit(if (dk) 0xFFF3EFE9 else 0xFF2B2A2C, 7f); soft = fit(if (dk) 0xFFA39D97 else 0xFF6A6562, 4.6f)
        teal = fit(0xFF00696B, 4.6f); red = fit(0xFFA11D22, 5f)
        who = listOf(fit(0xFF1E40BE, 4.6f), fit(0xFF00696B, 4.6f), fit(0xFFB0245C, 4.6f))
        dot = listOf(fit(0xFF1E40BE, 3f), fit(0xFF00898B, 3f), fit(0xFFD8306C, 3f), fit(0xFF8D8783, 3f))
    }
}

private val RAIN = listOf(Color(0xFFE4407C), Color(0xFFE8AA00), Color(0xFF4CC850), Color(0xFF009698), Color(0xFF1E40BE), Color(0xFFA03CC8), Color(0xFFE4407C))

/** 顶栏那颗彩色圈，点开色板。 */
@Composable
internal fun ToneDot(onClick: () -> Unit, modifier: Modifier) {
    Pressable(onClick, modifier, label = "背景颜色") { p ->
        Canvas(Modifier.size(44.dp)) { drawCircle(Brush.sweepGradient(RAIN), (if (p) 14f else 15.5f) * density, style = Stroke(3 * density)) }
    }
}

/** 色板：左右是浓淡，上下是明暗，下面一条是色相。 */
@Composable
internal fun TonePad(shape: Shape, modifier: Modifier, foot: androidx.compose.ui.unit.Dp, onDone: () -> Unit) {
    val hue = BallTone.hue
    val field = remember(hue) {
        val px = IntArray(64 * 48) { BallTone.at(hue, (it % 64) / 63f, (it / 64) / 47f).toArgb() }
        Bitmap.createBitmap(px, 64, 48, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    val clip = remember { Path() }
    fun DrawScope.knob(x: Float, y: Float, c: Color) {
        drawCircle(Color.Black.copy(alpha = .22f), 15.5f * density, Offset(x, y + density)); drawCircle(Color.White, 14 * density, Offset(x, y)); drawCircle(c, 11 * density, Offset(x, y))
    }
    Column(modifier.background(Color(0xFF232327), shape).pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } }.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = foot)) {
        Canvas(Modifier.fillMaxWidth().height(128.dp).drag { x, y -> BallTone.pad(x, y) }) {
            clip.reset(); clip.addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(16 * density)))
            clipPath(clip) { drawImage(field, dstSize = IntSize(size.width.toInt() + 1, size.height.toInt() + 1), filterQuality = FilterQuality.Low) }
            knob(BallTone.fx * size.width, BallTone.fy * size.height, BallTone.bg)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(44.dp).drag { x, _ -> BallTone.turn(x) }) {
            val h = 16 * density
            drawRoundRect(Brush.horizontalGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)), Offset(0f, (size.height - h) / 2), Size(size.width, h), CornerRadius(h / 2))
            knob(BallTone.hue * size.width, size.height / 2, BallTone.at(BallTone.hue, 1f, 0f))
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (k in 0..1) Pressable({ if (k == 0) BallTone.set(BallTone.RICE) else onDone() }, Modifier.weight(1f), label = if (k == 0) "米白" else "好了") { p ->
                Box(Modifier.fillMaxWidth().height(46.dp).background((if (k == 0) Color(0xFF38383D) else Color(0xFFE9B48E)).copy(alpha = if (p) .8f else 1f), RoundedCornerShape(23.dp)), contentAlignment = Alignment.Center) {
                    Txt(if (k == 0) "米白" else "好了", if (k == 0) Color(0xFFF3EEE7) else Color(0xFF2A1D14), 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

/** 按下就跟手，松开才存。给的是 0 到 1 的位置。 */
private fun Modifier.drag(on: (Float, Float) -> Unit) = pointerInput(Unit) {
    awaitEachGesture {
        val d = awaitFirstDown(requireUnconsumed = false); d.consume(); on(d.position.x / size.width, d.position.y / size.height)
        while (true) {
            val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
            c.consume(); if (!c.pressed) break
            on(c.position.x / size.width, c.position.y / size.height)
        }
        BallTone.keep()
    }
}
