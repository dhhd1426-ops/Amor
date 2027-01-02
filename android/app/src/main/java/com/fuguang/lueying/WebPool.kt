package com.fuguang.lueying

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import java.io.ByteArrayInputStream
import java.util.WeakHashMap
import java.util.concurrent.Executors

/**
 * 内置浏览器提速：
 * - 留住最近看过的 [KEEP] 个标签页（不算正看着的），切回来不重新加载；多出来的、内存紧张时的，存下记录再拆（切回去重新加载）。
 * - 后退前进走 Chromium 的往返缓存。
 * - 去广告的样式在网页一开始就塞进去，不等加载完（以前广告先闪一下、页面再跳一下）。
 * - 内核提前在后台启动；光标进搜索框时先和 Bing 连好。
 * 这些都先问手机上的 WebView 支不支持，不支持就和以前一样。全部在主线程调。
 */
object WebPool {
    private const val KEEP = 2
    /** 一个标签页里翻过的页最多在内存里留几页；再往前退就重新加载。不限的话翻得越久占得越多。 */
    private const val PAGES = 2
    /** 上面这条在这台手机上限没限住（诊断用）。 */
    var capped = false
        private set
    private val idle = LinkedHashMap<Int, WebView>()
    /** 正画着的那一个：整屏和卡里交接时，新的可能先建好、旧的才放手，靠它认。 */
    private val shown = HashMap<Int, WebView>()
    private val scripts = WeakHashMap<WebView, ScriptHandler>()
    /** 内核进程崩了的：只能拆，不能再碰。 */
    private val dead: MutableSet<WebView> = java.util.Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
    private var armed = false

    fun isShown(id: Int, w: WebView?) = w != null && w !in dead && shown[id] === w
    fun show(id: Int, w: WebView) { shown[id] = w }
    /** 正画着的这个标签页的 WebView。 */
    fun live(id: Int?): WebView? = shown[id]?.takeIf { it !in dead }
    /** 后台留着没拆的有几个（诊断用）。 */
    fun kept() = idle.size

    /** 这个标签页留着的 WebView；没有、或者是上一个界面留下的，返回 null。 */
    fun take(id: Int, c: Context): WebView? {
        val w = idle.remove(id) ?: return null
        if (w in dead || w.context !== c) { kill(w); return null }
        (w.parent as? ViewGroup)?.removeView(w)
        w.onResume()
        return w
    }

    /** 不画了：标签页还在、浏览器没关就留着，否则拆掉。 */
    fun put(id: Int, w: WebView) {
        val mine = shown[id] === w
        if (mine) shown.remove(id)
        val tb = InBrowser.tabs.firstOrNull { it.id == id }
        if (!mine || tb == null || w in dead || InBrowser.url == null || w.url.isNullOrEmpty()) {
            if (mine && tb != null && w !in dead) save(tb, w)
            kill(w)
            if (InBrowser.url == null) clear()
            return
        }
        w.webChromeClient = null
        w.setDownloadListener(null)
        w.setOnScrollChangeListener(null)
        w.setOnTouchListener(null)
        w.webViewClient = Idle(id)
        w.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(v){v.pause()})", null)
        w.onPause()
        idle.remove(id)?.let { kill(it) }
        idle[id] = w
        while (idle.size > KEEP) evict(idle.keys.first())
    }

    private fun save(tb: BrTab, w: WebView) { if (tb.url.isNotEmpty()) tb.state = Bundle().also { w.saveState(it) } }
    private fun evict(id: Int) { val w = idle.remove(id) ?: return; if (w !in dead) InBrowser.tabs.firstOrNull { it.id == id }?.let { save(it, w) }; kill(w) }
    private fun kill(w: WebView) { (w.parent as? ViewGroup)?.removeView(w); runCatching { if (w !in dead) w.stopLoading(); w.destroy() } }

    /** 标签页关了。 */
    fun drop(id: Int) { idle.remove(id)?.let { kill(it) } }
    /** 全拆（浏览器关了、内存紧张），记录留着。 */
    fun clear() { idle.keys.toList().forEach { evict(it) } }
    fun gone(w: WebView) { dead += w }

    /** 新建的 WebView：开往返缓存，最多留 [PAGES] 页（内核不支持限页数就用它自己的默认）。 */
    @androidx.annotation.OptIn(WebSettingsCompat.ExperimentalBackForwardCacheSettings::class)
    fun tune(w: WebView) {
        VideoDiag.listen(w); VideoTouch.listen(w)
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) return
            WebSettingsCompat.setBackForwardCacheEnabled(w.settings, true)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE_SETTINGS_EXPERIMENTAL_V3)) {
                WebSettingsCompat.getBackForwardCacheSettings(w.settings).setMaxPagesInCache(PAGES); capped = true
            }
        }
    }

    /** 手指在网页上时向系统要高刷，松手 1.5 秒后还回去（安卓 15 起有这个口子；省电模式照样能压住）。 */
    fun boost(w: WebView, e: MotionEvent) {
        if (Build.VERSION.SDK_INT < 35) return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { calm?.let { w.removeCallbacks(it) }; w.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                calm?.let { w.removeCallbacks(it) }
                calm = Runnable { w.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT }.also { w.postDelayed(it, 1500) }
            }
        }
    }
    private var calm: Runnable? = null

    /** 登记网页一开始就跑的：藏广告位、视频加速（video-boost.js）、视频上的按钮和手势（video-face.js）。放过了哪些网站、加速开没开写在脚本里，变了要重新登记。 */
    fun arm(w: WebView, css: String) {
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
            scripts.remove(w)?.remove()
            scripts[w] = WebViewCompat.addDocumentStartJavaScript(w, css + ";\n" + VideoDiag.script(w.context) + "\n" + VideoTouch.script(w.context), setOf("*"))
        }
    }

    /** App 打开 2.5 秒后在后台把内核启动好，第一次开网页不用再等它。 */
    fun warm(ctx: Context) {
        if (armed) return
        armed = true
        val app = ctx.applicationContext
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) {}
            @Deprecated("Deprecated in Java") override fun onLowMemory() { clear() }
            // 人还在用、系统已经喊内存紧（RUNNING_LOW / CRITICAL）也要放：留着的后台网页最占内存，不放就是整机一起卡
            @Suppress("DEPRECATION") override fun onTrimMemory(level: Int) { if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) clear() }
        })
        Handler(Looper.getMainLooper()).postDelayed({
            runCatching {
                val io = Executors.newSingleThreadExecutor()
                WebViewCompat.startUpWebView(app, WebViewStartUpConfig.Builder(io).build(), object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                    override fun onResult(result: WebViewStartUpResult) { io.shutdown() }
                    override fun onError(error: WebViewStartupException) { io.shutdown() }
                })
            }
        }, 2500)
    }

    /** 先把到这个网站的连接建好。 */
    @androidx.annotation.OptIn(Profile.ExperimentalPreconnect::class)
    fun preconnect(url: String) {
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) && WebViewFeature.isFeatureSupported(WebViewFeature.PRECONNECT))
                ProfileStore.getInstance().getProfile(Profile.DEFAULT_PROFILE_NAME)?.preconnect(url)
        }
    }

    /** 留在后台的页：照样拦广告、不许跳别的 App；内核崩了就丢掉，别带着整个 App 闪退。 */
    private class Idle(private val id: Int) : WebViewClient() {
        private val host = FileName.host(InBrowser.tabs.firstOrNull { it.id == id }?.url.orEmpty())
        override fun shouldInterceptRequest(view: WebView?, req: WebResourceRequest?): WebResourceResponse? =
            if (req != null && !req.isForMainFrame && AdBlock.blocks(req.url.toString(), host)) WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) else null
        override fun shouldOverrideUrlLoading(view: WebView?, req: WebResourceRequest?): Boolean = req?.url?.scheme?.lowercase().let { it != "http" && it != "https" }
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { gone(view); drop(id); return true }
    }
}
