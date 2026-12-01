package com.fuguang.lueying

import com.fuguang.lueying.PayFlow.Page
import com.fuguang.lueying.PayFlow.Step
import org.junit.Assert.*
import org.junit.Test

/** DeepSeek 充值：「正在拉起微信」和登录页不许来回跳（2026-12-01 录屏里的毛病）。 */
class PayFlowTest {
    private val signIn = Page(PayFlow.HOST, "/sign_in", 64)
    private val topUp = Page(PayFlow.HOST, "/top_up", 64)

    /**
     * 照 DeepSeekPay.PaySheet 的走法把一次充值跑一遍：第 0 拍是点「支付」，之后每拍是登录页的一次查看或付款脚本的一次运行。
     * [site] 给出那一拍网页的样子；返回依次进过的步骤。付款页没被踢就算拉起了付款 App，到此为止。
     */
    private fun run(ticks: Int, site: (tick: Int) -> Page): List<Step> {
        var kicks = 0
        var step = PayFlow.next(site(0))
        val seen = mutableListOf(step)
        for (t in 1..ticks) {
            val p = site(t)
            val to = when (step) {
                Step.Login -> PayFlow.next(p)
                Step.Paying -> if (PayFlow.onSignIn(p.path)) PayFlow.kicked(kicks++) else return seen
                else -> return seen
            }
            if (to != step) { step = to; seen += to }
        }
        return seen
    }

    @Test fun staleTokenOnSignInPageWaitsForLogin() {
        // 录屏里的情形：官方页面一直停在登录页，localStorage 里却一直有凭证
        assertEquals(listOf(Step.Login), run(30) { signIn })
    }

    @Test fun emptyShellIsNotAToken() {
        assertFalse(PayFlow.signedIn(Page(PayFlow.HOST, "/top_up", 0)))
        assertFalse(PayFlow.signedIn(Page(PayFlow.HOST, "/top_up", "[object Object]".length)))
    }

    @Test fun otherSitesNeverCountAsSignedIn() {
        assertFalse(PayFlow.signedIn(Page("cdn.deepseek.com", "/policies/zh-CN/terms.html", 64)))
        assertFalse(PayFlow.signedIn(Page("", "", 0)))
    }

    @Test fun signedInGoesStraightToPaying() {
        assertEquals(listOf(Step.Paying), run(5) { topUp })
    }

    @Test fun loginThenPay() {
        // 没登录：登录页上停着，第 6 拍登录完成，转去付款
        val seen = run(20) { t -> if (t < 6) Page(PayFlow.HOST, "/sign_in", 0) else topUp }
        assertEquals(listOf(Step.Login, Step.Paying), seen)
    }

    @Test fun lateRedirectGetsOneRoundTripThenStops() {
        // 点支付时过期凭证还没被官方踢：先去付款，被踢回登录，登录后又被踢，就停手亮出页面
        val site = { t: Int -> when (t) { 0 -> topUp; 1 -> signIn; 2 -> topUp; else -> signIn } }
        assertEquals(listOf(Step.Paying, Step.Login, Step.Paying, Step.Manual), run(30, site))
    }

    @Test fun flappingSiteNeverLoops() {
        // 官方页面一拍说登录着、一拍踢回登录页，没完没了：付款最多进两次，最后停在亮出页面
        val seen = run(200) { t -> if (t % 2 == 0) topUp else signIn }
        assertTrue(seen.count { it == Step.Paying } <= 2)
        assertEquals(Step.Manual, seen.last())
    }
}
