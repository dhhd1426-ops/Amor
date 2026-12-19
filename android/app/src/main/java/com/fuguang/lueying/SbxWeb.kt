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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Code 页（底部第三格；原型 LnXTF6Swqfzztfc7AKrE5m，条目在 docs/界面.md「新版外壳」）：
 * 卡顶一排四格分段开关「任务 / 文件 / 终端 / 地球」。前三格换左边那一页的内容（SbxCode.kt），第四格把内置浏览器从右边平推进来。
 * 滑块停在第几格是一个 0..3 的数：点按走弹簧（k190、阻尼比 0.92），按住横拖时追着手指（k560、临界阻尼，一格 54dp），
 * 松手落到最近一格。2→3 那一段同时是两页平推的进度（位移 = 进度 × 卡宽）。
 * 浏览器主页上搜索、开网址，和沙箱里点到的链接，网页都开在这张卡里（InBrowser.openCard → InBrowserLayer(card = true)）。
 */

private val SegGlobe = Ic("M3.5 12h17M12 3.5c3 3 3 14 0 17M12 3.5c-3 3-3 14 0 17", circles = listOf(floatArrayOf(12f, 12f, 8.5f)))
private val SegNames = listOf("任务", "文件", "终端")

@Composable
internal fun SbxWebPager(compact: Boolean) {
    val want = if (Shell.web) 3 else Shell.sbxView
    val s = remember { Animatable(want.toFloat()) }
    val scope = rememberCoroutineScope()
    val fm = LocalFocusManager.current
    var play by remember { mutableIntStateOf(0) }
    val webOn by remember { derivedStateOf { s.value > 2.001f } }
    // 浏览器主页的进场（字母浮上来、搜索框展开）每次从左边过来走一遍
    fun begin() { fm.clearFocus(); if (s.value <= 2.001f) play++ }
    fun go(i: Int) {
        fm.clearFocus()
        if (i == 3 && s.value <= 2.001f && !Shell.web) play++
        if (i < 3) { Shell.sbxView = i; Shell.sbxEnv = false }
        Shell.web = i == 3
        scope.launch { s.animateTo(i.toFloat(), spring(.92f, 190f)) }
    }
    // 别处改了去向（点链接跳到浏览器、「去装」跳到环境页）：滑块自己滑过去
    LaunchedEffect(want) { if (s.targetValue != want.toFloat()) s.animateTo(want.toFloat(), spring(.92f, 190f)) }
    // 标签页清单长在这张卡里：开着时浏览器那一页（主页、网页、工具条）淡掉，离开浏览器就收起
    val tabsOpen = InBrowser.cardTabs.value
    val tabsA by animateFloatAsState(if (tabsOpen) 1f else 0f, tween(if (tabsOpen) 160 else 200, easing = Curves.standard), label = "cardTabs")
    LaunchedEffect(tabsOpen) { if (tabsOpen) fm.clearFocus() }
    LaunchedEffect(want, Shell.tab) { if (want != 3 || Shell.tab != Shell.SBX) InBrowser.cardTabs.value = false }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = -(s.value - 2f).coerceIn(0f, 1f) * size.width }.padding(top = 52.dp)) {
            SbxCodePane(compact)
        }
        // 卡里开着网页时，切到左边也留着这一页（挪出去、不画），切回来网页还在
        if (webOn || (InBrowser.card && InBrowser.url != null)) Box(
            Modifier.fillMaxSize().graphicsLayer { translationX = (1f - (s.value - 2f).coerceIn(0f, 1f)) * size.width; alpha = if (s.value <= 2.001f) 0f else 1f - tabsA }.padding(top = 52.dp),
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - (InBrowser.cardT / .6f).coerceIn(0f, 1f) }) {
                BrowserHome(play, 0, shell = true) { u -> InBrowser.openCard(u) }
            }
            InBrowserLayer(card = true)
        }
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = (1f - (s.value - 2f).coerceIn(0f, 1f)) * size.width }.padding(bottom = shellBottom())) {
            TabSheet(tabsOpen, card = true, onNew = { play++ }) { InBrowser.cardTabs.value = false }
        }
        SbxSeg(s, Modifier.align(Alignment.TopCenter).padding(top = 8.5.dp), ::begin, ::go)
    }
}

/** 四格分段开关：杏色滑块滑过去，盖住的字和图标变深（滑块里另画一份深色的，反着挪回去）。可点可拖。 */
@Composable
private fun SbxSeg(s: Animatable<Float, AnimationVector1D>, modifier: Modifier, begin: () -> Unit, go: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var down by remember { mutableStateOf(false) }
    val sc by animateFloatAsState(if (down) .97f else 1f, tween(if (down) 70 else 180, easing = Curves.standard), label = "sbxSegPress")
    val muted = Page.muted
    val dark = Skin.onAccent
    Box(
        modifier.size(222.dp, 39.dp).graphicsLayer { scaleX = sc; scaleY = sc }.background(ShellBlock, RoundedCornerShape(14.dp))
            .semantics { contentDescription = if (Shell.web) "浏览器" else SegNames[Shell.sbxView.coerceIn(0, 2)] }
            .pointerInput(Unit) {
                val slop = 5.dp.toPx()
                val span = 54.dp.toPx()
                val pad = 3.dp.toPx()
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
                                drag = true; x0 = c.position.x; p0 = s.value.coerceIn(0f, 3f); begin()
                            }
                            c.consume()
                            val to = (p0 + (c.position.x - x0) / span).coerceIn(0f, 3f)
                            scope.launch { s.animateTo(to, spring(1f, 560f)) }
                        }
                    } finally { down = false }
                    if (drag) {
                        val v = (vt.calculateVelocity().x / span * .12f).coerceIn(-.5f, .5f)
                        go((s.targetValue + v).roundToInt().coerceIn(0, 3))
                    } else if (!upX.isNaN()) go(((upX - pad) / span).toInt().coerceIn(0, 3))
                }
            },
    ) {
        Row(Modifier.padding(3.dp)) { SegCells(muted, FontWeight.Normal) }
        Box(
            Modifier.padding(3.dp).graphicsLayer { translationX = s.value.coerceIn(-.04f, 3.04f) * 54.dp.toPx() }
                .size(54.dp, 33.dp).clip(RoundedCornerShape(11.dp)).background(Skin.accent),
        ) {
            Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { translationX = -s.value.coerceIn(-.04f, 3.04f) * 54.dp.toPx() }) {
                SegCells(dark, FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SegCells(color: Color, weight: FontWeight) {
    SegNames.forEach { n -> Box(Modifier.size(54.dp, 33.dp), contentAlignment = Alignment.Center) { Txt(n, color, 13.5.sp, weight = weight, maxLines = 1) } }
    Box(Modifier.size(54.dp, 33.dp), contentAlignment = Alignment.Center) { SvgIcon(SegGlobe, color, 18.dp, stroke = 1.8f) }
}
