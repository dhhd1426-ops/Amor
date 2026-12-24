package com.fuguang.lueying

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 天气卡（WxData.kt）：场景不重复、明早那一格、日落跟着季节、存了再读还是那张。 */
class WxDataTest {
    private fun reply(code: Int, h0: Int = 20, rise: String = "06:55", set: String = "17:04"): JSONObject {
        val time = JSONArray(); val t = JSONArray(); val c = JSONArray(); val p = JSONArray()
        for (i in 0 until 60) { val a = h0 + i; time.put("2026-12-%02dT%02d:00".format(24 + a / 24, a % 24)); t.put(5.0 + i % 7); c.put(code); p.put(10) }
        val days = JSONArray(); val lo = JSONArray(); val hi = JSONArray(); val wc = JSONArray(); val sr = JSONArray(); val ss = JSONArray()
        for (i in 0 until 7) { val d = "2026-12-%02d".format(24 + i); days.put(d); lo.put(1.4); hi.put(9.6); wc.put(code); sr.put("${d}T$rise"); ss.put("${d}T$set") }
        return JSONObject().put("hourly", JSONObject().put("time", time).put("temperature_2m", t).put("weather_code", c).put("precipitation_probability", p))
            .put("daily", JSONObject().put("time", days).put("temperature_2m_min", lo).put("temperature_2m_max", hi).put("weather_code", wc).put("sunrise", sr).put("sunset", ss))
            .put("current", JSONObject().put("temperature_2m", 3.6).put("apparent_temperature", 1.2).put("weather_code", code))
    }

    @Test fun `存进消息再读出来是同一张`() {
        val x = Wx.build(reply(2), "杭州", 0, emptyList(), 7L); val y = Wx.parse(x.ref())!!
        assertEquals(x.scene, y.scene); assertEquals("杭州", y.city); assertEquals(4, y.t[0]); assertEquals(1, y.feel); assertEquals(x.t.toList(), y.t.toList())
        assertEquals("现在", Wx.whenWord(y, 0)); assertEquals(7, y.w.size); assertEquals(4, y.wd)
        assertEquals(null, Wx.parse("wx:{坏的"))
    }

    @Test fun `同一种天气轮完一圈才重复`() {
        for (code in listOf(0, 2, 3, 61, 73, 45, 95)) for (h in listOf(6, 12, 16, 21)) {
            val used = ArrayList<String>(); val first = Wx.build(reply(code, h), "", 0, used, 0)
            val size = Wx.pool(first.c, first.t[0], Wx.sun(h.toFloat(), first)).size
            assertTrue("$code $h 只有 $size 张", size >= 3)
            repeat(size) { val n = Wx.build(reply(code, h), "", 0, used, 0).s.n; assertTrue("$code 点 $h 重复了 $n", n !in used); used.add(0, n) }
            assertNotEquals(used.first(), Wx.build(reply(code, h), "", 0, used, 0).s.n)
        }
    }

    @Test fun `每个场景都轮得到`() {
        val seen = HashSet<String>()
        for (code in listOf(0, 2, 3, 45, 61, 65, 73, 95)) for (h in 0..23) for (t in listOf(-10, 15)) seen += Wx.pool(IntArray(12) { code }, t, h.toFloat())
        assertEquals(emptyList<String>(), Wx.SCENES.map { it.n }.filter { it !in seen })
    }

    @Test fun `问明早就从明早看起`() {
        val o = reply(0); val k = Wx.offset(o, "2026-12-25T08:00"); assertEquals(12, k)
        val x = Wx.build(o, "", k, emptyList(), 0); assertEquals("明早 8点", Wx.whenWord(x, 0)); assertEquals(8, x.h); assertEquals(1, x.day)
        assertEquals(0, Wx.offset(o, "明天早上")); assertEquals(0, Wx.offset(o, ""))
    }

    @Test fun `夏天傍晚七点还亮着`() {
        val x = Wx.build(reply(0, 12, "05:02", "19:01"), "", 0, emptyList(), 0, "卷云")
        assertEquals(17.3f, Wx.sun(19f, x), .1f); assertTrue(Wx.light(Wx.sun(17f, x)) > .8f); assertEquals("晚霞", Wx.mainWord(x, 7))
        val w = Wx.build(reply(0, 12), "", 0, emptyList(), 0, "卷云"); assertEquals("晚霞", Wx.mainWord(w, 5))
    }

    @Test fun `哪个代码都有字、有建议`() {
        for (c in listOf(0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 99)) {
            val x = Wx.build(reply(c, 9), "", 0, emptyList(), 0)
            for (i in 0..11) { assertTrue(Wx.tip(x, i).isNotEmpty()); assertTrue(Wx.mainWord(x, i).isNotEmpty()); Wx.blend(x, i.toFloat()) }
            assertEquals(4, Wx.bag(x).size); assertTrue(Wx.bestWord(x).isNotEmpty())
        }
    }
}
