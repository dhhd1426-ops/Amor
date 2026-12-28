package com.fuguang.lueying

import android.annotation.SuppressLint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/*
 * 聊天框的磨砂玻璃（原型 FYRULy5wyR3Hqd9QHPnvGL 的「原版补亮」）。
 * 框里只压一层 (30,34,42,.42)，四周压的是聊天页的暗加内容卡两层：壁纸亮的地方框比四周亮二十来级，透亮；
 * 壁纸暗到 40 左右两边算出来同色，框就看不见了。所以逐点算框比四周亮多少，够 18 级的不动，不够的抬到 18，
 * 抬的是同样的白，颜色不变；中间 10 级圆滑过渡，没有接缝。逐点算不用量壁纸明暗，键盘上下时不会忽明忽暗。
 * own、side：框里、四周各压完之后 = 壁纸 × a + rgb。
 */
private const val LIFT = """
uniform shader content;
uniform float4 own;
uniform float4 side;

half4 main(float2 xy) {
    float3 w = float3(content.eval(xy).rgb);
    float3 a = w * own.a + own.rgb;
    float gap = dot(a - (w * side.a + side.rgb), float3(0.299, 0.587, 0.114));
    float least = 18.0 / 255.0;
    float soft = 10.0 / 255.0;
    float h = max(soft - abs(gap - least), 0.0) / soft;
    float up = max(gap, least) + h * h * soft * 0.25 - gap;
    return half4(half3(clamp(a + float3(up), 0.0, 1.0)), 1.0);
}
"""

private val liftOk: Boolean by lazy { Build.VERSION.SDK_INT >= 33 && runCatching { RuntimeShader(LIFT) }.isSuccess }

/** 几层颜色依次压在壁纸上，合成「壁纸 × a + rgb」。 */
private fun pressed(layers: List<Color>): FloatArray {
    val o = floatArrayOf(0f, 0f, 0f, 1f)
    for (c in layers) {
        val k = 1f - c.alpha
        o[0] = o[0] * k + c.red * c.alpha
        o[1] = o[1] * k + c.green * c.alpha
        o[2] = o[2] * k + c.blue * c.alpha
        o[3] *= k
    }
    return o
}

@SuppressLint("NewApi")
private class InputLift {
    private val shader = RuntimeShader(LIFT)
    private var own = FloatArray(0)
    private var side = FloatArray(0)
    private var made: RenderEffect? = null

    /** 数没变就用上一次做好的，滚动时不每帧新建。 */
    fun at(own: FloatArray, side: FloatArray): RenderEffect {
        made?.let { if (own.contentEquals(this.own) && side.contentEquals(this.side)) return it }
        this.own = own
        this.side = side
        shader.setFloatUniform("own", own)
        shader.setFloatUniform("side", side)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect().also { made = it }
    }
}

/** 聊天框的底，外面先 clip 好形状。[held] 同 [holdWhile]，[card] 是内容卡升起来了多少（0 是新对话）。 */
@Composable
internal fun Modifier.inputGlass(held: () -> Boolean, blur: Dp, card: Float): Modifier {
    val fill = Skin.input(card)
    val haze = LocalHaze.current
    // 设置里把磨砂关到 0：直接压在页面上，提亮一层白，一样是 18 级左右
    if (Skin.frost && (haze == null || blur <= 0.dp)) return this.background(veil(.085f))
    if (!Skin.frost || haze == null || !liftOk) return this.holdWhile(held).glass(RectangleShape, blur, fill = fill, border = Color.Transparent)
    val lift = remember { InputLift() }
    val sheet = Skin.card
    val own = pressed(listOf(fill))
    val side = pressed(listOf(Skin.shade(.38f), sheet.copy(alpha = sheet.alpha * card.coerceIn(0f, 1f))))
    return this
        .holdWhile(held) { lift.at(own, side) }
        // haze 一时取不到背景时也有底，不会空掉
        .background(Page.ground)
        .hazeEffect(haze, HazeStyle(backgroundColor = Page.ground, tints = emptyList<HazeTint>(), blurRadius = blur, noiseFactor = 0f, fallbackTint = HazeTint(Color.Transparent)))
}
