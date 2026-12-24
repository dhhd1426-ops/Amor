package com.fuguang.lueying

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 下载页「已完成」的类型：键就是 Dl.type（FileName.kind），all 是全部。 */
private val DL_KINDS = listOf("all" to "全部", "vid" to "视频", "mus" to "音频", "pic" to "图片", "doc" to "文档", "app" to "安装包", "zip" to "压缩包", "file" to "其他")

/**
 * 「已完成」这一栏（原型 SmqA1eoQcqydfF9sRYb7zj）：上面一行类型，手里没有的不出现；点了只看这一类，再点一次回到顶上。
 * 换类型：旧列表 90ms 淡掉，新列表一行一行浮上来；每一类记着自己滑到哪。这一类删空了自己回到「全部」。
 */
@Composable
internal fun DlDone(done: List<Dl>, row: @Composable (Dl, Int) -> Unit) {
    val count = done.groupingBy { it.type }.eachCount()
    var kind by remember { mutableStateOf("all") }
    var shown by remember { mutableStateOf("all") }        // 列表里现在摆着的；比 kind 晚一个淡出
    var swapAt by remember { mutableStateOf(0L) }
    val states = remember { HashMap<String, LazyListState>() }
    val fade = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(kind) {
        if (kind == shown) { fade.animateTo(1f, tween(140, easing = Curves.decel)); return@LaunchedEffect }
        fade.animateTo(0f, tween(90, easing = Curves.accel))
        swapAt = System.currentTimeMillis(); shown = kind
        fade.snapTo(1f)
    }
    val empty = kind != "all" && count[kind] == null
    LaunchedEffect(empty) { if (empty) { delay(200); kind = "all" } }

    Column(Modifier.fillMaxSize()) {
        KindRow(kind, count, done.size) { k ->
            if (k != kind) kind = k else scope.launch { states[k]?.animateScrollToItem(0) }
        }
        key(shown) {
            val st = states.getOrPut(shown) { LazyListState() }
            val items = (if (shown == "all") done else done.filter { it.type == shown }).distinctBy { it.id }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = fade.value }, st,
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(items, key = { _, d -> d.id }) { i, d ->
                    // 只有刚换类型那一刻就在屏幕上的行才浮，之后滑进来的直接显示
                    val fresh = remember { System.currentTimeMillis() - swapAt < 150 }
                    val k = remember { Animatable(if (fresh) 0f else 1f) }
                    LaunchedEffect(Unit) { if (fresh) { delay(30L * (i - st.firstVisibleItemIndex).coerceIn(0, 8)); k.animateTo(1f, tween(300, easing = Curves.decel)) } }
                    Box(Modifier.animateItem().graphicsLayer { alpha = k.value; translationY = (1f - k.value) * 8.dp.toPx() }) { row(d, i) }
                }
                item(key = "foot") { DlFoot() }
            }
        }
    }
}

@Composable
private fun KindRow(kind: String, count: Map<String, Int>, all: Int, onPick: (String) -> Unit) {
    val scroll = rememberScrollState()
    val at = remember { mutableStateMapOf<String, Pair<Float, Float>>() }   // 每颗的左边和宽
    val x = remember { Animatable(0f) }
    val w = remember { Animatable(0f) }
    val spot = at[kind]
    // 底色滑到选中的那颗；第一次直接就位
    LaunchedEffect(spot) {
        val (tx, tw) = spot ?: return@LaunchedEffect
        if (w.value == 0f) { x.snapTo(tx); w.snapTo(tw) } else {
            launch { x.animateTo(tx, tween(320, easing = Curves.standard)) }
            launch { w.animateTo(tw, tween(320, easing = Curves.standard)) }
        }
    }
    val side = with(LocalDensity.current) { 16.dp.toPx() }
    LaunchedEffect(kind) {
        val (tx, tw) = at[kind] ?: return@LaunchedEffect
        scroll.animateScrollTo((side + tx + tw / 2 - scroll.viewportSize / 2f).toInt().coerceIn(0, scroll.maxValue), tween(320, easing = Curves.standard))
    }
    val warm = Skin.accent
    Row(
        Modifier.fillMaxWidth().height(44.dp).edgeFade(scroll).horizontalScroll(scroll).padding(horizontal = 16.dp).drawBehind {
            val h = 32.dp.toPx()
            if (w.value > 0f) drawRoundRect(warm.copy(alpha = .16f), Offset(x.value, (size.height - h) / 2), Size(w.value, h), CornerRadius(h / 2))
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DL_KINDS.forEach { (k, name) ->
            key(k) {
                val n = if (k == "all") all else count[k] ?: 0
                AnimatedVisibility(
                    n > 0, Modifier.onPlaced { c -> (c.positionInParent().x to c.size.width.toFloat()).let { if (at[k] != it) at[k] = it } },
                    enter = expandHorizontally(tween(280, easing = Curves.standard)) + fadeIn(tween(160)),
                    exit = shrinkHorizontally(tween(280, easing = Curves.standard)) + fadeOut(tween(160)),
                ) { KindChip(name, n, k == kind) { onPick(k) } }
            }
        }
    }
}

@Composable
private fun KindChip(name: String, n: Int, on: Boolean, onClick: () -> Unit) {
    val ink by animateColorAsState(if (on) Skin.accent else Page.MUTED, tween(200), label = "kind")
    // 收起时 n 已经是 0：数字留着上一个，不在收的途中变
    var num by remember { mutableStateOf(n) }
    val bump = remember { Animatable(1f) }
    LaunchedEffect(n) {
        val up = n > num
        if (n > 0) num = n
        if (up) { bump.snapTo(1.45f); bump.animateTo(1f, spring(dampingRatio = .45f, stiffness = 420f)) }
    }
    Pressable(onClick, label = "$name $num") { down ->
        val s by animateFloatAsState(if (down) .95f else 1f, tween(if (down) 70 else 200, easing = Curves.standard), label = "kindPress")
        Row(Modifier.height(44.dp).graphicsLayer { scaleX = s; scaleY = s }.padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(name, ink, 13.sp, maxLines = 1)
            Txt(num.toString(), ink.copy(alpha = ink.alpha * .65f), 11.5.sp, Modifier.padding(start = 5.dp).graphicsLayer { scaleX = bump.value; scaleY = bump.value }, maxLines = 1)
        }
    }
}

/** 横着滑不完时，两头淡掉，不一刀切；滑到头那一边就不淡。 */
private fun Modifier.edgeFade(scroll: ScrollState): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val max = 24.dp.toPx()
        val l = scroll.value.toFloat().coerceIn(0f, max)
        val r = (scroll.maxValue - scroll.value).toFloat().coerceIn(0f, max)
        if (l > 0f) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, l), Offset.Zero, Size(l, size.height), blendMode = BlendMode.DstIn)
        if (r > 0f) drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - r, size.width), Offset(size.width - r, 0f), Size(r, size.height), blendMode = BlendMode.DstIn)
    }
