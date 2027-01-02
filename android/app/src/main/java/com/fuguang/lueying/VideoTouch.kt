package com.fuguang.lueying

import android.content.Context
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * 网页里的视频原地换上 Amor 的按钮和手势（原型 https://claude.ai/artifact/WhbwZjY2bzUwZxYj878pJU 的「嵌在网页里」）。
 * 画面还是网页那个 <video>，不重新加载；脚本在 assets/video-face.js，哪些接、哪些让给网站都写在那里。
 * 进了全屏，放视频的那个窗口（网页本身或内嵌窗口）每 250ms 从 amorFace 这个口子报一次进度，[FullPlayer] 的按钮也从这里发回去。
 */
object VideoTouch {
    private const val PORT = "amorFace"
    private class Live(val proxy: JavaScriptReplyProxy)
    private val live = WeakHashMap<WebView, Live>()
    private var code: String? = null
    /** 全屏那层在听：网页报来一次就对齐一次。 */
    internal var heard: ((VidState) -> Unit)? = null

    fun script(ctx: Context): String =
        code ?: runCatching { ctx.assets.open("video-face.js").bufferedReader().use { it.readText() } }.getOrDefault("").also { code = it }

    /** 新建的 WebView 登记一次，之后开的每一页都有这个口子。 */
    fun listen(w: WebView) {
        runCatching {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
            WebViewCompat.addWebMessageListener(w, PORT, setOf("*")) { view, msg, _, _, proxy ->
                val s = msg.data
                if (s != null && s.length < 1000) runCatching {
                    if (JSONObject(s).has("bye")) live.remove(view)
                    else VideoCtl.parse(s)?.let { live[view] = Live(proxy); heard?.invoke(it) }
                }
            }
        }
    }

    /** 全屏的视频有没有在报：没有（老内核没这个口子）就照旧用 JS 去问。 */
    fun on(w: WebView?) = w != null && live.containsKey(w)

    /** 全屏收了：下次是别的窗口也说不定。 */
    fun left(w: WebView?) { if (w != null) live.remove(w) }

    /** 发一个动作给正全屏的那个窗口；没接上返回 false。 */
    fun send(w: WebView?, op: String, x: Double = 0.0): Boolean {
        val l = live[w ?: return false] ?: return false
        return runCatching { l.proxy.postMessage("$op $x") }.isSuccess
    }
}
