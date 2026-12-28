package com.fuguang.lueying

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val chevIc = Ic("M9.5 6l6 6-6 6")
private val OK get() = if (Skin.light) Color(0xFF2F8A4E) else Color(0xFF7FCF98)

/** 展开和收起：展开慢一点，收起快一点。 */
private val openIn = expandVertically(tween(360, easing = Curves.decel), expandFrom = Alignment.Top) + fadeIn(tween(260, 60))
private val closeOut = shrinkVertically(tween(240, easing = Curves.standard), shrinkTowards = Alignment.Top) + fadeOut(tween(130))

/**
 * 聊天里的运行卡（原型 PYbPXZtqea1RoPJhgjsVE8）：同一张卡从勾选、逐条跑、出结果到恢复，行不换、位置不跳，
 * 状态都在每行最右边同一个地方变：勾 → 圆点 → 转圈 → ✓ 或 ✗ → 恢复了。没勾的行自己收起来。
 */
@Composable
internal fun AdbCard(ref: String) {
    val j = remember(ref) { AdbJob.get(ref) }
    if (j == null) { Txt("这张卡过期了", Page.muted, 13.5.sp, Modifier.padding(vertical = 8.dp)); return }
    // 说了「不用」：先淡再收，留一句
    AnimatedVisibility(j.phase == "drop", enter = openIn, exit = closeOut) { Txt(if (j.kind == "gate") "没打开" else "没动", Page.muted, 13.5.sp, Modifier.padding(vertical = 6.dp)) }
    AnimatedVisibility(j.phase != "drop", enter = openIn, exit = shrinkVertically(tween(280, 60, Curves.standard), shrinkTowards = Alignment.Top) + fadeOut(tween(140))) {
        Column(Modifier.padding(vertical = 6.dp).widthIn(max = 460.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Skin.accent.copy(alpha = .08f)).padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp)) {
            when (j.kind) {
                "files" -> FilesBody(j)
                "rec" -> RecBody(j)
                else -> DoBody(j)
            }
        }
    }
}

// ---- 一行 ----

/** 最右边那一格。[tick] 不为空是还能勾；[st] 不为空是跑起来了。 */
@Composable
private fun Mark(tick: Boolean?, st: String?) {
    val kind = st ?: if (tick == null) "" else "tick"
    AnimatedContent(kind, transitionSpec = { (scaleIn(spring(dampingRatio = .62f, stiffness = 560f), initialScale = .5f) + fadeIn(tween(140))) togetherWith fadeOut(tween(90)) }, label = "mark", contentAlignment = Alignment.Center) { k ->
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            when (k) {
                "tick" -> Tick(tick == true)
                "wait" -> Box(Modifier.size(5.dp).background(Page.muted, CircleShape))
                "run" -> LoadRing(Skin.accent, 17.dp)
                "ok" -> Drawn(OK) { moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7.5f) }
                "bad" -> Drawn(Skin.danger) { moveTo(7f, 7f); lineTo(17f, 17f); moveTo(17f, 7f); lineTo(7f, 17f) }
                "un" -> Drawn(Page.muted) { moveTo(8.5f, 5f); lineTo(4.5f, 9f); lineTo(8.5f, 13f); moveTo(4.5f, 9f); lineTo(14f, 9f); cubicTo(20.7f, 9f, 20.7f, 19f, 14f, 19f); lineTo(9f, 19f) }
            }
        }
    }
}

/** 从左到右画出来的图案，24 格。 */
@Composable
private fun Drawn(color: Color, d: Path.() -> Unit) {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(300, 40, Curves.decel)) }
    val all = remember { Path().apply(d) }
    Canvas(Modifier.size(20.dp)) {
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            clipRect(0f, 0f, 24f * p.value, 24f) { drawPath(all, color, style = Stroke(2.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        }
    }
}

@Composable
private fun Tick(on: Boolean) {
    val fill by animateColorAsState(if (on) Skin.accent else veil(.16f), tween(160), label = "tickFill")
    val p by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 200 else 90, easing = Curves.decel), label = "tick")
    val ink = Skin.onAccent
    Canvas(Modifier.size(20.dp).background(fill, RoundedCornerShape(7.dp))) {
        val u = size.width / 20f; val a = Offset(5.5f * u, 10.4f * u); val b = Offset(8.5f * u, 13.4f * u); val c = Offset(14.5f * u, 6.8f * u)
        val w = 2.2f * u
        if (p > 0f) drawLine(ink, a, a + (b - a) * (p / .35f).coerceAtMost(1f), w, StrokeCap.Round)
        if (p > .35f) drawLine(ink, b, b + (c - b) * ((p - .35f) / .65f), w, StrokeCap.Round)
    }
}

/** [tick] 点一下换勾，空的是这行不用勾。 */
@Composable
private fun Line(name: String, sub: String, value: String, tick: Boolean?, st: String?, at: Float = -1f, lead: (@Composable () -> Unit)? = null, onLead: (() -> Unit)? = null, onTick: () -> Unit = {}) {
    val hap = LocalHapticFeedback.current
    val dx = remember { Animatable(0f) }
    var was by remember { mutableStateOf(st) }
    LaunchedEffect(st) {
        if (was != st) {
            val from = was; was = st
            if (from == "run" && st == "ok") hap.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (from == "run" && st == "bad") { hap.performHapticFeedback(HapticFeedbackType.LongPress); dx.animateTo(0f, keyframes { durationMillis = 340; -4f at 70; 4f at 150; -3f at 230 }) }
        }
    }
    val ink by animateColorAsState(if (st == "wait") Page.muted else Page.ink, tween(260), label = "lineInk")
    Row(Modifier.fillMaxWidth().graphicsLayer { translationX = dx.value * density }, verticalAlignment = Alignment.CenterVertically) {
        val body: @Composable (Boolean) -> Unit = { pr ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).alpha(if (pr) .6f else 1f).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (lead != null) { lead(); Spacer(Modifier.width(12.dp)) }
                Column(Modifier.weight(1f)) {
                    Txt(name, ink, 15.sp, lineHeight = 21.sp, maxLines = 2)
                    AnimatedVisibility(sub.isNotEmpty(), enter = openIn, exit = closeOut) {
                        AnimatedContent(sub, transitionSpec = { fadeIn(tween(200, 40)) togetherWith fadeOut(tween(100)) }, label = "sub") { s -> Txt(s, if (st == "bad") Skin.danger else Page.muted, 13.sp, Modifier.padding(top = 1.dp), lineHeight = 19.sp, maxLines = 4) }
                    }
                    AnimatedVisibility(at >= 0f, enter = openIn, exit = closeOut) {
                        val w by animateFloatAsState(at.coerceIn(0f, 1f), tween(180, easing = LinearEasing), label = "bar")
                        Box(Modifier.padding(top = 7.dp, bottom = 2.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(veil(.1f))) { Box(Modifier.fillMaxHeight().fillMaxWidth().graphicsLayer { scaleX = w; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f) }.background(Skin.accent)) }
                    }
                }
                if (value.isNotEmpty() && st == null) { Spacer(Modifier.width(10.dp)); Txt(value, Page.muted, 14.sp, maxLines = 1) }
            }
        }
        // 左边点开看、右边勾的分两块；没有左边的，整行都能勾
        if (onLead != null) Pressable(onLead, Modifier.weight(1f), label = "看 $name") { body(it) }
        else if (tick != null && st == null) Pressable(onTick, Modifier.weight(1f), label = name) { body(it) }
        else Box(Modifier.weight(1f)) { body(false) }
        if (tick != null || st != null) {
            if (st == null) Pressable(onTick, label = (if (tick == true) "不选 " else "选 ") + name) { pr -> Box(Modifier.size(width = 44.dp, height = 52.dp).graphicsLayer { val k = if (pr) .84f else 1f; scaleX = k; scaleY = k }.padding(end = 0.dp), contentAlignment = Alignment.CenterEnd) { Mark(tick, null) } }
            else Box(Modifier.size(width = 44.dp, height = 52.dp), contentAlignment = Alignment.CenterEnd) { Mark(null, st) }
        }
    }
}

@Composable
private fun Big(text: String, primary: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val dim by animateFloatAsState(if (enabled) 1f else .4f, tween(180), label = "big")
    val fill by animateColorAsState(if (primary) Skin.accent else if (danger) Skin.danger.copy(alpha = .2f) else veil(.09f), tween(200), label = "bigFill")
    PressSurface(onClick, modifier.height(44.dp).alpha(dim), fill = fill, pressedFill = if (primary) Skin.accent.copy(alpha = .8f) else veil(.16f), pressScale = .96f, enabled = enabled, label = text) {
        AnimatedContent(text, transitionSpec = { fadeIn(tween(160, 30)) togetherWith fadeOut(tween(90)) }, label = "bigText") { t ->
            Txt(t, if (primary) Skin.onAccent else if (danger) Skin.danger else Page.ink, 14.5.sp, Modifier.padding(horizontal = 14.dp), weight = if (primary) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
        }
    }
}

@Composable
private fun Seg(all: List<String>, at: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        all.forEachIndexed { i, t ->
            val fill by animateColorAsState(if (i == at) Skin.accent.copy(alpha = .24f) else veil(.05f), tween(200), label = "seg")
            PressSurface({ onPick(i) }, Modifier.height(40.dp), shape = RoundedCornerShape(14.dp), fill = fill, pressedFill = Skin.accent.copy(alpha = .3f), pressScale = .94f, label = t) { Txt(t, if (i == at) Page.ink else Page.muted, 14.sp, Modifier.padding(horizontal = 14.dp), maxLines = 1) }
        }
    }
}

@Composable
private fun Head(text: String) = Txt(text, Skin.accent, 13.sp, Modifier.padding(top = 6.dp, bottom = 2.dp))

// ---- 勾了再做的那种，剪贴板、虚拟定位、等打开也是它 ----

@Composable
private fun DoBody(j: AdbJob) {
    val ctx = LocalContext.current
    val ask = j.phase == "ask"; val many = j.items.size > 1
    // 别处恢复了要跟着变
    AdbLog.ver
    if (j.kind == "clip") Pair2(j.phase == "run" || AdbLink.clipOn && j.phase == "done" && j.steps.firstOrNull()?.let { j.face(it) } == "ok", null, j.steps.any { it.st == "bad" })
    if (j.kind == "map") MapPart(j)
    j.devs.forEachIndexed { k, d ->
        val named = j.kind == "do" && (j.devs.size > 1 || AdbLink.paired)
        AnimatedVisibility(k == 0 || !ask, enter = openIn, exit = closeOut) {
            Column {
                if (named) AnimatedContent(if (ask) j.devs.joinToString("、") { AdbJob.name(it) } else AdbJob.name(d), transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "dev") { Head(it) }
                j.items.forEachIndexed { i, it ->
                    val s = j.steps.firstOrNull { it.item == i && it.dev == d }
                    AnimatedVisibility(if (ask) k == 0 else s != null, enter = openIn, exit = closeOut) {
                        val far = j.kind == "map" && ask && j.x.has("ha") && AdbRules.far(j.x.optDouble("a"), j.x.optDouble("o"), j.x.optDouble("ha"), j.x.optDouble("ho")) > 60_000
                        Line(it.name, if (s != null) (if (s.st == "wait") "" else if (s.at >= 0f) "${(s.at * 100).toInt()}%" else s.say) else if (far) "跨城，容易跳回真实位置" else it.note,
                            if (j.kind == "map" && ask) { j.ver; j.x.optString("n") + AdbMock.PACE[j.x.optInt("p")].let { p -> if (p.second > 0) "，${p.first} ${p.second} km/h" else "" } } else it.value,
                            if (many && ask) it.on else null, s?.let { x -> j.face(x) }, s?.at ?: -1f) { it.on = !it.on }
                    }
                }
            }
        }
    }
    val cmd = j.items.filter { it.on && it.cmd.isNotEmpty() }.joinToString("\n") { it.cmd }
    AnimatedVisibility(ask && j.items.any { it.cmd.isNotEmpty() }, enter = openIn, exit = closeOut) { Cmd(cmd) }
    AnimatedVisibility(ask, enter = openIn, exit = closeOut) {
        val n = j.items.count { it.on }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (j.kind != "gate") Big("不用", false, Modifier.weight(1f)) { j.no() }
            Big(j.yes + if (n in 1 until j.items.size) " $n 项" else "", true, Modifier.weight(1f), enabled = n > 0) { j.go() }
        }
    }
    AnimatedVisibility(j.phase == "done" && j.back.isNotEmpty() && (j.left().isNotEmpty() || j.undoing), enter = openIn, exit = closeOut) {
        Big(if (j.undoing) "正在恢复" else j.back, false, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !j.undoing) { j.undo() }
    }
    // 只有手能点的两处，直接送过去
    val power = j.x.optString("power")
    AnimatedVisibility(j.phase == "done" && power.isNotEmpty(), enter = openIn, exit = closeOut) {
        Big("去把省电策略点成「无限制」", false, Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val a = Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")).putExtra("package_name", power).putExtra("package_label", Phone.appName(ctx, power)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(a) }.isFailure) runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$power")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
    AnimatedVisibility(j.phase == "done" && j.steps.any { it.st == "bad" && it.dev == 0 && it.say.contains(Adb.SAFE) }, enter = openIn, exit = closeOut) {
        Big("去打开「USB 调试（安全设置）」", false, Modifier.fillMaxWidth().padding(top = 8.dp)) { develop(ctx, "adb_input") }
    }
}

@Composable
private fun Cmd(cmd: String) {
    var on by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (on) 90f else 0f, tween(260, easing = Curves.standard), label = "cmd")
    Column {
        Pressable({ on = !on }, label = "命令") { pr ->
            Row(Modifier.height(40.dp).alpha(if (pr) .6f else 1f), verticalAlignment = Alignment.CenterVertically) {
                SvgIcon(chevIc, Page.muted, 14.dp, stroke = 1.8f, modifier = Modifier.graphicsLayer { rotationZ = turn }); Spacer(Modifier.width(6.dp)); Txt("命令", Page.muted, 13.sp)
            }
        }
        AnimatedVisibility(on, enter = openIn, exit = closeOut) {
            Txt(cmd.ifEmpty { "没选" }, Page.ink.copy(alpha = .8f), 12.5.sp, Modifier.fillMaxWidth().background(Skin.well(.26f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp), lineHeight = 20.sp, family = FontFamily.Monospace)
        }
    }
}

@Composable
private fun MapPart(j: AdbJob) {
    j.ver
    val ask = j.phase == "ask"; val near = remember { AdbMock.spots() }
    val gone = j.phase == "done" && j.steps.firstOrNull()?.let { j.face(it) } != "ok"
    val dim by animateFloatAsState(if (gone) .45f else 1f, tween(260), label = "mapDim")
    Column(Modifier.padding(top = 6.dp).alpha(dim)) {
        AdbMap(j.x.optDouble("a"), j.x.optDouble("o"), !ask) { a, o -> j.spot("选的点", a, o) }
        AnimatedVisibility(ask, enter = openIn, exit = closeOut) {
            Column(Modifier.padding(top = 4.dp)) {
                if (near.size > 1 || near.any { it.name != j.x.optString("n") }) Seg(near.map { it.name }, near.indexOfFirst { it.name == j.x.optString("n") }) { near[it].let { s -> j.spot(s.name, s.lat, s.lng) } }
                Seg(AdbMock.PACE.map { it.first }, j.x.optInt("p")) { j.pace(it) }
            }
        }
    }
}

/** 两台手机中间有东西在走。[dir]：0 这台到另一台、1 反过来、空的来回走。 */
@Composable
private fun Pair2(go: Boolean, dir: Int?, cut: Boolean) {
    val t by rememberInfiniteTransition(label = "duo").animateFloat(0f, 2f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "duoT")
    val lit by animateFloatAsState(if (go) 1f else 0f, tween(260), label = "duoLit")
    val turn by animateFloatAsState(if (dir == 1) 180f else 0f, tween(300, easing = Curves.standard), label = "duoTurn")
    val gap by animateFloatAsState(if (cut) 6f else 0f, spring(dampingRatio = .5f, stiffness = 420f), label = "duoCut")
    val line = if (cut) Skin.danger else veil(.18f); val dot = Skin.accent
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Phone1(AdbJob.name(0))
        Canvas(Modifier.padding(horizontal = 12.dp).size(88.dp, 12.dp).graphicsLayer { rotationZ = turn }) {
            val y = size.height / 2; val m = size.width / 2; val g = gap * density
            drawLine(line, Offset(0f, y), Offset(m - g, y), 2.dp.toPx(), StrokeCap.Round); drawLine(line, Offset(m + g, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round)
            if (lit > 0f && !cut) for (i in 0..2) {
                val p = (t + i / 3f) % 1f; val back = dir == null && t % 2f >= 1f
                val a = (if (p < .15f) p / .15f else if (p > .85f) (1 - p) / .15f else 1f) * lit; val w = 10.dp.toPx()
                drawRoundRect(dot.copy(alpha = a), Offset((if (back) 1 - p else p) * (size.width - w), y - w / 2), Size(w, w), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            }
        }
        Phone1(AdbJob.name(1))
    }
}
@Composable
private fun Phone1(n: String) = Box(Modifier.size(56.dp, 84.dp).background(veil(.06f), RoundedCornerShape(12.dp)).border(1.5.dp, veil(.16f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Txt(n, Page.muted, 13.sp, maxLines = 1) }

// ---- 动过哪些地方 ----

@Composable
private fun RecBody(j: AdbJob) {
    val ask = j.phase == "ask"
    AdbLog.ver
    // 一样东西在别处恢复了，就不用再勾
    fun can(i: AdbItem) = i.x.optString("no").isEmpty()
    val days = remember(j) { j.items.map { AdbFiles.day(it.x.optLong("at") / 1000).substringBefore(' ') }.distinct() }
    fun day(i: AdbItem) = AdbFiles.day(i.x.optLong("at") / 1000).substringBefore(' ')
    days.forEachIndexed { k, d ->
        AnimatedVisibility(ask || j.items.indices.any { i -> day(j.items[i]) == d && j.steps.any { it.item == i } }, enter = openIn, exit = closeOut) {
            Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(d, Skin.accent, 13.sp, Modifier.weight(1f))
                // 比这天新的都勾上，恢复完就回到这天结束时的样子
                if (k > 0 && ask) Pressable({ j.items.forEach { it.on = can(it) && days.indexOf(day(it)) < k } }, label = "回到这天") { pr -> Txt("回到这天", if (pr) Page.ink else Page.muted, 13.sp, Modifier.padding(start = 12.dp, top = 11.dp, bottom = 11.dp)) }
            }
        }
        j.items.forEachIndexed { i, it ->
            if (day(it) == d) key(i) {
                val s = j.steps.firstOrNull { it.item == i }
                AnimatedVisibility(ask || s != null, enter = openIn, exit = closeOut) {
                    val was = (if (it.was.isEmpty()) "" else it.was + " → ") + it.note
                    Line(it.name, if (s != null && s.st != "wait") s.say else AdbJob.name(it.x.optInt("d")) + "，" + was, if (can(it)) "" else it.x.optString("no"), if (can(it) && ask) it.on else null, s?.st) { it.on = !it.on }
                }
            }
        }
    }
    AnimatedVisibility(ask, enter = openIn, exit = closeOut) {
        val n = j.items.count { it.on }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Big("不用", false, Modifier.weight(1f)) { j.no() }
            Big(if (n == 0) "全部恢复" else "恢复 $n 项", true, Modifier.weight(1f)) { if (n == 0) j.items.forEach { it.on = can(it) }; j.go() }
        }
    }
}

// ---- 翻文件、扔文件 ----

@Composable
private fun FilesBody(j: AdbJob) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val ask = j.phase == "ask"; val send = j.x.optBoolean("send"); val dev = j.devs[0]
    j.ver
    var from by remember { mutableStateOf("") }; var show by remember { mutableIntStateOf(if (send) 6 else 12) }; var sure by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf("") }; var seeWhy by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { us ->
        scope.launch {
            val l = withContext(Dispatchers.IO) { us.map { u -> runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }; fact(ctx, u) } }
            j.items.removeAll { i -> l.any { it.x.optString("p") == i.x.optString("p") } }; j.items.addAll(0, l); from = ""; j.save()
        }
    }
    LaunchedEffect(sure) { if (sure) { delay(4000); sure = false } }
    LaunchedEffect(seeWhy) { if (seeWhy.isNotEmpty()) { delay(3500); seeWhy = "" } }
    fun turn(d: Int) {
        if (j.load == "go" || d == dev) return
        j.devs = listOf(d); j.items.clear(); j.load = "go"; from = ""; j.ver += 1
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { AdbTools.scan(d, j.x.optString("q")) } }
            r.onSuccess { (l, m) -> j.items.addAll(AdbTools.items(l, emptySet())); j.x.put("miss", JSONArray(m)); j.load = "" }.onFailure { j.load = DuoHost.why(it) }
            j.save()
        }
    }
    val moving = j.act == "send" && j.phase == "run"
    if (send || j.act == "send") Pair2(moving, dev, j.act == "send" && j.steps.any { it.st == "bad" })
    if (send) AnimatedVisibility(ask, enter = openIn, exit = closeOut) { Seg(listOf("${AdbJob.name(0)} → ${AdbJob.name(1)}", "${AdbJob.name(1)} → ${AdbJob.name(0)}"), dev) { turn(it) } }
    if (j.load == "go") { Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) { LoadRing(Skin.accent, 17.dp); Spacer(Modifier.width(10.dp)); Txt("正在翻${AdbJob.name(dev)}", Page.muted, 14.sp) } }
    else if (j.load.isNotEmpty()) Txt(j.load, Skin.danger, 13.5.sp, Modifier.padding(vertical = 12.dp), lineHeight = 20.sp)
    val kinds = remember(j.items.size, j.ver) { j.items.groupingBy { it.note }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    fun hit(i: AdbItem) = when (from) { "" -> true; "重复的" -> i.x.optBoolean("w"); "大的" -> i.x.optLong("s") > 100_000_000; else -> i.note == from }
    val tabs = listOf("全部") + kinds + listOfNotNull("重复的".takeIf { j.items.any { it.x.optBoolean("w") } }, "大的".takeIf { j.items.any { it.x.optLong("s") > 100_000_000 } })
    AnimatedVisibility(ask && tabs.size > 2, enter = openIn, exit = closeOut) {
        // 换一类时，看不见的那些勾跟着去掉，不会误删
        Seg(tabs, tabs.indexOf(from.ifEmpty { "全部" })) { i -> from = if (i == 0) "" else tabs[i]; sure = false; show = 12; j.items.forEach { if (!hit(it)) it.on = false } }
    }
    val rows = j.items.withIndex().filter { (_, i) -> !ask || hit(i) }
    rows.take(if (ask) show else 300).forEach { (n, i) ->
        key(i.x.optString("p")) {
            val s = j.steps.firstOrNull { it.item == n }; val p = i.x.optString("p")
            Line(i.name, if (seen == p) "正在打开" else if (s != null && s.st != "wait") (if (s.at >= 0f) "${(s.at * 100).toInt()}%" else s.say) else listOf(i.note, AdbFiles.day(i.x.optLong("t")).takeIf { i.x.optLong("t") > 0 }, AdbFiles.size(i.x.optLong("s"))).filterNotNull().joinToString("，"),
                "", if (ask) i.on else null, s?.st, s?.at ?: -1f, { Kind(i.name) }, if (!ask) null else ({
                    if (seen.isEmpty()) { seen = p; scope.launch { val w = withContext(Dispatchers.IO) { if (p.startsWith("content:")) (if (runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) "" else "手机上没有能打开它的 App") else AdbFiles.see(p, dev, i.x.optLong("s")) }; seen = ""; seeWhy = w } }
                })) { i.on = !i.on; sure = false }
        }
    }
    if (ask && rows.isEmpty() && j.load.isEmpty()) Txt("没有", Page.muted, 14.sp, Modifier.padding(vertical = 14.dp))
    AnimatedVisibility(seeWhy.isNotEmpty(), enter = openIn, exit = closeOut) { Txt(seeWhy, Skin.danger, 13.sp, Modifier.padding(vertical = 6.dp)) }
    if (ask && rows.size > show) Pressable({ show += 20 }, Modifier.fillMaxWidth(), label = "再看一些") { pr -> Txt("还有 ${rows.size - show} 个", if (pr) Page.ink else Page.muted, 13.5.sp, Modifier.padding(vertical = 12.dp)) }
    val miss = j.x.optJSONArray("miss")?.let { m -> (0 until m.length()).map { m.getString(it) } }.orEmpty()
    if (ask && miss.isNotEmpty()) Txt("系统不让看${miss.joinToString("、")}自己的目录", Page.muted, 13.sp, Modifier.padding(vertical = 6.dp), lineHeight = 19.sp)
    AnimatedVisibility(ask, enter = openIn, exit = closeOut) {
        val n = j.items.count { it.on }; val own = j.items.any { it.on && it.x.optString("p").startsWith("content:") }
        fun go(a: String) { j.act = a; j.x.put("act", a); j.go() }
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (send && dev == 0) Big("从手机里挑", false, Modifier.fillMaxWidth()) { runCatching { pick.launch(arrayOf("*/*")) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!send) Big("存到下载", false, Modifier.weight(1f), enabled = n > 0 && !own) { go("keep") }
                if (AdbLink.paired) Big("扔给${AdbJob.name(1 - dev)}" + if (send && n > 0) " $n 个" else "", true, Modifier.weight(1f), enabled = n > 0) { go("send") }
            }
            if (!send) Big(if (sure) "确定删这 $n 个，找不回来" else if (n > 0) "删除 $n 个" else "删除", false, Modifier.fillMaxWidth(), enabled = n > 0 && !own, danger = true) { if (sure) go("rm") else sure = true }
        }
    }
    // 没传完的接着传，从断的地方开始
    AnimatedVisibility(j.phase == "done" && j.act == "send" && j.steps.any { it.st == "bad" }, enter = openIn, exit = closeOut) {
        Big("接着传", true, Modifier.fillMaxWidth().padding(top = 8.dp)) { j.again() }
    }
    if (j.phase == "done" && j.act == "send" && j.steps.any { it.st == "ok" }) Txt("在${AdbJob.name(1 - dev)}的「下载/双机互联」里", Page.muted, 13.sp, Modifier.padding(top = 6.dp))
}

/** 从系统选文件那页挑来的一个。 */
private fun fact(ctx: android.content.Context, u: Uri): AdbItem {
    var n = "文件"; var s = 0L
    runCatching { ctx.contentResolver.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) { c.getColumnIndex(OpenableColumns.DISPLAY_NAME).let { if (it >= 0) n = c.getString(it) ?: n }; c.getColumnIndex(OpenableColumns.SIZE).let { if (it >= 0) s = c.getLong(it) } } } }
    return AdbItem(n, "你挑的", "", "", "", "", "file", true, JSONObject().put("p", u.toString()).put("s", s))
}

@Composable
private fun Kind(n: String) {
    val e = n.substringAfterLast('.', "").uppercase().take(4)
    val c = when (e) { "PDF" -> Color(0xFFC9655C); "XLS", "XLSX", "CSV" -> Color(0xFF5B9B73); "DOC", "DOCX", "TXT" -> Color(0xFF5E86BD); "JPG", "JPEG", "PNG", "HEIC", "WEBP", "GIF" -> Color(0xFF9A7BB5); "MP4", "MOV", "MKV" -> Color(0xFF4E8C99); else -> Color(0xFF82868E) }
    Box(Modifier.size(42.dp).background(c.copy(alpha = .22f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { Txt(e.ifEmpty { "文件" }, if (Skin.light) c else Color.White.copy(alpha = .85f), if (e.length > 3) 10.sp else 11.sp, weight = FontWeight.SemiBold, maxLines = 1) }
}
