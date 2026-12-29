package com.fuguang.lueying

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * 语音页（原型 LjayVufTprTdAYTbALBiK9）：一颗沙球钉在屏幕正中，跟着声音起伏，手指能转、能拨；底下三条竖线是声音，点它打断。
 * 底色自己调（BallTone.kt），沙球在 BallSky.kt、BallGl.kt。VoiceBackdrop 是底色和沙球，VoiceControls 是顶栏、字幕和三个钮。
 */

private const val LISTEN = 0
private const val THINK = 1
private const val SPEAK = 2
private const val MUTED = 3

/** 帧之间要记的东西。语音页只有一个，背景和按钮共用 */
private object Fx {
    var t by mutableFloatStateOf(0f)
    val inp = BallIn()
    private val bar = floatArrayOf(4f, 4f, 4f); private var lastT = 0f
    private val top = floatArrayOf(0f, 4f, 0f); private val loud = floatArrayOf(26f, 40f, 30f)

    /** 三条竖线各多高（dp）：有声音就跟着跳，中间最高；在想时一条接一条慢慢起伏；静音缩成三个点 */
    fun bars(st: Int): FloatArray {
        val dt = (t - lastT).coerceIn(0f, .034f); lastT = t
        val v = if (st == LISTEN) Talk.level else if (st == SPEAK) Speech.amp else 0f
        for (i in 0..2) {
            val g = when (st) {
                MUTED -> 5f
                THINK -> 10f + 8f * (.5f + .5f * sin(t * 4.6f - i * 1.1f))
                else -> 8f + top[i] + 1.5f * sin(t * 2 - i * .9f) + v * loud[i] * (.62f + .38f * sin(t * (11 + i * 2.3f) + i * 2.1f))
            }.coerceIn(5f, 44f)
            bar[i] += (g - bar[i]) * min(1f, dt * (if (g > bar[i]) 26f else 12f))
        }
        return bar
    }
}

/**
 * 三种屏怎么摆（dp）。沙球的圆心永远是屏幕正中，大小 = 正中到上下左右最近的字和钮还有多远，不写死，折叠屏开合当场重算。
 * 宽屏三个钮竖到右手边，底下腾给沙球；又宽又矮（手机横过来）时字幕也挪到左边。
 */
private class VoicePlan(w: Dp, h: Dp, top: Dp, bottom: Dp) {
    val wide = w >= 600.dp
    val low = wide && h < 560.dp
    val gap = if (h < 800.dp) 22.dp else 36.dp   // 字幕和三个钮之间，提示也写在这儿
    val unit: Dp = run {
        val up = h / 2 - top - 64.dp
        val under = if (low) h / 2 - bottom - 16.dp else h / 2 - bottom - 8.dp - 34.dp - 84.dp - (if (wide) 0.dp else 96.dp + gap)
        val side = if (low) w / 2 - 250.dp else if (wide) w / 2 - 124.dp else w * .38f
        (minOf(up, under, side) / .76f).coerceAtLeast(60.dp)
    }
}

@Composable private fun edges() = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()

/* ---------------- 入口：权限 + 回调 ---------------- */

/** 一直挂在聊天页：点了球先要麦克风权限，给了才开 */
@Composable
internal fun VoiceGate(onText: (String, Boolean) -> Unit, onBarge: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Talk.init(ctx); BallTone.init(ctx) }
    SideEffect { Talk.onText = onText; Talk.onBarge = { Fx.inp.puff = true; onBarge() } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Talk.want = false
        if (ok) Talk.start() else Toast.makeText(ctx, "没有麦克风权限，开不了语音对话", Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(Talk.want) {
        if (!Talk.want) return@LaunchedEffect
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { Talk.want = false; Talk.start() }
        else ask.launch(Manifest.permission.RECORD_AUDIO)
    }
}

private fun stateOf(chat: ChatState) = when {
    Talk.muted -> MUTED
    Speech.playing.isNotEmpty() -> SPEAK
    chat.busy || Talk.transcribing || Speech.loading.isNotEmpty() -> THINK
    else -> LISTEN
}

/* ---------------- 底色和沙球 ---------------- */

@Composable
internal fun VoiceBackdrop(chat: ChatState) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(Talk.open) {
        if (Talk.open) reveal.animateTo(1f, tween(460, easing = CubicBezierEasing(.05f, .7f, .1f, 1f)))
        else reveal.animateTo(0f, tween(340, easing = CubicBezierEasing(.3f, 0f, .8f, .15f)))
    }
    LaunchedEffect(Unit) { snapshotFlow { reveal.value }.collect { Talk.shown = it } }
    val inp = Fx.inp
    // 帧时钟：只在语音页在的时候跑；顺手把声音递给沙球
    LaunchedEffect(Unit) {
        val t0 = withFrameNanos { it }
        while (true) withFrameNanos {
            Fx.t = (it - t0) / 1e9f
            inp.mic = Talk.level; inp.amp = Speech.amp; Talk.bands.copyInto(inp.bands)
        }
    }
    LaunchedEffect(Unit) { snapshotFlow { stateOf(chat) }.collect { inp.st = it } }
    LaunchedEffect(Unit) { snapshotFlow { BallTone.bg }.collect { inp.bg = floatArrayOf(it.red, it.green, it.blue) } }
    // 系统识别空闲时再开一轮
    LaunchedEffect(Unit) { while (true) { delay(600); Talk.tick(chat.busy) } }
    // 她整个被盖住：停帧
    LaunchedEffect(Unit) { snapshotFlow { Talk.open }.collect { Whale.hold("voice", it) } }
    DisposableEffect(Unit) { onDispose { Whale.hold("voice", false); inp.up(true) } }
    BackHandler(enabled = Talk.open) { Talk.close() }

    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.boundsInWindow().topLeft }
            .graphicsLayer {
                // 从杏色球的圆心铺开整页 / 缩回球里
                val from = Talk.from.takeIf { it.isSpecified } ?: Offset(size.width / 2, size.height)
                val c = from - origin
                val far = maxOf(hypot(c.x, c.y), hypot(size.width - c.x, c.y), hypot(c.x, size.height - c.y), hypot(size.width - c.x, size.height - c.y))
                val r = 19.dp.toPx() + (far - 19.dp.toPx()) * reveal.value
                clip = reveal.value < 1f   // 铺满以后不再按圆裁（全屏非矩形裁剪每帧都要算）
                shape = GenericShape { _, _ -> addOval(Rect(c, r)) }
            }
            .background(BallTone.bg)
            // 按住不动是拨沙；上下左右滑，沙球跟着手指转，松手带一点余劲慢慢停，不弹回来
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown(); d.consume()
                    fun at(p: Offset) { inp.px = p.x - size.width / 2f; inp.py = size.height / 2f - p.y }
                    at(d.position); inp.down()
                    var last = d.position; var lastAt = d.uptimeMillis; var press = true
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        c.consume(); val p = c.position
                        if (!c.pressed) { inp.up(press || c.uptimeMillis - lastAt > 90); return@awaitEachGesture }
                        if (p == last) continue
                        if (press && (p - d.position).getDistance() > 9.dp.toPx()) { press = false; inp.press = false }
                        if (press) at(p) else { val k = 1 / (inp.unit.coerceAtLeast(1f) * .68f); inp.move((p.x - last.x) * k, (p.y - last.y) * k, max(.004f, (c.uptimeMillis - lastAt) / 1000f)) }
                        last = p; lastAt = c.uptimeMillis
                    }
                    inp.up(true)
                }
            },
    ) {
        val e = edges()
        val unit = with(LocalDensity.current) { VoicePlan(maxWidth, maxHeight, e.calculateTopPadding(), e.calculateBottomPadding()).unit.toPx() }
        SideEffect { inp.unit = unit }
        BallSky(inp, unit)
    }
}


/* ---------------- 顶栏、字幕、三个钮 ---------------- */

private val icDown = Ic("M6 9l6 6 6-6")
private val icMic = Ic("M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0zM5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21")
private val icMicOff = Ic("M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0zM5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21M4 4l16 16")
private val icEnd = Ic("M6.5 6.5l11 11M17.5 6.5l-11 11")

@Composable
internal fun VoiceControls(chat: ChatState, title: String) {
    val a = Talk.shown
    val st = stateOf(chat)
    val ink = BallTone.ink; val soft = BallTone.soft
    val tint by androidx.compose.animation.animateColorAsState(BallTone.dot[st], tween(400), label = "voiceTint")
    val rise by animateFloatAsState(if (Talk.open) 1f else 0f, tween(if (Talk.open) 360 else 200, delayMillis = if (Talk.open) 180 else 0, easing = CubicBezierEasing(.05f, .7f, .1f, 1f)), label = "voiceRise")
    var pal by remember { mutableStateOf(false) }
    val palP by animateFloatAsState(if (pal && Talk.open) 1f else 0f, tween(300, easing = CubicBezierEasing(.22f, .9f, .3f, 1f)), label = "tonePad")
    BackHandler(enabled = pal && Talk.open) { pal = false }
    val act = LocalContext.current as? android.app.Activity
    val stat = FrameStat.on && Talk.open
    DisposableEffect(stat, act) {
        if (stat && act != null) FrameStat.start(act)
        onDispose { FrameStat.stop() }
    }
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = (a * 1.4f - .4f).coerceIn(0f, 1f) }) {
        val e = edges(); val dir = LocalLayoutDirection.current
        val top = e.calculateTopPadding(); val bottom = e.calculateBottomPadding(); val left = e.calculateStartPadding(dir); val right = e.calculateEndPadding(dir)
        val plan = VoicePlan(maxWidth, maxHeight, top, bottom)
        val up = Modifier.graphicsLayer { alpha = rise; translationY = (1 - rise) * 14.dp.toPx() }
        // 顶栏：收起 · 背景颜色 · 名字 + 状态点 · 识别来源
        Box(Modifier.padding(start = left, top = top, end = right).fillMaxWidth().height(64.dp).padding(horizontal = 12.dp).then(up)) {
            Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                Pressable({ Talk.close() }, label = "收起") { p ->
                    Box(Modifier.size(42.dp).background(ink.copy(alpha = if (p) .08f else 0f), CircleShape), contentAlignment = Alignment.Center) { SvgIcon(icDown, ink, 20.dp, stroke = 1.6f) }
                }
                ToneDot({ pal = !pal }, Modifier)
            }
            // 长按名字：开关帧耗时小浮窗（真机查卡顿用）
            Column(Modifier.align(Alignment.Center).pointerInput(Unit) { detectTapGestures(onLongPress = { FrameStat.on = !FrameStat.on }) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(title, ink, 17.sp, Modifier.widthIn(max = 120.dp), spacing = 1.sp, maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).drawBehind { drawCircle(tint.copy(alpha = .5f), size.minDimension * 1.4f); drawCircle(tint) })
                    Spacer(Modifier.width(6.dp))
                    Txt(arrayOf("在听", "在想", "在说", "已静音")[st], soft, 11.5.sp, spacing = .9.sp)
                }
            }
            Pressable({ Talk.cycleSrc() }, Modifier.align(Alignment.CenterEnd), label = "换识别") { p ->
                Row(Modifier.background(ink.copy(alpha = BallTone.fill.alpha + (if (p) .06f else 0f)), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(Talk.label(), ink, 11.5.sp, maxLines = 1)
                    val tg = Talk.tag()
                    if (tg.isNotEmpty()) { Spacer(Modifier.width(5.dp)); Txt(tg, BallTone.teal, 9.5.sp, maxLines = 1) }
                }
            }
        }
        // 浮窗：帧耗时、沙球在画多少、断句过程；点「回放上一句」听识别实际收到的声音（含开口前那段）
        if (FrameStat.on) Column(Modifier.align(Alignment.TopCenter).padding(top = top + 64.dp).widthIn(max = 320.dp).background(Color.Black.copy(alpha = .6f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Txt(FrameStat.text, Color(0xFFFFD25A), 10.5.sp, maxLines = 1)
            Txt(BallLook.bad.lineSequence().first().ifEmpty { BallLook.stat }, Color(0xFFFFD25A), 10.5.sp, maxLines = 2)
            Talk.trace.forEach { Txt(it, Color(0xFFCFD6E6), 10.sp, maxLines = 1) }
            Txt("▶ 回放上一句", Color(0xFFFFD25A), 11.sp, Modifier.padding(top = 3.dp).clickable { Talk.replay() })
        }

        val hint = when (st) { LISTEN -> if (Talk.hearing) "在听你说…" else "说完停一下，她就会接"; SPEAK -> "直接开口，或点竖线打断她"; MUTED -> "点麦克风继续"; else -> "" }
        if (plan.low) {
            VoiceCaption(st, title, true, Modifier.align(Alignment.CenterStart).padding(start = left + 28.dp).width(210.dp).fillMaxHeight().graphicsLayer { alpha = rise })
            Txt(hint, soft, 11.5.sp, Modifier.align(Alignment.BottomStart).padding(start = left + 28.dp, bottom = bottom + 14.dp).graphicsLayer { alpha = rise }, spacing = .7.sp)
        } else Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = bottom + 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            VoiceCaption(st, title, false, Modifier.graphicsLayer { alpha = rise })
            if (!plan.wide) {
                Spacer(Modifier.height(plan.gap))
                Row(Modifier.height(96.dp).then(up), horizontalArrangement = Arrangement.spacedBy(38.dp), verticalAlignment = Alignment.CenterVertically) { Keys(st) }
            }
            Box(Modifier.fillMaxWidth().height(34.dp).graphicsLayer { alpha = rise }, contentAlignment = Alignment.Center) { Txt(hint, soft, 11.5.sp, spacing = .7.sp) }
        }
        if (plan.wide) Column(Modifier.align(Alignment.CenterEnd).padding(end = right + 28.dp).width(80.dp).then(up),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (plan.low) 10.dp else 26.dp)) { Keys(st) }

        // 提示（识别失败、没 Key 之类）
        val n = Talk.note
        val na by animateFloatAsState(if (n.isNotEmpty()) 1f else 0f, tween(200), label = "note")
        if (na > 0f) Txt(n, BallTone.bg, 12.5.sp, Modifier.align(Alignment.TopCenter).padding(top = top + 70.dp).graphicsLayer { alpha = na }
            .background(ink, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp), maxLines = 1)

        if (palP > 0f) {
            val shape = if (plan.wide) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
            val place = if (plan.wide) Modifier.align(Alignment.BottomStart).padding(start = left + 16.dp, bottom = bottom + 16.dp).width(296.dp) else Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            TonePad(shape, place.graphicsLayer { translationY = (1 - palP) * (size.height + 40.dp.toPx()) }, if (plan.wide) 16.dp else bottom + 18.dp) { pal = false }
        }
    }
}

/** 静音、三条竖线、结束。横着排竖着排都是这三个 */
@Composable
private fun Keys(st: Int) {
    val ink = BallTone.ink
    Pressable({ Talk.toggleMute() }, label = if (Talk.muted) "打开麦克风" else "静音") { p ->
        Box(Modifier.size(54.dp).graphicsLayer { scaleX = if (p) .93f else 1f; scaleY = scaleX }.background(if (Talk.muted) ink else BallTone.fill, CircleShape), contentAlignment = Alignment.Center) {
            SvgIcon(if (Talk.muted) icMicOff else icMic, if (Talk.muted) BallTone.bg else ink, 21.dp, stroke = 1.6f)
        }
    }
    Pressable({ if (st == SPEAK || st == THINK) Talk.onBarge?.invoke() else if (st == MUTED) Talk.toggleMute() }, label = if (st == SPEAK) "打断" else "说话") { p ->
        Canvas(Modifier.size(80.dp).graphicsLayer { scaleX = if (p) .95f else 1f; scaleY = scaleX }) {
            val h = Fx.bars(st); val w = 5 * density
            for (i in 0..2) { val v = h[i] * density; drawRoundRect(ink, Offset(size.width / 2 + (i - 1) * 14 * density - w / 2, (size.height - v) / 2), Size(w, v), CornerRadius(w / 2)) }
        }
    }
    Pressable({ Talk.close() }, label = "结束") { p ->
        Box(Modifier.size(54.dp).graphicsLayer { scaleX = if (p) .93f else 1f; scaleY = scaleX }.background(BallTone.redFill, CircleShape), contentAlignment = Alignment.Center) { SvgIcon(icEnd, BallTone.red, 19.dp, stroke = 1.9f) }
    }
}


/* ---------------- 字幕（原型 1Uiwfpn4YePtw973uUAzEy） ---------------- */


/**
 * 你说的：边说边出，最后三个字还在变（淡），前面的定了（实），太长只留后 40 字；
 * 她说的：正在读的那句，读到哪亮到哪；在想：「…」。刚发出的那句上浮 26dp、缩到 .94、淡出（450ms）。
 */
@Composable
private fun VoiceCaption(st: Int, title: String, side: Boolean, modifier: Modifier) {
    val full = BallTone.ink; val dim = full.copy(alpha = .48f); val unread = full.copy(alpha = .38f)
    val you = Talk.partial
    val her = Speech.saying
    val fly = remember { Animatable(1f) }
    LaunchedEffect(Talk.sentAt) {
        if (Talk.sentAt > 0L) { fly.snapTo(0f); fly.animateTo(1f, tween(450, easing = CubicBezierEasing(.3f, 0f, .2f, 1f))) }
    }
    val flying = fly.value < 1f && Talk.sent.isNotEmpty()
    val youC = BallTone.who[0]
    var who = ""; var whoC = youC
    val text = androidx.compose.ui.text.buildAnnotatedString {
        fun put(t: String, c: Color) = withStyle(androidx.compose.ui.text.SpanStyle(color = c)) { append(t) }
        when {
            you.isNotBlank() -> {
                who = "你"
                val t = if (you.length > 40) "…" + you.takeLast(40) else you
                val k = (t.length - 3).coerceAtLeast(0)
                put(t.substring(0, k), full); put(t.substring(k), dim)
            }
            flying -> { who = "你"; put(Talk.sent.let { if (it.length > 40) "…" + it.takeLast(40) else it }, full) }
            st == SPEAK && her.isNotBlank() -> {
                who = title; whoC = BallTone.who[2]
                val k = kotlin.math.ceil(her.length * Speech.sayingP).toInt().coerceIn(0, her.length)
                put(her.substring(0, k), full); put(her.substring(k), unread)
            }
            st == THINK -> { who = title; whoC = BallTone.who[1]; put("…", unread) }
        }
    }
    val wa by animateFloatAsState(if (who.isNotEmpty()) 1f else 0f, tween(250), label = "capWho")
    Column(
        if (side) modifier else modifier.fillMaxWidth().height(84.dp).padding(horizontal = 30.dp),
        horizontalAlignment = if (side) Alignment.Start else Alignment.CenterHorizontally, verticalArrangement = if (side) Arrangement.Center else Arrangement.Bottom,
    ) {
        Row(Modifier.graphicsLayer { alpha = wa }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(4.dp).background(whoC, CircleShape))
            Spacer(Modifier.width(6.dp))
            Txt(who, whoC, 11.sp, spacing = 1.5.sp, maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        androidx.compose.foundation.text.BasicText(
            text,
            Modifier.graphicsLayer {
                if (flying && you.isBlank()) { val e = fly.value; translationY = -26.dp.toPx() * e; scaleX = 1 - .06f * e; scaleY = scaleX; alpha = 1 - e }
            },
            style = androidx.compose.ui.text.TextStyle(
                fontFamily = Sans, fontSize = 18.sp, lineHeight = 27.sp, letterSpacing = .4.sp,
                textAlign = if (side) androidx.compose.ui.text.style.TextAlign.Start else androidx.compose.ui.text.style.TextAlign.Center,
            ),
            maxLines = if (side) 5 else 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}
