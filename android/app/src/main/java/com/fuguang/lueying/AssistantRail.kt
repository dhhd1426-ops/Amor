package com.fuguang.lueying

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor

private const val HOLD = 260L   // 按住多久算「按住」（毫秒）
private val Cell = 54.dp        // 每位占多高
private val Pad = 3.dp          // 胶囊上下留的
private val Gap = 8.dp          // 离屏幕左边
private val Out = 92.dp         // 收着时退到左边多远
private val Drop = 14.dp        // 胶囊顶离安全区：和侧栏名字那一行对齐

/** 换助理的长胶囊的状态。放在 object 里：图标列、侧栏的字跟着 [k] 退（Chat.kt），标题和对话列表跟着 [shownId] 走（Menu.kt）。 */
internal object SideRail {
    val W = 60.dp
    var open by mutableStateOf(false)
    /** 出来了多少（0..1，会过头一点）；手指左滑时直接跟手。只在排版和 graphicsLayer 里读。 */
    val k = Animatable(0f)
    /** 松手时的速度（k 每秒），收回去时接着用。 */
    var fling = 0f
    /** 胶囊开着时换过人：底下侧栏的字亮回来一些。 */
    var lit by mutableStateOf(false)
    /** 按住头像上下滑时正在预览的那位；松手才真换（Memory.use 会存盘、换模型，预览时不能调）。 */
    var look by mutableStateOf<String?>(null)
    val shownId: String get() = look ?: Memory.activeId

    fun toggle() { if (!open) lit = false; open = !open }

    suspend fun settle() {
        val v = fling; fling = 0f
        if (open) k.animateTo(1f, spring(dampingRatio = .693f, stiffness = 300f, visibilityThreshold = .001f), v)
        else k.animateTo(0f, spring(dampingRatio = 1f, stiffness = 420f, visibilityThreshold = .001f), v)
    }
}

/** 名字一样、又没有头像的几位：在首字右下角标第几个；不重名的回 null。 */
private fun sameNo(p: Persona): Int? {
    val same = Memory.all.filter { it.name.trim() == p.name.trim() && Avatars.get(it.id) == null }
    val at = same.indexOfFirst { it.id == p.id }
    return if (same.size > 1 && at >= 0) at + 1 else null
}

/** 侧栏背后那团光的颜色：有头像取整张图的平均色（提亮一点），没有就是她的底色。 */
@Composable
internal fun railGlow(): Color {
    val p = Memory.get(SideRail.shownId) ?: Memory.active
    val v = Avatars.version
    val base = tintOf(p)
    return remember(p.id, v, base) {
        val img = Avatars.get(p.id) ?: return@remember base
        runCatching {
            val one = android.graphics.Bitmap.createScaledBitmap(img.asAndroidBitmap(), 8, 8, true)
            var r = 0; var g = 0; var b = 0
            for (x in 0 until 8) for (y in 0 until 8) { val c = one.getPixel(x, y); r += android.graphics.Color.red(c); g += android.graphics.Color.green(c); b += android.graphics.Color.blue(c) }
            fun up(n: Int) = (n / 64 * 3 / 2 + 20).coerceAtMost(255)
            Color(up(r), up(g), up(b))
        }.getOrDefault(base)
    }
}

/** 胶囊的底：比侧栏亮一档。 */
private val pillFill: Color get() = when {
    Skin.frost -> rgba(80, 83, 91, .74f)
    Skin.grad -> Color.White.copy(alpha = .72f)
    Skin.light -> Color.White
    else -> Color(0xFF2E2E2D)
}

/**
 * 换助理的长胶囊（全 App 只有这一种方式，原型 DamLchm9vzgHcDKsCStTvN）：点侧栏顶上的名字，整条从屏幕左边弹出来，浮在侧栏上面。
 * - 长度跟人数走，到底为止，装不下在里面滑，两头淡出。选中的那位变大、满色、带一点自己颜色的光，其余退小退暗。
 * - 点一位就换，胶囊留着；点空白、在胶囊或旁边往左滑、返回，都只收胶囊，侧栏还在。
 * - 按住：旁边冒出名字，不松手上下滑，滑到谁先看谁的名字和对话，松手换过去；没滑就松手，从头像旁边长出扁卡片看她。
 * - 最下面「＋」去管理助理。
 * 宽屏（Shell.wide）正好盖住左边那列图标，图标由 Chat.kt 先退掉。[side] 是侧栏的位移：侧栏收走时胶囊跟着走。
 * 手势整条自己收（每位不各挂点按）：按住之后在 Initial 这一趟拿事件，里面的滚动不会接走。
 */
@Composable
internal fun AssistantPill(history: ConvStore, side: () -> Float, onManage: () -> Unit) {
    val open = SideRail.open
    androidx.activity.compose.BackHandler(enabled = open) { SideRail.open = false }
    val showing by remember { androidx.compose.runtime.derivedStateOf { SideRail.open || SideRail.k.value > .002f } }
    if (!showing) return
    // 垫一层接住别处的手指：点一下、往左或上下划都只收胶囊。等走出一段才收，不在按下时收：系统的返回手势也会先给一个按下
    if (open) Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val gone = c.isConsumed
                    val d = c.position - down.position
                    c.consume()
                    if (gone) break
                    if (!c.pressed) { if (d.getDistance() <= viewConfiguration.touchSlop) SideRail.open = false; break }
                    if (d.x < -32.dp.toPx() || abs(d.y) > 32.dp.toPx()) SideRail.open = false
                }
            }
        },
    )
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val people = Memory.all
    val n = people.size
    val shown = people.indexOfFirst { it.id == SideRail.shownId }.coerceAtLeast(0)
    var peek by remember { mutableStateOf<String?>(null) }
    var press by remember { mutableIntStateOf(-1) }   // 手指按着的（还没到「按住」）
    var held by remember { mutableIntStateOf(-1) }    // 按住之后手指停在第几位
    var said by remember { mutableStateOf<String?>(null) }   // 刚换成的那位，名字冒一下
    LaunchedEffect(said) { if (said != null) { delay(1100); said = null } }
    LaunchedEffect(scroll.isScrollInProgress) { if (scroll.isScrollInProgress) said = null }
    val manage by rememberUpdatedState(onManage)
    fun use(p: Persona) {
        if (p.id != Memory.activeId) { Memory.use(p); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        said = p.id; SideRail.lit = true
    }
    BoxWithConstraints(
        Modifier.fillMaxHeight()
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
            .padding(start = Gap, top = Drop, bottom = 16.dp).width(SideRail.W),
    ) {
        val tall = minOf(maxHeight, Cell * (n + 1) + Pad * 2)
        val cellPx = with(density) { Cell.toPx() }
        val padPx = with(density) { Pad.toPx() }
        // 展开时，现在这位要在看得见的地方
        LaunchedEffect(Unit) {
            val y = padPx + shown * cellPx
            val h = with(density) { tall.toPx() }
            if (y + cellPx * 1.5f > h) scroll.scrollTo((y - h / 2 + cellPx / 2).toInt())
        }
        val round = RoundedCornerShape(30.dp)
        Box(Modifier.width(SideRail.W).height(tall).graphicsLayer { translationX = side().coerceAtMost(0f) - (1f - SideRail.k.value) * Out.toPx() }) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { shadowElevation = 16.dp.toPx(); shape = round; clip = true; ambientShadowColor = Color.Black; spotShadowColor = Color.Black }
                    .then(if (Skin.glass) Modifier.frost(round, pillFill) else Modifier.background(pillFill))
                    .border(1.dp, Brush.verticalGradient(if (Skin.light) listOf(Color.White, Color.White.copy(alpha = .6f)) else listOf(Color.White.copy(alpha = .3f), Color.White.copy(alpha = .1f), Color.White.copy(alpha = .07f))), round),
            )
            Box(
                Modifier.fillMaxSize().clip(round)
                    .pointerInput(cellPx) {
                        fun hit(y: Float) = floor((y + scroll.value - padPx) / cellPx).toInt()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val vt = VelocityTracker()
                            vt.addPosition(down.uptimeMillis, down.position)
                            val count = Memory.all.size
                            val from = hit(down.position.y)
                            if (!SideRail.open) return@awaitEachGesture
                            try {
                                press = from
                                // 1 = 点了一下，2 = 横着拖，0 = 滚动去了，null = 按住了
                                val r: Int? = withTimeoutOrNull(if (from !in 0 until count) 60_000L else HOLD) {
                                    var out = -1
                                    while (out < 0) {
                                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                        if (c == null || c.isConsumed) { out = 0; continue }
                                        vt.addPosition(c.uptimeMillis, c.position)
                                        val d = c.position - down.position
                                        if (!c.pressed) { c.consume(); out = 1 }
                                        else if (d.getDistance() > viewConfiguration.touchSlop) { if (abs(d.x) > abs(d.y) * 1.2f) { c.consume(); out = 2 } else out = 0 }
                                    }
                                    out
                                }
                                press = -1
                                if (r == 1) { if (from == count) manage() else Memory.all.getOrNull(from)?.let { use(it) } }
                                if (r == 2) {
                                    // 往左跟手，松手接着这个速度收走或者弹回
                                    said = null
                                    val base = SideRail.k.value
                                    var x0 = Float.NaN
                                    var dx = 0f
                                    var ok = false
                                    while (true) {
                                        val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) { ok = !c.isConsumed; c.consume(); break }
                                        vt.addPosition(c.uptimeMillis, c.position)
                                        c.consume()
                                        if (x0.isNaN()) x0 = c.previousPosition.x
                                        dx = (c.position.x - x0).coerceAtMost(0f)
                                        val to = base + dx / Out.toPx()
                                        scope.launch { SideRail.k.snapTo(to) }
                                    }
                                    val v = vt.calculateVelocity().x
                                    SideRail.fling = v.coerceAtMost(0f) / Out.toPx()
                                    if (ok && (dx < -12.dp.toPx() || v < -300.dp.toPx())) SideRail.open = false
                                    else { SideRail.fling = 0f; scope.launch { SideRail.settle() } }
                                }
                                if (r != null) return@awaitEachGesture
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                said = null
                                held = from
                                var at = from
                                var moved = false
                                var done = false
                                while (true) {
                                    val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) { done = !c.isConsumed; c.consume(); break }
                                    c.consume()
                                    val y = c.position.y
                                    val edge = 24.dp.toPx()
                                    if (y < edge) scroll.dispatchRawDelta(-8f) else if (y > this.size.height - edge) scroll.dispatchRawDelta(8f)
                                    val to = hit(y).coerceIn(0, (Memory.all.size - 1).coerceAtLeast(0))
                                    if (to != at) {
                                        at = to; moved = true; held = to
                                        SideRail.look = Memory.all.getOrNull(to)?.id
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                                val p = Memory.all.getOrNull(at)
                                if (done && p != null) { if (!moved) peek = p.id else use(p) }
                            } finally {
                                // 被打断（侧栏收了、系统手势接走）也回到原来那位
                                press = -1; held = -1; SideRail.look = null
                            }
                        }
                    }
                    .pillFade(scroll)
                    .verticalScroll(scroll).padding(vertical = Pad),
            ) {
                Column {
                    val late = { i: Int -> i - (scroll.value / cellPx).toInt() }
                    people.forEachIndexed { i, p ->
                        key(p.id) {
                            RailItem(p, late = { late(i) }, on = i == shown, pressed = press == i, held = held == i, onUse = { use(p) }, onPeek = { peek = p.id }) {
                                if (peek == p.id) PeekCard(history, p, onDismiss = { peek = null }, onUse = { use(p); peek = null }, onManage = { peek = null; onManage() })
                            }
                        }
                    }
                    val hot = press == n
                    Box(
                        Modifier.size(SideRail.W, Cell).railIn { late(n) }
                            .semantics { role = Role.Button; contentDescription = "管理助理"; onClick { manage(); true } },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(38.dp).border(1.5.dp, veil(if (hot) .3f else .16f), CircleShape), contentAlignment = Alignment.Center) {
                            SvgIcon(SideIcons.plus, if (hot) Page.ink else Page.muted, 17.dp, stroke = 1.7f)
                        }
                    }
                }
            }
            // 冒出的名字：按住时跟着手指，换完人停一下。宽屏侧栏的名字没被挡，不用再冒
            val tip = if (Shell.wide) -1 else if (held >= 0) held else people.indexOfFirst { it.id == said }
            people.getOrNull(tip)?.let { p ->
                NameTip(p.name, Modifier.offset { IntOffset(SideRail.W.roundToPx() + 10.dp.roundToPx(), (padPx + tip * cellPx + cellPx / 2 - 22.dp.toPx() - scroll.value).toInt()) })
            }
        }
    }
}

/** 上下还有人的那一头淡出；到头了就不淡。 */
private fun Modifier.pillFade(scroll: ScrollState): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val max = 34.dp.toPx(); val near = 24.dp.toPx()
        val a = (scroll.value / near).coerceIn(0f, 1f)
        val b = ((scroll.maxValue - scroll.value) / near).coerceIn(0f, 1f)
        if (a > 0f || b > 0f) drawRect(
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 1f - a), (max * a / size.height).coerceIn(.0001f, .49f) to Color.Black,
                (1f - max * b / size.height).coerceIn(.51f, .9999f) to Color.Black, 1f to Color.Black.copy(alpha = 1f - b),
            ),
            blendMode = BlendMode.DstIn,
        )
    }

/** 出场：跟着胶囊进来，从上往下一位比一位晚一点；[far] 是看得见的第几格。 */
private fun Modifier.railIn(far: () -> Int): Modifier = graphicsLayer {
    val late = (far() * .045f).coerceIn(0f, .4f)
    val q = ((SideRail.k.value - late) / (1f - late)).coerceIn(0f, 1.05f)
    translationX = -30.dp.toPx() * (1f - q)
    alpha = (q * 1.4f).coerceAtMost(1f)
}

/** 一位：选中的放到 48dp、满色、背后一团自己颜色的光，其余缩到 35dp、退暗；同名的右下角标第几个。点按、按住由整条胶囊收，这里只给读屏软件留了动作。 */
@Composable
private fun RailItem(
    p: Persona, late: () -> Int, on: Boolean, pressed: Boolean, held: Boolean,
    onUse: () -> Unit, onPeek: () -> Unit, card: @Composable () -> Unit,
) {
    val sel by animateFloatAsState(if (on) 1f else 0f, tween(340, easing = Curves.decel), label = "sel")
    val sc by animateFloatAsState(if (held) 1.04f else if (pressed) .9f else 1f, if (pressed) tween(80) else spring(.7f, 500f), label = "press")
    val glow = tintOf(p)
    Box(
        Modifier.size(SideRail.W, Cell).railIn(late).semantics(mergeDescendants = true) {
            role = Role.Button; selected = on; contentDescription = p.name
            onClick("换成 ${p.name}") { onUse(); true }
            onLongClick("看看 ${p.name}") { onPeek(); true }
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.graphicsLayer { scaleX = (.8f + .29f * sel) * sc; scaleY = scaleX }
                .drawBehind {
                    if (sel <= .01f) return@drawBehind
                    val r = size.minDimension / 2; val far = r + 9.dp.toPx()
                    val at = center.copy(y = center.y + 3.dp.toPx())
                    drawCircle(Brush.radialGradient(0f to glow.copy(alpha = .5f * sel), (r - 2.dp.toPx()) / far to glow.copy(alpha = .5f * sel), 1f to glow.copy(alpha = 0f), center = at, radius = far), far, at)
                }
                .graphicsLayer { alpha = .6f + .4f * sel },
        ) {
            PersonaDot(p, 44.dp)
            val v = Avatars.version
            val names = Memory.all.map { it.name }
            val no = remember(p.id, v, names) { sameNo(p) }
            if (no != null) Txt("$no", Skin.onAccent, 10.5.sp, Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 3.dp), maxLines = 1)
        }
        card()
    }
}

/** 按住头像时旁边冒出的名字。 */
@Composable
private fun NameTip(name: String, modifier: Modifier) {
    val k = remember { Animatable(0f) }
    LaunchedEffect(Unit) { k.animateTo(1f, spring(dampingRatio = .75f, stiffness = 520f)) }
    Box(modifier.wrapContentWidth(Alignment.Start, unbounded = true)) {
        Box(
            Modifier.graphicsLayer { scaleX = .86f + .14f * k.value; scaleY = scaleX; alpha = k.value.coerceIn(0f, 1f); transformOrigin = TransformOrigin(0f, .5f) }
                .height(44.dp).background(Skin.sheet, RoundedCornerShape(50)).padding(horizontal = 17.dp),
            contentAlignment = Alignment.Center,
        ) { Txt(name, Page.ink, 17.sp, Modifier.widthIn(max = 150.dp), family = FontFamily.Serif, weight = FontWeight.Medium, maxLines = 1) }
    }
}

/** 按住头像时，从头像右边长出的扁卡片：她是谁、聊过多少、最近那段对话；「她的设置」「换成她」。 */
@Composable
private fun PeekCard(history: ConvStore, p: Persona, onDismiss: () -> Unit, onUse: () -> Unit, onManage: () -> Unit) {
    val k = remember { Animatable(0f) }
    LaunchedEffect(Unit) { k.animateTo(1f, spring(dampingRatio = .8f, stiffness = 420f)) }
    Popup(alignment = Alignment.CenterStart, offset = IntOffset(with(LocalDensity.current) { 58.dp.roundToPx() }, 0),
        onDismissRequest = onDismiss, properties = PopupProperties(focusable = true, dismissOnClickOutside = true)) {
        Column(
            Modifier.width(236.dp)
                .graphicsLayer { scaleX = .85f + .15f * k.value; scaleY = .85f + .15f * k.value; alpha = k.value.coerceIn(0f, 1f); transformOrigin = TransformOrigin(0f, .5f) }
                .background(Skin.sheet, RoundedCornerShape(18.dp)).padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PersonaDot(p, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Txt(p.name, Page.ink, 16.sp, maxLines = 1)
                    Txt(personaMeta(history, p), SideFaint, 11.5.sp, Modifier.padding(top = 2.dp), maxLines = 1)
                }
            }
            val last = history.of(p.id).maxByOrNull { it.updated }
            Txt(last?.let { "最近：" + it.title } ?: "还没聊过。", Page.muted, 12.5.sp,
                Modifier.padding(top = 12.dp).fillMaxWidth().background(veil(.05f), RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 9.dp), maxLines = 2, lineHeight = 19.sp)
            Row(Modifier.padding(top = 12.dp)) {
                PressSurface(onManage, Modifier.weight(1f).height(38.dp), shape = RoundedCornerShape(12.dp), fill = veil(.06f), pressedFill = veil(.12f), label = "她的设置") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Txt("她的设置", Page.ink, 13.5.sp) }
                }
                Spacer(Modifier.width(8.dp))
                val on = p.id == Memory.activeId
                PressSurface(onUse, Modifier.weight(1f).height(38.dp), shape = RoundedCornerShape(12.dp), fill = SideWarm, pressedFill = SideWarm.copy(alpha = .85f), label = if (on) "就是她" else "换成她") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Txt(if (on) "就是她" else "换成她", Skin.onAccent, 13.5.sp) }
                }
            }
        }
    }
}
