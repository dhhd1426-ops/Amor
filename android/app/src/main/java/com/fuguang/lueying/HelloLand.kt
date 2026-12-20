package com.fuguang.lueying

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 新对话正中那句问候：谁说的（Persona.id）、哪句、什么时候、画在哪儿。 */
class Greeting(val who: String, val text: String, val at: Long, val place: HelloAt)

/** 问候和手写标志在窗口里的位置。普通字段，不是状态：布局时写、绘制时读，不引起重组。 */
class HelloAt {
    var mark: Rect = Rect.Zero
    var line: Offset = Offset.Unspecified
    /** 问候的字号（sp）。 */
    var size: Float = 23f
}

/**
 * 你刚开口那一下（原型 EkuW1rM2ENvUpBxWmDmpHk）：正中的问候飞到对话最上面，成为她说的第一句。
 * 用在第一条回复的外框上：460ms 减速，字从衬线大字缩到正文大小，最后 28% 和正文交叉淡换；手写标志原地 200ms 淡掉。
 * 起点是 [ChatState.landing]，没有（打开旧对话、系统关了动画）就什么也不做。
 */
@Composable
internal fun Modifier.helloLand(chat: ChatState, to: TextStyle): Modifier {
    val from = chat.landing
    val still = Toy.still()
    val t = remember(from) { Animatable(0f) }
    LaunchedEffect(from) {
        if (from == null) return@LaunchedEffect
        if (!still) t.animateTo(1f, tween(MS, easing = LinearEasing))
        chat.landing = null
    }
    if (from == null || still || from.line == Offset.Unspecified) return this
    val text = chat.messages.firstOrNull()?.text.orEmpty()
    val measurer = rememberTextMeasurer()
    val lay = remember(from, text) {
        measurer.measure(text, TextStyle(color = Page.ink.copy(alpha = .94f), fontSize = from.size.sp, letterSpacing = (from.size * .02f).sp, fontFamily = FontFamily.Serif), maxLines = 1, softWrap = false)
    }
    // 外框在窗口里的位置；布局时写、同一帧绘制时读
    val home = remember(from) { arrayOf(Offset.Zero) }
    val accent = Skin.accent
    return this
        .onGloballyPositioned { home[0] = it.positionInWindow() }
        .drawWithContent {
            drawContent()
            val p = t.value
            if (p >= 1f) return@drawWithContent
            val u = 1f - p
            val e = 1f - u * u * u * u
            val s = 1f + (to.fontSize.value / from.size - 1f) * e
            // 落点：正文左边缩进 2dp，第一行的正中
            val end = Offset(2.dp.toPx(), (to.lineHeight.toPx() - lay.size.height * (to.fontSize.value / from.size)) / 2f)
            val at = (from.line - home[0]) * (1f - e) + end * e
            translate(at.x, at.y) { scale(s, s, pivot = Offset.Zero) { drawText(lay, alpha = 1f - swap(p)) } }
            val fade = 1f - p * MS / 200f
            if (fade > 0f && from.mark.width > 0f) {
                val k = from.mark.width / AmorInk.W
                translate(from.mark.left - home[0].x, from.mark.top - home[0].y) { scale(k, k, pivot = Offset.Zero) { drawPath(InkPlan.fill, accent, alpha = fade) } }
            }
        }
        .graphicsLayer { alpha = swap(t.value) }
}

private const val MS = 460

/** 大字换成正文的那一段：走到 72% 才开始。 */
private fun swap(p: Float): Float = ((p - .72f) / .28f).coerceIn(0f, 1f)
