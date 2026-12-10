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

/* 内置浏览器的标签页（原型 https://claude.ai/artifact/7hcd5T5yMWtZvoJYsrhmra）：底栏的按钮和从下面升起的清单。 */

private val TabWarm = Color(0xFFE9B48E)
private val TabSheetFill = Color(0xFF1F232A)
private val tabsIc = Ic("M6.5 7.5h7a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3h-7a3 3 0 0 1-3-3v-7a3 3 0 0 1 3-3ZM8 3.8h9.2a3 3 0 0 1 3 3V16")
private val tabCloseIc = Ic("M6 6 18 18M6 18 18 6")
private val tabPlusIc = Ic("M12 5v14M5 12h14")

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

/** 标签页清单：点一行切过去，× 关掉，底下「新标签页」。升起 340ms decel、收回 220ms accel，把手能往下拖着关。 */
@Composable
internal fun TabSheet(open: Boolean, onClose: () -> Unit) {
    val k by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 340 else 220, easing = if (open) Curves.decel else Curves.accel), label = "tabsheet")
    if (k <= 0f) return
    var drag by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) { if (open) drag = 0f }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = k }.background(Color(0x80000000)).pointerInput(Unit) { detectTapGestures { onClose() } })
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(.9f)
                .graphicsLayer { translationY = (1f - k) * size.height + drag },
            verticalArrangement = Arrangement.Bottom,
        ) {
            Column(
                Modifier.fillMaxWidth().background(TabSheetFill, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            ) {
                Box(
                    Modifier.fillMaxWidth().pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = { if (drag > 80.dp.toPx()) onClose() else drag = 0f },
                            onDragCancel = { drag = 0f },
                        ) { _, dy -> drag = (drag + dy).coerceAtLeast(0f) }
                    }.padding(top = 8.dp, bottom = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(40.dp, 4.dp).background(Color.White.copy(alpha = .25f), RoundedCornerShape(2.dp))) }
                Txt("标签页", Page.INK, 16.sp, Modifier.padding(bottom = 12.dp), maxLines = 1)
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(InBrowser.tabs.toList(), key = { it.id }) { t ->
                        val on = InBrowser.tab()?.id == t.id
                        val name = t.title.ifBlank { if (t.url.isEmpty()) "主页" else "正在打开…" }
                        val host = if (t.url.isEmpty()) "Amor" else Uri.parse(t.url).host.orEmpty().removePrefix("www.")
                        Row(
                            Modifier.animateItem().fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp))
                                .background(if (on) TabWarm.copy(alpha = .13f) else Color.White.copy(alpha = .05f)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PressSurface({ InBrowser.pick(t.id); onClose() }, Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(14.dp), fill = Color.Transparent, pressScale = .98f, label = name) {
                                Column(Modifier.fillMaxWidth().padding(start = 12.dp)) {
                                    Txt(name, Page.INK, 14.sp, maxLines = 1)
                                    Txt(host, Page.MUTED, 12.sp, maxLines = 1)
                                }
                            }
                            PressSurface({ if (InBrowser.closeTab(t.id)) onClose() }, Modifier.padding(end = 2.dp).size(44.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .88f, label = "关闭 $name") {
                                SvgIcon(tabCloseIc, Page.INK.copy(alpha = .6f), 15.dp, stroke = 1.9f)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                CardButton(0, BtnTone.Primary, "新标签页", { InBrowser.newTab(); onClose() }, Modifier.fillMaxWidth()) { _, ink ->
                    BtnLabel("新标签页", ink) { SvgIcon(tabPlusIc, ink, 16.dp, stroke = 2f) }
                }
            }
        }
    }
}
