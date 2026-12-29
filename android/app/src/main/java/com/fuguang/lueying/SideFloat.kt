package com.fuguang.lueying

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/*
 * 侧栏「原版」：贴着左边、浮在聊天页上面的一层（原型 DamLchm9vzgHcDKsCStTvN 的「贴边 + 窄」）。
 * 前后关系靠四样：右边影子、右上右下两个圆角、一圈细亮边、聊天页往后退一点。压暗要轻（原来 .68 太黑，影子看不见）。
 */
internal object SideFloat {
    /** 宽度：屏宽的 56%；最窄留得下底下三颗，最宽 320dp。 */
    fun width(screen: Float) = (screen * .56f).coerceIn(214f, 320f)
    val Corner = 34.dp
    private val Reach = 72.dp

    /** 压暗聊天页的那一层。浅色主题的 scrim 自己打过折，这里给足。 */
    val dim: Color get() = Skin.scrim(if (Skin.light) .56f else .42f)

    /** 侧栏的底：比退到后面的聊天页亮一档。 */
    val fill: Color get() = when {
        Skin.frost -> rgba(48, 50, 57, .55f)
        Skin.grad -> Color.White.copy(alpha = .62f)
        Skin.light -> Color(0xFFFDFCFA)
        else -> Color(0xFF1C1C1B)
    }

    /** 聊天页往后退：拉到底缩到 94%、右移 10dp。 */
    fun Modifier.sideBack(q: () -> Float) = graphicsLayer {
        val k = q().coerceIn(0f, 1f)
        if (k <= .002f) return@graphicsLayer
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.7f, .5f)
        translationX = 10.dp.toPx() * k
        scaleX = 1f - .06f * k; scaleY = scaleX
    }

    /**
     * 右边的影子，画在侧栏外面，要挂在裁圆角之前。侧栏上下贴着屏幕边，影子只往右落，用一条渐变就够，不用每帧做模糊。
     * [k] 是影子多浓：收着、铺满整屏时是 0。
     */
    fun Modifier.sideShadow(k: () -> Float) = drawBehind {
        val a = k().coerceIn(0f, 1f) * (if (Skin.light) .24f else .62f)
        if (a <= .002f) return@drawBehind
        // 从圆角里面起，两个圆角让出来的那一小块也在影子里
        val from = size.width - Corner.toPx()
        val total = Corner.toPx() + Reach.toPx()
        val edge = Corner.toPx() / total
        fun at(t: Float) = edge + (1f - edge) * t
        fun ink(f: Float) = Color.Black.copy(alpha = a * f)
        drawRect(
            Brush.horizontalGradient(
                0f to ink(1f), edge to ink(1f), at(.12f) to ink(.7f), at(.3f) to ink(.4f), at(.55f) to ink(.15f), at(.8f) to ink(.03f), 1f to ink(0f),
                startX = from, endX = from + total,
            ),
            topLeft = Offset(from, 0f), size = Size(total, size.height),
        )
    }

    /** 右边两角的圆弧：铺满整屏（[wide] 到 1）时收成直角。 */
    fun Modifier.sideClip(wide: () -> Float) = graphicsLayer {
        shape = RoundedCornerShape(topEnd = Corner * (1f - wide().coerceIn(0f, 1f)), bottomEnd = Corner * (1f - wide().coerceIn(0f, 1f)))
        clip = true
    }

    /** 细亮边：上面亮、往下淡。左边那条推到外面去，被裁掉。 */
    fun Modifier.sideRim(wide: () -> Float) = drawWithContent {
        drawContent()
        val g = 1f - wide().coerceIn(0f, 1f)
        if (g <= .01f) return@drawWithContent
        val w = 1.dp.toPx(); val r = (Corner.toPx() * g - w / 2).coerceAtLeast(0f); val out = Corner.toPx() * 2
        val c = if (Skin.light) listOf(Color.White.copy(alpha = g), Color.White.copy(alpha = .6f * g))
        else listOf(Color.White.copy(alpha = .3f * g), Color.White.copy(alpha = .1f * g), Color.White.copy(alpha = .07f * g))
        drawRoundRect(
            Brush.verticalGradient(c), topLeft = Offset(-out, w / 2), size = Size(size.width + out - w / 2, size.height - w),
            cornerRadius = CornerRadius(r), style = Stroke(w),
        )
    }
}
