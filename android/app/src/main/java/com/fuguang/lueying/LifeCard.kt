package com.fuguang.lueying

import android.graphics.SurfaceTexture
import android.provider.Settings
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.truncate

/*
 * 闹钟卡、计时卡（原型 7qvkRGVDxHQo2CcweyCreE）。和天气卡一家：同一条渲染线程（WxStage）、同样大小、同样点一下从原位升到屏幕中间。
 * 闹钟：画面是响铃那一刻湖上的光，右下是真开关，展开后拨数字改时间。计时：一条点着灯的船从左岸划到右岸，靠岸就是到点；横着拖船改剩下的时间。
 * 卡片只存编号和当时的样子，活的数据在 Rings.all：别处改了，卡上跟着变。
 */

/** 聊天里的卡现在在哪、多大：升起来从那儿出发，落回那儿。闹钟、计时（[LifeUi]）和步骤（CookUi）共用一层悬浮。 */
internal sealed class CardSpot { var at = Offset.Zero; var size = Size.Zero }

/** 一张卡的界面状态：聊天里那张和悬浮那张共用。 */
internal class LifeUi(val snap: Ring) : CardSpot() {
    val live = LifeLive()
    val ring get() = Rings.get(snap.id) ?: snap.let { if (it.timer) it.copy(endAt = 0, left = 0, done = true) else it.copy(on = false, again = 0) }
    /** 湖上现在是几点的光（不回头，可以超过 24）。 */
    var hour by mutableFloatStateOf(if (snap.timer) 20.2f else snap.h + snap.m / 60f)
    /** 拨着数字还没落定时的钟点。 */
    var pick by mutableStateOf<Pair<Int, Int>?>(null)
    /** 倒计时：按着船时它在哪（剩下的占多少），松手后画面离真实位置还差多少。 */
    var hold by mutableStateOf(false)
    var manual by mutableFloatStateOf(0f)
    var lag by mutableFloatStateOf(0f)
    var kick by mutableIntStateOf(0)
    /** 关着的闹钟压暗多少。 */
    var dim by mutableFloatStateOf(if (snap.timer || snap.on) 0f else 1f)
    var now by mutableLongStateOf(System.currentTimeMillis())

    fun real(r: Ring = ring, t: Long = now) = if (r.total <= 0) 0f else RingData.left(r, t).toFloat() / r.total
    fun frac(): Float { val r = ring; return if (hold) manual else (real(r) + lag).coerceIn(0f, 1f) }
    /** 换一个剩下的时间：真的那份马上就位，画面从现在的位置追过去。 */
    fun go(leftMs: Long, run: Boolean, total: Long = ring.total, change: (Ring) -> Ring = { it }) {
        val from = frac(); val r = change(ring); Rings.go(r.also { if (it != ring) Rings.put(it) }, leftMs, run, total); now = System.currentTimeMillis(); lag = from - real(); kick++
    }
}

internal object LifeFloat {
    var ui by mutableStateOf<CardSpot?>(null)
    var open by mutableStateOf(false)
    var lifted by mutableStateOf(false)
    fun rise(u: CardSpot) { if (ui != null && ui !== u) return; if (ui == null) lifted = false; ui = u; open = true }
}

private val White = Color.White
private val TextShade = Shadow(Color.Black.copy(alpha = .36f), Offset(0f, 2f), 12f)
private fun rgb(c: FloatArray, a: Float = 1f) = Color(c[0].coerceIn(0f, 255f) / 255f, c[1].coerceIn(0f, 255f) / 255f, c[2].coerceIn(0f, 255f) / 255f, a)
private fun soft(k: Float, c: Float) = spring<Float>(dampingRatio = c / (2 * sqrt(k)), stiffness = k)

internal class LifeClip(val h: Float, val r: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(0f, 0f, size.width, min(h, size.height), CornerRadius(r, r)))
}

/** 让光、船、钟点自己走。同一时刻只有一处在推：悬浮着就归悬浮那张。 */
@Composable
private fun LifeDrive(ui: LifeUi, playing: Boolean) {
    val r = ui.ring
    if (r.timer) {
        LaunchedEffect(ui, playing, r.endAt, ui.hold) {
            ui.now = System.currentTimeMillis()
            if (playing) while (true) { withFrameNanos { }; ui.now = System.currentTimeMillis(); if (r.endAt == 0L && ui.lag == 0f && !ui.hold) break }
        }
        LaunchedEffect(ui, ui.kick, ui.hold) { if (!ui.hold && ui.lag != 0f) { if (!WxStage.still) animate(ui.lag, 0f, animationSpec = soft(180f, 24f)) { v, _ -> ui.lag = v }; ui.lag = 0f } }
        ui.live.hour = 20.2f; ui.live.hz = .34f; ui.live.boat = boatX(ui.frac()); ui.live.dim = 0f
    } else {
        LaunchedEffect(ui, playing) { while (playing) { ui.now = System.currentTimeMillis(); delay(5_000) } }
        val (h, m) = ui.pick ?: (r.h to r.m); val to = h + m / 60f
        LaunchedEffect(ui, to) { val d = Life.mod(to - ui.hour + 12f, 24f) - 12f; if (WxStage.still) ui.hour += d else animate(ui.hour, ui.hour + d, animationSpec = soft(90f, 19f)) { v, _ -> ui.hour = v } }
        val off = if (r.on || r.again > ui.now) 0f else 1f
        LaunchedEffect(ui, off) { if (ui.dim != off) animate(ui.dim, off, animationSpec = tween(260, easing = Curves.standard)) { v, _ -> ui.dim = v } }
        ui.live.hour = ui.hour; ui.live.hz = .32f; ui.live.boat = -1f; ui.live.dim = ui.dim
    }
    WxStage.touch(ui.live)
}
private fun boatX(frac: Float) = .12f + .76f * (1 - frac)

/** 挂在回复下面的那张。 */
@Composable
internal fun LifeChatCard(ref: String) {
    val snap = remember(ref) { RingData.parse(ref) } ?: return
    val ui = remember(ref) { LifeUi(snap) }
    val screen = LocalView.current
    var near by remember { mutableStateOf(false) }; var seen by remember { mutableStateOf(false) }; var press by remember { mutableStateOf(false) }
    val fresh = remember(ref) { System.currentTimeMillis() - snap.made < 60_000L }
    val rise = remember(ref) { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(ref) { if (rise.value < 1f) rise.animateTo(1f, tween(500, easing = Curves.decel)) }
    val sc by animateFloatAsState(if (press) .982f else 1f, tween(if (press) 90 else 180, easing = Curves.decel), label = "lifePress")
    val away = LifeFloat.ui === ui && LifeFloat.lifted
    val on = seen && Shell.chatShown
    if (LifeFloat.ui !== ui) LifeDrive(ui, on)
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
            .semantics { role = Role.Button; contentDescription = if (snap.timer) "倒计时" else "闹钟"; onClick { LifeFloat.rise(ui); true } },
    ) { LifeTop(ui, { 0f }, draw = near, playing = on && !(away && LifeFloat.open), onPress = { press = it }, onTap = { LifeFloat.rise(ui) }, onFirst = {}) }
}

/** 卡片上半截：湖、船、字、右边的开关或暂停。up = 升起来多少（0..1）。 */
@Composable
private fun LifeTop(ui: LifeUi, up: () -> Float, draw: Boolean, playing: Boolean, onPress: (Boolean) -> Unit, onTap: () -> Unit, onFirst: () -> Unit) {
    val r = ui.ring; val hour = if (r.timer) 20.2f else ui.hour; val off = ui.dim
    val tap by rememberUpdatedState(onTap); val pressed by rememberUpdatedState(onPress); val haptic = LocalHapticFeedback.current
    val base = Life.panel(hour, off); val shade = FloatArray(3) { base[it] * .8f }
    Box(
        Modifier.fillMaxWidth().aspectRatio(2f).background(Brush.verticalGradient(listOf(rgb(Life.tint(hour, 0)), rgb(Life.tint(hour, 1)))))
            .pointerInput(ui) {
                awaitEachGesture {
                    val d = awaitFirstDown(); pressed(true)
                    val go = if (ui.snap.timer) awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() } else null
                    if (go != null) {
                        pressed(false); val x0 = go.position.x; val from = ui.frac(); val was = ui.ring; val run = was.endAt > 0 || was.done
                        ui.manual = from; ui.hold = true
                        horizontalDrag(go.id) { c -> ui.manual = (from - (c.position.x - x0) / (size.width * .8f)).coerceIn(0f, 1f); c.consume() }
                        val step = if (was.total >= 60_000L) 10_000L else 1_000L; val to = ((ui.manual * was.total) / step).roundToInt() * step
                        val seen = ui.manual; ui.hold = false; ui.lag = 0f; ui.go(to, run); ui.lag = seen - ui.real()
                    } else {
                        // 不拖的卡：等手抬起来
                        if (!ui.snap.timer) while (true) { val e = awaitPointerEvent(); val c = e.changes.firstOrNull { it.id == d.id } ?: break; if (!c.pressed || c.isConsumed) break }
                        pressed(false); val c = currentEvent.changes.firstOrNull { it.id == d.id }
                        if (c != null && !c.pressed && !c.isConsumed && (c.position - d.position).getDistance() < viewConfiguration.touchSlop * 1.5f) { c.consume(); tap() }
                    }
                }
            },
    ) {
        if (draw) LifeSky(ui.live, playing, Modifier.fillMaxSize(), onFirst)
        // 字底下压一点暗：闹钟字在左下，计时字在左上
        Box(Modifier.fillMaxSize().drawBehind {
            val c = Offset(0f, if (r.timer) 0f else size.height)
            drawRect(Brush.radialGradient(0f to rgb(shade, .78f), 1f to rgb(shade, 0f), center = c, radius = size.width * .82f))
            drawRect(Brush.verticalGradient(0f to rgb(shade, .44f), .36f to rgb(shade, 0f)))
        })
        if (draw && r.timer) BoatLayer(ui, playing)
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = up().coerceIn(0f, 1f) }.drawBehind { val a = if (r.timer) .86f else .55f; drawRect(Brush.verticalGradient(0f to rgb(base, 0f), a to rgb(base, 0f), 1f to rgb(base))) })
        if (r.timer) TimerText(ui, r, up) else AlarmText(ui, r, up, off)
        if (r.timer) Pressable({
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (r.done || r.total > 0 && RingData.left(r, System.currentTimeMillis()) <= 0) ui.go(r.total, true) else if (r.endAt > 0) { Rings.pause(r); ui.now = System.currentTimeMillis() } else ui.go(r.left, true)
        }, Modifier.align(Alignment.TopEnd).padding(top = 31.dp, end = 4.dp).size(54.dp), label = if (r.done) "重来" else if (r.endAt > 0) "暂停" else "继续") { on ->
            val k by animateFloatAsState(if (r.endAt > 0 && !r.done) 1f else 0f, soft(380f, 32f), label = "pp"); val s by animateFloatAsState(if (on) .92f else 1f, tween(if (on) 70 else 180), label = "ppS")
            Box(Modifier.size(44.dp).graphicsLayer { scaleX = s; scaleY = s }.background(White.copy(alpha = if (on) .33f else .2f), CircleShape), contentAlignment = Alignment.Center) { PlayPause(k) }
        } else Pressable({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); Rings.turn(r, !(r.on || r.again > ui.now)); ui.now = System.currentTimeMillis() },
            Modifier.align(Alignment.BottomEnd).padding(end = 5.dp, bottom = 5.dp).size(70.dp, 50.dp), label = if (r.on) "关掉" else "打开") { _ -> Toggle(1f - off, base) }
    }
}

/** 开关：1 开 0 关。 */
@Composable
private fun Toggle(k: Float, ink: FloatArray) {
    Canvas(Modifier.size(50.dp, 30.dp)) {
        val r = CornerRadius(size.height / 2); drawRoundRect(White.copy(alpha = Wx.lerp(.24f, 1f, k.coerceIn(0f, 1f))), cornerRadius = r)
        val e = (1 - abs(k - .5f) * 2).coerceIn(0f, 1f) * 4.dp.toPx(); val d = 24.dp.toPx(); val x = 3.dp.toPx() + k * 20.dp.toPx()
        drawRoundRect(rgb(Wx.mix(floatArrayOf(255f, 255f, 255f), ink, k.coerceIn(0f, 1f))), Offset(x - e / 2, 3.dp.toPx()), Size(d + e, d), CornerRadius(d / 2))
    }
}

private val BARS = listOf(floatArrayOf(7f, 5f, 10.6f, 5f, 10.6f, 19f, 7f, 19f), floatArrayOf(13.4f, 5f, 17f, 5f, 17f, 19f, 13.4f, 19f))
private val TRI = listOf(floatArrayOf(7.5f, 4.5f, 13f, 8.2f, 13f, 15.8f, 7.5f, 19.5f), floatArrayOf(12.9f, 8.1f, 19.5f, 12f, 19.5f, 12f, 12.9f, 15.9f))
/** 1 = 暂停（两根），0 = 播放（三角）。 */
@Composable
internal fun PlayPause(k: Float) {
    Canvas(Modifier.size(22.dp)) {
        val s = size.width / 24f
        BARS.forEachIndexed { i, b -> val a = TRI[i]; val p = Path(); for (j in 0 until 4) { val x = Wx.lerp(a[j * 2], b[j * 2], k) * s; val y = Wx.lerp(a[j * 2 + 1], b[j * 2 + 1], k) * s; if (j == 0) p.moveTo(x, y) else p.lineTo(x, y) }; p.close(); drawPath(p, White) }
    }
}

@Composable
internal fun CardLine(left: String, right: String, up: () -> Float) {
    Row(Modifier.fillMaxWidth().layout { m, c -> val e = (28.dp.toPx() * up().coerceIn(0f, 1f)).roundToInt(); val w = max(0, c.maxWidth - e); val q = m.measure(c.copy(minWidth = w, maxWidth = w)); layout(c.maxWidth, q.height) { q.place(0, 0) } }) {
        Txt(left, White, 13.sp, Modifier.weight(1f), maxLines = 1, shadow = TextShade)
        if (right.isNotBlank()) Txt(right, White, 13.sp, Modifier.padding(start = 12.dp), maxLines = 1, shadow = TextShade)
    }
}

@Composable
private fun AlarmText(ui: LifeUi, r0: Ring, up: () -> Float, off: Float) {
    val now = ui.now; val r = ui.pick?.let { RingData.settle(r0.copy(h = it.first, m = it.second, on = true), now) } ?: r0; val t = RingData.next(r, now)
    Column(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - .38f * off }.padding(start = 15.dp, end = 15.dp, top = 10.dp, bottom = 11.dp)) {
        CardLine(RingData.whenWord(r, now), r.label, up)
        Spacer(Modifier.weight(1f))
        // 展开后底下就是数字滚轮，这里的大字让开
        Txt(RingData.hm(r.h, r.m), White, 46.sp, Modifier.graphicsLayer { alpha = 1f - up().coerceIn(0f, 1f) }, lineHeight = 48.sp, weight = FontWeight.Light, maxLines = 1, shadow = TextShade)
        Txt(if (r.again > now) "再睡一会儿，过 ${RingData.span(r.again - now)}响" else if (t > 0) "再过 ${RingData.span(t - now)}响" else if (r.on) "响过了" else "关掉了", White, 14.sp, Modifier.padding(top = 2.dp), weight = FontWeight.SemiBold, maxLines = 1, shadow = TextShade)
        Txt(listOf("铃声", "我来叫你", "只震动")[r.mode], White, 13.sp, maxLines = 1, shadow = TextShade)
    }
}

@Composable
private fun TimerText(ui: LifeUi, r: Ring, up: () -> Float) {
    val sec by remember(ui) { derivedStateOf { ceil(ui.frac() * ui.ring.total / 1000f - .001f).toInt().coerceAtLeast(0) } }
    val done = r.done && !ui.hold && ui.lag == 0f
    Column(Modifier.fillMaxSize().padding(start = 15.dp, end = 15.dp, top = 10.dp, bottom = 11.dp)) {
        CardLine(r.label, if (!done && r.endAt == 0L && !ui.hold) "停着" else "", up)
        if (done) { val a = remember { Animatable(0f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(240, easing = Curves.decel)) }
            Txt(r.short.ifBlank { "到点了" }, White, 34.sp, Modifier.padding(top = 10.dp).graphicsLayer { alpha = a.value; translationY = (1 - a.value) * 8.dp.toPx() }, lineHeight = 42.sp, maxLines = 1, shadow = TextShade) }
        else RollTime(sec, 46.sp, Modifier.padding(top = 3.dp))
    }
}

/* ---------- 上下转的数字 ---------- */

private val COLS = listOf(3600 to 10, 600 to 6, 60 to 10, 10 to 6, 1 to 10)
/** 每一位是一个转轮，值一直累加，所以总朝一个方向转（170 · 23，从右往左错开 28ms）。照 dongxiaosheji 的数字滚动。 */
@Composable
internal fun RollTime(sec: Int, size: TextUnit, modifier: Modifier = Modifier) {
    val hours = sec >= 3600
    Row(modifier.semantics { contentDescription = RingData.length(sec.toLong()) }.edgeFade(9.dp, 9.dp), verticalAlignment = Alignment.CenterVertically) {
        COLS.forEachIndexed { i, (d, n) ->
            val show = if (i == 0) hours else i != 1 || sec >= 600
            if (show && (i == 3 || i == 1 && hours)) Txt(":", White, size, Modifier.padding(bottom = 4.dp), weight = FontWeight.Light, maxLines = 1, shadow = TextShade)
            if (show) key(i) { RollDigit(sec / d, n, (4 - i) * 28L, size) }
        }
    }
}
@Composable
private fun RollDigit(to: Int, n: Int, wait: Long, size: TextUnit) {
    val x = remember { Animatable(to.toFloat()) }; val h = with(LocalDensity.current) { size.toDp() * 1.26f }
    LaunchedEffect(to) {
        if (x.targetValue == to.toFloat() && !x.isRunning) return@LaunchedEffect
        if (WxStage.still) { x.snapTo(to.toFloat()); return@LaunchedEffect }
        delay(wait); val far = to - x.value; if (abs(far) > n) x.snapTo(x.value + truncate(far / n) * n)
        x.animateTo(to.toFloat(), soft(170f, 23f))
    }
    val a by remember { derivedStateOf { floor(x.value).toInt() } }
    Box(Modifier.height(h), contentAlignment = Alignment.Center) {
        Txt("0", Color.Transparent, size, weight = FontWeight.Light, maxLines = 1)
        for (v in a..a + 1) key(v) { Txt("${((v % n) + n) % n}", White, size, Modifier.graphicsLayer { translationY = (v - x.value) * h.toPx() }, weight = FontWeight.Light, maxLines = 1, shadow = TextShade) }
    }
}

/* ---------- 湖和船 ---------- */

@Composable
internal fun LifeSky(live: LifeLive, playing: Boolean, modifier: Modifier, onFirst: () -> Unit) {
    val ctx = LocalContext.current
    val face = remember(live) { arrayOfNulls<WxStage.Face>(1) }
    val first by rememberUpdatedState(onFirst); val on by rememberUpdatedState(playing)
    remember { WxStage.still = runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false); 0 }
    AndroidView(
        factory = { c ->
            TextureView(c).also { v ->
                v.isOpaque = false
                v.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        val f = WxStage.Face(null, st, w, h, live) { v.post { first() } }; f.playing = on; face[0] = f; WxStage.add(c, f)
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { face[0]?.let { it.w = w; it.h = h; it.dirty = true }; WxStage.wake() }
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { val ok = face[0]?.let { WxStage.remove(it) } ?: true; face[0] = null; return ok }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        },
        modifier = modifier,
        update = { face[0]?.playing = playing; if (playing) WxStage.wake() },
    )
}

@Composable
internal fun BoatLayer(ui: LifeUi, playing: Boolean) {
    var t by remember { mutableLongStateOf(0L) }; val fx = remember { LifeFx() }
    LaunchedEffect(playing) { while (playing && !WxStage.still) withFrameNanos { t = it } }
    val r = ui.ring
    Canvas(Modifier.fillMaxSize()) {
        val s = t % 3_600_000_000_000L / 1e9f; val x = boatX(ui.frac())
        drawIntoCanvas { c -> val n = c.nativeCanvas; n.save(); n.scale(density, density); fx.boat(n, size.width / density, size.height / density, s, x, r.endAt > 0 || ui.hold, r.done && !ui.hold); n.restore() }
    }
}

/* ---------- 展开后的内容 ---------- */

/** 第 n 样依次浮出来：开卡后 70ms 起，每样晚 40ms，各走 340ms；收的时候跟着一起淡。 */
internal fun Modifier.lifeRise(n: Int, rise: Animatable<Float, *>, p: () -> Float) = graphicsLayer {
    val e = Curves.decel.transform(((rise.value * 700f - 70f - 40f * n) / 340f).coerceIn(0f, 1f))
    alpha = e * ((p() - .35f) / .4f).coerceIn(0f, 1f); translationY = (1f - e) * 8.dp.toPx()
}

@Composable
private fun AlarmDetail(ui: LifeUi, rise: Animatable<Float, *>, p: () -> Float) {
    val r = ui.ring; val ink = rgb(Life.panel(ui.hour, ui.dim)); val haptic = LocalHapticFeedback.current
    var h by remember { mutableIntStateOf(r.h) }; var m by remember { mutableIntStateOf(r.m) }
    // 拨的时候光和字马上跟着走，停下来 0.35 秒才真的改闹钟；没等到就关了卡片也算数
    val save = remember(ui) { fun() { val q = ui.pick; if (q != null) { Rings.time(ui.ring, q.first, q.second); ui.pick = null } } }
    LaunchedEffect(h, m) { if (h != ui.ring.h || m != ui.ring.m || ui.pick != null) { ui.pick = h to m; delay(350); save() } }
    DisposableEffect(Unit) { onDispose { save() } }
    Column(Modifier.padding(start = 15.dp, end = 15.dp, top = 8.dp, bottom = 18.dp)) {
        Box(Modifier.lifeRise(0, rise, p).fillMaxWidth().height(138.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(46.dp).background(White.copy(alpha = .12f), RoundedCornerShape(14.dp)))
            Row(Modifier.fillMaxWidth().edgeFade(44.dp, 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Wheel(h, 24, "几点", Modifier.weight(1f)) { h = it }
                Txt(":", White, 30.sp, Modifier.padding(bottom = 5.dp), weight = FontWeight.Light)
                Wheel(m, 60, "几分", Modifier.weight(1f)) { m = it }
            }
        }
        Row(Modifier.lifeRise(1, rise, p).fillMaxWidth().padding(top = 8.dp)) {
            "一二三四五六日".forEachIndexed { i, c ->
                val on = i + 1 in r.days
                Pressable({ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); Rings.days(r, if (on) r.days - (i + 1) else r.days + (i + 1)) }, Modifier.weight(1f).height(46.dp), label = "周$c") { pr ->
                    val k by animateFloatAsState(if (on) 1f else 0f, tween(200, easing = Curves.standard), label = "wk"); val s by animateFloatAsState(if (pr) .94f else 1f, tween(if (pr) 70 else 180), label = "wkS")
                    Box(Modifier.size(35.dp).graphicsLayer { scaleX = s; scaleY = s }.background(White.copy(alpha = Wx.lerp(.12f, 1f, k)), CircleShape), contentAlignment = Alignment.Center) { Txt("$c", if (k > .5f) ink else White, 14.sp, weight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
                }
            }
        }
        CardSeg(listOf("铃声", "Amor 的声音", "只震动"), r.mode, ink, Modifier.lifeRise(2, rise, p).padding(top = 8.dp)) { Rings.mode(r, it) }
        RingFixes(Modifier.lifeRise(3, rise, p))
    }
}

private val USES = listOf(
    listOf("泡茶", "3", "茶好了", "茶泡好了，再泡就苦了，趁热喝。") to Ic("M5 9h12v6a5 5 0 0 1-5 5h-2a5 5 0 0 1-5-5ZM17 10.5h1.5a2.5 2.5 0 0 1 0 5H17M9 3v2.5M13 3v2.5"),
    listOf("煮蛋", "7", "蛋好了", "蛋煮好了，捞出来过一下凉水。") to Ic("M12 3c3.5 0 6.5 5.5 6.5 10a6.5 6.5 0 0 1-13 0C5.5 8.5 8.5 3 12 3ZM12 16a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5Z"),
    listOf("敷面膜", "15", "可以揭了", "面膜可以揭了，别敷过头，揭了洗把脸。") to Ic("M5 5c4.5-2 9.5-2 14 0 .5 8-1.5 15-7 16C6.5 20 4.5 13 5 5ZM8 10.5h2.5M13.5 10.5H16M10 15.5c1.3.8 2.7.8 4 0"),
    listOf("小睡", "20", "该起了", "该起来了，再睡晚上就睡不着了。") to Ic("M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5ZM15 4h4l-4 4.5h4"),
)

@Composable
private fun TimerDetail(ui: LifeUi, rise: Animatable<Float, *>, p: () -> Float) {
    val haptic = LocalHapticFeedback.current; val tick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    Column(Modifier.padding(start = 15.dp, end = 15.dp, top = 10.dp, bottom = 18.dp)) {
        Row(Modifier.lifeRise(0, rise, p).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            USES.forEach { (u, ic) ->
                Tile(Modifier.weight(1f), u[0], { tick(); val all = u[1].toLong() * 60_000L; ui.go(all, true, all) { it.copy(label = u[0], short = u[2], say = u[3]) } }) {
                    SvgIcon(ic, White, 24.dp, stroke = 1.6f); Txt(u[0], White, 13.sp, Modifier.padding(top = 3.dp), maxLines = 1); Txt("${u[1]}分", White, 13.sp, maxLines = 1)
                }
            }
        }
        Row(Modifier.lifeRise(1, rise, p).fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("加 1 分" to 1L, "加 5 分" to 5L, "重来" to 0L).forEach { (t, n) ->
                Tile(Modifier.weight(1f), t, {
                    tick(); val r = ui.ring; val now = RingData.left(r, System.currentTimeMillis())
                    // 加时间：船先留在原处，再退回去一点
                    if (n == 0L) ui.go(r.total, true) else { val left = now + n * 60_000L; val all = if (r.done) left else max(left, r.total + n * 60_000L); ui.go(left, r.endAt > 0 || r.done, all) }
                }) { Txt(t, White, 14.sp, Modifier.padding(vertical = 4.dp), maxLines = 1) }
            }
        }
        RingFixes(Modifier.lifeRise(2, rise, p))
    }
}

@Composable
private fun Tile(modifier: Modifier, label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Pressable(onClick, modifier, label = label) { on ->
        val s by animateFloatAsState(if (on) .96f else 1f, tween(if (on) 70 else 180), label = "tile")
        Column(Modifier.fillMaxWidth().graphicsLayer { scaleX = s; scaleY = s }.background(White.copy(alpha = if (on) .2f else .12f), RoundedCornerShape(13.dp)).padding(top = 9.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/** 真的会让它不响的几样，点了直接去开；都好了这里就没有东西。 */
@Composable
internal fun RingFixes(modifier: Modifier) {
    val ctx = LocalContext.current; var n by remember { mutableIntStateOf(0) }
    val list = remember(Keep.ver, n) { runCatching { Rings.needs(ctx) }.getOrDefault(emptyList()) }
    if (list.isEmpty()) return
    Column(modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEach { f ->
            Pressable({ f.go(ctx); n++ }, Modifier.fillMaxWidth(), label = f.title) { on ->
                Row(Modifier.fillMaxWidth().background(White.copy(alpha = if (on) .22f else .14f), RoundedCornerShape(13.dp)).padding(horizontal = 13.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(f.title, White, 14.sp, Modifier.weight(1f), maxLines = 1); Txt("去开", White, 14.sp, weight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 几格里选一个：白底滑过去，盖住的字变深。 */
@Composable
internal fun CardSeg(items: List<String>, sel: Int, ink: Color, modifier: Modifier, onPick: (Int) -> Unit) {
    val x by animateFloatAsState(sel.toFloat(), soft(420f, 31f), label = "seg"); val haptic = LocalHapticFeedback.current
    BoxWithConstraints(modifier.fillMaxWidth().height(48.dp).background(White.copy(alpha = .12f), RoundedCornerShape(14.dp)).padding(3.dp)) {
        val w = maxWidth / items.size
        Box(Modifier.size(w, 42.dp).graphicsLayer { translationX = x * w.toPx() }.background(White, RoundedCornerShape(12.dp)))
        Row { items.forEachIndexed { i, t -> Pressable({ if (i != sel) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onPick(i) } }, Modifier.size(w, 42.dp), label = t) { _ -> Txt(t, if (abs(x - i) < .5f) ink else White, 14.sp, weight = if (i == sel) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1) } } }
    }
}

/** 数字滚轮：跟手拨，松手按速度多滚几格再停准（120 · 20，预判 v × .3s），首尾相接；点上面下面那个也能跳过去。 */
@Composable
private fun Wheel(start: Int, n: Int, label: String, modifier: Modifier, onChange: (Int) -> Unit) {
    val rh = 46.dp; var x by remember { mutableFloatStateOf(start.toFloat()) }; val scope = rememberCoroutineScope(); val haptic = LocalHapticFeedback.current; val change by rememberUpdatedState(onChange)
    val c by remember { derivedStateOf { x.roundToInt() } }; val wrap = { v: Int -> ((v % n) + n) % n }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(c) { if (first) first = false else { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); change(wrap(c)) } }
    Box(
        modifier.height(138.dp).semantics { contentDescription = "$label ${wrap(c)}" }.pointerInput(Unit) {
            var job: Job? = null; val px = rh.toPx()
            fun go(to: Float, v: Float) { job?.cancel(); if (WxStage.still) x = to else job = scope.launch { animate(x, to, v, soft(120f, 20f)) { q, _ -> x = q } } }
            awaitEachGesture {
                val d = awaitFirstDown(); job?.cancel(); val x0 = x; val vt = VelocityTracker(); vt.addPosition(d.uptimeMillis, d.position); var moved = false; var last = d.uptimeMillis; d.consume()
                while (true) {
                    val e = awaitPointerEvent(); val p = e.changes.firstOrNull { it.id == d.id } ?: break
                    if (!p.pressed) { last = p.uptimeMillis - last; p.consume(); break }
                    val dy = p.position.y - d.position.y; if (!moved && abs(dy) > viewConfiguration.touchSlop * .5f) moved = true
                    if (moved) { x = x0 - dy / px; vt.addPosition(p.uptimeMillis, p.position); last = p.uptimeMillis }
                    p.consume()
                }
                if (!moved) go((x.roundToInt() + ((d.position.y - size.height / 2f) / px).roundToInt()).toFloat(), 0f)
                else { val v = if (last in 0..70) -vt.calculateVelocity().y / px else 0f; go((x + v * .3f).roundToInt().toFloat(), v) }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        for (v in c - 2..c + 2) key(v) {
            Txt("%02d".format(wrap(v)), White, 36.sp, Modifier.graphicsLayer { val d = v - x; translationY = d * rh.toPx(); val s = 1 - min(.34f, abs(d) * .24f); scaleX = s; scaleY = s; alpha = max(0f, 1 - abs(d) * .62f) }, weight = FontWeight.Light, maxLines = 1)
        }
    }
}

private val closeIc = Ic("M6 6l12 12M18 6L6 18")

/** 悬浮详情：和天气卡同一套升起、落回。 */
@Composable
internal fun LifeFloatLayer() {
    val ui = LifeFloat.ui ?: return
    val open = LifeFloat.open; val ready = LifeFloat.lifted; val haptic = LocalHapticFeedback.current
    when (ui) { is LifeUi -> LifeDrive(ui, true); is CookUi -> CookDrive(ui, true) }
    val p = remember(ui) { Animatable(0f) }; val rise = remember(ui) { Animatable(0f) }
    LaunchedEffect(ui) { delay(400); LifeFloat.lifted = true }
    LaunchedEffect(ui, open, ready) {
        if (!ready) { if (!open) LifeFloat.ui = null; return@LaunchedEffect }
        if (open) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (rise.value < 1f) launch { rise.animateTo(1f, tween(700, easing = LinearEasing)) }
            p.animateTo(1f, spring(dampingRatio = .7f, stiffness = 380f))
        } else {
            p.animateTo(0f, tween(240, easing = Curves.accel))
            LifeFloat.lifted = false; LifeFloat.ui = null
        }
    }
    BackHandler(enabled = open) { LifeFloat.open = false }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var root by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { root = it.positionInRoot() }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = p.value.coerceIn(0f, 1f) }.background(Skin.scrim(.55f)).pointerInput(Unit) { detectTapGestures { LifeFloat.open = false } })
        val w = min(320f, maxWidth.value - 40f).dp; val maxH = min(560f, maxHeight.value - top.value - 24f).dp
        val fullW = maxWidth; val fullH = maxHeight
        var pos by remember { mutableStateOf(Offset.Zero) }
        val base = rgb(when (ui) { is LifeUi -> Life.panel(if (ui.snap.timer) 20.2f else ui.hour, ui.dim); is CookUi -> Life.panel(ui.hour, 0f) }); val scroll = rememberScrollState()
        LaunchedEffect(open) { if (!open && scroll.value > 0) scroll.animateScrollTo(0, tween(160, easing = Curves.accel)) }
        Column(
            Modifier
                .layout { m, _ ->
                    val q = m.measure(Constraints(minWidth = w.roundToPx(), maxWidth = w.roundToPx(), maxHeight = maxH.roundToPx()))
                    val x = (fullW.roundToPx() - q.width) / 2; val y = max((top + 12.dp).roundToPx(), (fullH.toPx() * .47f - q.height / 2f).roundToInt())
                    pos = Offset(x.toFloat(), y.toFloat()); layout(q.width, q.height) { q.place(x, y) }
                }
                .graphicsLayer {
                    val k = p.value; val s0 = if (size.width > 0f && ui.size.width > 0f) ui.size.width / size.width else 1f; val s = Wx.lerp(s0, 1f, k)
                    transformOrigin = TransformOrigin(0f, 0f); scaleX = s; scaleY = s
                    translationX = Wx.lerp(ui.at.x - root.x - pos.x, 0f, k); translationY = Wx.lerp(ui.at.y - root.y - pos.y, 0f, k)
                    alpha = if (ready) 1f else .01f
                    shape = LifeClip(Wx.lerp(ui.size.height / s0, size.height, k), Wx.lerp(22.dp.toPx() / s0, 24.dp.toPx(), k.coerceIn(0f, 1f))); clip = true
                }
                .background(base).pointerInput(Unit) { detectTapGestures { } },
        ) {
            Box {
                val tap = { if (!LifeFloat.open) LifeFloat.open = true }; val first = { LifeFloat.lifted = true }
                when (ui) { is LifeUi -> LifeTop(ui, { p.value }, draw = true, playing = true, onPress = {}, onTap = tap, onFirst = first); is CookUi -> CookTop(ui, { p.value }, draw = true, playing = true, onPress = {}, onTap = tap, onFirst = first) }
                Box(Modifier.align(Alignment.TopEnd).graphicsLayer { alpha = p.value.coerceIn(0f, 1f) }) {
                    Pressable({ LifeFloat.open = false }, Modifier.size(44.dp).offset(1.dp, (-3).dp), label = "关闭") { on -> SvgIcon(closeIc, White.copy(alpha = if (on) .6f else 1f), 18.dp, stroke = 2f) }
                }
            }
            // 步骤卡：「步骤 / 用料」那一格不跟着滚
            if (ui is CookUi) CookTabs(ui, rise) { p.value }
            Column(
                Modifier.layout { m, c -> val e = 3.dp.roundToPx(); val q = m.measure(c.copy(maxHeight = if (c.hasBoundedHeight) c.maxHeight + e else c.maxHeight)); layout(q.width, max(0, q.height - e)) { q.place(0, -e) } }
                    .weight(1f, fill = false).background(base).then(if (ui is CookUi) Modifier.edgeFade(0.dp, 28.dp) else Modifier).verticalScroll(scroll),
            ) {
                when (ui) { is LifeUi -> if (ui.snap.timer) TimerDetail(ui, rise) { p.value } else AlarmDetail(ui, rise) { p.value }; is CookUi -> CookDetail(ui, rise, scroll) { p.value } }
                if (WxStage.error.isNotEmpty()) Box(Modifier.padding(12.dp)) { DiagBox("湖没画出来：${WxStage.error}\n${WxStage.info}\n${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · 安卓 ${android.os.Build.VERSION.RELEASE}") }
            }
        }
    }
}
