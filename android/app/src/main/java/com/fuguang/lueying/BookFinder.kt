package com.fuguang.lueying

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/*
 * 找书页（原型 Ha3g11askYS2BXzYX37MJN）：她搜完书，这一层从底下半屏弹上来（顶边在屏幕 25% 处），像她弹出浏览器；
 * 把手和顶栏能拖：上拉全屏、下拉关，三个停靠点。里面三层：结果 → 详情（简介、换书源、目录、下载全本）→ 在线看一章。
 * 系统返回手势在这一层里一次只退一层（阅读 → 详情 → 结果 → 关），不会一下回到聊天。
 */

internal object FinderIc {
    val search = Ic("M11 4.5a6.5 6.5 0 1 0 0 13a6.5 6.5 0 0 0 0-13zM16 16l4 4")
    val close = Ic("M6 6l12 12M18 6L6 18")
    val back = Ic("M15 5l-7 7 7 7")
}

object BookFinder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var shown by mutableStateOf(false); private set
    var full by mutableStateOf(false)
    /** 手动打开时让搜索框拿焦点（用过一次就清）。 */
    var wantFocus by mutableStateOf(false)

    // 结果
    var query by mutableStateOf("")
    val found = mutableStateListOf<BookStore.Found>()
    var searching by mutableStateOf(false); private set
    var done by mutableIntStateOf(0); private set
    var total by mutableIntStateOf(0); private set
    /** 搜过了但一本没有 / 一个书源都没开：结果区说清楚。 */
    var note by mutableStateOf(""); private set
    private var job: Job? = null

    // 0 结果、1 详情、2 阅读
    var level by mutableIntStateOf(0); private set

    // 详情
    var book by mutableStateOf<BookStore.Found?>(null); private set
    val picks = mutableStateMapOf<Int, BookStore.Pick>()
    val pickErr = mutableStateMapOf<Int, String>()
    /** 现在看的是第几个书源；用户没点过时跟着「目录最全」走。 */
    var pick by mutableIntStateOf(0); private set
    private var picked = false
    private var tocJobs: Job? = null

    // 阅读
    var chapter by mutableIntStateOf(0); private set
    var text by mutableStateOf<String?>(null); private set
    var textErr by mutableStateOf(""); private set
    private var readJob: Job? = null

    /** 她在聊天里搜的那一次：书卡边搜边出（[FindCard] 画的就是它）。只在内存里，App 重开后旧消息里的卡退回成一张「找书」入口。 */
    class Live(val q: String) { val list = mutableStateListOf<BookStore.Found>(); var searching by mutableStateOf(true); var sources by mutableIntStateOf(0) }
    val lives = mutableStateMapOf<String, Live>()

    fun liveBegin(q: String): Live = Live(q).also { lives[q] = it }
    fun liveUpdate(l: Live, list: List<BookStore.Found>) { l.list.clear(); l.list.addAll(list) }
    fun liveEnd(l: Live, list: List<BookStore.Found>, sources: Int) { liveUpdate(l, list); l.sources = sources; l.searching = false }

    /** 点聊天里的一本书：把那次的结果放进结果页，直接进这本的详情（全屏）；返回一次到结果，再一次关。 */
    fun openFromChat(l: Live, b: BookStore.Found) {
        job?.cancel(); searching = false
        query = l.q; found.clear(); found.addAll(l.list); total = l.sources; done = l.sources; note = ""
        shown = true
        openBook(b)
    }

    /** 聊天里那张「找书」卡：结果还在就直接打开，不在了重搜一遍。 */
    fun reopen(q: String) {
        level = 0; full = false; shown = true
        if (q != query || (found.isEmpty() && !searching)) { query = q; search() }
    }

    /** 书源页右上角的搜书：全屏打开，光标进搜索框。 */
    fun manual() { level = 0; full = true; shown = true; wantFocus = true }

    fun close() { shown = false }

    /** 返回手势 / 返回箭头：一次退一层，结果页再退才关。 */
    fun back() {
        when (level) {
            2 -> { readJob?.cancel(); level = 1 }
            1 -> { tocJobs?.cancel(); level = 0 }
            else -> close()
        }
    }

    fun search() {
        val key = query.trim().trim('《', '》')
        if (key.isEmpty()) return
        job?.cancel()
        found.clear(); done = 0; total = 0; note = ""; searching = true
        job = scope.launch {
            BookStore.load()
            val mine = coroutineContext[Job]
            val res = try {
                BookStore.search(key, null, { list -> scope.launch { if (job == mine && searching) { found.clear(); found.addAll(list) } } }) { d, t, _ -> scope.launch { if (job == mine) { done = d; total = t } } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e   // 被新的一次搜索顶掉：不动它的状态
            } catch (e: Exception) { null }
            searching = false
            if (res == null) { note = "搜索出错了"; return@launch }
            found.clear(); found.addAll(res.found)
            total = res.total; done = res.total
            note = when {
                res.total == 0 -> "还没有能搜书的书源"
                res.found.isEmpty() -> "${res.total} 个书源里没搜到「$key」"
                else -> ""
            }
        }
    }

    fun openBook(f: BookStore.Found) {
        book = f; picks.clear(); pickErr.clear(); pick = 0; picked = false
        level = 1; full = true
        tocJobs?.cancel()
        // 最多同时看 6 个书源的目录；谁先回来先显示，没点过书源时默认停在章节最多的那个
        tocJobs = scope.launch {
            f.hits.take(6).forEachIndexed { i, h ->
                launch {
                    try {
                        val p = BookStore.tocOf(h)
                        picks[i] = p
                        if (!picked) pick = picks.entries.maxByOrNull { it.value.toc.count { c -> !c.isVolume } }?.key ?: pick
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e   // 换了一本书：不往新的那本里写
                    } catch (e: Exception) { pickErr[i] = (e.javaClass.simpleName + " " + e.message.orEmpty()).take(160) }
                }
            }
        }
    }

    fun choose(i: Int) { pick = i; picked = true }

    fun read(i: Int) {
        val p = picks[pick] ?: return
        val c = p.toc.getOrNull(i) ?: return
        chapter = i; text = null; textErr = ""; level = 2
        readJob?.cancel()
        readJob = scope.launch {
            try { text = BookStore.chapterText(p, c) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { textErr = "这一章没取到\n书：${p.book.name}\n书源：${p.src.bookSourceName}（${p.src.bookSourceUrl}）\n章：${c.title}\n${e.javaClass.simpleName} ${e.message.orEmpty()}".take(600) }
        }
    }

    /** 阅读页上一章 / 下一章：跳过分卷那种没有正文的行。 */
    fun step(dir: Int) {
        val p = picks[pick] ?: return
        var i = chapter + dir
        while (i in p.toc.indices && p.toc[i].isVolume) i += dir
        if (i in p.toc.indices) read(i)
    }
}

/**
 * 聊天里的搜书结果：她一边搜，书卡一边一本本出来；前三本直接显示，第四本起收进「还有 N 本」，点一下展开。
 * 点一本进它的详情。结果不在内存里了（App 重开过）就退回成一张「找书」入口。
 */
@Composable
internal fun FindCard(ref: String) {
    val q = ref.removePrefix(BookTools.P_FIND)
    val live = BookFinder.lives[q]
    if (live != null) {
        var open by remember(live) { mutableStateOf(false) }
        Column(Modifier.widthIn(max = 340.dp).fillMaxWidth().padding(vertical = 4.dp)) {
            live.list.take(3).forEach { b -> androidx.compose.runtime.key(b.name + "\u0000" + b.author) { ChatBook(live, b) } }
            val rest = live.list.drop(3)
            androidx.compose.animation.AnimatedVisibility(open && rest.isNotEmpty(), enter = androidx.compose.animation.expandVertically(tween(260, easing = Curves.standard)) + fadeIn(tween(260)), exit = androidx.compose.animation.shrinkVertically(tween(220, easing = Curves.standard)) + fadeOut(tween(160))) {
                Column { rest.forEach { b -> androidx.compose.runtime.key(b.name + "\u0000" + b.author) { ChatBook(live, b) } } }
            }
            if (rest.isNotEmpty()) {
                val rise = remember { Animatable(0f) }
                LaunchedEffect(Unit) { rise.animateTo(1f, tween(300, easing = Curves.decel)) }
                Pressable({ open = !open }, Modifier.fillMaxWidth().graphicsLayer { alpha = rise.value; translationY = (1f - rise.value) * 8.dp.toPx() }, label = if (open) "收起" else "展开其余的书") { pressed ->
                    val k by animateFloatAsState(if (pressed) .98f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "foldK")
                    val rot by animateFloatAsState(if (open) -90f else 90f, tween(260, easing = Curves.standard), label = "foldRot")
                    Row(Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.height(38.dp).clip(RoundedCornerShape(14.dp)).background(veil(if (pressed) .12f else .06f)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Txt(if (open) "收起" else "还有 ${rest.size} 本", Page.muted, 13.5.sp, maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        SvgIcon(KI.chev, Page.muted, 14.dp, stroke = 2f, modifier = Modifier.graphicsLayer { rotationZ = rot })
                    }
                }
            }
        }
        return
    }
    Pressable({ BookFinder.reopen(q) }, Modifier.widthIn(max = 340.dp).fillMaxWidth().padding(vertical = 4.dp), label = "打开找书") { pressed ->
        val k by animateFloatAsState(if (pressed) .98f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "findK")
        Row(
            Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.background(veil(if (pressed) .12f else .07f), RoundedCornerShape(16.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Skin.glyphFill), contentAlignment = Alignment.Center) { SvgIcon(FinderIc.search, Page.ink, 20.dp, stroke = 1.6f) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Txt("找书", Page.ink, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
                Txt(q, Page.muted, 13.sp, maxLines = 1)
            }
            SvgIcon(KI.chev, Page.muted, 16.dp, stroke = 2f)
        }
    }
}

/** 聊天里的一本书：封面、书名、作者 · 类型、几个书源；进来时上浮 8dp + 淡入。 */
@Composable
private fun ChatBook(live: BookFinder.Live, b: BookStore.Found) {
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(300, easing = Curves.decel)) }
    Pressable({ BookFinder.openFromChat(live, b) }, Modifier.padding(bottom = 6.dp).fillMaxWidth().graphicsLayer { alpha = rise.value; translationY = (1f - rise.value) * 8.dp.toPx() }, label = b.name) { pressed ->
        val k by animateFloatAsState(if (pressed) .98f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "chatBookK")
        Row(Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.clip(RoundedCornerShape(16.dp)).background(veil(if (pressed) .12f else .07f)).padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverBox(b.name, 42.dp, 58.dp, 10)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Txt(b.name, Page.ink, 15.sp, weight = FontWeight.SemiBold, maxLines = 1)
                Txt(listOfNotNull(b.author.ifBlank { null }, b.kind?.replace(",", " · ")).joinToString(" · "), Page.muted, 13.sp, maxLines = 1)
            }
            Spacer(Modifier.width(8.dp))
            Txt("${b.hits.size} 个书源", Skin.accent, 12.5.sp, maxLines = 1)
        }
    }
}

/** 整屏那一层：遮罩 + 抽屉。画在 MainActivity 根上、共用弹层下面。 */
@Composable
fun BookFinderLayer() {
    val f = BookFinder
    val d = LocalDensity.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = with(d) { maxHeight.toPx() }
        val top = WindowInsets.statusBars.getTop(d) + with(d) { 10.dp.toPx() }
        val half = h * .25f
        val y = remember { Animatable(h) }
        fun target() = if (!f.shown) h else if (f.full) top else half
        // 开：340ms 减速；关：220ms 加速（和共用弹层一样）
        // 只在「开着 → 关上」那一下收键盘；没开过时屏幕高度变了（键盘起落）只把位置对齐，不碰别处的焦点
        var wasShown by remember { mutableStateOf(false) }
        LaunchedEffect(f.shown, f.full, h) {
            if (!f.shown && !wasShown) { y.snapTo(h); return@LaunchedEffect }
            if (wasShown && !f.shown) { focus.clearFocus(force = true); keyboard?.hide() }
            wasShown = f.shown
            y.animateTo(target(), if (f.shown) tween(340, easing = Curves.decel) else tween(220, easing = Curves.accel))
        }
        BackHandler(enabled = f.shown) { f.back() }
        if (f.shown || y.value < h - 1f) {

        val open = (1f - (y.value - top) / (h - top)).coerceIn(0f, 1f)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f * open)).pointerInput(Unit) { detectTapGestures { f.close() } })

        // 拖：跟手；松手看速度和位置，落到全屏 / 半屏 / 关里最近的一个
        val drag = rememberDraggableState { dy -> scope.launch { y.snapTo((y.value + dy).coerceIn(top, h)) } }
        val dragMod = Modifier.draggable(drag, Orientation.Vertical, onDragStopped = { v ->
            val at = y.value
            val to = when {
                v > 1400f -> if (at > half - 8f) 2 else 1
                v < -1400f -> if (at < half + 8f) 0 else 1
                at < (top + half) / 2f -> 0
                at < (half + h) / 2f -> 1
                else -> 2
            }
            if (to == 2) f.close() else { f.full = to == 0 }
            y.animateTo(if (to == 2) h else if (to == 0) top else half, if (to == 2) tween(220, easing = Curves.accel) else tween(340, easing = Curves.decel))
        })

        // 内容高度跟着顶边走（半屏时底部按钮也在屏幕里）；往下关的那一段不再压扁，整块滑下去
        val bodyH = with(d) { (h - y.value.coerceAtMost(half)).toDp() }
        Column(
            Modifier.align(Alignment.TopCenter).widthIn(max = 720.dp).fillMaxWidth()
                .offset { IntOffset(0, y.value.roundToInt()) }
                .height(bodyH)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(Skin.sheet)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Box(Modifier.fillMaxWidth().height(22.dp).then(dragMod), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).clip(RoundedCornerShape(50)).background(Page.muted.copy(alpha = .4f)))
            }
            AnimatedContent(
                f.level,
                Modifier.weight(1f).fillMaxWidth().imePadding(),
                transitionSpec = {
                    val fwd = targetState > initialState
                    (slideInHorizontally(tween(340, easing = Curves.decel)) { w -> if (fwd) w else -w / 4 } + fadeIn(tween(340, easing = Curves.decel), initialAlpha = if (fwd) 1f else .5f)) togetherWith
                        (slideOutHorizontally(tween(if (fwd) 340 else 220, easing = if (fwd) Curves.decel else Curves.accel)) { w -> if (fwd) -w / 4 else w } + fadeOut(tween(if (fwd) 340 else 220), targetAlpha = if (fwd) .5f else 1f))
                },
                label = "finderLevel",
            ) { lv ->
                when (lv) {
                    0 -> ResultsView(dragMod)
                    1 -> BookView(dragMod)
                    else -> ReadView(dragMod)
                }
            }
        }
        }
    }
}

@Composable
private fun TopBtn(icon: Ic, label: String, onClick: () -> Unit) {
    Pressable(onClick, label = label) { pressed ->
        val k by animateFloatAsState(if (pressed) .94f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "finderBtn")
        Box(Modifier.graphicsLayer { scaleX = k; scaleY = k }.size(34.dp).clip(RoundedCornerShape(50)).background(if (pressed) veil(.08f) else Color.Transparent), contentAlignment = Alignment.Center) {
            SvgIcon(icon, Page.ink, 22.dp, stroke = 2f)
        }
    }
}

private val hues = listOf(0xFF5B4A3C to 0xFF2C241E, 0xFF3F5560 to 0xFF1D2A31, 0xFF5A3D44 to 0xFF2A1B20, 0xFF4A5340 to 0xFF22281C, 0xFF4B4466 to 0xFF231F33, 0xFF6A5536 to 0xFF30261A)

/** 封面：不拉网站的图，书脊色块 + 竖排书名；颜色按书名定，同一本书到哪都一个色。 */
@Composable
private fun CoverBox(name: String, w: Dp, h: Dp, font: Int) {
    val c = hues[(name.hashCode() and 0x7fffffff) % hues.size]
    Box(Modifier.size(w, h).clip(RoundedCornerShape(if (font > 12) 8.dp else 6.dp)).background(Brush.linearGradient(listOf(Color(c.first), Color(c.second))))) {
        Column(Modifier.align(Alignment.TopEnd).padding(top = (font * .75f).dp, end = (font * .75f).dp)) {
            name.substringBefore('（').substringBefore('(').take(if (font > 12) 6 else 5).forEach { ch -> Txt(ch.toString(), Color(0xFFEFE2CF), font.sp, family = FontFamily.Serif, weight = FontWeight.SemiBold, maxLines = 1) }
        }
    }
}

// ───────── 结果 ─────────

@Composable
private fun ResultsView(dragMod: Modifier) {
    val f = BookFinder
    val focus = LocalFocusManager.current
    val req = remember { FocusRequester() }
    LaunchedEffect(f.wantFocus) { if (f.wantFocus) { kotlinx.coroutines.delay(360); runCatching { req.requestFocus() }; f.wantFocus = false } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(50.dp).then(dragMod).padding(start = 10.dp, end = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TopBtn(FinderIc.close, "关闭") { f.close() }
            Spacer(Modifier.width(6.dp))
            Row(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(50)).background(Skin.tint(.1f)).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                SvgIcon(FinderIc.search, Page.muted, 17.dp, stroke = 1.8f)
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    f.query, { f.query = it },
                    Modifier.weight(1f).focusRequester(req).onFocusChanged { if (it.isFocused) f.full = true },
                    singleLine = true,
                    textStyle = TextStyle(color = Page.ink, fontSize = 16.sp),
                    cursorBrush = SolidColor(Skin.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus(); f.search() }),
                    decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (f.query.isEmpty()) Txt("书名或作者", Page.muted, 16.sp); inner() } },
                )
                val has = f.query.isNotEmpty()
                val a by animateFloatAsState(if (has) 1f else 0f, tween(180, easing = Curves.standard), label = "finderClr")
                Pressable({ f.query = "" }, Modifier.graphicsLayer { alpha = a; scaleX = .6f + .4f * a; scaleY = .6f + .4f * a }, enabled = has, label = "清空") { pressed ->
                    Box(Modifier.size(28.dp).clip(RoundedCornerShape(50)).background(if (pressed) veil(.1f) else Color.Transparent), contentAlignment = Alignment.Center) { SvgIcon(FinderIc.close, Page.muted, 14.dp, stroke = 2f) }
                }
            }
        }
        // 进度：细条跟着搜完的书源数走；搜完淡出
        val frac by animateFloatAsState(if (f.total == 0) 0f else f.done / f.total.toFloat(), tween(240, easing = Curves.standard), label = "finderProg")
        val barA by animateFloatAsState(if (f.searching) 1f else 0f, tween(220, easing = Curves.standard), label = "finderProgA")
        Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(2.dp).graphicsLayer { alpha = barA }) {
            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(50)).background(Skin.accent))
        }
        val stat = when {
            f.searching -> if (f.total == 0) "正在搜" else "${f.total} 个书源，搜完 ${f.done} 个"
            f.found.isNotEmpty() -> "${f.found.size} 本 · ${f.total} 个书源"
            else -> ""
        }
        Txt(stat, Page.muted, 12.5.sp, Modifier.height(30.dp).padding(start = 20.dp, top = 8.dp), maxLines = 1)
        if (f.found.isEmpty() && !f.searching && f.note.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(f.note, Page.muted, 15.sp, align = TextAlign.Center)
                if (f.total == 0) {
                    Spacer(Modifier.height(14.dp))
                    PillBtn("去加书源", false) { f.close(); BookUi.openSources() }
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp)) {
            itemsIndexed(f.found, key = { _, b -> b.name + "\u0000" + b.author }) { _, b -> HitRow(b) }
            item { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun HitRow(b: BookStore.Found) {
    // 进来时上浮 8dp + 淡入，300ms 减速
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) { rise.animateTo(1f, tween(300, easing = Curves.decel)) }
    Pressable({ BookFinder.openBook(b) }, Modifier.padding(bottom = 6.dp).fillMaxWidth().graphicsLayer { alpha = rise.value; translationY = (1f - rise.value) * 8.dp.toPx() }, label = b.name) { pressed ->
        val k by animateFloatAsState(if (pressed) .985f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "hitK")
        Row(Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.clip(RoundedCornerShape(16.dp)).background(Skin.tint(if (pressed) .2f else .1f)).padding(12.dp)) {
            CoverBox(b.name, 60.dp, 82.dp, 12)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).height(82.dp)) {
                Txt(b.name, Page.ink, 16.sp, weight = FontWeight.SemiBold, maxLines = 1)
                Txt(listOfNotNull(b.author.ifBlank { null }, b.kind?.replace(",", " · ")).joinToString(" · "), Page.muted, 13.sp, maxLines = 1)
                Txt(b.latest.orEmpty(), Page.muted, 13.sp, maxLines = 1)
                Spacer(Modifier.weight(1f))
                Txt("${b.hits.size} 个书源", Skin.accent, 12.5.sp, weight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PillBtn(text: String, solid: Boolean, onClick: () -> Unit) {
    Pressable(onClick, label = text) { pressed ->
        val k by animateFloatAsState(if (pressed) .97f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "finderPill")
        val bg by animateColorAsState(if (solid) Skin.accent else Skin.tint(if (pressed) .22f else .1f), tween(180, easing = Curves.standard), label = "finderPillBg")
        Box(Modifier.graphicsLayer { scaleX = k; scaleY = k }.height(44.dp).clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
            Txt(text, if (solid) Skin.onAccent else Page.ink, 15.sp, maxLines = 1)
        }
    }
}

// ───────── 详情 ─────────

@Composable
private fun BookView(dragMod: Modifier) {
    val f = BookFinder
    val b = f.book ?: return
    val p = f.picks[f.pick]
    val state = rememberLazyListState()
    var introOpen by remember(b) { mutableStateOf(false) }
    var srcOpen by remember(b) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(50.dp).then(dragMod).padding(start = 10.dp, end = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TopBtn(FinderIc.back, "返回") { f.back() }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = state, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            item(key = "head") {
                Row(Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 16.dp)) {
                    CoverBox(b.name, 92.dp, 126.dp, 16)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Txt(b.name, Page.ink, 21.sp, weight = FontWeight.SemiBold, lineHeight = 28.sp, maxLines = 3)
                        Txt(b.author, Page.muted, 14.sp, Modifier.padding(top = 2.dp), maxLines = 1)
                        val tags = (p?.book?.kind ?: b.kind).orEmpty().split(',', '，', ' ', '·').map { it.trim() }.filter { it.isNotEmpty() }.take(4)
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            tags.forEach { t -> Box(Modifier.height(24.dp).clip(RoundedCornerShape(50)).background(Skin.tint(.1f)).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) { Txt(t.take(8), Page.muted, 12.5.sp, maxLines = 1) } }
                        }
                    }
                }
            }
            val intro = (p?.book?.intro ?: b.intro).orEmpty().trim()
            if (intro.isNotEmpty()) item(key = "intro") {
                Column(Modifier.padding(horizontal = 8.dp)) {
                    Txt(intro, Page.ink.copy(alpha = .82f), 14.5.sp, lineHeight = 25.sp, maxLines = if (introOpen) Int.MAX_VALUE else 3)
                    if (intro.length > 70) Pressable({ introOpen = !introOpen }, Modifier.padding(top = 2.dp, bottom = 12.dp), label = "展开简介") { pressed ->
                        Box(Modifier.height(28.dp).graphicsLayer { alpha = if (pressed) .6f else 1f }, contentAlignment = Alignment.CenterStart) { Txt(if (introOpen) "收起" else "展开", Skin.accent, 13.sp) }
                    } else Spacer(Modifier.height(14.dp))
                }
            }
            // 书源一行：点开换书源；每个书源的章数是它自己目录拿回来的数
            item(key = "src") {
                val many = b.hits.size > 1
                val best = f.picks.entries.maxByOrNull { it.value.toc.size }?.key
                Pressable({ if (many) srcOpen = !srcOpen }, Modifier.fillMaxWidth(), label = "换书源") { pressed ->
                    val k by animateFloatAsState(if (pressed && many) .985f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "srcRowK")
                    Row(Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.clip(RoundedCornerShape(14.dp)).background(Skin.tint(if (pressed && many) .2f else .1f)).padding(start = 14.dp, end = 12.dp, top = 13.dp, bottom = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        Txt(b.hits[f.pick].src.bookSourceName, Page.ink, 15.sp, Modifier.weight(1f), weight = FontWeight.SemiBold, maxLines = 1)
                        Txt(srcStat(f.pick) + if (many && best == f.pick && p != null) " · 最全" else "", Page.muted, 13.sp, maxLines = 1)
                        if (many) {
                            val rot by animateFloatAsState(if (srcOpen) 90f else 0f, tween(220, easing = Curves.standard), label = "srcChev")
                            Spacer(Modifier.width(4.dp))
                            SvgIcon(KI.chev, Page.muted, 15.dp, stroke = 2f, modifier = Modifier.graphicsLayer { rotationZ = rot })
                        }
                    }
                }
                androidx.compose.animation.AnimatedVisibility(srcOpen, enter = androidx.compose.animation.expandVertically(tween(220, easing = Curves.standard)) + fadeIn(tween(220)), exit = androidx.compose.animation.shrinkVertically(tween(180, easing = Curves.standard)) + fadeOut(tween(140))) {
                    Column(Modifier.padding(top = 6.dp)) {
                        b.hits.take(6).forEachIndexed { i, h ->
                            Pressable({ f.choose(i); srcOpen = false }, Modifier.fillMaxWidth(), label = h.src.bookSourceName) { pressed ->
                                Row(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(if (pressed) Skin.tint(.1f) else Color.Transparent).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Txt(h.src.bookSourceName, if (i == f.pick) Skin.accent else Page.ink, 14.5.sp, Modifier.weight(1f), maxLines = 1)
                                    Txt(srcStat(i), Page.muted, 13.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            val err = f.pickErr[f.pick]
            when {
                p != null -> {
                    item(key = "toc") {
                        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                            Txt("目录", Page.ink, 17.sp, Modifier.weight(1f), weight = FontWeight.SemiBold)
                            Txt("${p.toc.count { !it.isVolume }} 章", Page.muted, 13.sp)
                        }
                    }
                    itemsIndexed(p.toc, key = { i, _ -> "c$i" }) { i, c ->
                        if (c.isVolume) Txt(c.title, Page.muted, 13.sp, Modifier.padding(start = 10.dp, top = 12.dp, bottom = 6.dp), maxLines = 1)
                        else Pressable({ f.read(i) }, Modifier.fillMaxWidth(), label = c.title) { pressed ->
                            Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(12.dp)).background(if (pressed) Skin.tint(.1f) else Color.Transparent).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                                Txt(c.title, Page.ink, 15.sp, maxLines = 1)
                            }
                        }
                    }
                }
                err != null -> item(key = "err") { DiagBox("目录没拿到\n书：${b.name}\n书源：${b.hits[f.pick].src.bookSourceName}（${b.hits[f.pick].src.bookSourceUrl}）\n$err") }
                else -> item(key = "wait") { Txt("正在拿目录", Page.muted, 14.sp, Modifier.fillMaxWidth().padding(top = 28.dp), align = TextAlign.Center) }
            }
        }
        if (p != null) DownloadFoot(p)
    }
}

private fun srcStat(i: Int): String {
    val f = BookFinder
    return f.picks[i]?.let { "${it.toc.count { c -> !c.isVolume }} 章" } ?: if (f.pickErr[i] != null) "没拿到" else "…"
}

/** 底部：下载全本（按钮自己变进度）；下完出两个导出；停了给继续和诊断框。 */
@Composable
private fun DownloadFoot(p: BookStore.Pick) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dl = BookStore.dlOf(p)
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 14.dp).navigationBarsPadding()) {
        val running = dl != null && dl.state == 0
        val done = dl != null && dl.state == 1
        if (dl != null && dl.state == 2) {
            Txt(dl.why, Skin.danger, 12.5.sp, Modifier.padding(bottom = 6.dp), maxLines = 2)
            if (dl.diag.isNotEmpty()) Box(Modifier.padding(bottom = 8.dp)) { DiagBox(dl.diag) }
        }
        Pressable({
            if (dl == null) { BookStore.start(p) } else if (dl.state == 2) { BookStore.resume(dl) }
        }, Modifier.fillMaxWidth(), enabled = !done, label = "下载全本") { pressed ->
            val k by animateFloatAsState(if (pressed && !running) 1.04f else 1f, tween(if (pressed) 90 else 180, easing = Curves.standard), label = "dlK")
            val bg by animateColorAsState(if (running || done) Skin.tint(.1f) else Skin.accent, tween(220, easing = Curves.standard), label = "dlBg")
            val frac by animateFloatAsState(if (running && dl != null && dl.total > 0) dl.got / dl.total.toFloat() else 0f, tween(260, easing = Curves.standard), label = "dlFrac")
            Box(Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.height(50.dp).clip(RoundedCornerShape(50)).background(bg)) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Skin.accent.copy(alpha = .3f)))
                val label = when {
                    dl == null -> "下载全本"
                    running -> "${dl.got} / ${dl.total} 章"
                    done -> "已下载 · ${dl.total} 章"
                    else -> "继续下载"
                }
                Txt(label, if (running || done) Page.ink else Skin.onAccent, 16.sp, Modifier.align(Alignment.Center), weight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        androidx.compose.animation.AnimatedVisibility(done, enter = androidx.compose.animation.expandVertically(tween(260, easing = Curves.standard)) + fadeIn(tween(260)), exit = fadeOut(tween(140))) {
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("txt", "epub").forEach { fmt ->
                    Box(Modifier.weight(1f)) {
                        val did = dl != null && fmt in dl.exported
                        Pressable({
                            if (dl != null) scope.launch {
                                BookStore.export(dl, fmt)
                                    .onSuccess { Toast.makeText(ctx, "已存到 $it", Toast.LENGTH_SHORT).show() }
                                    .onFailure { Toast.makeText(ctx, "没存成：${it.message}", Toast.LENGTH_LONG).show() }
                            }
                        }, Modifier.fillMaxWidth(), label = "导出 $fmt") { pressed ->
                            val k by animateFloatAsState(if (pressed) .97f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "expK")
                            val bg by animateColorAsState(if (did) Skin.accent else Skin.tint(if (pressed) .22f else .1f), tween(180, easing = Curves.standard), label = "expBg")
                            Box(Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.height(44.dp).clip(RoundedCornerShape(50)).background(bg), contentAlignment = Alignment.Center) {
                                Txt("导出 $fmt", if (did) Skin.onAccent else Page.ink, 15.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ───────── 在线看一章 ─────────

@Composable
private fun ReadView(dragMod: Modifier) {
    val f = BookFinder
    val p = f.picks[f.pick] ?: return
    val c = p.toc.getOrNull(f.chapter) ?: return
    val scroll = rememberScrollState()
    LaunchedEffect(f.chapter) { scroll.scrollTo(0) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(50.dp).then(dragMod).padding(start = 10.dp, end = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TopBtn(FinderIc.back, "返回") { f.back() }
            Txt(p.book.name, Page.muted, 15.sp, Modifier.weight(1f).padding(end = 34.dp), align = TextAlign.Center, maxLines = 1)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(start = 26.dp, end = 26.dp, top = 8.dp, bottom = 40.dp)) {
            Txt(c.title, Page.ink, 21.sp, Modifier.padding(top = 8.dp, bottom = 22.dp), lineHeight = 30.sp, family = FontFamily.Serif, weight = FontWeight.SemiBold)
            val t = f.text
            when {
                t != null -> t.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { para ->
                    Txt("　　$para", Page.ink.copy(alpha = .9f), 17.5.sp, Modifier.padding(bottom = 14.dp), lineHeight = 33.sp, family = FontFamily.Serif)
                }
                f.textErr.isNotEmpty() -> DiagBox(f.textErr)
                else -> Txt("正在取这一章", Page.muted, 14.sp, Modifier.fillMaxWidth().padding(top = 40.dp), align = TextAlign.Center)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 14.dp).navigationBarsPadding(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val hasPrev = (0 until f.chapter).any { !p.toc[it].isVolume }
            val hasNext = (f.chapter + 1 until p.toc.size).any { !p.toc[it].isVolume }
            listOf(Triple("上一章", hasPrev, -1), Triple("下一章", hasNext, 1)).forEach { (label, on, dir) ->
                Pressable({ f.step(dir) }, Modifier.weight(1f), enabled = on, label = label) { pressed ->
                    val k by animateFloatAsState(if (pressed) .97f else 1f, tween(if (pressed) 70 else 180, easing = Curves.standard), label = "readK")
                    Box(Modifier.fillMaxWidth().graphicsLayer { scaleX = k; scaleY = k }.height(46.dp).clip(RoundedCornerShape(50)).background(Skin.tint(if (pressed) .22f else .1f)), contentAlignment = Alignment.Center) {
                        Txt(label, Page.ink, 15.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
