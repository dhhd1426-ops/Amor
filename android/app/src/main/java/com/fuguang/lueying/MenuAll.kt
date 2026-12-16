package com.fuguang.lueying

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 多久以前：刚刚 / 5分钟前 / 3小时前 / 昨天 / 4天前 / 10月3日。 */
internal fun ago(t: Long, now: Long = System.currentTimeMillis()): String {
    val m = (now - t) / 60_000
    return when {
        m < 1 -> "刚刚"
        m < 60 -> "${m}分钟前"
        m < 24 * 60 -> "${m / 60}小时前"
        m < 48 * 60 -> "昨天"
        m < 7 * 24 * 60 -> "${m / (24 * 60)}天前"
        else -> java.text.SimpleDateFormat("M月d日", java.util.Locale.CHINA).format(java.util.Date(t))
    }
}

/** 字里命中的词标成杏色。 */
private val pickClose = Ic("M6 6l12 12M18 6L6 18")
private val pickTrash = Ic("M4.5 7h15M9.5 7V5h5v2M6.5 7l1 12.5h9l1-12.5M10 11v5M14 11v5")

private fun marked(text: String, q: String): AnnotatedString = buildAnnotatedString {
    if (q.isEmpty()) { append(text); return@buildAnnotatedString }
    var i = 0
    while (true) {
        val k = text.indexOf(q, i, ignoreCase = true)
        if (k < 0) { append(text.substring(i)); break }
        append(text.substring(i, k))
        pushStyle(SpanStyle(color = SideWarm)); append(text.substring(k, k + q.length)); pop()
        i = k + q.length
    }
}

private val pinIc = Ic("M9 4h6l-1 6 3 3H7l3-3zM12 13v7")
private val runIc = Ic("M20 12a8 8 0 1 1-4-6.9")
private val peopleIc = Ic("M3.5 19c.8-3.2 3-5 5.5-5s4.7 1.8 5.5 5M15.5 5.7a3.2 3.2 0 0 1 0 5.6M17.5 14.5c1.6.7 2.7 2.3 3.1 4.5", circles = listOf(floatArrayOf(9f, 8.5f, 3.2f)))
private val pickIc = Ic("M4 7l1.5 1.5L8 6M4 16l1.5 1.5L8 15M11.5 7.5H20M11.5 16.5H20")

/**
 * 侧栏铺满整屏的「全部对话 / 搜索」（原型 LnXTF6Swqfzztfc7AKrE5m）：上面是列表，搜索条在最底下贴着键盘。
 * 搜索条左边是筛选（全部 / 已置顶 / 她在回答，全部助理，选择），右边 × 回侧栏；标题和聊天内容都能搜，打了字还带出名字命中的项目。
 * 长按一条或筛选里点「选择」进入勾选（第 562 版，原型 LHXbC3gKDhR1L5HGLQcZSW）：每行左边的图标原地换成方框；
 * 底下那一条原地换成「× · 已选 n 项 · 全选 · 删除」。删除不先问，底下「删掉了 n 段对话 · 撤销」4 秒（ConvMenuLayer 那条，点空白就收）。
 * 最后一条被取消勾选、点 ×、按返回都退出勾选。侧栏里那几条最近对话的长按还是原来的小菜单（重命名、置顶、分享在那儿）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AllConvs(history: ConvStore, current: String?, busy: Boolean, onBack: () -> Unit, onOpen: (Conv) -> Unit, onProject: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selecting by remember { mutableStateOf(false) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    fun leave() { selecting = false; picked = emptySet() }
    fun toggle(id: String) { picked = if (id in picked) picked - id else picked + id; if (picked.isEmpty()) selecting = false }
    androidx.activity.compose.BackHandler(enabled = selecting) { leave() }
    // 默认只看现在这位助理的；筛选里勾「全部助理」看所有人的（点开别人的对话会换到她那边）
    var everyone by remember { mutableStateOf(false) }
    // 筛选：all 全部 / pin 已置顶 / run 她在回答
    var flt by remember { mutableStateOf("all") }
    var filterOpen by remember { mutableStateOf(false) }
    var filterShutAt by remember { mutableStateOf(0L) }
    val focus = remember { FocusRequester() }
    val focusOwner = androidx.compose.ui.platform.LocalFocusManager.current
    // 点「搜索」进来的一进来就叫键盘；点「显示更多」进来的不叫
    LaunchedEffect(Unit) { if (SideAll.focus) runCatching { focus.requestFocus() } }
    val key = q.trim()
    val rows = remember(key, everyone, flt, Memory.activeId, history.all.size, history.all.firstOrNull()?.updated, Chats.running.size, busy) {
        (if (everyone) history.visible() else history.of()).sortedByDescending { it.updated }
            .filter { c -> flt == "all" || (flt == "pin" && c.pinned) || (flt == "run" && Chats.isRunning(c.id)) }
            .mapNotNull { c ->
            if (key.isEmpty() || c.title.contains(key, true)) c to ""
            else c.msgs.firstOrNull { it.text.contains(key, true) }?.let { m ->
                // 内容里命中：带出命中处前后一小段
                val k = m.text.indexOf(key, ignoreCase = true)
                c to m.text.substring((k - 8).coerceAtLeast(0), (k + key.length + 16).coerceAtMost(m.text.length)).replace('\n', ' ')
            }
        }
    }
    val projs = if (key.isEmpty() || selecting) emptyList() else Projects.all.filter { it.name.contains(key, true) }
    val shownIds = rows.map { it.first.id }.distinct()
  Box(Modifier.fillMaxSize().padding(top = 22.dp)) {
    Column(Modifier.fillMaxSize()) {
        Txt(
            (when (flt) { "pin" -> "已置顶"; "run" -> "她在回答"; else -> "全部对话" }) + (if (everyone) " · 全部助理" else ""),
            if (Skin.id == Skin.DARK) Skin.muted else SideFaint, 13.5.sp, Modifier.padding(start = 22.dp, top = 6.dp, bottom = 4.dp), weight = FontWeight.SemiBold, maxLines = 1,
        )
        if (rows.isEmpty() && projs.isEmpty()) {
            Txt(if (key.isEmpty()) "这里还没有对话" else "没有找到「$key」", SideFaint, 13.5.sp, Modifier.fillMaxWidth().padding(top = 36.dp).padding(horizontal = 22.dp))
        }
        LazyColumn(Modifier.weight(1f).edgeFade(10.dp, 28.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 28.dp)) {
            items(rows.distinctBy { it.first.id }, key = { it.first.id }) { (c, hit) ->
                val on = c.id == current
                val src = remember { MutableInteractionSource() }
                val p by src.collectIsPressedAsState()
                val ticked = c.id in picked
                val boxed by animateFloatAsState(if (selecting) 1f else 0f, tween(200, easing = Curves.standard), label = "pickBox")
                val tick by animateFloatAsState(if (ticked) 1f else 0f, tween(180, easing = Curves.standard), label = "pickTick")
                Box(
                    Modifier.fillMaxWidth().combinedClickable(
                        src, null, onClickLabel = c.title,
                        onClick = { if (selecting) toggle(c.id) else onOpen(c) },
                        onLongClick = {
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            if (selecting) toggle(c.id) else { selecting = true; picked = setOf(c.id) }
                        },
                    ),
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (ticked) SideWarm.copy(alpha = .13f) else if (on && !selecting) SideWarm.copy(alpha = .13f) else if (p) veil(.07f) else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        val owner = if (everyone) Memory.get(c.who) else null
                        Box(Modifier.padding(top = 1.dp).size(20.dp), contentAlignment = Alignment.Center) {
                            // 平时是图标（或那位助理的头像），勾选时原地换成方框
                            Box(Modifier.graphicsLayer { alpha = 1f - boxed; val z = 1f - .4f * boxed; scaleX = z; scaleY = z }) {
                                if (owner != null) PersonaDot(owner, 19.dp)
                                else SvgIcon(convIcon(c), if (on) SideWarm else SideConvIco, 17.dp, stroke = 1.4f)
                            }
                            if (boxed > 0f) {
                                val edge = SideFaint; val fillC = SideWarm; val inkC = Skin.onAccent
                                androidx.compose.foundation.Canvas(Modifier.size(19.dp).graphicsLayer { alpha = boxed; val z = .6f + .4f * boxed; scaleX = z; scaleY = z }) {
                                    val r = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx())
                                    val w = 1.5.dp.toPx()
                                    drawRoundRect(edge.copy(alpha = edge.alpha * (1f - tick)), androidx.compose.ui.geometry.Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w), r, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                                    if (tick > 0f) {
                                        drawRoundRect(fillC.copy(alpha = tick), cornerRadius = r)
                                        val u = size.width / 19f
                                        val a = androidx.compose.ui.geometry.Offset(5f * u, 9.8f * u); val b = androidx.compose.ui.geometry.Offset(8.2f * u, 13f * u); val e = androidx.compose.ui.geometry.Offset(14f * u, 6.4f * u)
                                        val l1 = (b - a).getDistance(); val l2 = (e - b).getDistance(); val d = tick * (l1 + l2)
                                        val sw = 2.dp.toPx()
                                        drawLine(inkC, a, if (d < l1) a + (b - a) * (d / l1) else b, sw, androidx.compose.ui.graphics.StrokeCap.Round)
                                        if (d > l1) drawLine(inkC, b, b + (e - b) * ((d - l1) / l2), sw, androidx.compose.ui.graphics.StrokeCap.Round)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            androidx.compose.foundation.text.BasicText(
                                marked(c.title.ifBlank { "新对话" }, key), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = TextStyle(fontFamily = Sans, color = SideInk, fontSize = 15.sp, fontWeight = FontWeight.Normal),
                            )
                            val meta = ago(c.updated) + (if (Chats.isRunning(c.id)) " · 她在回答" else "")
                            androidx.compose.foundation.text.BasicText(
                                buildAnnotatedString { append(meta); if (hit.isNotEmpty()) { append(" · "); append(marked(hit, key)) } },
                                Modifier.padding(top = 3.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = TextStyle(fontFamily = Sans, color = SideFaint, fontSize = 12.sp),
                            )
                        }
                    }
                }
            }
            items(projs, key = { "p" + it.id }) { p -> SideHit(ProjIcons.proj, p.name, "项目") { onProject(p.id) } }
        }
        // 底下那一条：平时是「筛选 · 搜索框 · ×」，勾选时原地换成「× · 已选 n 项 · 全选 · 删除」
        AnimatedContent(selecting, transitionSpec = { fadeIn(tween(200, 60)) togetherWith fadeOut(tween(140)) }, label = "allBar") { sel ->
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!sel) {
                    ShellRound(FilterIc, "筛选", lit = filterOpen) {
                        // 键盘开着先收键盘，菜单跟着这一条一起落下去
                        if (!filterOpen && System.currentTimeMillis() - filterShutAt > 300) { focusOwner.clearFocus(); filterOpen = true }
                    }
                    Row(
                        Modifier.padding(horizontal = 10.dp).weight(1f).height(46.dp).background(ShellBlock, RoundedCornerShape(50)).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SvgIcon(SideIcons.search, Page.muted, 20.dp, stroke = 1.6f)
                        Spacer(Modifier.width(10.dp))
                        BasicTextField(
                            q, { q = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                            textStyle = TextStyle(fontFamily = Sans, color = Page.ink, fontSize = 16.sp), cursorBrush = SolidColor(SideWarm),
                            decorationBox = { inner -> Box { if (q.isEmpty()) Txt("搜索对话和项目", Page.muted, 16.sp, maxLines = 1); inner() } },
                        )
                    }
                    ShellRound(pickClose, "关闭搜索", onClick = onBack)
                } else {
                    ShellRound(pickClose, "退出选择") { leave() }
                    Txt("已选 ${picked.size} 项", Page.ink, 15.5.sp, Modifier.weight(1f).padding(start = 14.dp), weight = FontWeight.Medium, maxLines = 1)
                    val allOn = shownIds.isNotEmpty() && picked.containsAll(shownIds)
                    PressSurface(
                        { if (allOn) leave() else picked = picked + shownIds }, Modifier.height(36.dp),
                        fill = if (allOn) Page.ink else ShellBlock, pressedFill = if (allOn) Page.ink.copy(alpha = .85f) else ShellUp, pressScale = .95f, label = "全选",
                    ) { Txt("全选", if (allOn) Skin.onInk else Page.ink, 13.5.sp, Modifier.padding(horizontal = 14.dp), maxLines = 1) }
                    Spacer(Modifier.width(10.dp))
                    ShellRound(pickTrash, "删除", ink = Skin.danger, enabled = picked.isNotEmpty()) {
                        // 不先问：删掉，底下留 4 秒撤销
                        val gone = history.all.filter { it.id in picked }
                        if (gone.isNotEmpty()) {
                            val cur = gone.any { it.id == current }
                            gone.forEach { history.delete(it.id) }
                            if (cur) Chats.fresh()
                            ConvMenu.goneCurrent = if (cur) current else null
                            ConvMenu.gone = gone
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        }
                        leave()
                    }
                }
            }
        }
    }
    PopMenu(
        filterOpen && !selecting, { filterOpen = false; filterShutAt = System.currentTimeMillis() },
        Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 78.dp), androidx.compose.ui.graphics.TransformOrigin(0f, 1f),
        listOf(
            PopItem(SideIcons.chat, "全部", flt == "all") { flt = "all" },
            PopItem(pinIc, "已置顶", flt == "pin") { flt = "pin" },
            PopItem(runIc, "她在回答", flt == "run") { flt = "run" },
            null,
            PopItem(peopleIc, "全部助理", everyone) { everyone = !everyone },
            null,
            PopItem(pickIc, "选择") { focusOwner.clearFocus(); picked = emptySet(); selecting = true },
        ),
    )
  }
}
