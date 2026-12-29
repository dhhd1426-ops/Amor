package com.fuguang.lueying

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val warm: Color get() = Skin.accent
private val globe = Ic("M4 12h16M12 4c2.4 2.5 2.4 13.5 0 16M12 4c-2.4 2.5-2.4 13.5 0 16", circles = listOf(floatArrayOf(12f, 12f, 8f)))
private val chevron = Ic("M9.5 6l6 6-6 6")
private val check = Ic("M5 12.5l4.5 4.5L19 7.5")
private val barIc = Ic("M8.5 3h7A1.5 1.5 0 0 1 17 4.5v15a1.5 1.5 0 0 1-1.5 1.5h-7A1.5 1.5 0 0 1 7 19.5v-15A1.5 1.5 0 0 1 8.5 3M7 7.500h10")
private val eyeIc = Ic("M2.500 13.500C5.500 8.500 9 6.500 13 6.500C16.500 6.500 19 8 21.500 5.500C20.500 10 19.500 12 17.500 13.500C14.500 17 7.500 17.500 2.500 13.500M12 8.500v6")
private val plus = Ic("M12 5v14M5 12h14")
private val play = Ic("M8 5.5v13l10.5-6.5Z")

/** 「我的 → 功能」：她会的本事。现在只有联网搜索，以后新加的也放这一页。 */
@Composable
internal fun FeaturesPage(store: AssistantStore, onBack: () -> Unit, onSearch: () -> Unit, onSkills: () -> Unit, onGpt: () -> Unit, onSandbox: () -> Unit, onPhone: () -> Unit, onDuo: () -> Unit, onAdb: () -> Unit) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
        CardPageHead("功能", onBack = onBack)
        val src = WebSearch.source(WebSearch.use)
        Column(Modifier.spot("web")) {
        MineRow(0, 1f, "联网搜索", if (WebSearch.on) "${src.name} · 最多 ${WebSearch.max} 条" else "关着", onSearch, glyph = { SvgIcon(globe, warm, 19.dp) }) {
            if (WebSearch.on) { Box(Modifier.size(6.dp).background(warm, CircleShape)); Spacer(Modifier.width(7.dp)) }
            Txt(if (WebSearch.on) "开着" else "关着", Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
        }
        Spacer(Modifier.height(6.dp))
        val mine = Skills.of(); val on = mine.count { it.on }; val hers = mine.count { it.by == "her" }
        Column(Modifier.spot("skills")) {
        MineRow(1, 1f, "技能", if (!Skills.on) "关着" else if (mine.isEmpty()) "还没有 · 她能自己找来装" else "$on 个在用" + (if (hers > 0) " · 她自己装了 $hers 个" else ""), onSkills, glyph = { SvgIcon(skillIcon, warm, 19.dp) }) {
            if (Skills.on) { Box(Modifier.size(6.dp).background(warm, CircleShape)); Spacer(Modifier.width(7.dp)) }
            Txt(if (Skills.on) "开着" else "关着", Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.spot("gpt")) {
        MineRow(2, 1f, "GPT 控制台", gptSub(store), onGpt, glyph = { SvgIcon(gptGlyph, warm, 19.dp) }) {
            if (Gpt.on) { Box(Modifier.size(6.dp).background(warm, CircleShape)); Spacer(Modifier.width(7.dp)) }
            Txt(if (Gpt.on) "开着" else "关着", Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
        }
        Spacer(Modifier.height(6.dp))
        // 沙箱（Sbx.kt）：手机里的 Ubuntu，她在里面跑命令、读写文件
        Column(Modifier.spot("sandbox")) {
        MineRow(3, 1f, "沙箱", if (Sbx.ready) "Ubuntu " + Sbx.version.ifEmpty { "24.04" } else if (Sbx.busy) "正在安装" else "还没装", onSandbox, glyph = { SvgIcon(SbxI.container, warm, 19.dp, stroke = 1.6f) }) {
            if (Sbx.ready) { Box(Modifier.size(6.dp).background(warm, CircleShape)); Spacer(Modifier.width(7.dp)) }
            Txt(if (Sbx.ready) "已安装" else "未安装", Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
        }
        Spacer(Modifier.height(6.dp))
        // 手机操控（PhonePage.kt）：她看屏幕、替你点按和输入
        val phoneOn = Phone.on(); val phoneReady = phoneOn && PhoneA11y.live != null
        Column(Modifier.spot("phone")) {
        MineRow(4, 1f, "手机操控", if (!phoneOn) "关着" else if (phoneReady) "看屏幕、替你点按" else "还差一步：无障碍", onPhone, glyph = { SvgIcon(KI.hand, warm, 19.dp, stroke = 1.6f) }) {
            if (phoneReady) { Box(Modifier.size(6.dp).background(warm, CircleShape)); Spacer(Modifier.width(7.dp)) }
            Txt(if (phoneReady) "开着" else if (phoneOn) "未就绪" else "关着", Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
        }
        Spacer(Modifier.height(6.dp))
        // 双机互联（DuoLink.kt）：一台放兜里当主机，另一台显示它的虚拟屏
        Column(Modifier.spot("duo")) {
        MineRow(5, 1f, "双机互联", Duo.peer, onDuo, glyph = { SvgIcon(duoIc, warm, 19.dp, stroke = 1.6f) }) {
            if (Duo.awake || Duo.hold) { Box(Modifier.size(6.dp).background(warm, CircleShape)); Spacer(Modifier.width(7.dp)) }
            Txt(if (Duo.live || Duo.hold) "连着" else if (Duo.peer.isEmpty()) "未连接" else if (Duo.awake) "等它连接" else "关着", Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
        }
        Spacer(Modifier.height(6.dp))
        // 无线调试（Adb.kt）：她自己写命令看手机、调手机
        Column(Modifier.spot("adb")) {
        MineRow(6, 1f, "无线调试", if (AdbMock.place.isNotEmpty()) "虚拟定位在${AdbMock.place}" else "", onAdb, glyph = { SvgIcon(adbIc, warm, 19.dp, stroke = 1.6f) }) {
            if (Adb.on && Adb.state == "ok") { Box(Modifier.size(6.dp).background(warm, CircleShape)); Spacer(Modifier.width(7.dp)) }
            Txt(Adb.word(), Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
        }
        Spacer(Modifier.height(6.dp))
        // 书源（BookUi.kt）：找书下书用的 Legado 书源；点开那层里「＋」贴网上别人整理的合集链接或 JSON，「仓库」是自带的几份
        val srcOn = BookStore.onCount()
        Column(Modifier.spot("booksource")) {
        MineRow(7, 1f, "书源", if (BookStore.count() == 0) "还没有 · 贴链接导入" else "$srcOn 个在用", { BookUi.openSources() }, glyph = { SvgIcon(KI.book, warm, 19.dp, stroke = 1.6f) }) {
            if (srcOn > 0) { Box(Modifier.size(6.dp).background(warm, CircleShape)); Spacer(Modifier.width(7.dp)) }
            Txt(if (BookStore.count() == 0) "未添加" else "${BookStore.count()} 个", Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
        }
        // 隐藏状态栏（HideBar.kt）：只有小米有。点开是授权和诊断
        if (HideBar.here) {
            Spacer(Modifier.height(6.dp))
            Column(Modifier.spot("hidebar")) {
                MineRow(8, 1f, "隐藏状态栏", if (HideBar.busy) "正在生效" else if (!HideBar.on) (if (HideBar.wide) "还没放出来，点开再试" else "") else if (HideBar.wide) "桌面、锁屏、抖音都藏着" else "只藏了 Amor，还差授权", { HideBar.open() }, glyph = { SvgIcon(barIc, warm, 19.dp, stroke = 1.6f) }) {
                    if (HideBar.on && !HideBar.wide && !HideBar.busy) { Txt("去授权", warm, 13.sp); Spacer(Modifier.width(10.dp)) }
                    CardSwitch(HideBar.on, "隐藏状态栏") { v -> HideBar.set(v); if (v && !HideBar.granted) HideBar.open(false) }
                }
            }
        }
        // 桌面沙眼（DeskEye.kt）：桌面右上角会眨、会看手指的眼睛。点开调样子和位置
        Spacer(Modifier.height(6.dp))
        val eyeCtx = LocalContext.current; val eyeCan = remember(Keep.ver) { DeskPet.canDraw(eyeCtx) }
        Column(Modifier.spot("deskeye")) {
            MineRow(9, 1f, "桌面沙眼", "", { DeskEye.open() }, glyph = { SvgIcon(eyeIc, warm, 19.dp, stroke = 1.6f) }) {
                if (DeskEye.on && !eyeCan) { Txt("去允许", warm, 13.sp); Spacer(Modifier.width(10.dp)) }
                CardSwitch(DeskEye.on, "桌面沙眼") { v -> DeskEye.turn(v); if (v && !eyeCan) DeskPet.askPermission(eyeCtx) }
            }
        }
    }
}

/** 一家的小方块：底色 + 字。 */
@Composable
private fun Logo(s: SearchSource, size: Dp) {
    Box(Modifier.size(size).background(Color(s.tint), RoundedCornerShape(size * .3f)), contentAlignment = Alignment.Center) {
        Txt(s.letter, Skin.onAccent, (size.value * (if (s.letter.length > 1) .36f else .44f)).sp, family = Serif, maxLines = 1)
    }
}

@Composable
private fun Label(text: String) = Txt(text, Page.muted, 11.sp, Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp), spacing = ls(2.75f, 11f))

/**
 * 「联网搜索」：开关；用哪一家（点一家打 ✓；要 Key 的右边 › 进设置；没填 Key 的点了直接进设置）；
 * 「添加一家」原地展开一格格；通用：最多几条结果、最多等几秒。
 */
@Composable
internal fun SearchPage(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val haptic = LocalHapticFeedback.current
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
        CardPageHead("联网搜索", onBack = onBack)
        Row(Modifier.fillMaxWidth().background(CardBlock, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("让她联网搜索", Page.ink, 15.sp)
                Txt("问到最新的事、价格、新闻时，她自己去查", Page.muted, 12.sp, Modifier.padding(top = 3.dp))
            }
            CardSwitch(WebSearch.on, "联网搜索") { WebSearch.on = it; WebSearch.save() }
        }
        Label("用哪一家")
        Column(Modifier.fillMaxWidth().background(CardBlock, RoundedCornerShape(18.dp)).padding(6.dp)) {
            WebSearch.added.forEach { id ->
                val s = WebSearch.source(id)
                val on = WebSearch.use == id
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PressSurface(
                        {
                            WebSearch.use = id; WebSearch.save(); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            if (!WebSearch.ready(id)) onOpen(id)
                        },
                        Modifier.weight(1f), shape = RoundedCornerShape(14.dp), fill = if (on) warm.copy(alpha = .12f) else Color.Transparent, pressScale = .98f, label = "用 ${s.name}",
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Logo(s, 32.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Txt(s.name, Page.ink, 14.5.sp, maxLines = 1)
                                Txt(if (WebSearch.ready(id)) s.sub else if (s.needUrl) "还没填地址" else "还没填 Key", Page.muted, 11.5.sp, Modifier.padding(top = 2.dp), maxLines = 1)
                            }
                            if (on) SvgIcon(check, warm, 18.dp, stroke = 1.8f)
                        }
                    }
                    if (!s.free) PressSurface({ onOpen(id) }, Modifier.size(36.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .9f, label = "设置 ${s.name}") {
                        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
                    }
                }
            }
            Pressable({ picking = !picking }, Modifier.fillMaxWidth(), label = "添加一家") { pr ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    SvgIcon(plus, if (pr) Page.ink else Page.muted, 16.dp, stroke = 1.7f)
                    Spacer(Modifier.width(10.dp))
                    Txt("添加一家", if (pr) Page.ink else Page.muted, 13.5.sp)
                }
            }
            AnimatedVisibility(
                picking,
                enter = expandVertically(spring(dampingRatio = .85f, stiffness = 420f), expandFrom = Alignment.Top) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(220, easing = Curves.standard), shrinkTowards = Alignment.Top) + fadeOut(tween(140)),
            ) {
                val rest = WebSearch.sources.filter { it.id !in WebSearch.added }
                Column(Modifier.padding(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (rest.isEmpty()) Txt("都加上了", Page.muted, 12.sp, Modifier.padding(8.dp))
                    rest.chunked(3).forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            line.forEach { s ->
                                PressSurface({ picking = false; WebSearch.add(s.id); if (!s.free) onOpen(s.id) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp), pressScale = .95f, label = "添加 ${s.name}") {
                                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Logo(s, 30.dp)
                                        Txt(s.name, Page.ink.copy(alpha = .86f), 12.sp, Modifier.padding(top = 6.dp), maxLines = 1)
                                        Txt(s.sub, Page.muted.copy(alpha = .6f), 10.sp, maxLines = 1)
                                    }
                                }
                            }
                            repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        Label("通用")
        StepRow("最多几条结果", WebSearch.max, 1..20) { WebSearch.max = it; WebSearch.save() }
        Spacer(Modifier.height(6.dp))
        StepRow("最多等几秒", WebSearch.wait, 2..30) { WebSearch.wait = it; WebSearch.save() }
        Txt("搜到的网页她会在回答里注明出处。", Page.muted.copy(alpha = .55f), 11.5.sp, Modifier.padding(start = 8.dp, top = 12.dp, bottom = 8.dp))
    }
}

@Composable
private fun StepRow(title: String, v: Int, range: IntRange, onChange: (Int) -> Unit) {
    val haptic = LocalHapticFeedback.current
    Row(Modifier.fillMaxWidth().background(CardBlock, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(title, Page.ink, 15.sp, Modifier.weight(1f))
        listOf(-1, 1).forEach { d ->
            if (d == 1) Txt("$v", Page.ink, 15.sp, Modifier.width(32.dp), maxLines = 1, align = androidx.compose.ui.text.style.TextAlign.Center)
            val ok = (v + d) in range
            PressSurface({ if (ok) { onChange(v + d); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }, Modifier.size(36.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .88f, enabled = ok, label = if (d < 0) "少一点" else "多一点") {
                Txt(if (d < 0) "−" else "+", Page.ink.copy(alpha = if (ok) .86f else .3f), 18.sp)
            }
        }
    }
}

/** 某一家：Key、地址（停手就存）、这家自己的选项、去拿 Key、试搜一下、移除。 */
@Composable
internal fun SearchSourcePage(id: String, onBack: () -> Unit) {
    val s = WebSearch.source(id)
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var c by remember(id) { mutableStateOf(WebSearch.cfgOf(id)) }
    fun put(n: SearchCfg) { c = n; WebSearch.setCfg(id, n) }
    var q by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<Hit>?>(null) }
    var err by remember { mutableStateOf("") }
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
        CardPageHead(s.name, s.sub, onBack = onBack)
        if (!s.free) {
            Label("API KEY")
            CardField(c.key, { put(c.copy(key = it.trim())) }, if (s.needUrl) "不需要可以空着" else if (id == "deepseek") "空着就用聊天里 DeepSeek 的 Key" else "贴进来，自动保存")
            val borrowed = if (id == "deepseek" && c.key.isBlank()) WebSearch.keyOf(id) else ""
            if (borrowed.isNotEmpty()) Row(Modifier.padding(start = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(warm, CircleShape))
                Spacer(Modifier.width(7.dp))
                Txt("正在用聊天里的 Key · sk-…${borrowed.takeLast(4)}", warm, 11.5.sp)
            }
            Label(if (s.needUrl) "地址" else "自定义地址（可选）")
            CardField(c.url, { put(c.copy(url = it.trim())) }, if (s.needUrl) "https://你的 searxng 地址" else "用官方地址就空着")
        }
        if (s.opts.isNotEmpty()) {
            Label(s.optName)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { s.opts.forEachIndexed { i, (name, _) -> ChoiceChip(name, c.opt == i) { put(c.copy(opt = i)) } } }
            if (s.optHint.isNotEmpty()) Txt(s.optHint, Page.muted.copy(alpha = .55f), 11.5.sp, Modifier.padding(start = 8.dp, top = 6.dp))
        }
        if (s.site.isNotEmpty()) Pressable({ InBrowser.open("https://${s.site}") }, label = "去 ${s.site} 拿 Key") { pr ->
            Txt("去 ${s.site.substringBefore('/')} 拿 Key ↗", warm.copy(alpha = if (pr) .7f else 1f), 12.5.sp, Modifier.padding(start = 8.dp, top = 12.dp))
        }
        Label("试搜一下")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { CardField(q, { q = it }, "比如：今天杭州天气") }
            Spacer(Modifier.width(8.dp))
            PressSurface(
                {
                    if (busy) return@PressSurface
                    busy = true; err = ""; hits = null
                    scope.launch {
                        runCatching { WebSearch.search(id, q.trim().ifEmpty { "今天杭州天气" }, minOf(WebSearch.max, 5)) }
                            .onSuccess { hits = it; if (it.isEmpty()) err = "没查到东西，换个词试试" }
                            .onFailure { err = it.message ?: "没连上" }
                        busy = false
                    }
                },
                Modifier.size(44.dp), shape = CircleShape, fill = warm, pressedFill = warm.copy(alpha = .85f), pressScale = .92f, label = "试搜",
            ) { if (busy) LoadRing(Skin.onAccent, 18.dp) else SvgIcon(play, Skin.onAccent, 16.dp, stroke = 1.6f) }
        }
        if (err.isNotEmpty()) Txt(err, Skin.danger, 12.sp, Modifier.padding(start = 8.dp, top = 10.dp))
        hits?.forEach { h ->
            Column(Modifier.padding(top = 6.dp).fillMaxWidth().background(CardBlock, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Txt(h.title, Page.ink, 13.5.sp, maxLines = 2)
                Txt(h.url.removePrefix("https://").removePrefix("http://").substringBefore('/'), warm.copy(alpha = .8f), 11.sp, Modifier.padding(top = 2.dp), maxLines = 1)
                if (h.text.isNotBlank()) Txt(h.text, Page.muted, 12.sp, Modifier.padding(top = 4.dp), maxLines = 3, lineHeight = 19.sp)
            }
        }
        Pressable({ WebSearch.remove(id); onBack() }, label = "移除这一家") { pr ->
            Txt("移除这一家", Skin.danger.copy(alpha = if (pr) .6f else 1f), 13.sp, Modifier.padding(start = 8.dp, top = 18.dp, bottom = 8.dp))
        }
    }
}
