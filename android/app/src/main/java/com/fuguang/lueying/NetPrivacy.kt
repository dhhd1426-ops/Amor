package com.fuguang.lueying

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.mutableStateOf
import org.json.JSONTokener

/**
 * 连接隐私：盾牌卡片里「运营商看得到吗」那两行和「诊断」用的状态。
 * 真正让运营商看不到网站名的只有 VPN；ECH（res/xml-v37/network_security.xml 里声明）在 Android 17 + WebView 161 起、且没走代理时才可能生效。
 * 判断 ECH 有没有生效看 Cloudflare 检测页回的 sni=，不看本地开关。
 */
object NetPrivacy {
    private const val TRACE = "https://crypto.cloudflare.com/cdn-cgi/trace"

    private fun cm(ctx: Context) = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** 现在是不是走着 VPN（FlClash 这类也算）。 */
    fun vpn(ctx: Context): Boolean = runCatching {
        val c = cm(ctx)
        c.getNetworkCapabilities(c.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }.getOrDefault(false)

    private fun dns(ctx: Context): String = runCatching {
        val c = cm(ctx)
        val lp = c.getLinkProperties(c.activeNetwork) ?: return@runCatching "读不到"
        val name = lp.privateDnsServerName
        when {
            name != null -> name + if (lp.isPrivateDnsActive) " · 已连上" else " · 连不上"
            lp.isPrivateDnsActive -> "自动"
            else -> "没开"
        }
    }.getOrElse { "读不到（${it.javaClass.simpleName}）" }

    /** App 的 ECH 声明系统认不认：3 = 启用，4 = 必须。API 37 才有这个方法，用反射取，老系统不碰。 */
    private fun ech(): String {
        if (Build.VERSION.SDK_INT < 37) return "这个系统不认（要 Android 17）"
        return runCatching {
            val p = android.security.NetworkSecurityPolicy.getInstance()
            val m = p.javaClass.getMethod("getDomainEncryptionMode", String::class.java).invoke(p, "crypto.cloudflare.com") as Int
            if (m == 3 || m == 4) "已生效（模式 $m）" else "没生效（模式 $m）"
        }.getOrElse { "读不到（${it.javaClass.simpleName}）" }
    }

    private fun report(ctx: Context, vpn: Boolean, test: String): String {
        val wv = runCatching { WebView.getCurrentWebViewPackage() }.getOrNull()
        val app = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        return listOf(
            "VPN：" + if (vpn) "开着" else "没开",
            "私人 DNS：" + dns(ctx) + if (vpn && dns(ctx).contains("已连上")) "（和 VPN 一起开着，分流可能失灵）" else "",
            "ECH 声明：" + ech(),
            "系统：Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
            "WebView：" + (wv?.versionName ?: "?") + "（" + (wv?.packageName ?: "?") + "）",
            "实测：$test",
            "手机：${Build.MANUFACTURER} ${Build.MODEL} · App $app",
        ).joinToString("\n")
    }

    /** 用 WebView 自己的网络去开一次 Cloudflare 的检测页，读回 sni=encrypted / plaintext。要在主线程调。 */
    private fun test(ctx: Context, done: (String) -> Unit) {
        val w = WebView(ctx.applicationContext)
        var over = false
        fun end(s: String) {
            if (over) return
            over = true
            w.post { runCatching { w.stopLoading(); w.destroy() } }
            done(s)
        }
        w.settings.javaScriptEnabled = true
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                view?.evaluateJavascript("document.body ? document.body.innerText : ''") { r ->
                    val t = runCatching { JSONTokener(r).nextValue() as? String }.getOrNull().orEmpty()
                    val sni = Regex("sni=(\\S+)").find(t)?.groupValues?.get(1)
                    val tls = Regex("tls=(\\S+)").find(t)?.groupValues?.get(1)
                    end(if (sni != null) "sni=$sni" + (if (tls != null) " · $tls" else "") else "没测出来：页面里没有 sni（" + t.take(60) + "）")
                }
            }
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) end("没测出来：" + error?.description)
            }
        }
        w.postDelayed({ end("没测出来：10 秒没回应") }, 10_000)
        w.loadUrl(TRACE)
    }

    /** 诊断弹层：开着 VPN 时不测（流量交给 VPN，测出来的不是这台手机到网站的那一段）。 */
    fun openDiag(ctx: Context) {
        val v = vpn(ctx)
        val result = mutableStateOf(if (v) "开着 VPN，不测" else "正在测…")
        if (!v) test(ctx) { result.value = it }
        AppSheet.open { KSheetTitle("诊断"); DiagBox(report(ctx, v, result.value)) }
    }
}
