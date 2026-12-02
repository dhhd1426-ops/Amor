package com.fuguang.lueying

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/*
 * 助理设置 › 记忆，和「记忆」设置页：照 Kelivo 最新源码原样搬（Chevey339/kelivo 提交 d96bd65 的
 * assistant_settings_edit_memory_tab.dart、memory_ui.dart、memory_settings_page.dart、ios_switch.dart、tip_icon.dart），
 * 原型 https://claude.ai/artifact/Dj2paLCCjqGTkMqP4qXCPT。尺寸、字号、文字都是源码里的数。
 *
 * 动效是按用户录屏（120 帧）逐帧量的，和源码常量、Flutter 默认值对得上，所以这一页不用 K.decel / K.accel 那套：
 *   开关 220ms easeOutCubic，按下缩到 .98（100ms）；行的展开收起 180ms easeOutCubic（AnimatedSize，从中间展开，收起时内容当帧消失）；
 *   行按下字和图标淡到 45%（220ms）；提示气泡进 150ms、出 75ms、停 8 秒；弹层见 KSheetState.kelivo。
 *
 * 没照原版的三处：删除不先问、底部 4 秒撤销（Amor 的规矩）；确认和长按菜单用底部弹层（全 App 不用居中对话框）；多一行「前情」。
 */

/** 这一页的颜色：卡片、点缀色沿用 K（助理设置九个标签页共用），其余照 Kelivo 默认配色的角色取。 */
internal object MK {
    val on: Color get() = if (Skin.light) Color(0xFF202020) else Color(0xFFF4F4F7)
    fun on(a: Float): Color = on.copy(alpha = a)
    /** 弹层底色：比卡片暗一档（Kelivo 的 overlaySurface = 页面底色）。 */
    val sheet: Color get() = if (Skin.light) Color(0xFFF1F1F4) else Color(0xFF15161A)
    val fill: Color get() = K.card2
    val line: Color get() = if (Skin.light) Color(0x2E000000) else Color(0x2EFFFFFF)
    val err: Color get() = if (Skin.light) Color(0xFFBB0947) else Color(0xFFFCB4BD)
    val ter: Color get() = if (Skin.light) Color(0xFF75546F) else Color(0xFFE3BADA)
    val sec: Color get() = if (Skin.light) Color(0xFF595D72) else Color(0xFFC2C5DD)
    val offTrack: Color get() = if (Skin.light) Color(0x14202020) else Color(0xFF1A1B1F)
    val onKnob: Color get() = if (Skin.light) Color.White else Color(0xFF1A1B1F)
    val offKnob: Color get() = if (Skin.light) Color.White else Color(0xFF63646A)
    /** Curves.easeOutCubic */
    val eoc = CubicBezierEasing(.215f, .61f, .355f, 1f)

    fun typeZh(t: String) = when (t) { "identity" -> "身份"; "workflow" -> "工作流"; "voice" -> "语气"; else -> "指令" }
    fun typeColor(t: String): Color = when (t) { "identity" -> K.acc; "workflow" -> ter; "voice" -> sec; else -> err }
    fun sourceZh(s: String) = when (s) { "tool" -> "工具"; "extracted" -> "提取"; "distilled" -> "蒸馏"; else -> "手动" }
    val SCOPES = listOf(
        Triple("alwaysGlobal", "一律全局", "新记忆对所有助手可见"),
        Triple("alwaysAssistant", "一律本助手", "新记忆只对本助手可见"),
        Triple("toolDefaultGlobal", "模型自选（默认全局）", "模型可选择全局或本助手，缺省写入全局"),
        Triple("toolDefaultAssistant", "模型自选（默认本助手）", "模型可选择全局或本助手，缺省写入本助手"),
    )
    val DEDUPE = listOf(
        Triple("batched", "合并", "一次请求判断本轮全部候选。更快更省；条目多时精度较差。"),
        Triple("perItem", "逐条", "每条候选单独请求判断。更准确，但会增加处理模型调用。"),
    )
    val LANGS = listOf(
        Triple("auto", "自动", "跟随界面语言（中文用 zh，否则用 en）"),
        Triple("zh", "中文", "始终使用中文记忆提示词与工具描述"),
        Triple("en", "English", "始终使用英文记忆提示词与工具描述"),
    )
    const val TIP_FULL = "仅对当前助手生效，可多选。选中类型会注入全局及当前助手的全部有效记忆，不受条数限制，会增加上下文和 token 消耗。"
    const val TIP_MAX = "此限制仅适用于未在助手记忆设置中选择全量注入的类型。某一类型的记忆超过该条数时，只注入最近的若干条，其余由模型用 memory_search_profile 按需查询。调大更全面但更费 token。"
}

/** Kelivo 这一页用的 Lucide 图标（24 格，线宽 2），路径取自 lucide 原图。 */
internal object MKI {
    val bookHeart = Ic("M16 8.2A2.22 2.22 0 0 0 13.8 6c-.8 0-1.4.3-1.8.9-.4-.6-1-.9-1.8-.9A2.22 2.22 0 0 0 8 8.2c0 .6.3 1.2.7 1.6A226.652 226.652 0 0 0 12 13a404 404 0 0 0 3.3-3.1 2.413 2.413 0 0 0 .7-1.7M4 19.5v-15A2.5 2.5 0 0 1 6.5 2H19a1 1 0 0 1 1 1v18a1 1 0 0 1-1 1H6.5a1 1 0 0 1 0-5H20")
    val sparkles = Ic("M9.937 15.5A2 2 0 0 0 8.5 14.063l-6.135-1.582a.5.5 0 0 1 0-.962L8.5 9.936A2 2 0 0 0 9.937 8.5l1.582-6.135a.5.5 0 0 1 .963 0L14.063 8.5A2 2 0 0 0 15.5 9.937l6.135 1.581a.5.5 0 0 1 0 .964L15.5 14.063a2 2 0 0 0-1.437 1.437l-1.582 6.135a.5.5 0 0 1-.963 0zM20 3v4M22 5h-4M4 17v2M5 18H3")
    val listChecks = Ic("M3 17l2 2 4-4M3 7l2 2 4-4M13 6h8M13 12h8M13 18h8")
    val fileClock = Ic("M16 22h2a2 2 0 0 0 2-2V7l-5-5H6a2 2 0 0 0-2 2v3M14 2v4a2 2 0 0 0 2 2h4M9.5 17.5 8 16.25V14", listOf(floatArrayOf(8f, 16f, 6f)))
    val layers = Ic("m16.02 12 5.48 3.13a1 1 0 0 1 0 1.74L13 21.74a2 2 0 0 1-2 0l-8.5-4.87a1 1 0 0 1 0-1.74L7.98 12M13 13.74a2 2 0 0 1-2 0L2.5 8.87a1 1 0 0 1 0-1.74L11 2.26a2 2 0 0 1 2 0l8.5 4.87a1 1 0 0 1 0 1.74Z")
    val earth = Ic("M21.54 15H17a2 2 0 0 0-2 2v4.54M7 3.34V5a3 3 0 0 0 3 3a2 2 0 0 1 2 2c0 1.1.9 2 2 2a2 2 0 0 0 2-2c0-1.1.9-2 2-2h3.17M11 21.95V18a2 2 0 0 0-2-2a2 2 0 0 1-2-2v-1a2 2 0 0 0-2-2H2.05", listOf(floatArrayOf(12f, 12f, 10f)))
    val fileText = Ic("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7ZM14 2v4a2 2 0 0 0 2 2h4M10 9H8M16 13H8M16 17H8")
    val info = Ic("M3.85 8.62a4 4 0 0 1 4.78-4.77 4 4 0 0 1 6.74 0 4 4 0 0 1 4.78 4.78 4 4 0 0 1 0 6.74 4 4 0 0 1-4.77 4.78 4 4 0 0 1-6.75 0 4 4 0 0 1-4.78-4.77 4 4 0 0 1 0-6.76ZM12 16L12 12M12 8L12.01 8")
    val pencil = Ic("M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497zM15 5l4 4")
    val trash = Ic("M3 6h18M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2M10 11L10 17M14 11L14 17")
    val x = Ic("M18 6 6 18M6 6l12 12")
    val bookmark = Ic("m19 21-7-4-7 4V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v16z")
    val restore = Ic("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8M3 3v5h5")
}

/* ---------- 提示气泡（tip_icon.dart：点一下出气泡，点别处收） ---------- */

internal object MkTips {
    var text by mutableStateOf("")
    /** 小图标的中心，整屏坐标。 */
    var at by mutableStateOf(Offset.Zero)
    var shown by mutableStateOf(false)
    var seq by mutableIntStateOf(0)
    fun show(t: String, p: Offset) { text = t; at = p; shown = true; seq++ }
}

@Composable
internal fun MkTip(text: String) {
    var center by remember { mutableStateOf(Offset.Zero) }
    Pressable({ MkTips.show(text, center) }, Modifier.size(28.dp).onGloballyPositioned { center = it.boundsInRoot().center }, label = "说明") { pr ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SvgIcon(MKI.info, MK.on(if (pr) .25f else .45f), 16.dp, stroke = 2f) }
    }
}

/** 放在页面那一层 Box 里：气泡画在小图标下方 24dp，离两边至少 10dp，放不下就翻到上面。 */
@Composable
internal fun BoxScope.MkTipLayer() {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val a by animateFloatAsState(if (MkTips.shown) 1f else 0f, if (MkTips.shown) tween(150, easing = K.std) else tween(75, easing = LinearEasing), label = "mktip")
    LaunchedEffect(MkTips.seq) { if (MkTips.shown) { delay(8000); MkTips.shown = false } }
    DisposableEffect(Unit) { onDispose { MkTips.shown = false } }
    val out = outsideTap(MkTips.shown) { MkTips.shown = false }
    val d = LocalDensity.current
    Box(Modifier.matchParentSize().onGloballyPositioned { origin = it.positionInRoot(); box = it.size }) {
        if (a > 0f || MkTips.shown) {
            val m = with(d) { 10.dp.toPx() }
            val gap = with(d) { 24.dp.toPx() }
            val x = (MkTips.at.x - origin.x - size.width / 2f).coerceIn(m, (box.width - m - size.width).coerceAtLeast(m))
            val below = MkTips.at.y - origin.y + gap
            val y = if (below + size.height > box.height - m) MkTips.at.y - origin.y - gap - size.height else below
            Txt(
                MkTips.text, if (Skin.light) Color.White else Color.Black, 14.sp,
                Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }.then(out).onSizeChanged { size = it }.graphicsLayer { alpha = a }
                    .widthIn(max = 280.dp).heightIn(min = 32.dp).clip(RoundedCornerShape(4.dp))
                    .background(if (Skin.light) Color(0xE6616161) else Color(0xE6FFFFFF)).padding(horizontal = 16.dp, vertical = 6.dp),
                lineHeight = 20.sp,
            )
        }
    }
}

/* ---------- 撤销条（和 MemUndoBar 一个样子，删这里的记忆和摘要用） ---------- */

internal object MkUndo {
    var item by mutableStateOf<Pair<String, () -> Unit>?>(null)
    fun show(text: String, back: () -> Unit) { item = text to back }
}

@Composable
internal fun MkUndoBar(modifier: Modifier) {
    val u = MkUndo.item
    var last by remember { mutableStateOf(u) }
    if (u != null) last = u
    LaunchedEffect(u) { if (u != null) { delay(4000); if (MkUndo.item === u) MkUndo.item = null } }
    val out = outsideTap(u != null) { MkUndo.item = null }
    AnimatedVisibility(
        u != null, modifier,
        enter = fadeIn(tween(200)) + slideInVertically(tween(420, easing = K.decel)) { it },
        exit = fadeOut(tween(200)) + slideOutVertically(tween(280, easing = K.accel)) { it },
    ) {
        Row(
            out.clip(RoundedCornerShape(50)).background(K.pill).padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(last?.first ?: "", K.ink, 14.sp, maxLines = 1)
            Spacer(Modifier.width(12.dp))
            Pressable({ last?.second?.invoke(); MkUndo.item = null }, label = "撤销") { pr ->
                Txt("撤销", K.acc, 14.sp, Modifier.clip(RoundedCornerShape(50)).background(K.acc.copy(alpha = if (pr) .26f else .16f)).padding(horizontal = 14.dp, vertical = 7.dp), maxLines = 1)
            }
        }
    }
}

/* ---------- 小部件 ---------- */

/** ios_switch.dart：44×26，拇指 20，留边 3；关着时描一圈边。点按区 44×44。 */
@Composable
internal fun MkSwitch(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val x by animateDpAsState(if (on) 18.dp else 0.dp, tween(220, easing = MK.eoc), label = "mkswX")
    val track by animateColorAsState(if (on) K.acc else MK.offTrack, tween(220, easing = MK.eoc), label = "mkswT")
    val knob by animateColorAsState(if (on) MK.onKnob else MK.offKnob, tween(220, easing = MK.eoc), label = "mkswK")
    val edge by animateColorAsState(if (on) K.acc else MK.on(.156f), tween(220, easing = MK.eoc), label = "mkswE")
    val sc by animateFloatAsState(if (pressed) .98f else 1f, tween(100), label = "mkswS")
    Box(Modifier.size(44.dp).clickable(src, null, onClickLabel = label, role = Role.Switch) { onChange(!on) }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.graphicsLayer { scaleX = sc; scaleY = sc }.size(44.dp, 26.dp).clip(RoundedCornerShape(50)).background(track)
                .border(1.dp, edge, RoundedCornerShape(50)).padding(3.dp),
        ) { Box(Modifier.offset(x = x).size(20.dp).clip(CircleShape).background(knob)) }
    }
}

/** 一行左边能点的那半：图标 36 宽、标题 15sp。按下字和图标淡下去。 */
@Composable
private fun RowScope.MkLead(icon: Ic, label: String, minH: Int, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val a by animateFloatAsState(if (pressed) .45f else 1f, tween(220, easing = MK.eoc), label = "mklead")
    Row(
        Modifier.weight(1f).heightIn(min = minH.dp).clickable(src, null, onClickLabel = label, role = Role.Button) { onClick() }.graphicsLayer { alpha = a },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) { SvgIcon(icon, MK.on(.9f), 20.dp, stroke = 2f) }
        Spacer(Modifier.width(12.dp))
        Txt(label, MK.on(.9f), 15.sp, Modifier.weight(1f), maxLines = 1)
    }
}

@Composable
private fun MkSwitchRow(icon: Ic, label: String, tip: String, on: Boolean, onLabel: (() -> Unit)? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        MkLead(icon, label, 44) { if (onLabel != null) onLabel() else onChange(!on) }
        MkTip(tip)
        MkSwitch(on, label, onChange)
    }
}

@Composable
private fun MkNavRow(icon: Ic, label: String, tip: String?, detail: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        MkLead(icon, label, if (tip != null) 28 else 22, onClick)
        if (tip != null) MkTip(tip)
        Pressable(onClick, label = label) { pr ->
            Row(Modifier.graphicsLayer { alpha = if (pr) .45f else 1f }, verticalAlignment = Alignment.CenterVertically) {
                Txt(detail, MK.on(.6f), 13.sp, Modifier.padding(end = 6.dp), maxLines = 1)
                SvgIcon(KI.chev, MK.on, 16.dp, stroke = 2f)
            }
        }
    }
}

@Composable
internal fun MkDivider(start: Dp = 54.dp, end: Dp = 12.dp, h: Dp = 6.dp) {
    Box(Modifier.fillMaxWidth().height(h).padding(start = start, end = end), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(.6.dp).background(MK.line))
    }
}

/** AnimatedSize 180ms easeOutCubic：从中间展开；收起时里面的内容当帧就没了，只剩高度往回收。 */
@Composable
internal fun MkFold(open: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        open,
        enter = expandVertically(tween(180, easing = MK.eoc), Alignment.CenterVertically),
        exit = shrinkVertically(tween(180, easing = MK.eoc), Alignment.CenterVertically) + fadeOut(snap()),
    ) { Column { content() } }
}

@Composable
internal fun MkCard(radius: Int = 12, pad: Int = 6, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(radius.dp)).background(K.card).padding(vertical = pad.dp), content = content)
}

/** MemoryNavRow：标题 15、小字 12、右边一个淡箭头；按下整行提亮。 */
@Composable
internal fun MkSetRow(title: String, sub: String?, onClick: (() -> Unit)?, trailing: @Composable RowScope.() -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(if (pressed && onClick != null) MK.on(.07f) else Color.Transparent, tween(if (pressed) 70 else 200, easing = MK.eoc), label = "mkset")
    Row(
        Modifier.fillMaxWidth().background(bg).then(if (onClick != null) Modifier.clickable(src, null, onClickLabel = title, role = Role.Button) { onClick() } else Modifier)
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, MK.on(.9f), 15.sp, weight = FontWeight.Medium, maxLines = 1)
            if (!sub.isNullOrEmpty()) Txt(sub, MK.on(.62f), 12.sp, Modifier.padding(top = 3.dp), lineHeight = 15.sp)
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
internal fun MkSetNav(title: String, sub: String?, onClick: () -> Unit) =
    MkSetRow(title, sub, onClick) { SvgIcon(KI.chev, MK.on(.35f), 18.dp, stroke = 2f) }

@Composable
internal fun MkLabel(text: String, modifier: Modifier = Modifier) {
    Txt(text, MK.on(.8f), 13.sp, modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp), weight = FontWeight.Medium, maxLines = 1)
}

/** MemoryBadge：字 11，底是那个颜色的 14%，描边 28%。 */
@Composable
private fun MkBadge(text: String, color: Color, onClick: (() -> Unit)? = null) {
    val m = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = color.alpha * .14f))
        .border(1.dp, color.copy(alpha = color.alpha * .28f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 3.dp)
    if (onClick == null) Txt(text, color, 11.sp, m, weight = FontWeight.Medium, maxLines = 1)
    else Pressable(onClick, label = text) { pr -> Txt(text, color, 11.sp, Modifier.graphicsLayer { alpha = if (pr) .6f else 1f }.then(m), weight = FontWeight.Medium, maxLines = 1) }
}

@Composable
internal fun MkIconBtn(icon: Ic, color: Color, label: String, box: Int = 32, onClick: () -> Unit) {
    Pressable(onClick, Modifier.size(box.dp), label = label) { pr ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SvgIcon(icon, color.copy(alpha = if (pr) .55f else 1f), 18.dp, stroke = 2f) }
    }
}

@Composable
internal fun MkSpinner(color: Color) {
    val t = rememberInfiniteTransition(label = "mkspin")
    val r by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "mkspinR")
    Canvas(Modifier.size(14.dp).graphicsLayer { rotationZ = r }) { drawArc(color, 0f, 270f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round)) }
}

/** 标题右边的文字按钮（整理记忆、添加记忆）：按下缩到 .97、淡到 70%。 */
@Composable
private fun MkAction(icon: Ic, label: String, onClick: () -> Unit) {
    Pressable(onClick, label = label) { pr ->
        val s by animateFloatAsState(if (pr) .97f else 1f, tween(110, easing = MK.eoc), label = "mkact")
        Row(Modifier.graphicsLayer { scaleX = s; scaleY = s; alpha = if (pr) .7f else 1f }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SvgIcon(icon, K.acc, 16.dp, stroke = 2f)
            Spacer(Modifier.width(4.dp))
            Txt(label, K.acc, 14.sp, weight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** IosTileButton：圆角 12，图标 18；确认那颗用点缀色 20% 的底、55% 的边。 */
@Composable
internal fun MkTile(label: String, icon: Ic, tinted: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val fg = if (tinted) K.acc else MK.on(.9f)
    Pressable(onClick, modifier, enabled = enabled, label = label) { pr ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(if (tinted) K.acc.copy(alpha = if (pr) .27f else .2f) else if (pr) K.pill else MK.fill)
                .border(1.dp, if (tinted) K.acc.copy(alpha = .55f) else MK.on(.16f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            SvgIcon(icon, fg, 18.dp, stroke = 2f)
            Spacer(Modifier.width(8.dp))
            Txt(label, fg, 14.sp, weight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun MkActions(confirm: String, enabled: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MkTile("取消", MKI.x, false, true, Modifier.weight(1f), onCancel)
        MkTile(confirm, KI.check, true, enabled, Modifier.weight(1f), onConfirm)
    }
}

/** MemorySelectChip */
@Composable
internal fun MkChip(label: String, on: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) K.acc.copy(alpha = .22f) else MK.fill, tween(200, easing = MK.eoc), label = "mkchipB")
    val edge by animateColorAsState(if (on) K.acc.copy(alpha = .38f) else MK.on(.12f), tween(200, easing = MK.eoc), label = "mkchipE")
    val fg by animateColorAsState(if (on) K.acc else MK.on(.8f), tween(200, easing = MK.eoc), label = "mkchipF")
    Pressable(onClick, label = label) { pr ->
        Txt(
            label, fg, 12.5.sp,
            Modifier.graphicsLayer { val s = if (pr) .985f else 1f; scaleX = s; scaleY = s }.clip(RoundedCornerShape(50)).background(bg)
                .border(1.dp, edge, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 8.dp),
            weight = FontWeight.Medium, maxLines = 1,
        )
    }
}

/** IosFormTextField 的输入框：填充块圆角 10，字 15。 */
@Composable
internal fun MkField(v: TextFieldValue, on: (TextFieldValue) -> Unit, hint: String, lines: Int, number: Boolean, focus: FocusRequester, grow: Int = 0) {
    BasicTextField(
        value = v, onValueChange = on,
        modifier = Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(10.dp)).background(MK.fill).padding(horizontal = 12.dp, vertical = 10.dp),
        textStyle = TextStyle(color = MK.on(.92f), fontSize = 15.sp, lineHeight = 20.sp, fontFamily = Sans),
        cursorBrush = SolidColor(K.acc),
        // grow > 0：从 lines 行起，写多了往下长，到 grow 行为止（画像的值：1 到 4 行）
        singleLine = lines == 1 && grow == 0,
        minLines = lines,
        maxLines = if (grow > 0) grow else if (lines == 1) 1 else Int.MAX_VALUE,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        decorationBox = { inner -> Box { if (v.text.isEmpty()) Txt(hint, MK.on(.42f), 15.sp, lineHeight = 20.sp); inner() } },
    )
}

@Composable
internal fun MkSheetTitle(text: String) {
    Txt(text, MK.on, 16.sp, Modifier.fillMaxWidth().padding(bottom = 12.dp), weight = FontWeight.Medium, align = TextAlign.Center, maxLines = 1)
}

/* ---------- 弹层 ---------- */

/** 每次打开换一个 key：上一个还没收完又打开时，不沿用上一回 remember 住的内容（照 MemEdit）。 */
internal var mkSeq = 0

/** 选项单里的一行（_showMemoryChoiceSheet）：字 15；选中的打勾；最后一行「自定义」带支笔。 */
@Composable
private fun MkChoiceRow(label: String, selected: Boolean, icon: Ic?, color: Color = MK.on, onClick: () -> Unit) {
    Pressable(onClick, Modifier.fillMaxWidth(), label = label) { pr ->
        Row(Modifier.fillMaxWidth().graphicsLayer { alpha = if (pr) .45f else 1f }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(label, color, 15.sp, Modifier.weight(1f), maxLines = 1)
            if (icon != null) SvgIcon(icon, color, 18.dp, stroke = 2f) else if (selected) SvgIcon(KI.check, K.acc, 18.dp, stroke = 2f)
        }
    }
}

/** 带小字的选项（_MemoryOptionRow）：标题 15、小字 12.5；选中的打勾，多选的用勾选框。 */
@Composable
private fun MkOptionRow(label: String, sub: String?, selected: Boolean, check: Boolean? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(if (pressed) MK.on(.08f) else Color.Transparent, tween(if (pressed) 70 else 200, easing = MK.eoc), label = "mkopt")
    Row(
        Modifier.fillMaxWidth().background(bg).clickable(src, null, onClickLabel = label, role = Role.Button) { onClick() }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(label, MK.on(.9f), 15.sp, weight = FontWeight.Medium, maxLines = 1)
            if (!sub.isNullOrEmpty()) Txt(sub, MK.on(.6f), 12.5.sp, Modifier.padding(top = 2.dp), lineHeight = 16.sp)
        }
        if (check != null) { Spacer(Modifier.width(10.dp)); KCheck(check) }
        else if (selected) { Spacer(Modifier.width(10.dp)); SvgIcon(KI.check, K.acc, 18.dp, stroke = 2f) }
    }
}

private fun KSheetState.mkChoice(title: String, options: List<Pair<Int, String>>, selected: Int, onCustom: () -> Unit, onPick: (Int) -> Unit) = openK(handle = false) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 10.dp)) {
        Txt(title, MK.on(.62f), 13.sp, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), weight = FontWeight.Medium, maxLines = 1)
        options.forEach { (v, label) -> MkChoiceRow(label, v == selected, null) { close(); onPick(v) } }
        MkChoiceRow("自定义", false, MKI.pencil) { close(); onCustom() }
    }
}

private fun KSheetState.mkPicker(title: String, options: List<Triple<String, String, String?>>, selected: String, onPick: (String) -> Unit) = openK {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        MkSheetTitle(title)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(K.card).padding(vertical = 4.dp)) {
            options.forEachIndexed { i, o ->
                if (i > 0) MkDivider(12.dp, 12.dp)
                MkOptionRow(o.second, o.third, o.first == selected) { close(); onPick(o.first) }
            }
        }
    }
}

private fun KSheetState.mkConfirm(title: String, body: String, onOk: () -> Unit) = openK {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        MkSheetTitle(title)
        Txt(body, MK.on(.8f), 14.sp, Modifier.fillMaxWidth().padding(bottom = 16.dp), lineHeight = 20.sp, align = TextAlign.Center)
        MkActions("确定", true, { close() }) { close(); onOk() }
    }
}

private fun KSheetState.mkTypes(x: AsstExt) {
    val n = ++mkSeq
    openK { key(n) { MkTypesBody(x) { close() } } }
}

@Composable
private fun MkTypesBody(x: AsstExt, close: () -> Unit) {
    val cur = remember { mutableStateListOf<String>().apply { addAll(x.fullTypes) } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        MkSheetTitle("全量注入类型")
        Txt(MK.TIP_FULL, MK.on(.6f), 13.sp, Modifier.padding(bottom = 16.dp), lineHeight = 18.sp)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(K.card).padding(vertical = 4.dp)) {
            MemK.TYPES.forEachIndexed { i, t ->
                if (i > 0) MkDivider(14.dp, 14.dp, 1.dp)
                MkOptionRow(MK.typeZh(t), null, false, check = t in cur) { if (!cur.remove(t)) cur.add(t) }
            }
        }
        Spacer(Modifier.height(16.dp))
        MkActions("保存", true, { close() }) {
            x.fullTypes.clear()
            x.fullTypes.addAll(MemK.TYPES.filter { it in cur })
            AssistantExt.save()
            close()
        }
    }
}

/** 输入一段字或一个数（_MemoryTextInputForm）。开在全 App 共用的那层上，前一个选项单收下去的同时它升起来。 */
private fun mkText(title: String, label: String, hint: String, desc: String?, value: String, lines: Int, number: Boolean, allowEmpty: Boolean, onSave: (String) -> Unit) {
    val n = ++mkSeq
    AppSheet.openK { key(n) { MkTextBody(title, label, hint, desc, value, lines, number, allowEmpty, onSave) } }
}

@Composable
private fun MkTextBody(title: String, label: String, hint: String, desc: String?, value: String, lines: Int, number: Boolean, allowEmpty: Boolean, onSave: (String) -> Unit) {
    var v by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(120); runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        MkSheetTitle(title)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(K.card).padding(horizontal = 12.dp, vertical = 10.dp)) {
            if (label.isNotEmpty()) Txt(label, MK.on(.85f), 14.sp, Modifier.padding(bottom = 8.dp), maxLines = 1)
            MkField(v, { v = it }, hint, lines, number, focus)
        }
        if (desc != null) Txt(desc, MK.on(.62f), 12.sp, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), lineHeight = 16.sp)
        Spacer(Modifier.height(12.dp))
        MkActions("保存", allowEmpty || v.text.isNotBlank(), { AppSheet.close() }) {
            val t = v.text.trim()
            AppSheet.close()
            onSave(t)
        }
    }
}

/** 新建 / 编辑记忆（MemoryEntryEditForm）：正文、类型、范围。改了范围，保存前在原地再问一句。 */
private fun mkEditor(p: Persona, m: KMem?) {
    val n = ++mkSeq
    AppSheet.openK { key(n) { MkEditorBody(p, m) } }
}

@Composable
private fun MkEditorBody(p: Persona, m: KMem?) {
    val text0 = m?.content.orEmpty()
    var v by remember { mutableStateOf(TextFieldValue(text0, TextRange(text0.length))) }
    var type by remember { mutableStateOf(m?.type ?: "identity") }
    var scope by remember { mutableStateOf(m?.scope ?: if (AssistantExt.of(p).writeScope.let { it == "alwaysAssistant" || it == "toolDefaultAssistant" }) "assistant" else "global") }
    var asking by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(120); runCatching { focus.requestFocus() } }
    val commit = {
        val t = v.text.trim()
        if (m == null) MemK.create(scope, p.id, type, t, "manual")
        else {
            if (t != m.content) MemK.updateContent(m.id, t)
            if (type != m.type) MemK.updateType(m.id, type)
            if (scope != m.scope) MemK.updateScope(m.id, scope, p.id)
        }
        AppSheet.close()
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        MkSheetTitle(if (m == null) "新建记忆" else "编辑记忆")
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(K.card).padding(horizontal = 12.dp, vertical = 10.dp)) {
            MkField(v, { v = it }, "输入记忆内容", 4, false, focus)
        }
        Spacer(Modifier.height(16.dp))
        MkLabel("类型")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MemK.TYPES.forEach { t -> MkChip(MK.typeZh(t), type == t) { type = t; asking = false } } }
        Spacer(Modifier.height(16.dp))
        MkLabel("范围")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MkChip("全局", scope == "global") { scope = "global"; asking = false }
            MkChip("仅本助手", scope == "assistant") { scope = "assistant"; asking = false }
        }
        Spacer(Modifier.height(12.dp))
        if (asking) {
            Txt(
                if (scope == "global") "将这条记忆设为全局（所有助手可见）？" else "将这条记忆限制为仅本助手？", MK.on(.8f), 14.sp,
                Modifier.fillMaxWidth().padding(bottom = 12.dp), lineHeight = 20.sp, align = TextAlign.Center,
            )
            MkActions("确定", true, { asking = false }) { commit() }
        } else MkActions("保存", v.text.isNotBlank(), { AppSheet.close() }) {
            if (m != null && scope != m.scope) { asking = true } else { commit() }
            Unit
        }
    }
}

/* ---------- 记忆标签页（assistant_settings_edit_memory_tab.dart 的 _MemoryTab） ---------- */

private fun counts(base: List<Int>, cur: Int, unit: String): List<Pair<Int, String>> = (base + cur).distinct().sorted().map { it to "每 $it $unit" }

private fun mkAgo(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60_000
    return when { m < 1 -> "刚刚"; m < 60 -> "$m 分钟前"; m < 1440 -> "${m / 60} 小时前"; else -> "${m / 1440} 天前" }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MkEntry(p: Persona, m: KMem, sheet: KSheetState) {
    val del = { MemK.remove(m.id)?.let { (old, i) -> MkUndo.show("已删除") { MemK.putBack(old, i) } }; Unit }
    Column(
        Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.card)
            .combinedClickable(remember { MutableInteractionSource() }, null, onClick = {}, onLongClick = {
                sheet.openK(handle = false) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                        if (m.active) MkChoiceRow("归档", false, MKI.bookmark) { sheet.close(); MemK.archive(m.id) }
                        else MkChoiceRow("恢复", false, MKI.restore) { sheet.close(); MemK.restore(m.id) }
                        MkChoiceRow("删除", false, MKI.trash, MK.err) { sheet.close(); del() }
                    }
                }
            }).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MkBadge(MK.typeZh(m.type), MK.typeColor(m.type))
            Spacer(Modifier.width(6.dp))
            MkBadge(if (m.global) "全局" else "仅本助手", if (m.global) K.acc else MK.on(.65f)) {
                val toGlobal = !m.global
                sheet.mkConfirm("更改记忆范围？", if (toGlobal) "将这条记忆设为全局（所有助手可见）？" else "将这条记忆限制为仅本助手？") {
                    MemK.updateScope(m.id, if (toGlobal) "global" else "assistant", p.id)
                }
            }
            Spacer(Modifier.weight(1f))
            MkIconBtn(MKI.pencil, K.acc, "编辑") { mkEditor(p, m) }
            Spacer(Modifier.width(4.dp))
            MkIconBtn(MKI.trash, MK.err, "删除") { del() }
        }
        Spacer(Modifier.height(8.dp))
        Txt(m.content, MK.on, 14.sp, lineHeight = 19.sp, maxLines = 5)
        Spacer(Modifier.height(6.dp))
        Txt("更新于 ${MemK.day(m.updated)} · ${MK.sourceZh(m.source)}", MK.on(.55f), 11.5.sp, maxLines = 1)
    }
}

@Composable
private fun MkSummary(c: Conv, store: ConvStore) {
    Column(Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.card).padding(12.dp)) {
        Txt(c.title, MK.on(.6f), 12.sp, maxLines = 1)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(c.gist, MK.on, 14.sp, Modifier.weight(1f), lineHeight = 19.sp, maxLines = 3)
            val clear = { val old = c.gist; store.setGist(c.id, ""); MkUndo.show("已清除") { store.setGist(c.id, old) } }
            MkIconBtn(MKI.pencil, K.acc, "编辑", 30) {
                mkText("编辑摘要", "编辑摘要", "输入摘要内容", null, c.gist, 3, false, true) { t -> if (t.isEmpty()) clear() else store.setGist(c.id, t) }
            }
            MkIconBtn(MKI.trash, MK.err, "清除", 30) { clear() }
        }
    }
}

@Composable
internal fun MemKPage(p: Persona, x: AsstExt, nav: MineNav, sheet: KSheetState) {
    val save = { AssistantExt.save() }
    MkCard {
        MkSwitchRow(MKI.bookHeart, "使用长期记忆", "把已保存的记忆注入对话，并允许此助手写入新记忆", p.noteOn) { p.noteOn = it; Memory.save() }
        MkFold(p.noteOn) {
            MkDivider()
            val full = x.fullTypes.toList()
            MkNavRow(MKI.listChecks, "全量注入类型", MK.TIP_FULL, if (full.isEmpty()) "未选择" else if (full.size == 1) MK.typeZh(full[0]) else "已选 ${full.size} 类") { sheet.mkTypes(x) }
            MkDivider()
            MkSwitchRow(MKI.sparkles, "自动整理记忆", "对话后自动运行记忆管线", x.autoOrganize) { x.autoOrganize = it; save() }
            MkFold(x.autoOrganize) {
                MkDivider()
                MkNavRow(MKI.fileClock, "整理频率", "每累积 N 轮助手回复触发一次自动整理", "每 ${x.organizeEvery} 轮") {
                    sheet.mkChoice("整理频率", counts(listOf(1, 3, 5, 10), x.organizeEvery, "轮"), x.organizeEvery, onCustom = {
                        mkText("自定义整理频率", "轮数", "1–20", "请输入 1 到 20 之间的整数。", x.organizeEvery.toString(), 1, true, false) { t ->
                            val n = t.toIntOrNull()
                            if (n != null && n in 1..20) { x.organizeEvery = n; save() }
                        }
                    }) { x.organizeEvery = it; save() }
                }
                MkDivider()
                MkNavRow(MKI.layers, "去重方式", "候选记忆如何与已有条目比对", if (x.smartMode == "perItem") "逐条" else "合并") {
                    sheet.mkPicker("去重方式", MK.DEDUPE, x.smartMode) { x.smartMode = it; save() }
                }
            }
            MkDivider()
            MkNavRow(MKI.earth, "记忆写入范围", "新记忆默认写入的位置", MK.SCOPES.firstOrNull { it.first == x.writeScope }?.second ?: "一律全局") {
                sheet.mkPicker("记忆写入范围", MK.SCOPES, x.writeScope) { x.writeScope = it; save() }
            }
        }
        MkDivider()
        MkSwitchRow(KI.recall, "允许回忆过去对话", "启用跨会话的对话搜索", p.memOn) {
            p.memOn = it
            Memory.save()
            if (!it && x.genSummary) { x.genSummary = false; save() }
        }
        MkFold(p.memOn) {
            MkDivider()
            MkSwitchRow(MKI.fileText, "生成会话摘要", "摘要仅供对话搜索使用", x.genSummary) { x.genSummary = it; save() }
            MkFold(x.genSummary) {
                MkDivider()
                MkNavRow(MKI.fileClock, "摘要更新频率", null, "每 ${x.sumEvery} 条") {
                    sheet.mkChoice("摘要更新频率", counts(listOf(1, 3, 5, 10, 20, 50), x.sumEvery, "条"), x.sumEvery, onCustom = {
                        mkText("自定义摘要频率", "新消息条数", "请输入大于 0 的整数", null, x.sumEvery.toString(), 1, true, false) { t ->
                            val n = t.toIntOrNull()
                            if (n != null && n > 0) { x.sumEvery = n; save() }
                        }
                    }) { x.sumEvery = it; save() }
                }
            }
        }
        // 原版没有的一行：Amor 的前情。点名字进它的页面，开关就地拨
        MkDivider()
        MkSwitchRow(KI.fold, "前情", "聊长了把前面按话题整理成几段，原话都留着", p.foldOn, onLabel = { nav.screen = "fold" }) { p.foldOn = it; Memory.save() }
    }
    MkCard(pad = 0) { MkSetNav("记忆", "记忆模式、模型与提示词") { nav.screen = "memset" } }

    val chat = Chats.current
    val conv = chat?.let { c -> c.history.get(c.convId) }?.takeIf { it.who == p.id }
    var orgAt by remember { mutableStateOf(Offset.Zero) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt("本助手可见的记忆", MK.on, 15.sp, Modifier.weight(1f), weight = FontWeight.Medium, maxLines = 1)
        if (conv != null && !MemK.busy) MkAction(MKI.sparkles, "整理记忆") { MemK.organizeNow(p, conv.id, conv.msgs) }
        else Pressable({ if (!MemK.busy) MkTips.show("需要在与该助手的对话中使用", orgAt) }, Modifier.onGloballyPositioned { orgAt = it.boundsInRoot().center }, label = "整理记忆") { _ ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (MemK.busy) MkSpinner(MK.on(.35f)) else SvgIcon(MKI.sparkles, MK.on(.35f), 16.dp, stroke = 2f)
                Spacer(Modifier.width(4.dp))
                Txt("整理记忆", MK.on(.35f), 14.sp, weight = FontWeight.Medium, maxLines = 1)
            }
        }
        Spacer(Modifier.width(10.dp))
        MkAction(KI.plus, "添加记忆") { mkEditor(p, null) }
    }
    Txt(if (MemK.lastAt == 0L) "尚未整理" else "上次整理：${mkAgo(MemK.lastAt)} · ${MemK.lastNote}", MK.on(.55f), 12.sp, Modifier.padding(bottom = 8.dp))
    if (MemK.diag.isNotEmpty()) DiagBox(MemK.diag)

    val vis = MemK.visible(p.id)
    val arc = MemK.archivedFor(p.id)
    if (!p.noteOn) Txt("该助手未启用长期记忆", MK.on(.6f), 12.sp, Modifier.padding(vertical = 8.dp))
    else if (vis.isEmpty() && arc.isEmpty()) Txt("还没有记忆", MK.on(.6f), 12.sp, Modifier.padding(vertical = 8.dp))
    Column(Modifier.fillMaxWidth().animateContentSize(tween(180, easing = MK.eoc))) {
        vis.forEach { m -> key(m.id) { MkEntry(p, m, sheet) } }
        if (arc.isNotEmpty()) {
            Txt("已归档", MK.on, 15.sp, Modifier.padding(top = 16.dp, bottom = 4.dp), weight = FontWeight.Medium, maxLines = 1)
            arc.forEach { m -> key(m.id) { MkEntry(p, m, sheet) } }
        }
    }

    val store = chat?.history
    if (p.memOn && x.genSummary && store != null) {
        Txt("管理摘要", MK.on, 15.sp, Modifier.padding(top = 24.dp, bottom = 4.dp), weight = FontWeight.Medium, maxLines = 1)
        val list = store.all.filter { it.who == p.id && it.gist.isNotBlank() }
        if (list.isEmpty()) Txt("暂无摘要", MK.on(.6f), 12.sp, Modifier.padding(vertical = 8.dp))
        Column(Modifier.fillMaxWidth().animateContentSize(tween(180, easing = MK.eoc))) { list.forEach { c -> key(c.id) { MkSummary(c, store) } } }
    }
    Spacer(Modifier.height(32.dp))
}

/* ---------- 「记忆」设置页（memory_settings_page.dart）：先放已经接上的几项 ---------- */

@Composable
internal fun ColumnScope.MemSetScreen(store: AssistantStore, compact: Boolean, nav: MineNav) {
    Title("记忆", compact, onBack = { nav.back() })
    val sheet = remember { KSheetState() }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            MkLabel("记忆模式")
            MkCard(pad = 0) {
                MkSetRow("使用旧版记忆", "全局设置，影响所有助手", { MemK.legacy = !MemK.legacy; MemK.save() }) { MkSwitch(MemK.legacy, "使用旧版记忆") { MemK.legacy = it; MemK.save() } }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MkLabel("记忆模型", Modifier.weight(1f).padding(top = 6.dp))
                MkTip("开启「自动整理记忆」后，后台会频繁调用此模型，建议选择便宜且速度快的模型。")
            }
            MkCard(pad = 0) {
                MkSetNav("处理模型", MemModel.label(store)) {
                    sheet.openBare {
                        var more by remember { mutableStateOf(false) }
                        var find by remember { mutableStateOf("") }
                        var view by remember { mutableStateOf(MemModel.pid.takeIf { id -> PROVIDERS.any { it.id == id } } ?: store.activeProvider) }
                        ModelPages(
                            store, more, view, find,
                            onFind = { find = it }, onMore = { more = it }, onView = { view = it },
                            onPick = { pid, m -> MemModel.use(pid, m); sheet.close() },
                            onSetup = { id -> sheet.close(); nav.screen = if (id != null) "provider/$id" else "providers" },
                            modifier = Modifier.weight(1f, fill = false),
                            sel = if (MemModel.pid.isEmpty()) null else "${MemModel.pid}|${MemModel.model}",
                        )
                    }
                }
                MkDivider(12.dp, 12.dp)
                MkSetRow("启用思考", "在模型支持时允许记忆模型使用推理", { MemModel.think = !MemModel.think; MemModel.save() }) {
                    MkSwitch(MemModel.think, "启用思考") { MemModel.think = it; MemModel.save() }
                }
            }
            Spacer(Modifier.height(8.dp))
            MkLabel("记忆注入")
            MkCard(pad = 0) {
                val pick = {
                    val opts = (listOf(5, 10, 20, 30) + MemK.maxItems).distinct().sorted().map { Triple(it.toString(), it.toString(), null as String?) } + Triple("custom", "自定义", null as String?)
                    sheet.mkPicker("每类注入条数", opts, MemK.maxItems.toString()) { v ->
                        if (v != "custom") { MemK.maxItems = v.toInt(); MemK.save() }
                        else mkText("自定义注入条数", "条数", "1–100", "请输入 1 到 100 之间的整数。", MemK.maxItems.toString(), 1, true, false) { t ->
                            val n = t.toIntOrNull()
                            if (n != null && n in 1..100) { MemK.maxItems = n; MemK.save() }
                        }
                    }
                }
                MkSetRow("每类注入条数", null, pick) {
                    MkTip(MK.TIP_MAX)
                    Txt(MemK.maxItems.toString(), MK.on(.6f), 15.sp, Modifier.padding(start = 8.dp, end = 6.dp), maxLines = 1)
                    SvgIcon(KI.chev, MK.on(.35f), 18.dp, stroke = 2f)
                }
            }
            Spacer(Modifier.height(8.dp))
            MkLabel("提示词语言")
            MkCard(pad = 4) {
                MK.LANGS.forEachIndexed { i, o ->
                    if (i > 0) MkDivider(12.dp, 12.dp)
                    MkOptionRow(o.second, o.third, MemK.lang == o.first) { MemK.lang = o.first; MemK.save() }
                }
            }
            Spacer(Modifier.height(8.dp))
            MkLabel("全部记忆")
            MkCard(pad = 0) {
                MkSetNav("用户画像", "供模型使用的结构化身份字段") { nav.screen = "memprofile" }
                MkDivider(12.dp, 12.dp)
                MkSetNav("旧版记忆（只读）", "来自旧版本的记忆") { nav.screen = "memlegacy" }
            }
        }
        KSheetHost(sheet)
        MkTipLayer()
    }
}
