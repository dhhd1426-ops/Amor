package com.fuguang.lueying

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.animation.core.animateDpAsState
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

private const val TOP = 6
private const val HOLD = 260L   // 按住多久算「按住」（毫秒）

/**
 * 助理栏的状态。放在 object 里：侧栏跟着它加宽、聊天页跟着往右让（Chat.kt 的 ChatPage 读 [k]），标题和对话列表跟着 [shownId] 走（Menu.kt）。
 */
internal object SideRail {
    /** 助理栏整条的宽度；全部展开时侧栏也加宽这么多，对话列表不被挤窄。 */
    val W = 64.dp
    var open by mutableStateOf(false)
    /** 展开了多少（0..1，会过头一点）。只在排版和 graphicsLayer 里读。 */
    val k = Animatable(0f)
    /** 按住头像上下滑时正在预览的那位；松手才真换（Memory.use 会存盘、换模型，预览时不能调）。 */
    var look by mutableStateOf<String?>(null)
    val shownId: String get() = look ?: Memory.activeId

    suspend fun settle() {
        if (open) k.animateTo(1f, spring(dampingRatio = .806f, stiffness = 260f, visibilityThreshold = .001f))
        else k.animateTo(0f, spring(dampingRatio = .927f, stiffness = 420f, visibilityThreshold = .001f))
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

/**
 * 助理栏：点侧栏顶上的名字，从左边滑出来的一竖排头像（全 App 换助理只有这一种方式，原型 YFZ3fXY3FsT4Md5eDmA22A）：
 * - 点一位就换；选中的变圆角方块，左边一道杏色小条头快尾慢地滑过去。
 * - 按住：头像旁边冒出名字，不松手上下滑，滑到谁先看谁的名字和对话，松手换过去；没滑就松手，从头像旁边长出扁卡片看她。
 * - 最下面「＋」去管理助理。放得下就全摆出来（每位 56 到 50dp），放不下才滚。
 * 手势整条栏自己收（每位不各挂点按）：按住之后在 Initial 这一趟拿事件，里面的滚动、外面拖侧栏都不会接走。
 */
@Composable
internal fun AssistantRail(history: ConvStore, modifier: Modifier = Modifier, onManage: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val people = Memory.all
    val n = people.size
    val shown = people.indexOfFirst { it.id == SideRail.shownId }.coerceAtLeast(0)
    var peek by remember { mutableStateOf<String?>(null) }
    var press by remember { mutableIntStateOf(-1) }   // 手指按着的（还没到「按住」）
    var held by remember { mutableIntStateOf(-1) }    // 按住之后手指停在第几位
    val manage by rememberUpdatedState(onManage)
    BoxWithConstraints(modifier.width(SideRail.W).fillMaxHeight().padding(bottom = if (Shell.wide) 12.dp else 84.dp)) {
        val item = ((maxHeight - TOP.dp) / (n + 1)).coerceIn(50.dp, 56.dp)
        val itemPx = with(density) { item.toPx() }
        val topPx = with(density) { TOP.dp.toPx() }
        val viewPx = with(density) { maxHeight.toPx() }
        val overflow = item * (n + 1) + TOP.dp > maxHeight
        val cell by rememberUpdatedState(itemPx)
        // 小条的上沿和下沿各一根弹簧：往哪边走，那一头快，另一头拖一下再跟上
        val barH = with(density) { 36.dp.toPx() }
        val barTop = remember { Animatable(topPx + shown * itemPx + (itemPx - barH) / 2) }
        val barEnd = remember { Animatable(topPx + shown * itemPx + (itemPx + barH) / 2) }
        LaunchedEffect(shown, itemPx) {
            val to = topPx + shown * itemPx + (itemPx - barH) / 2
            val lead = spring<Float>(dampingRatio = .8f, stiffness = 620f)
            val tail = spring<Float>(dampingRatio = .93f, stiffness = 260f)
            val down = to > barTop.value
            launch { barTop.animateTo(to, if (down) tail else lead) }
            launch { barEnd.animateTo(to + barH, if (down) lead else tail) }
        }
        // 展开时，现在这位要在看得见的地方
        LaunchedEffect(Unit) {
            val y = topPx + shown * itemPx
            if (y + itemPx > viewPx) scroll.scrollTo((y + itemPx - viewPx).toInt() + 1)
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    fun hit(y: Float) = floor((y + scroll.value - topPx) / cell).toInt()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val count = Memory.all.size
                        val from = hit(down.position.y)
                        if (!SideRail.open || from !in 0..count) return@awaitEachGesture
                        try {
                            press = from
                            // 1 = 点了一下，0 = 滚动或拖侧栏去了，null = 按住了
                            val r: Int? = withTimeoutOrNull(if (from == count) 60_000L else HOLD) {
                                var out = -1
                                while (out < 0) {
                                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    if (c == null || c.isConsumed) out = 0
                                    else if (!c.pressed) { c.consume(); out = 1 }
                                    else if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) out = 0
                                }
                                out
                            }
                            press = -1
                            if (r == 1) {
                                if (from == count) manage()
                                else Memory.all.getOrNull(from)?.let { p ->
                                    if (p.id != Memory.activeId) { Memory.use(p); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                                }
                            }
                            if (r != null) return@awaitEachGesture
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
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
                            if (done && p != null) {
                                if (!moved) peek = p.id else if (p.id != Memory.activeId) Memory.use(p)
                            }
                        } finally {
                            // 被打断（侧栏收了、系统手势接走）也回到原来那位
                            press = -1; held = -1; SideRail.look = null
                        }
                    }
                }
                .then(if (overflow) Modifier.edgeFade(8.dp, 18.dp) else Modifier)
                .verticalScroll(scroll),
        ) {
            Column(Modifier.padding(top = TOP.dp)) {
                people.forEachIndexed { i, p ->
                    key(p.id) {
                        RailItem(p, item, on = i == shown, far = abs(i - shown), pressed = press == i, held = held == i, onUse = { if (p.id != Memory.activeId) Memory.use(p) }, onPeek = { peek = p.id }) {
                            if (peek == p.id) PeekCard(history, p, onDismiss = { peek = null }, onUse = { if (p.id != Memory.activeId) Memory.use(p); peek = null }, onManage = { peek = null; onManage() })
                        }
                    }
                }
                val hot = press == n
                Box(
                    Modifier.size(SideRail.W, item).railIn { abs(n - shown) }
                        .semantics { role = Role.Button; contentDescription = "管理助理"; onClick { manage(); true } },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(44.dp).border(1.5.dp, veil(if (hot) .3f else .16f), CircleShape), contentAlignment = Alignment.Center) {
                        SvgIcon(SideIcons.plus, if (hot) Page.ink else Page.muted, 18.dp, stroke = 1.7f)
                    }
                }
            }
            Box(
                Modifier.width(4.dp).height(36.dp)
                    .graphicsLayer {
                        val o = SideRail.k.value.coerceIn(0f, 1f)
                        translationX = -5.dp.toPx() * (1f - o)
                        translationY = barTop.value
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleY = ((barEnd.value - barTop.value) / size.height).coerceAtLeast(.2f)
                    }
                    .background(SideWarm, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)),
            )
        }
        // 和右边对话列表之间一道很淡的竖线
        Box(Modifier.align(Alignment.TopEnd).width(1.dp).fillMaxHeight().graphicsLayer { scaleY = SideRail.k.value.coerceIn(0f, 1f) }.background(veil(.04f)))
        // 按住时冒出的名字：跟着手指停在的那位
        people.getOrNull(held)?.let { p ->
            NameTip(p.name, Modifier.offset { IntOffset(SideRail.W.roundToPx() + 2.dp.roundToPx(), (topPx + held * itemPx + itemPx / 2 - 22.dp.toPx() - scroll.value).toInt()) })
        }
    }
}

/** 出场：从现在这位往上下两边依次从左边出来；[far] 是离现在这位几格。 */
private fun Modifier.railIn(far: () -> Int): Modifier = graphicsLayer {
    val late = minOf(5, far()) * .09f
    val q = ((SideRail.k.value - late) / (1f - late)).coerceIn(0f, 1.08f)
    translationX = -34.dp.toPx() * (1f - q)
    scaleX = .7f + .3f * q; scaleY = scaleX
    alpha = q.coerceAtMost(1f)
}

/** 一位：头像 44dp，同名的右下角标第几个。点按、按住由整条栏收，这里只给读屏软件留了动作。 */
@Composable
private fun RailItem(
    p: Persona, h: Dp, on: Boolean, far: Int, pressed: Boolean, held: Boolean,
    onUse: () -> Unit, onPeek: () -> Unit, card: @Composable () -> Unit,
) {
    val corner by animateDpAsState(if (on || held) 15.dp else 22.dp, spring(dampingRatio = .8f, stiffness = 420f), label = "corner")
    val dim by animateFloatAsState(if (on || held) 1f else .62f, label = "dim")
    val sc by animateFloatAsState(if (held) 1.1f else if (pressed) .9f else 1f, if (pressed) tween(90) else spring(.55f, 500f), label = "press")
    Box(
        Modifier.size(SideRail.W, h).railIn { far }.semantics(mergeDescendants = true) {
            role = Role.Button; selected = on; contentDescription = p.name
            onClick("换成 ${p.name}") { onUse(); true }
            onLongClick("看看 ${p.name}") { onPeek(); true }
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer { scaleX = sc; scaleY = sc; alpha = dim }) {
            PersonaDot(p, 44.dp, RoundedCornerShape(corner))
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
