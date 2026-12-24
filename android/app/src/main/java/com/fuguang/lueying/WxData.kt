package com.fuguang.lueying

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * 天气卡（原型 Fxh4nomD7moWF7LKpZmRMC）：她查天气时，回复下面跟一张会动的风景卡，点开是悬浮详情。
 * 这个文件是纯逻辑（WxDataTest 守着）：一张卡里存什么、用哪个场景、天色怎么跟着钟点走、出门建议怎么推出来。
 * 画面在 WxGl.kt，渲染线程在 WxStage.kt，界面在 WxCard.kt。
 */

/** 一个场景。pl 底片：L 湖景十二幅 / A 雪山小屋 / B 草原 / S 向日葵 / R 芒草 / I 雾凇 / M 红叶湖 / 空 = 只有天。 */
internal class WxScene(
    val n: String, val pl: Char = ' ', val lay: Array<FloatArray>? = null, val cir: Float = 0f, val floc: Float = 0f,
    val flat: Boolean = false, val skB: Boolean = false, val vw: String = "", val aur: Boolean = false, val land: Boolean = false,
    /** 横着拖一格是几个钟头（湖景两个钟头，正好走完一天十二幅）。 */ val st: Int = 1, val glint: Boolean = false,
) { val photo get() = pl == 'S' || pl == 'R' || pl == 'I' || pl == 'M' }

/** 一张天气卡：十二格预报（隔 st 小时一格）和七天。整张存进消息里，以后翻回来还是当时那一张。 */
internal class WxInfo(
    val scene: Int, val city: String,
    /** 第一格是几点、离今天几天（0 = 今天）、是不是「现在」。 */ val h: Int, val day: Int, val now: Boolean, val feel: Int,
    val t: IntArray, val p: IntArray, val c: IntArray,
    /** 七天：[天气, 最低, 最高]；wd = 第一天是周几（0 = 周日）。 */ val w: List<IntArray>, val wd: Int,
    val rise: Float, val set: Float, val at: Long,
) {
    val s get() = Wx.SCENES[scene.coerceIn(0, Wx.SCENES.lastIndex)]
    fun hrs(i: Int) = (h + i * s.st) % 24
    fun ref() = Wx.PREFIX + JSONObject().put("s", s.n).put("g", city).put("h", h).put("d", day).put("n", now).put("f", feel)
        .put("t", JSONArray(t.toList())).put("p", JSONArray(p.toList())).put("c", JSONArray(c.toList()))
        .put("w", JSONArray(w.map { JSONArray(it.toList()) })).put("wd", wd).put("r", rise.toDouble()).put("e", set.toDouble()).put("at", at)
}

/** 某一刻的天：颜色 0..255。 */
internal class WxLook {
    val a = FloatArray(3); val m = FloatArray(3); val b = FloatArray(3); val li = FloatArray(3); val sh = FloatArray(3)
    var l = 0f; var du = 0f; var cl = 0f; var dk = 0f; var r = 0f; var rb = 0f; var sn = 0f; var f = 0f; var ci = 0f; var fc = 0f; var th = 0f
}

internal object Wx {
    const val PREFIX = "wx:"
    fun isRef(l: String) = l.startsWith(PREFIX)

    private fun lay(vararg v: Float) = Array(3) { floatArrayOf(v[it * 3], v[it * 3 + 1], v[it * 3 + 2]) }
    private val LAKE get() = lay(1f, .50f, .86f, 1f, .56f, .54f, 1f, .585f, .32f)
    private val GRAY get() = lay(.42f, .46f, .80f, .50f, .50f, .52f, 0f, .5f, .3f)
    /** 顺序不要动：预览页、单测按序号认；存进消息里的是名字。 */
    val SCENES = listOf(
        WxScene("晴天", 'L', LAKE, st = 2), WxScene("清晨", 'L', LAKE, st = 2),
        WxScene("晚霞", 'A', floc = .8f, cir = .7f), WxScene("卷云", 'B', cir = 1f), WxScene("絮云", 'B', floc = 1f),
        WxScene("多云", 'A', lay(1f, .40f, .74f, 1f, .43f, .46f, 1f, .46f, .25f)),
        WxScene("积云", lay = lay(1f, -.05f, 1.06f, 1f, -.02f, .62f, 1f, -.02f, .32f)),
        WxScene("阴天", 'B', GRAY, flat = true, skB = true), WxScene("小雨", 'B', GRAY, flat = true, skB = true),
        WxScene("大雨", 'B', GRAY, flat = true, skB = true), WxScene("雷雨", 'B', GRAY, flat = true, skB = true),
        WxScene("雨后", 'A', lay(0f, .4f, .7f, .95f, .43f, .44f, 1f, .46f, .25f)), WxScene("下雪", 'A', flat = true),
        WxScene("湖畔", 'A', cir = .5f, vw = "lake"), WxScene("云海", 'A', vw = "mist"),
        WxScene("海边", lay = lay(1f, .30f, .72f, 1f, .315f, .42f, 1f, .325f, .22f), vw = "sea"), WxScene("城市夜雨", vw = "city"),
        WxScene("极光", 'A', vw = "lake", aur = true), WxScene("向日葵", 'S'), WxScene("芒草", 'R'), WxScene("雾凇", 'I', glint = true),
        WxScene("红叶湖", 'M'), WxScene("大雾", land = true), WxScene("夜晚", 'A', cir = .45f, floc = .62f),
    )
    fun indexOf(n: String) = SCENES.indexOfFirst { it.n == n }

    fun parse(ref: String): WxInfo? = runCatching {
        val o = JSONObject(ref.removePrefix(PREFIX))
        fun ints(k: String) = o.getJSONArray(k).let { a -> IntArray(a.length()) { a.getInt(it) } }
        val w = o.getJSONArray("w")
        val x = WxInfo(
            indexOf(o.getString("s")).coerceAtLeast(0), o.optString("g"), o.getInt("h"), o.optInt("d"), o.optBoolean("n", true), o.optInt("f"),
            ints("t"), ints("p"), ints("c"), List(w.length()) { i -> w.getJSONArray(i).let { a -> IntArray(3) { a.getInt(it) } } }, o.optInt("wd"),
            o.optDouble("r", 6.2).toFloat(), o.optDouble("e", 17.3).toFloat(), o.optLong("at"),
        )
        x.takeIf { it.t.size == 12 && it.p.size == 12 && it.c.size == 12 }
    }.getOrNull()

    /* ---------- 天气代码 ---------- */

    /** Open-Meteo 的 WMO 代码收成画得出来的十二种。 */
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

    /* ---------- 选场景：天气决定能用哪些，在能用的里面挑最久没出现的 ---------- */

    /** 照片本身就是傍晚拍的，别的钟点天色对不上，只在下午到日落用。 */
    private val SUNSET = listOf("晚霞", "向日葵", "芒草")
    /** h：第一格几点（已按日出日落折算，见 [sun]）。 */
    fun pool(c: IntArray, t0: Int, h: Float): List<String> {
        val night = h < 5.4f || h >= 18.2f; val dusk = h in 14f..18.2f && c[0] < 3; val dawn = h in 4f..9f
        val clearing = (1..4).any { wet(c[it - 1]) && c[it] < 3 } && !night
        return buildList {
            when (kind(c[0])) {
                "sun" -> {
                    if (night) addAll(listOf("夜晚", "极光", "晴天", "清晨", "海边", "湖畔", "向日葵", "红叶湖"))
                    else {
                        if (dawn) addAll(listOf("清晨", "云海")); if (dusk) addAll(SUNSET)
                        addAll(listOf("晴天", "卷云", "湖畔", "海边", "絮云", "红叶湖")); if (!dawn) addAll(listOf("云海", "清晨"))
                    }
                    if (t0 <= -3) add(0, "雾凇")
                }
                "part" -> if (night) addAll(listOf("夜晚", "多云", "海边", "絮云", "向日葵")) else { if (dusk) addAll(SUNSET); addAll(listOf("絮云", "多云", "积云", "海边", "卷云", "湖畔")) }
                "cloud" -> addAll(listOf("阴天", "多云", "海边", "湖畔"))
                "fog" -> addAll(listOf("大雾", "红叶湖", "云海"))
                "snow" -> { add("下雪"); add("雾凇"); add("湖畔") }
                else -> {
                    if (clearing) add("雨后")
                    if (c[0] > 90) add("雷雨") else if (c[0] >= 63) add("大雨") else add("小雨")
                    if (night) add("城市夜雨")
                    addAll(listOf("湖畔", "海边")); if (!clearing) add("雨后")
                    if (c[0] <= 90) add(if (c[0] >= 63) "小雨" else "大雨")
                }
            }
        }.distinct()
    }

    /** used：最近出现过的场景名，最近的在前。没出现过的先来，都出现过就挑隔得最久的。 */
    fun pick(pool: List<String>, used: List<String>): String =
        pool.maxByOrNull { n -> used.indexOf(n).let { if (it < 0) 10_000 else it } } ?: "晴天"

    /* ---------- 天色 ---------- */

    private fun rgb(x: String) = FloatArray(3) { x.substring(it * 2, it * 2 + 2).toInt(16).toFloat() }
    fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k
    fun mix(a: FloatArray, b: FloatArray, k: Float) = FloatArray(a.size) { a[it] + (b[it] - a[it]) * k }
    fun sm(a: Float, b: Float, v: Float): Float { val x = ((v - a) / (b - a)).coerceIn(0f, 1f); return x * x * (3 - 2 * x) }

    private class Key(val h: Float, vararg c: String) { val v = c.map { rgb(it) } }
    /** 天色跟着钟点走：天顶、中间、天边、云的亮面、云的暗面。日出在 6.2 点、日落在 17.3 点，真实的钟点先折算过来。 */
    private val KF = listOf(
        Key(0f, "040a1c", "0a1b38", "23466b", "8ea6cc", "0b1730"), Key(5f, "0a1130", "232c60", "4a4278", "6a6a9c", "1a2146"),
        Key(5.8f, "1a2759", "665a98", "d98c94", "c98fa8", "3a3a6c"), Key(6.5f, "2f4f98", "a88cba", "ffb48c", "ffb79c", "6a5a90"),
        Key(7.4f, "2c68b6", "7daedb", "f6dcb8", "ffe7c8", "8590b8"), Key(9f, "1b5fb6", "4a94dc", "a6d2f0", "fffaf0", "8fa8c8"),
        Key(12f, "1256b0", "3a8cdc", "8ec7f0", "ffffff", "92acce"), Key(15f, "1a5db3", "4b95d8", "b2d6ec", "fff8ea", "8ea4c2"),
        Key(16.2f, "28599f", "94aed8", "ffcf8c", "ffe0ac", "8a84a4"), Key(16.9f, "293c84", "b26c94", "ffa257", "ffac6c", "7a5080"),
        Key(17.4f, "212962", "8d467f", "f2694c", "ff7f62", "4f3568"), Key(18f, "141c4a", "463f80", "b65a7c", "a9688f", "2c2856"),
        Key(18.7f, "081230", "172b5c", "46548a", "7484b4", "141f42"), Key(20f, "040a1c", "0a1b38", "23466b", "8ea6cc", "0b1730"),
        Key(24.01f, "040a1c", "0a1b38", "23466b", "8ea6cc", "0b1730"),
    )
    /** 阴雨雪雾压下来的灰：白天上、白天下、夜里上、夜里下。 */
    private val GREY = mapOf(
        "cloud" to listOf("4c5f74", "8294a4", "161c2b", "343e50"), "fog" to listOf("6a7882", "939fa6", "232a35", "464e59"),
        "rain" to listOf("3a4c60", "6b7f94", "141d30", "33445c"), "snow" to listOf("586e8a", "8c9fb6", "1a2440", "42527a"),
    ).mapValues { it.value.map(::rgb) }

    fun tone(h: Float): List<FloatArray> {
        var i = 0; while (i < KF.size - 2 && KF[i + 1].h < h) i++
        val a = KF[i]; val b = KF[i + 1]; val k = ((h - a.h) / (b.h - a.h)).coerceIn(0f, 1f)
        return List(5) { mix(a.v[it], b.v[it], k) }
    }
    fun light(h: Float) = sm(6.2f, 7.8f, h) * (1 - sm(16.4f, 18f, h))

    /** 真实钟点折算成画里的钟点：日出落在 r、日落落在 e，中间按比例。夏天晚上七点还亮着，画里也得亮着。 */
    fun sun(h: Float, x: WxInfo, r: Float = 6.2f, e: Float = 17.3f): Float {
        val a = x.rise; val b = x.set
        if (!(a in 2f..11f && b in 13f..23f)) return h
        return when { h <= a -> h / a * r; h <= b -> r + (h - a) / (b - a) * (e - r); else -> e + (h - b) / (24f - b) * (24f - e) }
    }

    /** 湖景十二幅各自画的是几点。 */
    private val WP = floatArrayOf(0f, 2f, 5.4f, 6.5f, 8f, 10f, 12f, 14f, 15.9f, 17.1f, 19.2f, 21.5f, 24f)
    val PN = listOf("子夜", "凌晨", "黎明", "清晨", "早晨", "上午", "中午", "午后", "下午", "晚霞", "晚上", "深夜")
    /** 湖景走到第几幅（带小数）。 */
    fun lake(x: WxInfo, v: Float) = sun((x.h + v * x.s.st) % 24f, x, 6f, 18f) / 2f
    fun hour(x: WxInfo, v: Float): Float {
        if (x.s.pl != 'L') return sun((x.h + v * x.s.st) % 24f, x)
        val q = lake(x, v).coerceIn(0f, 11.999f); val i = floor(q).toInt()
        return lerp(WP[i], WP[i + 1], q - i)
    }

    private fun look(x: WxInfo, i: Int, h: Float): WxLook {
        val s = x.s; val c = x.c[i]; val k = kind(c); val l = light(h); val q = GREY[k]; val col = tone(h); val o = WxLook()
        var a = col[0]; var m = col[1]; var b = col[2]
        if (q != null) {
            val g = when (k) { "cloud", "snow" -> .82f; "fog" -> .86f; else -> .9f }
            val ga = mix(q[2], q[0], l); val gb = mix(q[3], q[1], l)
            a = mix(a, ga, g); m = mix(m, mix(ga, gb, .5f), g); b = mix(b, gb, g)
        }
        a.copyInto(o.a); m.copyInto(o.m); b.copyInto(o.b); col[3].copyInto(o.li); col[4].copyInto(o.sh)
        val after = i > 0 && wet(x.c[i - 1]) && c < 3
        o.l = l; o.du = max(0f, max(1 - abs(h - 17.2f) / 1.3f, 1 - abs(h - 6.5f) / 1.2f))
        o.cl = when (k) {
            "sun" -> if (s.photo) 0f else if (s.cir > 0 || s.floc > 0) .02f else if (c != 0) .14f else 0f
            "part" -> if (s.lay != null || s.photo) 0f else if (s.floc > 0) .06f else .5f
            "cloud", "rain" -> .9f; "snow" -> .86f; else -> 0f
        }
        o.dk = when (k) { "cloud", "fog" -> .45f; "rain" -> if (c > 64) 1f else .75f; "snow" -> .5f; else -> 0f }
        o.r = if (k == "rain") (if (c > 90) 1.2f else if (c == 61) .35f else if (c == 63) .7f else 1.1f) else if (after) .13f else 0f
        o.rb = if (after && l > .5f) 1f else 0f
        // 雾凇：不下雪的白天，枝头的霜被太阳照得往下掉
        o.sn = if (k == "snow") (c - 69) / 6f else if (s.glint) .34f * sm(6f, 7f, h) * (1 - sm(10.5f, 13.5f, h)) else 0f
        o.f = if (k == "fog") 1f else 0f; o.ci = if (q != null) 0f else s.cir; o.fc = if (q != null) 0f else s.floc; o.th = if (c > 90) 1f else 0f
        return o
    }

    fun blend(x: WxInfo, v0: Float): WxLook {
        val v = v0.coerceIn(0f, 11f); val i = min(10, floor(v).toInt()); val h = hour(x, v); val k = v - i
        val a = look(x, i, h); val b = look(x, i + 1, h); val o = WxLook()
        fun c(p: FloatArray, q: FloatArray, d: FloatArray) { for (n in 0..2) d[n] = lerp(p[n], q[n], k) }
        c(a.a, b.a, o.a); c(a.m, b.m, o.m); c(a.b, b.b, o.b); c(a.li, b.li, o.li); c(a.sh, b.sh, o.sh)
        o.l = lerp(a.l, b.l, k); o.du = lerp(a.du, b.du, k); o.cl = lerp(a.cl, b.cl, k); o.dk = lerp(a.dk, b.dk, k); o.r = lerp(a.r, b.r, k); o.rb = lerp(a.rb, b.rb, k)
        o.sn = lerp(a.sn, b.sn, k); o.f = lerp(a.f, b.f, k); o.ci = lerp(a.ci, b.ci, k); o.fc = lerp(a.fc, b.fc, k); o.th = lerp(a.th, b.th, k)
        return o
    }

    /* ---------- 卡上的字 ---------- */

    fun temp(x: WxInfo, v: Float): Int { val i = min(10, floor(v).toInt()); return lerp(x.t[i].toFloat(), x.t[i + 1].toFloat(), v - i).roundToInt() }

    /** 「现在」「明早 8点」「晚霞 18点」。 */
    fun whenWord(x: WxInfo, i: Int): String {
        if (i == 0 && x.now) return "现在"
        val h = x.hrs(i); val d = x.day + (x.h + i * x.s.st) / 24
        val pre = when {
            x.s.pl == 'L' && x.day == 0 -> PN[(lake(x, i.toFloat()).roundToInt()) % 12] + " "
            d <= 0 -> ""
            d == 1 -> if (h in 5..10) "明早 " else if (h in 18..23) "明晚 " else "明天 "
            d == 2 -> "后天 "
            else -> "周" + "日一二三四五六"[(x.wd + d) % 7] + " "
        }
        return "$pre${h}点"
    }
    fun mainWord(x: WxInfo, i: Int): String {
        val h = sun(x.hrs(i).toFloat(), x)
        return when {
            x.c[i] < 3 && h in 16.6f..17.8f -> "晚霞"
            x.c[i] < 3 && h in 5.7f..6.7f -> "朝霞"
            i > 0 && wet(x.c[i - 1]) && x.c[i] < 3 && light(h) > .5f -> "雨过天晴"
            else -> word(x.c[i])
        }
    }
    fun subWord(x: WxInfo, i: Int) = if (i == 0) "体感 ${x.feel}°" else if (x.p[i] >= 20) (if (kind(x.c[i]) == "snow") "降雪 " else "降雨 ") + x.p[i] + "%" else ""

    fun tip(x: WxInfo, i: Int): String {
        val c = x.c[i]; val t = x.t[i]; val real = x.hrs(i); val h = sun(real.toFloat(), x); val n = real < 6 || real > 21
        if (c < 3 && h in 16.6f..17.8f) return "快出门，晚霞正烧着"
        if (c < 3 && h in 5.7f..6.7f) return if (t < 12) "朝霞就这一会儿，裹厚点看" else "朝霞就这一会儿，快看"
        if (i > 0 && wet(x.c[i - 1]) && c < 3 && h > 7 && h < 17) return "去找彩虹，地上还滑"
        if (c > 90) return "待在屋里，离窗远一点"
        if (c == 65) return "雨太大，晚点再出门"
        if (wet(c)) return if (c == 63) "带大伞，穿防水的鞋" else "带伞，路滑走慢点"
        if (c == 75) return "雪太大，别开车"
        if (c > 70) return "戴好手套，踩稳再走"
        if (c == 45) return "开车慢一点，戴口罩"
        if (x.p[i] >= 40) return "快下了，带上伞"
        if (n) return if (t < 5) "外面冷，早点睡" else "夜深了，早点回"
        if (t <= 0) return "裹严实再出门"
        if (t < 8) return "穿厚外套出门"
        if (t >= 33) return "太晒了，躲着太阳走"
        return if (c == 3) (if (t < 20) "能出门，加件外套" else "能出门，不晒") else if (t < 12) "适合出门，带件外套" else "正好出去走走"
    }

    /** 最适合出门的一段：[从第几格, 到第几格]。 */
    fun best(x: WxInfo): IntArray? {
        var b = intArrayOf(0, -1); var a = -1
        for (i in 0..12) {
            val ok = i < 12 && x.p[i] < 30 && x.c[i] < 40 && x.hrs(i) in 7..21 && x.t[i] < 35
            if (ok) { if (a < 0) a = i; if (i - a > b[1] - b[0]) b = intArrayOf(a, i) } else a = -1
        }
        return b.takeIf { it[1] - it[0] >= 1 }
    }
    fun bestWord(x: WxInfo): String {
        val b = best(x) ?: return if (x.c.take(6).any { wet(it) || it in 71..79 }) "这半天尽量待在家里" else "太晚了，明天再出门吧"
        return (if (b[0] == 0 && x.now) "现在" else "${x.hrs(b[0])}点") + "到${x.hrs(b[1])}点，出门最合适"
    }

    fun bag(x: WxInfo): List<String> {
        val w = 6 / x.s.st; val lo = x.t.take(w).min(); val hi = x.t.take(w).max(); val c = x.c.take(w)
        return buildList {
            add(if (lo <= -3) "羽绒服" else if (lo <= 6) "厚外套" else if (lo <= 16) "外套" else "薄衬衫")
            if (c.any(::wet) || x.p.take(w).any { it >= 50 } && lo > 0) add("雨伞")
            if (c.any { it == 65 || it == 63 || it > 90 }) add("防水鞋")
            if (c.any { it in 71..79 }) { add("手套"); add("防滑鞋") }
            if (c.any { it == 45 }) add("口罩")
            if (lo <= 5) add("围巾")
            if (hi >= 0 && c.withIndex().any { (i, v) -> v < 3 && x.hrs(i) in 9..15 }) add("墨镜")
            if (x.s.cir > 0 || x.s.floc > 0) add("相机")
            add("水杯"); add("充电宝")
        }.take(4)
    }

    /* ---------- 把 Open-Meteo 的回答变成一张卡 ---------- */

    /**
     * o：接口整个回答（hourly 从现在这个钟头起至少 60 小时，daily 七天）。from：从第几个钟头看起（0 = 现在；明早八点 = 离现在几小时）。
     * used：最近用过的场景，最近的在前。
     */
    fun build(o: JSONObject, city: String, from: Int, used: List<String>, at: Long, force: String? = null): WxInfo {
        val hr = o.getJSONObject("hourly"); val dy = o.getJSONObject("daily"); val cur = o.optJSONObject("current")
        val time = hr.getJSONArray("time"); val n = time.length()
        val off = from.coerceIn(0, max(0, n - 13))
        fun hourOf(s: String) = s.substring(11, 13).toInt()
        fun num(a: JSONArray?, i: Int, d: Double = 0.0) = a?.optDouble(i.coerceIn(0, n - 1), d)?.let { if (it.isNaN()) d else it } ?: d
        val t = hr.getJSONArray("temperature_2m"); val p = hr.optJSONArray("precipitation_probability"); val c = hr.getJSONArray("weather_code"); val f = hr.optJSONArray("apparent_temperature")
        val h = hourOf(time.getString(off))
        val days = dy.getJSONArray("time"); val date = time.getString(off).substring(0, 10)
        val day = (0 until days.length()).firstOrNull { days.getString(it) == date } ?: 0
        fun clock(k: String, d: Float) = dy.optJSONArray(k)?.optString(day)?.takeIf { it.length >= 16 && it.startsWith(date) }?.let { it.substring(11, 13).toInt() + it.substring(14, 16).toInt() / 60f } ?: d
        val rise = clock("sunrise", 6.2f); val set = clock("sunset", 17.3f)
        val now = off == 0 && from == 0
        fun make(sc: Int): WxInfo {
            val st = SCENES[sc].st
            val tt = IntArray(12) { num(t, off + it * st).roundToInt() }; val cc = IntArray(12) { norm(num(c, off + it * st, 3.0).toInt()) }
            val pp = IntArray(12) { num(p, off + it * st).roundToInt() }
            var feel = num(f, off, tt[0].toDouble())
            if (now && cur != null) {
                tt[0] = cur.optDouble("temperature_2m", tt[0].toDouble()).roundToInt(); cc[0] = norm(cur.optInt("weather_code", cc[0])); feel = cur.optDouble("apparent_temperature", feel)
            }
            val lo = dy.getJSONArray("temperature_2m_min"); val hi = dy.getJSONArray("temperature_2m_max"); val wc = dy.getJSONArray("weather_code")
            val w = List(min(7, days.length())) { intArrayOf(norm(wc.optInt(it, 3)), lo.optDouble(it, 0.0).let { v -> if (v.isNaN()) 0 else v.roundToInt() }, hi.optDouble(it, 0.0).let { v -> if (v.isNaN()) 0 else v.roundToInt() }) }
            return WxInfo(sc, city, h, day, now, feel.roundToInt(), tt, pp, cc, w, weekday(days.getString(0)), rise, set, at)
        }
        val base = make(indexOf("多云"))
        val name = force ?: pick(pool(base.c, base.t[0], sun(h.toFloat(), base)), used)
        return make(indexOf(name).coerceAtLeast(0))
    }

    /** 0 = 周日。蔡勒公式，免得在单测里碰时区。 */
    fun weekday(d: String): Int {
        var y = d.substring(0, 4).toInt(); val m = d.substring(5, 7).toInt(); val q = d.substring(8, 10).toInt()
        val a = intArrayOf(0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4); if (m < 3) y--
        return (y + y / 4 - y / 100 + y / 400 + a[m - 1] + q) % 7
    }

    /** 模型写的「2026-12-25T08:00」离第一格几个钟头；写错或不在范围里就是 0（现在）。 */
    fun offset(o: JSONObject, at: String): Int {
        if (at.length < 13) return 0
        val key = at.take(10) + "T" + at.substring(11, 13)
        val time = o.optJSONObject("hourly")?.optJSONArray("time") ?: return 0
        return (0 until time.length()).firstOrNull { time.optString(it).startsWith(key) } ?: 0
    }
}
