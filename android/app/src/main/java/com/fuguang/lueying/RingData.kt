package com.fuguang.lueying

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.max
import org.json.JSONArray
import org.json.JSONObject

/*
 * 闹钟和倒计时（原型 7qvkRGVDxHQo2CcweyCreE）。这个文件是纯逻辑（RingDataTest 守着）：一件到点要响的事存什么、下次什么时候响、怎么说。
 * 定闹钟、响铃在 Rings.kt，锁屏上那一页在 RingPage.kt。聊天里没有卡（2026-12-31 砍了），旧消息里的引用由 OldCards.kt 读成字。
 */

/** 一件到点要响的事。倒计时：正在走 = [endAt] 有值，停着 = 看 [left]。闹钟：只响一次的一定写明 [date]，过了就自己关上，不会第二天又响。 */
data class Ring(
    val id: String, val timer: Boolean, val label: String,
    /** 倒计时到点时屏幕上的大字；空的就写「到点了」。 */ val short: String = "",
    /** 到点要说的一句。 */ val say: String = "",
    val h: Int = 7, val m: Int = 0, val days: List<Int> = emptyList(), val date: String = "", val on: Boolean = true,
    /** 0 铃声，1 她的声音，2 只震动。 */ val mode: Int = 1,
    val total: Long = 0, val left: Long = 0, val endAt: Long = 0, val done: Boolean = false,
    /** 「再睡一会儿」定的那一次。 */ val again: Long = 0, val who: String = "", val made: Long = 0,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("t", timer).put("l", label).put("s", short).put("y", say).put("h", h).put("m", m).put("d", JSONArray(days)).put("dt", date)
        .put("on", on).put("mo", mode).put("tt", total).put("lf", left).put("e", endAt).put("dn", done).put("ag", again).put("w", who).put("at", made)
}

object RingData {
    const val PREFIX = "ring:"
    /** 旧消息里闹钟卡、计时卡的引用。 */
    fun parse(l: String): Ring? = if (!l.startsWith(PREFIX)) null else runCatching { read(JSONObject(l.removePrefix(PREFIX))) }.getOrNull()

    fun read(o: JSONObject): Ring {
        val d = o.optJSONArray("d")
        return Ring(
            o.getString("id"), o.optBoolean("t"), o.optString("l"), o.optString("s"), o.optString("y"), o.optInt("h", 7).coerceIn(0, 23), o.optInt("m").coerceIn(0, 59),
            if (d == null) emptyList() else (0 until d.length()).map { d.optInt(it) }.filter { it in 1..7 }, o.optString("dt"), o.optBoolean("on", true), o.optInt("mo", 1).coerceIn(0, 2),
            o.optLong("tt"), o.optLong("lf"), o.optLong("e"), o.optBoolean("dn"), o.optLong("ag"), o.optString("w"), o.optLong("at"),
        )
    }

    private fun ms(t: LocalDateTime, z: ZoneId) = t.atZone(z).toInstant().toEpochMilli()
    private fun at(v: Long, z: ZoneId) = LocalDateTime.ofInstant(Instant.ofEpochMilli(v), z)

    /** 只响一次的闹钟落在哪天：写明了、那一刻还没过就用它，否则最近的那一次。 */
    fun nearest(h: Int, m: Int, want: LocalDate?, now: Long, z: ZoneId = ZoneId.systemDefault()): LocalDate {
        val t = LocalTime.of(h, m); val n = at(now, z)
        if (want != null && ms(want.atTime(t), z) > now) return want
        return if (ms(n.toLocalDate().atTime(t), z) > now) n.toLocalDate() else n.toLocalDate().plusDays(1)
    }

    /** 下一次什么时候响；0 = 不会响了。 */
    fun next(r: Ring, now: Long, z: ZoneId = ZoneId.systemDefault()): Long {
        if (r.timer) return if (r.done) 0L else r.endAt
        if (r.again > now) return r.again
        if (!r.on) return 0L
        val t = LocalTime.of(r.h, r.m)
        if (r.days.isEmpty()) {
            val d = runCatching { LocalDate.parse(r.date) }.getOrNull() ?: return 0L
            return ms(d.atTime(t), z).let { if (it > now) it else 0L }
        }
        var d = at(now, z).toLocalDate()
        repeat(8) { if (d.dayOfWeek.value in r.days) { val v = ms(d.atTime(t), z); if (v > now) return v }; d = d.plusDays(1) }
        return 0L
    }

    /** 改了钟点、星期或重新打开以后：只响一次的重新落到一天上。 */
    fun settle(r: Ring, now: Long, z: ZoneId = ZoneId.systemDefault()): Ring =
        if (r.timer) r else if (r.days.isNotEmpty()) r.copy(date = "", again = 0)
        else r.copy(date = nearest(r.h, r.m, runCatching { LocalDate.parse(r.date) }.getOrNull(), now, z).toString(), again = 0)

    /** 倒计时还剩多少毫秒。 */
    fun left(r: Ring, now: Long): Long = if (r.done) 0L else if (r.endAt > 0) (r.endAt - now).coerceIn(0L, max(r.total, 1L)) else r.left

    /* ---------- 字 ---------- */

    fun hm(h: Int, m: Int) = "$h:%02d".format(m)
    fun part(h: Int) = when { h < 5 -> "凌晨"; h < 9 -> "早上"; h < 12 -> "上午"; h < 13 -> "中午"; h < 18 -> "下午"; else -> "晚上" }
    private const val WK = "一二三四五六日"

    /** 「明天早上」「工作日早上」「周一、三上午」「1月3日下午」。 */
    fun whenWord(r: Ring, now: Long, z: ZoneId = ZoneId.systemDefault()): String {
        val p = part(r.h)
        if (r.days.isNotEmpty()) return when (r.days.toSet()) { (1..7).toSet() -> "每天"; (1..5).toSet() -> "工作日"; setOf(6, 7) -> "周末"; else -> "周" + r.days.sorted().joinToString("、") { WK[it - 1].toString() } } + p
        val d = runCatching { LocalDate.parse(r.date) }.getOrNull() ?: return p
        val today = at(now, z).toLocalDate()
        return when (d) { today -> "今天$p"; today.plusDays(1) -> "明天$p"; today.plusDays(2) -> "后天$p"; else -> "${d.monthValue}月${d.dayOfMonth}日$p" }
    }

    /** 「7 小时 50 分」「2 天 3 小时」「不到 1 分」。 */
    fun span(v: Long): String {
        val n = ((v + 59_999) / 60_000).coerceAtLeast(0); if (v < 60_000) return "不到 1 分"
        val d = n / 1440; val h = n / 60
        return when { d > 0 -> "$d 天" + (n % 1440 / 60).let { if (it > 0) " $it 小时" else "" }; h > 0 -> "$h 小时" + (n % 60).let { if (it > 0) " $it 分" else "" }; else -> "$n 分" }
    }
    fun length(sec: Long): String = when { sec < 60 -> "$sec 秒"; sec % 60 == 0L -> span(sec * 1000).replace(" ", ""); else -> "${sec / 60}分${sec % 60}秒" }

    /** 「倒计时 3 分钟」没说要干什么：名字就写时长，不替他编。 */
    fun timerName(label: String, sec: Long) = label.trim().ifEmpty { length(sec) }

    /** 停着的倒计时没有地方能接着走了（以前在卡上），放了很久、不会再响的也不留。 */
    fun stale(r: Ring, now: Long) = next(r, now) == 0L && (r.timer && !r.done || now - r.made > 14 * 86_400_000L)
}

/** 响铃页湖边的天光（和原型同一张表）：十二幅湖景各管哪个钟点，每幅的天、天边、山是什么颜色。 */
internal object Life {
    private val AT = floatArrayOf(0f, 3f, 5.8f, 7f, 8.6f, 10.5f, 12.5f, 14.5f, 16f, 17.3f, 19.2f, 22f, 24f)
    private val STAR = floatArrayOf(1f, .7f, .1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, .45f, .9f)
    private fun c(vararg v: Int) = Array(3) { i -> FloatArray(3) { v[i * 3 + it].toFloat() } }
    private val TINT = arrayOf(
        c(29, 52, 90, 60, 101, 135, 30, 44, 63), c(34, 49, 85, 75, 99, 132, 42, 54, 74), c(187, 146, 164, 238, 210, 180, 89, 57, 59), c(192, 189, 215, 231, 211, 210, 148, 124, 132),
        c(178, 201, 220, 228, 223, 215, 134, 132, 128), c(98, 177, 227, 194, 219, 231, 135, 146, 145), c(60, 157, 232, 172, 214, 235, 148, 159, 152), c(111, 178, 222, 191, 216, 229, 128, 141, 147),
        c(188, 196, 209, 233, 222, 197, 120, 105, 96), c(237, 172, 144, 250, 213, 124, 100, 45, 38), c(44, 67, 129, 106, 130, 179, 51, 68, 95), c(20, 48, 76, 42, 99, 118, 16, 46, 46),
    )
    fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k
    fun mix(a: FloatArray, b: FloatArray, k: Float) = FloatArray(a.size) { a[it] + (b[it] - a[it]) * k }
    fun sm(a: Float, b: Float, v: Float): Float { val x = ((v - a) / (b - a)).coerceIn(0f, 1f); return x * x * (3 - 2 * x) }
    fun mod(a: Float, n: Float) = ((a % n) + n) % n
    /** 这个钟点用哪两幅、第二幅占多少。 */
    fun plates(h0: Float): Triple<Int, Int, Float> {
        val h = mod(h0, 24f).coerceAtMost(23.999f); var i = 0; while (AT[i + 1] <= h) i++
        return Triple(i % 12, (i + 1) % 12, sm(.12f, .88f, (h - AT[i]) / (AT[i + 1] - AT[i])))
    }
    fun star(h: Float): Float { val (a, b, k) = plates(h); return lerp(STAR[a], STAR[b], k) }
    fun night(h0: Float): Float { val h = mod(h0, 24f); return if (h > 12) sm(16.6f, 18.6f, h) else 1 - sm(5.2f, 7f, h) }
    /** n：0 天，1 天边，2 山。0..255。 */
    fun tint(h: Float, n: Int): FloatArray { val (a, b, k) = plates(h); return mix(TINT[a][n], TINT[b][n], k) }
    /** 压得很暗的底色：山的颜色，带一点天光。 */
    fun panel(h: Float): FloatArray {
        val m = tint(h, 2); val s = tint(h, 0); val k = kotlin.math.min(.62f, 46f / ((m[0] + m[1] + m[2]) / 3f)); val e = .05f * kotlin.math.min(1f, 90f / (s[0] + 1f))
        val add = floatArrayOf(4f, 6f, 12f)
        return FloatArray(3) { m[it] * k * .86f + s[it] * e + add[it] }
    }
}
