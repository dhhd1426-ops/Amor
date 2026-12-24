package com.fuguang.lueying

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.webkit.WebView
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.WeakHashMap

/**
 * 网页视频：多线加速的开关，和「视频诊断」（浏览器「更多」里，原型 QxgoJm34pSwMdBs41STChh）。
 * 干活的是 assets/video-boost.js，网页一开始就塞进每一个页面和内嵌窗口（播放器多半在别的域名的内嵌窗口里，evaluateJavascript 够不着）；
 * 每个窗口靠 [PORT] 这个口子报数：有视频的先打个招呼，弹层开着时每半秒问一次，关着时一句不问。
 * 不记网址和网页内容。
 */
object VideoDiag {
    private const val PORT = "amorVideo"
    private const val KEY = "video-boost"

    private class Frame(val proxy: JavaScriptReplyProxy) { var snap: VidSnap? = null; var raw = JSONObject(); var at = 0L; var area = 0 }

    var open by mutableStateOf(false)
    var boost by mutableStateOf(true)
        private set
    /** 正在放的那个视频；没有就是 null。 */
    var now by mutableStateOf<VidSnap?>(null)
        private set
    var start by mutableStateOf(0L)
        private set
    private var raw = JSONObject()
    private var topNav = 0L
    private var taps: List<Long> = emptyList()
    private var prefs: Prefs? = null
    private var code: String? = null
    private val frames = WeakHashMap<WebView, LinkedHashMap<String, Frame>>()

    fun init(p: Prefs) { prefs = p; boost = p.string(KEY) != "0" }

    /** 网页一开始就跑的脚本。 */
    fun script(ctx: Context): String {
        val js = code ?: runCatching { ctx.assets.open("video-boost.js").bufferedReader().use { it.readText() } }.getOrDefault("").also { code = it }
        return "window.__amorBoost=${if (boost) 1 else 0};\n$js"
    }

    /** 新建的 WebView 登记一次，之后开的每一页都有这个口子。 */
    fun listen(w: WebView) {
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
            WebViewCompat.addWebMessageListener(w, PORT, setOf("*")) { view, msg, _, _, proxy -> heard(view, msg.data, proxy) }
        }
    }

    private fun heard(w: WebView, data: String?, proxy: JavaScriptReplyProxy) {
        if (data == null || data.length > 4000) return
        runCatching {
            val o = JSONObject(data); val id = o.getString("id").take(20)
            val m = frames.getOrPut(w) { LinkedHashMap() }
            if (o.has("hi")) { m.remove(id); m[id] = Frame(proxy); if (m.size > 12) m.remove(m.keys.first()); return }
            val f = m[id] ?: return
            f.snap = VidSnap(
                kind = o.optString("kind"), on = o.optInt("on") == 1, no = o.optString("no"), playing = o.optInt("playing") == 1, now = o.optLong("now"), nav = o.optLong("nav"),
                t0 = o.optLong("t0"), list = o.optLong("list"), ttfb = o.optLong("ttfb"), seg1 = o.optLong("seg1"), frame = o.optLong("frame"),
                br = o.optLong("br"), one = o.optLong("one"), many = o.optLong("many"), all = o.optLong("all"),
                ahead = o.optDouble("ahead", 0.0), stalls = o.optInt("stalls"), stallMs = o.optLong("stallMs"), seekMs = o.optLong("seekMs"), frames = o.optInt("frames"), drops = o.optInt("drops"),
            )
            f.raw = o; f.area = o.optInt("area"); f.at = SystemClock.uptimeMillis()
        }
    }

    private fun tell(w: WebView, s: String) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        frames[w]?.values?.forEach { f -> runCatching { f.proxy.postMessage(s) } }
    }

    /** 弹层开着时每半秒一次：问一圈，再从上一圈的回话里挑出主视频（在放的优先，再比大小）。 */
    fun poll(w: WebView) {
        val fresh = SystemClock.uptimeMillis() - 1800
        val f = frames[w]?.values?.filter { it.at > fresh && it.snap != null }?.maxWithOrNull(compareBy({ it.snap!!.playing }, { it.snap!!.frame > 0 }, { it.area }))
        raw = f?.raw ?: JSONObject(); now = f?.snap
        start = now?.let { VideoSay.start(it, topNav, taps) } ?: 0L
        w.evaluateJavascript("JSON.stringify([Math.round(performance.timeOrigin),(window.__amorV||{}).taps||[]])") { r ->
            runCatching { val a = JSONArray(JSONTokener(r).nextValue() as String); topNav = a.getLong(0); taps = a.getJSONArray(1).let { t -> (0 until t.length()).map { t.getLong(it) } } }
        }
        tell(w, "ask")
    }

    /** 换了一页。登记过的窗口不清：新页的招呼可能比这个回调先到；老窗口不会再回话，[poll] 只认刚回过话的。 */
    fun gone() { now = null; start = 0L; topNav = 0L; taps = emptyList() }
    fun shut() { now = null }

    /** 正在放的从下一段起就按新的来，不用刷新；以后开的网页看 [script]，要重新登记一次。 */
    fun turn(w: WebView?, yes: Boolean) {
        boost = yes; prefs?.putString(KEY, if (yes) "1" else "0")
        if (w != null) tell(w, if (yes) "on" else "off")
    }

    fun text(ctx: Context): String {
        val s = now; val sb = StringBuilder("视频诊断 · " + VideoSay.say(s, start) + "\n")
        if (s != null) {
            val st = VideoSay.steps(s, start)
            sb.append("点开到出画面 ${sec(st.sumOf { it ?: 0 })} 秒：" + VideoSay.STEPS.indices.joinToString(" · ") { VideoSay.STEPS[it] + " " + (st[it]?.let(::sec) ?: "–") } + "\n")
            sb.append("视频要 ${mbps(s.br)} Mbps · 单条线 ${mbps(s.one)} · 多线 ${mbps(s.many)} · 最近 ${mbps(s.all)}\n")
            sb.append("还能放 ${s.ahead.toInt()} 秒 · 卡住 ${s.stalls} 次共 ${sec(s.stallMs)} 秒 · 上次拖动等了 ${sec(s.seekMs)} 秒 · 掉帧 ${s.drops}/${s.frames}\n")
            sb.append("类型 ${s.kind} · ${raw.optInt("w")}×${raw.optInt("h")} · 现成 ${raw.optInt("hit")} 等着 ${raw.optInt("wait")} 现下 ${raw.optInt("direct")} 切块 ${raw.optInt("split")} · 在下 ${raw.optInt("conns")} 条 · 备着 ${raw.optInt("held")} MB\n")
            raw.optJSONArray("err")?.takeIf { it.length() > 0 }?.let { e -> sb.append("出过的错：" + (0 until e.length()).joinToString("；") { e.optString(it) } + "\n") }
        }
        val ok = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        sb.append("多线加速 ${if (boost) "开" else "关"}${if (ok) "" else "（这台手机的 WebView 太旧，塞不进去）"}\n")
        val wv = runCatching { WebViewCompat.getCurrentWebViewPackage(ctx)?.versionName }.getOrNull() ?: "?"
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        return sb.append("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · WebView $wv · App $ver").toString()
    }

    internal fun sec(ms: Long) = "%.1f".format(ms / 1000.0)
    internal fun mbps(b: Long) = if (b > 0) "%.1f".format(b / 1e6) else "–"
}

private val VdWarm = Color(0xFFE9B48E)
private val VdBad = Color(0xFFE8836F)
private val VdGrey = Color(0xFF59606E)
private val VdTrack = Color(0xFF30343D)
private val VdSheet = Color(0xFF23262E)

/** 弹层不压暗网页：视频在上面接着放，数字跟着变。进 420ms decel、出 280ms accel，往下拖着关。[rearm]：开关变了，重新登记网页一开始就跑的脚本。 */
@Composable
internal fun VideoDiagSheet(web: WebView?, rearm: () -> Unit) {
    val open = VideoDiag.open
    val k by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 420 else 280, easing = if (open) Curves.decel else Curves.accel), label = "viddiag")
    var drag by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open, web) {
        if (!open) return@LaunchedEffect
        drag = 0f
        try { while (web != null) { VideoDiag.poll(web); delay(if (VideoDiag.now == null) 150 else 500) } } finally { VideoDiag.shut() }
    }
    if (k <= 0f) return
    val ctx = LocalContext.current
    val far = with(LocalDensity.current) { 80.dp.toPx() }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    // 关的时候数字别先跳没了
    var last by remember { mutableStateOf<VidSnap?>(null) }
    var from by remember { mutableStateOf(0L) }
    if (open) { last = VideoDiag.now; from = VideoDiag.start }
    val s = last
    val steps = if (s != null && (s.playing || s.frame > 0)) VideoSay.steps(s, from) else listOf(null, null, null, null)
    val sum = steps.sumOf { it ?: 0 }
    val most = if (sum > 0) steps.indices.maxByOrNull { steps[it] ?: 0 } else null
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(max = maxHeight * .64f)
                .graphicsLayer { translationY = (1f - k) * size.height + drag }
                .background(VdSheet, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(rememberDraggableState { d -> drag = (drag + d).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { v ->
                    if (drag > far || v > 1600f) VideoDiag.open = false else animate(drag, 0f, animationSpec = tween(220, easing = Curves.decel)) { x, _ -> drag = x }
                })
                .windowInsetsPadding(WindowInsets.navigationBars).padding(start = 18.dp, end = 18.dp, top = 10.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(40.dp, 4.dp).background(Color.White.copy(alpha = .25f), RoundedCornerShape(2.dp)))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                Txt(VideoSay.say(s, from), Page.INK, 19.sp, Modifier.fillMaxWidth().padding(bottom = 16.dp), lineHeight = 26.sp, weight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().padding(bottom = 7.dp)) {
                    Txt("点开到出画面", Page.MUTED, 13.5.sp, Modifier.weight(1f), maxLines = 1)
                    if (sum > 0) Txt("${VideoDiag.sec(sum)} 秒", Page.INK, 13.5.sp, maxLines = 1, weight = FontWeight.SemiBold)
                }
                Box(Modifier.fillMaxWidth().height(12.dp).background(VdTrack, RoundedCornerShape(6.dp))) {
                    if (sum > 0) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        steps.forEachIndexed { i, v -> if (v != null && v * 200 > sum) Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(if (i == most) VdWarm else VdGrey, RoundedCornerShape(3.dp))) }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 18.dp)) {
                    steps.forEachIndexed { i, v ->
                        Column(Modifier.weight(1f)) {
                            Txt(v?.let { VideoDiag.sec(it) } ?: "–", if (i == most) VdWarm else Page.INK, 15.sp, maxLines = 1, weight = FontWeight.Medium)
                            Txt(VideoSay.STEPS[i], Page.MUTED, 12.5.sp, maxLines = 1)
                        }
                    }
                }
                val top = maxOf(s?.br ?: 0, s?.one ?: 0, s?.total ?: 0, 1L).toFloat()
                VdLine("视频要", s?.br ?: 0, top, Color(0xFF8D95A5))
                VdLine("单条线", s?.one ?: 0, top, VdGrey)
                VdLine("合起来", s?.total ?: 0, top, VdWarm)
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp)) {
                    VdStat(if (s != null) "${s.ahead.toInt()} 秒" else "–", "还能放", s != null && s.frame > 0 && s.playing && s.ahead < 2, Modifier.weight(1f))
                    VdStat(if (s != null) "${s.stalls} 次" else "–", "卡住", (s?.stalls ?: 0) > 0, Modifier.weight(1f))
                    VdStat(if (s != null) "${s.dropPct}%" else "–", "掉帧", (s?.dropPct ?: 0) >= 5, Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    CardSwitch(VideoDiag.boost, "多线加速") { VideoDiag.turn(web, it); rearm() }
                    Spacer(Modifier.width(11.dp))
                    Txt("多线加速", Page.INK, 14.5.sp, Modifier.weight(1f), maxLines = 1)
                    PressSurface({
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("视频诊断", VideoDiag.text(ctx))); copied = true
                    }, Modifier.height(40.dp), RoundedCornerShape(20.dp), fill = Color.Transparent, pressedFill = VdWarm.copy(alpha = .2f), pressScale = .96f, label = "复制诊断") {
                        Txt(if (copied) "已复制" else "复制诊断", VdWarm, 14.sp, Modifier.align(Alignment.Center).padding(horizontal = 14.dp), maxLines = 1, weight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun VdLine(name: String, v: Long, top: Float, color: Color) {
    val f by animateFloatAsState((v / top).coerceIn(0f, 1f), tween(300, easing = Curves.standard), label = "vdline")
    Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(name, Page.MUTED, 13.5.sp, Modifier.width(56.dp), maxLines = 1)
        Box(Modifier.weight(1f).height(12.dp).background(VdTrack, RoundedCornerShape(6.dp)).drawBehind {
            if (f > 0f) drawRoundRect(color, size = Size((size.width * f).coerceAtLeast(size.height), size.height), cornerRadius = CornerRadius(size.height / 2))
        })
        Txt(if (v > 0) "${VideoDiag.mbps(v)} Mbps" else "–", Page.INK, 13.5.sp, Modifier.width(90.dp), align = TextAlign.End, maxLines = 1)
    }
}

@Composable
private fun VdStat(a: String, b: String, bad: Boolean, modifier: Modifier) {
    Column(modifier) {
        Txt(a, if (bad) VdBad else Page.INK, 20.sp, maxLines = 1, weight = FontWeight.Medium)
        Txt(b, Page.MUTED, 12.5.sp, maxLines = 1)
    }
}
