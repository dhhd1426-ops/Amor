package com.fuguang.lueying

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** 内置浏览器里点到的网盘分享：不跳走，底下升起文件清单（原型 SciYddCQnZ1LneshtUNhtY）。 */
object PanWeb {
    var link by mutableStateOf<String?>(null)

    /** 点了 [url]，人在 [from] 这一页。是别的网站上的网盘分享就接下来；在这家网盘自己的网站里点的照常打开。 */
    fun grab(url: String, from: String?): Boolean {
        val s = Pan.link(url) ?: return false
        if (from.isNullOrEmpty() || Pan.link(from)?.disk == s.disk || AdBlock.hostKey(FileName.host(from)) == AdBlock.hostKey(FileName.host(url))) return false
        val it = PanStore.offer(url) ?: return false
        if (it.save == 2) it.save = 0
        link = it.link
        return true
    }
}

/** 进 420ms decel、出 280ms accel，清单以外的地方往下拖着关（和 ResSheet 一样）。 */
@Composable
internal fun PanSheet(card: Boolean) {
    val open = PanWeb.link != null
    var last by remember { mutableStateOf<String?>(null) }
    if (open) last = PanWeb.link
    val k by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 420 else 280, easing = if (open) Curves.decel else Curves.accel), label = "pansheet")
    var drag by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) { if (open) drag = 0f }
    LaunchedEffect(Downloads.open) { if (Downloads.open) PanWeb.link = null }
    if (k <= 0f) return
    val it = PanStore.item(last) ?: return
    val far = with(LocalDensity.current) { 80.dp.toPx() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = k }.background(Skin.scrim(.5f)).pointerInput(Unit) { detectTapGestures { PanWeb.link = null } })
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth()
                .graphicsLayer { translationY = (1f - k) * size.height + drag }
                .background(Skin.sheet, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(rememberDraggableState { d -> drag = (drag + d).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { v ->
                    if (drag > far || v > 1600f) PanWeb.link = null else animate(drag, 0f, animationSpec = tween(220, easing = Curves.decel)) { x, _ -> drag = x }
                })
                .windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp).size(40.dp, 4.dp).background(veil(.25f), RoundedCornerShape(2.dp)))
            PanPane(it, onWeb = {
                PanWeb.link = null
                if (card) InBrowser.openCard(it.link) else InBrowser.open(it.link)
            }) { PanWeb.link = null }
        }
    }
}
