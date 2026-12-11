package com.fuguang.lueying

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** 「我的」卡片的开关：侧栏头像记下自己的中心（卡片从这里长出、缩回这里），点一下 open。 */
object MineCard : FloatCard()

private val person = Ic("M5.5 19.5c.9-3.4 3.4-5.3 6.5-5.3s5.6 1.9 6.5 5.3", circles = listOf(floatArrayOf(12f, 8.5f, 3.4f)))
private val chevron = Ic("M9.5 6l6 6-6 6")
private val taskIc = Ic("M12 20a7.5 7.5 0 1 0 0-15 7.5 7.5 0 0 0 0 15ZM12 8.5v4l2.6 1.8M9.5 2.5h5")
private val tune = Ic("M6 4v5M6 14v6M12 4v2M12 11v9M18 4v9M18 18v2", circles = listOf(floatArrayOf(6f, 11.5f, 2.3f), floatArrayOf(12f, 8.5f, 2.3f), floatArrayOf(18f, 15.5f, 2.3f)))
private val warm: Color get() = Skin.accent
private val warmInk: Color get() = Skin.onAccent

/** 页面深度：往深处走新页从右边进，往回走从左边进。 */
private fun depth(s: String) = when {
    s == "mine" -> 0
    s == "assistant" || s == "usage" || s == "mcp" || s == "about" || s == "features" || s == "theme" || s == "wallpaper" || s == "whale" || s == "voice" -> 1
    s == "worldbook" -> 1
    s.startsWith("worldbook/") -> 2
    s == "persona" || s == "voice/api" || s.startsWith("mcp/") || s == "search" || s == "skills" || s == "gallery" || s == "gpt" || s == "sandbox" -> 2
    s.startsWith("search/") || s.startsWith("skills/") || s.startsWith("gallery/") -> 3
    s == "providers" || s == "memories" || s == "fold" -> 3
    s == "memprompt" -> 5
    else -> 4
}

/** 「我的」：统一的悬浮卡片（CenterCard.kt）。助理、记忆、MCP、关于这些二级页也在卡片里一页页推进。 */
@Composable
fun MineCardLayer(store: AssistantStore, nav: MineNav) {
    CenterCardLayer(
        MineCard, nav.screen, ::depth,
        onBack = {
            when (nav.screen) {
                "about", "theme", "wallpaper", "whale", "voice" -> { nav.screen = "mine"; true }
                "voice/api" -> { nav.screen = "voice"; true }
                else -> nav.screen != "mine" && nav.back()
            }
        },
        onClosed = { nav.screen = "mine"; nav.persona = ""; nav.entry = "" },
        above = { MemoryCardHost(); AvatarCropHost(); IconCropHost() },
    ) { screen, rise ->
        when (screen) {
            "mine" -> Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
                MineCardBody(store, rise, { nav.screen = it }) { x ->
                    SpotFlash.set(x.key)
                    when {
                        x.tab >= 0 -> nav.open(Memory.activeId, x.tab)
                        x.screen != "mine" -> { nav.screen = x.screen }
                    }
                }
            }
            "about" -> AboutPage { nav.screen = "mine" }
            "whale" -> WhalePage({ nav.screen = "mine" }, { MineCard.open = false; Whale.edit(true) }, { MineCard.open = false; Whale.dress(true) })
            "theme" -> ThemePage { nav.screen = "mine" }
            "wallpaper" -> WallpaperPage { nav.up("mine") }
            "voice" -> SpeechPage({ nav.screen = "mine" }) { nav.screen = "voice/api" }
            "voice/api" -> SpeechApiPage { nav.screen = "voice" }
            "features" -> FeaturesPage(store, { nav.up("mine") }, { nav.screen = "search" }, { nav.screen = "skills" }, { nav.screen = "gpt" }, { nav.screen = "sandbox" })
            "gpt" -> GptPage(store) { nav.up("features") }
            "skills" -> SkillsPage({ nav.up("features") }) { nav.screen = "skills/$it" }
            "search" -> SearchPage({ nav.up("features") }) { nav.screen = "search/$it" }
            "worldbook" -> WorldBookPage(screen, nav)
            "tasks" -> TasksPage { nav.up("mine") }
            else -> if (screen.startsWith("worldbook/")) WorldBookPage(screen, nav)
            else if (screen.startsWith("skills/")) SkillDetailPage(screen.removePrefix("skills/")) { nav.up("skills") }
            else if (screen.startsWith("search/")) SearchSourcePage(screen.removePrefix("search/")) { nav.up("search") }
            else Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                CompositionLocalProvider(LocalTitleEnd provides 36.dp) { MineSub(store, screen, true, 0.dp, nav) }
            }
        }
    }
}

@Composable
private fun MineCardBody(store: AssistantStore, t: Float, onGo: (String) -> Unit, onSpot: (SettingSpot) -> Unit) {
    val me = Memory.userName.trim()
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    Box(Modifier.fillMaxWidth().padding(start = 6.dp, end = if (Skin.wholeCards) 0.dp else 40.dp, bottom = 14.dp).mineRise(0, t)) {
        SearchHead(searching, query, { query = it }, { searching = true }, { searching = false; query = "" }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarFace(Avatars.ME, me.takeLast(1).ifEmpty { "你" }, Brush.linearGradient(listOf(warm, Color(0xFFB97F62))), 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Txt("我的", Page.ink, 19.sp, spacing = ls(2.6f, 19f), family = Serif)
                }
            }
        }
    }
    androidx.compose.animation.AnimatedContent(
        searching,
        transitionSpec = { androidx.compose.animation.fadeIn(tween(220, 80)) togetherWith androidx.compose.animation.fadeOut(tween(150)) },
        label = "mineSearch",
    ) { on ->
        if (on) SearchResults(query, { query = it }) { x ->
            searching = false; query = ""
            if (x.screen == "mine") SpotFlash.set(x.key) else onSpot(x)
        } else Column { MineCardList(store, t, onGo) }
    }
}

@Composable
private fun MineCardList(store: AssistantStore, t: Float, onGo: (String) -> Unit) {
    MineRow(1, t, "助理", "", { onGo("assistant") }, glyph = { SvgIcon(person, warm, 19.dp) }) {
        PersonaDot(Memory.active, 20.dp)
        Spacer(Modifier.width(6.dp))
        Txt(Memory.active.name, Page.muted, 13.5.sp, Modifier.widthIn(max = 96.dp), maxLines = 1)
        Spacer(Modifier.width(4.dp))
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(6.dp))
    MineRow(2, t, "功能", "", { onGo("features") }, glyph = { SvgIcon(tune, warm, 19.dp, stroke = 1.6f) }) {
        Txt(if (WebSearch.enabledCount > 0) "${WebSearch.enabledCount} 项" else "关", Page.muted, 13.5.sp, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(6.dp))
    MineRow(2, t, "世界书", "", { onGo("worldbook") }, glyph = { SvgIcon(KI.worldBook, warm, 19.dp, stroke = 1.6f) }) {
        Txt(if (WorldBooks.books.isEmpty()) "" else "${WorldBooks.books.size} 本", Page.muted, 13.5.sp, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(6.dp))
    // 书源（BookUi.kt）：找书下书用的 Legado 书源；点开是书源那层弹层
    MineRow(2, t, "书源", "", { BookUi.openSources() }, glyph = { SvgIcon(KI.book, warm, 19.dp, stroke = 1.6f) }) {
        Txt(if (BookStore.count() == 0) "" else "${BookStore.onCount()} 个", Page.muted, 13.5.sp, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(6.dp))
    // 定时任务：常驻后台开关 + 到点她来找你的那些（约定也在里面）
    MineRow(2, t, "定时任务", "", { onGo("tasks") }, glyph = { SvgIcon(taskIc, warm, 19.dp, stroke = 1.6f) }) {
        val on = Pacts.all.count { it.on }
        Txt(if (on == 0) "" else "$on 个", Page.muted, 13.5.sp, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(6.dp))
    MineUsageRow(store, t) { onGo("usage") }
    Txt("连接器", Page.muted, 11.sp, Modifier.padding(start = 8.dp, top = 14.dp, bottom = 8.dp).mineRise(2, t), spacing = ls(2.75f, 11f))
    val n = Mcp.servers.size
    val on = Mcp.enabled().size
    MineRow(
        4, t, "MCP 服务",
        if (n == 0) "" else Mcp.servers.filter { it.enabled }.joinToString("、") { it.name }.ifEmpty { "都关着" },
        { onGo("mcp") },
        glyph = { Txt("M", warm, 16.sp, family = Serif) },
    ) {
        if (n > 0) {
            Box(Modifier.size(6.dp).background(if (on > 0) warm else Page.muted.copy(alpha = .4f), CircleShape))
            Spacer(Modifier.width(7.dp))
            Txt("$on 个", Page.muted, 13.sp)
            Spacer(Modifier.width(4.dp))
        }
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(6.dp))
    // 语音（Speech.kt）：朗读她的回答
    Column(Modifier.spot("voice")) {
        MineRow(
            4, t, "语音",
            if (Speech.ready) "${Speech.prov.name} · ${Speech.voiceName()}" else "让她把回答读给你听",
            { onGo("voice") },
            glyph = { SvgIcon(Speech.wave, warm, 19.dp, stroke = 1.6f) },
        ) {
            if (Speech.ready && Speech.auto) {
                Box(Modifier.size(6.dp).background(warm, CircleShape))
                Spacer(Modifier.width(7.dp))
                Txt("自动朗读", Page.muted, 13.sp, maxLines = 1)
                Spacer(Modifier.width(4.dp))
            }
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
    }
    // 分组靠间距，不再给只有一两行的组写标题
    Spacer(Modifier.height(18.dp))
    MineRow(5, t, "主题", "", { onGo("theme") }, glyph = { ThemeGlyph(warm) }) {
        Txt(Skin.name(), Page.muted, 13.5.sp, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(6.dp))
    Column(Modifier.spot("wall")) {
        MineRow(5, t, "Wallpaper 引擎", "", { onGo("wallpaper") }, glyph = { SvgIcon(WallGlyph, warm, 19.dp, stroke = 1.5f) }) {
            Txt(Walls.name(), Page.muted, 13.5.sp, Modifier.widthIn(max = 150.dp), maxLines = 1)
            Spacer(Modifier.width(4.dp))
            SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
    }
    Spacer(Modifier.height(6.dp))
    Column(Modifier.spot("backup")) { BackupRow(6, t) }
    Spacer(Modifier.height(6.dp))
    MineRow(7, t, "鲸鱼娘", "", { onGo("whale") }, glyph = { SvgIcon(WhaleTail, warm, 19.dp, stroke = 1.4f) }) {
        Txt(if (!Whale.hasModel) "未导入" else if (Whale.error.isNotEmpty()) "出错" else if (Whale.prepping) "整理中" else if (Whale.show) "开" else "关", Page.muted, 13.5.sp, maxLines = 1)
        Spacer(Modifier.width(4.dp))
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(6.dp))
    MineRow(8, t, "关于 Vignette", "", { onGo("about") }, glyph = { SvgIcon(Icons.spark, warm, 18.dp, stroke = 1.1f) }) {
        SvgIcon(chevron, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
    }
    Spacer(Modifier.height(8.dp))
}

/** 关于：原来主页「关于」弹窗里的话。 */
@Composable
private fun AboutPage(onBack: () -> Unit) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
        CardPageHead("关于 Vignette", onBack = onBack)
        Txt("那些日子像掠过水面的影子，来不及看清，就已远去，只留下淡淡的怅惘。", Page.ink.copy(alpha = .86f), 13.5.sp, Modifier.padding(horizontal = 8.dp), lineHeight = 26.sp)
        Spacer(Modifier.height(16.dp))
        Txt("背景作品：WLOP-Sky2-海琴烟。作品版权归原作者所有。", Page.muted, 12.5.sp, Modifier.padding(horizontal = 8.dp), lineHeight = 24.sp)
    }
}
