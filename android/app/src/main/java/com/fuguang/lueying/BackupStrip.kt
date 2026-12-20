package com.fuguang.lueying

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val warm: Color get() = Skin.accent
private val bad: Color get() = Skin.danger
private val stripFill: Color get() = Skin.pop
private val down = Ic("M12 4v10M8 10.5l4 4 4-4M5 16.5v2.5h14v-2.5")
private val doc = Ic("M6 4h8l4 4v12H6ZM14 4v4h4M9 13h6M9 16.5h4")
private val box = Ic("M4 8l8-4 8 4v8l-8 4-8-4ZM4 8l8 4 8-4M12 12v8")
private val up = Ic("M12 20V10M8 13.5l4-4 4 4M5 5h14")
private val chevron = Ic("M9.5 6l6 6-6 6")

/** 光点能飞出长条的余量。 */
private val SPILL_TOP = 90.dp
private val SPILL_SIDE = 24.dp

private sealed interface Phase {
    object Choose : Phase
    data class Work(val pack: Boolean, val step: Int) : Phase
    data class Done(val pack: Boolean, val r: Backup.Result) : Phase
    data class Fail(val pack: Boolean, val why: String) : Phase
    /** 恢复：正在看选中的那份备份。 */
    object Reading : Phase
    /** 恢复：看完了，等你点「恢复并重启」。 */
    data class Confirm(val s: Backup.Staged) : Phase
    /** 恢复：这份读不了。 */
    data class Bad(val why: String, val diag: String = "") : Phase
    /** 选的是单独导出的一位助理（OnePack.kt）：看完了，等你定；正在放；放好了。都不用重启。 */
    data class One(val s: Backup.Staged, val who: OnePack.Info) : Phase
    data class OneWork(val who: OnePack.Info, val step: Int) : Phase
    data class OneDone(val who: OnePack.Info, val undo: OnePack.Undo) : Phase
}

/**
 * 「我的」卡片里的「备份」行。点一下，从这一行上方长出一条和它一样宽的扁长条：左「备份数据」右「打包」。
 * 选一块：另一块退开，换成一行进度圈 + 步骤字 → 走满画出 ✓、轻弹，停一拍杏色光点迸开、轻震 → 写「存在 下载/Amor」+「发给… / 好」。
 * 点「好」或空白：长条缩回这一行，副标题换成「刚刚备份 · 3.8 MB」。
 * 选的要是单独导出的一位助理：她不在就「导入」，她还在就「两个都留 / 换成这份」，当场放好，能撤销、能去看看（原型 Lqt555doLUmf8tmrK2CD3R）。
 * 第三格「恢复」（第 561 版，原型 Sd6NmbsWgxfupqEukqnAet）：选一份 .fgly 或打包的 .zip → 读出是哪天的、多大 →「恢复并重启」（Backup.stage / commit）。
 */
@Composable
internal fun BackupRow(i: Int, t: Float, flat: Boolean = false, /** 导入一位助理后「去看看」：去助理列表。 */ onSee: () -> Unit = {}) {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val shown = remember { MutableTransitionState(false) }
    var phase by remember { mutableStateOf<Phase>(Phase.Choose) }
    var line by remember { mutableStateOf(if (FgApp.restored) "已恢复到选的那份备份" else Backup.lastLine()) }
    var sizes by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var rowW by remember { mutableStateOf(0) }
    val working = phase is Phase.Work || phase is Phase.Reading || phase is Phase.OneWork

    fun close() { if (!working) { if (phase is Phase.Confirm || phase is Phase.One) Backup.discard(ctx); shown.targetState = false } }
    // 恢复：系统的文件选择（.fgly 没有专门的类型，所以什么文件都让选，选错了读的时候会说）
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            phase = Phase.Reading
            scope.launch {
                delay(300)
                phase = runCatching { val s = Backup.stage(ctx, uri); s.one?.let { Phase.One(s, it) } ?: Phase.Confirm(s) }.getOrElse { e ->
                    if (e is Backup.NotBackup) Phase.Bad("这不是 Amor 的备份") else Phase.Bad("读不了：${e.message?.take(18) ?: "出了点问题"}", OnePack.diag("读备份", e))
                }
                if (phase is Phase.Bad) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }
    // 收回去以后再换副标题、复位
    LaunchedEffect(shown.isIdle, shown.currentState) {
        if (shown.isIdle && !shown.currentState) { line = Backup.lastLine(); phase = Phase.Choose }
    }
    fun start(kind: Int) {
        if (kind == 2) { runCatching { pick.launch(arrayOf("*/*")) }; return }
        val pack = kind == 1
        phase = Phase.Work(pack, -1)
        scope.launch {
            delay(380)
            var last = System.currentTimeMillis()
            phase = runCatching {
                val r = Backup.run(ctx, pack) { s ->
                    // 每一步至少停一会儿，让人看得见
                    val gap = System.currentTimeMillis() - last
                    if (gap < 420) delay(420 - gap)
                    last = System.currentTimeMillis()
                    phase = Phase.Work(pack, s)
                }
                delay(260)
                Phase.Done(pack, r)
            }.getOrElse { e ->
                Phase.Fail(pack, if (e is Backup.NoRoom) "空间不够，还差 ${Backup.mb(e.short)}" else "没存成：${e.message?.take(18) ?: "出了点问题"}")
            }
            if (phase is Phase.Fail) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    // 把选中的这位放进来：她还在时 both = 两个都留，否则换成这份
    fun bring(p: Phase.One, both: Boolean) {
        phase = Phase.OneWork(p.who, 0)
        scope.launch {
            delay(420)
            phase = runCatching {
                val u = OnePack.bring(ctx, p.who, both) { phase = Phase.OneWork(p.who, 1); delay(420) }
                Phase.OneDone(p.who, u)
            }.getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e; Backup.discard(ctx); Phase.Bad("没放进来：${e.message?.take(24) ?: "出了点问题"}", OnePack.diag("导入 ${p.who.name}", e)) }
            if (phase is Phase.Bad) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    Box(Modifier.onSizeChanged { rowW = it.width }) {
        MineRow(i, t, "备份", "", {
            if (shown.targetState) close()
            else { shown.targetState = true; scope.launch { sizes = Backup.sizes(ctx) } }
        }, glyph = { if (flat) SvgIcon(down, SideIco, 21.dp, stroke = 1.6f) else SvgIcon(down, warm, 19.dp) }, flat = flat, subSlot = {
            // 副标题换字时交叉过渡（收回以后才换成「刚刚备份」）
            AnimatedContent(
                line,
                transitionSpec = { (fadeIn(tween(260, 60)) + slideInVertically(tween(300, 60, Curves.standard)) { it / 2 }) togetherWith (fadeOut(tween(140)) + slideOutVertically(tween(160)) { -it / 2 }) },
                label = "line",
            ) { Txt(it, if (it.startsWith("刚刚")) warm else Page.muted, 12.sp, maxLines = 1) }
        }) {
            if (!flat) SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }

        if (shown.currentState || shown.targetState) {
            val d = LocalDensity.current
            val spillTop = with(d) { SPILL_TOP.roundToPx() }
            val spillSide = with(d) { SPILL_SIDE.roundToPx() }
            val gap = with(d) { 8.dp.roundToPx() }
            Popup(
                popupPositionProvider = remember(spillTop, spillSide, gap) {
                    object : PopupPositionProvider {
                        override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                            IntOffset(anchorBounds.left - spillSide, anchorBounds.top - popupContentSize.height - gap)
                    }
                },
                onDismissRequest = { close() },
                properties = PopupProperties(focusable = true, clippingEnabled = false),
            ) {
                BackupStrip(shown, phase, sizes, with(d) { rowW.toDp() }, onPick = ::start, onClose = ::close, onAgain = { if (phase is Phase.Confirm || phase is Phase.One) Backup.discard(ctx); phase = Phase.Choose }, onShare = { r -> Backup.share(ctx, r) }, onRestore = { Backup.commit(ctx) },
                    onOne = { both -> (phase as? Phase.One)?.let { bring(it, both) } },
                    onUndo = { u ->
                        runCatching { OnePack.undo(u) }.onSuccess { shown.targetState = false }
                            .onFailure { e -> phase = Phase.Bad("没撤销成：${e.message?.take(24) ?: "出了点问题"}", OnePack.diag("撤销导入 ${u.name}", e)) }
                    },
                    onSee = { u -> OnePack.lit = u.id; shown.targetState = false; onSee() })
            }
        }
    }
}

@Composable
private fun BackupStrip(
    shown: MutableTransitionState<Boolean>, phase: Phase, sizes: Pair<Long, Long>?, width: androidx.compose.ui.unit.Dp,
    onPick: (Int) -> Unit, onClose: () -> Unit, onAgain: () -> Unit, onShare: (Backup.Result) -> Unit, onRestore: () -> Unit,
    onOne: (Boolean) -> Unit, onUndo: (OnePack.Undo) -> Unit, onSee: (OnePack.Undo) -> Unit,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var burstAt by remember { mutableStateOf<Offset?>(null) }
    Box(Modifier.width(width + SPILL_SIDE * 2).onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
        Column(Modifier.padding(start = SPILL_SIDE, end = SPILL_SIDE, top = SPILL_TOP)) {
            AnimatedVisibility(
                shown,
                enter = fadeIn(tween(200)) + scaleIn(spring(dampingRatio = .72f, stiffness = 520f), .94f, TransformOrigin(.5f, 1f)),
                exit = fadeOut(tween(140, easing = Curves.accel)) + scaleOut(tween(200, easing = Curves.accel), .94f, TransformOrigin(.5f, 1f)),
            ) {
                Column(Modifier.fillMaxWidth().background(stripFill, RoundedCornerShape(20.dp)).padding(6.dp).animateContentSize(spring(dampingRatio = .9f, stiffness = 500f))) {
                    AnimatedContent(
                        phase is Phase.Choose,
                        transitionSpec = { (fadeIn(tween(240, 120)) + slideInVertically(tween(280, 120, Curves.standard)) { it / 6 }) togetherWith fadeOut(tween(150, easing = Curves.accel)) },
                        label = "strip",
                    ) { choosing ->
                        if (choosing) Tiles(sizes, onPick)
                        else WorkLine(phase, onCheck = { burstAt = it - origin })
                    }
                    val end = phase is Phase.Done || phase is Phase.Fail || phase is Phase.Confirm || phase is Phase.Bad || phase is Phase.One || phase is Phase.OneDone
                    if (phase is Phase.Bad && phase.diag.isNotEmpty()) Column(Modifier.padding(top = 6.dp)) { DiagBox(phase.diag) }
                    AnimatedVisibility(end, enter = fadeIn(tween(260, 160)) + expandVertically(tween(280, 80, Curves.standard)), exit = fadeOut(tween(120))) {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            when (phase) {
                                is Phase.Done -> { Pill("发给…", false, Modifier.weight(1f)) { onShare(phase.r) }; Pill("好", true, Modifier.weight(1f), onClose) }
                                is Phase.Fail -> { Pill("算了", false, Modifier.weight(1f), onClose); Pill("再试一次", true, Modifier.weight(1f), onAgain) }
                                is Phase.Confirm -> { Pill("不了", false, Modifier.weight(1f), onAgain); Pill("恢复并重启", true, Modifier.weight(1f), onRestore) }
                                is Phase.One ->
                                    if (phase.who.here) { Pill("两个都留", false, Modifier.weight(1f)) { onOne(true) }; Pill("换成这份", true, Modifier.weight(1f)) { onOne(false) } }
                                    else { Pill("不了", false, Modifier.weight(1f), onAgain); Pill("导入", true, Modifier.weight(1f)) { onOne(false) } }
                                is Phase.OneDone -> { Pill("撤销", false, Modifier.weight(1f)) { onUndo(phase.undo) }; Pill("去看看", true, Modifier.weight(1f)) { onSee(phase.undo) } }
                                is Phase.Bad -> { Pill("算了", false, Modifier.weight(1f), onClose); Pill("换一份", true, Modifier.weight(1f), onAgain) }
                                else -> {}
                            }
                        }
                    }
                }
            }
        }
        burstAt?.let { Burst(it, Modifier.matchParentSize()) { burstAt = null } }
    }
}

@Composable
private fun Tiles(sizes: Pair<Long, Long>?, onPick: (Int) -> Unit) {
    // 0 备份数据、1 打包、2 恢复。前两个点了另外的退开再开工；恢复是去选文件，不退开（取消选择回来还是这三格）
    var picked by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(picked) { picked?.let { delay(200); onPick(it) } }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0, 1, 2).forEach { k ->
            val gone by animateFloatAsState(if (picked != null && picked != k) 1f else 0f, tween(200, easing = Curves.standard), label = "gone")
            val name = when (k) { 0 -> "备份数据"; 1 -> "打包"; else -> "恢复" }
            PressSurface(
                { if (picked == null) { if (k == 2) onPick(2) else picked = k } },
                Modifier.weight(1f).graphicsLayer { alpha = 1f - gone; scaleX = 1f - .06f * gone; scaleY = 1f - .06f * gone },
                shape = RoundedCornerShape(15.dp),
                fill = if (picked == k) warm.copy(alpha = .14f) else veil(.05f),
                pressedFill = veil(.09f),
                pressScale = .97f,
                label = when (k) { 0 -> "备份数据"; 1 -> "打包：备份数据加上安装包"; else -> "恢复：选一份备份换进来" },
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(when (k) { 0 -> doc; 1 -> box; else -> up }, 28)
                    Spacer(Modifier.width(7.dp))
                    Column {
                        Txt(name, Page.ink, 13.5.sp, maxLines = 1)
                        Txt(if (k == 2) "选一份" else sizes?.let { Backup.mb(if (k == 1) it.second else it.first) } ?: "……", Page.muted.copy(alpha = .62f), 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun Glyph(icon: Ic, side: Int = 32) {
    Box(Modifier.size(side.dp).background(warm.copy(alpha = .12f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { SvgIcon(icon, warm, 17.dp) }
}

/** 进行中的那一行：图标、标题、步骤字，右边进度圈 → ✓ 或红圈。 */
@Composable
private fun WorkLine(phase: Phase, onCheck: (Offset) -> Unit) {
    val pack = when (phase) { is Phase.Work -> phase.pack; is Phase.Done -> phase.pack; is Phase.Fail -> phase.pack; else -> false }
    val steps = if (pack) listOf("整理对话和记忆", "打包作品", "写入安装包", "存进下载") else listOf("整理对话和记忆", "打包作品", "存进下载")
    val (title, sub) = when (phase) {
        is Phase.Done -> (if (pack) "打包好了" else "备份好了") to "存在 下载/${Backup.FOLDER}"
        is Phase.Fail -> "没存成" to phase.why
        is Phase.Work -> (if (pack) "打包" else "备份数据") to (if (phase.step < 0) "准备中" else steps[(phase.step + 1).coerceAtMost(steps.lastIndex)])
        is Phase.Reading -> "正在看这份备份" to "稍等"
        is Phase.Confirm -> {
            val day = if (phase.s.at > 0) java.text.SimpleDateFormat("M月d日 HH:mm", java.util.Locale.CHINA).format(java.util.Date(phase.s.at)) + " 的备份" else "这份备份"
            "$day · ${Backup.mb(phase.s.bytes)}" to "恢复后，这台手机上现在的内容会被换掉"
        }
        is Phase.Bad -> "读不了" to phase.why
        is Phase.One -> {
            val day = if (phase.s.at > 0) " · " + java.text.SimpleDateFormat("M月d日 HH:mm", java.util.Locale.CHINA).format(java.util.Date(phase.s.at)) else ""
            phase.who.name + day to phase.who.sub
        }
        is Phase.OneWork -> "导入 ${phase.who.name}" to (if (phase.step == 0) "放回照片和作品" else "放回对话和记忆")
        is Phase.OneDone -> (if (phase.undo.swapped) "已换成这份 ${phase.undo.name}" else "${phase.undo.name} 回来了") to phase.who.sub
        else -> "" to ""
    }
    val restoring = phase is Phase.Reading || phase is Phase.Confirm || phase is Phase.Bad
    val failed = phase is Phase.Fail || phase is Phase.Bad
    val frac = when (phase) { is Phase.Work -> (phase.step + 1f) / steps.size; is Phase.Reading -> .5f; is Phase.OneWork -> .4f + .5f * phase.step; is Phase.Fail, is Phase.Bad -> .55f; else -> 1f }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(failed) {
        if (failed) shake.animateTo(0f, keyframes { durationMillis = 360; -5f at 70; 4f at 160; -2f at 250; 0f at 360 })
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).graphicsLayer { translationX = shake.value * density }.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val who = when (phase) { is Phase.One -> phase.who.name; is Phase.OneWork -> phase.who.name; is Phase.OneDone -> phase.who.name; else -> null }
        if (who != null) Initial(who, 32.dp) else Glyph(if (restoring) up else if (pack) box else doc)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            AnimatedContent(title, transitionSpec = { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(120)) }, label = "t") { Txt(it, Page.ink, 14.sp, maxLines = 1) }
            AnimatedContent(
                sub,
                transitionSpec = { (fadeIn(tween(240, 60)) + slideInVertically(tween(280, 60, Curves.standard)) { it / 2 }) togetherWith (fadeOut(tween(130)) + slideOutVertically(tween(160)) { -it / 2 }) },
                label = "s",
            ) { Txt(it, Page.muted, 11.5.sp, maxLines = 2) }
        }
        Spacer(Modifier.width(8.dp))
        if (phase !is Phase.One) Ring(frac, phase is Phase.Done || phase is Phase.OneDone, failed, onCheck)
    }
}

/** 进度圈：转到 frac；完成时圈淡去、一笔画出 ✓、整颗轻弹，停一拍再报光点的位置。 */
@Composable
private fun Ring(frac: Float, done: Boolean, failed: Boolean, onCheck: (Offset) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val arc by animateFloatAsState(frac, tween(380, easing = Curves.standard), label = "arc")
    val ringA by animateFloatAsState(if (done) 0f else 1f, tween(180), label = "ringA")
    val tick = remember { Animatable(0f) }
    val pop = remember { Animatable(1f) }
    var center by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(done) {
        if (!done) return@LaunchedEffect
        launch { pop.snapTo(.86f); pop.animateTo(1f, spring(dampingRatio = .38f, stiffness = 520f)) }
        tick.animateTo(1f, tween(240, easing = Curves.decel))
        delay(120)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onCheck(center)
    }
    val color = if (failed) bad else warm
    Canvas(Modifier.size(32.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.onGloballyPositioned { center = it.boundsInRoot().center }) {
        val w = 2.dp.toPx()
        val r = size.minDimension / 2 - w
        drawCircle(color.copy(alpha = .16f * ringA), r, style = Stroke(w))
        drawArc(color.copy(alpha = ringA), -90f, 360f * arc, false, topLeft = Offset(w, w), size = androidx.compose.ui.geometry.Size(r * 2, r * 2), style = Stroke(w, cap = StrokeCap.Round))
        if (tick.value > 0f) {
            val s = size.minDimension / 32f
            val a = Offset(10.5f * s, 16.5f * s); val b = Offset(14.5f * s, 20.5f * s); val c = Offset(22f * s, 12f * s)
            val l1 = (b - a).getDistance(); val l2 = (c - b).getDistance(); val p = tick.value * (l1 + l2)
            val st = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(warm, a, if (p < l1) a + (b - a) * (p / l1) else b, st.width, StrokeCap.Round)
            if (p > l1) drawLine(warm, b, b + (c - b) * ((p - l1) / l2), st.width, StrokeCap.Round)
        }
    }
}

@Composable
private fun Pill(text: String, main: Boolean, modifier: Modifier, onClick: () -> Unit) {
    PressSurface(onClick, modifier.height(38.dp), fill = if (main) warm else veil(.07f), pressedFill = if (main) warm.copy(alpha = .85f) else veil(.12f), pressScale = .96f, label = text) {
        Txt(text, if (main) Skin.onAccent else Page.ink.copy(alpha = .86f), 13.5.sp)
    }
}

/* ---------- 单独导出（助理列表底下那一条） ---------- */

/** 导出进行到哪：[name] 是谁或几位；step 0 对话和记忆、1 照片和作品、2 存进下载。 */
internal sealed interface ExportPhase {
    val name: String
    data class Work(override val name: String, val step: Int) : ExportPhase
    data class Done(override val name: String, val files: List<Backup.Result>) : ExportPhase
    data class Fail(override val name: String, val why: String, val diag: String) : ExportPhase
}

/** 助理列表里点了导出：从底下浮出一条，进度圈 → ✓ 迸光点 →「发给… / 好」；没存成给诊断框。null = 收着。 */
@Composable
internal fun ExportStrip(phase: ExportPhase?, modifier: Modifier, onShare: (List<Backup.Result>) -> Unit, onAgain: () -> Unit, onClose: () -> Unit) {
    var kept by remember { mutableStateOf<ExportPhase?>(null) }
    if (phase != null) kept = phase
    AnimatedVisibility(
        phase != null, modifier,
        enter = slideInVertically(spring(dampingRatio = .806f, stiffness = 260f)) { it } + fadeIn(tween(200)),
        exit = slideOutVertically(tween(240, easing = Curves.accel)) { it } + fadeOut(tween(180)),
    ) {
        val p = kept ?: return@AnimatedVisibility
        var origin by remember { mutableStateOf(Offset.Zero) }
        var burstAt by remember { mutableStateOf<Offset?>(null) }
        Box(Modifier.onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
            Column(Modifier.fillMaxWidth().background(stripFill, RoundedCornerShape(20.dp)).padding(6.dp).animateContentSize(spring(dampingRatio = .9f, stiffness = 500f))) {
                Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Initial(p.name, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    val (title, sub) = when (p) {
                        is ExportPhase.Work -> "导出 ${p.name}" to listOf("整理对话和记忆", "带上照片和作品", "存进下载")[p.step.coerceIn(0, 2)]
                        is ExportPhase.Done -> "导出好了" to "下载/${Backup.FOLDER} · ${Backup.mb(p.files.sumOf { it.bytes })}"
                        is ExportPhase.Fail -> "没存成" to p.why
                    }
                    Column(Modifier.weight(1f)) {
                        Txt(title, Page.ink, 14.sp, maxLines = 1)
                        AnimatedContent(
                            sub,
                            transitionSpec = { (fadeIn(tween(240, 60)) + slideInVertically(tween(280, 60, Curves.standard)) { it / 2 }) togetherWith (fadeOut(tween(130)) + slideOutVertically(tween(160)) { -it / 2 }) },
                            label = "exportSub",
                        ) { Txt(it, Page.muted, 11.5.sp, maxLines = 2) }
                    }
                    Spacer(Modifier.width(8.dp))
                    Ring(if (p is ExportPhase.Work) (p.step + 1) / 3f else if (p is ExportPhase.Fail) .55f else 1f, p is ExportPhase.Done, p is ExportPhase.Fail) { burstAt = it - origin }
                }
                if (p is ExportPhase.Fail) Column(Modifier.padding(top = 6.dp)) { DiagBox(p.diag) }
                if (p !is ExportPhase.Work) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (p is ExportPhase.Done) { Pill("发给…", false, Modifier.weight(1f)) { onShare(p.files) }; Pill("好", true, Modifier.weight(1f), onClose) }
                    else { Pill("算了", false, Modifier.weight(1f), onClose); Pill("再试一次", true, Modifier.weight(1f), onAgain) }
                }
            }
            burstAt?.let { Burst(it, Modifier.matchParentSize()) { burstAt = null } }
        }
    }
}
