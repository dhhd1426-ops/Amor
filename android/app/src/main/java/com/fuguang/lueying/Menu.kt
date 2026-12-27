package com.fuguang.lueying

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

internal val SidePanel get() = if (Skin.frost) rgba(18, 21, 27, .72f) else Skin.panel
internal val SideWarm: Color get() = Skin.accent
internal val SideFaint get() = Skin.ink.copy(alpha = .34f)
internal val SideInk get() = if (Skin.id == Skin.DARK) Skin.soft else Skin.ink.copy(alpha = .86f)
/** 侧栏里条目前的图标：暗黑主题和字同一个亮度。 */
internal val SideIco get() = if (Skin.id == Skin.DARK) Skin.soft else Page.muted
internal val SideConvIco get() = if (Skin.id == Skin.DARK) Skin.soft else SideFaint

/** 侧栏里用到的小图标。 */
internal object SideIcons {
    val search = Ic("M20 20l-4.2-4.2", circles = listOf(floatArrayOf(11f, 11f, 6.5f)))
    val chat = Ic("M20 12a8 8 0 0 1-11.8 7.05L4 20l1.050-4A8 8 0 1 1 20 12z")
    val work = Ic("M12.5 12.5h7.5v7.5h-7.5Z", circles = listOf(floatArrayOf(9f, 9f, 5f)))
    val pen = Ic("M13.5 6.5l4 4M5 19l1-4.5L15.5 5a1.5 1.5 0 0 1 2 0l1.5 1.5a1.5 1.5 0 0 1 0 2L9.5 18z")
    val swap = Ic("M3.5 19c.8-3.2 3-5 5.5-5s4.7 1.8 5.5 5M16 6.5h5M19 4l2 2.5-2 2.5M21 15h-5M18 12.5l-2 2.5 2 2.5", circles = listOf(floatArrayOf(9f, 8.5f, 3.2f)))
    val next = Ic("M9.5 6l6 6-6 6")
    val back = Ic("M14.5 6l-6 6 6 6")
    val plus = Ic("M12 5v14M5 12h14")
    val artifacts = Ic("M13 5l6 1 1 1-1 10-1 1-3-.5M4 9l7-1 1.5 1 1 10-1 1.5-7 1-1.5-1-1-10Z")
}

/** 这段对话的图标：项目里的是项目图标，群聊是两个人（Groups.kt），做过作品是作品图标，其余是圆气泡（置顶的也是，靠分组标题区分）。 */
internal fun convIcon(c: Conv): Ic = when {
    Projects.of(c.id) != null -> ProjIcons.proj
    Groups.isGroup(c) -> GroupIcons.group
    c.msgs.any { it.works.isNotEmpty() } -> SideIcons.work
    else -> SideIcons.chat
}

/** 侧栏的「全部对话 / 搜索」开着没有：开着时侧栏铺满整屏（ChatPage 跟着它放宽）。focus = 是点「搜索」进来的，一进来就叫键盘。 */
internal object SideAll {
    var open by mutableStateOf(false)
    var focus = false
}

/** 「已置顶」那一组收起来没有（侧栏关了再开还记得）。 */
private var pinShut by mutableStateOf(false)

private val gearIc = Ic("M9.35 3.91Q9.55 3.03 10.45 3.03L13.55 3.03Q14.45 3.03 14.65 3.91L14.88 4.99Q15.20 6.46 16.63 6.00L17.68 5.66Q18.54 5.39 18.99 6.17L20.55 8.86Q21.00 9.64 20.33 10.25L19.51 10.99Q18.40 12.00 19.51 13.01L20.33 13.75Q21.00 14.36 20.55 15.14L18.99 17.83Q18.54 18.61 17.68 18.34L16.63 18.00Q15.20 17.54 14.88 19.01L14.65 20.09Q14.45 20.97 13.55 20.97L10.45 20.97Q9.55 20.97 9.35 20.09L9.12 19.01Q8.80 17.54 7.37 18.00L6.32 18.34Q5.46 18.61 5.01 17.83L3.45 15.14Q3.00 14.36 3.67 13.75L4.49 13.01Q5.60 12.00 4.49 10.99L3.67 10.25Q3.00 9.64 3.45 8.86L5.01 6.17Q5.46 5.39 6.32 5.66L7.37 6.00Q8.80 6.46 9.12 4.99Z", circles = listOf(floatArrayOf(12f, 12f, 2.95f)))
private val newIc = Ic("M11 5H7a3 3 0 0 0-3 3v9a3 3 0 0 0 3 3h9a3 3 0 0 0 3-3v-4M17.5 3.8a1.6 1.6 0 0 1 2.7 2.7L12.5 14l-3.3.8.8-3.3z")
private val clockIc = Ic("M12 7.5V12l3 2", circles = listOf(floatArrayOf(12f, 12f, 8.5f)))
private val foldIc = Ic("M7 14.5l5-5 5 5")

/**
 * 聊天页左侧栏（原型 LnXTF6Swqfzztfc7AKrE5m）：助理的名字（点开切换）→ 已置顶（可收起）→ 最近对话（不带图标）→ 显示更多；「更多」（手记 / 下载 / 定时任务）钉在底下不跟着滚；
 * 底下一排三颗：齿轮（去「我的」）、搜索、新对话。点搜索或「显示更多」：侧栏铺满整屏，换成全部对话（MenuAll.kt）。
 * 长按一条对话：重命名 / 置顶 / 删除（ConvMenu.kt）。
 */
@Composable
fun HistoryMenu(
    history: ConvStore,
    current: String?,
    busy: Boolean,
    onOpen: (Conv) -> Unit,
    onNew: () -> Unit,
    onJournal: () -> Unit,
    onTasks: () -> Unit,
    onProject: (String) -> Unit,
    onMine: () -> Unit,
    onAssistants: () -> Unit,
) {
    val all = SideAll.open
    androidx.activity.compose.BackHandler(enabled = all) { SideAll.open = false }
    AnimatedContent(all, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(240, 60, Curves.standard)) togetherWith fadeOut(tween(160)) }, label = "side") { showAll ->
        if (showAll) AllConvs(history, current, busy, onBack = { SideAll.open = false }, onOpen = onOpen, onProject = onProject)
        else Box(Modifier.fillMaxSize()) {
            // 列表是磨砂的来源，底下那颗搜索胶囊把滑到它身后的字磨糊了透上来
            val haze = rememberHazeState()
            SideMain(history, current, busy, haze, onShowAll = { SideAll.focus = false; SideAll.open = true }, onOpen, onNew, onJournal, onTasks, onAssistants)
            // 宽屏：新对话、搜索、齿轮在最左边那一列（Shell.kt 的 ShellRail），这里不再放一遍
            if (!Shell.wide) SideFoot(Modifier.align(Alignment.BottomCenter), haze, onMine, onSearch = { SideAll.focus = true; SideAll.open = true }, onNew)
        }
    }
}

@Composable
private fun SideMain(
    history: ConvStore, current: String?, busy: Boolean, haze: HazeState, onShowAll: () -> Unit, onOpen: (Conv) -> Unit, onNew: () -> Unit,
    onJournal: () -> Unit, onTasks: () -> Unit, onAssistants: () -> Unit,
) {
    var editing by remember { mutableStateOf<String?>(null) }
    // 换助理（原型 YFZ3fXY3FsT4Md5eDmA22A）：点顶上的名字，左边滑出一列头像，侧栏跟着加宽（Chat.kt），列表宽度不变；点空白或再点名字收回
    var shutAt by remember { mutableStateOf(0L) }
    val away = outsideTap(SideRail.open) { if (SideRail.open) { SideRail.open = false; shutAt = System.currentTimeMillis() } }
    val railOn by remember { androidx.compose.runtime.derivedStateOf { SideRail.open || SideRail.k.value > .002f } }
    Box(Modifier.fillMaxSize().padding(top = 22.dp)) {
        // 盖在列表上面：按住头像冒出的名字要压住对话标题
        if (railOn) AssistantRail(history, Modifier.zIndex(1f).then(away)) { SideRail.open = false; onAssistants() }
        Column(Modifier.fillMaxSize().layout { m, c ->
            val s = (SideRail.W.toPx() * SideRail.k.value.coerceAtLeast(0f)).toInt().coerceAtMost(c.maxWidth)
            val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth - s, c.maxHeight))
            layout(c.maxWidth, p.height) { p.place(s, 0) }
        }) {
            AssistantTitle {
                val t = System.currentTimeMillis()
                if (SideRail.open) { SideRail.open = false; shutAt = t } else if (t - shutAt > 600) SideRail.open = true
            }
            SideBody(history, current, busy, haze, editing, { editing = it }, onShowAll, onOpen, onNew, onJournal, onTasks)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.SideBody(
    history: ConvStore, current: String?, busy: Boolean, haze: HazeState, editing: String?, setEditing: (String?) -> Unit, onShowAll: () -> Unit, onOpen: (Conv) -> Unit, onNew: () -> Unit,
    onJournal: () -> Unit, onTasks: () -> Unit,
) {
    val scroll = rememberScrollState()
    // 上半截自己滚：置顶和最近对话。两头渐隐：顶上滑进名字下面，底下在手记那一组上方淡掉
    Column(Modifier.weight(1f).edgeFade(14.dp, 36.dp).hazeSource(haze).verticalScroll(scroll).padding(start = 10.dp, end = 10.dp, bottom = 28.dp)) {
        // 换了助理：她的对话列表顺着上下方向换上来（往下选从下面来，往上选从上面来）；按住头像滑着看时也跟着换
        val px = androidx.compose.ui.platform.LocalDensity.current.density
        AnimatedContent(
            SideRail.shownId,
            transitionSpec = {
                val d = railDir(initialState, targetState)
                ((fadeIn(tween(200, 40, Curves.standard)) + androidx.compose.animation.slideInVertically(tween(340, easing = Curves.decel)) { (d * 26 * px).toInt() }) togetherWith
                    (fadeOut(tween(120)) + androidx.compose.animation.slideOutVertically(tween(150, easing = Curves.accel)) { (-d * 16 * px).toInt() })).using(androidx.compose.animation.SizeTransform(clip = false))
            },
            label = "hers",
        ) { who ->
            val hers = history.of(who)
            val pinnedOf = hers.filter { it.pinned }
            val recentOf = hers.filter { !it.pinned }.sortedByDescending { it.updated }.take(5)
            Column {
                if (hers.isEmpty()) {
                    Txt("还没有和${Memory.get(who)?.name.orEmpty()}的对话", SideFaint, 13.5.sp, Modifier.padding(horizontal = 12.dp, vertical = 28.dp), lineHeight = 22.sp)
                }
                if (pinnedOf.isNotEmpty()) PinnedGroup(pinnedOf, current, editing, history, setEditing, onOpen, onNew)
                if (recentOf.isNotEmpty()) {
                    SideLabel("最近对话")
                    recentOf.forEach { c -> ConvLine(c, c.id == current, Chats.isRunning(c.id), editing == c.id, history, onOpen, { setEditing(if (editing == c.id) null else c.id) }, icon = false) { if (c.id == current) onNew() } }
                }
                if (hers.isNotEmpty()) {
                    Pressable(onShowAll, label = "显示更多") { p ->
                        Txt("显示更多", if (p) Page.ink else Page.muted, 13.5.sp, Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
    // 手记 / 下载 / 定时任务这一组（不写标题，用户要求去掉「更多」）钉在底下不跟着滚（原型 2csw13LXJa37JVjHiQnuKP），紧贴在那一排按钮上面；宽屏没有那一排，只留一点底边
    Column(Modifier.padding(start = 10.dp, end = 10.dp, bottom = if (Shell.wide) 12.dp else 68.dp)) {
        SideRow(SideIcons.pen, "手记", onJournal, modifier = Modifier.onGloballyPositioned { NoteCard.from = it.boundsInRoot().center })
        // 下载：右边有在下的进度圈 / 没看过的杏色小点；点了从右边滑进下载页（侧栏留着，返回回到这里）
        SideRow(Ic("M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19h14"), "下载", { Downloads.open = true }) { DlSideTrail() }
        SideRow(clockIc, "定时任务", onTasks)
    }
}

/** 「已置顶」：标题右边一个小箭头，点一下收起 / 展开这一组。 */
@Composable
private fun PinnedGroup(
    list: List<Conv>, current: String?, editing: String?, history: ConvStore, setEditing: (String?) -> Unit, onOpen: (Conv) -> Unit, onNew: () -> Unit,
) {
    val turn by androidx.compose.animation.core.animateFloatAsState(if (pinShut) 180f else 0f, tween(240, easing = Curves.standard), label = "pinTurn")
    Column {
        Pressable({ pinShut = !pinShut }, Modifier.fillMaxWidth(), label = if (pinShut) "展开已置顶" else "收起已置顶") { _ ->
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt("已置顶", if (Skin.id == Skin.DARK) Skin.muted else SideFaint, 13.5.sp, Modifier.weight(1f), weight = FontWeight.SemiBold)
                SvgIcon(foldIc, if (Skin.id == Skin.DARK) Skin.muted else SideFaint, 18.dp, stroke = 1.6f, modifier = Modifier.graphicsLayer { rotationZ = turn })
            }
        }
        AnimatedVisibility(
            !pinShut,
            enter = expandVertically(tween(300, easing = Curves.standard)) + fadeIn(tween(220)),
            exit = shrinkVertically(tween(300, easing = Curves.standard)) + fadeOut(tween(220)),
        ) {
            Column {
                list.forEach { c -> ConvLine(c, c.id == current, Chats.isRunning(c.id), editing == c.id, history, onOpen, { setEditing(if (editing == c.id) null else c.id) }) { if (c.id == current) onNew() } }
            }
        }
    }
}

@Composable
internal fun SideLabel(text: String) {
    Txt(text, if (Skin.id == Skin.DARK) Skin.muted else SideFaint, 13.5.sp, Modifier.padding(start = 12.dp, top = 16.dp, bottom = 8.dp), weight = FontWeight.SemiBold)
}

@Composable
internal fun SideRow(icon: Ic, label: String, onClick: () -> Unit, selected: Boolean = false, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Pressable(onClick, modifier.fillMaxWidth(), label = label) { p ->
        Row(
            Modifier.fillMaxWidth()
                .background(if (selected || p) veil(if (p) .06f else .08f) else Color.Transparent, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SvgIcon(icon, SideIco, 20.dp, stroke = 1.4f)
            Spacer(Modifier.width(14.dp))
            Txt(label, SideInk, 15.sp, Modifier.weight(1f), maxLines = 1)
            trailing()
        }
    }
}

/**
 * 一条对话：一行字，前面图标；正在看的是淡杏色块，她还在回答的带一颗小橙点。
 * 按下当帧淡淡一层；长按这一行变灰色块，旁边出「重命名 / 置顶 / 删除」（ConvMenu.kt），菜单和弹层关了才复原。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConvLine(
    c: Conv, on: Boolean, live: Boolean, editing: Boolean, history: ConvStore,
    onOpen: (Conv) -> Unit, onLong: () -> Unit, icon: Boolean = true, onDeletedCurrent: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val held = ConvMenu.held == c.id
    var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val k by androidx.compose.animation.core.animateFloatAsState(
        if (held) 1f else if (pressed) .35f else 0f,
        androidx.compose.animation.core.tween(if (pressed || held) 60 else 220), label = "convHeld",
    )
    Row(
        Modifier.fillMaxWidth()
            .onGloballyPositioned { bounds = it.boundsInRoot() }
            .background(if (on && k < .5f) SideWarm.copy(alpha = .13f) else Color.Transparent, RoundedCornerShape(12.dp))
            .background(veil(.16f * k), RoundedCornerShape(12.dp))
            .combinedClickable(src, null, onClick = { onOpen(c) }, onLongClick = {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                ConvMenu.openSide(c, bounds)
            })
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon) {
            SvgIcon(convIcon(c), if (on && !held) SideWarm else if (held) Page.ink else SideConvIco, 17.dp, stroke = 1.4f)
            Spacer(Modifier.width(12.dp))
        }
        Txt(c.title.ifBlank { "新对话" }, if (on || held) Page.ink else SideInk, 14.5.sp, Modifier.weight(1f), maxLines = 1)
        if (live) Box(Modifier.padding(start = 8.dp).size(6.dp).background(Color(0xFFD97757), CircleShape))
    }
}

/**
 * 底部一排（原型 YTMqZa8Qmre2mT8EdoxNzm）：齿轮（去「我的」，开着时外面一圈杏色）、搜索、新对话。
 * 齿轮固定暗、新对话固定白，质感和高度一样；中间的搜索是压进去的凹槽。
 */
@Composable
private fun SideFoot(modifier: Modifier, haze: HazeState, onMine: () -> Unit, onSearch: () -> Unit, onNew: () -> Unit) {
    val panel = SidePanel
    // 后面不再压渐暗：「更多」钉在它上面，没有东西从这一排底下滑过了
    Row(
        modifier.fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 30.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SideGear(onMine)
        val pill: Shape = RoundedCornerShape(50)
        // 磨砂主题先把身后的列表磨糊，凹槽压在上面
        FootKey(
            onSearch, "搜索", Modifier.weight(1f).height(46.dp), pill, lift = 0.dp,
            face = (if (Skin.frost) Modifier.hazeEffect(haze, HazeStyle(backgroundColor = panel, tints = emptyList<HazeTint>(), blurRadius = 14.dp, noiseFactor = 0f, fallbackTint = HazeTint(ShellBlock))) else Modifier).groove(pill),
        ) {
            Row(Modifier.align(Alignment.CenterStart).padding(start = 15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                SvgIcon(SideIcons.search, GrooveInk, 20.dp, stroke = 1.6f)
                Txt("搜索", GrooveInk, 15.sp, maxLines = 1)
            }
        }
        SideNew(onNew)
    }
}

/** 齿轮（去「我的」，开着时外面一圈杏色）：每个主题都是暗的，磨砂主题是暗灰的磨砂玻璃（GlassKey.kt，安卓 13 起），别的主题和老系统是实心。侧栏底下和宽屏左边一列共用。 */
@Composable
internal fun SideGear(onMine: () -> Unit) {
    val haze = LocalHaze.current
    val glass = Skin.frost && haze != null && glassOk
    FootKey(
        onMine, "我的",
        Modifier.size(44.dp).onGloballyPositioned { MineCard.from = it.boundsInRoot().center }
            .drawBehind { if (MineCard.open) drawCircle(SideWarm, size.minDimension / 2 + 1.5.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx())) },
        CircleShape, lift = 6.dp,
        face = if (glass) Modifier else Modifier
            .background(Brush.verticalGradient(listOf(Color(0xFF444446), Color(0xFF303032))))
            .border(1.dp, Brush.verticalGradient(0f to Color.White.copy(alpha = .2f), .5f to Color.White.copy(alpha = .08f), 1f to Color.White.copy(alpha = .04f)), CircleShape),
    ) {
        if (glass && haze != null && android.os.Build.VERSION.SDK_INT >= 33) {
            GlassFace(haze) { if (Shell.wide) Shell.sideDim() else 0f }
            SvgIcon(gearIc, Color.Black.copy(alpha = .35f), 22.dp, stroke = 1.9f, modifier = Modifier.align(Alignment.Center).offset(y = 1.dp))
        }
        SvgIcon(gearIc, Color(0xFFF7F6F2), 22.dp, stroke = 1.5f, modifier = Modifier.align(Alignment.Center))
    }
}

/** 新对话：每个主题都是白的，质感、浮起的高度和齿轮一样。侧栏底下和宽屏左边一列共用。 */
@Composable
internal fun SideNew(onNew: () -> Unit) {
    FootKey(
        onNew, "新对话", Modifier.size(44.dp), CircleShape, lift = 6.dp,
        face = Modifier
            .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFEFEFED))))
            .border(1.dp, Brush.verticalGradient(listOf(Color.White, Color.White.copy(alpha = .5f))), CircleShape),
    ) { SvgIcon(newIc, Color(0xFF1B1B19), 22.dp, stroke = 1.5f, modifier = Modifier.align(Alignment.Center)) }
}

/** 凹槽里的字和放大镜。 */
internal val GrooveInk: Color get() = Page.ink.copy(alpha = .64f)

/** 搜索框的凹槽（原型 17fghEpqmWBymYKcwAamgf 的「深凹」）：比底色深一层，上沿一道内阴影，下沿一线高光，像压进去的。侧栏底下和「全部对话」的底条共用。 */
internal fun Modifier.groove(shape: Shape): Modifier {
    val light = Skin.light
    val fill = if (Skin.frost) Color.Black.copy(alpha = .4f) else if (light) Skin.ink.copy(alpha = .12f) else Color(0xFF050505)
    val dark = if (light) Skin.ink else Color.Black
    val shine = Color.White.copy(alpha = if (light) .9f else .2f)
    return background(fill, shape)
        .drawWithCache {
            // 下沿那一线：整块减去往上挪 1dp 的自己
            val all = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
            val up = Path().apply { addPath(all, Offset(0f, -1.dp.toPx())) }
            val rim = Path().apply { op(all, up, PathOperation.Difference) }
            onDrawBehind { drawPath(rim, shine) }
        }
        .innerShadow(shape, Shadow(radius = 5.dp, color = dark.copy(alpha = if (light) .34f else .75f), offset = DpOffset(0.dp, 2.dp)))
}

/** 底栏的一颗：按下 100ms 缩到 .88、投影收紧；松手弹过头（1.10 → .96 → 1.02）再落定，共 550ms。[face] 画它的底，[lift] 是平时浮起的高度。 */
@Composable
private fun FootKey(onClick: () -> Unit, label: String, modifier: Modifier, shape: Shape, lift: Dp, face: Modifier, content: @Composable BoxScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) .88f else 1f,
        if (pressed) tween(100, easing = Curves.decel) else keyframes { durationMillis = 550; 1.1f at 192; .96f at 330; 1.02f at 440 },
        label = "footKey",
    )
    val up by animateDpAsState(if (pressed) lift * .3f else lift, tween(if (pressed) 100 else 220), label = "footLift")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                shadowElevation = up.toPx(); this.shape = shape; clip = true
                ambientShadowColor = Color.Black; spotShadowColor = Color.Black
            }
            .then(face)
            .clickable(source, null, onClickLabel = label, role = Role.Button, onClick = onClick),
        content = content,
    )
}

@Composable
internal fun MenuAction(text: String, danger: Boolean = false, onClick: () -> Unit) {
    Pressable(onClick, label = text) { pressed ->
        Txt(
            text, if (danger) Skin.danger else Page.ink, 12.sp,
            Modifier.background(veil(if (pressed) .12f else .06f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}
