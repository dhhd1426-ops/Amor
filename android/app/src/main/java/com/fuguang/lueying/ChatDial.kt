package com.fuguang.lueying

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * 聊天页右边的刻度（原型 SUiPmg5cNnTmT9c6uaqjg2）：一个圆心在屏幕外的正圆盘，针不动、盘跟着手指转，对话跟着翻。
 * 一根长刻度是你的一句话。拖 = 手动翻，甩 = 翻很远，点一根 = 跳到那句；按住 0.45 秒再推 = 自己匀速走，松手就停。
 * 正圆半径 165dp，一格 9dp 弧长；平时从右边露出 [out] 那么多，按住时整个盘推出来。
 */
private const val RADIUS = 165f
private const val PITCH = 9f
private const val TURN = PITCH / RADIUS
private const val HOLD_MS = 450L

/** 刻度和滚动之间的那只手。没人动它时，位置直接从 [scroll] 算；动它的时候反过来，由它带着对话走。 */
@Stable
class ChatDialState(private val scroll: ScrollState, private val scope: CoroutineScope, private val read: () -> DialMarks) {
    private var pos by mutableFloatStateOf(0f)
    private var driving by mutableStateOf(false)
    /** 盘推出来没有：手在上面、还在滑、刚停 0.38 秒内。 */
    var open by mutableStateOf(false); private set
    var tick: (long: Boolean) -> Unit = {}

    val marks: DialMarks get() = read()
    val p: Float get() = if (driving) pos else marks.toP(scroll.value.toFloat())
    val moving: Boolean get() = driving

    private var held = false
    private var to = Float.NaN
    private var tau = .24f
    private var auto: Float? = null      // px / 秒；null = 不在自动
    private var y = 0f
    private var job: Job? = null
    private var turn = 0

    /** 手指放上来：停下正在滑的，接过滚动。 */
    fun hold() {
        pos = p; to = Float.NaN; auto = null; held = true; driving = true; open = true
        val me = ++turn
        job?.cancel()
        job = scope.launch {
            try {
                scroll.scroll(MutatePriority.UserInput) {
                    var last = withFrameNanos { it }
                    var was = pos
                    while (true) {
                        val now = withFrameNanos { it }
                        val dt = ((now - last) / 1e9f).coerceIn(0f, .05f); last = now
                        val v = auto
                        if (v != null) {
                            if (v != 0f) { y = (y + v * dt).coerceIn(0f, scroll.maxValue.toFloat()); step(marks.toP(y)); scrollBy(y - scroll.value) }
                        } else {
                            val done = !to.isNaN() && !held && abs(pos - to) < .04f
                            if (!to.isNaN() && !held) step(if (done) to else DialMarks.glide(pos, to, dt, tau))
                            if (pos != was) { was = pos; scrollBy(marks.toY(pos) - scroll.value) }
                            if (done) break
                        }
                        if (!held && to.isNaN()) break
                    }
                }
                if (turn == me) driving = false
                delay(380)
            } finally {
                // 手指直接去划对话时，滚动会从这里被接走
                if (turn == me) { driving = false; open = false }
            }
        }
    }

    private fun step(q: Float) {
        val a = pos.roundToInt(); val b = q.roundToInt()
        pos = q
        if (a != b && b >= 0 && b <= marks.end) tick(b % DialMarks.STEP == 0)
    }

    /** 手指走了 [d] 格；过了头尾越拖越沉。 */
    fun drag(d: Float) {
        val end = marks.end
        val q = pos - d
        step((if (q < 0f && d > 0f || q > end && d < 0f) pos - d * .3f else q).coerceIn(-3f, end + 3f))
    }

    fun arm() { auto = 0f; y = scroll.value.toFloat() }
    fun push(pxPerSec: Float) { if (auto != null) auto = pxPerSec }

    /** 松手。[v] 是格 / 秒；不给 = 就停在这里。 */
    fun release(v: Float? = null) {
        if (v != null) { val fast = abs(v) > 120f / PITCH; tau = if (fast) .24f else .07f; to = marks.settle(if (fast) pos - v * .26f else pos) }
        auto = null; held = false
    }

    fun jump(q: Float) { tau = .11f; to = marks.near(q); held = false }
}

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** 盘占的高度：最多 300dp，矮的地方（键盘升起、合上）按八成；实在太矮就不出来。 */
private fun dialH(h: Float, density: Float): Float = if (h < 170f * density) 0f else min(300f * density, h * .8f)

/** 平时 / 按住时从右边露出多少（dp）。[roomy]：右边有空白（折叠屏展开）。 */
internal fun dialOut(roomy: Boolean, a: Float): Float = if (roomy) mix(46f, 58f, a) else mix(13f, 62f, a)

/** [grow] 推出来的程度；[label] 第几根长刻度是哪句话。放在靠右、和对话一样高的格子里。 */
@Composable
fun ChatDial(dial: ChatDialState, grow: State<Float>, lit: State<Float>, roomy: Boolean, tipMax: Dp, label: (Int) -> String, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    dial.tick = { long -> haptic.performHapticFeedback(if (long) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick) }
    val ink = Skin.ink
    val red = Skin.needle
    val needle = remember { Path() }
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
        Canvas(Modifier.fillMaxHeight().width(90.dp).clipToBounds()) {
            val h = dialH(size.height, density)
            if (h <= 0f) return@Canvas
            val a = grow.value
            val u = density
            val out = dialOut(roomy, a)
            val cx = size.width - (out - RADIUS) * u
            val cy = size.height / 2
            val small = if (roomy) mix(8f, 11f, a) else mix(4f, 11f, a)
            val big = if (roomy) mix(16f, 22f, a) else mix(8f, 22f, a)
            val far = min(acos(1f - out / RADIUS) + .1f, asin(min(1f, h / 2 / (RADIUS * u))))
            val end = dial.marks.end
            val q = dial.p
            val n = ceil(far / TURN)
            val base = mix(.55f, 1f, maxOf(a, lit.value * .6f))
            for (i in ceil(q - n).toInt()..floor(q + n).toInt()) {
                val t = (i - q) * TURN
                val f = abs(t) / far
                if (f >= 1f) continue
                // 头尾之外也有很淡的空刻度，盘面始终是完整的一段圆
                val none = i < 0 || i > end
                val long = !none && i % DialMarks.STEP == 0
                if (abs(i - q) < (if (long) .2f else .45f)) continue
                val r1 = (RADIUS - if (long) big else small) * u
                val c = cos(t); val s = sin(t)
                drawLine(
                    ink, Offset(cx - RADIUS * u * c, cy + RADIUS * u * s), Offset(cx - r1 * c, cy + r1 * s),
                    strokeWidth = (if (long) 1.8f else 1.3f) * u, cap = StrokeCap.Round,
                    alpha = (1f - f * f) * base * (if (long) 1f else if (none) .24f else .58f),
                )
            }
            // 针：一根长刻度那么长，往左收成尖；平时收着，转的时候亮一点
            val x = size.width - (out + mix(2f, 4f, a)) * u
            val b = mix(1.5f, 2f, a) / 2 * u
            needle.rewind()
            needle.moveTo(x, cy - .25f * u); needle.lineTo(x + big * u, cy - b); needle.lineTo(x + big * u, cy + b); needle.lineTo(x, cy + .25f * u); needle.close()
            drawPath(needle, red, alpha = mix(.72f, .95f, a))
        }
        DialTip(dial, grow, roomy, tipMax, label)
        val wide by rememberUpdatedState(roomy)
        Box(
            Modifier.width(if (roomy) 60.dp else 30.dp)
                .layout { m, c ->
                    val h = dialH(c.maxHeight.toFloat(), density).roundToInt()
                    val k = m.measure(Constraints.fixed(c.maxWidth, h))
                    layout(k.width, h) { k.place(0, 0) }
                }
                .semantics { contentDescription = "翻对话" }
                .pointerInput(dial) {
                    val slop = 7.dp.toPx()
                    val pitch = PITCH * density
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val was = dial.moving
                        val vt = VelocityTracker()
                        vt.addPosition(down.uptimeMillis, down.position)
                        dial.hold()
                        var last: PointerInputChange = down
                        var done = false
                        try {
                            // 先看是拖、是点、还是按住不动
                            var kind = 0            // 1 拖 2 抬手 3 不归这里管
                            withTimeoutOrNull(HOLD_MS) {
                                while (kind == 0) {
                                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    if (c == null || c.isConsumed) { kind = 3; break }
                                    last = c
                                    vt.addPosition(c.uptimeMillis, c.position)
                                    val d = c.position - down.position
                                    kind = when {
                                        !c.pressed -> 2
                                        d.getDistance() <= slop -> 0
                                        abs(d.x) > abs(d.y) * 1.5f -> 3      // 横着划：留给侧栏
                                        else -> 1
                                    }
                                }
                            }
                            when (kind) {
                                3 -> return@awaitEachGesture
                                2 -> {
                                    last.consume()
                                    if (!was) { dial.jump(dial.p + asin(((down.position.y - size.height / 2f) / (RADIUS * density)).coerceIn(-.95f, .95f)) / TURN); done = true }
                                }
                                1 -> {
                                    last.consume()
                                    var from = last.position.y
                                    while (true) {
                                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        vt.addPosition(c.uptimeMillis, c.position)
                                        if (!c.pressed) { c.consume(); dial.release(vt.calculateVelocity().y / pitch); done = true; break }
                                        dial.drag((c.position.y - from) / pitch); from = c.position.y
                                        c.consume()
                                    }
                                }
                                else -> {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    dial.arm()
                                    val from = last.position.y
                                    while (true) {
                                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        c.consume()
                                        if (!c.pressed) break
                                        dial.push(DialMarks.pace((c.position.y - from) / density) * density)
                                    }
                                }
                            }
                        } finally {
                            if (!done) dial.release()
                        }
                    }
                },
        )
    }
}

/** 滑的时候在针左边冒出那一句。 */
@Composable
private fun DialTip(dial: ChatDialState, grow: State<Float>, roomy: Boolean, tipMax: Dp, label: (Int) -> String) {
    val show by remember { derivedStateOf { grow.value > .02f } }
    if (!show) return
    val at by remember(dial) { derivedStateOf { floor(dial.p / DialMarks.STEP + .2f).toInt().coerceAtLeast(0) } }
    val slide = remember { Animatable(0f) }
    LaunchedEffect(dial) {
        var old = at
        snapshotFlow { at }.drop(1).collect { n ->
            slide.snapTo(if (n > old) 9f else -9f); old = n
            slide.animateTo(0f, tween(220, easing = Curves.decel))
        }
    }
    val text = label(at)
    if (text.isBlank()) return
    Txt(
        text, Skin.ink, 15.sp,
        Modifier
            .offset(x = -(dialOut(roomy, 1f) + 20f).dp)
            .graphicsLayer {
                val a = grow.value
                alpha = (a * 1.6f - .5f).coerceIn(0f, 1f)
                translationX = 14.dp.toPx() * (1f - a)
                translationY = slide.value * density
                scaleX = mix(.94f, 1f, a); scaleY = scaleX
            }
            .widthIn(max = tipMax)
            .background(Skin.pop, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 9.dp),
        maxLines = 1,
    )
}
