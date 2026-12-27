package com.fuguang.lueying

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

internal val upIc = Ic("M12 4v11M7.500 10.500L12 15l4.500-4.500M5 20h14")
private val paper = Color(0xFFF5F4EF)

/** 「我的 › 更新」（原型 GRNey65kFGZfjYZtYD15ry）：两台手机，进度像水一样涨满，装好了换成新编号。没配另一台就只画这台。 */
@Composable
internal fun AmorUpPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { AmorUp.look(ctx) }
    val up = AmorUp
    val step = up.step
    val v = up.rel?.ver ?: 0
    val two = up.paired
    val name = up.peerName.ifEmpty { "另一台" }
    val me = Duo.brand.ifEmpty { "这台" }
    val needMe = up.fresh
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
        CardPageHead("更新", onBack = onBack)
        // 说明再长，底下的按钮也看得见
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.padding(top = 28.dp, bottom = 26.dp), verticalAlignment = Alignment.CenterVertically) {
            Phone(me, up.mine, Duo.brand == "三星", up.pm, step == "done" && up.mine >= v && v > 0, step == "mine", step == "bad" && up.who == "m", true)
            if (two) {
                Stream(step == "send", step == "cut", Modifier.padding(start = 10.dp, end = 8.dp, bottom = 34.dp))
                Phone(name, up.peer, name == "三星", up.ps, v > 0 && up.peer >= v, step == "peer", step == "bad" && up.who == "s", up.peer > 0 && step != "down")
            }
        }
        val mb = "${((up.rel?.size ?: 0L) / 1_000_000)} MB"
        val away = if (two && up.peer == 0) "${name}没连上" else if (two && up.peer < 0) "${name}要先手动装一次新版" else ""
        val pct = { f: Float -> "${(f * 100).toInt()}%" }
        val big = when (step) {
            "down" -> "正在下载"; "send" -> "传给$name"; "cut" -> "和${name}断开了"
            "peer" -> "${name}正在装"; "peerAsk" -> "在${name}上点一下「更新」"; "peerOk" -> "${name}好了"
            "mine" -> if (two) "轮到这台" else "正在装"; "ask" -> "等你点「更新」"; "no" -> "这台还没更新"
            "bad" -> if (up.who == "s") "${name}没装上" else "这台没装上"
            "done" -> if (two && up.peer in 1 until v) "这台好了" else if (two && up.peer >= v) "两台都好了" else "更新好了"
            else -> if (v > 0) "第 ${if (needMe || up.needPeer) v else up.mine} 版" else if (up.seek == "bad") "没查到新版" else "第 ${up.mine} 版"
        }
        val small = when (step) {
            "cut" -> "连上会接着传"; "mine" -> "Amor 会关掉，再自己打开"; "bad" -> up.why
            "done" -> if (two && up.peer in 1 until v) "${name}还是 ${up.peer}" else ""
            "" -> if (up.seek == "bad" && v == 0) "看看网络通不通" else if (v == 0) "正在看有没有新版" else if (needMe || up.needPeer) away.ifEmpty { mb } else away.ifEmpty { "已经是最新" }
            else -> ""
        }
        AnimatedContent(big to small, Modifier.fillMaxWidth().height(56.dp), transitionSpec = { (fadeIn(tween(240, 40, Curves.decel)) + slideInVertically(tween(260, 40, Curves.decel)) { it / 7 }) togetherWith (fadeOut(tween(180)) + slideOutVertically(tween(180, easing = Curves.accel)) { -it / 7 }) }, label = "say") { (b, s) ->
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                // 百分比跟着走，但不算换了一句话
                Txt(if (b == "正在下载") "$b ${pct(up.pm)}" else if (b == "传给$name") "$b ${pct(up.ps)}" else b, Page.ink, 19.sp, weight = FontWeight.SemiBold, maxLines = 1)
                if (s.isNotEmpty()) Txt(s, Page.muted, 14.sp, Modifier.padding(top = 5.dp), align = TextAlign.Center, maxLines = 2)
            }
        }
        val news = up.rel?.news.orEmpty()
        if (news.isNotEmpty() && (needMe || up.needPeer || step == "done")) Column(Modifier.padding(top = 14.dp).fillMaxWidth().background(CardBlock, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            news.forEach { Txt(it, Skin.soft, 15.sp, lineHeight = 22.sp) }
        }
        if (step == "bad" || up.seek == "bad") DiagBox(up.diag())
        Spacer(Modifier.height(14.dp))
        }
        val act = when {
            step == "down" || step == "send" || step == "cut" -> "stop"
            step == "bad" -> "fail"
            step == "ask" || step == "no" -> "me"
            step != "" && step != "done" -> ""
            up.seek == "bad" && v == 0 -> "seek"
            needMe && up.needPeer -> "both"
            up.needPeer -> "peer"
            needMe -> if (two && up.peer <= 0) "first" else "me"
            else -> ""
        }
        Crossfade(act, Modifier.padding(top = 10.dp).fillMaxWidth().height(64.dp), tween(200), label = "act") { a ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (a) {
                    "stop" -> Big("取消", 2) { up.cancel() }
                    "both" -> Big("两台都更新") { up.start(true) }
                    "peer" -> Big("更新$name") { up.start(true) }
                    "me" -> Big("更新这台") { up.start(false) }
                    "first" -> Big("先更新这台") { up.start(false) }
                    "seek" -> Big("再试一次") { up.look(ctx) }
                    "fail" -> { if (up.who == "s" && needMe) Big("只更新这台", 1) { up.start(false) }; Big("再试一次") { up.start(up.who == "s" || up.needPeer) } }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Big(text: String, kind: Int = 0, onClick: () -> Unit) {
    val fill = when (kind) { 0 -> Skin.accent; 1 -> CardBlock; else -> Color.Transparent }
    PressSurface(onClick, Modifier.weight(1f).height(54.dp), RoundedCornerShape(27.dp), fill = fill, pressedFill = if (kind == 0) fill else CardBlockPress, pressScale = .97f, label = text) {
        Txt(text, when (kind) { 0 -> Skin.onAccent; 1 -> Page.ink; else -> Page.muted }, 16.sp, Modifier.align(Alignment.Center), weight = if (kind == 2) FontWeight.Normal else FontWeight.SemiBold, maxLines = 1)
    }
}

/** 一台手机：[level] 涨到哪儿，编号有两层，水漫过的那半截换成深色字。 */
@Composable
private fun Phone(name: String, ver: Int, fold: Boolean, level: Float, ok: Boolean, busy: Boolean, bad: Boolean, lit: Boolean) {
    val full = level > 0f
    val lv by animateFloatAsState(if (ok && full) 1f else level, tween(220, easing = LinearEasing), label = "level")
    val tint by animateColorAsState(if (bad) CardRose else Skin.accent, tween(240), label = "tint")
    val wave = if (lv > 0f && lv < 1f) rememberInfiniteTransition(label = "wave").animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "w").value else 0f
    val breath = if (busy) rememberInfiniteTransition(label = "busy").animateFloat(1f, .4f, infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "b").value else 1f
    val shake = remember { Animatable(0f) }
    LaunchedEffect(bad) { if (bad) for (x in listOf(-6f, 6f, -3f, 0f)) shake.animateTo(x, tween(80)) }
    val frame = RoundedCornerShape(if (fold) 14.dp else 24.dp); val glass = RoundedCornerShape(if (fold) 10.dp else 19.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.graphicsLayer { translationX = shake.value.dp.toPx() }, verticalAlignment = Alignment.CenterVertically) {
            if (fold) Box(Modifier.width(6.dp).height(230.dp).background(Color(0xFF55534F), RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp)))
            Box(Modifier.size(if (fold) 106.dp else 112.dp, 236.dp).background(Color(0xFF0B0B0B), frame).border(2.dp, Color(0xFF6D6B66), frame).padding(6.dp)) {
                Box(Modifier.fillMaxSize().clip(glass).background(if (fold) Color(0xFF121211) else Color(0xFF292927))) {
                    Num(ver, paper, 1f)
                    Box(Modifier.fillMaxSize().drawWithContent {
                        if (lv <= 0f) return@drawWithContent
                        val a = if (lv < 1f) 5.dp.toPx() else 0f; val y0 = (size.height + a) * (1f - lv)
                        val p = Path().apply {
                            moveTo(0f, size.height); lineTo(0f, y0 + a * sin(2 * PI * wave).toFloat())
                            var x = 0f
                            while (x < size.width) { x = minOf(size.width, x + 4f); lineTo(x, y0 + a * sin(2 * PI * (x / size.width * 1.3f + wave)).toFloat()) }
                            lineTo(size.width, size.height); close()
                        }
                        clipPath(p) { drawRect(tint); this@drawWithContent.drawContent() }
                    }) {
                        Num(ver, Skin.onAccent, breath)
                        if (ok) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)) { DrawnCheck(Skin.onAccent, 28.dp) }
                    }
                }
            }
        }
        val ink by animateColorAsState(if (lit) Page.ink else Page.muted, tween(240), label = "ink")
        Txt(name, ink, 14.sp, Modifier.padding(top = 14.dp), maxLines = 1)
    }
}

@Composable
private fun Num(ver: Int, color: Color, alpha: Float) {
    AnimatedContent(ver, Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }, transitionSpec = { (fadeIn(tween(260)) + slideInVertically(tween(420, easing = Curves.decel)) { it / 7 }) togetherWith (fadeOut(tween(200)) + slideOutVertically(tween(420, easing = Curves.decel)) { -it / 7 }) }, label = "ver") { n ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (n > 0) Txt("$n", color, 31.sp, weight = FontWeight.SemiBold, maxLines = 1) }
    }
}

/** 两台中间的那串点：在传就往右流，断了变红停住。 */
@Composable
private fun Stream(run: Boolean, cut: Boolean, modifier: Modifier) {
    val c by animateColorAsState(if (cut) CardRose else if (run) Skin.accent else Page.muted.copy(alpha = .5f), tween(260), label = "dots")
    val k = if (run) rememberInfiniteTransition(label = "flow").animateFloat(0f, 1f, infiniteRepeatable(tween(700, easing = LinearEasing)), label = "f").value else 0f
    Canvas(modifier.size(62.dp, 20.dp)) {
        val gap = 20.dp.toPx()
        for (i in -1..3) {
            val x = (i + k) * gap + 11.dp.toPx(); val edge = (minOf(x, size.width - x) / 12.dp.toPx()).coerceIn(0f, 1f)
            if (edge > 0f) drawCircle(c.copy(alpha = c.alpha * edge), 3.dp.toPx(), Offset(x, size.height / 2))
        }
    }
}
