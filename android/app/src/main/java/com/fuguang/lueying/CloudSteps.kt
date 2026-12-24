package com.fuguang.lueying

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** 磁力在 PikPak 云端存到哪一步了。跟着那一条磁力走（[PanShare.cloud]），两条一起存也不会串。 */
class CloudProgress {
    /** 0 交给 PikPak · 1 云端保存 · 2 列出文件 · 3 都做完了。 */
    var step by mutableIntStateOf(0)
    /** 云端存到几成（0..1）；0 是 PikPak 还没报进度。 */
    var frac by mutableFloatStateOf(0f)
    /** 整个磁力多大；PikPak 没说是 0。 */
    var size by mutableLongStateOf(0L)
    /** 从什么时候开始等云端的（System.nanoTime 换成毫秒）。 */
    var since by mutableLongStateOf(0L)
    /** 等了半小时还没存完：不是失败，只是先不等了。 */
    var late by mutableStateOf(false)

    fun restart() { step = 0; frac = 0f; late = false }
    /** 新建了一个任务，从头计时、计进度。 */
    fun begin() { frac = 0f; size = 0L; since = now() }

    companion object { fun now() = System.nanoTime() / 1_000_000 }
}

/** 等了多久：「12 秒」「2 分 05 秒」。 */
internal fun waited(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return if (s < 60) "$s 秒" else "${s / 60} 分 %02d 秒".format(s % 60) }

private val Warm: Color get() = Skin.accent
private val Rose: Color get() = Skin.danger

/**
 * 云端保存的三步（原型 RNgh7p9aL2eWkQR88E2vaz）：走到哪条哪条亮，做完画 ✓；云端保存那条按进度从左往右填满。
 * 没成：停在出错那条，变红抖一下，下面写原因 + 再试 / 换手机找种子。
 */
@Composable
internal fun CloudSteps(it: PanItem, onDht: () -> Unit) {
    val c = it.share.cloud
    val bad = it.stage == 2
    val haptic = LocalHapticFeedback.current
    val dx = remember { Animatable(0f) }
    LaunchedEffect(bad) {
        if (bad) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); dx.animateTo(0f, keyframes { durationMillis = 300; -5f at 75; 5f at 150; -2f at 225 }) }
    }
    // 进度两秒问一次：用两秒匀速走到新的数，看着是连着涨的；存完那一下快点填满
    val full = c.step > 1
    val frac = animateFloatAsState(if (full) 1f else c.frac, if (full) tween(420, easing = Curves.decel) else if (c.frac <= 0f) tween(240, easing = Curves.standard) else tween(2000, easing = LinearEasing), label = "cloud")
    val pct by remember { derivedStateOf { (frac.value * 100).toInt() } }
    var ms by remember(it) { mutableLongStateOf(0L) }
    LaunchedEffect(it, c.step, c.since, bad) { while (c.step == 1 && !bad) { ms = CloudProgress.now() - c.since; delay(1000) } }

    Column(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0..2) {
                val st = when { i < c.step -> 2; i > c.step -> 0; bad -> 3; else -> 1 }
                val name = when (i) {
                    0 -> if (st == 3) "没交给 PikPak" else "交给 PikPak"
                    1 -> if (st == 3) (if (c.late || it.err?.kind == PanError.Kind.NET) "云端还没存完" else "云端没存下来") else "云端保存"
                    else -> if (st == 3) "没列出文件" else "列出文件"
                }
                val going = i == 1 && st == 1 && pct > 0
                Step(
                    name, st, idle = st == 1 && !going,
                    fill = { if (i == 1) frac.value else 0f },
                    size = if (going && c.size > 0) Pan.size((c.size * (pct / 100.0)).toLong()) + " / " + Pan.size(c.size) else "",
                    value = when {
                        i != 1 -> ""
                        st == 2 -> if (c.size > 0) Pan.size(c.size) else ""
                        pct > 0 && st != 0 -> "$pct%"
                        st == 1 && ms >= 3000 -> "已等 " + waited(ms)
                        else -> ""
                    },
                    dx = { if (st == 3) dx.value else 0f },
                )
            }
        }
        var why by remember(it) { mutableStateOf(it.err) }
        if (it.err != null) why = it.err
        AnimatedVisibility(bad, enter = expandVertically(tween(320, easing = Curves.standard)) + fadeIn(tween(240, 60)), exit = shrinkVertically(tween(200, easing = Curves.accel)) + fadeOut(tween(140))) {
            Column(Modifier.padding(top = 10.dp)) {
                why?.let { e ->
                    Txt(e.why, Page.ink, 13.sp, lineHeight = 19.sp)
                    Txt(e.code, Page.muted.copy(alpha = .45f), 10.5.sp, Modifier.padding(top = 2.dp))
                }
                Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val again = if (c.late) "接着等" else "再试一次"
                    CardButton(again, BtnTone.Plain, again, { PanStore.open(it) }, Modifier.weight(1f)) { t, ink -> BtnLabel(t, ink) }
                    CardButton(0, BtnTone.Plain, "用手机找种子", onDht, Modifier.weight(1f)) { _, ink -> BtnLabel("用手机找种子", ink) }
                }
                why?.let { e -> DiagBox(PanPikpak.diag(e)) }
            }
        }
    }
}

/** 一步。st：0 还没到 · 1 正在做 · 2 做完了 · 3 没成。填色、抖动只在绘制时读，不带着重组。 */
@Composable
private fun Step(name: String, st: Int, idle: Boolean, fill: () -> Float, size: String, value: String, dx: () -> Float) {
    val ink by animateColorAsState(when (st) { 1 -> Page.ink; 3 -> Rose; 2 -> Page.muted; else -> Page.muted.copy(alpha = .5f) }, tween(240), label = "stepInk")
    val tint by animateColorAsState(when (st) { 3 -> Rose.copy(alpha = .2f); 2 -> Warm.copy(alpha = .09f); else -> Warm.copy(alpha = .2f) }, tween(320), label = "stepTint")
    val done = animateFloatAsState(if (st == 2) 1f else 0f, tween(260, easing = Curves.standard), label = "stepDone")
    Box(
        Modifier.fillMaxWidth().height(40.dp).graphicsLayer { translationX = dx() * density }.clip(RoundedCornerShape(12.dp)).background(veil(.055f))
            .drawBehind { drawRect(tint, size = Size(this.size.width * maxOf(fill(), done.value).coerceIn(0f, 1f), this.size.height)) },
    ) {
        if (idle) Sweep()
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Crossfade(st, Modifier.size(16.dp), tween(180), label = "stepMark") { s ->
                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                    when (s) { 0 -> Box(Modifier.size(4.dp).background(Warm.copy(alpha = .4f), RoundedCornerShape(50))); 1 -> LoadRing(Warm, 14.dp); 2 -> DrawnCheck(Warm, 16.dp); else -> DrawnCross(Rose, 14.dp) }
                }
            }
            Spacer(Modifier.width(10.dp))
            Txt(name, ink, 13.5.sp, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Txt(size, Page.muted, 11.5.sp, Modifier.weight(1f), maxLines = 1)
            Txt(value, if (st == 2) Page.muted else Page.ink, 13.sp, Modifier.padding(start = 8.dp), maxLines = 1)
        }
    }
}

/** 还没有进度可报时，一道淡光从左扫到右：看得出在做，没卡住。 */
@Composable
private fun Sweep() {
    val t = rememberInfiniteTransition(label = "sweep")
    val x by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = Curves.standard)), label = "x")
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width * .45f; val l = -w + (size.width + w) * x
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Warm.copy(alpha = .18f), Color.Transparent), l, l + w), Offset(l, 0f), Size(w, size.height))
    }
}

/** 两笔画出来的 ✕。 */
@Composable
private fun DrawnCross(color: Color, size: Dp) {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(90); p.animateTo(1f, tween(340, easing = Curves.decel)) }
    Canvas(Modifier.size(size)) {
        val m = this.size.minDimension; val lo = m * .2f; val d = m * .6f; val w = 2.dp.toPx()
        val a = (p.value * 2f).coerceAtMost(1f); val b = (p.value * 2f - 1f).coerceAtLeast(0f)
        if (a > 0f) drawLine(color, Offset(lo, lo), Offset(lo + d * a, lo + d * a), w, StrokeCap.Round)
        if (b > 0f) drawLine(color, Offset(lo + d, lo), Offset(lo + d - d * b, lo + d * b), w, StrokeCap.Round)
    }
}

/** 弹层关着时云端存完了（或没存下来）：底下冒一条，点一下回到弹层。 */
@Composable
internal fun CloudNews(low: Dp) {
    val it = Magnet.news
    var last by remember { mutableStateOf<PanItem?>(null) }
    if (it != null) last = it
    LaunchedEffect(it) { if (it != null) { delay(5000); if (Magnet.news === it) Magnet.news = null } }
    Box(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = low), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(it != null, enter = fadeIn(tween(280, easing = Curves.decel)) + slideInVertically(tween(280, easing = Curves.decel)) { h -> h / 4 }, exit = fadeOut(tween(200, easing = Curves.accel)) + slideOutVertically(tween(200, easing = Curves.accel)) { h -> h / 4 }) {
            val n = last ?: return@AnimatedVisibility
            val ok = n.stage == 1
            Row(Modifier.widthIn(max = 460.dp).fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF3A404C)).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(if (ok) "云端存好了" else n.err?.why ?: "云端没存下来", Page.INK, 13.5.sp, Modifier.weight(1f), maxLines = 1)
                val act = when { ok -> "查看"; n.share.cloud.late -> "接着等"; else -> "再试" }
                PressSurface({ Magnet.news = null; Magnet.ask = Magnet.Ask(n.link, n.share.state["page"].orEmpty()) }, Modifier.height(44.dp), RoundedCornerShape(12.dp), fill = Color.Transparent, pressedFill = veil(.08f), label = act) {
                    Txt(act, Warm, 13.5.sp, Modifier.padding(horizontal = 14.dp))
                }
            }
        }
    }
}
