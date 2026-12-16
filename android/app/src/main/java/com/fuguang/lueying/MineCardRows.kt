package com.fuguang.lueying

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/* 「我的」卡片首页的行：色块、左边方形图标、右边状态。 */

private val warm: Color get() = Skin.accent
private val warmInk: Color get() = Skin.onAccent

@Composable
internal fun MineRow(
    i: Int, t: Float, title: String, sub: String, onClick: () -> Unit,
    glyph: @Composable () -> Unit,
    subSlot: (@Composable () -> Unit)? = null,
    /** 「我的」第 1 级的样子（放在 [MineGroup] 里）：没有图标底块，行是直角的，由组来裁圆角；浮出的动画也交给组。 */
    flat: Boolean = false,
    trailing: @Composable () -> Unit,
) {
    if (flat) PressSurface(onClick, Modifier.fillMaxWidth(), shape = androidx.compose.ui.graphics.RectangleShape, fill = MineFill, pressedFill = if (MineFill == Skin.card) ShellBlock else ShellUp, pressScale = 1f, label = title) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.widthIn(min = 21.dp), contentAlignment = Alignment.Center) { glyph() }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Txt(title, Page.ink, 15.sp, maxLines = 1)
                if (subSlot != null) { Spacer(Modifier.height(1.dp)); subSlot() }
                else if (sub.isNotEmpty()) { Spacer(Modifier.height(1.dp)); Txt(sub, Page.muted, 12.5.sp, maxLines = 1) }
            }
            Spacer(Modifier.width(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) { trailing() }
        }
    }
    else PressSurface(onClick, Modifier.fillMaxWidth().mineRise(i, t), shape = RoundedCornerShape(16.dp), pressScale = .985f, label = title) {
        RowBody(title, sub, glyph, subSlot, trailing)
    }
}

/** 「我的」第 1 级里一行的底色：整页样式是卡色（页面是更深的底），悬浮卡片里是再亮一档的块。 */
internal val MineFill: Color get() = if (Skin.wholeCards && !Skin.frost) Skin.card else ShellBlock

/** 「我的」第 1 级的一组：一张连体卡，圆角 20dp，行与行之间留 2dp 的缝，组与组隔 22dp（原型 LnXTF6Swqfzztfc7AKrE5m）。 */
@Composable
internal fun MineGroup(i: Int, t: Float, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.padding(bottom = 22.dp).fillMaxWidth().mineRise(i, t).clip(RoundedCornerShape(20.dp)),
        verticalArrangement = Arrangement.spacedBy(2.dp), content = content,
    )
}

@Composable
private fun RowBody(title: String, sub: String, glyph: @Composable () -> Unit, subSlot: (@Composable () -> Unit)? = null, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).background(Skin.glyphFill, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) { glyph() }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Txt(title, Page.ink, 15.sp, maxLines = 1)
            // 小字只放状态；没有就整行只剩标题，不占一行空白
            if (subSlot != null) { Spacer(Modifier.height(3.dp)); subSlot() }
            else if (sub.isNotEmpty()) { Spacer(Modifier.height(3.dp)); Txt(sub, Page.muted, 12.sp, maxLines = 1) }
        }
        Spacer(Modifier.width(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) { trailing() }
    }
}

