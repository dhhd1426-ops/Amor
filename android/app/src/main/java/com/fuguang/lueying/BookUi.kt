package com.fuguang.lueying

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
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

    fun openSources() {
        if (sheet !in SheetLayer.sheets) SheetLayer.sheets.add(sheet)
        tab = 0
        sheet.openBare { SourcesPage() }
    }

    @Composable
    private fun SourcesPage() {
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { BookStore.load() }
        Column(Modifier.fillMaxWidth().heightIn(max = 760.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt("书源", Page.ink, 20.sp, Modifier.weight(1f), weight = FontWeight.SemiBold)
                // 测试全部：没用的直接删（BookStore.test）；正在测时点不了
                Pressable({ tab = 0; BookStore.test(BookStore.rows.map { it.url }) }, enabled = !BookStore.testing && BookStore.rows.isNotEmpty(), label = "测试全部书源") { pressed ->
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(50)).background(if (pressed) veil(.08f) else Color.Transparent), contentAlignment = Alignment.Center) {
                        SvgIcon(PulseIcon, Page.ink, 20.dp, stroke = 2f)
                    }
                }
                Spacer(Modifier.width(4.dp))
                // 自己搜书：收起这层，全屏打开找书页
                Pressable({ sheet.close(); BookFinder.manual() }, label = "搜书") { pressed ->
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(50)).background(if (pressed) veil(.08f) else Color.Transparent), contentAlignment = Alignment.Center) {
                        SvgIcon(FinderIc.search, Page.ink, 20.dp, stroke = 2f)
                    }
                }
                Spacer(Modifier.width(4.dp))
                Pressable({ openImport() }, label = "导入书源") { pressed ->
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(50)).background(if (pressed) veil(.08f) else Color.Transparent), contentAlignment = Alignment.Center) {
                        SvgIcon(KI.plus, Page.ink, 22.dp, stroke = 2f)
                    }
                }
            }
            Seg(listOf("已装", "仓库"), tab) { tab = it }
            TestStrip()
            AnimatedContent(tab, transitionSpec = { fadeIn(tween(200, 40)) togetherWith fadeOut(tween(120)) }, label = "srcTab") { t ->
                if (t == 0) Installed() else Repos(scope)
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

    @Composable
    private fun Installed() {
        val list = BookStore.rows
        val state = rememberLazyListState()
        // 新加进来的在最上面：滚到顶，挨个亮一下，亮完清掉
        val lit = BookStore.fresh
        LaunchedEffect(lit) { if (lit.isNotEmpty()) { state.scrollToItem(0); delay(1800); BookStore.fresh = emptySet() } }
        LazyColumn(Modifier.fillMaxWidth().heightIn(min = 120.dp), state = state, contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
            // 上次找书源一个都没装上：哪一步卡住的写在这
            // 测试删掉了哪些、各是什么原因
            if (BookStore.testDiag.isNotEmpty()) item(key = "testDiag") { Box(Modifier.padding(bottom = 8.dp)) { DiagBox(BookStore.testDiag) } }
            if (BookStore.findDiag.isNotEmpty()) item(key = "diag") { Box(Modifier.padding(bottom = 8.dp)) { DiagBox(BookStore.findDiag) } }
            // 测试删掉的那一行淡出，下面的补上来
            itemsIndexed(list, key = { _, r -> r.url }) { i, r -> Box(Modifier.animateItem()) { SrcRow(r, r.url in lit, i) } }
        }
    }

    @Composable
    private fun SrcRow(r: BookStore.Row, lit: Boolean, i: Int) {
        val flash = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(lit) {
            if (lit) { delay(460L + i.coerceAtMost(12) * 40L); flash.animateTo(1f, tween(120)); flash.animateTo(0f, tween(900, easing = Curves.standard)) }
        }
        Row(
            Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Skin.tint(.1f))
                .background(Skin.accent.copy(alpha = .28f * flash.value)).padding(start = 12.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Txt(r.name, if (r.on) Page.ink else Page.muted, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
                Txt(r.host, Page.muted, 13.sp, maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            Switch(r.on) { BookStore.toggle(r) }
        }
    }

    /** 开关：杏色底、白拇指，220ms 标准曲线。 */
    @Composable
    private fun Switch(on: Boolean, onChange: () -> Unit) {
        val x by animateFloatAsState(if (on) 1f else 0f, tween(220, easing = Curves.standard), label = "srcSw")
        val track by animateColorAsState(if (on) Skin.accent else veil(.16f), tween(220, easing = Curves.standard), label = "srcSwT")
        Box(Modifier.size(42.dp, 26.dp).clip(RoundedCornerShape(50)).background(track).pointerInput(Unit) { detectTapGestures { onChange() } }) {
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
