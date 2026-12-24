package com.fuguang.lueying

import android.graphics.SurfaceTexture
import android.provider.Settings
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * 天气卡（原型 Fxh4nomD7moWF7LKpZmRMC）。聊天里：她那句话下面一张 280×140 的风景卡，横着拖看后面的钟点，点一下升起来。
 * 悬浮：同一张卡从原位升到屏幕中间（宽 304，高最多 480），下面依次浮出穿戴、温度曲线、七天；点空白、×、返回键原路落回去。
 * 开 = 弹簧（阻尼 .7，刚度 380，和 CenterCard 一样），关 = 240ms 加速；关到一半再点卡片会从当时的位置升回去。
 */

/** 一张卡的界面状态：聊天里那张和悬浮那张共用。 */
internal class WxUi(val info: WxInfo) {
    val live = WxLive(info)
    val fx = WxFx()
    /** 拖到第几格（0..11，带小数）。 */
    var x by mutableFloatStateOf(0f)
        private set
    var hold by mutableStateOf(false)
    /** 聊天里那张现在在哪（根坐标，像素）、多宽多高：升起来、落回去都认它。 */
    var at = Offset.Zero
    var size = Size.Zero
    private var job: Job? = null

    fun put(v: Float) { job?.cancel(); set(v) }
    private fun set(v: Float) { x = v; live.x = v; WxStage.touch(live) }
    fun glide(scope: CoroutineScope, to: Float, ms: Int) {
        job?.cancel()
        if (WxStage.still) { set(to); return }
        job = scope.launch { animate(x, to, animationSpec = tween(ms, easing = Soft)) { v, _ -> set(v) } }
    }
    private companion object { val Soft = Easing { 1f - (1f - it) * (1f - it) * (1f - it) * (1f - it) } }
}

/** 悬浮那一层：现在升起来的是哪张。 */
internal object WxFloat {
    var ui by mutableStateOf<WxUi?>(null)
    var open by mutableStateOf(false)
    /** 悬浮那张已经画出第一帧：这时才把聊天里那张藏起来，中间不闪。 */
    var lifted by mutableStateOf(false)
    fun rise(u: WxUi) { if (ui != null && ui !== u) return; if (ui == null) lifted = false; ui = u; open = true }
}

private val TextShade = Shadow(Color.Black.copy(alpha = .34f), Offset(0f, 2f), 12f)
private val White = Color.White

private fun col(c: FloatArray, a: Float = 1f) = Color(c[0] / 255f, c[1] / 255f, c[2] / 255f, a)
/** 卡片下半截的底色：跟着这一刻的天走。 */
private fun panel(l: WxLook) = col(Wx.mix(Wx.mix(l.a, l.m, .5f), floatArrayOf(14f, 20f, 44f), .16f))
private fun shade(l: WxLook, a: Float) = col(Wx.mix(Wx.mix(l.a, l.m, .5f), floatArrayOf(12f, 18f, 28f), .62f), a)

/** 只露出上面 h 那么高、圆角 r 的一块。TextureView 只认普通圆角的裁剪，所以这里不用连续曲率那套。 */
private class WxClip(val h: Float, val r: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(0f, 0f, size.width, min(h, size.height), CornerRadius(r, r)))
}

/** 挂在回复下面的那张。 */
@Composable
internal fun WxChatCard(ref: String) {
    val info = remember(ref) { Wx.parse(ref) } ?: return
    val ui = remember(ref) { WxUi(info) }
    val screen = LocalView.current
    var near by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(false) }
    var press by remember { mutableStateOf(false) }
    val fresh = remember(ref) { System.currentTimeMillis() - info.at < 90_000L }
    val rise = remember(ref) { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(ref) { if (rise.value < 1f) rise.animateTo(1f, tween(500, easing = Curves.decel)) }
    val sc by animateFloatAsState(if (press) .982f else 1f, tween(if (press) 90 else 180, easing = Curves.decel), label = "wxPress")
    val away = WxFloat.ui === ui && WxFloat.lifted
    Box(
        Modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(2f)
            .onGloballyPositioned {
                val p = it.positionInRoot(); ui.at = p; ui.size = Size(it.size.width.toFloat(), it.size.height.toFloat())
                val pad = it.size.height; near = p.y + it.size.height > -pad && p.y < screen.rootView.height + pad; seen = p.y + it.size.height > 0 && p.y < screen.rootView.height
            }
            .graphicsLayer {
                scaleX = sc; scaleY = sc; alpha = if (away) .01f else rise.value; translationY = (1f - rise.value) * 14.dp.toPx()
                shape = WxClip(size.height, 22.dp.toPx()); clip = true
            }
            .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "天气详情"; onClick { WxFloat.rise(ui); true } },
    ) {
        // 升起来停稳以后，底下这张就不用陪着画了；开始往回收时再接上
        WxTop(ui, { 0f }, draw = near, playing = seen && Shell.chatShown && !(away && WxFloat.open), onPress = { press = it }, onTap = { WxFloat.rise(ui) }, onFirst = {})
    }
}

/** 卡片上半截：风景、雨雪、字。up = 升起来多少（0..1）。draw = 要不要真的画风景（离屏幕太远的不画）。 */
@Composable
private fun WxTop(ui: WxUi, up: () -> Float, draw: Boolean, playing: Boolean, onPress: (Boolean) -> Unit, onTap: () -> Unit, onFirst: () -> Unit) {
    val x = ui.info; val i = ui.x.roundToInt().coerceIn(0, 11); val l = Wx.blend(x, ui.x); val scope = rememberCoroutineScope()
    val tap by rememberUpdatedState(onTap); val pressed by rememberUpdatedState(onPress)
    val s = x.s; val deep = s.vw == "mist" || s.lay != null && s.pl != 'B' && s.pl != 'L' || s.pl == 'M' || s.pl == 'I'
    Box(
        Modifier.fillMaxWidth().aspectRatio(2f).background(Brush.verticalGradient(listOf(col(l.a), col(l.b))))
            .pointerInput(ui) {
                awaitEachGesture {
                    val d = awaitFirstDown(); pressed(true)
                    val go = awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() }
                    pressed(false)
                    if (go != null) {
                        val x0 = go.position.x; ui.hold = true
                        horizontalDrag(go.id) { c -> ui.put(((c.position.x - x0) / (size.width * .62f) * 11f).coerceIn(0f, 11f)); c.consume() }
                        ui.hold = false; ui.glide(scope, 0f, 800)
                    } else {
                        val c = currentEvent.changes.firstOrNull { it.id == d.id }
                        if (c != null && !c.pressed && !c.isConsumed && (c.position - d.position).getDistance() < viewConfiguration.touchSlop * 1.5f) { c.consume(); tap() }
                    }
                }
            },
    ) {
        if (draw) WxSky(ui, playing, onFirst)
        // 字底下压一点暗，左下重、右上轻
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height; val k = if (deep) .88f else .66f
            withTransform({ scale(1f, h * 1.3f / (w * 1.2f), Offset(0f, h)) }) {
                drawRect(Brush.radialGradient(0f to shade(l, k), .62f to shade(l, 0f), center = Offset(0f, h), radius = w * 1.2f), Offset(0f, h - w * 1.3f), Size(w, w * 1.3f))
            }
            drawRect(Brush.verticalGradient(0f to shade(l, if (deep) .40f else .36f), .34f to shade(l, 0f)))
        }
        if (draw && playing) WxWeather(ui, l) { up() > .02f }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = up().coerceIn(0f, 1f) }.drawBehind { drawRect(Brush.verticalGradient(0f to panel(l).copy(alpha = 0f), .55f to panel(l).copy(alpha = 0f), 1f to panel(l))) })
        Column(Modifier.fillMaxSize().padding(horizontal = 15.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth().layout { m, c -> val e = (28.dp.toPx() * up().coerceIn(0f, 1f)).roundToInt(); val q = m.measure(c.copy(minWidth = max(0, c.maxWidth - e), maxWidth = max(0, c.maxWidth - e))); layout(c.maxWidth, q.height) { q.place(0, 0) } }) {
                Txt(whenText(x, i), White, 13.sp, maxLines = 1, shadow = TextShade)
                Spacer(Modifier.weight(1f))
                if (x.city.isNotBlank()) Txt(x.city, White, 13.sp, maxLines = 1, shadow = TextShade)
            }
            Spacer(Modifier.weight(1f))
            Txt("${Wx.temp(x, ui.x)}°", White, 46.sp, spacing = (-.04f).em, lineHeight = 48.sp, weight = FontWeight.Light, maxLines = 1, shadow = TextShade)
            Row(Modifier.padding(top = 1.dp)) {
                Txt(Wx.mainWord(x, i), White, 14.sp, weight = FontWeight.SemiBold, maxLines = 1, shadow = TextShade)
                Txt(Wx.subWord(x, i), White, 13.sp, Modifier.padding(start = 8.dp), maxLines = 1, shadow = TextShade)
            }
            Txt(Wx.tip(x, i), White, 13.sp, maxLines = 1, shadow = TextShade)
        }
    }
}

/** 翻回以前的卡：「现在」早就不是现在了，写成当时的日子和钟点。 */
private fun whenText(x: WxInfo, i: Int): String {
    if (i == 0 && x.now && System.currentTimeMillis() - x.at > 5_400_000L) {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = x.at }
        return "${c.get(java.util.Calendar.MONTH) + 1}月${c.get(java.util.Calendar.DAY_OF_MONTH)}日 ${x.h}点"
    }
    return Wx.whenWord(x, i)
}

@Composable
private fun WxSky(ui: WxUi, playing: Boolean, onFirst: () -> Unit) {
    val ctx = LocalContext.current
    val face = remember(ui) { arrayOfNulls<WxStage.Face>(1) }
    val first by rememberUpdatedState(onFirst); val on by rememberUpdatedState(playing)
    remember { WxStage.still = runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false); 0 }
    AndroidView(
        factory = { c ->
            TextureView(c).also { v ->
                v.isOpaque = false
                v.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        val f = WxStage.Face(ui.live, st, w, h) { v.post { first() } }; f.playing = on; face[0] = f; WxStage.add(c, f)
                    }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { face[0]?.let { it.w = w; it.h = h; it.dirty = true }; WxStage.wake() }
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { val ok = face[0]?.let { WxStage.remove(it) } ?: true; face[0] = null; return ok }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
        update = { face[0]?.playing = playing; if (playing) WxStage.wake() },
    )
}

/** 雨点、水花、雪、鸟。没有东西在动的时候不请求帧。 */
@Composable
private fun WxWeather(ui: WxUi, l: WxLook, open: () -> Boolean) {
    var now by remember { mutableLongStateOf(0L) }
    val busy = !WxStage.still && ui.fx.busy(l)
    LaunchedEffect(busy) { while (busy) withFrameNanos { now = it } }
    if (busy) Canvas(Modifier.fillMaxSize()) {
        val t = now % 3_600_000_000_000L / 1e9f
        if (now != 0L) drawIntoCanvas { c -> val n = c.nativeCanvas; n.save(); n.scale(density, density); ui.fx.draw(n, size.width / density, size.height / density, t, ui.live, l, open()); n.restore() }
    }
}

private val closeIc = Ic("M6 6l12 12M18 6L6 18")
private val BAG = mapOf(
    "羽绒服" to "M9 3 5 5 3 13l3 1v7h12v-7l3-1-2-8-4-2-3 2.5ZM12 5.5V21M6 11h12M6 16h12", "厚外套" to "M9 3 5 5 3 14l3 .8V21h12v-6.2l3-.8-2-9-4-2-3 6ZM12 9v12M9 15h-.01M15 15h-.01",
    "外套" to "M9 3 5 5 3 14l3 .8V21h12v-6.2l3-.8-2-9-4-2-3 6ZM12 9v12", "薄衬衫" to "M9 3 3 6l2 5 2-1v11h10V10l2 1 2-5-6-3-3 3ZM12 6v15",
    "雨伞" to "M12 3v1.5M3 13a9 8.5 0 0 1 18 0c-1.5-1.5-3-1.5-4.5 0-1.5-1.5-3-1.5-4.5 0-1.5-1.5-3-1.5-4.5 0-1.5-1.5-3-1.5-4.5 0ZM12 13v5.5a2 2 0 0 0 4 0",
    "防水鞋" to "M7 3h7v9l5 2.5a3 3 0 0 1 2 3V20H7ZM7 7h7M7 17h14", "防滑鞋" to "M7 4h7v7l5 2.5a3 3 0 0 1 2 3V18H7ZM7 18v2.5M11 18v2.5M15 18v2.5M19 18v2.5",
    "手套" to "M8 21v-6l-3-4a1.6 1.6 0 0 1 2.5-2L9 10.5V5a1.5 1.5 0 0 1 3 0 1.5 1.5 0 0 1 3 0 1.5 1.5 0 0 1 3 1v8l-1 3v4ZM8 18h9", "墨镜" to "M3 9h18M4 9v3a3.5 3.5 0 0 0 7 0V9M13 9v3a3.5 3.5 0 0 0 7 0V9",
    "口罩" to "M6 8c4-2 8-2 12 0v6c0 3-3 5-6 5s-6-2-6-5ZM6 10H3v3l3 1M18 10h3v3l-3 1M9 12h6M9 15h6", "围巾" to "M6 6c3 3 9 3 12 0v4c-3 3-9 3-12 0ZM14 12v9h4V10M16 21v-2",
    "充电宝" to "M8 3h8a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2ZM13 7.5 10 12h4l-3 4.5", "相机" to "M4 7h4l1.5-2.5h5L16 7h4v12H4ZM12 9.5a3.5 3.5 0 1 0 .01 0", "水杯" to "M7 7h10l-1 14H8ZM6 7h12M9 7V4h6v3",
).mapValues { Ic(it.value) }
private const val CLOUD = "M7 17h10a4 4 0 0 0 .5-7.97A6 6 0 0 0 6 10.1 3.5 3.5 0 0 0 7 17Z"
private const val UPPER = "M7 14h10a3.6 3.6 0 0 0 .5-7.2A5.6 5.6 0 0 0 6.3 7.5 3.3 3.3 0 0 0 7 14Z"
private val SKY = mapOf(
    "sun" to Ic("M12 3v1.5M12 19.5V21M3 12h1.5M19.5 12H21M5.6 5.6l1.1 1.1M17.3 17.3l1.1 1.1M5.6 18.4l1.1-1.1M17.3 6.7l1.1-1.1", listOf(floatArrayOf(12f, 12f, 4.2f))),
    "part" to Ic("M8 6.5a4 4 0 0 1 6-1M10 2v1M4.5 5l.8.7$CLOUD"), "cloud" to Ic(CLOUD), "fog" to Ic("M4 8h12M7 12h13M4 16h11"),
    "rain" to Ic(UPPER + "M8 17.5l-1 2.5M12.5 17.5l-1 2.5M17 17.5l-1 2.5"), "snow" to Ic(UPPER + "M8 19h.01M12 17.5h.01M12 21h.01M16 19h.01"),
)

/** 悬浮详情：画在聊天页上面（App.kt 里和别的悬浮卡片放一起）。 */
@Composable
internal fun WxFloatLayer() {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) WxStage.paused = true else if (e == Lifecycle.Event.ON_START) WxStage.paused = false }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    // 打开 App 过几秒记一下你在哪，明早那张卡用得上
    LaunchedEffect(Unit) { delay(4000); LocalTools.keepSpot() }
    val ui = WxFloat.ui ?: return
    val open = WxFloat.open; val ready = WxFloat.lifted; val haptic = LocalHapticFeedback.current
    val p = remember(ui) { Animatable(0f) }; val rise = remember(ui) { Animatable(0f) }
    // 第一帧迟迟不来（显卡出错）也照样打开
    LaunchedEffect(ui) { delay(400); WxFloat.lifted = true }
    LaunchedEffect(ui, open, ready) {
        if (!ready) { if (!open) WxFloat.ui = null; return@LaunchedEffect }
        if (open) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (rise.value < 1f) launch { rise.animateTo(1f, tween(640, easing = LinearEasing)) }
            p.animateTo(1f, spring(dampingRatio = .7f, stiffness = 380f))
        } else {
            p.animateTo(0f, tween(240, easing = Curves.accel))
            WxFloat.lifted = false; WxFloat.ui = null
        }
    }
    BackHandler(enabled = open) { WxFloat.open = false }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var root by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { root = it.positionInRoot() }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = p.value.coerceIn(0f, 1f) }.background(Skin.scrim(.55f)).pointerInput(Unit) { detectTapGestures { WxFloat.open = false } })
        val w = min(304f, maxWidth.value - 48f).dp; val maxH = min(max(300f, min(480f, maxHeight.value - 160f)), maxHeight.value - top.value - 24f).dp
        val fullW = maxWidth; val fullH = maxHeight
        var pos by remember { mutableStateOf(Offset.Zero) }
        val l = Wx.blend(ui.info, ui.x); val scroll = rememberScrollState()
        LaunchedEffect(open) { if (!open && scroll.value > 0) scroll.animateScrollTo(0, tween(160, easing = Curves.accel)) }
        Column(
            Modifier
                .layout { m, _ ->
                    val q = m.measure(androidx.compose.ui.unit.Constraints(minWidth = w.roundToPx(), maxWidth = w.roundToPx(), maxHeight = maxH.roundToPx()))
                    val x = (fullW.roundToPx() - q.width) / 2; val y = max((top + 12.dp).roundToPx(), (fullH.toPx() * .47f - q.height / 2f).roundToInt())
                    pos = Offset(x.toFloat(), y.toFloat())
                    layout(q.width, q.height) { q.place(x, y) }
                }
                .graphicsLayer {
                    // 从聊天里那张的位置、大小长出来：整张按比例缩，下半截由裁剪一点点放出来
                    val k = p.value; val s0 = if (size.width > 0f && ui.size.width > 0f) ui.size.width / size.width else 1f; val s = Wx.lerp(s0, 1f, k)
                    transformOrigin = TransformOrigin(0f, 0f); scaleX = s; scaleY = s
                    translationX = Wx.lerp(ui.at.x - root.x - pos.x, 0f, k); translationY = Wx.lerp(ui.at.y - root.y - pos.y, 0f, k)
                    alpha = if (ready) 1f else .01f
                    shape = WxClip(Wx.lerp(ui.size.height / s0, size.height, k), Wx.lerp(22.dp.toPx() / s0, 24.dp.toPx(), k.coerceIn(0f, 1f))); clip = true
                }
                .background(panel(l)),
        ) {
            Box {
                WxTop(ui, { p.value }, draw = true, playing = true, onPress = {}, onTap = { if (!WxFloat.open) WxFloat.open = true }, onFirst = { WxFloat.lifted = true })
                Box(Modifier.align(Alignment.TopEnd).graphicsLayer { alpha = p.value.coerceIn(0f, 1f) }) {
                    Pressable({ WxFloat.open = false }, Modifier.size(44.dp).offset(1.dp, (-3).dp), label = "关闭") { on -> SvgIcon(closeIc, White.copy(alpha = if (on) .6f else 1f), 18.dp, stroke = 2f) }
                }
            }
            // 往上叠一点，两截之间不露缝
            Column(
                Modifier.layout { m, c -> val e = 3.dp.roundToPx(); val q = m.measure(c.copy(maxHeight = if (c.hasBoundedHeight) c.maxHeight + e else c.maxHeight)); layout(q.width, max(0, q.height - e)) { q.place(0, -e) } }
                    .weight(1f, fill = false).background(panel(l)).edgeFade(0.dp, 34.dp).verticalScroll(scroll),
            ) { WxDetail(ui, rise) { p.value } }
        }
    }
}

/** 第 n 样依次浮出来：开卡后 70ms 起，每样晚 25ms，各走 320ms；收的时候跟着一起淡。 */
private fun Modifier.wxRise(n: Int, rise: Animatable<Float, *>, p: () -> Float) = graphicsLayer {
    val e = Curves.decel.transform(((rise.value * 640f - 70f - 25f * n) / 320f).coerceIn(0f, 1f))
    alpha = e * ((p() - .35f) / .4f).coerceIn(0f, 1f); translationY = (1f - e) * 8.dp.toPx()
}

@Composable
private fun WxDetail(ui: WxUi, rise: Animatable<Float, *>, p: () -> Float) {
    val x = ui.info
    Txt(remember(x) { Wx.bestWord(x) }, White, 15.sp, Modifier.wxRise(0, rise, p).padding(start = 15.dp, top = 8.dp), weight = FontWeight.SemiBold, maxLines = 1)
    Row(Modifier.wxRise(1, rise, p).fillMaxWidth().padding(start = 15.dp, end = 15.dp, top = 9.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        remember(x) { Wx.bag(x) }.forEach { n ->
            Column(Modifier.weight(1f).background(White.copy(alpha = .12f), RoundedCornerShape(13.dp)).padding(top = 9.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BAG[n]?.let { SvgIcon(it, White, 23.dp, stroke = 1.6f) }
                Txt(n, White, 12.sp, Modifier.padding(top = 5.dp), maxLines = 1)
            }
        }
    }
    WxLine(ui, Modifier.wxRise(2, rise, p))
    val lo = x.w.minOfOrNull { it[1] } ?: 0; val hi = x.w.maxOfOrNull { it[2] } ?: 1; val span = max(1, hi - lo).toFloat()
    x.w.forEachIndexed { i, d ->
        Row(Modifier.wxRise(3 + i, rise, p).fillMaxWidth().height(33.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(if (i == 0) "今天" else "周" + "日一二三四五六"[(x.wd + i) % 7], White, 13.sp, Modifier.width(41.dp), maxLines = 1)
            SvgIcon(SKY.getValue(Wx.kind(d[0])), White, 19.dp, stroke = 1.7f)
            Txt("${d[1]}°", White, 13.sp, Modifier.width(38.dp), align = TextAlign.End, maxLines = 1)
            Canvas(Modifier.weight(1f).padding(horizontal = 7.dp).height(4.dp)) {
                val r = CornerRadius(size.height / 2); drawRoundRect(White.copy(alpha = .18f), cornerRadius = r)
                drawRoundRect(White, Offset((d[1] - lo) / span * size.width, 0f), Size(max(size.height, (d[2] - d[1]) / span * size.width), size.height), r)
            }
            Txt("${d[2]}°", White, 13.sp, Modifier.width(28.dp), align = TextAlign.End, weight = FontWeight.SemiBold, maxLines = 1)
        }
    }
    if (WxStage.error.isNotEmpty()) Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp)) {
        DiagBox("风景没画出来：${WxStage.error}\n${WxStage.info}\n场景：${x.s.n}\n${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · 安卓 ${android.os.Build.VERSION.RELEASE}")
    }
    Spacer(Modifier.height(22.dp))
}

/** 温度曲线：按住横着拖看每个钟点；底下淡淡的柱子是降水概率，亮一点的那块是最适合出门的一段。 */
@Composable
private fun WxLine(ui: WxUi, modifier: Modifier) {
    val x = ui.info; val scope = rememberCoroutineScope(); val best = remember(x) { Wx.best(x) }
    val ruler by animateFloatAsState(if (ui.hold) 1f else 0f, tween(180), label = "wxRuler")
    val ys = remember(x) {
        val lo = x.t.min(); val hi = x.t.max(); val m = { i: Int -> x.t[i.coerceIn(0, 11)] }
        FloatArray(12) { 64f - ((m(it - 1) + 2 * m(it) + m(it + 1)) / 4f - lo) / max(1, hi - lo) * 40f }
    }
    val tan = { i: Int -> (ys[min(11, i + 1)] - ys[max(0, i - 1)]) / 6f }
    BoxWithConstraints(
        modifier.fillMaxWidth().height(112.dp).pointerInput(ui) {
            val at = { px: Float -> ((px - 24.dp.toPx()) / ((size.width - 48.dp.toPx()) / 11f)).coerceIn(0f, 11f) }
            awaitEachGesture {
                val d = awaitFirstDown(); ui.hold = true; ui.glide(scope, at(d.position.x), 160)
                val go = awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() }
                if (go != null) horizontalDrag(go.id) { c -> ui.put(at(c.position.x)); c.consume() }
                ui.hold = false; ui.glide(scope, 0f, 620)
            }
        }.semantics { contentDescription = "逐小时气温" },
    ) {
        val wide = maxWidth.value; val step = (wide - 48f) / 11f
        Canvas(Modifier.fillMaxSize()) {
            val k = density; val px = { i: Float -> (24f + i * step) * k }
            best?.let { b -> drawRoundRect(White.copy(alpha = .13f), Offset(px(b[0].toFloat()) - 10 * k, 10 * k), Size((b[1] - b[0]) * step * k + 20 * k, 74 * k), CornerRadius(12 * k)) }
            val bw = (step - 5f) * k
            x.p.forEachIndexed { i, v -> if (v >= 20) drawRoundRect(White.copy(alpha = .17f), Offset(px(i.toFloat()) - bw / 2, (84f - v * .56f) * k), Size(bw, v * .56f * k), CornerRadius(min(6 * k, bw / 2))) }
            val c = Path().apply { moveTo(px(0f), ys[0] * k); for (i in 1..11) cubicTo(px(i - 1f) + step / 3 * k, (ys[i - 1] + tan(i - 1)) * k, px(i.toFloat()) - step / 3 * k, (ys[i] - tan(i)) * k, px(i.toFloat()), ys[i] * k) }
            drawPath(c, White, style = Stroke(2.2f * k, cap = StrokeCap.Round))
            val j = min(10, floor(ui.x).toInt()); val q = ui.x - j; val n = 1 - q
            val y = n * n * n * ys[j] + 3 * n * n * q * (ys[j] + tan(j)) + 3 * n * q * q * (ys[j + 1] - tan(j + 1)) + q * q * q * ys[j + 1]
            if (ruler > 0f) drawLine(White.copy(alpha = .55f * ruler), Offset(px(ui.x), 10 * k), Offset(px(ui.x), 84 * k), 1.5f * k)
            drawCircle(White, 5.5f * k, Offset(px(ui.x), y * k))
        }
        for (i in listOf(0, 3, 6, 9)) Txt(if (i == 0 && x.now) "现在" else "${x.hrs(i)}点", White, 12.sp, Modifier.offset((24f + i * step - 30f).dp, 91.dp).width(60.dp), align = TextAlign.Center, maxLines = 1)
    }
}
