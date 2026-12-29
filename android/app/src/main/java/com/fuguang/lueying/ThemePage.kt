package com.fuguang.lueying

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 「我的 → 主题」：四行，每行一张小样；点了当场换，返回后那一行写着新名字。选了渐变，下面展开八套配色（ThemeGrad.kt）。 */
@Composable
internal fun ThemePage(onBack: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
        CardPageHead("主题", onBack = onBack)
        Spacer(Modifier.height(4.dp))
        Column(Modifier.spot("skin")) {
        Skin.options.forEach { o ->
            val on = Skin.id == o.id
            PressSurface(
                { if (!on) { Skin.set(o.id); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } },
                Modifier.fillMaxWidth().padding(bottom = 7.dp), shape = RoundedCornerShape(16.dp), pressScale = .985f, label = o.name,
            ) {
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ThemeMini(o.id, on)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Txt(o.name, Page.ink, 15.sp, maxLines = 1)
                        Spacer(Modifier.height(3.dp))
                        Txt(o.sub, Page.muted, 12.sp, maxLines = 1)
                    }
                    val k by animateFloatAsState(if (on) 1f else 0f, spring(.5f, 500f), label = "tk")
                    if (k > .01f) Box(Modifier.scale(k)) { DrawnCheck(SideWarm, 18.dp) }
                    Spacer(Modifier.width(6.dp))
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            Skin.grad,
            enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(320, easing = Curves.decel)) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240, 80)),
            exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(240, easing = Curves.accel)) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)),
        ) { Column { GradPalettes(); if (SandLook.bad.isNotEmpty()) DiagBox(SandLook.diag(androidx.compose.ui.platform.LocalContext.current)) } }
        }
        Txt("侧栏、悬浮卡片和聊天页跟着换。暗黑优雅、白色、渐变不放壁纸；看视频、浏览网页的地方一直是深色。", Page.muted.copy(alpha = .8f), 11.5.sp, Modifier.padding(horizontal = 8.dp, vertical = 8.dp), lineHeight = 19.sp)
        Column(Modifier.spot("card")) { CardSection() }
        SideSection()
        Column(Modifier.spot("icon")) { IconSection() }
        Spacer(Modifier.height(8.dp))
    }
}

/** 侧边栏拉开的样子（第 600 版）：原版 / 方块 / 内折，一行一张小样，点了下次拉开侧栏就是新的。 */
@Composable
private fun SideSection() {
    val haptic = LocalHapticFeedback.current
    Txt("侧边栏", Page.muted, 12.sp, Modifier.padding(start = 8.dp, top = 14.dp, bottom = 10.dp), spacing = ls(1f, 12f))
    listOf("flat" to ("原版" to "浮在聊天页上面"), "cube" to ("方块" to "两面像方块一样转过来"), "fold" to ("内折" to "两张悬浮卡片朝里斜着")).forEach { (id, t) ->
        val on = Skin.side == id
        PressSurface(
            { if (!on) { Skin.useSide(id); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } },
            Modifier.fillMaxWidth().padding(bottom = 7.dp), shape = RoundedCornerShape(16.dp), pressScale = .985f, label = t.first,
        ) {
            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                SideMini(id, on)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Txt(t.first, Page.ink, 15.sp, maxLines = 1)
                    Spacer(Modifier.height(3.dp))
                    Txt(t.second, Page.muted, 12.sp, maxLines = 1)
                }
                val k by animateFloatAsState(if (on) 1f else 0f, spring(.5f, 500f), label = "sck")
                if (k > .01f) Box(Modifier.scale(k)) { DrawnCheck(SideWarm, 18.dp) }
                Spacer(Modifier.width(6.dp))
            }
        }
    }
}

/** 小样：左边是侧栏那一面，右边是聊天页那一面。 */
@Composable
private fun SideMini(id: String, on: Boolean) {
    val ring by animateFloatAsState(if (on) 1f else 0f, label = "sring")
    Canvas(Modifier.size(60.dp).clip(RoundedCornerShape(13.dp))) {
        val u = size.width / 60f
        fun quad(c: Color, vararg xy: Float) {
            val path = androidx.compose.ui.graphics.Path()
            path.moveTo(xy[0] * u, xy[1] * u)
            var i = 2
            while (i < xy.size) { path.lineTo(xy[i] * u, xy[i + 1] * u); i += 2 }
            path.close()
            drawPath(path, c)
        }
        drawRect(Color(0xFF1C1D22))
        val near = Color(0xFF4A4D57)
        val far = Color(0xFF2E3037)
        when (id) {
            "cube" -> { quad(near, 5f, 15f, 32f, 8f, 32f, 52f, 5f, 45f); quad(far, 32f, 8f, 55f, 16f, 55f, 44f, 32f, 52f) }
            "fold" -> { quad(near, 5f, 8f, 28f, 15f, 28f, 45f, 5f, 52f); quad(far, 33f, 15f, 55f, 9f, 55f, 51f, 33f, 45f) }
            else -> {
                drawRect(far)
                drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .5f), Color.Transparent), startX = 28f * u, endX = 48f * u), topLeft = Offset(28f * u, 0f), size = Size(20f * u, size.height))
                drawRoundRect(near, topLeft = Offset(-20f * u, 0f), size = Size(54f * u, size.height), cornerRadius = CornerRadius(8f * u))
            }
        }
        if (ring > 0f) drawRoundRect(SideWarm.copy(alpha = ring), size = size, cornerRadius = CornerRadius(13.dp.toPx()), style = Stroke(2.5.dp.toPx()))
    }
}

/** 卡片样式（第 331 版）：整页（默认）/ 悬浮卡片，一行一张小样，点了当场换。 */
@Composable
private fun CardSection() {
    val haptic = LocalHapticFeedback.current
    Txt("卡片样式", Page.muted, 12.sp, Modifier.padding(start = 8.dp, top = 14.dp, bottom = 10.dp), spacing = ls(1f, 12f))
    listOf(true to ("整页" to "像手机页面，‹ 一级一级往回退"), false to ("悬浮卡片" to "浮在中间，↗ 能临时展开")).forEach { (whole, t) ->
        val on = Skin.wholeCards == whole
        PressSurface(
            { if (!on) { Skin.useWhole(whole); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } },
            Modifier.fillMaxWidth().padding(bottom = 7.dp), shape = RoundedCornerShape(16.dp), pressScale = .985f, label = t.first,
        ) {
            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CardMini(whole, on)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Txt(t.first, Page.ink, 15.sp, maxLines = 1)
                    Spacer(Modifier.height(3.dp))
                    Txt(t.second, Page.muted, 12.sp, maxLines = 1)
                }
                val k by animateFloatAsState(if (on) 1f else 0f, spring(.5f, 500f), label = "ck")
                if (k > .01f) Box(Modifier.scale(k)) { DrawnCheck(SideWarm, 18.dp) }
                Spacer(Modifier.width(6.dp))
            }
        }
    }
}

/** 整页：一整块铺满、顶上一道字；悬浮：深底中间一张小卡。 */
@Composable
private fun CardMini(whole: Boolean, on: Boolean) {
    val ring by animateFloatAsState(if (on) 1f else 0f, label = "cring")
    Canvas(Modifier.size(60.dp).clip(RoundedCornerShape(13.dp))) {
        val u = size.width / 60f
        drawRect(Color(0xFF1C1D22))
        if (whole) {
            drawRect(Color(0xFF34363E))
            drawRoundRect(Color(0xFF8A8D97), Offset(8 * u, 10 * u), Size(26 * u, 4 * u), CornerRadius(2 * u))
            listOf(20f, 30f, 40f).forEach { y -> drawRoundRect(Color(0xFF4A4D57), Offset(8 * u, y * u), Size(44 * u, 6 * u), CornerRadius(3 * u)) }
        } else {
            drawRoundRect(Color(0xFF34363E), Offset(9 * u, 11 * u), Size(42 * u, 38 * u), CornerRadius(7 * u))
            drawRoundRect(Color(0xFF8A8D97), Offset(14 * u, 16 * u), Size(18 * u, 3 * u), CornerRadius(1.5f * u))
            listOf(24f, 32f, 40f).forEach { y -> drawRoundRect(Color(0xFF4A4D57), Offset(14 * u, y * u), Size(32 * u, 4 * u), CornerRadius(2 * u)) }
        }
        if (ring > 0f) drawRoundRect(SideWarm.copy(alpha = ring), size = size, cornerRadius = CornerRadius(13.dp.toPx()), style = Stroke(2.5.dp.toPx()))
    }
}

/** 一张小样：左边侧栏、三道字、右下角新对话药丸；选中的外面一圈杏色。 */
@Composable
private fun ThemeMini(id: String, on: Boolean) {
    val ring by animateFloatAsState(if (on) 1f else 0f, label = "ring")
    val (ground, side, line, pill) = when (id) {
        Skin.DARK -> listOf(Brush.linearGradient(listOf(Color(0xFF0E0E0E), Color(0xFF0E0E0E))), Color(0xFF1A1A19), Color(0xFF4A4A4A), Color(0xFFF5F4EF))
        Skin.LIGHT -> listOf(Brush.linearGradient(listOf(Color(0xFFD9D8D2), Color(0xFFD9D8D2))), Color(0xFFF4F3EE), Color(0xFFB9B8B0), Color(0xFF151513))
        Skin.GRAD -> Grad.at(Skin.pal).let { g -> listOf(Brush.verticalGradient(listOf(g.a, g.b)), Color.White.copy(alpha = .55f), g.ink.copy(alpha = .35f), g.k) }
        else -> listOf(Brush.linearGradient(listOf(Color(0xFF6C4F5C), Color(0xFF2A3050), Color(0xFF5A4A40))), rgba(40, 40, 52, .55f), rgba(255, 255, 255, .35f), Color(0xFFF4F1EA))
    }
    Canvas(Modifier.size(60.dp).clip(RoundedCornerShape(13.dp))) {
        drawRect(ground as Brush)
        drawRect(side as Color, size = Size(size.width * .58f, size.height))
        val lw = 4.dp.toPx()
        listOf(.2f to .3f, .36f to .38f, .52f to .26f).forEach { (y, w) ->
            drawRoundRect(line as Color, Offset(size.width * .1f, size.height * y), Size(size.width * w, lw), CornerRadius(lw / 2))
        }
        drawRoundRect(pill as Color, Offset(size.width * .61f, size.height * .79f), Size(size.width * .3f, size.height * .12f), CornerRadius(size.height))
        if (ring > 0f) drawRoundRect(SideWarm.copy(alpha = ring), size = size, cornerRadius = CornerRadius(13.dp.toPx()), style = Stroke(2.5.dp.toPx()))
    }
}

/** 「主题」那一行的图标：一个半明半暗的圆。 */
@Composable
internal fun ThemeGlyph(c: Color) {
    Canvas(Modifier.size(18.dp)) {
        val r = size.minDimension / 2 - 1.dp.toPx()
        drawCircle(c, r, style = Stroke(1.5.dp.toPx()))
        drawArc(c, 90f, 180f, true, Offset(center.x - r, center.y - r), Size(r * 2, r * 2))
    }
}
