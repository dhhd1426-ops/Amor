package com.fuguang.lueying

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import java.io.ByteArrayInputStream
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import kotlin.math.roundToInt
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 内置浏览器：聊天里的链接、搜索出处、作品和画板里的外链，都在这里打开，不跳出 App。
 * 从下面升上来（进 decel 340ms，出 accel 220ms）；顶上关闭 · 去广告盾牌 · 标题网址 · 更多，加载时一道杏色细进度；
 * 底下后退 · 前进 · 下载 · 分享。网页里的视频能播、能全屏（横过来）。返回键先退页，退到头再关。
 */
/** 一个标签页。最近看过的几页 WebView 留着（WebPool），切回去不重新加载；再早的只留网址和前进后退记录（[state]）。 */
class BrTab(val id: Int) {
    /** 空 = 还没开网页，停在主页。 */
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var state: Bundle? = null
    /** 标签页清单里的缩略图：打开清单、切走时照一张。 */
    var thumb: Bitmap? = null
    /** 切走时它已经认出来的视频，切回来放回去。 */
    var found: List<Sniffer.Media> = emptyList()
    /** 从哪个收藏进来的（MarkUrl.key），和它落地后的网站（收藏的网址常会跳到别的域名，第一次落地时记下）。 */
    var mark = ""
    var markHost = ""
    /** 上一次内核崩在这一页的时刻：30 秒里崩两次就不再重开。 */
    var crashAt = 0L
}

object InBrowser {
    /** 不为 null = 浏览器开着。 */
    var url by mutableStateOf<String?>(null)
    /** 每次 open 加一：同一个网址再点也重新加载。 */
    var nonce by mutableIntStateOf(0)
    /** 「让她看看这页」：聊天页接过去。 */
    var ask: ((String) -> Unit)? = null
    /** true = 开在沙箱页那张内容卡里（SbxWeb.kt 的 InBrowserLayer(card = true)），不盖整屏。 */
    var card by mutableStateOf(false)
    /** 卡里那一份停在主页：网页留着，露出底下的 BrowserHome。 */
    val cardHome = mutableStateOf(false)
    /** 卡里的标签页清单开着：画它的是 SbxWebPager，长在内容卡里，不盖整屏。 */
    val cardTabs = mutableStateOf(false)
    /** 卡里那一份进场的进度 0→1：主页跟着淡掉，搜索框让给飞上去的地址条。 */
    var cardT by mutableFloatStateOf(0f)
    /** 卡里的地址条往上让出去了多少像素（PageFrame 写）：只在画的时候读。 */
    var cardBar by mutableFloatStateOf(0f)
    /** 主页搜索框的位置：卡里的地址条从这里飞到卡顶。 */
    var homeLc: LayoutCoordinates? = null
    /** 卡里那一份的弹层和全屏视频：交给 App 最上面画，不关在卡里。 */
    var overlay by mutableStateOf<(@Composable () -> Unit)?>(null)

    /** 标签页留到进程结束，不存盘。 */
    val tabs = mutableStateListOf<BrTab>()
    var cur by mutableIntStateOf(0)
    private var seq = 0
    fun tab(): BrTab? = tabs.getOrNull(cur)
    fun newTab(u: String = ""): BrTab { val t = BrTab(++seq); t.url = u; tabs += t; cur = tabs.lastIndex; return t }
    fun pick(id: Int) {
        val i = tabs.indexOfFirst { it.id == id }
        if (i < 0) return
        cur = i
        // 卡里：浏览器关着、或者停在主页时点一张有网页的标签，把那一页亮出来
        val t = tabs[i]
        if ((card || url == null) && t.url.isNotEmpty()) { if (url == null) { card = true; url = t.url }; cardHome.value = false }
    }
    /** 关一个标签页；关到一个不剩就补一张主页，这时返回 true（清单该收起来了）。 */
    fun closeTab(id: Int): Boolean {
        val i = tabs.indexOfFirst { it.id == id }
        if (i < 0) return false
        tabs.removeAt(i); WebPool.drop(id)
        if (tabs.isEmpty()) { newTab(); return true }
        if (i < cur) cur-- else if (cur > tabs.lastIndex) cur = tabs.lastIndex
        return false
    }

    /** 当前标签页还停在主页就开在它里面，否则开成新标签页，不顶掉正在看的。 */
    fun open(u: String) {
        val t = u.trim()
        if (!t.startsWith("http://") && !t.startsWith("https://")) return
        card = false; cardHome.value = false
        val now = tab()
        if (now == null || now.url.isNotEmpty()) newTab(t) else { now.url = t; now.title = ""; now.state = null }
        url = t; nonce++
    }
    /** 沙箱页的浏览器主页上搜索、开网址：开在内容卡里。卡里已经开着（停在主页）就开在当前标签页。 */
    fun openCard(u: String, fresh: Boolean = false) {
        val t = u.trim()
        if (!t.startsWith("http://") && !t.startsWith("https://")) return
        val now = tab()
        // fresh：新开一张（网盘登录页），不盖掉他正在看的那页
        val here = !fresh && card && url != null && now != null
        card = true
        if (here || (now != null && now.url.isEmpty())) { now!!.url = t; now.title = ""; now.state = null } else newTab(t)
        url = t; nonce++; cardHome.value = false
    }
    fun close() { url = null; Magnet.ask = null; PanWeb.link = null; cardHome.value = false }
    /** 关掉 [gone] 那张标签页（网盘登录页），回到 [id] 那张原来的样子。 */
    fun backTo(id: Int, gone: Int?, inCard: Boolean) {
        if (gone != null) closeTab(gone)
        val i = tabs.indexOfFirst { it.id == id }
        if (i < 0) { close(); return }
        cur = i; card = inCard; cardHome.value = false
        url = tabs[i].url.ifEmpty { "about:blank" }
    }
    /** ＋ › 浏览器：没有要开的网址，直接停在主页。 */
    var wantHome by mutableStateOf(false)
    fun openHome() { card = false; cardHome.value = false; wantHome = true; if (url == null) { if (tabs.isEmpty()) newTab(); url = "about:blank"; nonce++ } }
}

private val Warm = Color(0xFFE9B48E)
private val Bar = Color(0xFF1A1D23)
private val Ground = Color(0xFF121418)

private object BrIcons {
    val close = Ic("M6 6 18 18M6 18 18 6")
    val back = Ic("M14.5 6l-6 6 6 6")
    val fwd = Ic("M9.5 6l6 6-6 6")
    val share = Ic("M12 3.5v11M8 7.5l4-4 4 4M6 11v8.5h12V11")
    val more = Ic("M5 12h.01M12 12h.01M19 12h.01")
    val film = Ic("M6.5 5h11a3 3 0 0 1 3 3v8a3 3 0 0 1-3 3h-11a3 3 0 0 1-3-3V8a3 3 0 0 1 3-3ZM10.5 9.5v5l4-2.5z")
    val pulse = Ic("M3 12h4l2.5-6 4 12 2.5-6h5")
    val shield = Ic("M12 3l7 3v5.5c0 4.5-3 8-7 9.5-4-1.5-7-5-7-9.5V6zM9 12l2 2 4-4")
    val lock = Ic("M5 11h14v10H5zM8 11V8a4 4 0 0 1 8 0v3")
    val reload = Ic("M19 8a7.5 7.5 0 1 0 1 5M19 4v4h-4")
    val copy = Ic("M8 8h12v12H8zM16 8V5H4v12h4")
    val chat = Ic("M5 5.5h14v10H10l-4 3v-3H5Z")
    val out = Ic("M14 4h6v6M20 4l-9 9M18 14v6H4V6h6")
    val down = Ic("M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19h14")
    val home = Ic("M4.5 11 12 4.5l7.5 6.5M6.5 9.5V19.5h11V9.5")
}

internal fun Context.activity(): Activity? { var c: Context? = this; while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }; return null }

/** 被拦的请求里算「跟踪」的那些（每个请求都要过，不能现编）。 */
private val TRACKER = Regex("analytics|stat|track|log\\.|beacon|mmstat|cnzz|hm\\.baidu|tagmanager|clarity|hotjar|segment|mixpanel")

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun InBrowserLayer(card: Boolean = false) {
    // 整屏的那一份和卡里的那一份同一时间只画一份
    if (!card && InBrowser.card) return
    // 卡里那份一直画着（底下的工具条在主页上也要有）；轮到整屏那份时它当作没开网页
    val target = if (InBrowser.card == card) InBrowser.url else null
    var last by remember { mutableStateOf<String?>(null) }
    if (target != null) last = target
    // 卡里：停在主页时网页留着不拆，只是收起来（进 420ms decel，出 280ms accel，照原型 5hCKk5rEBjHWbQKLJvui8H）
    val shown = target != null && !(card && InBrowser.cardHome.value)
    val t by animateFloatAsState(if (shown) 1f else 0f, tween(if (card) (if (shown) 420 else 280) else if (shown) 340 else 220, easing = if (shown) Curves.decel else Curves.accel), label = "browser")
    if (card) SideEffect { if (InBrowser.cardT != t) InBrowser.cardT = t }
    if (!card && (t <= 0f || last == null)) return
    // 卡里有没有网页要画：收起的动画播完、浏览器也关了，就把网页拆掉
    val page = last != null && InBrowser.card == card && !(card && t <= 0f && target == null)
    var barHid by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var web by remember { mutableStateOf<WebView?>(null) }
    var title by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var secure by remember { mutableStateOf(true) }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canFwd by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var shieldOpen by remember { mutableStateOf(false) }
    val blocked = remember { intArrayOf(0, 0, 0) }    // 广告、跟踪、跳 App
    var blockedTick by remember { mutableIntStateOf(0) }
    // 拦一个就刷一次数字的话，广告多的网页滑动时整个浏览器界面被连着重画；攒半秒刷一次
    val tickDue = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var full by remember { mutableStateOf<View?>(null) }
    var fullCb by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var dlOpen by remember { mutableStateOf(false) }
    // 网页上点到的那一个文件；为空时弹层列这一页的全部资源（ResFind）
    var dlOne by remember { mutableStateOf<Sniffer.Media?>(null) }
    var pillHid by remember { mutableStateOf(false) }
    // 内核崩了就加一：换一个新的 WebView
    var gen by remember { mutableIntStateOf(0) }
    var h by remember { mutableIntStateOf(0) }
    // 全屏：从视频原处长出来（fullFrom），退出时先播完收回的动画（exiting），网站自己退的不再回调（siteHid）
    var fullFrom by remember { mutableStateOf<Rect?>(null) }
    var exiting by remember { mutableStateOf(false) }
    var siteHid by remember { mutableStateOf(false) }
    var rootPos by remember { mutableStateOf(Offset.Zero) }
    val low = if (card) shellBottom() else 0.dp
    val rootLc = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val frame = remember { arrayOfNulls<PageFrame>(1) }
    var wPx by remember { mutableIntStateOf(0) }
    // 主页：盖在网页上，网页的前后记录不动；homePlay 每次回到主页加一，让 Amor 浮一遍
    var home by (if (card) InBrowser.cardHome else remember { mutableStateOf(false) })
    var homePlay by remember { mutableIntStateOf(0) }
    var homeFocus by remember { mutableIntStateOf(0) }
    var tabsOpen by (if (card) InBrowser.cardTabs else remember { mutableStateOf(false) })
    val tid = InBrowser.tab()?.id ?: 0
    /** 当前标签页还没开过网页：只有主页，后退没有可退的。 */
    val blank = InBrowser.tab()?.url.isNullOrEmpty()

    fun finishFull() {
        if (!siteHid) fullCb?.onCustomViewHidden()
        VideoTouch.left(web)
        full = null; fullCb = null; fullFrom = null; exiting = false; siteHid = false
        ctx.activity()?.let { a ->
            a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            HideBar.full(a.window, false)
        }
    }
    fun exitFull() { if (full != null) exiting = true else finishFull() }
    BackHandler(enabled = target != null && (!card || (!home && Shell.tab == Shell.SBX && Shell.web))) {
        when {
            full != null -> exitFull()
            VideoDiag.open -> VideoDiag.open = false
            dlOpen -> dlOpen = false
            PanWeb.link != null -> PanWeb.link = null
            tabsOpen -> tabsOpen = false
            menu || shieldOpen -> { menu = false; shieldOpen = false }
            home && !blank -> home = false
            web?.canGoBack() == true -> web?.goBack()
            PanStore.leaveLogin() -> {}
            else -> InBrowser.close()
        }
    }
    // 卡里回到主页、切到别的格：地址条放出来，下次进来是完整的
    if (card) LaunchedEffect(shown) { if (!shown) frame[0]?.settle(false) }
    LaunchedEffect(toast) { if (toast != null) { delay(1800); toast = null } }
    // 换了标签页：顶栏、拦截数、嗅探都换成那一页的；空白页停在主页
    LaunchedEffect(tid) {
        val tb = InBrowser.tab()
        val u = tb?.url.orEmpty()
        title = tb?.title.orEmpty(); host = Uri.parse(u).host.orEmpty().removePrefix("www."); secure = true
        // 留着没拆的页：不会再走一遍加载的回调，进度、前进后退从它身上读
        val live = web?.takeIf { WebPool.isShown(tid, it) && !it.url.isNullOrEmpty() }
        progress = if (u.isEmpty()) 0 else live?.progress?.coerceAtLeast(1) ?: 1; canBack = live?.canGoBack() == true; canFwd = live?.canGoForward() == true
        blocked.fill(0); blockedTick++
        if (live != null) Sniffer.restore(u, tb?.found.orEmpty()) else Sniffer.reset(u)
        ResFind.clear(); pillHid = false; dlOpen = false
        menu = false; shieldOpen = false; VideoDiag.open = false
        home = u.isEmpty(); if (u.isEmpty()) homePlay++
    }
    LaunchedEffect(InBrowser.wantHome) { if (InBrowser.wantHome) { InBrowser.wantHome = false; home = true; homePlay++ } }
    LaunchedEffect(Unit) { AdBlock.refresh() }
    // 流畅度诊断（BrPerf）
    androidx.compose.runtime.SideEffect { if (BrPerf.on) BrPerf.recomposed++ }
    fun perfStop() = BrPerf.stop(ctx, web, (if (AdBlock.on(host)) "去广告开，拦了 ${blocked.sum()} 个" else "去广告关") + " · " + if (card) "卡片里" else "整屏")
    LaunchedEffect(target) { if (target == null) { BrPerf.cancel(); VideoDiag.open = false } }

    // 视频网站（yt-dlp 认得的那些）：不等嗅探，直接问它
    fun vsite() = Regex("(^|\\.)(bilibili\\.com|b23\\.tv|youtube\\.com|youtu\\.be|douyin\\.com|weibo\\.(com|cn)|xiaohongshu\\.com|ixigua\\.com|kuaishou\\.com|acfun\\.cn|twitter\\.com|x\\.com|vimeo\\.com|tiktok\\.com|instagram\\.com|zhihu\\.com|youku\\.com|iqiyi\\.com|v\\.qq\\.com|mgtv\\.com|huya\\.com|douyu\\.com)$").containsMatchIn(host)
    fun find() = ResFind.find(web, title, vsite())
    fun openAll() { find(); dlOne = null; dlOpen = true }
    fun share() {
        val u = web?.url ?: InBrowser.url ?: return
        runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, (title.takeIf { it.isNotBlank() }?.let { "$it\n" } ?: "") + u), "分享").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    // 收藏（Bookmarks.kt）：看网页时点星收藏 / 取消，在主页点星、长按星打开清单；从清单里点一个，开在当前标签页
    fun goMark(u: String) {
        menu = false; shieldOpen = false
        val tb = InBrowser.tab()
        // 就是正在看的这一页（浏览器还开着）：亮出来就行，不重新加载
        if (InBrowser.url != null && InBrowser.card == card && tb != null && tb.url.isNotEmpty() && MarkUrl.key(tb.url) == MarkUrl.key(u)) { tb.mark = MarkUrl.key(u); tb.markHost = MarkUrl.host(u); home = false; return }
        if (card) InBrowser.openCard(u) else { tb?.let { it.url = u; it.title = "" }; home = false; title = ""; progress = 1; web?.loadUrl(u) }
        InBrowser.tab()?.let { it.mark = MarkUrl.key(u); it.markHost = "" }
    }
    fun openMarks() {
        menu = false; shieldOpen = false
        // 现在在哪个收藏里：停在主页、网页还留在底下也算；浏览器关了就没有
        Bookmarks.openSheet({ InBrowser.tab()?.takeIf { InBrowser.url != null && InBrowser.card == card }?.let { MarkUrl.current(it.url, Bookmarks.list.map { m -> m.url }, it.mark, it.markHost) } }) { goMark(it) }
    }
    fun tapMark(onPage: Boolean) {
        val u = InBrowser.tab()?.url.orEmpty()
        when {
            !onPage || !MarkUrl.web(u) -> openMarks()
            Bookmarks.has(u) -> Bookmarks.remove(u)
            else -> { Bookmarks.add(u, title); Bookmarks.note = Bookmarks.Note("已收藏", "查看") { openMarks() } }
        }
    }
    // 弹层和全屏视频：整屏那份就画在这一层里；卡里那份交给 App 最上面画（InBrowser.overlay），不然会被关在卡里
    val overlays: @Composable () -> Unit = {
        // 标签页（卡里那份由 SbxWebPager 画在卡里）
        if (!card) TabSheet(tabsOpen) { tabsOpen = false }
        // 下载：点到的那一个文件，或者这一页的全部资源
        ResSheet(dlOpen, dlOne, { dlOpen = false }) { dlOpen = false; toast = it }
        // 磁力 / 种子
        if (InBrowser.card == card) MagnetSheet(Sniffer.found.size, low = if (card) low + 12.dp else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp, onOnline = { openAll() }) { toast = it }
        // 网盘分享
        if (InBrowser.card == card) PanSheet(card)
        if (InBrowser.card == card) PerfSheet()
        if (InBrowser.card == card) VideoDiagSheet(web) { web?.let { WebPool.arm(it, cosmeticJs()) } }
        // 视频全屏
        full?.let { v ->
            FullPlayer(v, web, title, fullFrom, exiting, onExit = { exitFull() }, onDownload = { exitFull(); openAll() }, onDone = { finishFull() })
        }
    }
    if (card) DisposableEffect(Unit) { InBrowser.overlay = overlays; onDispose { InBrowser.overlay = null } }

    Box(
        Modifier.fillMaxSize().onSizeChanged { h = it.height; wPx = it.width }
            .then(
                if (card) Modifier
                else Modifier.onGloballyPositioned { rootPos = it.positionInWindow() }.offset { IntOffset(0, ((1f - t) * h).toInt()) }.background(Ground).pointerInput(Unit) { detectTapGestures { } },
            ),
    ) {
        if (card) Box(Modifier.fillMaxSize().onGloballyPositioned { rootLc[0] = it })
        // 卡里：收起时网页这一层挪到看不见也点不到的地方，网页留着
        if (page) Column(Modifier.fillMaxSize().padding(bottom = low).then(if (card) Modifier.graphicsLayer { translationY = if (t <= 0f && InBrowser.cardT <= 0f) size.height * 3f else 0f } else Modifier)) {
            // 顶栏（卡里没有：地址条在下面单画，网页给它让位由 PageFrame 管）
            if (!card) Box(Modifier.fillMaxWidth().background(Bar).windowInsetsPadding(WindowInsets.statusBars)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(BrIcons.close, "关闭") { InBrowser.close() }
                    // 去广告：拦了几个
                    val on = AdBlock.on(host)
                    val total = remember(blockedTick) { blocked.sum() }
                    PressSurface({ shieldOpen = !shieldOpen; menu = false }, Modifier.height(30.dp), shape = RoundedCornerShape(15.dp), fill = if (on) Warm.copy(alpha = .1f) else Color.White.copy(alpha = .05f), pressScale = .92f, label = "去广告") {
                        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            SvgIcon(BrIcons.shield, if (on) Warm else Page.MUTED, 13.dp, stroke = 2f)
                            Spacer(Modifier.width(4.dp))
                            Txt(if (on) "$total" else "关", if (on) Warm else Page.MUTED, 11.5.sp, maxLines = 1)
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Txt(if (home) "主页" else title.ifBlank { "正在打开…" }, Page.INK, 14.sp, maxLines = 1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (secure) { SvgIcon(BrIcons.lock, Page.MUTED.copy(alpha = .6f), 10.dp, stroke = 2.2f); Spacer(Modifier.width(3.dp)) }
                            Txt(if (home) "Amor" else host, Page.MUTED.copy(alpha = .6f), 11.sp, maxLines = 1)
                        }
                    }
                    IconBtn(BrIcons.more, "更多") { menu = !menu; shieldOpen = false }
                }
                // 加载进度：一道杏色细线，到头淡掉
                val pa by animateFloatAsState(if (progress in 1..99) 1f else 0f, tween(300), label = "pa")
                val pw by animateFloatAsState(progress / 100f, tween(260, easing = Curves.decel), label = "pw")
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(pw).height(2.dp).graphicsLayer { alpha = pa }.background(Warm))
            }
            // 网页（卡里：跟着进度淡入、从下面 36dp 升上来；圆角由 PageFrame 裁）
            Box(
                Modifier.weight(1f).fillMaxWidth().then(
                    if (card) Modifier.graphicsLayer {
                        alpha = ((t - .2f) / .6f).coerceIn(0f, 1f); translationY = (1f - t) * 36.dp.toPx()
                    } else Modifier,
                ),
            ) {
                // 每个标签页一个 key。最近看过的几页留着不拆（WebPool），切回来直接接上；每次接上都重新挂一遍回调（回调里写的是这一份界面的状态）
                key(tid, gen) { AndroidView(
                    factory = { c ->
                        val kept = WebPool.take(tid, c)
                        val made = (kept ?: WebView(c).also { WebPool.tune(it) }).apply {
                            WebPool.show(tid, this)
                            Bookmarks.wantIcons(c)
                            WebPool.arm(this, cosmeticJs())
                            fun mine() = InBrowser.tabs.firstOrNull { it.id == tid }
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            setBackgroundColor(0xFF121418.toInt())
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.setSupportMultipleWindows(false)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, p: Int) { progress = p }
                                override fun onReceivedTitle(view: WebView?, s: String?) { title = s.orEmpty(); mine()?.title = s.orEmpty(); Bookmarks.titled(view?.url.orEmpty(), s.orEmpty()) }
                                override fun onReceivedIcon(view: WebView?, icon: Bitmap?) { if (icon != null) Bookmarks.icon(view?.url.orEmpty(), icon) }
                                // 视频全屏：视频脱出来铺满、横过来、收起状态栏
                                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                    if (view == null) return
                                    fullCb = callback; siteHid = false; exiting = false
                                    // 先问视频在网页里的位置，从那里长出来；200ms 没回就从中间长
                                    val w = this@apply
                                    var placed = false
                                    val go = { rr: Rect? -> if (!placed) { placed = true; fullFrom = rr; full = view } }
                                    w.evaluateJavascript(VideoCtl.LAST) { s -> go(lastRect(w, s, rootPos)) }
                                    w.postDelayed({ go(null) }, 200)
                                    c.activity()?.let { a ->
                                        HideBar.full(a.window, true)
                                    }
                                }
                                override fun onHideCustomView() { siteHid = true; exitFull() }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, u: String?, favicon: Bitmap?) {
                                    barHid = false; frame[0]?.takeIf { it.web === view }?.fresh()
                                    VideoDiag.gone()
                                    val uri = Uri.parse(u.orEmpty())
                                    host = uri.host.orEmpty().removePrefix("www."); secure = uri.scheme == "https"
                                    if (uri.scheme == "http" || uri.scheme == "https") mine()?.url = u.orEmpty()
                                    blocked.fill(0); blockedTick++
                                    Sniffer.reset(u.orEmpty()); ResFind.clear(); pillHid = false
                                }
                                // 网页太重把内核进程撑崩了：不接的话整个 App 跟着闪退。换一个新的重开；30 秒里又崩就回主页
                                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                    WebPool.gone(view)
                                    mine()?.let { tb ->
                                        val now = System.currentTimeMillis()
                                        tb.state = null
                                        if (now - tb.crashAt < 30_000) { tb.url = ""; tb.title = ""; home = true; homePlay++; toast = "这一页太重，打不开" } else toast = "这一页太重，重新开了一次"
                                        tb.crashAt = now
                                    }
                                    if (full != null) { siteHid = true; finishFull() }
                                    web = null; gen++
                                    return true
                                }
                                override fun onPageFinished(view: WebView?, u: String?) {
                                    canBack = view?.canGoBack() == true; canFwd = view?.canGoForward() == true
                                    if (AdBlock.on(host)) view?.evaluateJavascript(cosmeticJs(), null)
                                    view?.evaluateJavascript(Sniffer.PROBE) { r -> Sniffer.fromPage(r, u.orEmpty()) }
                                    // 一开始就塞过的这里什么都不做；只给不支持的老内核补
                                    view?.evaluateJavascript(VideoTouch.script(view.context), null)
                                    BrPerf.inject(view)
                                }
                                override fun doUpdateVisitedHistory(view: WebView?, u: String?, reload: Boolean) {
                                    canBack = view?.canGoBack() == true; canFwd = view?.canGoForward() == true
                                    Uri.parse(u.orEmpty()).host?.let { host = it.removePrefix("www."); mine()?.let { tb -> tb.url = u.orEmpty(); if (tb.mark.isNotEmpty() && tb.markHost.isEmpty()) tb.markHost = MarkUrl.host(u.orEmpty()) } }
                                    ResFind.reset(u.orEmpty())
                                }
                                override fun shouldInterceptRequest(view: WebView?, req: WebResourceRequest?): WebResourceResponse? {
                                    val r = req ?: return null
                                    val u = r.url.toString()
                                    Sniffer.saw(u, r.requestHeaders.orEmpty(), null)
                                    if (r.isForMainFrame) return null
                                    if (AdBlock.blocks(u, host)) {
                                        val k = if (TRACKER.containsMatchIn(u)) 1 else 0
                                        blocked[k]++
                                        if (tickDue.compareAndSet(false, true)) view?.postDelayed({ tickDue.set(false); blockedTick++ }, 500)
                                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                    }
                                    return null
                                }
                                override fun shouldOverrideUrlLoading(view: WebView?, req: WebResourceRequest?): Boolean {
                                    val u = req?.url ?: return false
                                    val s = u.scheme?.lowercase()
                                    // 点到别家网盘的分享：不跳走，底下升起文件清单。跳转来的、网页自己跳的不接
                                    if (s == "http" || s == "https") return req.isForMainFrame && req.hasGesture() && !req.isRedirect && PanWeb.grab(u.toString(), view?.url)
                                    // 磁力链接：不当成跳 App 拦掉，弹出磁力下载
                                    if (s == "magnet") { Magnet.ask = Magnet.Ask(u.toString(), view?.url.orEmpty()); return true }
                                    if (s == "tel" || s == "mailto" || s == "sms") { runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; return true }
                                    // 跳别的 App、跳应用商店：拦下，数一个
                                    if (AdBlock.isAppJump(s)) { blocked[2]++; blockedTick++; toast = "拦下了一次跳转到别的 App"; return true }
                                    return false
                                }
                            }
                            // 卡里的工具条、右下角的胶囊：往下滑淡掉，往上滑或回到页顶再出来（每 8dp 认一次方向）
                            run {
                                var anchor = scrollY
                                val step = (8 * resources.displayMetrics.density).toInt()
                                // 只看不拦（返回 false）：要高刷、给诊断记起滑
                                setOnTouchListener { v, e -> WebPool.boost(v as WebView, e); BrPerf.touch(v, e); false }
                                setOnScrollChangeListener { v, _, y, _, oldY ->
                                    BrPerf.scrolled()
                                    // 网页刚变高，最底下那截被顶回来的一下，不是人往上滑
                                    if (card && frame[0]?.takeIf { it.web === v }?.nudged(y, oldY) == true) { anchor = y; return@setOnScrollChangeListener }
                                    val d = y - anchor
                                    val hid = if ((if (card) y <= 0 else y < step * 3) || d < -step) false else if (d > step) true else pillHid
                                    if (pillHid != hid) pillHid = hid
                                    if (card) { if (barHid != hid) barHid = hid; frame[0]?.takeIf { it.web === v }?.scrolled(y - oldY, hid) }
                                    if (d > step || d < -step) anchor = y
                                }
                            }
                            // 点到的是文件（视频、安装包、压缩包……）：弹层里就是它自己
                            setDownloadListener { u, agent, cd, mime, len ->
                                if (Torrent.isTorrent(u, mime)) { Magnet.ask = Magnet.Ask(u, url.orEmpty()); return@setDownloadListener }
                                dlOne = Sniffer.direct(u, mime, len, cd, agent, url); dlOpen = true
                            }
                            // 这一页之前开过：按存下的记录恢复；恢复不了或是刚开的，直接开它的网址；空白页什么都不开
                            tag = "${InBrowser.nonce}"
                            val tb = mine()
                            val st = tb?.state
                            if (kept == null || kept.url.isNullOrEmpty()) { if (st == null || restoreState(st) == null) tb?.url?.takeIf { it.isNotEmpty() }?.let { loadUrl(it) } }
                            web = this
                            BrPerf.inject(this)
                        }
                        PageFrame(c, made, card) { hide -> barHid = hide; pillHid = hide }.also { frame[0] = it }
                    },
                    update = { f ->
                        val wv = f.web
                        // 同一个标签页里又 open 了一次（空白页里开网址、同一个网址再点）
                        val k = "${InBrowser.nonce}"
                        if (wv.tag != k && target != null) {
                            wv.tag = k
                            val u = InBrowser.tabs.firstOrNull { it.id == tid }?.url.orEmpty()
                            if (u.isNotEmpty()) { home = false; title = ""; progress = 1; wv.loadUrl(u) }
                        }
                    },
                    onRelease = { f ->
                        val w = f.web
                        if (WebPool.isShown(tid, w)) InBrowser.tabs.firstOrNull { it.id == tid }?.let { tb -> if (tb.url.isNotEmpty()) { tb.found = Sniffer.found.toList(); snapPage(w)?.let { tb.thumb = it } } }
                        WebPool.put(tid, w); if (web === w) web = null
                        f.release(); if (frame[0] === f) frame[0] = null
                    },
                    modifier = Modifier.fillMaxSize(),
                ) }
                if (InBrowser.card == card) PerfChip(Modifier.align(Alignment.TopCenter).padding(top = if (card) 66.dp else 10.dp)) { perfStop() }
                // 右下角的胶囊：找这一页的资源
                if (!home && !blank) ResPill(pillHid || !shown, Modifier.align(Alignment.BottomEnd).padding(14.dp).padding(bottom = if (card) 48.dp else 0.dp)) { if (ResFind.phase == 2) { dlOne = null; dlOpen = true } else find() }
                // 主页盖在网页上：淡入淡出 260ms；搜或开网址就回到网页
                val ha by animateFloatAsState(if (home) 1f else 0f, tween(260, easing = Curves.standard), label = "home")
                if (!card && ha > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = ha; val sc = .985f + .015f * ha; scaleX = sc; scaleY = sc }.pointerInput(Unit) { detectTapGestures { } }) {
                    BrowserHome(homePlay, homeFocus) { u -> InBrowser.tab()?.let { it.url = u; it.title = "" }; home = false; title = ""; progress = 1; web?.loadUrl(u) }
                }
            }
            // 底栏
            if (!card) Row(Modifier.fillMaxWidth().background(Bar).windowInsetsPadding(WindowInsets.navigationBars).padding(vertical = 2.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceAround) {
                IconBtn(BrIcons.back, "后退", canBack || PanStore.atLogin() || (home && !blank)) { if (home) home = false else if (web?.canGoBack() == true) web?.goBack() else PanStore.leaveLogin() }
                // 主页：在主页时亮杏色；已经在主页再点，光标进搜索框
                IconBtn(BrIcons.home, "主页", tint = if (home) Warm else null) { if (home) homeFocus++ else { home = true; homePlay++; menu = false; shieldOpen = false } }
                IconBtn(BrIcons.fwd, "前进", canFwd && !home) { web?.goForward() }
                MarkButton(!home && Bookmarks.has(InBrowser.tab()?.url.orEmpty()), home, 44.dp, 44.dp, 20.dp, { tapMark(!home) }) { openMarks() }
                Box {
                    IconBtn(BrIcons.down, "下载") { Downloads.open = true }
                    val n = Downloads.running
                    if (n > 0) Txt("$n", Color(0xFF2A211B), 10.sp, Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).background(Warm, CircleShape).padding(horizontal = 5.dp), maxLines = 1)
                }
                TabsButton(InBrowser.tabs.size) {
                    if (!home) web?.let { w -> snapPage(w)?.let { b -> InBrowser.tab()?.thumb = b } }
                    tabsOpen = true; menu = false; shieldOpen = false
                }
                IconBtn(BrIcons.share, "分享") { share() }
            }
        }

        if (card && page && (t > 0f || InBrowser.cardT > 0f)) {
            // 加载进度：贴着网页上沿
            val cpa by animateFloatAsState(if (progress in 1..99) 1f else 0f, tween(300), label = "cpa")
            val cpw by animateFloatAsState(progress / 100f, tween(260, easing = Curves.decel), label = "cpw")
            Box(Modifier.padding(top = 54.dp).fillMaxWidth(cpw).height(2.dp).graphicsLayer { alpha = cpa * t; translationY = -InBrowser.cardBar * 54f / PageFrame.TOP }.background(Warm))
            // 地址条：从主页搜索框的位置飞到卡顶，50dp 圆角 25 → 39dp 圆角 20（外面内容卡是 28，离边 8）；往下滑网页时它往上让出去（InBrowser.cardBar）
            val den = LocalDensity.current
            val tx = with(den) { 12.dp.toPx() }
            val ty = with(den) { 8.dp.toPx() }
            val tw = (wPx - with(den) { 24.dp.toPx() }).coerceAtLeast(1f)
            val th = with(den) { 39.dp.toPx() }
            val src = if (t >= 1f) null else runCatching {
                val a = rootLc[0]; val b = InBrowser.homeLc
                if (a != null && b != null && a.isAttached && b.isAttached) Rect(a.localPositionOf(b, Offset.Zero), b.size.toSize()) else null
            }.getOrNull()
            val px = if (src == null) tx else src.left + (tx - src.left) * t
            val py = if (src == null) ty else src.top + (ty - src.top) * t
            val pw2 = if (src == null) tw else src.width + (tw - src.width) * t
            val ph = if (src == null) th else src.height + (th - src.height) * t
            Box(
                Modifier.offset { IntOffset(px.roundToInt(), py.roundToInt()) }.size(with(den) { pw2.toDp() }, with(den) { ph.toDp() })
                    .graphicsLayer { val b = InBrowser.cardBar; translationY = -b; alpha = (1f - 1.3f * b / (PageFrame.TOP * density)).coerceIn(0f, 1f) }
                    .background(ShellBlock, RoundedCornerShape((25f - 5f * t).dp)),
            ) {
                // 飞的前半程还是搜索框的样子
                Row(Modifier.fillMaxSize().padding(start = 16.dp).graphicsLayer { alpha = (1f - t * 3f).coerceIn(0f, 1f) }, verticalAlignment = Alignment.CenterVertically) {
                    SvgIcon(Ic("M20 20l-4.2-4.2", circles = listOf(floatArrayOf(11f, 11f, 6.5f))), Page.ink.copy(alpha = .5f), 17.dp, stroke = 1.9f)
                    Spacer(Modifier.width(8.dp))
                    Txt("搜索，或输入网址", Page.ink.copy(alpha = .38f), 15.sp, maxLines = 1)
                }
                // 落定：盾牌和拦了几个 · 网站（点一下回主页）· 更多
                val pa2 = ((t - .4f) / .4f).coerceIn(0f, 1f)
                if (pa2 > 0f) Row(Modifier.fillMaxSize().padding(start = 4.dp, end = 2.dp).graphicsLayer { alpha = pa2 }, verticalAlignment = Alignment.CenterVertically) {
                    val on = AdBlock.on(host)
                    val total = remember(blockedTick) { blocked.sum() }
                    PressSurface({ shieldOpen = !shieldOpen; menu = false }, Modifier.height(30.dp), shape = RoundedCornerShape(15.dp), fill = Color.Transparent, pressScale = .92f, label = "去广告") {
                        Row(Modifier.padding(horizontal = 8.dp).align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                            SvgIcon(BrIcons.shield, if (on) Warm else Page.muted, 13.dp, stroke = 2f)
                            Spacer(Modifier.width(4.dp))
                            Txt(if (on) "$total" else "关", if (on) Warm else Page.muted, 11.5.sp, maxLines = 1)
                        }
                    }
                    PressSurface({ home = true; menu = false; shieldOpen = false }, Modifier.weight(1f).height(33.dp), shape = RoundedCornerShape(10.dp), fill = Color.Transparent, pressScale = .98f, label = "回主页") {
                        Txt(host.ifBlank { "正在打开…" }, Page.ink.copy(alpha = .8f), 13.5.sp, Modifier.align(Alignment.CenterStart).padding(horizontal = 4.dp), maxLines = 1)
                    }
                    PressSurface({ menu = !menu; shieldOpen = false }, Modifier.size(34.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .88f, label = "更多") {
                        SvgIcon(BrIcons.more, Page.muted, 18.dp, stroke = 1.8f, modifier = Modifier.align(Alignment.Center))
                    }
                }
            }
        }
        if (card) {
            // 悬浮工具条：贴着卡底（离底 5dp），高 42dp，每颗 42×36dp。主页上也在；看网页往下滑时原地淡掉（220ms）
            // 透明度只在画的时候读：在这里读的话，淡一次整个浏览器界面跟着重组十几遍
            val ba = animateFloatAsState(if (barHid && shown) 0f else 1f, tween(220, easing = Curves.standard), label = "cardbar")
            val barOn by remember { derivedStateOf { ba.value > .01f } }
            val back = target != null && !blank
            if (barOn) Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = low + 5.dp).graphicsLayer { alpha = ba.value }
                    .shadow(10.dp, RoundedCornerShape(21.dp), clip = false).background(Color(0xF01A1D23), RoundedCornerShape(21.dp))
                    .height(42.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 后退：看网页时退一页，退到头回主页；在主页时回到刚才那页
                IconBtn(BrIcons.back, "后退", shown || back, bw = 42.dp, bh = 36.dp, glyph = 19.dp) { if (!shown) home = false else if (web?.canGoBack() == true) web?.goBack() else if (!PanStore.leaveLogin()) InBrowser.close() }
                IconBtn(BrIcons.home, "主页", tint = if (shown) null else Warm, bw = 42.dp, bh = 36.dp, glyph = 19.dp) { if (shown) { home = true; menu = false; shieldOpen = false } }
                IconBtn(BrIcons.fwd, "前进", shown && canFwd, bw = 42.dp, bh = 36.dp, glyph = 19.dp) { web?.goForward() }
                MarkButton(shown && Bookmarks.has(InBrowser.tab()?.url.orEmpty()), !shown, 42.dp, 36.dp, 19.dp, { tapMark(shown) }) { openMarks() }
                Box {
                    IconBtn(BrIcons.down, "下载", bw = 42.dp, bh = 36.dp, glyph = 19.dp) { Downloads.open = true }
                    val n = Downloads.running
                    if (n > 0) Txt("$n", Color(0xFF2A211B), 10.sp, Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 4.dp).background(Warm, CircleShape).padding(horizontal = 5.dp), maxLines = 1)
                }
                Box(Modifier.size(42.dp, 36.dp), contentAlignment = Alignment.Center) {
                    TabsButton(InBrowser.tabs.size) {
                        // 给当前这页照一张缩略图再开清单
                        if (shown) web?.let { w -> snapPage(w)?.let { b -> InBrowser.tab()?.thumb = b } }
                        tabsOpen = true; menu = false; shieldOpen = false
                    }
                }
                IconBtn(BrIcons.share, "分享", shown, bw = 42.dp, bh = 36.dp, glyph = 19.dp) { share() }
            }
        }

        // 盾牌卡片：这页拦了什么、这个网站要不要拦
        Pop(shieldOpen, Alignment.TopStart, card) {
            val tick = blockedTick
            Txt("这页拦掉了 ${blocked.sum()} 个", Page.INK, 15.sp)
            Txt("只拦广告和跟踪，不拦网页本身。", Page.MUTED, 12.5.sp, Modifier.padding(top = 2.dp, bottom = 10.dp))
            listOf("横幅、浮窗广告" to blocked[0], "跟踪你的统计代码" to blocked[1], "跳别的 App、应用商店" to blocked[2]).forEach { (a, b) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Txt(a, Page.INK.copy(alpha = .86f), 13.sp, Modifier.weight(1f)); Txt("$b", Warm, 13.sp) }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Txt("在 ${host.ifBlank { "这个网站" }} 去广告", Page.INK, 13.5.sp, Modifier.weight(1f), maxLines = 1)
                CardSwitch(AdBlock.on(host), "在这个网站去广告") { AdBlock.allow(host, it); shieldOpen = false; toast = if (it) "这个网站重新去广告" else "这个网站不拦了"; web?.let { w -> WebPool.arm(w, cosmeticJs()); w.reload() } }
            }
            // 运营商看得到吗：内容走 https 就看不到；网站名只有走 VPN 的看不到
            val vpn = remember(shieldOpen) { NetPrivacy.vpn(ctx) }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Txt("运营商看得到吗", Page.INK, 15.sp, Modifier.weight(1f), maxLines = 1)
                PressSurface({ NetPrivacy.openDiag(ctx) }, Modifier.height(30.dp), shape = RoundedCornerShape(15.dp), fill = Color.Transparent, pressedFill = Color.White.copy(alpha = .08f), pressScale = .94f, label = "诊断") {
                    Txt("诊断", Page.MUTED, 12.sp, Modifier.padding(horizontal = 10.dp), maxLines = 1)
                }
            }
            listOf("网页内容" to (secure || home), "上了哪些网站" to vpn).forEachIndexed { i, (a, hid) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Txt(a, Page.INK.copy(alpha = .86f), 13.sp, Modifier.weight(1f))
                    Txt(if (!hid) "看得到" else if (i == 0) "看不到" else "走 VPN 的看不到", if (hid) Warm else Page.MUTED, 13.sp, maxLines = 1)
                }
            }
        }
        // 更多
        Pop(menu, Alignment.TopEnd, card) {
            val u = web?.url ?: target.orEmpty()
            MenuItem(BrIcons.reload, "刷新") { menu = false; web?.reload() }
            MenuItem(BrIcons.copy, "复制链接") {
                menu = false
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("链接", u)); toast = "链接已复制"
            }
            if (InBrowser.ask != null) MenuItem(BrIcons.chat, "让她看看这页") {
                menu = false
                val say = "帮我看看这页：" + (title.takeIf { it.isNotBlank() }?.let { "《$it》" } ?: "") + u
                // 先把这页的正文和素材留一份（登录后才看得到的也在），她打开时直接用
                val wv = web
                if (wv == null) { InBrowser.close(); InBrowser.ask?.invoke(say) } else PageGrab.remember(wv) { InBrowser.close(); InBrowser.ask?.invoke(say) }
            }
            MenuItem(BrIcons.pulse, if (BrPerf.on) "结束诊断" else "流畅度诊断") { menu = false; if (BrPerf.on) perfStop() else BrPerf.start(ctx.activity(), web) }
            MenuItem(BrIcons.film, "视频诊断") { menu = false; VideoDiag.open = true }
            MenuItem(BrIcons.out, "用系统浏览器打开") { menu = false; runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        }

        // 小提示
        val ta by animateFloatAsState(if (toast != null) 1f else 0f, tween(240), label = "toast")
        var lastToast by remember { mutableStateOf("") }
        toast?.let { lastToast = it }
        if (ta > 0f) Txt(lastToast, Page.INK, 13.sp, Modifier.align(Alignment.BottomCenter).then(if (card) Modifier.padding(bottom = low + 58.dp) else Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 70.dp))
            .graphicsLayer { alpha = ta; translationY = (1f - ta) * 10.dp.toPx() }.background(Color(0xFF3A404C), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 9.dp), maxLines = 1)

        // 收藏的提示，和小提示同一个位置；清单开着时由清单自己画
        if (InBrowser.card == card || (card && InBrowser.url == null)) MarkNote(!AppSheet.shown, Modifier.align(Alignment.BottomCenter).then(if (card) Modifier.padding(bottom = low + 58.dp) else Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 70.dp)))

        if (!card) overlays()
    }
}

@Composable
private fun IconBtn(icon: Ic, label: String, enabled: Boolean = true, tint: Color? = null, bw: Dp = 44.dp, bh: Dp = 44.dp, glyph: Dp = 20.dp, onClick: () -> Unit) {
    PressSurface(onClick, Modifier.size(bw, bh), shape = CircleShape, fill = Color.Transparent, pressScale = .88f, enabled = enabled, label = label) {
        SvgIcon(icon, tint ?: Page.INK.copy(alpha = if (enabled) .9f else .3f), glyph, stroke = 1.8f)
    }
}

/** 从角上长出来的小卡片。 */
@Composable
private fun Pop(open: Boolean, align: Alignment, card: Boolean = false, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val k by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 260 else 160, easing = if (open) Curves.decel else Curves.accel), label = "pop")
    if (k <= 0f) return
    // 卡里：从地址条下面长出来
    Box(Modifier.fillMaxSize().then(if (card) Modifier.padding(top = 52.dp, start = 12.dp, end = 12.dp) else Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = 48.dp, start = 8.dp, end = 8.dp)), contentAlignment = align) {
        Column(
            Modifier.widthIn(max = 300.dp).fillMaxWidth(if (align == Alignment.TopEnd) .62f else 1f)
                .graphicsLayer { alpha = k; val s = .92f + .08f * k; scaleX = s; scaleY = s; transformOrigin = TransformOrigin(if (align == Alignment.TopEnd) 1f else 0f, 0f) }
                .background(Color(0xFF262A32), RoundedCornerShape(16.dp)).verticalScroll(rememberScrollState()).padding(if (align == Alignment.TopEnd) 6.dp else 16.dp),
            content = content,
        )
    }
}

@Composable
private fun MenuItem(icon: Ic, text: String, onClick: () -> Unit) {
    PressSurface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp), fill = Color.Transparent, pressScale = .98f, label = text) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            SvgIcon(icon, Page.INK.copy(alpha = .8f), 16.dp, stroke = 1.7f); Spacer(Modifier.width(10.dp)); Txt(text, Page.INK, 14.sp, maxLines = 1)
        }
    }
}

/** 给网页照一张小图（宽 360px），标签页清单里当缩略图。 */
private fun snapPage(w: WebView): Bitmap? = runCatching {
    if (w.width <= 0 || w.height <= 0) return@runCatching null
    val k = 360f / w.width
    val b = Bitmap.createBitmap(360, (w.height * k).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
    val c = android.graphics.Canvas(b)
    c.scale(k, k); c.translate(-w.scrollX.toFloat(), -w.scrollY.toFloat())
    w.draw(c)
    b
}.getOrNull()

private fun cosmeticJs(): String {
    val css = AdBlock.COSMETIC.replace("\\", "\\\\").replace("`", "\\`").replace("\n", " ")
    // 网页刚开头时 <head> 可能还没有：等它出来再塞。放过的网站、嵌在里面的小窗口不塞
    return "(function(){if(window.top!==window)return;var h=location.hostname.toLowerCase(),off=[${AdBlock.passed().joinToString(",") { "'$it'" }}];" +
        "if(off.some(function(k){return h===k||h.slice(-k.length-1)==='.'+k}))return;" +
        "function put(){if(document.getElementById('fg-ab'))return true;var r=document.head||document.documentElement;if(!r)return false;var s=document.createElement('style');s.id='fg-ab';s.textContent=`$css`;r.appendChild(s);return true}" +
        "if(!put())new MutationObserver(function(a,o){if(put())o.disconnect()}).observe(document,{childList:true})})()"
}

/** 最近点到的视频在网页里的位置（CSS 像素）换成这一层里的像素。 */
private fun lastRect(w: WebView, s: String?, root: Offset): Rect? = runCatching {
    val o = JSONObject(JSONTokener(s).nextValue() as String)
    @Suppress("DEPRECATION") val k = w.scale
    val loc = IntArray(2).also { w.getLocationInWindow(it) }
    val l = o.getDouble("l").toFloat() * k + loc[0] - root.x
    val t = o.getDouble("t").toFloat() * k + loc[1] - root.y
    Rect(l, t, l + o.getDouble("w").toFloat() * k, t + o.getDouble("h").toFloat() * k)
}.getOrNull()
