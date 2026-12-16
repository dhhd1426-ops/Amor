package com.fuguang.lueying

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 沙箱的三处界面（原型 NsPY5j8vqmMswx6GZ11UyS）：
 * · 沙箱页（我的 › 功能 › 沙箱，照 Kelivo environment_pane.dart）：环境、运行前先问、环境预设、镜像、操作。
 * · 聊天里问你一声的小卡（照 SkillAskHost）：沙箱没装时「现在装吗」，跑命令前「可以吗」。
 * · 思考过程里沙箱那几步点开后的内容（照 workspace_tool_ui.dart）：命令和输出、文件名、代码、改动、图片。
 * 小组件用 MemKUi.kt 里现成的那套。
 */

/** 这几页用的 Lucide 图标（24 格，线宽 2），路径取自 lucide 原图。 */
internal object SbxI {
    val container = Ic("M22 7.7c0-.6-.4-1.2-.8-1.5l-6.3-3.9a1.72 1.72 0 0 0-1.7 0l-10.3 6c-.5.2-.9.8-.9 1.4v6.6c0 .5.4 1.2.8 1.5l6.3 3.9a1.72 1.72 0 0 0 1.7 0l10.3-6c.5-.3.9-1 .9-1.5ZM10 21.9V14L2.1 9.1M10 14l11.9-6.9M14 19.8v-8.1M18 17.5V9.4")
    val terminal = Ic("M4 17L10 11 4 5M12 19L20 19")
    val folderOpen = Ic("M6 14l1.5-2.9A2 2 0 0 1 9.24 10H20a2 2 0 0 1 1.94 2.5l-1.54 6a2 2 0 0 1-1.95 1.5H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h3.9a2 2 0 0 1 1.69.9l.81 1.2a2 2 0 0 0 1.67.9H18a2 2 0 0 1 2 2v2")
    val filePlus = Ic("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7ZM14 2v4a2 2 0 0 0 2 2h4M9 15h6M12 18v-6")
    val filePen = Ic("M12.5 22H18a2 2 0 0 0 2-2V7l-5-5H6a2 2 0 0 0-2 2v9.5M14 2v4a2 2 0 0 0 2 2h4M13.378 15.626a1 1 0 1 0-3.004-3.004l-5.01 5.012a2 2 0 0 0-.506.854l-.837 2.87a.5.5 0 0 0 .62.62l2.87-.837a2 2 0 0 0 .854-.506z")
    val fileText = Ic("M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7ZM14 2v4a2 2 0 0 0 2 2h4M10 9H8M16 13H8M16 17H8")
    val fileSearch = Ic("M14 2v4a2 2 0 0 0 2 2h4M4.268 21a2 2 0 0 0 1.727 1H18a2 2 0 0 0 2-2V7l-5-5H6a2 2 0 0 0-2 2v3M9 18l-1.5-1.5", listOf(floatArrayOf(5f, 14f, 3f)))
    val textSearch = Ic("M21 6H3M10 12H3M10 18H3M21 19l-1.9-1.9", listOf(floatArrayOf(17f, 15f, 3f)))
    val image = Ic("M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-14a2 2 0 0 1 2 -2zM21 15l-3.086-3.086a2 2 0 0 0-2.828 0L6 21", listOf(floatArrayOf(9f, 9f, 2f)))
    val download = Ic("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10L12 15 17 10M12 15L12 3")
    val shield = Ic("M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1zM9 12l2 2 4-4")
    val code = Ic("M16 18L22 12 16 6M8 6L2 12 8 18")
    val boxes = Ic("M2.97 12.92A2 2 0 0 0 2 14.63v3.24a2 2 0 0 0 .97 1.71l3 1.8a2 2 0 0 0 2.06 0L12 19v-5.5l-5-3-4.03 2.42ZM7 16.5l-4.74-2.85M7 16.5l5-3M7 16.5v5.17M12 13.5V19l3.97 2.38a2 2 0 0 0 2.06 0l3-1.8a2 2 0 0 0 .97-1.71v-3.24a2 2 0 0 0-.97-1.71L17 10.5l-5 3ZM17 16.5l-5-3M17 16.5l4.74-2.85M17 16.5v5.17M7.97 4.42A2 2 0 0 0 7 6.13v4.37l5 3 5-3V6.13a2 2 0 0 0-.97-1.71l-3-1.8a2 2 0 0 0-2.06 0l-3 1.8ZM12 8 7.26 5.15M12 8l4.74-2.85M12 13.5V8")
    val git = Ic("M6 3L6 15M18 9a9 9 0 0 1-9 9", listOf(floatArrayOf(18f, 6f, 3f), floatArrayOf(6f, 18f, 3f)))
    val key = Ic("M2.586 17.414A2 2 0 0 0 2 18.828V21a1 1 0 0 0 1 1h3a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h1a1 1 0 0 0 1-1v-1a1 1 0 0 1 1-1h.172a2 2 0 0 0 1.414-.586l.814-.814a6.5 6.5 0 1 0-4-4z", listOf(floatArrayOf(16.5f, 7.5f, 0.5f)))
    val globe = Ic("M12 2a14.5 14.5 0 0 0 0 20 14.5 14.5 0 0 0 0-20M2 12h20", listOf(floatArrayOf(12f, 12f, 10f)))
    val archive = Ic("M3 3h18a1 1 0 0 1 1 1v3a1 1 0 0 1 -1 1h-18a1 1 0 0 1 -1 -1v-3a1 1 0 0 1 1 -1zM4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8M10 12h4")
    val gauge = Ic("M12 14l4-4M3.34 19a10 10 0 1 1 17.32 0")
    val pack = Ic("M11 21.73a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73zM12 22V12M3.3 7l7.703 4.734a2 2 0 0 0 1.994 0L20.7 7M7.5 4.27l9 5.15")
    val braces = Ic("M8 3H7a2 2 0 0 0-2 2v5a2 2 0 0 1-2 2 2 2 0 0 1 2 2v5c0 1.1.9 2 2 2h1M16 21h1a2 2 0 0 0 2-2v-5c0-1.1.9-2 2-2a2 2 0 0 1-2-2V5a2 2 0 0 0-2-2h-1")
    val wrench = Ic("M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z")
    val rotate = Ic("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8M3 3v5h5")
    val trash = Ic("M3 6h18M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2M10 11L10 17M14 11L14 17")
    val arrowUp = Ic("M5 12l7-7 7 7M12 19V5")
    val arrowDown = Ic("M12 5v14M19 12l-7 7-7-7")
    val hardDrive = Ic("M22 12L2 12M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11zM6 16L6.01 16M10 16L10.01 16")

    fun tool(n: String): Ic = when (n) {
        SbxTools.SHELL -> terminal; SbxTools.READ -> fileText; SbxTools.VIEW -> image; SbxTools.WRITE -> filePlus
        SbxTools.EDIT -> filePen; SbxTools.LIST -> folderOpen; SbxTools.GLOB -> fileSearch; else -> textSearch
    }
    fun dep(k: String): Ic = when (k) { "python" -> code; "node" -> boxes; "git" -> git; "ssh" -> key; "network" -> globe; else -> archive }
    fun mirror(k: String): Ic = when (k) { "apt" -> pack; "pip" -> braces; else -> boxes }
}

private fun phaseZh(p: String) = when (p) { "downloading" -> "下载中"; "verifying" -> "校验中"; "extracting" -> "解压中"; "patching" -> "配置中"; "ready" -> "就绪"; else -> "未安装" }

private fun sizeZh(b: Long): String = if (b >= 1024L * 1024 * 1024) String.format(java.util.Locale.US, "%.2f GB", b / 1073741824.0) else (b / 1048576).toString() + " MB"

/* ---------- 沙箱页 ---------- */

/** nav = null：嵌在底部标签的「沙箱」页里（Shell.kt），不带页头，底下给标签栏让出位置。 */
@Composable
internal fun ColumnScope.SandboxScreen(compact: Boolean, nav: MineNav?) {
    if (nav != null) Title("沙箱", compact, onBack = { nav.back() })
    val tabs = if (nav == null) shellBottom() else 0.dp
    val st = Sbx.state
    val ready = st.phase == "ready"
    LaunchedEffect(ready) { if (ready) { Sbx.measure(); Sbx.refreshDeps() } }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.fillMaxSize().then(if (nav == null) Modifier.shellFade() else Modifier).verticalScroll(rememberScrollState()).padding(top = if (nav == null) 10.dp else 0.dp, bottom = 96.dp + tabs)) {
            MkLabel("环境")
            MkCard(pad = 0) {
                SbxRow(SbxI.container, "Ubuntu 24.04 (PRoot)", phaseZh(st.phase))
                AnimatedContent(
                    if (ready) 2 else if (st.phase == "none") 0 else 1,
                    transitionSpec = { fadeIn(tween(220, 60, MK.eoc)) togetherWith fadeOut(tween(120, easing = MK.eoc)) }, label = "sbxEnv",
                ) { kind ->
                    when (kind) {
                        0 -> Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 14.dp)) {
                            Txt("装一个 Ubuntu 系统，助理在里面跑命令、读写文件。需要 600 MB 空间。", MK.on(.62f), 13.sp, Modifier.padding(bottom = 12.dp), lineHeight = 19.sp)
                            MkTile("安装环境", SbxI.download, true, true, Modifier.fillMaxWidth()) { Sbx.install() }
                        }
                        1 -> Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp)) {
                            val now = Sbx.state
                            SbxBar(now.fraction)
                            Txt(now.note.ifEmpty { " " }, MK.on(.62f), 12.5.sp, Modifier.padding(top = 8.dp), maxLines = 1)
                            MkFold(now.phase == "downloading") {
                                Box(Modifier.padding(top = 12.dp)) { MkTile("取消", MKI.x, false, true, Modifier.fillMaxWidth()) { Sbx.cancel() } }
                            }
                        }
                        else -> Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                            SbxInfo("状态") {
                                Txt("已安装", MK.on(.9f), 13.5.sp, maxLines = 1)
                                Spacer(Modifier.width(6.dp))
                                SvgIcon(KI.check, K.acc, 15.dp, stroke = 2.4f)
                            }
                            SbxInfo("大小") { if (Sbx.sizeBytes < 0) MkSpinner(MK.on(.5f)) else Txt(sizeZh(Sbx.sizeBytes), MK.on(.9f), 13.5.sp, maxLines = 1) }
                            if (Sbx.installedAt > 0) SbxInfo("安装于") {
                                Txt(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(Sbx.installedAt)), MK.on(.9f), 13.5.sp, maxLines = 1)
                            }
                            SbxInfo("架构") { Txt(Sbx.ARCH + (if (Sbx.version.isEmpty()) "" else " · " + Sbx.version), MK.on(.9f), 13.5.sp, maxLines = 1) }
                        }
                    }
                }
            }
            if (st.error.isNotEmpty()) {
                Txt(st.error, MK.err, 13.sp, Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp), lineHeight = 19.sp)
                DiagBox(st.diag)
            }
            MkFold(ready) {
                Column {
                    MkCard(pad = 0) {
                        SbxRow(SbxI.shield, "运行命令前先问我", onClick = { Sbx.setAsk(!Sbx.askFirst) }) { MkSwitch(Sbx.askFirst, "运行命令前先问我") { Sbx.setAsk(it) } }
                    }
                    Spacer(Modifier.height(10.dp))
                    MkLabel("环境预设")
                    MkCard(pad = 0) {
                        Sbx.DEPS.forEachIndexed { i, d ->
                            if (i > 0) MkDivider(48.dp, 12.dp, 1.dp)
                            val s = Sbx.deps[d.key] ?: 0
                            SbxRow(SbxI.dep(d.key), d.title, onClick = if (s == 1) ({ Sbx.installDep(d.key) }) else null) {
                                AnimatedContent(s, transitionSpec = { fadeIn(tween(200, 40)) togetherWith fadeOut(tween(100)) }, label = "sbxDep") { v ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        when (v) {
                                            2 -> Txt("已安装", K.acc, 13.sp, maxLines = 1)
                                            3 -> { MkSpinner(MK.on(.5f)); Spacer(Modifier.width(8.dp)); Txt("正在安装…", MK.on(.62f), 13.sp, maxLines = 1) }
                                            1 -> Txt("未安装", MK.on(.5f), 13.sp, maxLines = 1)
                                            else -> MkSpinner(MK.on(.35f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    MkLabel("镜像")
                    MkCard(pad = 0) {
                        SbxRow(SbxI.gauge, "检测快速镜像", onClick = { Sbx.detect() }) { if (Sbx.mirrorBusy) MkSpinner(MK.on(.5f)) }
                        listOf("apt" to "APT", "pip" to "pip", "npm" to "npm").forEach { (cat, label) ->
                            MkDivider(48.dp, 12.dp, 1.dp)
                            SbxRow(SbxI.mirror(cat), label) {
                                val ms = Sbx.latency[cat]
                                Txt(Sbx.mirror(cat).name + (if (ms == null) "" else " · $ms ms"), MK.on(.62f), 13.sp, maxLines = 1)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    MkLabel("操作")
                    MkCard(pad = 0) {
                        SbxRow(SbxI.wrench, "修复", onClick = { Sbx.repair() }) {
                            when (Sbx.repairState) {
                                1 -> MkSpinner(MK.on(.5f))
                                2 -> Txt("已修复", K.acc, 13.sp, maxLines = 1)
                                3 -> Txt("没修好", MK.err, 13.sp, maxLines = 1)
                                else -> {}
                            }
                        }
                        MkDivider(48.dp, 12.dp, 1.dp)
                        SbxRow(SbxI.rotate, "检查更新", onClick = { Sbx.checkUpdate() }) {
                            when (Sbx.updateState) {
                                1 -> MkSpinner(MK.on(.5f))
                                2 -> if (Sbx.newer.isEmpty()) Txt("已是最新", MK.on(.62f), 13.sp, maxLines = 1) else Txt("更新到 " + Sbx.newer, K.acc, 13.sp, maxLines = 1)
                                else -> {}
                            }
                        }
                        MkDivider(48.dp, 12.dp, 1.dp)
                        SbxRow(SbxI.trash, "重置", red = true, onClick = {
                            Sbx.reset()
                            if (Sbx.undoable) MkUndo.show("沙箱已重置") { Sbx.undoReset() }
                        })
                    }
                }
            }
            if (Sbx.depError.isNotEmpty()) { Spacer(Modifier.height(4.dp)); DiagBox(Sbx.depError) }
        }
        MkUndoBar(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp + tabs))
    }
}

/** 一行：左边图标 20、标题 15、底下可带一行小字，右边放值、转圈或开关；能点的按下整行提亮。 */
@Composable
private fun SbxRow(icon: Ic, title: String, sub: String? = null, red: Boolean = false, onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(if (pressed && onClick != null) MK.on(.07f) else Color.Transparent, tween(if (pressed) 70 else 200, easing = MK.eoc), label = "sbxRow")
    val ink = if (red) MK.err else MK.on(.9f)
    Row(
        Modifier.fillMaxWidth().background(bg).then(if (onClick != null) Modifier.clickable(src, null, onClickLabel = title, role = Role.Button) { onClick() } else Modifier)
            .heightIn(min = 52.dp).padding(start = 14.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SvgIcon(icon, ink, 20.dp, stroke = 2f)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Txt(title, ink, 15.sp, weight = FontWeight.Medium, maxLines = 1)
            if (!sub.isNullOrEmpty()) Txt(sub, MK.on(.62f), 12.sp, Modifier.padding(top = 2.dp), maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
private fun SbxInfo(label: String, value: @Composable RowScope.() -> Unit) {
    MkDivider(14.dp, 12.dp, 1.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(label, MK.on(.62f), 13.5.sp, Modifier.weight(1f), maxLines = 1)
        value()
    }
}

@Composable
private fun SbxBar(fraction: Float) {
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(200, easing = MK.eoc), label = "sbxBar")
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(MK.on(.08f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(RoundedCornerShape(50)).background(K.acc))
    }
}

/* ---------- 聊天里问你一声 ---------- */

/** 思考那一行下面长出一张小卡。「去装」跳到沙箱页，装好回来这张卡自己收起，她接着做。 */
@Composable
internal fun SbxAskHost(compact: Boolean) {
    val cur = SbxTools.asking
    var last by remember { mutableStateOf<SbxAsk?>(null) }
    if (cur != null) last = cur
    val away = MineCard.open
    val ready = Sbx.ready
    LaunchedEffect(cur, ready, away) { if (cur != null && cur.kind == "install" && ready && !away) cur.answer.complete("ok") }
    AnimatedVisibility(
        cur != null,
        enter = fadeIn(tween(220)) + scaleIn(spring(dampingRatio = .82f, stiffness = 420f), initialScale = .94f, transformOrigin = TransformOrigin(0f, 0f)) +
            expandVertically(spring(dampingRatio = .9f, stiffness = 420f), expandFrom = Alignment.Top),
        exit = fadeOut(tween(160)) + shrinkVertically(tween(220, easing = Curves.accel), shrinkTowards = Alignment.Top),
    ) { last?.let { SbxAskCard(it, compact) } }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SbxAskCard(ask: SbxAsk, compact: Boolean) {
    Column(Modifier.padding(top = 8.dp, bottom = 4.dp).widthIn(max = 520.dp).fillMaxWidth()) {
        Txt(ask.text, Page.ink.copy(alpha = .9f), if (compact) 15.sp else 16.sp, lineHeight = if (compact) 26.sp else 28.sp)
        if (ask.kind == "install") {
            val st = Sbx.state
            Row(
                Modifier.padding(top = 10.dp).fillMaxWidth().background(veil(.06f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(32.dp).background(veil(.08f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { SvgIcon(SbxI.container, Page.ink, 18.dp, stroke = 1.8f) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Txt("Ubuntu 24.04", Page.ink, 13.5.sp, maxLines = 1)
                    Txt(if (Sbx.busy) phaseZh(st.phase) + " · " + (st.fraction * 100).toInt() + "%" else "需要 600 MB 空间", Page.muted, 11.sp, Modifier.padding(top = 2.dp), maxLines = 1)
                }
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CardButton(0, BtnTone.Primary, "去装", { Sbx.show() }, Modifier.widthIn(min = 92.dp)) { _, ink -> Txt("去装", ink, 13.5.sp, Modifier.padding(horizontal = 14.dp)) }
                CardButton(0, BtnTone.Quiet, "先不用", { ask.answer.complete("no") }, Modifier.widthIn(min = 92.dp)) { _, ink -> Txt("先不用", ink, 13.5.sp, Modifier.padding(horizontal = 14.dp)) }
            }
        } else if (ask.kind == "peer") {
            // 动别的助理的记忆之前问你（PeerMem，原型 3cDu77pbDsHpHSB648z2fN）：要动的是谁的记忆，同意 / 先不要
            Row(
                Modifier.padding(top = 10.dp).fillMaxWidth().background(veil(.06f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(32.dp).background(veil(.08f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) { SvgIcon(PeerMem.book, Page.ink, 18.dp, stroke = 1.8f) }
                Spacer(Modifier.width(10.dp))
                Txt(ask.command, Page.ink, 13.5.sp, Modifier.weight(1f), maxLines = 1)
            }
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CardButton(0, BtnTone.Primary, "同意", { ask.answer.complete("ok") }, Modifier.widthIn(min = 92.dp)) { _, ink -> Txt("同意", ink, 13.5.sp, Modifier.padding(horizontal = 14.dp)) }
                CardButton(0, BtnTone.Quiet, "先不要", { ask.answer.complete("no") }, Modifier.widthIn(min = 92.dp)) { _, ink -> Txt("先不要", ink, 13.5.sp, Modifier.padding(horizontal = 14.dp)) }
            }
        } else {
            Row(
                Modifier.padding(top = 10.dp).fillMaxWidth().background(veil(.06f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                SvgIcon(SbxI.terminal, Page.muted, 16.dp, stroke = 1.8f, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.width(10.dp))
                Txt(ask.command.take(800), Page.ink, 13.sp, Modifier.weight(1f), lineHeight = 20.sp, family = FontFamily.Monospace, maxLines = 8)
            }
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardButton(0, BtnTone.Primary, "可以", { ask.answer.complete("ok") }, Modifier.widthIn(min = 92.dp)) { _, ink -> Txt("可以", ink, 13.5.sp, Modifier.padding(horizontal = 14.dp)) }
                CardButton(0, BtnTone.Quiet, "先不要", { ask.answer.complete("no") }, Modifier.widthIn(min = 92.dp)) { _, ink -> Txt("先不要", ink, 13.5.sp, Modifier.padding(horizontal = 14.dp)) }
                CardButton(0, BtnTone.Quiet, "这段对话都不用问", { ask.answer.complete("all") }) { _, ink -> Txt("这段对话都不用问", ink, 13.5.sp, Modifier.padding(horizontal = 14.dp)) }
            }
        }
    }
}

/* ---------- 思考过程里的一步 ---------- */

private val SbxStep.hasBody: Boolean get() = cmd.isNotEmpty() || out.isNotEmpty() || files.isNotEmpty() || code.isNotEmpty() || diff.isNotEmpty() || img.isNotEmpty()

/** ThinkTrail 问：这一步是不是沙箱的、点开有没有内容。 */
internal fun sbxStep(tool: String?, detail: String): SbxStep? = if (tool != null && (tool in SbxTools.names || tool in PeerMem.names)) SbxStep.decode(detail) else null
internal fun sbxHasBody(s: SbxStep): Boolean = s.hasBody

private val sbxGreen: Color get() = if (Skin.light) Color(0xFF1F7A45) else Color(0xFF8FD6A8)

@Composable
private fun SbxBox(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Skin.workFill), content = content)
}

@Composable
internal fun SbxStepBody(s: SbxStep) {
    Column {
        if (s.files.isNotEmpty()) SbxChips(s)
        if (s.cmd.isNotEmpty() || s.out.isNotEmpty()) SbxBox {
            Column(Modifier.padding(12.dp)) {
                if (s.cmd.isNotEmpty()) Txt("$ " + s.cmd.take(1200), Page.muted, 12.5.sp, lineHeight = 19.sp, family = FontFamily.Monospace)
                if (s.out.isNotEmpty()) Txt(s.out, Page.ink.copy(alpha = .86f), 12.5.sp, Modifier.padding(top = if (s.cmd.isEmpty()) 0.dp else 6.dp), lineHeight = 19.sp, family = FontFamily.Monospace)
            }
        }
        if (s.code.isNotEmpty()) SbxBox { Txt(s.code, Page.ink.copy(alpha = .86f), 12.5.sp, Modifier.padding(12.dp), lineHeight = 19.sp, family = FontFamily.Monospace, maxLines = 60) }
        if (s.diff.isNotEmpty()) SbxBox {
            Column(Modifier.padding(vertical = 8.dp)) {
                s.diff.split('\n').forEach { line ->
                    val k = line.firstOrNull() ?: ' '
                    val tone = when (k) { '+' -> sbxGreen; '-' -> Skin.danger; else -> Color.Transparent }
                    Txt(
                        if (k == '⋯') "⋯" else line, if (k == '+') sbxGreen else if (k == '-') Skin.danger else if (k == '⋯') Page.muted else Page.ink.copy(alpha = .8f), 12.5.sp,
                        Modifier.fillMaxWidth().background(if (tone == Color.Transparent) tone else tone.copy(alpha = .1f)).padding(horizontal = 12.dp, vertical = 1.dp),
                        lineHeight = 19.sp, family = FontFamily.Monospace,
                    )
                }
            }
        }
        if (s.img.isNotEmpty()) SbxThumb(s.img)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SbxChips(s: SbxStep) {
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        s.files.forEach { f ->
            Row(Modifier.clip(RoundedCornerShape(8.dp)).background(veil(.06f)).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                SvgIcon(if (f.endsWith("/")) SbxI.folderOpen else SbxI.fileText, Page.muted, 13.dp, stroke = 1.8f)
                Spacer(Modifier.width(5.dp))
                Txt(f.trimEnd('/').take(40), Page.ink.copy(alpha = .86f), 12.sp, maxLines = 1)
            }
        }
        if (s.more > 0) Txt("+" + s.more, Page.muted, 12.sp, Modifier.clip(RoundedCornerShape(8.dp)).background(veil(.06f)).padding(horizontal = 8.dp, vertical = 5.dp), maxLines = 1)
    }
}

/** 她看的那张图：后台解码，缩到 960 宽以内。文件后来被删了就什么都不画。 */
@Composable
private fun SbxThumb(path: String) {
    val img by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(path, o)
                var sample = 1
                while (o.outWidth / (sample * 2) >= 960) sample *= 2
                android.graphics.BitmapFactory.decodeFile(path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    img?.let {
        Image(it, null, Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White), contentScale = ContentScale.FillWidth)
    }
}
