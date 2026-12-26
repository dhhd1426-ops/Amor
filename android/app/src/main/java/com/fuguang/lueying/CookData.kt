package com.fuguang.lueying

import java.math.BigDecimal
import java.math.RoundingMode
import org.json.JSONArray
import org.json.JSONObject

/*
 * 步骤卡（原型 7qvkRGVDxHQo2CcweyCreE 的「步骤」）。这个文件是纯逻辑（CookDataTest 守着）：她填来的东西怎么收成一张卡、卡上写什么。
 * 做菜、冲咖啡、装家具都是它。做到哪一步、计时在 Cooks.kt，界面在 CookCard.kt，踏脚石和白鹭在 CookFx.kt。
 */

/** 一步。[sec] 0 = 不用等；[big]、[say] 是等完那一下的大字和一句话。 */
data class CookStep(val name: String, val sec: Long, val hint: String, val detail: String, val big: String, val say: String)
/** 一样用料。[amount] 是按卡上原本的份数算的；null = 「适量」这类不跟着份数变的，只写 [unit]。 */
data class CookItem(val name: String, val amount: Double?, val unit: String)
/** 整张卡都存在引用里，翻回来还是当时那张；会变的（做到哪、几份、勾了什么）在 [Cooks]。[unit] 空 = 不分份数（装家具）。 */
data class Cook(
    val id: String, val name: String, val steps: List<CookStep>, val items: List<CookItem>, val tab: String, val unit: String, val count: Int, val end: String, val endLine: String, val who: String = "", val made: Long = 0,
)
/** 做到第几步（等于步数 = 全做完了）、几份、哪几样备好了。 */
data class CookAt(val i: Int = 0, val n: Int = 1, val got: Set<Int> = emptySet(), val t: Long = 0)

object CookData {
    const val PREFIX = "cook:"
    const val MAX_STEPS = 12
    fun isRef(l: String) = l.startsWith(PREFIX)
    fun parse(l: String): Cook? = if (!isRef(l)) null else runCatching { read(JSONObject(l.removePrefix(PREFIX))) }.getOrNull()
    fun ref(c: Cook): String = PREFIX + JSONObject().put("id", c.id).put("n", c.name).put("tb", c.tab).put("u", c.unit).put("c", c.count).put("e", c.end).put("el", c.endLine).put("w", c.who).put("at", c.made)
        .put("s", JSONArray(c.steps.map { JSONObject().put("n", it.name).put("s", it.sec).put("h", it.hint).put("d", it.detail).put("b", it.big).put("y", it.say) }))
        .put("i", JSONArray(c.items.map { q -> JSONObject().put("n", q.name).put("u", q.unit).apply { if (q.amount != null) put("a", q.amount) } }))

    private fun read(o: JSONObject): Cook? {
        val s = rows(o, "s").map { CookStep(it.optString("n"), it.optLong("s"), it.optString("h"), it.optString("d"), it.optString("b"), it.optString("y")) }
        if (s.isEmpty()) return null
        return Cook(o.getString("id"), o.optString("n"), s, rows(o, "i").map { CookItem(it.optString("n"), num(it, "a"), it.optString("u")) }, o.optString("tb"), o.optString("u"), o.optInt("c", 1).coerceAtLeast(1), o.optString("e"), o.optString("el"), o.optString("w"), o.optLong("at"))
    }

    private fun num(o: JSONObject, k: String): Double? = if (!o.has(k) || o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() && !it.isInfinite() && it > 0 }
    /** 有的模型会把数组写成一段字符串。 */
    private fun rows(o: JSONObject, k: String): List<JSONObject> {
        val a = o.optJSONArray(k) ?: runCatching { JSONArray(o.optString(k)) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }
    private fun JSONObject.word(k: String, max: Int) = if (isNull(k)) "" else optString(k).trim().replace('\n', ' ').take(max)

    /** 她填的参数收成一张卡；收不成就说哪儿不对，让她改了再来。 */
    fun build(a: JSONObject, id: String, who: String, now: Long): Pair<Cook?, String> {
        val name = a.word("title", 12); if (name.isEmpty()) return null to "title 要写做的是什么，如「肉松蛋糕」"
        val raw = rows(a, "steps"); if (raw.size < 2) return null to "steps 至少要两步；一步就能说完的直接用话说，不用卡"
        if (raw.size > MAX_STEPS) return null to "steps 有 ${raw.size} 步，太碎了：把能一口气做完的并成一步，最多 $MAX_STEPS 步"
        val steps = raw.mapIndexed { i, o ->
            val n = o.word("name", 8); if (n.isEmpty()) return null to "第 ${i + 1} 步没写 name"
            val sec = o.optLong("seconds", 0); if (sec !in 0..86_400) return null to "第 ${i + 1} 步的 seconds 要在 0 到 86400 之间，不用等的写 0"
            val d = o.word("detail", 160); val h = o.word("hint", 20)
            CookStep(n, sec, h.ifEmpty { d.split('，', '。', '；', ',').first().take(16) }, d.ifEmpty { h }, if (sec == 0L) "" else o.word("done", 6).ifEmpty { "时间到了" }, if (sec == 0L) "" else o.word("say", 60).ifEmpty { "$n 的时间到了。" })
        }
        val items = rows(a, "items").take(30).mapNotNull { o -> val n = o.word("name", 14); if (n.isEmpty()) null else num(o, "amount").let { v -> CookItem(n, v, o.word("unit", 8).ifEmpty { if (v == null) "适量" else "" }) } }
        val unit = a.word("serving_unit", 3)
        return Cook(id, name, steps, items, a.word("items_title", 4).ifEmpty { "用料" }, unit, if (unit.isEmpty()) 1 else a.optInt("servings", 1).coerceIn(1, 12), a.word("end", 6).ifEmpty { "做好了" }, a.word("end_line", 18), who, now) to ""
    }

    /* ---------- 字 ---------- */

    /** 「30 分」「40 秒」「1 小时 30 分」「1 分 30 秒」；不用等的是空的。 */
    fun time(sec: Long): String = when { sec <= 0 -> ""; sec < 60 -> "$sec 秒"; sec % 60 == 0L -> (sec / 60).let { m -> if (m < 60) "$m 分" else "${m / 60} 小时" + (if (m % 60 > 0) " ${m % 60} 分" else "") }; sec < 3600 -> "${sec / 60} 分 ${sec % 60} 秒"; else -> time(sec / 60 * 60) }

    /** 换了份数以后这样要多少：十以上取整，以下留一位，不拖着一串小数。 */
    fun amount(q: CookItem, n: Int, count: Int): String {
        val v = (q.amount ?: return q.unit) * n / count.coerceAtLeast(1)
        val places = if (v >= 10) 0 else if (v >= 1) 1 else 2
        val t = BigDecimal(v).setScale(places, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return if (q.unit.isEmpty()) t else "$t ${q.unit}"
    }

    /** 等到几分之几了：按这一步原本要等多久算，所以「再加 1 分」不会从头来。 */
    fun part(sec: Long, left: Long): Float = if (sec <= 0) 0f else (1f - left / (sec * 1000f)).coerceIn(0f, 1f)

    /** 横着拖的时候看的是哪一步、这一步里的哪儿。 */
    fun split(x: Float, size: Int): Pair<Int, Float> { val i = x.toInt().coerceIn(0, size - 1); return i to (x - i).coerceIn(0f, 1f) }

    /** 她下一轮能看到的：卡上写了什么、他做到哪了。 */
    fun brief(c: Cook, s: CookAt, state: String): String = "聊天里有一张步骤卡「${c.name}」" + (if (s.i >= c.steps.size) "，已经做完了" else "，做到第 ${s.i + 1} 步" + state) + "。步骤：" +
        c.steps.mapIndexed { i, q -> "${i + 1}. ${q.name}" + (if (q.sec > 0) "（${time(q.sec)}）" else "") + " ${q.detail}" }.joinToString(" ") +
        (if (c.items.isEmpty()) "" else " ${c.tab}" + (if (c.unit.isEmpty()) "" else "（${s.n} ${c.unit}）") + "：" + c.items.joinToString("、") { "${it.name} ${amount(it, s.n, c.count)}" })
}
