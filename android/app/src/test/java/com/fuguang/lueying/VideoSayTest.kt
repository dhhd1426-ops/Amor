package com.fuguang.lueying

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoSayTest {
    private val s = VidSnap(kind = "hls", playing = true, now = 9000, nav = 1000, list = 1300, ttfb = 1600, seg1 = 3900, frame = 4000, br = 2_600_000, one = 1_600_000, many = 6_600_000, ahead = 20.0, frames = 500)

    @Test fun startPoint() {
        assertEquals(1000L, VideoSay.start(s, 1000, emptyList()))
        assertEquals(1200L, VideoSay.start(s, 500, listOf(200, 1200, 5000)))   // 拿到地址以后点的不算
        assertEquals(1250L, VideoSay.start(s.copy(t0 = 1250), 500, listOf(1200)))
    }
    @Test fun steps() {
        assertEquals(listOf<Long?>(300, 300, 2300, 100), VideoSay.steps(s, 1000))
        // 已经先备好了才点播放：前几步不花时间
        assertEquals(listOf<Long?>(0, 0, 0, 50), VideoSay.steps(s, 3950))
        // 还在下第一段：算到现在，后面的没走到
        assertEquals(listOf<Long?>(300, 300, 7400, null), VideoSay.steps(s.copy(seg1 = 0, frame = 0), 1000))
        assertEquals(listOf<Long?>(300, 0, 0, 2700), VideoSay.steps(s.copy(ttfb = 0, seg1 = 0), 1000))
    }
    @Test fun words() {
        assertEquals("这一页还没有视频在放", VideoSay.say(null, 0))
        assertEquals("网站给单条线限速，多线已经跑起来", VideoSay.say(s, 1000))
        assertEquals("总共只有这么快，多开线不会更快", VideoSay.say(s.copy(one = 5_600_000, many = 5_700_000), 1000))
        assertEquals("总共只有这么快，不够放这个清晰度", VideoSay.say(s.copy(one = 1_600_000, many = 1_700_000), 1000))
        assertEquals("单条线不够快，多线加速关着", VideoSay.say(s.copy(on = false), 1000))
        assertEquals("网够快，是手机解码跟不上", VideoSay.say(s.copy(drops = 90), 1000))
        assertEquals("慢在网站找播放地址，和网速没关系", VideoSay.say(s.copy(list = 6000, ttfb = 6300, seg1 = 6800, frame = 6900), 1000))
        assertEquals("这是整段视频，多线暂时管不到", VideoSay.say(s.copy(kind = "file"), 1000))
        assertEquals("点播放，开始看", VideoSay.say(s.copy(frame = 0, playing = false), 1000))
    }
}
