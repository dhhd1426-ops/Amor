package com.fuguang.lueying

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay

/** 每位助理一个颜色（按她在列表里的位置）。 */
private val Tints = listOf(
    Color(0xFFE9B48E), Color(0xFFB9C7A8), Color(0xFFA9B6CC), Color(0xFFD3A9B4), Color(0xFFC9BC97),
    Color(0xFF9CC4C4), Color(0xFFD99F86), Color(0xFFB7A6D3), Color(0xFFA3B98A), Color(0xFFD8C0A0),
)

internal fun tintOf(p: Persona): Color = Tints[(Memory.all.indexOf(p).coerceAtLeast(0)) % Tints.size]

@Composable
internal fun PersonaDot(p: Persona, size: Dp, shape: androidx.compose.ui.graphics.Shape = androidx.compose.foundation.shape.CircleShape) {
    AvatarFace(p.id, p.name.trim().take(1), androidx.compose.ui.graphics.SolidColor(tintOf(p)), size, shape = shape)
}

/** 「117 段对话 · 21 条记忆」。 */
internal fun personaMeta(history: ConvStore, p: Persona): String {
    val n = history.of(p.id).size
    return "${if (n == 0) "还没有对话" else "$n 段对话"} · ${if (p.items.isEmpty()) "还没有记忆" else "${p.items.size} 条记忆"}"
}

/** 侧栏顶上的名字：衬线大字，没有头像也没有箭头（照 Claude App 左上的字标）。点它，左边滑出助理栏。 */
@Composable
private fun NameChip(id: String) {
    Box(Modifier.padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)) {
        // 按人换，不按名字换：重名的两位之间切换也看得出来。往下选从下面上来，往上选从上面下来
        AnimatedContent(id, Modifier.widthIn(max = 220.dp), transitionSpec = {
            val d = railDir(initialState, targetState)
            ((fadeIn(tween(200, 40, Curves.standard)) + slideInVertically(tween(300, easing = Curves.decel)) { d * it / 3 }) togetherWith
                (fadeOut(tween(120)) + slideOutVertically(tween(150, easing = Curves.accel)) { -d * it / 4 })).using(SizeTransform(clip = false))
        }, label = "name") { who -> Txt(Memory.get(who)?.name.orEmpty(), Page.ink, 28.sp, spacing = 1.sp, family = androidx.compose.ui.text.font.FontFamily.Serif, weight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 1) }
    }
}

/** 在名单里往下换是 1，往上换是 -1。 */
internal fun railDir(from: String, to: String): Int =
    if (Memory.all.indexOfFirst { it.id == to } >= Memory.all.indexOfFirst { it.id == from }) 1 else -1

/**
 * 侧栏顶上那一行（原型 ChBsDZwEjEacuvAiE5Crk1）：只有名字，点它交给 [onName]（开关助理栏）。搜索在侧栏底下那一排（Menu.kt 的 SideFoot）。
 */
@Composable
internal fun AssistantTitle(onName: () -> Unit) {
    val now = Memory.get(SideRail.shownId) ?: Memory.active
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pressable(onName, label = "换助理，现在是 ${now.name}") { p ->
            Box(Modifier.background(if (p) veil(.05f) else Color.Transparent, RoundedCornerShape(14.dp))) { NameChip(now.id) }
        }
    }
}
