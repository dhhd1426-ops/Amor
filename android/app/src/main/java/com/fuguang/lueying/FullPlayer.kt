package com.fuguang.lueying

import android.content.pm.ActivityInfo
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 网页视频全屏（方案一）：视频从它在网页里的位置长成整屏（黑底从原处铺开 320ms decel，画面随后淡入），
 * 横视频长好再横过来，竖视频不转；右下角能横竖切换，横视频选过的方向下次还在。退出时先转回竖屏，再缩回原处（260ms accel）。
 * 上面盖浮光控件：退出 · 标题 · 下载，中间播放 / 暂停，下面杏色进度条 · 时间 · 倍速。播放中 2.6 秒没动就收起，只留底部一道细进度。
 * 手势（VideoGesture）：点一下显隐、点两下左右跳 10 秒 / 中间暂停、按住 2 倍速、左右滑跳进度。
 * 视频本身还是网页里的那个，控件都通过 [VideoCtl] 发 JS 去操作它；网站自己的按钮被这一层挡住，不会再冒出来。
 */
@Composable
internal fun FullPlayer(view: View, web: WebView?, title: String, from: Rect?, exiting: Boolean, onExit: () -> Unit, onDownload: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val k = remember { Animatable(0f) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val p = remember { PlayerState() }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // 横竖切换：across 视频是横的，flip 和平常反着放，spun 刚点过（转的时候按钮先收起来）
    val wide = LocalConfiguration.current.smallestScreenWidthDp >= 600
    var across by remember { mutableStateOf(true) }
    var flip by remember { mutableStateOf(false) }
    var grown by remember { mutableStateOf(false) }
    var spun by remember { mutableStateOf(false) }
    val canSpin = !wide || VideoTouch.on(web)
    fun spin() {
        p.shown = false; p.menu = false; spun = true; flip = !flip
        if (across) turnPref(ctx).edit().putBoolean("tall", flip).apply()
    }

    // 每 250ms 问一次网页里的视频
    val ctl = remember(web) { VideoCtl.Web(web) }
    // 只在前台问：切到后台不再每秒跑四次脚本
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(web, life) { life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { while (true) { if (!VideoTouch.on(web)) web?.evaluateJavascript(VideoCtl.STATE) { r -> VideoCtl.parse(r)?.let { p.sync(it) } }; delay(250) } } }
    DisposableEffect(web) { val f: (VidState) -> Unit = { p.sync(it) }; VideoTouch.heard = f; onDispose { if (VideoTouch.heard === f) VideoTouch.heard = null } }
    // 长出来；横视频再横过来
    LaunchedEffect(Unit) {
        k.animateTo(1f, tween(320, easing = Curves.decel))
        withTimeoutOrNull(400) { while (p.state == null) delay(40) }
        val s = p.state
        across = s == null || s.vw >= s.vh
        flip = across && turnPref(ctx).getBoolean("tall", false)
        grown = true
    }
    // 横竖：手机向系统要方向；大屏（展开）安卓 16 起系统不理会 App 要的方向，画面由网页转、这层按钮自己转
    LaunchedEffect(grown, flip, wide, exiting) {
        if (!grown || exiting) return@LaunchedEffect
        val a = ctx.activity()
        if (wide) { a?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; VideoTouch.send(web, "turn", if (flip) 1.0 else 0.0) }
        else { VideoTouch.send(web, "turn", 0.0); a?.requestedOrientation = if (across != flip) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        if (spun) { delay(440); p.shown = true; p.poke++; spun = false }
    }
    // 收回去：先转回竖屏，等画面变竖了再缩回原处
    LaunchedEffect(exiting) {
        if (!exiting) return@LaunchedEffect
        p.shown = false
        if (wide && flip) VideoTouch.send(web, "turn", 0.0)
        val a = ctx.activity()
        if (a != null && a.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            withTimeoutOrNull(700) { while (box.width > box.height) delay(30) }
        }
        k.animateTo(0f, tween(260, easing = Curves.accel))
        onDone()
    }
    // 播放中 2.6 秒没动就收起控件
    LaunchedEffect(p.shown, p.poke, p.playing, p.menu) { if (p.shown && p.playing && !p.menu) { delay(2600); p.shown = false } }

    val t = k.value
    val r = from ?: Rect(0f, box.height * .36f, box.width.toFloat(), box.height * .64f)
    Box(
        Modifier.fillMaxSize().onSizeChanged { box = it }.drawBehind {
            val l = r.left * (1 - t); val tp = r.top * (1 - t)
            drawRect(Color.Black, Offset(l, tp), Size(r.width + (size.width - r.width) * t, r.height + (size.height - r.height) * t))
        },
    ) {
        AndroidView(
            factory = { c -> FrameLayout(c).apply { (view.parent as? ViewGroup)?.removeView(view); addView(view, FrameLayout.LayoutParams(-1, -1)) } },
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = ((t - .55f) / .45f).coerceIn(0f, 1f) },
        )
        if (t < .99f && !exiting) return@Box
        // 大屏转了九十度：手势和按钮整层跟着转
        Box(Modifier.fillMaxSize().then(if (wide && flip && canSpin) Modifier.quarter() else Modifier)) {
        // 手势层在下，控件在上：空白处的触摸落到手势层，按钮自己接
        VideoGesture(p, ctl, haptic, scope)
        val ca by animateFloatAsState(if (p.shown && !exiting) 1f else 0f, tween(220, easing = Curves.standard), label = "ctl")
        val now = p.now()
        val dur = p.state?.d ?: 0.0
        if (ca < .99f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(if (dur > 0) (now / dur).toFloat().coerceIn(0f, 1f) else 0f).height(2.dp).graphicsLayer { alpha = (1f - ca) * .85f }.background(FpWarm))
        if (ca > .01f) Controls(p, ctl, title, now, dur, Modifier.graphicsLayer { alpha = ca }, onExit, onDownload, onSpin = if (canSpin && grown) ({ spin() }) else null, low = if (box.height > box.width && !wide) 34.dp else 10.dp)
        GestureMarks(p)
        }
    }
}

@Composable
internal fun Controls(p: PlayerState, ctl: VidCtl, title: String, now: Double, dur: Double, modifier: Modifier, onExit: () -> Unit, onDownload: (() -> Unit)?, extra: String? = null, onSpin: (() -> Unit)? = null, low: androidx.compose.ui.unit.Dp = 10.dp) {
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(.3f).background(Brush.verticalGradient(listOf(Color(0x6B0A0B0E), Color.Transparent))))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(.4f).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x990A0B0E)))))
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = low)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Chip("退出全屏", onExit) { SvgIcon(FpIcons.shrink, Page.INK, 16.dp, stroke = 1.8f) }
                Txt(title.ifBlank { "视频" }, Page.INK, 16.sp, Modifier.weight(1f).padding(horizontal = 12.dp), family = Serif, maxLines = 1)
                if (extra != null) Txt(extra, FpWarm, 12.5.sp, Modifier.padding(end = 4.dp), maxLines = 1)
                if (onDownload != null) Chip("下载", onDownload) { SvgIcon(FpIcons.down, Page.INK, 15.dp, stroke = 1.8f); Spacer(Modifier.width(5.dp)); Txt("下载", Page.INK, 12.5.sp, maxLines = 1) }
            }
            Spacer(Modifier.weight(1f))
            ProgressBar(p, ctl, now, dur)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(if (dur > 0) fmtTime(now) + " / " + fmtTime(dur) else "直播", Page.INK, 12.5.sp, maxLines = 1)
                Spacer(Modifier.weight(1f))
                if (onSpin != null) { Chip("横屏竖屏切换", onSpin) { SvgIcon(FpIcons.spin, Page.INK, 17.dp, stroke = 1.8f) }; Spacer(Modifier.width(8.dp)) }
                Chip("倍速", { p.menu = !p.menu; p.poke++ }) { Txt(rateText(p.state?.r ?: 1.0), if (p.menu) FpWarm else Page.INK, 12.5.sp, maxLines = 1) }
            }
        }
        PressSurface({ ctl.toggle(); p.setPaused(!(p.state?.p ?: true)); p.poke++ }, Modifier.align(Alignment.Center).size(58.dp), shape = CircleShape, fill = FpGlass, pressScale = .92f, label = if (p.playing) "暂停" else "播放") {
            PlayGlyph(p.playing, Modifier.align(Alignment.Center).size(24.dp))
        }
        if (p.menu) RateMenu(p, ctl, Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.displayCutout).padding(end = 14.dp, bottom = 42.dp + low))
    }
}

@Composable
private fun RateMenu(p: PlayerState, ctl: VidCtl, modifier: Modifier) {
    val cur = p.state?.r ?: 1.0
    Column(modifier.background(Color(0xFF262A32), RoundedCornerShape(14.dp)).padding(5.dp)) {
        listOf(2.0, 1.5, 1.25, 1.0, .75).forEach { v ->
            val on = kotlin.math.abs(v - cur) < .01
            PressSurface({ ctl.rate(v); p.setRate(v); p.menu = false; p.poke++ }, Modifier.width(76.dp), shape = RoundedCornerShape(9.dp), fill = if (on) FpWarm.copy(alpha = .12f) else Color.Transparent, pressScale = .96f, label = rateText(v)) {
                Txt(rateText(v), if (on) FpWarm else Page.INK, 13.sp, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), maxLines = 1)
            }
        }
    }
}

@Composable
internal fun Chip(label: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    PressSurface(onClick, Modifier.height(34.dp), shape = RoundedCornerShape(17.dp), fill = FpGlass, pressedFill = FpWarm.copy(alpha = .22f), pressScale = .94f, label = label) {
        Row(Modifier.align(Alignment.Center).padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) { content() }
    }
}

/** 播放三角 / 暂停两竖，实心。 */
@Composable
internal fun PlayGlyph(playing: Boolean, modifier: Modifier, color: Color = Page.INK) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        if (playing) {
            drawRect(color, Offset(7f * s, 5f * s), Size(3.6f * s, 14f * s)); drawRect(color, Offset(13.4f * s, 5f * s), Size(3.6f * s, 14f * s))
        } else drawPath(Path().apply { moveTo(8f * s, 5.5f * s); lineTo(19f * s, 12f * s); lineTo(8f * s, 18.5f * s); close() }, color)
    }
}

@Composable
internal fun ProgressBar(p: PlayerState, ctl: VidCtl, now: Double, dur: Double) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(26.dp).seekDrag(p, ctl, dur)) {
        val f = if (dur > 0) (now / dur).toFloat().coerceIn(0f, 1f) else 0f
        val b = if (dur > 0) ((p.state?.b ?: 0.0) / dur).toFloat().coerceIn(0f, 1f) else 0f
        val th by animateFloatAsState(if (p.dragging) 5f else 3f, tween(160), label = "th")
        val knob by animateFloatAsState(if (p.dragging) 1.25f else 1f, tween(160), label = "kn")
        Canvas(Modifier.fillMaxSize()) {
            val y = size.height / 2; val h = th.dp.toPx(); val w = size.width
            drawRoundRect(Page.INK.copy(alpha = .22f), Offset(0f, y - h / 2), Size(w, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            drawRoundRect(Page.INK.copy(alpha = .22f), Offset(0f, y - h / 2), Size(w * b, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            drawRoundRect(FpWarm, Offset(0f, y - h / 2), Size(w * f, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
            if (dur > 0) {
                drawCircle(FpWarm.copy(alpha = .18f), 10.dp.toPx() * knob, Offset(w * f, y))
                drawCircle(FpWarm, 6.dp.toPx() * knob, Offset(w * f, y))
            }
        }
    }
}

internal val FpWarm = Color(0xFFE9B48E)
internal val FpGlass = Color(0x991A1D23)

internal object FpIcons {
    val shrink = Ic("M19 10h-5V5M5 14h5v5M14 10l6-6M10 14l-6 6")
    val down = Ic("M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19h14")
    /** 斜着的手机，两边各一道弧。 */
    val spin = Ic("M8.8 4.6L16.9 12.7a1.4 1.4 0 0 1 0 2L15.2 16.400a1.4 1.4 0 0 1-2 0L5.100 8.300a1.4 1.4 0 0 1 0-2L6.800 4.600a1.4 1.4 0 0 1 2 0ZM3.500 14a8.800 8.800 0 0 0 7.500 6.800l-2-2.300M20.500 10A8.800 8.800 0 0 0 13 3.200l2 2.300")
}

private fun turnPref(ctx: android.content.Context) = ctx.getSharedPreferences("full-turn", 0)

/** 整层顺时针转九十度铺满：里面按宽高对调来排，触摸跟着一起转。 */
private fun Modifier.quarter() = layout { m, c ->
    val p = m.measure(Constraints.fixed(c.maxHeight, c.maxWidth))
    layout(c.maxWidth, c.maxHeight) { p.place((c.maxWidth - p.width) / 2, (c.maxHeight - p.height) / 2) }
}.graphicsLayer { rotationZ = 90f }

internal fun fmtTime(t: Double): String {
    val s = t.coerceAtLeast(0.0).toLong(); val h = s / 3600; val m = s % 3600 / 60; val ss = s % 60
    return (if (h > 0) "$h:" + "%02d".format(m) else "$m") + ":" + "%02d".format(ss)
}

internal fun rateText(r: Double) = if (r == 1.0) "1.0×" else (if (r % 1.0 == 0.0) "${r.toInt()}" else "$r".trimEnd('0')) + "×"
