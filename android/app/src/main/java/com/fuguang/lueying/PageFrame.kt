package com.fuguang.lueying

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Outline
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * 装网页的框。整屏浏览器里什么都不做；内容卡里（[card]）管地址条的收放（原型 8gcpmHpiGSpfyXVXeHmdsr）：
 * 框铺满整张卡，网页停在地址条底下（让出 [TOP]dp）；往下滑先把地址条顶出去，网页补上来，往上滑马上回来。
 *
 * 跟手靠挪网页、不靠改滚动：网页和手指挪得一样多，它自己看手指就是没动，所以这一段不滚，字不会走两倍快。
 * 要等网页自己先滚起来（[scrolled]）才接手，不然点按、长按会被认错；页面里面自己滚的那种也因此不收。
 * 网页的高度只在收放的两头各改一次，中途不改：每改一次网页都要重新排版。
 */
@SuppressLint("ViewConstructor")
internal class PageFrame(c: Context, val web: WebView, private val card: Boolean, private val onSettle: (Boolean) -> Unit) : FrameLayout(c) {
    companion object { const val TOP = 56 }

    private val dp = resources.displayMetrics.density
    private val top = TOP * dp
    /** 地址条让出去了多少像素：0 全露着，[top] 全收起。 */
    private var bar = 0f
    /** 网页按整张卡的高度排（收着或正在收放）；false = 让开地址条那一截。 */
    private var tall = false
    private var finger = false
    private var multi = false
    private var follow = false
    private var lastY = 0f
    /** 这一页手指碰过没有：网页刚打开、自己跳到上次的位置，不算往下滑。 */
    private var used = false
    private var goal = false
    private var anim: ValueAnimator? = null
    private var gone = false
    private var grewAt = 0L

    init {
        // 留着的网页可能上一次是在另一种框里
        web.translationY = if (card) top else 0f
        web.clipToOutline = card
        web.outlineProvider = if (!card) ViewOutlineProvider.BACKGROUND else object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                // 20dp 圆角，收到顶时和内容卡一样 28dp；宽屏底下的圆角由内容卡裁
                val r = (20f + 8f * bar / top) * dp
                val h = this@PageFrame.height - top + bar
                if (h > 0f) o.setRoundRect(0, 0, v.width, (h + if (Shell.wide) r else 0f).toInt(), r)
            }
        }
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (card) InBrowser.cardBar = 0f
    }

    override fun onMeasure(w: Int, h: Int) {
        if (!card) return super.onMeasure(w, h)
        val ww = MeasureSpec.getSize(w); val hh = MeasureSpec.getSize(h)
        setMeasuredDimension(ww, hh)
        if (web.parent === this) web.measure(MeasureSpec.makeMeasureSpec(ww, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((hh - if (tall) 0 else top.toInt()).coerceAtLeast(0), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (!card) return super.onLayout(changed, l, t, r, b)
        if (web.parent === this) { web.layout(0, 0, web.measuredWidth, web.measuredHeight); web.invalidateOutline() }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (!card) return super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { stop(); finger = true; multi = false; follow = false; used = true; lastY = e.y }
            MotionEvent.ACTION_POINTER_DOWN -> multi = true
            MotionEvent.ACTION_MOVE -> {
                // 先挪网页再把这一下交给它：它拿到的坐标已经减掉挪的那段
                if (follow && !multi) move((bar + lastY - e.y).coerceIn(0f, top))
                lastY = e.y
            }
        }
        val took = super.dispatchTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            finger = false
            // 停在网页最顶上时不许收着：那里再往下拉网页不会滚，地址条就叫不回来了
            if (follow || (bar > 0f && bar < top)) settle(bar > top / 2 && web.scrollY > 0)
            follow = false
        }
        return took
    }

    /** 网页滚了 [dy]；[hide] 是工具条按方向认出来的收还是放。松手后的惯性、网页自己跳，都只看它。 */
    fun scrolled(dy: Int, hide: Boolean) {
        if (!card || dy == 0) return
        if (finger) { if (!multi) follow = true } else if (!hide || used) settle(hide)
    }

    /** 网页变高以后，停在最底下的会被系统往回挪一截（滚动的余地少了 [TOP]dp）。 */
    fun nudged(y: Int, old: Int) = y in 1 until old && old - y <= top + 1 && SystemClock.uptimeMillis() - grewAt < 300 && !web.canScrollVertically(1)

    /** 换了一页：地址条出来。 */
    fun fresh() { used = false; if (card && !finger) settle(false) }

    fun settle(hide: Boolean) {
        if (!card || gone) return
        val to = if (hide) top else 0f
        if (anim != null && goal == hide) return
        stop()
        onSettle(hide)
        if (bar == to) { rest(); return }
        goal = hide
        anim = ValueAnimator.ofFloat(bar, to).apply {
            duration = 240
            interpolator = PathInterpolator(.05f, .7f, .1f, 1f)
            addUpdateListener { if (anim === it) move(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { if (anim === a) { anim = null; rest() } } })
            start()
        }
    }

    fun release() { gone = true; stop(); removeAllViews() }

    private fun stop() { val a = anim; anim = null; a?.cancel() }
    private fun rest() { if (bar <= 0f && tall) { tall = false; requestLayout() } }
    private fun move(v: Float) {
        if (gone || v == bar) return
        if (!tall) { tall = true; grewAt = SystemClock.uptimeMillis(); requestLayout() }
        bar = v
        web.translationY = top - v
        web.invalidateOutline()
        InBrowser.cardBar = v
    }
}
