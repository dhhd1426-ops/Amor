package com.fuguang.lueying

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * 沙箱页 ⇄ 浏览器主页（原型 LnXTF6Swqfzztfc7AKrE5m，条目在 docs/界面.md「新版外壳」）：
 * 内容卡右上角一颗两格开关，左格沙箱、右格内置浏览器的主页。点哪格去哪格，也能按住横着拖。
 * 两页并排平推：位移 = 进度 × 卡宽。进度是弹簧（k190、阻尼比 0.92）；拖的时候进度追着手指（k560、临界阻尼，手指走 32dp 走完），
 * 松手看速度和有没有过半。主页上搜索或开网址，网页就开在这张卡里（InBrowser.openCard → InBrowserLayer(card = true)）。
 */

private val SwCode = Ic("M9.2 8.2L5.4 12l3.8 3.8M14.8 8.2l3.8 3.8-3.8 3.8")
private val SwGlobe = Ic("M3.5 12h17M12 3.5c3 3 3 14 0 17M12 3.5c-3 3-3 14 0 17", circles = listOf(floatArrayOf(12f, 12f, 8.5f)))

@Composable
internal fun SbxWebPager(compact: Boolean) {
    val p = remember { Animatable(if (Shell.web) 1f else 0f) }
    val scope = rememberCoroutineScope()
    val fm = LocalFocusManager.current
    var play by remember { mutableIntStateOf(0) }
    val webOn by remember { derivedStateOf { p.value > .001f } }
    LaunchedEffect(Unit) { snapshotFlow { p.value.coerceIn(0f, 1f) }.collectLatest { Shell.webP = it } }
    // 浏览器主页的进场（字母浮上来、搜索框展开）每次从沙箱那边过来走一遍
    fun begin() { fm.clearFocus(); if (p.value <= .001f) play++ }
    fun go(web: Boolean) {
        begin()
        Shell.web = web
        scope.launch { p.animateTo(if (web) 1f else 0f, spring(.92f, 190f)) }
    }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().graphicsLayer { translationX = -p.value.coerceIn(0f, 1f) * size.width }
                .padding(horizontal = 14.dp).padding(top = 42.dp),
        ) { SandboxScreen(compact, null) }
        // 卡里开着网页时，切到沙箱那边也留着这一页（挪出去、不画），切回来网页还在
        if (webOn || (InBrowser.card && InBrowser.url != null)) Box(Modifier.fillMaxSize().graphicsLayer { translationX = (1f - p.value.coerceIn(0f, 1f)) * size.width; alpha = if (p.value <= .001f) 0f else 1f }) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - (InBrowser.cardT / .6f).coerceIn(0f, 1f) }) {
                BrowserHome(play, 0, shell = true) { u -> InBrowser.openCard(u) }
            }
            // 搜索、开网址：网页就开在这张卡里（原型 5hCKk5rEBjHWbQKLJvui8H 的 A）
            InBrowserLayer(card = true)
        }
        SbxWebSwitch(p, Modifier.align(Alignment.TopEnd).padding(top = 8.5.dp, end = 12.dp), ::begin, ::go)
    }
}

/** 两格开关：底色、圆角、高度照分段开关；杏色滑块盖住的那部分图标变深（滑块里另画一份深色图标，反着挪回去）。 */
@Composable
private fun SbxWebSwitch(p: Animatable<Float, AnimationVector1D>, modifier: Modifier, begin: () -> Unit, go: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var down by remember { mutableStateOf(false) }
    val sc by animateFloatAsState(if (down) .95f else 1f, tween(if (down) 70 else 180, easing = Curves.standard), label = "sbxWebPress")
    val muted = Page.muted
    val dark = Skin.onAccent
    Box(
        modifier.size(70.dp, 39.dp).graphicsLayer { scaleX = sc; scaleY = sc }.background(ShellBlock, RoundedCornerShape(14.dp))
            .semantics { contentDescription = if (Shell.web) "浏览器，点左边回沙箱" else "沙箱，点右边去浏览器" }
            .pointerInput(Unit) {
                val slop = 5.dp.toPx()
                val span = 32.dp.toPx()
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    d.consume()
                    down = true
                    val vt = VelocityTracker()
                    vt.addPosition(d.uptimeMillis, d.position)
                    var drag = false
                    var x0 = d.position.x
                    var p0 = 0f
                    var upX = Float.NaN
                    try {
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull { it.id == d.id } ?: break
                            vt.addPosition(c.uptimeMillis, c.position)
                            if (!c.pressed) { c.consume(); upX = c.position.x; break }
                            if (!drag) {
                                if (abs(c.position.x - x0) < slop) continue
                                drag = true; x0 = c.position.x; p0 = p.value.coerceIn(0f, 1f); begin()
                            }
                            c.consume()
                            val to = (p0 + (c.position.x - x0) / span).coerceIn(0f, 1f)
                            scope.launch { p.animateTo(to, spring(1f, 560f)) }
                        }
                    } finally { down = false }
                    if (drag) {
                        val v = vt.calculateVelocity().x / span
                        go(if (v > 1.5f) true else if (v < -1.5f) false else p.targetValue > .5f)
                    } else if (!upX.isNaN()) go(upX > size.width / 2f)
                }
            },
    ) {
        Row(Modifier.padding(3.dp)) { SwCell(SwCode, muted); SwCell(SwGlobe, muted) }
        Box(
            Modifier.padding(3.dp).graphicsLayer { translationX = p.value.coerceIn(-.04f, 1.04f) * 32.dp.toPx() }
                .size(32.dp, 33.dp).clip(RoundedCornerShape(11.dp)).background(Skin.accent),
        ) {
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { translationX = -p.value.coerceIn(-.04f, 1.04f) * 32.dp.toPx() }) {
                SwCell(SwCode, dark); SwCell(SwGlobe, dark)
            }
        }
    }
}

@Composable
private fun SwCell(icon: Ic, color: Color) {
    Box(Modifier.size(32.dp, 33.dp), contentAlignment = Alignment.Center) { SvgIcon(icon, color, 18.dp, stroke = 1.8f) }
}
