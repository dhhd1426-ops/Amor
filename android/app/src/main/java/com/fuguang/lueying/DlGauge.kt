package com.fuguang.lueying

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.floor

private val GWarm: Color get() = Skin.accent
private val GDark = Color(0xFF2A211B)
private val Squeeze = CubicBezierEasing(.6f, 0f, .2f, 1f)
private val retryIc = Ic("M19 8a7.5 7.5 0 1 0 1 5M19 4v4h-4")

/**
 * 下载钮（原型 2K82qr3ar6HdMqLgn7m3E9）：没下时是 44dp 的圆钮；点了拉长成 78dp 的胶囊，数字一格一格往上滚、杏色从左边漫过来，
 * 漫到的字变深；100% 停 300ms 收回成圆、画出勾，杏色再退掉。数字和底色都由 v 这一个值带着走。
 * 网站没给大小时滚的是已下的 MB，底下一道光扫过。暂停时底色变淡、数字前多一个小三角。
 */
@Composable
fun DlGauge(d: Dl?, icon: Ic, label: String, onClick: () -> Unit) {
    val state = d?.state ?: -1
    val was = remember(d) { state == 3 }          // 打开时就下好了的：直接是勾，不重播
    var end by remember(d) { mutableStateOf(was) }
    var calm by remember(d) { mutableStateOf(was) }
    LaunchedEffect(d, state == 3) {
        if (state != 3) { end = false; calm = false } else if (!end) { delay(300); end = true; delay(850); calm = true }
    }
    val run = d != null && state != 4 && !end
    val w by animateDpAsState(if (run) 78.dp else 44.dp, tween(320, easing = Squeeze), label = "gw")
    PressSurface(
        onClick, Modifier.width(w).height(44.dp), fill = Color.White.copy(alpha = .07f), pressedFill = Color.White.copy(alpha = .12f), ripple = Page.INK,
        label = when { d == null -> label; state == 4 -> "重试"; state == 3 -> "看下载"; state == 5 -> "继续"; else -> "暂停" },
    ) {
        // 圆钮上的图标：开始下就往上淡出；没下成时换成重试
        val shown = if (state == 4) retryIc else icon
        val ia by animateFloatAsState(if (d == null || state == 4) 1f else 0f, tween(160, easing = Curves.standard), label = "gi")
        if (ia > 0f) SvgIcon(shown, GWarm, 20.dp, stroke = 1.8f, modifier = Modifier.align(Alignment.Center).graphicsLayer { alpha = ia; translationY = (ia - 1f) * 8.dp.toPx() })
        if (d != null) GaugeFace(d, run, end, calm)
    }
}

@Composable
private fun BoxScope.GaugeFace(d: Dl, run: Boolean, end: Boolean, calm: Boolean) {
    val done = d.state == 3
    val v = animateFloatAsState(if (done) 1f else d.frac.coerceIn(0f, 1f), spring(dampingRatio = 1f, stiffness = 120f), label = "gv")
    // 没有总大小、也算不出比例：滚 MB
    var unk by remember(d) { mutableStateOf(d.total <= 0 && d.frac <= 0f) }
    if (!done) unk = d.total <= 0 && d.frac <= 0f && d.done > 0
    val n by remember(d) { derivedStateOf { if (unk) (d.done shr 20).toInt() else (v.value * 100f + .001f).toInt() } }
    val paused = d.state == 5 || d.state == 6

    val tm = rememberTextMeasurer()
    val num = remember { TextStyle(fontFamily = Sans, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
    val digs = remember(tm) { List(10) { tm.measure(it.toString(), num) } }
    val unit = remember(tm, unk) { tm.measure(if (unk) "MB" else "%", num.copy(fontSize = 11.5.sp)) }

    // 每一位是一条数字带，目标是「转过多少格」：9 → 0 也一直往上走，不倒转
    val reels = listOf(1, 10, 100, 1000).map { k -> reel(n / k) }
    val wide = listOf(10, 100, 1000).map { k -> animateFloatAsState(if (n >= k) 1f else 0f, tween(220, easing = Curves.standard), label = "gd") }
    val pz = animateFloatAsState(if (paused) 1f else 0f, tween(220, easing = Curves.standard), label = "gp")
    val face = animateFloatAsState(if (run) 1f else 0f, tween(160, easing = Curves.standard), label = "gf")
    val full = animateFloatAsState(if (end) 1f else 0f, tween(120), label = "ge")
    val quiet = animateFloatAsState(if (calm) 1f else 0f, tween(400, easing = Curves.standard), label = "gq")
    val tick = animateFloatAsState(if (end) 1f else 0f, if (end) tween(340, 200, Curves.decel) else tween(120), label = "gt")
    val live = d.state == 1 && unk
    val sweep = if (live) rememberInfiniteTransition(label = "gs").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "gs") else null

    Canvas(Modifier.matchParentSize()) {
        val warm = GWarm
        val fillTo = size.width * (if (unk) full.value else maxOf(v.value, full.value))
        val fa = (1f - .45f * pz.value) * (1f - quiet.value)
        sweep?.let { s ->
            val bw = size.width * .55f; val x = -bw + (size.width + bw) * s.value
            drawRect(Brush.horizontalGradient(listOf(warm.copy(alpha = 0f), warm.copy(alpha = .3f), warm.copy(alpha = 0f)), x, x + bw), Offset(x, 0f), Size(bw, size.height))
        }
        val on = run || end || done
        if (on && fillTo > 0f && fa > 0f) drawRect(warm.copy(alpha = fa), Offset.Zero, Size(fillTo, size.height))
        if (face.value > 0f) {
            val line = { ink: Color -> digits(ink.copy(alpha = face.value), digs, unit, reels, wide, pz.value, (face.value - 1f) * 8.dp.toPx()) }
            clipRect(left = fillTo) { line(warm) }
            if (fillTo > 0f) clipRect(right = fillTo) { line(GDark) }
        }
        if (tick.value > 0f) drawTick(androidx.compose.ui.graphics.lerp(GDark, warm, quiet.value), tick.value)
    }
}

@Composable
private fun reel(to: Int): State<Float> = animateFloatAsState(to.toFloat(), tween(260, easing = Curves.standard), label = "reel")

/** 一行：小三角（暂停时）、各位数字、单位，整行居中。 */
private fun DrawScope.digits(ink: Color, digs: List<TextLayoutResult>, unit: TextLayoutResult, reels: List<State<Float>>, wide: List<State<Float>>, pz: Float, dy: Float) {
    val dw = digs.maxOf { it.size.width }.toFloat()
    val dh = digs[0].size.height.toFloat()
    val gap = 2.dp.toPx(); val tri = 15.dp.toPx() * pz
    val ws = floatArrayOf(dw, dw * wide[0].value, dw * wide[1].value, dw * wide[2].value)
    var x = (size.width - (ws.sum() + gap + unit.size.width + tri)) / 2f
    val top = (size.height - dh) / 2f + dy
    if (pz > .01f) {
        val h = 4.5.dp.toPx(); val cy = size.height / 2f + dy
        drawPath(Path().apply { moveTo(x + 2.dp.toPx(), cy - h); lineTo(x + 2.dp.toPx() + h * 1.6f, cy); lineTo(x + 2.dp.toPx(), cy + h); close() }, ink.copy(alpha = ink.alpha * pz))
    }
    x += tri
    for (k in 3 downTo 0) {
        if (ws[k] < .5f) continue
        val r = reels[k].value; val at = floor(r); val f = r - at
        clipRect(x, top, x + ws[k], top + dh) {
            for (j in 0..1) {
                val off = j - f
                val a = 1f - kotlin.math.abs(off)
                if (a <= 0f) continue
                val g = digs[((at.toInt() + j) % 10 + 10) % 10]
                drawText(g, ink.copy(alpha = ink.alpha * a), Offset(x + (ws[k] - g.size.width) / 2f, top + off * dh))
            }
        }
        x += ws[k]
    }
    // 单位和数字同一条基线
    drawText(unit, ink, Offset(x + gap, top + digs[0].firstBaseline - unit.firstBaseline))
}

private fun DrawScope.drawTick(color: Color, p: Float) {
    val s = 20.dp.toPx() / 24f
    val o = Offset(size.width / 2f - 12f * s, size.height / 2f - 12f * s)
    val a = o + Offset(5f * s, 12.5f * s); val b = o + Offset(9.5f * s, 17f * s); val c = o + Offset(19f * s, 7.5f * s)
    val l1 = (b - a).getDistance(); val l2 = (c - b).getDistance(); val q = p * (l1 + l2); val w = 2.dp.toPx()
    drawLine(color, a, if (q < l1) a + (b - a) * (q / l1) else b, w, StrokeCap.Round)
    if (q > l1) drawLine(color, b, b + (c - b) * ((q - l1) / l2), w, StrokeCap.Round)
}
