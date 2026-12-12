package com.fuguang.lueying

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * 找书下书的界面（原型 UszjP239qkLVSxij68q4ni）：
 * 聊天里的下载卡（bk:）、书源卡（bs:），书源页（已装 / 仓库，右上「＋」导入）。
 * 书源页是自己登记的一层弹层；导入那层用全 App 共用的 AppSheet，叠在书源页上面。
 */

private val PulseIcon = Ic("M3 12h4l2.5-6 4 12 2.5-6h5")
private val BanIcon = Ic("M6.5 17.5l11-11", circles = listOf(floatArrayOf(12f, 12f, 8f)))
private val TrashIcon = Ic("M5 7h14M10 7V5h4v2M7 7l1 12h8l1-12")
private val BookIcon = Ic("M5 4.5h3.5v15H5zM10.5 4.5H14v15h-3.5zM16 5.6l3.3-.9 3.2 14.1-3.3.9z")

/** 下载卡：封面、书名、「作者 · 已下 / 总章」和进度条；下完换成两个导出按钮；停了给「继续」和诊断框。 */
@Composable
internal fun BookCard(ref: String) {
    val d = BookStore.books[ref.removePrefix(BookTools.P_BOOK)]
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(
        Modifier.widthIn(max = 340.dp).fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(veil(.07f)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(d?.name ?: "")
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Txt(d?.name ?: "这本书已经删了", Page.ink, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
            if (d == null) return@Column
            val line = when (d.state) {
                1 -> "${d.author} · ${d.total} 章"
                else -> "${d.author} · ${d.got} / ${d.total} 章"
            }
            Txt(line, Page.muted, 13.sp, Modifier.padding(top = 1.dp), maxLines = 1)
            AnimatedContent(d.state, transitionSpec = { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(140)) }, label = "bookCard") { st ->
                when (st) {
                    0 -> {
                        val f by animateFloatAsState(if (d.total == 0) 0f else d.got / d.total.toFloat(), tween(260, easing = Curves.standard), label = "bookProg")
                        Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)).background(veil(.12f))) {
                            Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(RoundedCornerShape(50)).background(Skin.accent))
                        }
                    }
                    1 -> Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("txt", "epub").forEach { fmt ->
                            Mini("导出 $fmt", fmt in d.exported) {
                                scope.launch {
                                    BookStore.export(d, fmt)
                                        .onSuccess { Toast.makeText(ctx, "已存到 $it", Toast.LENGTH_SHORT).show() }
                                        .onFailure { Toast.makeText(ctx, "没存成：${it.message}", Toast.LENGTH_LONG).show() }
                                }
                            }
                        }
                    }
                    else -> Column(Modifier.padding(top = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Txt(d.why, Skin.danger, 12.5.sp, Modifier.weight(1f), maxLines = 2)
                            Spacer(Modifier.width(8.dp))
                            Mini("继续", false) { BookStore.resume(d) }
                        }
                        if (d.diag.isNotEmpty()) Box(Modifier.padding(top = 6.dp)) { DiagBox(d.diag) }
                    }
                }
            }
        }
    }
}

/** 没有封面图：书脊色块 + 竖排书名（和原型一样，不去拉网站的图）。 */
@Composable
private fun Cover(name: String) {
    Box(
        Modifier.size(42.dp, 58.dp).clip(RoundedCornerShape(5.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF5B4A3C), Color(0xFF2C241E)))),
    ) {
        Column(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp)) {
            name.take(6).forEach { ch -> Txt(ch.toString(), Color(0xFFEFE2CF), 10.sp, family = FontFamily.Serif, weight = FontWeight.SemiBold, maxLines = 1) }
        }
    }
}

/** 卡上的小按钮：按下缩一点；点过的那个换成实心杏色。 */
@Composable
private fun Mini(text: String, done: Boolean, onClick: () -> Unit) {
    Pressable(onClick, label = text) { pressed ->
        val k by animateFloatAsState(if (pressed) .95f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "bookMini")
        val bg by animateColorAsState(if (done) Skin.accent else veil(if (pressed) .18f else .1f), tween(180, easing = Curves.standard), label = "bookMiniBg")
        Box(Modifier.graphicsLayer { scaleX = k; scaleY = k }.height(28.dp).clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Txt(text, if (done) Skin.onAccent else Page.ink, 13.sp, maxLines = 1)
        }
    }
}

/** 书源卡：「书源  +9  ›」，点开书源页，新加的亮一下。 */
@Composable
internal fun SrcCard(ref: String) {
    val n = ref.removePrefix(BookTools.P_SRC).toIntOrNull() ?: 0
    Pressable({ BookUi.openSources() }, Modifier.widthIn(max = 340.dp).fillMaxWidth().padding(vertical = 4.dp), label = "打开书源") { pressed ->
        val k by animateFloatAsState(if (pressed) .98f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "srcK")
        Row(
            Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.background(veil(if (pressed) .12f else .07f), RoundedCornerShape(16.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Skin.glyphFill), contentAlignment = Alignment.Center) { SvgIcon(BookIcon, Page.ink, 20.dp, stroke = 1.6f) }
            Spacer(Modifier.width(12.dp))
            Txt("书源", Page.ink, 15.sp, Modifier.weight(1f), weight = FontWeight.SemiBold, maxLines = 1)
            if (n > 0) Txt("+$n", Skin.accent, 15.sp, weight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            SvgIcon(KI.chev, Page.muted, 16.dp, stroke = 2f)
        }
    }
}

object BookUi {
    /** 书源页那一层：登记在整屏弹层里（MainActivity 根上画），导入层用 AppSheet 叠在它上面。 */
    private val sheet = KSheetState()
    private var tab by mutableStateOf(0)

    // 分组折叠和多选（原型 39JmUE2En7uo1k4Xe1NDQb）
    /** 展开着的组；一个都没记过时，第一组展开。 */
    private val unfolded = mutableStateMapOf<String, Boolean>()
    /** 多选：长按一行或组头进来，选中的是书源地址。 */
    private var picking by mutableStateOf(false)
    private var picked by mutableStateOf<Set<String>>(emptySet())
    /** 刚批量删掉的：底下「删了 N 个 · 撤销」留 5 秒。 */
    private var cut by mutableStateOf<BookStore.Cut?>(null)
    private var cutN by mutableStateOf(0)

    private fun leave() { picking = false; picked = emptySet() }
    private fun pick(urls: Collection<String>) { picking = true; cut = null; picked = picked + urls }

    fun openSources() {
        if (sheet !in SheetLayer.sheets) SheetLayer.sheets.add(sheet)
        tab = 0
        leave(); cut = null
        sheet.openBare { SourcesPage() }
    }

    @Composable
    private fun SourcesPage() {
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { BookStore.load() }
        // 多选时返回先退出多选，再按一次才收弹层
        BackHandler(picking) { leave() }
        Box(Modifier.fillMaxWidth().heightIn(max = 760.dp)) {
            Column(Modifier.fillMaxWidth()) {
                Head()
                val segA by animateFloatAsState(if (picking) .4f else 1f, tween(180, easing = Curves.standard), label = "srcSegA")
                Box(Modifier.graphicsLayer { alpha = segA }) { Seg(listOf("已装", "仓库"), tab) { if (!picking) tab = it } }
                TestStrip()
                AnimatedContent(tab, transitionSpec = { fadeIn(tween(200, 40)) togetherWith fadeOut(tween(120)) }, label = "srcTab") { t ->
                    if (t == 0) Installed() else Repos(scope)
                }
            }
            PickBar(Modifier.align(Alignment.BottomCenter))
            UndoToast(Modifier.align(Alignment.BottomCenter))
        }
    }

    /** 顶上一行：平常是「书源 + 测试 / 搜书 / 导入」，多选时换成「× 已选 N  全选 反选」，180ms 交叉淡入。 */
    @Composable
    private fun Head() {
        val k by animateFloatAsState(if (picking) 1f else 0f, tween(180, easing = Curves.standard), label = "srcHead")
        Box(Modifier.fillMaxWidth().padding(bottom = 12.dp).height(38.dp)) {
            if (k < 1f) Row(Modifier.fillMaxWidth().fillMaxHeight().graphicsLayer { alpha = 1f - k; translationY = -6.dp.toPx() * k }.padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt("书源", Page.ink, 20.sp, Modifier.weight(1f), weight = FontWeight.SemiBold)
                // 测试全部：没用的直接删（BookStore.test）；正在测时点不了
                HeadIcon(PulseIcon, "测试全部书源", !picking && !BookStore.testing && BookStore.rows.isNotEmpty()) { tab = 0; BookStore.test(BookStore.rows.map { it.url }) }
                Spacer(Modifier.width(4.dp))
                // 自己搜书：收起这层，全屏打开找书页
                HeadIcon(FinderIc.search, "搜书", !picking) { sheet.close(); BookFinder.manual() }
                Spacer(Modifier.width(4.dp))
                HeadIcon(KI.plus, "导入书源", !picking, 22.dp) { openImport() }
            }
            if (k > 0f) Row(Modifier.fillMaxWidth().fillMaxHeight().graphicsLayer { alpha = k; translationY = 6.dp.toPx() * (1f - k) }.padding(start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                HeadIcon(FinderIc.close, "退出多选", picking) { leave() }
                Txt("已选 ${picked.size}", Page.ink, 18.sp, Modifier.weight(1f).padding(start = 6.dp), weight = FontWeight.SemiBold, maxLines = 1)
                HeadPill("全选", picking) { val all = BookStore.rows.map { it.url }; picked = if (picked.size == all.size) emptySet() else all.toSet() }
                HeadPill("反选", picking) { picked = BookStore.rows.map { it.url }.filter { it !in picked }.toSet() }
            }
        }
    }

    @Composable
    private fun HeadIcon(icon: Ic, label: String, enabled: Boolean, size: androidx.compose.ui.unit.Dp = 20.dp, onClick: () -> Unit) {
        Pressable(onClick, enabled = enabled, label = label) { pressed ->
            val s by animateFloatAsState(if (pressed) .92f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "srcIcK")
            Box(Modifier.graphicsLayer { scaleX = s; scaleY = s }.size(34.dp).clip(RoundedCornerShape(50)).background(if (pressed) veil(.1f) else Color.Transparent), contentAlignment = Alignment.Center) {
                SvgIcon(icon, Page.ink, size, stroke = 2f)
            }
        }
    }

    @Composable
    private fun HeadPill(text: String, enabled: Boolean, onClick: () -> Unit) {
        Pressable(onClick, Modifier.padding(start = 6.dp), enabled = enabled, label = text) { pressed ->
            val s by animateFloatAsState(if (pressed) .95f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "srcPillK")
            Box(Modifier.graphicsLayer { scaleX = s; scaleY = s }.height(32.dp).clip(RoundedCornerShape(50)).background(veil(if (pressed) .16f else .08f)).padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
                Txt(text, Page.ink, 14.sp, maxLines = 1)
            }
        }
    }

    /** 多选时底下浮出来的一条：启用 / 停用 / 删除。进 280ms 减速，出 200ms 加速。 */
    @Composable
    private fun PickBar(modifier: Modifier) {
        val k by animateFloatAsState(if (picking) 1f else 0f, if (picking) tween(280, easing = Curves.decel) else tween(200, easing = Curves.accel), label = "srcBar")
        if (k <= 0f) return
        val any = picking && picked.isNotEmpty()
        Row(
            modifier.padding(start = 16.dp, end = 16.dp, bottom = 22.dp).fillMaxWidth()
                .graphicsLayer { alpha = k; translationY = 24.dp.toPx() * (1f - k); val s = .96f + .04f * k; scaleX = s; scaleY = s }
                .height(58.dp).clip(RoundedCornerShape(50)).background(Skin.pop).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarBtn("启用", KI.check, Page.ink, any) { BookStore.setOn(picked, true); leave() }
            BarBtn("停用", BanIcon, Page.ink, any) { BookStore.setOn(picked, false); leave() }
            BarBtn("删除", TrashIcon, Skin.danger, any) { cutN = picked.size; cut = BookStore.removeAll(picked); leave() }
        }
    }

    @Composable
    private fun RowScope.BarBtn(text: String, icon: Ic, color: Color, enabled: Boolean, onClick: () -> Unit) {
        Pressable(onClick, Modifier.weight(1f).height(46.dp), enabled = enabled, label = text) { pressed ->
            val s by animateFloatAsState(if (pressed) .95f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "srcBarK")
            Row(
                Modifier.fillMaxWidth().fillMaxHeight().graphicsLayer { scaleX = s; scaleY = s }.clip(RoundedCornerShape(50)).background(if (pressed) veil(.1f) else Color.Transparent),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                SvgIcon(icon, color, 18.dp, stroke = 2f)
                Spacer(Modifier.width(7.dp))
                Txt(text, color, 15.sp, maxLines = 1)
            }
        }
    }

    /** 批量删完：「删了 N 个 · 撤销」，5 秒后自己收走；不弹确认框。 */
    @Composable
    private fun UndoToast(modifier: Modifier) {
        val c = cut
        LaunchedEffect(c) { if (c != null) { delay(5000); if (cut === c) cut = null } }
        val k by animateFloatAsState(if (c != null) 1f else 0f, if (c != null) tween(280, easing = Curves.decel) else tween(200, easing = Curves.accel), label = "srcUndo")
        if (k <= 0f) return
        Row(
            modifier.padding(bottom = 28.dp)
                .graphicsLayer { alpha = k; translationY = 16.dp.toPx() * (1f - k); val s = .96f + .04f * k; scaleX = s; scaleY = s }
                .height(46.dp).clip(RoundedCornerShape(50)).background(Skin.toast).padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt("删了 $cutN 个", Skin.toastInk, 14.5.sp, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Pressable({ cut?.let { BookStore.restore(it) }; cut = null }, enabled = c != null, label = "撤销") { pressed ->
                Box(Modifier.height(34.dp).clip(RoundedCornerShape(50)).background(if (pressed) Skin.toastInk.copy(alpha = .1f) else Color.Transparent).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Txt("撤销", Skin.accent, 14.5.sp, weight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }

    /** 测试进度：「正在测试 14 / 22」「删了 6 个」+ 细进度条；测完停几秒收起。 */
    @Composable
    private fun TestStrip() {
        val s = BookStore
        LaunchedEffect(s.testing, s.testNote) { if (!s.testing && s.testNote.isNotEmpty()) { delay(6000); s.testNote = "" } }
        androidx.compose.animation.AnimatedVisibility(s.testing || s.testNote.isNotEmpty(), enter = androidx.compose.animation.expandVertically(tween(260, easing = Curves.standard)) + fadeIn(tween(260)), exit = androidx.compose.animation.shrinkVertically(tween(220, easing = Curves.standard)) + fadeOut(tween(160))) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp).fillMaxWidth()) {
                Row(Modifier.fillMaxWidth()) {
                    Txt(if (s.testing) "正在测试 ${s.testDone} / ${s.testTotal}" else s.testNote, Page.ink, 13.sp, Modifier.weight(1f), weight = FontWeight.Medium, maxLines = 1)
                    if (s.testCut > 0) Txt("删了 ${s.testCut} 个", Page.muted, 13.sp, maxLines = 1)
                }
                val f by animateFloatAsState(if (!s.testing) 1f else if (s.testTotal == 0) 0f else s.testDone / s.testTotal.toFloat(), tween(240, easing = Curves.standard), label = "testProg")
                Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)).background(veil(.12f))) {
                    Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(RoundedCornerShape(50)).background(Skin.accent))
                }
            }
        }
    }

    /** 分段：选中格实心杏色（界面.md）。 */
    @Composable
    private fun Seg(labels: List<String>, sel: Int, onPick: (Int) -> Unit) {
        Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp).fillMaxWidth().height(34.dp).clip(RoundedCornerShape(50)).background(Skin.well(.5f)).padding(2.dp)) {
            labels.forEachIndexed { i, l ->
                val bg by animateColorAsState(if (i == sel) Skin.accent else Color.Transparent, tween(220, easing = Curves.standard), label = "srcSeg")
                Pressable({ onPick(i) }, Modifier.weight(1f).fillMaxHeight(), label = l) { _ ->
                    Box(Modifier.fillMaxWidth().fillMaxHeight().clip(RoundedCornerShape(50)).background(bg), contentAlignment = Alignment.Center) {
                        Txt(l, if (i == sel) Skin.onAccent else Page.muted, 14.sp, weight = if (i == sel) FontWeight.Medium else FontWeight.Normal)
                    }
                }
            }
        }
    }

    /** 已装：按分组折叠（书源自带的分组名，没有的归「未分组」），组头带个数和整组开关。 */
    @Composable
    private fun Installed() {
        val list = BookStore.rows
        val groups = list.groupBy { it.group }
        val state = rememberLazyListState()
        val first = groups.keys.firstOrNull()
        LaunchedEffect(first) { if (first != null && unfolded.isEmpty()) unfolded[first] = true }
        // 新加进来的在最上面：它们的组展开，滚到顶，挨个亮一下，亮完清掉
        val lit = BookStore.fresh
        LaunchedEffect(lit) {
            if (lit.isNotEmpty()) { list.forEach { if (it.url in lit) unfolded[it.group] = true }; state.scrollToItem(0); delay(1800); BookStore.fresh = emptySet() }
        }
        // 下面还有内容、或者浮着多选条 / 撤销条时，列表底边淡掉（不一刀切）；到底了且没东西浮着就不淡
        val fade by animateFloatAsState(if (state.canScrollForward || picking || cut != null) 1f else 0f, tween(180, easing = Curves.standard), label = "srcFade")
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(min = 120.dp)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val h = size.height
                    if (fade > 0f && h > 0f) drawRect(
                        Brush.verticalGradient(
                            0f to Color.Black,
                            ((h - 96.dp.toPx()) / h).coerceIn(0f, 1f) to Color.Black,
                            ((h - 8.dp.toPx()) / h).coerceIn(0f, 1f) to Color.Black.copy(alpha = 1f - fade),
                            1f to Color.Black.copy(alpha = 1f - fade),
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
            state = state,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = if (picking) 110.dp else 28.dp),
        ) {
            // 上次找书源一个都没装上：哪一步卡住的写在这
            // 测试删掉了哪些、各是什么原因
            if (BookStore.testDiag.isNotEmpty()) item(key = "testDiag") { Box(Modifier.padding(bottom = 8.dp)) { DiagBox(BookStore.testDiag) } }
            if (BookStore.findDiag.isNotEmpty()) item(key = "diag") { Box(Modifier.padding(bottom = 8.dp)) { DiagBox(BookStore.findDiag) } }
            groups.forEach { (g, rs) ->
                item(key = "group:$g") { Box(Modifier.animateItem(fadeInSpec = tween(260, 60, Curves.standard), placementSpec = tween(320, easing = Curves.standard), fadeOutSpec = tween(180, easing = Curves.accel))) { GroupHead(g, rs) } }
                // 展开 / 收起、删掉的那一行：这一行淡入淡出，下面的 320ms 挪过来补上
                if (unfolded[g] == true) itemsIndexed(rs, key = { _, r -> r.url }) { i, r ->
                    Box(Modifier.animateItem(fadeInSpec = tween(260, 60, Curves.standard), placementSpec = tween(320, easing = Curves.standard), fadeOutSpec = tween(180, easing = Curves.accel))) { SrcRow(r, r.url in lit, i) }
                }
            }
        }
    }

    /** 按下缩一点、长按触发：行和组头共用。里面的开关自己接点按，不会传到这里。 */
    @Composable
    private fun Hold(onTap: () -> Unit, onLong: () -> Unit, content: @Composable (pressed: Boolean) -> Unit) {
        var pressed by remember { mutableStateOf(false) }
        val tap by rememberUpdatedState(onTap)
        val long by rememberUpdatedState(onLong)
        val haptic = LocalHapticFeedback.current
        Box(Modifier.pointerInput(Unit) {
            detectTapGestures(
                onPress = { pressed = true; tryAwaitRelease(); pressed = false },
                onLongPress = { pressed = false; haptic.performHapticFeedback(HapticFeedbackType.LongPress); long() },
                onTap = { tap() },
            )
        }) { content(pressed) }
    }

    /** 组头：箭头、组名、个数；右边平常是整组开关（半亮 = 有开有关），多选时是整组的勾。点一下折叠 / 展开，长按选中整组。 */
    @Composable
    private fun GroupHead(g: String, rs: List<BookStore.Row>) {
        val on = rs.count { it.on }
        val got = rs.count { it.url in picked }
        val urls = rs.map { it.url }
        val turn by animateFloatAsState(if (unfolded[g] == true) 90f else 0f, tween(320, easing = Curves.standard), label = "srcChev")
        Hold({ unfolded[g] = unfolded[g] != true }, { pick(urls) }) { pressed ->
            val s by animateFloatAsState(if (pressed) .985f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "srcGroupK")
            Row(
                Modifier.padding(bottom = 6.dp).fillMaxWidth().height(52.dp).graphicsLayer { scaleX = s; scaleY = s }.clip(RoundedCornerShape(14.dp))
                    .background(if (pressed) Skin.tint(.1f) else Color.Transparent).padding(start = 8.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { SvgIcon(KI.chev, Page.muted, 15.dp, stroke = 2.4f, modifier = Modifier.graphicsLayer { rotationZ = turn }) }
                Txt(g, Page.ink, 15.sp, Modifier.padding(start = 2.dp).weight(1f, fill = false), weight = FontWeight.SemiBold, maxLines = 1)
                Txt("${rs.size}", Page.muted, 14.sp, Modifier.padding(start = 8.dp).weight(1f), maxLines = 1)
                Tail(
                    if (on == 0) 0 else if (on == rs.size) 2 else 1,
                    if (got == 0) 0 else if (got == rs.size) 2 else 1,
                    { BookStore.setOn(urls, on != rs.size) },
                    { picked = if (got == rs.size) picked - urls.toSet() else picked + urls },
                )
            }
        }
    }

    @Composable
    private fun SrcRow(r: BookStore.Row, lit: Boolean, i: Int) {
        val flash = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(lit) {
            if (lit) { delay(460L + i.coerceAtMost(12) * 40L); flash.animateTo(1f, tween(120)); flash.animateTo(0f, tween(900, easing = Curves.standard)) }
        }
        val sel = r.url in picked
        val tint by animateColorAsState(if (sel) Skin.accent.copy(alpha = .17f) else Color.Transparent, tween(180, easing = Curves.standard), label = "srcSel")
        Hold({ if (picking) picked = if (sel) picked - r.url else picked + r.url }, { pick(listOf(r.url)) }) { pressed ->
            val s by animateFloatAsState(if (pressed) .985f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "srcRowK")
            Row(
                Modifier.padding(bottom = 6.dp).fillMaxWidth().graphicsLayer { scaleX = s; scaleY = s }.clip(RoundedCornerShape(14.dp)).background(Skin.tint(if (pressed) .2f else .1f)).background(tint)
                    .background(Skin.accent.copy(alpha = .28f * flash.value)).padding(start = 12.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt(r.name, if (r.on) Page.ink else Page.muted, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
                    Txt(r.host, Page.muted, 13.sp, maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                Tail(if (r.on) 2 else 0, if (sel) 2 else 0, { BookStore.toggle(r) }, null)
            }
        }
    }

    /** 行尾：平常是开关，多选时换成勾，180ms 交叉淡入。sw / ck：0 没有、1 一部分、2 全部。 */
    @Composable
    private fun Tail(sw: Int, ck: Int, onSwitch: () -> Unit, onCheck: (() -> Unit)?) {
        val k by animateFloatAsState(if (picking) 1f else 0f, tween(180, easing = Curves.standard), label = "srcTail")
        val check by rememberUpdatedState(onCheck)
        // 组头的勾：整块 46×44 都能点（多选时才接，平常让给开关）
        Box(Modifier.size(46.dp, 44.dp).then(if (onCheck != null && picking) Modifier.pointerInput(Unit) { detectTapGestures { check?.invoke() } } else Modifier), contentAlignment = Alignment.CenterEnd) {
            if (k < 1f) Box(Modifier.graphicsLayer { alpha = 1f - k; val s = 1f - .2f * k; scaleX = s; scaleY = s }) { Switch(sw, onSwitch) }
            if (k > 0f) Box(Modifier.padding(end = 8.dp).graphicsLayer { alpha = k; val s = .7f + .3f * k; scaleX = s; scaleY = s }) { Check(ck) }
        }
    }

    /** 多选的勾：没选是一圈细边，选中实心杏色打勾，一部分选中是半亮的实心。 */
    @Composable
    private fun Check(state: Int) {
        val bg by animateColorAsState(when (state) { 2 -> Skin.accent; 1 -> Skin.accent.copy(alpha = .4f); else -> Color.Transparent }, tween(180, easing = Curves.standard), label = "srcCk")
        val ring by animateColorAsState(if (state == 0) Page.ink.copy(alpha = .3f) else Color.Transparent, tween(180, easing = Curves.standard), label = "srcCkRing")
        val t by animateFloatAsState(if (state == 2) 1f else 0f, tween(180, easing = Curves.standard), label = "srcCkTick")
        Box(Modifier.size(24.dp).clip(RoundedCornerShape(50)).background(bg).border(2.dp, ring, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
            SvgIcon(KI.check, Skin.onAccent, 14.dp, stroke = 3f, modifier = Modifier.graphicsLayer { alpha = t; val s = .5f + .5f * t; scaleX = s; scaleY = s })
        }
    }

    /** 开关：杏色底、白拇指，220ms 标准曲线。state：0 关、1 一部分开（组头，半亮、拇指在中间）、2 开。 */
    @Composable
    private fun Switch(state: Int, onChange: () -> Unit) {
        val x by animateFloatAsState(state / 2f, tween(220, easing = Curves.standard), label = "srcSw")
        val track by animateColorAsState(when (state) { 2 -> Skin.accent; 1 -> Skin.accent.copy(alpha = .45f); else -> veil(.16f) }, tween(220, easing = Curves.standard), label = "srcSwT")
        val change by rememberUpdatedState(onChange)
        Box(Modifier.size(42.dp, 26.dp).clip(RoundedCornerShape(50)).background(track).pointerInput(Unit) { detectTapGestures { change() } }) {
            Box(Modifier.offset(x = 3.dp + 16.dp * x, y = 3.dp).size(20.dp).clip(RoundedCornerShape(50)).background(Color.White))
        }
    }

    @Composable
    private fun Repos(scope: kotlinx.coroutines.CoroutineScope) {
        val ctx = LocalContext.current
        LazyColumn(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
            items(BookStore.repos, key = { it.id }) { g ->
                Row(
                    Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Skin.tint(.1f)).padding(start = 12.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Txt(g.name, Page.ink, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
                        Txt("${g.size} 个", Page.muted, 13.sp, maxLines = 1)
                    }
                    Pressable({
                        if (g.joined || g.busy) return@Pressable
                        scope.launch {
                            BookStore.join(g)
                                .onSuccess { Toast.makeText(ctx, "加了 $it 个书源", Toast.LENGTH_SHORT).show() }
                                .onFailure { Toast.makeText(ctx, it.message ?: "没加上", Toast.LENGTH_LONG).show() }
                        }
                    }, label = "加入 ${g.name}") { pressed ->
                        val k by animateFloatAsState(if (pressed) .95f else 1f, tween(if (pressed) 70 else 180), label = "repoK")
                        val bg by animateColorAsState(if (g.joined) Color.Transparent else veil(.1f), tween(220, easing = Curves.standard), label = "repoBg")
                        Box(Modifier.graphicsLayer { scaleX = k; scaleY = k }.height(30.dp).widthIn(min = 64.dp).clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            Txt(if (g.joined) "已加入" else if (g.busy) "加入中" else "加入", if (g.joined) Skin.accent else Page.ink, 13.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    /** 导入层：一个输入框（贴链接或 JSON）+ 「导入」。 */
    private fun openImport() {
        AppSheet.openBare { ImportPage() }
    }

    @Composable
    private fun ImportPage() {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        var text by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var err by remember { mutableStateOf("") }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
            Txt("导入书源", Page.ink, 20.sp, Modifier.padding(bottom = 12.dp), weight = FontWeight.SemiBold)
            BasicTextField(
                text, { text = it; err = "" },
                Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(14.dp)).background(Skin.tint(.1f)).padding(horizontal = 14.dp, vertical = 12.dp),
                textStyle = TextStyle(color = Page.ink, fontSize = 16.sp, lineHeight = 24.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(Skin.accent),
                decorationBox = { inner -> Box { if (text.isEmpty()) Txt("粘贴链接或 JSON", Page.muted, 16.sp); inner() } },
            )
            if (err.isNotEmpty()) Box(Modifier.padding(top = 10.dp)) { DiagBox(err) }
            Spacer(Modifier.height(14.dp))
            LiquidPill(if (busy) "导入中" else "导入", KI.plus, {
                if (busy || text.isBlank()) return@LiquidPill
                busy = true
                scope.launch {
                    BookStore.importText(text)
                        .onSuccess { added ->
                            AppSheet.close()
                            tab = 0
                            Toast.makeText(ctx, "导入了 ${added.size} 个书源", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { err = "导入书源没成\n" + (it.message ?: it.javaClass.simpleName) + "\n贴的内容开头：" + text.trim().take(80) }
                    busy = false
                }
            }, Modifier.fillMaxWidth())
        }
    }
}
