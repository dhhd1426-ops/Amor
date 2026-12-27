package com.fuguang.lueying

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * 新版外壳（原型 LnXTF6Swqfzztfc7AKrE5m，条目在 docs/界面.md「新版外壳」）：
 * 顶栏（左边圆形菜单键、中间标题、右边一颗胶囊）→ 上圆角 28dp 的内容卡 → 底部四格标签栏（对话 / 项目 / 沙箱 / 作品）。
 * 对话页的内容还在 Chat.kt 里；另外三页盖在卡上（ShellPages），各自的内容分别在 ProjectsUi.kt、SbxUi.kt、WorksShelf.kt。
 * 标签栏：点一下切换；按住横着滑，圆块跟着手指走，松手落在哪格去哪页。数值照原型的 iconPop / pillIn / pillOut / scFrame。
 */
object Shell {
    const val CHAT = "chat"
    const val PROJ = "proj"
    const val SBX = "sbx"
    const val WORK = "work"
    val order = listOf(CHAT, PROJ, SBX, WORK)
    fun title(t: String) = when (t) { PROJ -> "项目"; SBX -> "沙箱"; WORK -> "作品"; else -> "对话" }

    var tab by mutableStateOf(CHAT)
    /** 手指正按着的那一页：按下就先搭好（看不见），松手切换时不和导航的水抢那一帧。 */
    var warm by mutableStateOf("")
    /** 顶栏的搜索开着：内容卡换成搜到的对话和项目，标签栏让开。 */
    var search by mutableStateOf(false)
    var query by mutableStateOf("")
    /** 现在看得见的是不是对话页。 */
    val chatShown get() = tab == CHAT && !search
    /** 内容卡沉在底下、背景整张露着：磨砂和渐变主题，对话页还没说话。 */
    fun cardDown(hello: Boolean) = (Skin.frost || Skin.grad) && hello && chatShown
    /** 项目页右上角的排序菜单（ShellSortMenu）。 */
    var sortOpen by mutableStateOf(false)
    var sortShutAt = 0L
    /** 别处（「我的」左上角的菜单键）要开侧栏：加一，ChatPage 跟着它开。 */
    var menuTick by mutableIntStateOf(0)
    /** 标签栏正被按住横滑：输入框、「新建项目」淡到 12%。 */
    var scrub by mutableStateOf(false)
    /** Code 页的分段开关拨到了地球那格：看的是内置浏览器（SbxWeb.kt）。 */
    var web by mutableStateOf(false)
    /** Code 页左边那一页看的是哪个：0 任务、1 文件、2 终端（SbxCode.kt）；sbxEnv = 换成环境页（安装、重置、诊断），顶栏右边那颗叠层钮开关。 */
    var sbxView by mutableIntStateOf(0)
    var sbxEnv by mutableStateOf(false)

    val BarH = 64.dp
    /** 项目 / 沙箱 / 作品：顶栏下面多一行大标题，卡往下让 44dp。 */
    val TitleH = 44.dp
    val TabsH = 72.dp
    /** 宽屏（Fold 展开、平板，原型 7hF24DDdD8Mze5Q5kD2mYn 的 E）：标签栏换成左边一列（ShellRail），内容卡四角都圆、右边和底下留边。ChatPage 按屏宽写它。 */
    var wide by mutableStateOf(false)
    /** 侧栏拉开时身后压暗了多少（ChatPage 写）：左边一列那颗玻璃齿轮跟着暗。 */
    var sideDim: () -> Float = { 0f }
    val RailW = 76.dp
    val CardGap = 12.dp
}

/**
 * 侧栏用「方块」「内折」拉开时两面共用的缩放（Chat.kt 的两处 graphicsLayer）：q 是拉开了多少，f 是悬浮的程度（只有内折有）。
 * 内折：中间那条棱往里退（转到一半最深），拉到底两张卡片各缩 7%、再退一点，四周露出底。
 */
internal fun sideScale(fold: Boolean, q: Float, f: Float): Float =
    if (!fold) 1f else (1f - .07f * f) * 1100f / (1100f + 150f * kotlin.math.sin(Math.PI.toFloat() * q) + 40f * f)

/** 比卡亮一档的块（原型 --block）、再亮一档（--up）。 */
internal val ShellBlock: Color get() = Skin.tint(.5f)
internal val ShellUp: Color get() = veil(if (Skin.light) .1f else .06f).compositeOver(Skin.tint(.5f))
/** 导航选中的底。渐变主题不用白的，和白色主题同一块灰（用户：「渐变色统一按照这个灰色来」），实色，不被底下的渐变染色；别的主题就是 [ShellBlock]。 */
private val ShellNav: Color get() = if (Skin.grad) Color(0xFFECEAE5) else ShellBlock

/**
 * 导航的水在途中的颜色，停下都回到 [ShellNav]。渐变、暗黑的色块本来就清楚，全程不变色；白色主题同色加深一点点。
 * 磨砂看导航边上的壁纸（[dim]，[NavShade] 量的）：暗的地方原色看不见，透亮；亮的地方还是原色，只加实。
 */
private fun shellWet(dim: Boolean): Color = when {
    Skin.frost -> if (dim) veil(.16f) else Skin.tint(.8f)
    Skin.id == Skin.LIGHT -> Color(0xFFE5E2DA)
    else -> ShellNav
}

/** 量导航边上的壁纸亮不亮：手指按下时从窗口上截一小条没有图标的边，动图、视频壁纸也量得到。量不到就保持上一次的。 */
private class NavShade {
    var dim by mutableStateOf(true)
        private set
    /** 要量的那一小条，窗口像素。 */
    var strip = android.graphics.Rect()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun look(ctx: android.content.Context) {
        if (!Skin.frost || strip.isEmpty) return
        val win = ctx.activity()?.window ?: return
        val bmp = android.graphics.Bitmap.createBitmap(4, 16, android.graphics.Bitmap.Config.ARGB_8888)
        runCatching {
            android.view.PixelCopy.request(win, strip, bmp, { code ->
                if (code == android.view.PixelCopy.SUCCESS) {
                    var sum = 0f
                    for (x in 0 until 4) for (y in 0 until 16) {
                        val c = bmp.getPixel(x, y)
                        sum += .2126f * (c shr 16 and 255) + .7152f * (c shr 8 and 255) + .0722f * (c and 255)
                    }
                    dim = sum / 64f < 44f
                }
                bmp.recycle()
            }, main)
        }
    }
}
private val TabOff: Color get() = if (Skin.frost || Skin.grad) Page.muted else if (Skin.light) Color(0xFF8A8982) else Color(0xFF848484)

internal val ShellMenuIc = Ic("M6 9.5h12M6 14.5h7")
private val BackIc = Ic("M19 12H5M11 6l-6 6 6 6")
private val LayersIc = Ic("M12 4.5l8 4.2-8 4.2-8-4.2zM4 13.2l8 4.2 8-4.2")
internal val FilterIc = Ic("M5 7h14M7.5 12h9M10 17h4")
private val CheckIc = Ic("M5 12.5l4.5 4.5L19 7.5")
private val ClockIc = Ic("M12 7.5V12l3 2", circles = listOf(floatArrayOf(12f, 12f, 8.5f)))
private val CardShape get() = if (Shell.wide) RoundedCornerShape(28.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/** 宽屏时内容卡右边、底下留的边（底下含系统导航条）；手机上不留。 */
@Composable
private fun Modifier.cardInset(): Modifier =
    if (!Shell.wide) this else padding(end = Shell.CardGap, bottom = Shell.CardGap + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
private val TopSides get() = WindowInsetsSides.Top + WindowInsetsSides.Horizontal

/* ---------- 内容卡、大标题 ---------- */

/**
 * 垫在最底下：内容卡，和另外三页的大标题。
 * 透明磨砂、渐变主题，对话页还没说话（[hello]）：卡沉在屏幕底下，背景画面整张露着；发出第一条它从底下升上来，
 * 过头一点再落定（k260、阻尼比 .806），新对话时沉回去（k520、不回弹）。原型 EeMHNaKpPbChs9As4Np5jW。
 */
@Composable
internal fun ShellCard(hello: Boolean) {
    val up = !Shell.cardDown(hello)
    val still = Toy.still()
    val rise = remember { Animatable(if (up) 1f else 0f) }
    LaunchedEffect(up) {
        val to = if (up) 1f else 0f
        if (still) rise.snapTo(to)
        else rise.animateTo(to, if (up) spring(dampingRatio = .806f, stiffness = 260f) else spring(dampingRatio = 1f, stiffness = 520f))
    }
    // Code 页没有大标题：标题写在顶栏里，内容卡不往下让
    val chat = Shell.tab == Shell.CHAT || Shell.tab == Shell.SBX || Shell.search
    val titled by animateFloatAsState(if (chat) 0f else 1f, tween(300, easing = Curves.standard), label = "shellTitled")
    val ta by animateFloatAsState(if (chat) 0f else 1f, tween(180, easing = Curves.standard), label = "shellTitleA")
    val ty by animateFloatAsState(if (chat) 0f else 1f, tween(240, easing = Curves.standard), label = "shellTitleY")
    var last by remember { mutableStateOf(Shell.PROJ) }
    if (Shell.tab != Shell.CHAT && Shell.tab != Shell.SBX) last = Shell.tab
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(TopSides)).cardInset()) {
        // 宽屏的卡底下也是圆角：让位给大标题时只把顶边往下收，不整张往下挪
        Box(
            Modifier.fillMaxSize().padding(top = Shell.BarH)
                .then(if (Shell.wide) Modifier.padding(top = Shell.TitleH * titled) else Modifier.graphicsLayer { translationY = titled * Shell.TitleH.toPx() })
                .graphicsLayer { translationY = (1f - rise.value) * (size.height + 64.dp.toPx()) }
                // 窄屏的卡贴着屏幕底：往下多画 48dp，升过头那一下底边不露缝
                .then(
                    if (Shell.wide) Modifier.background(Skin.card, CardShape)
                    else Modifier.drawBehind { drawOutline(CardShape.createOutline(Size(size.width, size.height + 48.dp.toPx()), layoutDirection, this), Skin.card) },
                ),
        )
        if (ta > 0f) Txt(
            Shell.title(last), Page.ink, 26.sp,
            Modifier.padding(start = 18.dp, top = Shell.BarH + 2.dp).graphicsLayer { alpha = ta; translationY = -(1f - ty) * 6.dp.toPx() },
            spacing = ls(.5f, 26f), weight = FontWeight.Bold, maxLines = 1,
        )
    }
}

/* ---------- 顶栏 ---------- */

/**
 * 左：圆形菜单键（开侧栏；搜索时变成返回箭头）。中：对话标题，项目里的对话写「项目 / 标题」，点项目名回到这个项目。
 * 右：一颗胶囊，按页出现搜索 / 新对话 / ⋮ / 排序（新对话和 ⋮ 是 NewChat.kt、ConvMenu.kt 现成的两颗）。
 * 点搜索：胶囊原地展开成一条输入框，内容卡换成搜到的对话和项目（ShellSearchPage）。
 */
@Composable
internal fun ShellBar(empty: Boolean, busy: Boolean, conv: Conv?, project: String?, menuEnabled: Boolean, onMenu: () -> Unit, onNew: () -> Unit) {
    val chat = Shell.tab == Shell.CHAT
    val searching = Shell.search
    val talking = chat && !empty
    // 宽屏：搜索、新对话在左边一列，胶囊里只剩 ⋮ 和排序；一颗都没有时整颗胶囊不画
    val wide = Shell.wide
    val duoEmpty = wide && !talking && Shell.tab != Shell.PROJ && Shell.tab != Shell.SBX
    val density = LocalDensity.current
    var duoW by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxWidth().height(Shell.BarH).padding(horizontal = 14.dp)) {
        val full = maxWidth
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            PressSurface({ if (searching) { Shell.search = false } else onMenu() }, Modifier.size(44.dp), shape = CircleShape, fill = ShellBlock, pressedFill = ShellUp, enabled = menuEnabled, label = if (searching) "返回" else "对话和助理") {
                val r by animateFloatAsState(if (searching) 1f else 0f, tween(240, easing = Curves.standard), label = "shellMenuIc")
                SvgIcon(ShellMenuIc, Page.ink, 22.dp, stroke = 1.6f, modifier = Modifier.align(Alignment.Center).graphicsLayer { alpha = 1f - r; rotationZ = 60f * r })
                SvgIcon(BackIc, Page.ink, 22.dp, stroke = 1.6f, modifier = Modifier.align(Alignment.Center).graphicsLayer { alpha = r; rotationZ = -60f * (1f - r) })
            }
            Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                BarTitle(chat && !searching, if (empty) null else conv, Projects.get(project))
                val codeA by animateFloatAsState(if (Shell.tab == Shell.SBX && !searching) 1f else 0f, tween(180, easing = Curves.standard), label = "shellCodeTitle")
                if (codeA > 0f) Txt("Code", Page.ink, 20.sp, Modifier.graphicsLayer { alpha = codeA; translationY = (1f - codeA) * 4.dp.toPx() }, spacing = ls(.3f, 20f), weight = FontWeight.Bold, maxLines = 1)
            }
            val duoA by animateFloatAsState(if (searching || duoEmpty) 0f else 1f, tween(120, easing = Curves.standard), label = "shellDuo")
            // 胶囊里只剩 ⋮（宽屏对话页）时，菜单开着整颗胶囊跟 ⋮ 一起从圆变成圆角方（MoreButton）
            val moreAlone = wide && talking
            val moreOpen = moreAlone && ConvMenu.conv != null && !ConvMenu.side
            val duoSquare by animateFloatAsState(if (moreOpen) 1f else 0f, if (moreOpen) tween(180, easing = Curves.decel) else tween(200, easing = Curves.standard), label = "shellDuoSquare")
            Row(
                Modifier.onSizeChanged { duoW = it.width }.graphicsLayer { alpha = duoA }
                    .height(44.dp).background(ShellBlock, RoundedCornerShape((22f - 9f * duoSquare).dp)).padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DuoSlot(!talking && !wide) {
                    Pressable({ Shell.search = true }, Modifier.requiredSize(40.dp), label = "搜索") { p ->
                        SvgIcon(SideIcons.search, Page.ink.copy(alpha = if (p) .6f else 1f), 22.dp, stroke = 1.6f)
                    }
                }
                DuoSlot(talking && !wide) { Box(Modifier.requiredSize(40.dp), contentAlignment = Alignment.Center) { NewChatButton(empty, busy, true, onNew, hole = ShellBlock) } }
                MoreButton(if (talking) conv else null, true, alone = moreAlone)
                DuoSlot(Shell.tab == Shell.SBX) {
                    Pressable({ Shell.web = false; Shell.sbxEnv = !Shell.sbxEnv }, Modifier.requiredSize(40.dp), label = "沙箱环境") { p ->
                        SvgIcon(LayersIc, (if (Shell.sbxEnv) Skin.accent else Page.ink).copy(alpha = if (p) .6f else 1f), 22.dp, stroke = 1.6f)
                    }
                }
                DuoSlot(Shell.tab == Shell.PROJ) {
                    Pressable({ if (!Shell.sortOpen && System.currentTimeMillis() - Shell.sortShutAt > 300) Shell.sortOpen = true }, Modifier.requiredSize(40.dp), label = "排序") { p ->
                        SvgIcon(FilterIc, Page.ink.copy(alpha = if (p) .6f else 1f), 22.dp, stroke = 1.6f)
                    }
                }
            }
        }
        // 搜索框：从胶囊原来的宽度长到顶栏剩下的整条（360ms decel），不从 0 开始
        val rest = with(density) { duoW.toDp() }
        val fw by animateDpAsState(if (searching) full - 54.dp else rest, tween(360, easing = Curves.decel), label = "shellField")
        val fa by animateFloatAsState(if (searching) 1f else 0f, tween(120, easing = Curves.standard), label = "shellFieldA")
        val focus = remember { FocusRequester() }
        val focusOwner = LocalFocusManager.current
        val softKeys = LocalSoftwareKeyboardController.current
        var was by remember { mutableStateOf(false) }
        // 只在「开着 → 关上」那一下清焦点、收键盘、清掉搜的字（首次组合不碰焦点）
        LaunchedEffect(searching) {
            if (searching) was = true
            else if (was) { was = false; Shell.query = ""; focusOwner.clearFocus(); softKeys?.hide() }
        }
        if (fa > 0f) Row(
            Modifier.align(Alignment.CenterEnd).width(fw).height(44.dp).graphicsLayer { alpha = fa }
                .background(ShellBlock, RoundedCornerShape(50)).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            SvgIcon(SideIcons.search, Page.muted, 20.dp, stroke = 1.6f)
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                Shell.query, { Shell.query = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                textStyle = TextStyle(fontFamily = Sans, color = Page.ink, fontSize = 16.sp), cursorBrush = SolidColor(Skin.accent),
                decorationBox = { inner -> Box { if (Shell.query.isEmpty()) Txt("搜索对话和项目", Page.muted, 16.sp, maxLines = 1); inner() } },
            )
        }
    }
}

/** 胶囊里的一格：出现时宽度从 0 长到 40dp，淡入。 */
@Composable
private fun DuoSlot(show: Boolean, content: @Composable () -> Unit) {
    val k by animateFloatAsState(if (show) 1f else 0f, tween(240, easing = Curves.standard), label = "shellSlot")
    if (k <= .01f) return
    Box(Modifier.width(40.dp * k).height(40.dp).graphicsLayer { alpha = k }, contentAlignment = Alignment.Center) { content() }
}

/** 44dp 的圆钮（顶栏、侧栏底下、搜索条两头）。 */
@Composable
internal fun ShellRound(icon: Ic, label: String, modifier: Modifier = Modifier, ink: Color = Page.ink, lit: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    PressSurface(onClick, modifier.size(44.dp), shape = CircleShape, fill = if (lit) ShellUp else ShellBlock, pressedFill = ShellUp, enabled = enabled, label = label) {
        SvgIcon(icon, ink, 22.dp, stroke = 1.6f, modifier = Modifier.align(Alignment.Center))
    }
}

@Composable
private fun BarTitle(chat: Boolean, conv: Conv?, pj: Project?) {
    val show = chat && (conv != null || pj != null)
    val a by animateFloatAsState(if (show) 1f else 0f, tween(180, easing = Curves.standard), label = "shellBarTitle")
    if (a <= 0f) return
    Row(Modifier.graphicsLayer { alpha = a; translationY = (1f - a) * 4.dp.toPx() }, verticalAlignment = Alignment.CenterVertically) {
        if (pj != null) {
            Pressable({ Projects.showing = pj.id; Projects.open = true }, Modifier.weight(1f, fill = false), label = pj.name) { pr ->
                Row(
                    Modifier.height(36.dp).background(veil(if (pr) .1f else 0f), RoundedCornerShape(50)).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SvgIcon(ProjIcons.proj, Page.muted, 17.dp, stroke = 1.5f)
                    Spacer(Modifier.width(6.dp))
                    Txt(pj.name, Page.muted, 15.sp, maxLines = 1)
                }
            }
            if (conv != null) Txt("/", Page.muted.copy(alpha = .5f), 15.5.sp, Modifier.padding(horizontal = 6.dp), maxLines = 1)
        }
        if (conv != null) Txt(conv.title, Page.ink, 15.5.sp, Modifier.weight(1f, fill = false), weight = FontWeight.SemiBold, maxLines = 1)
    }
}

/* ---------- 另外三页 ---------- */

/** 项目、沙箱、作品：盖在内容卡上。换页：旧的 120ms 淡出，新的晚 40ms 从下面 8dp 浮上来。 */
@Composable
internal fun ShellPages(compact: Boolean, history: ConvStore, onWork: (String) -> Unit, onBoard: () -> Unit) {
    Shell.order.drop(1).forEach { t ->
        key(t) {
            ShellPage(t) {
                when (t) {
                    Shell.PROJ -> ProjectsTab(history)
                    Shell.SBX -> SbxWebPager(compact)
                    else -> WorksTab(onWork, onBoard)
                }
            }
        }
    }
}

@Composable
private fun ShellPage(t: String, content: @Composable () -> Unit) {
    val on = Shell.tab == t && !Shell.search
    val a by animateFloatAsState(if (on) 1f else 0f, if (on) tween(200, 40, Curves.standard) else tween(120, easing = Curves.accel), label = "shellPageA")
    val y by animateFloatAsState(if (on) 0f else 1f, if (on) tween(260, 40, Curves.standard) else tween(120, easing = Curves.accel), label = "shellPageY")
    if (a <= 0f && !on && Shell.warm != t) return
    // 从顶栏下面起整块接住触摸：底下的对话页看不见了，也不能被点到、滚到
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(TopSides)).cardInset().padding(top = Shell.BarH)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Box(Modifier.fillMaxSize().padding(top = if (t == Shell.SBX) 0.dp else Shell.TitleH).graphicsLayer { alpha = a; translationY = y * 8.dp.toPx() }.clip(CardShape)) { content() }
    }
}

/** 标签栏在最底下占的高度（含系统导航条）：各页的滚动内容垫出这么多再加自己的余量。 */
@Composable
internal fun shellBottom() = if (Shell.wide) 0.dp else Shell.TabsH + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/** 三页里会滚动的那一块：顶上 22dp 淡入，底下在标签栏上方淡掉，不被一刀切（docs/界面.md）。 */
@Composable
internal fun Modifier.shellFade(): Modifier {
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 宽屏没有底下的标签栏，页面本身已经收在内容卡里：只淡掉卡底最后一小段
    val wide = Shell.wide
    return this.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val h = size.height
        val top = 22.dp.toPx()
        val b0 = h - (if (wide) 28.dp else 112.dp + nav).toPx()
        val b1 = h - (if (wide) 0.dp else 64.dp + nav).toPx()
        if (b0 > top) drawRect(
            Brush.verticalGradient(0f to Color.Transparent, top / h to Color.Black, b0 / h to Color.Black, b1 / h to Color.Transparent, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn,
        )
    }
}

/* ---------- 顶栏搜索的结果 ---------- */

/** 一条搜到的对话或项目：图标、标题，右边可带一小段灰字（顶栏搜索、侧栏搜索共用）。 */
@Composable
internal fun SideHit(icon: Ic, title: String, tail: String = "", live: Boolean = false, onClick: () -> Unit) {
    Pressable(onClick, Modifier.fillMaxWidth(), label = title) { p ->
        Row(
            Modifier.fillMaxWidth().background(veil(if (p) .07f else 0f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SvgIcon(icon, SideConvIco, 18.dp, stroke = 1.4f)
            Spacer(Modifier.width(12.dp))
            Txt(title, SideInk, 15.sp, Modifier.weight(1f), maxLines = 1)
            if (live) Box(Modifier.padding(start = 8.dp).size(6.dp).background(Color(0xFFD97757), CircleShape))
            if (tail.isNotEmpty()) Txt(tail, SideFaint, 13.sp, Modifier.padding(start = 8.dp), maxLines = 1)
        }
    }
}

/** 顶栏搜索开着时盖在内容卡上：没打字是最近对话，打了字是标题、内容命中的对话和名字命中的项目（只找现在这位助理的）。 */
@Composable
internal fun ShellSearchPage(history: ConvStore) {
    val on = Shell.search
    val a by animateFloatAsState(if (on) 1f else 0f, if (on) tween(220, 80, Curves.standard) else tween(120, easing = Curves.accel), label = "shellFindA")
    val y by animateFloatAsState(if (on) 0f else 1f, if (on) tween(280, 80, Curves.decel) else tween(120, easing = Curves.accel), label = "shellFindY")
    if (a <= 0f && !on) return
    val key = Shell.query.trim()
    val convs = remember(key, Memory.activeId, history.all.size, history.all.firstOrNull()?.updated) {
        history.of().sortedByDescending { it.updated }
            .filter { c -> key.isEmpty() || c.title.contains(key, true) || c.msgs.any { it.text.contains(key, true) } }
            .let { if (key.isEmpty()) it.take(30) else it }
    }
    val projs = if (key.isEmpty()) emptyList() else Projects.all.filter { it.name.contains(key, true) }
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(TopSides)).cardInset().padding(top = Shell.BarH)
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a; translationY = y * 8.dp.toPx() }.clip(CardShape).imePadding()) {
            LazyColumn(Modifier.fillMaxSize().edgeFade(14.dp, 24.dp), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 40.dp + nav)) {
                item(key = "label") {
                    Txt(if (key.isEmpty()) "最近对话" else "找到的", Page.muted, 13.5.sp, Modifier.padding(start = 12.dp, top = 14.dp, bottom = 8.dp), weight = FontWeight.SemiBold)
                }
                if (convs.isEmpty() && projs.isEmpty()) item(key = "none") {
                    Txt(if (key.isEmpty()) "还没有对话" else "没有找到「$key」", SideFaint, 13.5.sp, Modifier.padding(horizontal = 12.dp, vertical = 28.dp))
                }
                items(convs, key = { "c" + it.id }) { c ->
                    SideHit(convIcon(c), c.title.ifBlank { "新对话" }, live = Chats.isRunning(c.id)) { Shell.search = false; Chats.open(c) }
                }
                items(projs, key = { "p" + it.id }) { p ->
                    SideHit(ProjIcons.proj, p.name, "项目") { Shell.search = false; Projects.showing = p.id; Projects.open = true }
                }
            }
        }
    }
}

/** 会滚动的一块两头淡掉（docs/界面.md：不许一刀切）。 */
internal fun Modifier.edgeFade(top: Dp, bottom: Dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val h = size.height
        val t = top.toPx()
        val b = bottom.toPx()
        if (h > t + b + 1f) drawRect(
            Brush.verticalGradient(
                0f to (if (t > 0f) Color.Transparent else Color.Black), t / h to Color.Black,
                (h - b) / h to Color.Black, 1f to (if (b > 0f) Color.Transparent else Color.Black),
            ),
            blendMode = BlendMode.DstIn,
        )
    }

/* ---------- 小菜单 ---------- */

/** 小菜单里的一行；[on] 不是 null 的是能勾选的（勾着的那行蓝底带对勾）。列表里放 null 是一道分隔线。 */
internal class PopItem(val icon: Ic, val text: String, val on: Boolean? = null, val run: () -> Unit)

/**
 * 从按钮旁边弹出的小菜单（原型 .pop）：进 180ms decel 从 0.94 长大，出 140ms accel；点一行或点外面就收。
 * 要放在铺满的容器里用 [modifier] 定位：放在小容器里伸出去的部分点不到。
 */
@Composable
internal fun PopMenu(open: Boolean, onClose: () -> Unit, modifier: Modifier, origin: TransformOrigin, items: List<PopItem?>) {
    val k by animateFloatAsState(if (open) 1f else 0f, if (open) tween(180, easing = Curves.decel) else tween(140, easing = Curves.accel), label = "pop")
    val away = outsideTap(open) { onClose() }
    if (k <= 0f) return
    Column(
        modifier.then(away)
            .graphicsLayer { alpha = k; val s = .94f + .06f * k; scaleX = s; scaleY = s; translationY = (1f - k) * 8.dp.toPx(); transformOrigin = origin }
            .shadow(18.dp, RoundedCornerShape(22.dp), clip = false)
            .background(Skin.pop, RoundedCornerShape(22.dp))
            .pointerInput(Unit) { detectTapGestures { } }
            .width(190.dp).padding(6.dp),
    ) {
        val blue = Color(0xFF6F83EA)
        items.forEach { item ->
            if (item == null) Box(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().height(1.dp).background(veil(.07f)))
            else Pressable({ item.run(); onClose() }, Modifier.fillMaxWidth(), label = item.text) { p ->
                val sel = item.on == true
                val ink = if (sel) lerp(Page.ink, blue, .6f) else SideInk
                Row(
                    Modifier.fillMaxWidth().height(46.dp).background(if (sel) blue.copy(alpha = .18f) else veil(if (p) .07f else 0f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SvgIcon(item.icon, ink, 19.dp, stroke = 1.6f)
                    Spacer(Modifier.width(12.dp))
                    Txt(item.text, ink, 15.sp, Modifier.weight(1f), maxLines = 1)
                    if (sel) SvgIcon(CheckIc, ink, 19.dp, stroke = 1.6f)
                }
            }
        }
    }
}

/** 项目页右上角「排序」的菜单：按最近 / 按名称。画在 ChatPage 铺满的那层里，贴在胶囊下面。 */
@Composable
internal fun ShellSortMenu() {
    PopMenu(
        Shell.sortOpen && Shell.tab == Shell.PROJ && !Shell.search, { Shell.sortOpen = false; Shell.sortShutAt = System.currentTimeMillis() },
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(TopSides)).wrapContentSize(Alignment.TopEnd).padding(top = 58.dp, end = 14.dp),
        TransformOrigin(1f, 0f),
        listOf(
            PopItem(ClockIc, "按最近", !Projects.byName) { Projects.sortBy(false) },
            PopItem(FilterIc, "按名称", Projects.byName) { Projects.sortBy(true) },
        ),
    )
}

/* ---------- 底部标签栏 ---------- */

private const val CELL = 78f
private val POP_MS = intArrayOf(280, 260, 240, 300)

/** 原型里的 Sp：一根有阻尼的弹簧，单位 dp。 */
private class Sp(var x: Float, private val zeta: Float, var k: Float) {
    var v = 0f
    var to = x
    fun step(dt: Float): Boolean {
        if (x == to && v == 0f) return false
        val n = max(1, ceil(dt / .004f).toInt())
        val h = dt / n
        val c = 2f * zeta * sqrt(k)
        repeat(n) { v += (k * (to - x) - c * v) * h; x += v * h }
        if (abs(to - x) < .01f && abs(v) < .05f) { x = to; v = 0f }
        return true
    }
    fun snap(t: Float) { x = t; to = t; v = 0f }
}

private class TabCell(selected: Boolean) {
    val pressA = Animatable(0f)
    val pressS = Animatable(1.1f)
    val all = Animatable(if (selected) 1.05f else 1f)
    /** 图标自己的那个动作：0 → 1 走一遍，1 = 停着。 */
    val pop = Animatable(1f)
    var popPressed = false
}

private class Kf(val at: Float, val v: Float, val e: Easing = LinearEasing)

/** 关键帧取值：每一帧的曲线管它到下一帧这一段（同 Web Animations）。 */
private fun keys(t: Float, vararg k: Kf): Float {
    if (t >= 1f) return k.last().v
    for (i in 0 until k.size - 1) {
        val a = k[i]
        val b = k[i + 1]
        if (t <= b.at) {
            val u = if (b.at > a.at) ((t - a.at) / (b.at - a.at)).coerceIn(0f, 1f) else 1f
            return a.v + (b.v - a.v) * a.e.transform(u)
        }
    }
    return k.last().v
}

private fun tabPath(d: String): Path = PathParser().parsePathString(d).toPath()

/** 四个图标的路径，画在 60×60 的格子里（原型 #tabs 里的 svg）。 */
private class TabPaths {
    val chat1o = tabPath("M41.2 20.6A17 17 0 1 0 10.6 34.8L13 37 8.2 43H22.5")
    val chat1f = tabPath("M41.2 20.6A17 17 0 1 0 10.6 34.8L13 37 8.2 43H22.5A18.4 18.4 0 0 1 41.2 20.6z")
    val chat2 = tabPath("M52.4 50.2H40.6A11.4 11.4 0 1 1 50.4 44.8L49.2 47z")
    val projL1 = tabPath("M21 8.7h18.4")
    val projL2 = tabPath("M14.8 17.3h30.4")
    val projBox = tabPath("M15.5 26.1H44.5a4 4 0 0 1 4 4.4L47 45.6a5.5 5.5 0 0 1-5.5 5.2H18.5a5.5 5.5 0 0 1-5.5-5.2L11.5 30.5a4 4 0 0 1 4-4.4z")
    val chevL = tabPath("M25 24.3L19 30l6 5.7")
    val chevR = tabPath("M35 24.3L41 30l-6 5.7")
}

@Composable
internal fun ShellTabs(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val sel = Shell.order.indexOf(Shell.tab).coerceAtLeast(0)
    val scrub = Shell.scrub
    val cells = remember { List(4) { TabCell(it == sel) } }
    val paths = remember { TabPaths() }
    var down by remember { mutableIntStateOf(-1) }
    var hov by remember { mutableIntStateOf(-1) }
    // 选中的底只有一块：点按时像水一样拉过去，横滑时追着手指走（RailDrop）。上方小标签另一根弹簧（k170）
    val still = Toy.still()
    val drop = remember { RailDrop(sel, bar = true) }
    val dropPath = remember { Path() }
    val sT = remember { Sp(CELL / 2, 1f, 170f) }
    var tipX by remember { mutableFloatStateOf(CELL / 2) }
    var kick by remember { mutableIntStateOf(0) }
    LaunchedEffect(kick) {
        if (kick == 0) return@LaunchedEffect
        var last = 0L
        while (true) {
            var moving = false
            withFrameNanos { t ->
                val dt = if (last == 0L) 1f / 60 else ((t - last) / 1e9f).coerceIn(.001f, .064f)
                last = t
                moving = sT.step(dt)
                tipX = sT.x
            }
            if (!moving && !Shell.scrub) break
        }
    }

    fun pop(i: Int, pressed: Boolean) {
        val c = cells[i]
        c.popPressed = pressed
        scope.launch { c.pop.snapTo(0f); c.pop.animateTo(1f, tween(POP_MS[i], easing = LinearEasing)) }
    }

    LaunchedEffect(sel, scrub, down) {
        if (!scrub) {
            drop.lean = if (down < 0 || still) 0f else 5f * (down - sel).coerceIn(-1, 1)
            drop.go(sel, still)
        }
        // 水到了，图标才做自己的动作
        drop.run { pop(sel, false) }
    }

    cells.forEachIndexed { i, c ->
        val lit = if (scrub) hov == i else sel == i
        val isDown = down == i
        // 按下缩到 0.94，选中放到 1.05，不回弹
        LaunchedEffect(lit, isDown) {
            when {
                isDown -> c.all.animateTo(.94f, tween(80, easing = LinearEasing))
                lit -> c.all.animateTo(1.05f, spring(dampingRatio = 1f, stiffness = 900f))
                else -> c.all.animateTo(1f, tween(150, easing = Curves.standard))
            }
        }
        // 按下那格亮一颗 54×34 的小圆块
        LaunchedEffect(isDown) {
            if (isDown) { c.pressS.snapTo(1f); c.pressA.animateTo(1f, tween(80, easing = LinearEasing)) }
            else { launch { c.pressS.animateTo(1.1f, tween(250, easing = Curves.decel)) }; c.pressA.animateTo(0f, tween(250, easing = LinearEasing)) }
        }
    }

    val spillA by animateFloatAsState(if (scrub) 1f else 0f, tween(140, easing = LinearEasing), label = "tabSpill")
    val tipA by animateFloatAsState(if (scrub) 1f else 0f, if (scrub) tween(160, easing = Curves.decel) else tween(140, easing = Curves.accel), label = "tabTip")
    var tipW by remember { mutableIntStateOf(0) }
    var tipText by remember { mutableStateOf("") }
    if (hov >= 0) tipText = Shell.title(Shell.order[hov])

    val block = ShellNav
    val shade = remember { NavShade() }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val wet = shellWet(shade.dim)
    // 浅色主题按下是半透的色块颜色，和色块一家
    val press = if (Skin.light) shellWet(false).copy(alpha = .5f) else veil(.095f)
    val off = TabOff
    val ink = Page.ink

    // 搜索时标签栏往下让 16dp 淡掉
    val gone by animateFloatAsState(if (Shell.search) 1f else 0f, tween(if (Shell.search) 160 else 260, easing = Curves.standard), label = "tabGone")
    Box(modifier.fillMaxWidth().navigationBarsPadding().height(Shell.TabsH).graphicsLayer { alpha = 1f - gone; translationY = gone * 16.dp.toPx() }, contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier.padding(top = 6.dp).size((CELL * 4).dp, 48.dp)
                .onGloballyPositioned {
                    // 第一格左边 4~10dp 那一条
                    val r = it.boundsInWindow()
                    val u = r.height / 48f
                    shade.strip = android.graphics.Rect((r.left - 10 * u).toInt().coerceAtLeast(0), r.top.toInt(), (r.left - 4 * u).toInt(), r.bottom.toInt())
                }
                .pointerInput(Unit) {
                    val cellPx = CELL.dp.toPx()
                    val slop = 8.dp.toPx()
                    val dpPx = 1.dp.toPx()
                    awaitEachGesture {
                        val d = awaitFirstDown(requireUnconsumed = false)
                        if (Shell.search) return@awaitEachGesture
                        d.consume()
                        val i0 = (d.position.x / cellPx).toInt().coerceIn(0, 3)
                        val t0 = System.currentTimeMillis()
                        down = i0
                        shade.look(ctx)
                        Shell.warm = Shell.order[i0]
                        var on = false
                        var commit = false
                        try {
                            while (true) {
                                val e = awaitPointerEvent()
                                val ch = e.changes.firstOrNull { it.id == d.id } ?: break
                                if (!ch.pressed) { ch.consume(); commit = true; break }
                                if (!on && abs(ch.position.x - d.position.x) >= slop) {
                                    on = true
                                    down = -1
                                    Shell.warm = ""
                                    sT.snap(i0 * CELL + CELL / 2)
                                    tipX = sT.x
                                    drop.follow(i0 * CELL + CELL / 2)
                                    hov = i0
                                    Shell.scrub = true
                                    kick++
                                }
                                if (on) {
                                    val fx = (ch.position.x / dpPx).coerceIn(CELL / 2, CELL * 4 - CELL / 2)
                                    val i = ((fx - CELL / 2) / CELL).roundToInt().coerceIn(0, 3)
                                    drop.follow(fx); sT.to = fx
                                    if (i != hov) {
                                        hov = i
                                        pop(i, false)
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                                ch.consume()
                            }
                        } finally {
                            if (on) {
                                // 松手：圆块回到落下的那格；没松在标签栏上（手势被打断）就回原来那格
                                val i = if (commit && hov >= 0) hov else Shell.order.indexOf(Shell.tab).coerceAtLeast(0)
                                sT.to = i * CELL + CELL / 2
                                hov = -1
                                Shell.scrub = false
                                if (commit) Shell.tab = Shell.order[i]
                            } else {
                                // 普通点按：小圆块至少亮够 90ms
                                val left = (90 - (System.currentTimeMillis() - t0)).coerceAtLeast(0)
                                scope.launch { delay(left); if (down == i0) down = -1 }
                                if (commit && Shell.order[i0] != Shell.tab) Shell.tab = Shell.order[i0]
                                Shell.warm = ""
                            }
                        }
                    }
                },
        ) {
            Canvas(Modifier.matchParentSize()) {
                drop.tick
                drop.outline(dropPath, 24f)
                // 按下那颗小圆块：水盖住的地方不画，不叠出第二层
                if (cells.any { it.pressA.value > 0f }) scale(density, density, Offset.Zero) {
                    clipPath(dropPath, ClipOp.Difference) {
                        cells.forEachIndexed { i, c ->
                            val mid = Offset(CELL * (i + .5f), 24f)
                            if (c.pressA.value > 0f) scale(c.pressS.value, c.pressS.value, mid) {
                                drawRoundRect(press.copy(alpha = press.alpha * c.pressA.value), Offset(mid.x - 27f, 7f), Size(54f, 34f), CornerRadius(17f))
                            }
                        }
                    }
                }
                scale(density, density, Offset.Zero) { drawPath(dropPath, lerp(block, wet, kotlin.math.max(spillA, drop.wet()))) }
            }
            Row {
                cells.forEachIndexed { i, c ->
                    val name = Shell.title(Shell.order[i])
                    Canvas(
                        Modifier.size(CELL.dp, 48.dp).semantics {
                            contentDescription = name
                            onClick(name) { Shell.tab = Shell.order[i]; true }
                        },
                    ) {
                        drop.tick
                        val mid = Offset(size.width / 2, size.height / 2)
                        val k = 24.dp.toPx() / 60f
                        val q = drop.squash(i)
                        translate(mid.x - 12.dp.toPx() + drop.ride(i).dp.toPx(), mid.y - 12.dp.toPx()) {
                            scale(k, k, Offset.Zero) {
                                scale(c.all.value * (1f + q), c.all.value * (1f - q * .5f), Offset(30f, 30f)) {
                                    tabIcon(i, paths, drop.on(i), c.pop.value, c.popPressed, c.pressA.value, off, ink, block)
                                }
                            }
                        }
                    }
                }
            }
            if (tipA > 0f) Box(
                Modifier
                    .offset { IntOffset((tipX.dp.toPx() - tipW / 2f).roundToInt(), (-34).dp.roundToPx()) }
                    .onSizeChanged { tipW = it.width }
                    .graphicsLayer { alpha = tipA }
                    .shadow(6.dp, RoundedCornerShape(12.dp), clip = false)
                    .background(Color(0xFFEEEEEE), RoundedCornerShape(12.dp))
                    .height(24.dp).padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center,
            ) { Txt(tipText, Color(0xFF131313), 13.sp, weight = FontWeight.Medium, maxLines = 1) }
        }
    }
}

/* ---------- 宽屏的左边一列 ---------- */

/**
 * 宽屏（原型 7hF24DDdD8Mze5Q5kD2mYn 的 E）：新对话、搜索、四格标签竖着排，最底下是「我的」。钉在最左边，侧栏拉开时不跟着折。
 * 标签只认点按（没有按住滑）；图标和它自己的动作同底部标签栏，选中的底切换时像水一样拉过去（RailDrop.kt）。
 * 留边不用 safeDrawing：它含键盘，键盘升起时这一列跟着变矮，最底下的齿轮会被压扁；键盘直接盖过去。新对话、齿轮和侧栏底下那两颗是同一个（Menu.kt）。
 */
@Composable
internal fun ShellRail(modifier: Modifier, onNew: () -> Unit, onSearch: () -> Unit, onMine: () -> Unit) {
    val scope = rememberCoroutineScope()
    val sel = Shell.order.indexOf(Shell.tab).coerceAtLeast(0)
    val cells = remember { List(4) { TabCell(it == sel) } }
    val paths = remember { TabPaths() }
    val block = ShellNav
    val shade = remember { NavShade() }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val wet = shellWet(shade.dim)
    val off = TabOff
    val ink = Page.ink
    val still = Toy.still()
    val drop = remember { RailDrop(sel) }
    val dropPath = remember { Path() }
    var held by remember { mutableIntStateOf(-1) }
    LaunchedEffect(sel, held) {
        drop.lean = if (held < 0 || still) 0f else 3.5f * (held - sel).coerceIn(-1, 1)
        drop.go(sel, still)
        // 水到了，图标才做自己的动作
        drop.run {
            val c = cells[sel]
            c.popPressed = false
            scope.launch { c.pop.snapTo(0f); c.pop.animateTo(1f, tween(POP_MS[sel], easing = LinearEasing)) }
        }
    }
    Column(
        modifier.width(Shell.RailW).windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)).padding(top = 10.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SideNew(onNew)
        Spacer(Modifier.height(10.dp))
        ShellRound(SideIcons.search, "搜索", onClick = onSearch)
        Spacer(Modifier.height(14.dp))
        // 选中的底只有一块，垫在四格后面，切换时像水一样流过去（RailDrop）
        Column(
            Modifier.onGloballyPositioned {
                // 贴着屏幕左边、胶囊外面那一条
                val r = it.boundsInWindow()
                shade.strip = android.graphics.Rect((r.left - r.width / 16f).toInt().coerceAtLeast(0), r.top.toInt(), (r.left + r.width / 64f).toInt(), r.bottom.toInt())
            }.drawBehind {
                drop.tick
                drop.outline(dropPath, 32f)
                scale(density, density, Offset.Zero) { drawPath(dropPath, lerp(block, wet, drop.wet())) }
            },
        ) {
            cells.forEachIndexed { i, c ->
                val on = sel == i
                val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                val down by src.collectIsPressedAsState()
                LaunchedEffect(down) {
                    if (down) { held = i; shade.look(ctx); Shell.warm = Shell.order[i] }
                    else if (held == i) { held = -1; Shell.warm = "" }
                }
                LaunchedEffect(on, down) {
                    when {
                        down -> c.all.animateTo(.94f, tween(80, easing = LinearEasing))
                        on -> c.all.animateTo(1.05f, spring(dampingRatio = 1f, stiffness = 900f))
                        else -> c.all.animateTo(1f, tween(150, easing = Curves.standard))
                    }
                }
                val name = Shell.title(Shell.order[i])
                Canvas(
                    Modifier.size(64.dp, RailDrop.CELL.dp).clickable(src, null, onClickLabel = name, role = androidx.compose.ui.semantics.Role.Tab) {
                        Shell.search = false
                        if (Shell.order[i] != Shell.tab) Shell.tab = Shell.order[i]
                    },
                ) {
                    drop.tick
                    val mid = Offset(size.width / 2, size.height / 2)
                    val k = 24.dp.toPx() / 60f
                    val q = drop.squash(i)
                    translate(mid.x - 12.dp.toPx(), mid.y - 12.dp.toPx() + drop.ride(i).dp.toPx()) {
                        scale(k, k, Offset.Zero) {
                            scale(c.all.value * (1f - q * .5f), c.all.value * (1f + q), Offset(30f, 30f)) { tabIcon(i, paths, drop.on(i), c.pop.value, c.popPressed, 0f, off, ink, block) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        SideGear(onMine)
    }
}

private val TabStroke = Stroke(3.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun Color.a(k: Float) = copy(alpha = alpha * k)

private inline fun DrawScope.tabLayer(block: DrawScope.() -> Unit) {
    val c = drawContext.canvas
    c.saveLayer(Rect(-10f, -10f, 70f, 70f), Paint())
    block()
    c.restore()
}

/**
 * 一个图标：f = 0 线框、1 实心；t = 它自己那个动作走到哪了（1 = 停着）。
 * 对话歪 8°、项目两条横线压到盒盖再弹回、沙箱括号撑开、作品两张卡向两边错开再收拢。
 */
private fun DrawScope.tabIcon(i: Int, p: TabPaths, f: Float, t: Float, pressed: Boolean, held: Float, off: Color, ink: Color, hole: Color) {
    val o = 1f - f
    val std = Curves.standard
    val dec = Curves.decel
    when (i) {
        0 -> rotate(keys(t, Kf(0f, 0f, dec), Kf(.3f, -8f, std), Kf(1f, 0f)), Offset(30f, 30f)) {
            if (o > 0f) { drawPath(p.chat1o, off.a(o), style = TabStroke); drawPath(p.chat2, off.a(o), style = TabStroke) }
            if (f > 0f) {
                drawPath(p.chat1f, ink.a(f)); drawPath(p.chat1f, ink.a(f), style = TabStroke)
                drawPath(p.chat2, ink.a(f)); drawPath(p.chat2, ink.a(f), style = TabStroke)
            }
        }
        1 -> {
            fun dy(d: Float) = keys(t, Kf(0f, 0f, dec), Kf(.3f, d), Kf(.5f, d, std), Kf(1f, 0f))
            val line = lerp(off, ink, f)
            translate(0f, dy(8f)) { drawPath(p.projL1, line, style = TabStroke) }
            translate(0f, dy(3.6f)) { drawPath(p.projL2, line, style = TabStroke) }
            val s = keys(t, Kf(0f, 1f, dec), Kf(.4f, 1.06f, std), Kf(1f, 1f))
            scale(s, s, Offset(30f, 30f)) {
                if (o > 0f) drawPath(p.projBox, off.a(o), style = TabStroke)
                if (f > 0f) { drawPath(p.projBox, ink.a(f)); drawPath(p.projBox, ink.a(f), style = TabStroke) }
            }
        }
        2 -> {
            val at = Offset(11.5f, 11.5f)
            val sz = Size(37f, 37f)
            val r = CornerRadius(6.5f)
            if (o > 0f) drawRoundRect(off.a(o), at, sz, r, style = TabStroke)
            if (f > 0f) { drawRoundRect(ink.a(f), at, sz, r); drawRoundRect(ink.a(f), at, sz, r, style = TabStroke) }
            // 按着时两个括号各往里靠 1.4，松手往外撑到 1.8 再回来
            fun dx(sg: Float) = if (t < 1f) keys(t, Kf(0f, if (pressed) 1.4f * sg else 0f, dec), Kf(.4f, -1.8f * sg, std), Kf(1f, 0f)) else 1.4f * sg * held
            val st = Stroke(3.4f + f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val c = lerp(off, hole, f)
            translate(dx(1f), 0f) { drawPath(p.chevL, c, style = st) }
            translate(dx(-1f), 0f) { drawPath(p.chevR, c, style = st) }
        }
        else -> {
            // 两张卡向两边错开再收拢：各转 13°、往外移 3 个单位左右，回来不过头，停下才不颤（原型里从 6° 放大的，6° 在手机上看不出来）
            val k = keys(t, Kf(0f, 0f, dec), Kf(.32f, 1f, std), Kf(1f, 0f))
            val fp = Offset(21.3f, 34.5f)
            val bp = Offset(39.5f, 25.2f)
            val fAt = Offset(10.05f, 19f)
            val fSz = Size(22.5f, 31f)
            val bAt = Offset(28f, 9.2f)
            val bSz = Size(23f, 32f)
            val r = CornerRadius(5f)
            fun front(block: DrawScope.() -> Unit) = translate(-3f * k, 2f * k) { rotate(-5.5f - 13f * k, fp, block) }
            fun back(block: DrawScope.() -> Unit) = translate(3.5f * k, -2.5f * k) { rotate(5.5f + 13f * k, bp, block) }
            // 后面那张被前面那张挡住的部分挖掉：线框时贴着挖，实心时四周多留一圈缝
            fun cut(w: Float) = front {
                drawRoundRect(Color.Black, fAt, fSz, r, blendMode = BlendMode.Clear)
                drawRoundRect(Color.Black, fAt, fSz, r, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Clear)
            }
            if (o > 0f) tabLayer {
                back { drawRoundRect(off.a(o), bAt, bSz, r, style = TabStroke) }
                cut(3.4f)
            }
            if (f > 0f) tabLayer {
                back { drawRoundRect(ink.a(f), bAt, bSz, r); drawRoundRect(ink.a(f), bAt, bSz, r, style = TabStroke) }
                cut(9.6f)
            }
            front {
                if (o > 0f) drawRoundRect(off.a(o), fAt, fSz, r, style = TabStroke)
                if (f > 0f) { drawRoundRect(ink.a(f), fAt, fSz, r); drawRoundRect(ink.a(f), fAt, fSz, r, style = TabStroke) }
            }
        }
    }
}
