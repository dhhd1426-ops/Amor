package com.fuguang.lueying

/** 网页里那个视频的一次快照（video-boost.js 的 snap）。时刻都是毫秒时间戳，0 = 还没到那一步；速度是 bit/s。 */
data class VidSnap(
    val kind: String = "", val on: Boolean = true, val no: String = "", val playing: Boolean = false, val now: Long = 0, val nav: Long = 0,
    val t0: Long = 0, val list: Long = 0, val ttfb: Long = 0, val seg1: Long = 0, val frame: Long = 0,
    val br: Long = 0, val one: Long = 0, val many: Long = 0, val all: Long = 0,
    val ahead: Double = 0.0, val stalls: Int = 0, val stallMs: Long = 0, val seekMs: Long = 0, val frames: Int = 0, val drops: Int = 0,
) {
    /** 现在总共多快：量到过多线就用多线的。 */
    val total get() = if (on && many > 0) many else if (all > 0) all else one
    val dropPct get() = if (frames > 0) drops * 100 / frames else 0
}

/** 视频诊断里和界面无关的那一半：时间花在哪一步、一句话结论。 */
object VideoSay {
    val STEPS = listOf("找地址", "连上", "下第一段", "出画面")

    /** 从哪一刻算「点开」：播放器里点过就从那一下；不然是外面那一层拿到地址前的最后一下；都没有就是打开网页那一刻。 */
    fun start(s: VidSnap, topNav: Long, taps: List<Long>): Long {
        if (s.t0 > 0) return s.t0
        val edge = if (s.list > 0) s.list else s.now
        val nav = if (topNav in 1..edge) topNav else s.nav
        return taps.filter { it in nav..edge }.maxOrNull() ?: nav
    }

    /** 四步各多少毫秒；正在走的那一步算到现在，没走到的是 null。 */
    fun steps(s: VidSnap, start: Long): List<Long?> {
        var at = start; var over = false
        return listOf(s.list, s.ttfb, s.seg1, s.frame).map { m ->
            if (over) return@map null
            // 后面的步子已经走过、这一步却没记到：当它没花时间
            val end = when { m > 0 -> m; s.frame > 0 -> at; else -> { over = true; s.now } }
            (end - at).coerceAtLeast(0).also { at = maxOf(at, end) }
        }
    }

    fun say(s: VidSnap?, start: Long): String {
        if (s == null || (s.kind.isEmpty() && s.frame == 0L)) return "这一页还没有视频在放"
        val st = steps(s, start); val sum = st.sumOf { it ?: 0 }
        if (s.frame == 0L) return when {
            !s.playing -> "点播放，开始看"
            s.list == 0L -> "正在找播放地址"
            s.ttfb == 0L -> "正在连视频服务器"
            else -> "正在下第一段"
        }
        if (s.frames > 50 && s.dropPct >= 8 && s.ahead > 3) return "网够快，是手机解码跟不上"
        val find = st[0] ?: 0
        if (find > 2000 && find * 2 > sum) return "慢在网站找播放地址，和网速没关系"
        when (s.kind) {
            "live" -> return "直播只能一段一段来，多线帮不上"
            "file" -> return "这是整段视频，多线暂时管不到"
            "native", "mse", "range" -> return "这个网站的播放方式，多线管不到"
        }
        if (s.no.isNotEmpty()) return "这个网站不让接手，按原样播放"
        if (!s.on) return if (s.one > 0 && s.br > 0 && s.one < s.br * 3 / 2) "单条线不够快，多线加速关着" else "多线加速关着"
        if (s.many > 0 && s.one > 0) return when {
            s.many * 10 > s.one * 13 -> "网站给单条线限速，多线已经跑起来"
            s.br > 0 && s.many < s.br -> "总共只有这么快，不够放这个清晰度"
            else -> "总共只有这么快，多开线不会更快"
        }
        return if (s.stalls == 0) "播得顺，单条线就够用" else "正在量网速"
    }
}
