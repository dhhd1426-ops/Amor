package com.fuguang.lueying

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 天气的字（WxData.kt）：问明早从明早看起、早安那句说得对、哪个代码都有字。 */
class WxDataTest {
    private fun reply(code: Int, h0: Int = 20, rainAt: Int = -1): JSONObject {
        val time = JSONArray(); val t = JSONArray(); val c = JSONArray(); val p = JSONArray()
        for (i in 0 until 60) { val a = h0 + i; time.put("2026-12-%02dT%02d:00".format(24 + a / 24, a % 24)); t.put(5.0 + i % 7); c.put(if (i == rainAt) 61 else code); p.put(if (i == rainAt) 80 else 10) }
        val lo = JSONArray(); val hi = JSONArray(); for (i in 0 until 7) { lo.put(1.4); hi.put(9.6) }
        return JSONObject().put("hourly", JSONObject().put("time", time).put("temperature_2m", t).put("weather_code", c).put("precipitation_probability", p))
            .put("daily", JSONObject().put("temperature_2m_min", lo).put("temperature_2m_max", hi))
            .put("current", JSONObject().put("temperature_2m", 3.6).put("apparent_temperature", 1.2).put("weather_code", code))
    }

    @Test fun `问明早就从明早看起`() {
        val o = reply(0); assertEquals(12, Wx.offset(o, "2026-12-25T08:00"))
        assertEquals(0, Wx.offset(o, "明天早上")); assertEquals(0, Wx.offset(o, ""))
    }

    @Test fun `早安那句`() {
        assertEquals("杭州现在晴，4°，体感 1°；今天 1° 到 10°，这半天不下；7 点到 18 点出门最合适。", Wx.brief(reply(0, 7), "杭州"))
        assertEquals("杭州现在多云，4°，体感 1°；今天 1° 到 10°，15 点前后可能下雨；7 点到 14 点出门最合适。", Wx.brief(reply(2, 7, 8), "杭州"))
        assertTrue(Wx.brief(reply(75, 7), "").endsWith("7 点前后可能下雪。"))
    }

    @Test fun `哪个代码都有字`() {
        for (c in listOf(0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 99)) {
            assertTrue(Wx.word(Wx.norm(c)).isNotEmpty()); assertTrue(Wx.brief(reply(c, 9), "").isNotEmpty())
        }
        assertEquals("rain", Wx.kind(95)); assertEquals("snow", Wx.kind(73)); assertEquals("fog", Wx.kind(45))
    }
}
