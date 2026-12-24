package com.fuguang.lueying

import android.app.Activity
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * 流畅度诊断（内置浏览器「更多」里，原型 3XrpKAMdmkbn5MfydSp3zs）：卡顿别靠猜，开着它把卡的操作做一遍，结果复制出来看。
 * 分三头记：
 * - 每一帧花在哪一步（系统的 FrameMetrics）：界面线程慢还是显卡慢；
 * - 界面线程一条消息跑过 32ms 时它正在跑什么（隔 12ms 抓一次调用栈，BlockCanary 的办法）；
 * - 网页自己：长任务和画面断档（往网页里放一小段脚本数）。
 * 另外记「起滑」：手指划出去到网页真的动，等了多久；划了没动的有几次。
 * 不记网址和网页内容。只在记录时挂这些钩子，平时零开销。
 */
object BrPerf {
    class Result(val secs: Int, val janks: Int, val worst: Int, val text: String)

    var on by mutableStateOf(false)
        private set
    var startAt = 0L
        private set
    var result by mutableStateOf<Result?>(null)
    /** 浏览器那一层界面重画了几次（InBrowserLayer 里加一）。 */
    @Volatile var recomposed = 0

    private val lock = Any()
    private var win: Window? = null
    private var ht: HandlerThread? = null
    private var listener: Window.OnFrameMetricsAvailableListener? = null
    private var frameNs = 16_666_667L
    private var hz = 60f
    private var frames = 0
    private var janks = 0
    private var worst = 0L
    private var uiJ = 0
    private var gpuJ = 0
    private val STAGES = intArrayOf(FrameMetrics.UNKNOWN_DELAY_DURATION, FrameMetrics.INPUT_HANDLING_DURATION, FrameMetrics.ANIMATION_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION,
        FrameMetrics.DRAW_DURATION, FrameMetrics.SYNC_DURATION, FrameMetrics.COMMAND_ISSUE_DURATION, FrameMetrics.SWAP_BUFFERS_DURATION)
    private val NAMES = listOf("等界面线程", "输入", "动画", "布局", "画", "同步", "提交", "交换", "显卡")
    private val sums = LongArray(9)

    private val msgAt = AtomicLong(0)
    private var sampler: Thread? = null
    private val hot = HashMap<String, Int>()
    private var stalls = 0
    private var stallMax = 0L

    private var slop = 0f
    private var x0 = 0f
    private var y0 = 0f
    /** 手指竖着划出去的那一刻；网页动了就归零。 */
    private var goAt = 0L
    private var judged = true
    private val waits = ArrayList<Long>()
    private var stuck = 0

    /** 网页收到的每个触摸（界面线程）。 */
    fun touch(v: View, e: MotionEvent) {
        if (!on) return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; goAt = 0L; judged = false; slop = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat() }
            MotionEvent.ACTION_POINTER_DOWN -> { judged = true; goAt = 0L }
            MotionEvent.ACTION_MOVE -> if (!judged) {
                val dx = abs(e.x - x0); val dy = abs(e.y - y0)
                if (dy > slop && dy > dx) { judged = true; goAt = e.eventTime } else if (dx > slop * 3) judged = true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (goAt != 0L && abs(e.y - y0) > slop * 4) stuck++; goAt = 0L; judged = true }
        }
    }
    /** 网页滚了。 */
    fun scrolled() { if (on && goAt != 0L) { waits += SystemClock.uptimeMillis() - goAt; goAt = 0L } }

    private const val JS = "(function(){if(window.__amorPerf)return;if(window.__fgN)window.__fgN.seek=window.__fgN.tap=window.__fgN.hold=0;var p=window.__amorPerf={n:0,max:0,sum:0,f:0,gap:0,gmax:0,last:0,on:true};" +
        "try{var o=new PerformanceObserver(function(l){l.getEntries().forEach(function(e){p.n++;p.sum+=e.duration;if(e.duration>p.max)p.max=e.duration})});o.observe({type:'longtask'});p.stop=function(){o.disconnect()}}catch(e){}" +
        "function r(t){if(!p.on)return;if(p.last){var d=t-p.last;p.f++;if(d>50)p.gap++;if(d>p.gmax)p.gmax=d}p.last=t;requestAnimationFrame(r)}requestAnimationFrame(r)})()"
    private const val READ = "(function(){var p=window.__amorPerf;if(!p)return '';p.on=false;if(p.stop)p.stop();delete window.__amorPerf;p.g=window.__fgN||null;p.v=window.__fgPre?window.__fgPre():null;return JSON.stringify(p)})()"

    /** 记录中换了页、换了标签页：新的一页也数上（上一页数到的就丢了）。 */
    fun inject(w: WebView?) { if (on) w?.evaluateJavascript(JS, null) }

    fun start(act: Activity?, w: WebView?) {
        if (on || act == null) return
        synchronized(lock) { frames = 0; janks = 0; worst = 0; uiJ = 0; gpuJ = 0; sums.fill(0); hot.clear(); stalls = 0; stallMax = 0 }
        recomposed = 0; result = null; waits.clear(); stuck = 0; goAt = 0L; judged = true
        @Suppress("DEPRECATION")
        hz = (if (Build.VERSION.SDK_INT >= 30) act.display?.refreshRate else act.windowManager.defaultDisplay.refreshRate)?.takeIf { it > 1f } ?: 60f
        frameNs = (1e9 / hz).toLong()
        val t = HandlerThread("perf").also { it.start() }
        val l = Window.OnFrameMetricsAvailableListener { _, fm, _ ->
            val total = fm.getMetric(FrameMetrics.TOTAL_DURATION)
            synchronized(lock) {
                frames++
                if (total > worst) worst = total
                if (total > frameNs * 18 / 10) {
                    janks++
                    var ui = 0L; var gpu = 0L
                    for (i in STAGES.indices) { val v = fm.getMetric(STAGES[i]).coerceAtLeast(0); sums[i] += v; if (i < 5) ui += v else gpu += v }
                    if (Build.VERSION.SDK_INT >= 31) { val v = fm.getMetric(FrameMetrics.GPU_DURATION).coerceAtLeast(0); sums[8] += v; gpu += v }
                    if (ui >= gpu) uiJ++ else gpuJ++
                }
            }
        }
        runCatching { act.window.addOnFrameMetricsAvailableListener(l, Handler(t.looper)) }
        win = act.window; ht = t; listener = l
        // 界面线程每条消息的起止
        Looper.getMainLooper().setMessageLogging { s -> msgAt.set(if (s.startsWith(">")) SystemClock.uptimeMillis() else 0L) }
        on = true; startAt = SystemClock.uptimeMillis()
        val main = Looper.getMainLooper().thread
        sampler = Thread {
            var seen = 0L
            while (on) {
                try { Thread.sleep(12) } catch (_: InterruptedException) { break }
                val s = msgAt.get()
                if (s == 0L) continue
                val d = SystemClock.uptimeMillis() - s
                if (d < 32) continue
                val k = where(main.stackTrace)
                synchronized(lock) {
                    if (s != seen) { seen = s; stalls++ }
                    if (d > stallMax) stallMax = d
                    hot[k] = (hot[k] ?: 0) + 1
                }
            }
        }.also { it.isDaemon = true; it.start() }
        w?.evaluateJavascript(JS, null)
    }

    /** 调用栈里先找 App 自己的那一层，再带上最顶上正在跑的。 */
    private fun where(st: Array<StackTraceElement>): String {
        if (st.isEmpty()) return "？"
        fun short(e: StackTraceElement) = e.className.substringAfterLast('.').split('$').take(3).joinToString("$") + "." + e.methodName
        val top = short(st[0])
        val mine = st.firstOrNull { it.className.startsWith("com.fuguang.lueying") && !it.className.contains("BrPerf") }
        if (mine != null) return short(mine).let { if (it == top) it else "$it ← $top" }
        val who = when {
            st.any { it.className.startsWith("org.chromium") || it.className.startsWith("android.webkit") || it.className.contains("WebView") } -> "WebView 内核"
            st.any { it.className.startsWith("androidx.compose") } -> "Compose"
            else -> "系统"
        }
        return "$who：$top"
    }

    private fun unhook() {
        on = false
        Looper.getMainLooper().setMessageLogging(null); msgAt.set(0)
        sampler?.interrupt(); sampler = null
        listener?.let { l -> runCatching { win?.removeOnFrameMetricsAvailableListener(l) } }
        ht?.quitSafely(); win = null; ht = null; listener = null
    }

    /** 浏览器关了：不出结果，收摊。 */
    fun cancel() { if (on) unhook() }

    fun stop(ctx: Context, w: WebView?, extra: String) {
        if (!on) return
        val secs = ((SystemClock.uptimeMillis() - startAt) / 1000).toInt()
        unhook()
        var built = false
        fun build(page: String?) {
            if (built) return
            built = true
            result = runCatching { report(ctx, secs, page, extra) }.getOrElse { Result(secs, janks, (worst / 1_000_000).toInt(), "诊断没拼出来：$it") }
        }
        if (w == null) build(null) else {
            w.evaluateJavascript(READ) { r -> build(r) }
            w.postDelayed({ build(null) }, 800)
        }
    }

    private fun ms(ns: Long) = "%.1f".format(ns / 1e6)

    private fun report(ctx: Context, secs: Int, page: String?, extra: String): Result = synchronized(lock) {
        val sb = StringBuilder()
        val worstMs = (worst / 1_000_000).toInt()
        sb.append("流畅度 · ${secs / 60}:${"%02d".format(secs % 60)} · $frames 帧 · 掉帧 $janks · 最长 $worstMs ms · 屏幕 ${hz.toInt()} Hz\n")
        if (frames == 0) sb.append("没收到帧数据（这台手机不给，或者这段时间画面没动）\n")
        if (janks > 0) {
            sb.append("卡在哪：界面线程 $uiJ 次 · 显卡 $gpuJ 次\n")
            sb.append("掉帧的帧平均花在（ms）：" + NAMES.indices.filter { it < 8 || Build.VERSION.SDK_INT >= 31 }.joinToString(" · ") { "${NAMES[it]} ${ms(sums[it] / janks)}" } + "\n")
        }
        if (stalls > 0) {
            sb.append("界面线程卡住 $stalls 回，最长 $stallMax ms，当时在跑：\n")
            hot.entries.sortedByDescending { it.value }.take(10).forEach { sb.append("${"%4d".format(it.value)} 次  ${it.key}\n") }
        } else sb.append("界面线程没有卡过 32 ms 以上\n")
        sb.append("浏览器界面重画 $recomposed 次\n")
        val ws = waits.sorted()
        sb.append(if (ws.isEmpty() && stuck == 0) "起滑：没记到\n"
            else "起滑：" + (if (ws.isEmpty()) "" else "${ws.size} 次，划出去到页面动 中位 ${ws[ws.size / 2]} ms，最长 ${ws.last()} ms · ") + "划了没动 $stuck 次（到顶到底、页面里的小框也算）\n")
        val p = runCatching { JSONObject(JSONTokener(page.orEmpty()).nextValue() as String) }.getOrNull()
        sb.append(if (p == null) "网页自己：没记到（中途换了页，或者这页不让放脚本）\n"
            else "网页自己：长任务 ${p.optInt("n")} 次，最长 ${p.optDouble("max", 0.0).toInt()} ms，共 ${p.optDouble("sum", 0.0).toInt()} ms；画面 ${p.optInt("f")} 帧，断档 ${p.optInt("gap")} 次，最长 ${p.optDouble("gmax", 0.0).toInt()} ms\n")
        val g = p?.optJSONObject("g"); val vs = p?.optJSONArray("v")
        if (g != null || vs != null) sb.append("视频：页内 ${vs?.optInt(0) ?: 0} 个，其中预览 ${vs?.optInt(1) ?: 0} 个 · 手势接走 滑 ${g?.optInt("seek") ?: 0} 点 ${g?.optInt("tap") ?: 0} 按 ${g?.optInt("hold") ?: 0}\n")
        val wall = Walls.list.firstOrNull { it.id == Walls.current }?.kind ?: "默认"
        sb.append("当时：标签页 ${InBrowser.tabs.size} 张（后台留着 ${WebPool.kept()} 张，翻过的页${if (WebPool.capped) "最多留 2 页" else "没限住"}）· $extra · 壁纸 $wall\n")
        runCatching {
            val mi = ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
            val rt = Runtime.getRuntime()
            sb.append("内存：可用 ${mi.availMem shr 20} MB / 共 ${mi.totalMem shr 20} MB${if (mi.lowMemory) "（紧张）" else ""} · App 堆 ${(rt.totalMemory() - rt.freeMemory()) shr 20} MB\n")
        }
        val wv = runCatching { WebViewCompat.getCurrentWebViewPackage(ctx)?.versionName }.getOrNull() ?: "?"
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        sb.append("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · WebView $wv · App $ver")
        Result(secs, janks, worstMs, sb.toString())
    }
}

private val Warm = Color(0xFFE9B48E)

private fun clock(s: Int) = "${s / 60}:${"%02d".format(s % 60)}"

/** 记录中的胶囊：从网页顶上落下来（进 420ms decel、出 280ms accel）。红点和秒数每拍只改一下，不连着动，免得它自己占帧。 */
@Composable
internal fun PerfChip(modifier: Modifier, onStop: () -> Unit) {
    val on = BrPerf.on
    val k by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 420 else 280, easing = if (on) Curves.decel else Curves.accel), label = "perfchip")
    var secs by remember { mutableIntStateOf(0) }
    var dim by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        secs = 0
        while (true) { delay(500); dim = !dim; secs = ((android.os.SystemClock.uptimeMillis() - BrPerf.startAt) / 1000).toInt() }
    }
    if (k <= 0f) return
    Row(
        modifier.graphicsLayer { translationY = -(1f - k) * 56.dp.toPx(); alpha = k }.height(36.dp).background(Color(0xFF262A32), RoundedCornerShape(18.dp)).padding(start = 12.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(Color(0xFFE06A5A).copy(alpha = if (dim) .3f else 1f), CircleShape))
        Spacer(Modifier.width(8.dp))
        Txt("记录中 ${clock(secs)}", Page.INK, 12.5.sp, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        PressSurface(onStop, Modifier.height(26.dp), RoundedCornerShape(13.dp), fill = Warm, pressedFill = Warm.copy(alpha = .85f), pressScale = .95f, label = "结束") {
            Txt("结束", Skin.onAccent, 12.5.sp, Modifier.align(Alignment.Center).padding(horizontal = 11.dp), weight = FontWeight.SemiBold)
        }
    }
}

/** 结果：三个数，下面是能复制的诊断。和别的底部弹层一样进 420ms、出 280ms，往下拖着关。 */
@Composable
internal fun PerfSheet() {
    val r = BrPerf.result
    var last by remember { mutableStateOf<BrPerf.Result?>(null) }
    if (r != null) last = r
    val open = r != null
    val k by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 420 else 280, easing = if (open) Curves.decel else Curves.accel), label = "perfsheet")
    var drag by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) { if (open) drag = 0f }
    if (k <= 0f) return
    val it = last ?: return
    val ctx = LocalContext.current
    val far = with(LocalDensity.current) { 80.dp.toPx() }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = k }.background(Skin.scrim(.5f)).pointerInput(Unit) { detectTapGestures { BrPerf.result = null } })
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth()
                .graphicsLayer { translationY = (1f - k) * size.height + drag }
                .background(Skin.sheet, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(rememberDraggableState { d -> drag = (drag + d).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { v ->
                    if (drag > far || v > 1600f) BrPerf.result = null else animate(drag, 0f, animationSpec = tween(220, easing = Curves.decel)) { x, _ -> drag = x }
                })
                .windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 14.dp).size(40.dp, 4.dp).background(veil(.25f), RoundedCornerShape(2.dp)))
            Txt("流畅度诊断", Page.INK, 17.sp, weight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(clock(it.secs) to "记录了", "${it.janks} 次" to "掉帧", "${it.worst} ms" to "最长一帧").forEach { (a, b) ->
                    Column(Modifier.weight(1f).background(veil(.05f), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 11.dp)) {
                        Txt(a, Page.INK, 21.sp, maxLines = 1, weight = FontWeight.Medium)
                        Txt(b, Page.MUTED, 11.5.sp, maxLines = 1)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .28f), RoundedCornerShape(14.dp))) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt("诊断", Page.MUTED, 12.sp, Modifier.weight(1f), maxLines = 1)
                    PressSurface({
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("诊断", it.text)); copied = true
                    }, Modifier, RoundedCornerShape(50), fill = Color.Transparent, pressedFill = Warm.copy(alpha = .22f), pressScale = .97f, label = "复制") {
                        Txt(if (copied) "已复制" else "复制", Warm, 13.sp, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), maxLines = 1)
                    }
                }
                Box(Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
                    Txt(it.text, Page.INK.copy(alpha = .88f), 12.sp, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), lineHeight = 18.sp, family = FontFamily.Monospace)
                }
            }
        }
    }
}
