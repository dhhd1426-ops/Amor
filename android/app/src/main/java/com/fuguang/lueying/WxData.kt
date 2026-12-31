package com.fuguang.lueying

import org.json.JSONObject
import kotlin.math.roundToInt

/*
 * 天气的字（WxDataTest 守着）：Open-Meteo 的代码怎么收成中文、明早那一格在哪、早安那条要带的一句天气。
 * 沙眼看天气、三星桌面上的天气、她查天气（LocalTools.kt）都用这里。
 */
internal object Wx {
    /** Open-Meteo 的 WMO 代码收成十二种。 */
    fun norm(c: Int) = when (c) {
        0, 1, 2, 3 -> c
        45, 48 -> 45
        51, 53, 55, 56, 61, 66, 80 -> 61
        57, 63, 81 -> 63
        65, 67, 82 -> 65
        71, 77 -> 71
        73, 85 -> 73
        75, 86 -> 75
        in 95..99 -> 95
        else -> 3
    }
    fun word(c: Int) = when (c) { 0, 1 -> "晴"; 2 -> "多云"; 3 -> "阴"; 45 -> "雾"; 61 -> "小雨"; 63 -> "中雨"; 65 -> "大雨"; 71 -> "小雪"; 73 -> "中雪"; 75 -> "大雪"; else -> "雷雨" }
    fun wet(c: Int) = c in 51..69 || c > 90
    /** sun part cloud fog rain snow */
    fun kind(c: Int) = when { c < 2 -> "sun"; c < 3 -> "part"; c < 4 -> "cloud"; c < 50 -> "fog"; c < 70 || c > 90 -> "rain"; else -> "snow" }

    /** 模型写的「2026-12-25T08:00」离第一格几个钟头；写错或不在范围里就是 0（现在）。 */
    fun offset(o: JSONObject, at: String): Int {
        if (at.length < 13) return 0
        val key = at.take(10) + "T" + at.substring(11, 13)
        val time = o.optJSONObject("hourly")?.optJSONArray("time") ?: return 0
        return (0 until time.length()).firstOrNull { time.optString(it).startsWith(key) } ?: 0
    }

    /** 早安那条带给她的一句：现在几度、今天的高低、这半天下不下、几点出门最合适。o 是接口整个回答，hourly 从现在这个钟头起。 */
    fun brief(o: JSONObject, city: String): String {
        val hr = o.getJSONObject("hourly"); val dy = o.getJSONObject("daily"); val cur = o.getJSONObject("current")
        val time = hr.getJSONArray("time"); val p = hr.optJSONArray("precipitation_probability")
        fun code(i: Int) = norm(hr.getJSONArray("weather_code").optInt(i, 3))
        fun hour(i: Int) = time.getString(i).substring(11, 13).toInt()
        fun chance(i: Int) = p?.optDouble(i, 0.0)?.takeIf { !it.isNaN() } ?: 0.0
        fun deg(k: String) = dy.getJSONArray(k).getDouble(0).roundToInt()
        val half = 0 until minOf(12, time.length()); val rain = half.firstOrNull { wet(code(it)) || kind(code(it)) == "snow" || chance(it) >= 50 }
        // 最长的一段好时候：白天、不下、不闷热
        var best = IntRange.EMPTY; var a = -1
        for (i in 0..half.count()) {
            if (i in half && chance(i) < 30 && code(i) < 40 && hour(i) in 7..21 && hr.getJSONArray("temperature_2m").optDouble(i, 0.0) < 35) { if (a < 0) a = i; if (i - a > best.last - best.first) best = a..i } else a = -1
        }
        return "${city}现在${word(norm(cur.optInt("weather_code", 3)))}，${cur.getDouble("temperature_2m").roundToInt()}°，体感 ${cur.getDouble("apparent_temperature").roundToInt()}°；今天 ${deg("temperature_2m_min")}° 到 ${deg("temperature_2m_max")}°，" +
            (rain?.let { "${hour(it)} 点前后可能下" + if (kind(code(it)) == "snow") "雪" else "雨" } ?: "这半天不下") +
            (if (best.last > best.first) "；${hour(best.first)} 点到 ${hour(best.last)} 点出门最合适。" else "。")
    }
}
