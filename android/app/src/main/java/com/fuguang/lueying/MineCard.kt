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
private val plug = Ic("M5.5 13h4a1.5 1.5 0 0 1 1.5 1.5v4a1.5 1.5 0 0 1-1.5 1.5h-4A1.5 1.5 0 0 1 4 18.5v-4A1.5 1.5 0 0 1 5.5 13zM14.5 4h4A1.5 1.5 0 0 1 20 5.5v4a1.5 1.5 0 0 1-1.5 1.5h-4A1.5 1.5 0 0 1 13 9.5v-4A1.5 1.5 0 0 1 14.5 4zM7.5 13V9.5a2 2 0 0 1 2-2H13M16.5 11v3.5a2 2 0 0 1-2 2H11")
private val tune = Ic("M6 4v5M6 14v6M12 4v2M12 11v9M18 4v9M18 18v2", circles = listOf(floatArrayOf(6f, 11.5f, 2.3f), floatArrayOf(12f, 8.5f, 2.3f), floatArrayOf(18f, 15.5f, 2.3f)))
private val warm: Color get() = Skin.accent
private val warmInk: Color get() = Skin.onAccent

/** 页面深度：往深处走新页从右边进，往回走从左边进。 */
private fun depth(s: String) = when {
    s == "mine" -> 0
    s == "assistant" || s == "usage" || s == "mcp" || s == "about" || s == "update" || s == "features" || s == "theme" || s == "wallpaper" || s == "whale" || s == "voice" -> 1
    s == "worldbook" -> 1
    s.startsWith("worldbook/") -> 2
    s == "persona" || s == "voice/api" || s.startsWith("mcp/") || s == "search" || s == "skills" || s == "gallery" || s == "gpt" || s == "phone" || s == "duo" || s == "adb" -> 2
    s.startsWith("search/") || s.startsWith("skills/") || s.startsWith("gallery/") -> 3
    s == "providers" || s == "memories" || s == "fold" || s == "chatmodel" -> 3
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
                "update" -> { nav.up("mine"); true }
                "voice/api" -> { nav.screen = "voice"; true }
                else -> nav.screen != "mine" && nav.back()
            }
        },
        onClosed = { nav.screen = "mine"; nav.persona = ""; nav.entry = ""; nav.providerFrom = "" },
        above = { MemoryCardHost(); AvatarCropHost(); IconCropHost(); NewAssistantHost(nav) },
        // 第 1 级和用量页：页面是更深的底，上面一张张卡（毛玻璃主题没有实心的底，照旧）
        ground = { s -> if ((s == "mine" || s == "usage") && !Skin.frost) Page.ground else null },
        bareRoot = true,
    ) { screen, rise ->
        when (screen) {
            "mine" -> MineCardBody(store, rise, { nav.screen = it }, onWho = { SpotFlash.set("name"); nav.open(Memory.activeId, 0) }) { x ->
                SpotFlash.set(x.key)
                when {
                    x.tab >= 0 -> nav.open(Memory.activeId, x.tab)
                    x.screen != "mine" -> { nav.screen = x.screen }
                }
            }
            "about" -> AboutPage { nav.screen = "mine" }
            "update" -> AmorUpPage { nav.up("mine") }
            "whale" -> WhalePage({ nav.screen = "mine" }, { MineCard.open = false; Whale.edit(true) }, { MineCard.open = false; Whale.dress(true) })
            "theme" -> ThemePage { nav.screen = "mine" }
            "wallpaper" -> WallpaperPage { nav.up("mine") }
            "voice" -> SpeechPage({ nav.screen = "mine" }) { nav.screen = "voice/api" }
            "voice/api" -> SpeechApiPage { nav.screen = "voice" }
            "features" -> FeaturesPage(store, { nav.up("mine") }, { nav.screen = "search" }, { nav.screen = "skills" }, { nav.screen = "gpt" }, { MineCard.open = false; Shell.web = false; Shell.sbxEnv = true; Shell.tab = Shell.SBX }, { nav.screen = "phone" }, { nav.screen = "duo" }, { nav.screen = "adb" })
            "gpt" -> GptPage(store) { nav.up("features") }
            "adb" -> AdbPage { nav.up("features") }
            "phone" -> PhonePage({ nav.up("features") }) { MineCard.open = false; Shell.tab = Shell.CHAT }
            "duo" -> DuoPage { nav.up("features") }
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

/**
 * 「我的」第 1 级（原型 LnXTF6Swqfzztfc7AKrE5m）：顶上一行是菜单键（回侧栏）和搜索设置的放大镜，往上滚时菜单键旁边淡出小字「我的」；
 * 下面大标题「我的」，再一组一张连体卡：你 → 助理 / 用量 → 功能 / 世界书 → MCP 服务 / 语音 → 主题 / Wallpaper 引擎 / 鲸鱼娘 → 备份 / 关于。
 * 定时任务在侧栏「更多」里，这里不再放。
 */
@Composable
private fun MineCardBody(store: AssistantStore, t: Float, onGo: (String) -> Unit, onWho: () -> Unit, onSpot: (SettingSpot) -> Unit) {
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
        Box(Modifier.fillMaxWidth().offset(y = if (Skin.wholeCards) (-12).dp else 0.dp).padding(end = if (Skin.wholeCards) 0.dp else 40.dp).mineRise(0, t)) {
            SearchHead(searching, query, { query = it }, { searching = true }, { searching = false; query = "" }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ShellRound(ShellMenuIc, "对话和助理") { MineCard.open = false; Shell.menuTick++ }
                    Txt(
                        "我的", Page.ink, 16.sp,
                        Modifier.padding(start = 14.dp).graphicsLayer { alpha = ((scroll.value - 18.dp.toPx()) / 26.dp.toPx()).coerceIn(0f, 1f) },
                        weight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1,
                    )
                }
            }
        }
        androidx.compose.animation.AnimatedContent(
            searching, Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = { androidx.compose.animation.fadeIn(tween(220, 80)) togetherWith androidx.compose.animation.fadeOut(tween(150)) },
            label = "mineSearch",
        ) { on ->
            if (on) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                SearchResults(query, { query = it }) { x ->
                    searching = false; query = ""
                    if (x.screen == "mine") SpotFlash.set(x.key) else onSpot(x)
                }
            } else Column(Modifier.fillMaxSize().edgeFade(14.dp, 0.dp).verticalScroll(scroll).padding(bottom = 40.dp)) {
                Txt(
                    "我的", Page.ink, 26.sp,
                    Modifier.padding(start = 4.dp, top = 2.dp, bottom = 16.dp).mineRise(0, t).graphicsLayer { alpha = 1f - ((scroll.value - 18.dp.toPx()) / 26.dp.toPx()).coerceIn(0f, 1f) },
                    spacing = ls(.5f, 26f), weight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1,
                )
                MineCardList(store, t, onGo, onWho)
            }
        }
    }
}

@Composable
private fun MineTail(text: String) {
    if (text.isNotEmpty()) Txt(text, Page.muted, 13.5.sp, Modifier.widthIn(max = 150.dp), maxLines = 1)
}

@Composable
private fun MineCardList(store: AssistantStore, t: Float, onGo: (String) -> Unit, onWho: () -> Unit) {
    val ico = SideIco
    val her = Memory.active
    MineGroup(1, t) {
        val me = Memory.userName.trim()
        MineRow(
            // 用户定的：只有头像和他的名字，下面不放小字
            0, 1f, me.ifEmpty { "你" }, "", onWho,
            glyph = { Box(Modifier.padding(vertical = 6.dp)) { AvatarFace(Avatars.ME, me.takeLast(1).ifEmpty { "你" }, Brush.linearGradient(listOf(warm, Color(0xFFB97F62))), 40.dp) } },
            flat = true,
        ) {}
    }
    MineGroup(2, t) {
        MineRow(0, 1f, "助理", "", { onGo("assistant") }, glyph = { SvgIcon(person, ico, 21.dp, stroke = 1.6f) }, flat = true) {
            PersonaDot(her, 20.dp)
            Spacer(Modifier.width(6.dp))
            Txt(her.name, Page.muted, 13.5.sp, Modifier.widthIn(max = 110.dp), maxLines = 1)
        }
        MineUsageRow(store) { onGo("usage") }
    }
    MineGroup(3, t) {
        MineRow(0, 1f, "功能", "", { onGo("features") }, glyph = { SvgIcon(tune, ico, 21.dp, stroke = 1.6f) }, flat = true) {
            MineTail(if (WebSearch.enabledCount > 0) "${WebSearch.enabledCount} 项" else "关")
        }
        MineRow(0, 1f, "世界书", "", { onGo("worldbook") }, glyph = { SvgIcon(KI.worldBook, ico, 21.dp, stroke = 1.6f) }, flat = true) {
            MineTail(if (WorldBooks.books.isEmpty()) "" else "${WorldBooks.books.size} 本")
        }
    }
    MineGroup(4, t) {
        val n = Mcp.servers.size
        val on = Mcp.enabled().size
        MineRow(0, 1f, "MCP 服务", "", { onGo("mcp") }, glyph = { SvgIcon(plug, ico, 21.dp, stroke = 1.6f) }, flat = true) {
            MineTail(if (n == 0) "" else if (on > 0) "$on 个" else "都关着")
        }
        // 语音（Speech.kt）：朗读她的回答
        Column(Modifier.spot("voice")) {
            MineRow(0, 1f, "语音", "", { onGo("voice") }, glyph = { SvgIcon(Speech.wave, ico, 21.dp, stroke = 1.6f) }, flat = true) {
                MineTail(if (!Speech.ready) "" else if (Speech.auto) "自动朗读" else Speech.voiceName())
            }
        }
    }
    MineGroup(5, t) {
        MineRow(0, 1f, "主题", "", { onGo("theme") }, glyph = { ThemeGlyph(ico) }, flat = true) { MineTail(Skin.name()) }
        Column(Modifier.spot("wall")) {
            MineRow(0, 1f, "Wallpaper 引擎", "", { onGo("wallpaper") }, glyph = { SvgIcon(WallGlyph, ico, 21.dp, stroke = 1.6f) }, flat = true) { MineTail(Walls.name()) }
        }
        MineRow(0, 1f, "鲸鱼娘", "", { onGo("whale") }, glyph = { SvgIcon(WhaleTail, ico, 21.dp, stroke = 1.5f) }, flat = true) {
            MineTail(if (!Whale.hasModel) "未导入" else if (Whale.error.isNotEmpty()) "出错" else if (Whale.prepping) "整理中" else if (Whale.show) "开" else "关")
        }
    }
    MineGroup(6, t) {
        Column(Modifier.spot("backup")) { BackupRow(0, 1f, flat = true) { onGo("assistant") } }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        LaunchedEffect(MineCard.open) { if (MineCard.open) AmorUp.peek(ctx) }
        MineRow(0, 1f, "更新", "", { onGo("update") }, glyph = { SvgIcon(upIc, ico, 21.dp, stroke = 1.6f) }, flat = true) {
            if (AmorUp.fresh) { Box(Modifier.size(7.dp).background(Skin.accent, CircleShape)); Spacer(Modifier.width(8.dp)) }
            MineTail(if (AmorUp.fresh) "${AmorUp.rel?.ver}" else if (AmorUp.mine > 0) "${AmorUp.mine}" else "")
        }
        MineRow(0, 1f, "关于 Amor", "", { onGo("about") }, glyph = { SvgIcon(Icons.spark, ico, 21.dp, stroke = 1.2f) }, flat = true) {}
    }
}

/** 关于：原来主页「关于」弹窗里的话。 */
@Composable
private fun AboutPage(onBack: () -> Unit) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
        CardPageHead("关于 Amor", onBack = onBack)
        Txt("那些日子像掠过水面的影子，来不及看清，就已远去，只留下淡淡的怅惘。", Page.ink.copy(alpha = .86f), 13.5.sp, Modifier.padding(horizontal = 8.dp), lineHeight = 26.sp)
        Spacer(Modifier.height(16.dp))
        Txt("背景作品：WLOP-Sky2-海琴烟。作品版权归原作者所有。", Page.muted, 12.5.sp, Modifier.padding(horizontal = 8.dp), lineHeight = 24.sp)
    }
}
