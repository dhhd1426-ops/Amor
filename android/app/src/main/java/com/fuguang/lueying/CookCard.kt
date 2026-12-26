package com.fuguang.lueying

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * 步骤卡（原型 7qvkRGVDxHQo2CcweyCreE）。和闹钟卡、计时卡一家：同一片湖、同样大小、同一层悬浮（LifeFloatLayer）。
 * 一步是一块踏脚石：做完一步石灯亮起，白鹭飞到下一块；横着拖能先走一遍看看，松手回到现在这步。要等的那步右下角是开始 / 暂停，不用等的是打勾。
 */

/** 一张步骤卡的界面状态：聊天里那张和悬浮那张共用。 */
internal class CookUi(val cook: Cook) : CardSpot() {
    val live = LifeLive(); val fx = CookFx(); val n = cook.steps.size
    var now by mutableLongStateOf(System.currentTimeMillis())
    /** 横着拖到哪（0..步数）；空 = 没在拖。 */
    var drag by mutableStateOf<Float?>(null)
    var tab by mutableIntStateOf(0)
    val i get() = Cooks.at(cook).i
    val end get() = drag == null && i >= n
    val fin get() = drag == null && Cooks.fin(cook, now)
    /** 正看着哪一步、这一步过了几分。 */
    fun at(): Pair<Int, Float> { drag?.let { return CookData.split(it, n) }; val q = i; return if (q >= n) n - 1 to 1f else q to (if (fin) 1f else CookData.part(cook.steps[q].sec, Cooks.left(cook, now))) }
    fun walked(): Float { if (end) return n.toFloat(); val (a, k) = at(); return a + k }
    var hour by mutableFloatStateOf(CookFx.hour(walked(), n))
}

private val Snow = Color.White
private val Under = Shadow(Color.Black.copy(alpha = .36f), Offset(0f, 2f), 12f)
private fun ink(c: FloatArray, a: Float = 1f) = Color(c[0].coerceIn(0f, 255f) / 255f, c[1].coerceIn(0f, 255f) / 255f, c[2].coerceIn(0f, 255f) / 255f, a)
private fun springy(k: Float, c: Float) = spring<Float>(dampingRatio = c / (2 * sqrt(k)), stiffness = k)

@Composable
internal fun CookDrive(ui: CookUi, playing: Boolean) {
    LaunchedEffect(Unit) { CookRock.load() }
    val run = Cooks.ring(ui.cook)?.endAt ?: 0L
    LaunchedEffect(ui, playing, run, ui.i) { ui.now = System.currentTimeMillis(); if (playing && run > 0) while (true) { withFrameNanos { }; ui.now = System.currentTimeMillis(); if (ui.now > run) break } }
    // 天色跟着走：差得出来才动一次
    val to by remember(ui) { derivedStateOf { (CookFx.hour(ui.walked(), ui.n) * 50).roundToInt() / 50f } }
    LaunchedEffect(ui, to) { if (WxStage.still) ui.hour = to else if (ui.hour != to) animate(ui.hour, to, animationSpec = springy(90f, 19f)) { v, _ -> ui.hour = v } }
    ui.live.hour = ui.hour; ui.live.hz = CookFx.HZ; ui.live.boat = -1f; ui.live.dim = 0f
    WxStage.touch(ui.live)
}

/** 挂在回复下面的那张。 */
@Composable
internal fun CookChatCard(ref: String) {
    val cook = remember(ref) { CookData.parse(ref) } ?: return
    val ui = remember(ref) { CookUi(cook) }
    val screen = LocalView.current
    var near by remember { mutableStateOf(false) }; var seen by remember { mutableStateOf(false) }; var press by remember { mutableStateOf(false) }
    val fresh = remember(ref) { System.currentTimeMillis() - cook.made < 60_000L }
    val rise = remember(ref) { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(ref) { if (rise.value < 1f) rise.animateTo(1f, tween(500, easing = Curves.decel)) }
    val sc by animateFloatAsState(if (press) .982f else 1f, tween(if (press) 90 else 180, easing = Curves.decel), label = "cookPress")
    val away = LifeFloat.ui === ui && LifeFloat.lifted
    val on = seen && Shell.chatShown
    if (LifeFloat.ui !== ui) CookDrive(ui, on)
    Box(
        Modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(2f)
            .onGloballyPositioned {
                val p = it.positionInRoot(); ui.at = p; ui.size = Size(it.size.width.toFloat(), it.size.height.toFloat())
                val pad = it.size.height; near = p.y + it.size.height > -pad && p.y < screen.rootView.height + pad; seen = p.y + it.size.height > 0 && p.y < screen.rootView.height
            }
            .graphicsLayer {
                scaleX = sc; scaleY = sc; alpha = if (away) .01f else rise.value; translationY = (1f - rise.value) * 14.dp.toPx()
                shape = LifeClip(size.height, 22.dp.toPx()); clip = true
            }
            .semantics { role = Role.Button; contentDescription = "${cook.name}的步骤"; onClick { LifeFloat.rise(ui); true } },
    ) { CookTop(ui, { 0f }, draw = near, playing = on && !(away && LifeFloat.open), onPress = { press = it }, onTap = { LifeFloat.rise(ui) }, onFirst = {}) }
}

/** 卡片上半截：湖、踏脚石、字、右下角的打勾或计时。up = 升起来多少（0..1）。 */
@Composable
internal fun CookTop(ui: CookUi, up: () -> Float, draw: Boolean, playing: Boolean, onPress: (Boolean) -> Unit, onTap: () -> Unit, onFirst: () -> Unit) {
    val c = ui.cook; val hour = ui.hour; val tap by rememberUpdatedState(onTap); val pressed by rememberUpdatedState(onPress); val haptic = LocalHapticFeedback.current; val scope = rememberCoroutineScope()
    // 拖到一半卡片没了（滑走、收起）：别把画面卡在半路
    DisposableEffect(ui) { onDispose { ui.drag = null } }
    val base = Life.panel(hour, 0f); val shade = FloatArray(3) { base[it] * .8f }
    Box(
        Modifier.fillMaxWidth().aspectRatio(2f).background(Brush.verticalGradient(listOf(ink(Life.tint(hour, 0)), ink(Life.tint(hour, 1)))))
            .pointerInput(ui) {
                var back: Job? = null
                awaitEachGesture {
                    val d = awaitFirstDown(); pressed(true)
                    val go = awaitHorizontalTouchSlopOrCancellation(d.id) { q, _ -> q.consume() }
                    if (go != null) {
                        pressed(false); back?.cancel(); ui.drag = null
                        val x0 = go.position.x; val far = ui.n - .001f; val from = if (ui.i >= ui.n) far else ui.walked().coerceAtMost(ui.i + .99f)
                        ui.drag = from; horizontalDrag(go.id) { q -> ui.drag = (from + (q.position.x - x0) / (size.width * .8f) * ui.n).coerceIn(0f, far); q.consume() }
                        val left = ui.drag ?: from
                        if (WxStage.still) ui.drag = null else back = scope.launch { animate(left, from, animationSpec = springy(180f, 24f)) { v, _ -> ui.drag = v.coerceIn(0f, far) }; ui.drag = null }
                    } else {
                        pressed(false); val q = currentEvent.changes.firstOrNull { it.id == d.id }
                        if (q != null && !q.pressed && !q.isConsumed && (q.position - d.position).getDistance() < viewConfiguration.touchSlop * 1.5f) { q.consume(); tap() }
                    }
                }
            },
    ) {
        if (draw) LifeSky(ui.live, playing, Modifier.fillMaxSize(), onFirst)
        if (draw) StoneLayer(ui, playing)
        // 字底下压一点暗：字在左下
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.radialGradient(0f to ink(shade, .80f), 1f to ink(shade, 0f), center = Offset(0f, size.height), radius = size.width * .82f))
            drawRect(Brush.verticalGradient(0f to ink(shade, .44f), .36f to ink(shade, 0f)))
        })
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = up().coerceIn(0f, 1f) }.drawBehind { drawRect(Brush.verticalGradient(0f to ink(base, 0f), .84f to ink(base, 0f), 1f to ink(base))) })
        CookText(ui, up)
        if (ui.i < ui.n) {
            val q = c.steps[ui.i]; val wait = q.sec > 0 && !Cooks.fin(c, ui.now); val run = Cooks.running(c, ui.now)
            Pressable({
                haptic.performHapticFeedback(if (wait) HapticFeedbackType.TextHandleMove else HapticFeedbackType.LongPress)
                if (wait) Cooks.toggle(c) else Cooks.go(c, ui.i + 1); ui.now = System.currentTimeMillis()
            }, Modifier.align(Alignment.BottomEnd).padding(end = 5.dp, bottom = 19.dp).size(70.dp, 50.dp), label = if (!wait) "做好了，下一步" else if (run) "暂停" else "开始计时") { on ->
                val s by animateFloatAsState(if (on) .92f else 1f, tween(if (on) 70 else 180), label = "cookS"); val k by animateFloatAsState(if (run) 1f else 0f, springy(380f, 32f), label = "cookPp")
                key(wait) {
                    val a = remember { Animatable(0f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(200, easing = Curves.decel)) }
                    Box(
                        Modifier.size(44.dp).graphicsLayer { val z = s * (.6f + .4f * a.value); scaleX = z; scaleY = z; alpha = a.value }.background(if (wait) Snow.copy(alpha = if (on) .36f else .24f) else Snow, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { if (wait) PlayPause(k) else SvgIcon(tickIc, ink(base), 22.dp, stroke = 2.4f) }
                }
            }
        }
    }
}
private val tickIc = Ic("M5.5 12.5l4.3 4.3L18.5 8")

@Composable
private fun CookText(ui: CookUi, up: () -> Float) {
    val c = ui.cook; val live = ui.drag == null; val end = ui.end; val fin = ui.fin; val i = ui.at().first; val q = c.steps[i]
    val roll = live && !end && !fin && q.sec > 0
    val sec by remember(ui) { derivedStateOf { ceil(Cooks.left(ui.cook, ui.now) / 1000f - .001f).toInt().coerceAtLeast(0) } }
    Column(Modifier.fillMaxSize().padding(start = 15.dp, end = 15.dp, top = 10.dp, bottom = 11.dp)) {
        CardLine(c.name, if (end) "" else "${i + 1} / ${ui.n}", up)
        Spacer(Modifier.weight(1f))
        // 滚动的数字上下各留了一截渐隐，这里收回来
        if (roll) RollTime(sec, 44.sp, Modifier.layout { m, k -> val p = m.measure(k); val e = 6.dp.roundToPx(); layout(p.width, max(0, p.height - e * 2)) { p.place(0, -e) } })
        else { val t = if (end) c.end else if (fin) q.big else q.name; key(t) { Come(live) { m -> Txt(t, Snow, 30.sp, m.padding(end = 62.dp), lineHeight = 38.sp, weight = FontWeight.Medium, maxLines = 1, shadow = Under) } } }
        val w = if (roll) q.name else if (!live) CookData.time(q.sec) else ""
        if (w.isNotEmpty()) Txt(w, Snow, 14.sp, Modifier.padding(end = 62.dp), weight = FontWeight.SemiBold, maxLines = 1, shadow = Under)
        val h = if (end) c.endLine else if (fin) "接着：" + (c.steps.getOrNull(i + 1)?.name ?: c.end) else q.hint
        if (h.isNotEmpty()) Txt(h, Snow, 13.sp, Modifier.padding(end = 62.dp), maxLines = 1, shadow = Under)
        Canvas(Modifier.fillMaxWidth().padding(top = 8.dp).height(4.dp)) {
            val gap = 4.dp.toPx(); val sw = (size.width - gap * (ui.n - 1)) / ui.n; val r = CornerRadius(size.height / 2); val done = ui.walked()
            for (j in 0 until ui.n) { val x = j * (sw + gap); val k = (done - j).coerceIn(0f, 1f); drawRoundRect(Snow.copy(alpha = .28f), Offset(x, 0f), Size(sw, size.height), r); if (k > 0) drawRoundRect(Snow, Offset(x, 0f), Size(max(size.height, sw * k), size.height), r) }
        }
    }
}

/** 换了字：从下面 8dp 浮上来。拖着看的时候不演。 */
@Composable
private fun Come(on: Boolean, content: @Composable (Modifier) -> Unit) {
    val a = remember { Animatable(if (on) 0f else 1f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(200, easing = Curves.decel)) }
    content(Modifier.graphicsLayer { alpha = a.value; translationY = (1 - a.value) * 8.dp.toPx() })
}

@Composable
private fun StoneLayer(ui: CookUi, playing: Boolean) {
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(playing) { while (playing && !WxStage.still) withFrameNanos { t = it } }
    Canvas(Modifier.fillMaxSize()) {
        val s = t % 3_600_000_000_000L / 1e9f; val (i, k) = ui.at()
        drawIntoCanvas { c -> val n = c.nativeCanvas; n.save(); n.scale(density, density); ui.fx.draw(n, size.width / density, size.height / density, s, ui.n, i, k, ui.end, ui.fin, ui.hour, WxStage.still); n.restore() }
    }
}

/* ---------- 展开后的内容 ---------- */

/** 「步骤 / 用料」。没填用料就没有这一格。 */
@Composable
internal fun CookTabs(ui: CookUi, rise: Animatable<Float, *>, p: () -> Float) {
    if (ui.cook.items.isEmpty()) return
    val base = Life.panel(ui.hour, 0f)
    Box(Modifier.background(ink(base)).padding(start = 15.dp, end = 15.dp, top = 8.dp, bottom = 9.dp)) { CardSeg(listOf("步骤", ui.cook.tab), ui.tab, ink(base), Modifier.lifeRise(0, rise, p)) { ui.tab = it } }
}

@Composable
internal fun CookDetail(ui: CookUi, rise: Animatable<Float, *>, scroll: ScrollState, p: () -> Float) {
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(ui.tab) { if (first) first = false else scroll.scrollTo(0) }
    key(ui.tab) {
        val a = remember { Animatable(if (first) 1f else 0f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(240, easing = Curves.decel)) }
        Column(Modifier.lifeRise(1, rise, p).graphicsLayer { alpha = a.value; translationX = (1 - a.value) * (if (ui.tab == 1) 14.dp else (-14).dp).toPx() }.padding(start = 15.dp, end = 15.dp, top = 4.dp, bottom = 32.dp)) {
            if (ui.tab == 0) StepList(ui, scroll) else ItemList(ui)
        }
    }
}

@Composable
private fun StepList(ui: CookUi, scroll: ScrollState) {
    val c = ui.cook; val haptic = LocalHapticFeedback.current; val tops = remember(ui) { FloatArray(ui.n) }; var opened by remember { mutableStateOf(false) }
    // 往下走一步，正做着的那步跟着滚到上面来
    LaunchedEffect(ui.i) {
        if (!opened) { opened = true; if (ui.i < 2) return@LaunchedEffect; withFrameNanos { }; withFrameNanos { } }
        val y = tops.getOrNull(ui.i) ?: return@LaunchedEffect; scroll.animateScrollTo((y - 14f).roundToInt().coerceAtLeast(0), tween(420, easing = Curves.standard))
    }
    c.steps.forEachIndexed { j, q ->
        val here = j == ui.i; val ok = j < ui.i || here && Cooks.fin(c, ui.now)
        val k by animateFloatAsState(if (here) 1f else 0f, tween(220, easing = Curves.standard), label = "row")
        Pressable({ if (!here) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); Cooks.go(c, j); ui.now = System.currentTimeMillis() } }, Modifier.fillMaxWidth().onGloballyPositioned { tops[j] = it.positionInParent().y }, label = q.name) { on ->
            val s by animateFloatAsState(if (on && !here) .98f else 1f, tween(if (on) 70 else 180), label = "rowS")
            Row(Modifier.fillMaxWidth().graphicsLayer { scaleX = s; scaleY = s; alpha = .72f + .28f * k }.background(Snow.copy(alpha = .14f * k), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Tick(ok)
                Column(Modifier.weight(1f)) {
                    Row {
                        Txt(q.name, Snow, 15.sp, Modifier.weight(1f), lineHeight = 21.sp, weight = FontWeight.SemiBold, maxLines = 1)
                        val left = if (here && !ok && Cooks.ring(c) != null) ((Cooks.left(c, ui.now) + 999) / 1000).let { "${it / 60}:%02d".format(it % 60) } else CookData.time(q.sec)
                        if (left.isNotEmpty()) Txt(left, Snow, 14.sp, Modifier.padding(start = 10.dp), lineHeight = 21.sp, maxLines = 1)
                    }
                    if (q.detail.isNotEmpty()) Txt(q.detail, Snow.copy(alpha = .88f), 14.sp, Modifier.padding(top = 1.dp), lineHeight = 20.sp)
                }
            }
        }
    }
    if (c.steps.any { it.sec > 0 }) RingFixes(Modifier)
}

@Composable
private fun ItemList(ui: CookUi) {
    val c = ui.cook; val s = Cooks.at(c); val haptic = LocalHapticFeedback.current; val tick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    if (c.unit.isNotEmpty() && c.items.any { it.amount != null }) Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt("做几${c.unit}", Snow, 15.sp, Modifier.weight(1f), weight = FontWeight.SemiBold)
        Round("−", "少一${c.unit}", s.n > 1) { tick(); Cooks.portions(c, s.n - 1) }
        Box(Modifier.widthIn(min = 52.dp), contentAlignment = Alignment.Center) { Txt("${s.n} ${c.unit}", Snow, 15.sp, weight = FontWeight.SemiBold, maxLines = 1) }
        Round("+", "多一${c.unit}", s.n < 12) { tick(); Cooks.portions(c, s.n + 1) }
    }
    c.items.forEachIndexed { j, q ->
        val got = j in s.got; val a by animateFloatAsState(if (got) .55f else 1f, tween(200), label = "got")
        Pressable({ tick(); Cooks.tick(c, j) }, Modifier.fillMaxWidth(), label = q.name) { _ ->
            Row(Modifier.fillMaxWidth().height(44.dp).graphicsLayer { alpha = a }.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
                Tick(got); Txt(q.name, Snow, 15.sp, Modifier.weight(1f), maxLines = 1)
                val t = CookData.amount(q, s.n, c.count); key(t) { Come(true) { m -> Txt(t, Snow, 15.sp, m, weight = FontWeight.SemiBold, maxLines = 1) } }
            }
        }
    }
}

@Composable
private fun Round(t: String, label: String, on: Boolean, onClick: () -> Unit) {
    Pressable(onClick, Modifier.size(44.dp), enabled = on, label = label) { pr ->
        val s by animateFloatAsState(if (pr) .92f else 1f, tween(if (pr) 70 else 180), label = "round")
        Box(Modifier.size(40.dp).graphicsLayer { scaleX = s; scaleY = s }.background(Snow.copy(alpha = if (pr) .2f else .12f), CircleShape), contentAlignment = Alignment.Center) { Txt(t, Snow, 22.sp, lineHeight = 24.sp) }
    }
}

/** 圆圈里的勾：做完了从左往右画出来。 */
@Composable
private fun Tick(ok: Boolean) {
    val k by animateFloatAsState(if (ok) 1f else 0f, tween(240, easing = Curves.decel), label = "tick")
    Canvas(Modifier.size(21.dp)) {
        val u = size.width / 24f; drawCircle(Snow, 9.5f * u, style = Stroke(1.8f * u))
        val a = Offset(8f, 12.4f) * u; val b = Offset(10.8f, 15.2f) * u; val c = Offset(16f, 9.6f) * u; val x = (k / .34f).coerceIn(0f, 1f); val y = ((k - .34f) / .66f).coerceIn(0f, 1f)
        if (x > 0) drawLine(Snow, a, a + (b - a) * x, 2.2f * u, StrokeCap.Round); if (y > 0) drawLine(Snow, b, b + (c - b) * y, 2.2f * u, StrokeCap.Round)
    }
}
