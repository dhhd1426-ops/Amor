package com.fuguang.lueying

/**
 * DeepSeek 充值流程里「下一步去哪」的判断。不碰界面和 WebView，单独一个文件，单元测试直接测它（PayFlowTest）。
 *
 * 两条规矩，都是为了不再出现「正在拉起微信」和登录页来回跳：
 * 1. 登没登录以官方页面停在哪为准。停在登录页就是没登录，哪怕 localStorage 里还留着凭证
 *    （过期的旧凭证会留着，没登录时也可能只是一个 {"value":null} 的空壳）。
 * 2. 付款途中被踢回登录页，一次充值里只自动回头一次；再被踢就亮出页面，交给用户自己点。
 */
internal object PayFlow {
    enum class Step { Amount, Login, Paying, Manual }

    const val HOST = "platform.deepseek.com"
    /** 拆开后的凭证至少这么长才算数：挡掉 "undefined"、"[object Object]" 这类占位。 */
    private const val MIN_TOKEN = 16

    /** 网页此刻的样子。[token] 是 localStorage.userToken 拆开后的长度，没有或是空壳为 0；凭证本身不取出来。 */
    data class Page(val host: String, val path: String, val token: Int)

    /** 和 DeepSeekPay.script() 里认登录页的写法一致。 */
    fun onSignIn(path: String) = Regex("sign_in|login").containsMatchIn(path)

    fun signedIn(p: Page) = p.host == HOST && !onSignIn(p.path) && p.token >= MIN_TOKEN

    /** 点了支付，或在登录页上每秒看一次：登录着才去付款。 */
    fun next(p: Page) = if (signedIn(p)) Step.Paying else Step.Login

    /** 付款途中官方把页面踢回了登录页。[kicks] 是这次充值里之前已经被踢过几次。 */
    fun kicked(kicks: Int) = if (kicks < 1) Step.Login else Step.Manual
}
