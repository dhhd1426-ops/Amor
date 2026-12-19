package com.fuguang.lueying

import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import kotlinx.coroutines.launch
import kotlin.math.exp

/* 内置浏览器的标签页：底栏的按钮，和整屏的一叠小卡片（清单最早的原型是 7hcd5T5yMWtZvoJYsrhmra 的底部清单，后来换成叠卡）。 */

private val TabWarm = Color(0xFFE9B48E)
private val TabSheetFill = Color(0xFF1F232A)
private val tabsIc = Ic("M6.5 7.5h7a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3h-7a3 3 0 0 1-3-3v-7a3 3 0 0 1 3-3ZM8 3.8h9.2a3 3 0 0 1 3 3V16")
private val tabCloseIc = Ic("M6 6 18 18M6 18 18 6")
private val tabPlusIc = Ic("M12 5v14M5 12h14")
private val tabBackIc = Ic("M14.5 6l-6 6 6 6")
private val tabGlobeIc = Ic("M3.5 12h17M12 3.5c3 3 3 14 0 17M12 3.5c-3 3-3 14 0 17", circles = listOf(floatArrayOf(12f, 12f, 8.5f)))

/** 底栏上的标签页按钮：叠着的方框里写着开了几个；数目变了数字弹一下。 */
@Composable
internal fun TabsButton(count: Int, onClick: () -> Unit) {
    val pop = remember { Animatable(1f) }
    var seen by remember { mutableStateOf(count) }
    LaunchedEffect(count) {
        if (count != seen) { seen = count; pop.snapTo(1.35f); pop.animateTo(1f, tween(220, easing = Curves.decel)) }
    }
    PressSurface(onClick, Modifier.size(44.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .88f, label = "标签页") {
        SvgIcon(tabsIc, Page.INK.copy(alpha = .9f), 22.dp, stroke = 1.7f)
        Txt(
            "${count.coerceAtMost(99)}", Page.INK.copy(alpha = .9f), 9.sp,
            Modifier.offset(x = (-1.8).dp, y = 1.8.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value },
            weight = FontWeight.SemiBold, maxLines = 1,
        )
    }
}

/**
 * 标签页清单（原型 5hCKk5rEBjHWbQKLJvui8H，叠法照三星浏览器）：整屏一叠小卡片，每张是标题、✕ 和页面的缩略图，当前那张描杏色边。
 * 静止时当前那张完整露着，前面的挤在它上方，越靠上露得越少、越小；往下拖整叠跟手，挤着的一张张拉开（每张最多露 76dp），松手带惯性。
 * [card]：长在 Code 页的内容卡里（原型 WQR9jgUhunJ6crbVjrQRWb）：没有底色和标题，返回键和四格滑块同一行，大小按内容卡量，点空白收起。
 * 一张卡的位置：y = rest − (n−1−i)·76dp + u；y 小于 120dp 的压成 120·e^((y−120)/120)，同时缩到 0.86。
 */
@Composable
internal fun TabSheet(open: Boolean, card: Boolean = false, onNew: () -> Unit = {}, onClose: () -> Unit) {
    val k by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 240 else 220, easing = if (open) Curves.standard else Curves.accel), label = "tabsheet")
    if (k <= 0f) return
    BackHandler(enabled = open) { onClose() }
    val scope = rememberCoroutineScope()
    val u = remember { Animatable(0f) }
    val intro = remember { Animatable(1f) }
    var raw by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(
        Modifier.fillMaxSize().graphicsLayer { alpha = k }.then(
            if (card) Modifier.pointerInput(Unit) { detectTapGestures { onClose() } }
            else Modifier.background(Color(0xF00A0B0D)).pointerInput(Unit) { detectTapGestures { } }.windowInsetsPadding(WindowInsets.statusBars),
        ),
    ) {
        val den = LocalDensity.current
        val tabs = InBrowser.tabs.toList()
        val n = tabs.size
        val headH = 56.dp
        val cw = minOf(maxWidth * .62f, 290.dp)
        val ch = minOf(maxHeight * (if (card) .5f else .44f), 360.dp)
        val gap = with(den) { 76.dp.toPx() }
        val kk = with(den) { 120.dp.toPx() }
        val rest = with(den) { (if (card) ((maxHeight - headH - ch - 84.dp) * .62f).coerceIn(60.dp, 140.dp) else (maxHeight - headH - ch - 120.dp).coerceIn(96.dp, 140.dp)).toPx() }
        val umax = maxOf(0f, (n - 1) * gap - rest + with(den) { 34.dp.toPx() })
        // 打开时把当前那张摆到完整露出的位置，卡片从下面 70dp 依次升上来
        LaunchedEffect(open) {
            if (open) { u.snapTo(minOf(umax, (n - 1 - InBrowser.cur) * gap)); intro.snapTo(1f); intro.animateTo(0f, tween(420, easing = Curves.decel)) }
        }
        LaunchedEffect(n) { if (u.value > umax) u.animateTo(umax, tween(300, easing = Curves.decel)) }
        Row(Modifier.fillMaxWidth().height(headH).padding(start = if (card) 8.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PressSurface(onClose, Modifier.size(44.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .88f, label = "返回") {
                SvgIcon(tabBackIc, if (card) Page.ink else Page.INK, 22.dp, stroke = 2f)
            }
            if (!card) Spacer(Modifier.width(2.dp))
            if (!card) Txt("标签页", Page.INK, 20.sp, weight = FontWeight.Bold, maxLines = 1)
        }
        Box(
            Modifier.fillMaxSize().padding(top = headH).then(if (card) Modifier.edgeFade(14.dp, if (Shell.wide) 0.dp else 24.dp) else Modifier).draggable(
                rememberDraggableState { d ->
                    raw += d
                    val x = raw
                    // 拖过头有阻尼
                    scope.launch { u.snapTo(if (x < 0f) x * .35f else if (x > umax) umax + (x - umax) * .35f else x) }
                },
                Orientation.Vertical,
                onDragStarted = { u.stop(); raw = u.value },
                onDragStopped = { v -> scope.launch { u.animateTo((u.value + v * .22f).coerceIn(0f, umax), spring(1f, 160f), initialVelocity = v) } },
            ),
        ) {
            tabs.forEachIndexed { i, t ->
                key(t.id) {
                    val out = remember { Animatable(0f) }
                    val on = InBrowser.tab()?.id == t.id
                    val name = t.title.ifBlank { if (t.url.isEmpty()) "主页" else "正在打开…" }
                    Box(
                        Modifier.align(Alignment.TopCenter).size(cw, ch).graphicsLayer {
                            val y = rest - (n - 1 - i) * gap + u.value + intro.value * 70.dp.toPx() * (i + 1) / n
                            val d = if (y >= kk) y else kk * exp((y - kk) / kk)
                            val sc = .86f + .14f * (d / kk).coerceIn(0f, 1f)
                            translationY = d; translationX = out.value * size.width * .8f; alpha = 1f - out.value
                            scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(.5f, 0f)
                            shadowElevation = 12.dp.toPx(); shape = RoundedCornerShape(22.dp); clip = true
                        }.background(Color(0xFF2C2D31))
                            .border(if (on) 1.5.dp else 1.dp, if (on) TabWarm else Color.White.copy(alpha = .07f), RoundedCornerShape(22.dp)),
                    ) {
                        PressSurface({ InBrowser.pick(t.id); onClose() }, Modifier.fillMaxSize(), shape = RoundedCornerShape(22.dp), fill = Color.Transparent, pressedFill = Color.White.copy(alpha = .04f), pressScale = 1f, label = name) {
                            Column(Modifier.fillMaxSize()) {
                                Row(Modifier.fillMaxWidth().height(42.dp).padding(start = 13.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    SvgIcon(tabGlobeIc, Page.MUTED, 15.dp, stroke = 1.7f)
                                    Spacer(Modifier.width(8.dp))
                                    Txt(name, if (on) Page.INK else Page.MUTED, 13.sp, Modifier.weight(1f), maxLines = 1)
                                    PressSurface({ scope.launch { out.animateTo(1f, tween(220, easing = Curves.accel)); if (InBrowser.closeTab(t.id)) onClose() } }, Modifier.size(26.dp), shape = CircleShape, fill = Color.White.copy(alpha = .08f), pressScale = .88f, label = "关闭 $name") {
                                        SvgIcon(tabCloseIc, Page.INK, 11.dp, stroke = 2.2f)
                                    }
                                }
                                Box(Modifier.weight(1f).fillMaxWidth().padding(start = 7.dp, end = 7.dp, bottom = 7.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1B1D20))) {
                                    val bmp = t.thumb
                                    if (t.url.isEmpty()) {
                                        // 主页的小样
                                        Column(Modifier.fillMaxSize().padding(top = 44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            BasicText("Amor", style = TextStyle(color = Page.INK, fontSize = 25.sp, fontFamily = Serif, fontStyle = FontStyle.Italic))
                                            Spacer(Modifier.height(14.dp))
                                            Box(Modifier.fillMaxWidth(.72f).height(22.dp).background(Color(0xFF2B2D31), RoundedCornerShape(11.dp)))
                                        }
                                    } else if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
                                }
                            }
                        }
                    }
                }
            }
        }
        PressSurface({ InBrowser.newTab(); onNew(); onClose() }, Modifier.align(Alignment.BottomCenter).then(if (card) Modifier.padding(bottom = 20.dp) else Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 26.dp)).size(50.dp), shape = CircleShape, fill = TabWarm, pressScale = .92f, label = "新标签页") {
            SvgIcon(tabPlusIc, Color(0xFF2A1A10), 21.dp, stroke = 2.2f)
        }
    }
}
