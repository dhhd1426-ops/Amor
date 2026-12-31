package com.fuguang.lueying

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/**
 * 天气、闹钟、计时、步骤四种卡 2026-12-31 砍掉了（用户：「要不全砍掉」）。以前聊天里出过的，引用还存在消息里（wx: / ring: / alarm: / cook:），
 * 这里读成一行普通的字，记录不丢（OldCardsTest 守着）。新的回复不再产生这些引用。
 */
object OldCards {
    /** [line] 平时看到的那一行；[more] 步骤和用料，点一下那行才展开，别的是空的。 */
    data class Note(val line: String, val more: String = "")

    private const val COOK = "cook:"
    private val KINDS = listOf("wx:", RingData.PREFIX, "alarm:", COOK)
    fun isRef(l: String) = KINDS.any { l.startsWith(it) }

    fun read(l: String, z: ZoneId = ZoneId.systemDefault()): Note? = runCatching {
        when {
            l.startsWith("wx:") -> Note(weather(JSONObject(l.substring(3)), z))
            l.startsWith(RingData.PREFIX) -> RingData.parse(l)?.let { Note(ring(it, z)) }
            l.startsWith("alarm:") -> Note(clock(JSONObject(l.substring(6))))
            l.startsWith(COOK) -> steps(JSONObject(l.substring(COOK.length)))
            else -> null
        }
    }.getOrNull()

    private fun day(d: LocalDate) = "${d.monthValue}月${d.dayOfMonth}日"
    private fun date(ms: Long, z: ZoneId): LocalDate? = if (ms <= 0) null else Instant.ofEpochMilli(ms).atZone(z).toLocalDate()
    private fun join(vararg s: String?) = s.filter { !it.isNullOrBlank() }.joinToString(" ")

    private fun weather(o: JSONObject, z: ZoneId): String {
        val d = o.optInt("d"); val w = o.optJSONArray("w")?.optJSONArray(d)
        return join(o.optString("g"), "天气", "·", date(o.optLong("at"), z)?.plusDays(d.toLong())?.let(::day), "${o.getInt("h")} 点") +
            "，${Wx.word(o.getJSONArray("c").getInt(0))}，${o.getJSONArray("t").getInt(0)}°，体感 ${o.optInt("f")}°" + (if (w == null) "" else "，全天 ${w.getInt(1)}° 到 ${w.getInt(2)}°")
    }

    private fun ring(r: Ring, z: ZoneId): String {
        if (r.timer) { val t = RingData.length(r.total / 1000); return (if (r.endAt > 0 || r.done) "倒计时 " else "停掉了倒计时 ") + t + (if (r.label.isBlank() || r.label == t) "" else " · ${r.label}") }
        val whenAt = if (r.days.isNotEmpty()) RingData.whenWord(r, r.made, z) else runCatching { day(LocalDate.parse(r.date)) }.getOrDefault("")
        return (if (r.on) "闹钟 · " else "关掉了闹钟 · ") + join(whenAt, RingData.hm(r.h, r.m), r.label)
    }

    /** 第 640 版以前定进系统时钟的。 */
    private fun clock(o: JSONObject) = (if (o.optBoolean("off")) "关掉了闹钟 · " else "闹钟 · ") + join(o.optString("w"), o.optString("t"), o.optString("l").takeIf { it != o.optString("w") })

    private fun rows(o: JSONObject, k: String) = (o.optJSONArray(k) ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
    private fun steps(o: JSONObject): Note? {
        val s = rows(o, "s"); if (s.isEmpty()) return null
        val items = rows(o, "i").joinToString("、") { q -> join(q.optString("n"), if (q.has("a")) BigDecimal(q.getDouble("a")).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() else null, q.optString("u")) }
        val unit = o.optString("u"); val head = o.optString("tb").ifEmpty { "用料" } + (if (unit.isEmpty()) "" else "（${o.optInt("c", 1)} $unit）")
        val list = s.mapIndexed { i, q -> "${i + 1}. ${q.optString("n")}" + (q.optLong("s").let { if (it > 0) "（${RingData.length(it)}）" else "" }) + q.optString("d").let { if (it.isEmpty()) "" else "：$it" } }
        return Note("步骤 · ${o.optString("n")}", (listOfNotNull(if (items.isEmpty()) null else "$head：$items") + list).joinToString("\n"))
    }

    /** 最近一张步骤卡写了什么，带给她：在旧聊天里接着问「面粉多少」才答得上。 */
    fun note(refs: List<String>): String = refs.lastOrNull { it.startsWith(COOK) }?.let { read(it) }?.let { "\n你之前给过他「${it.line.substringAfter("· ")}」的步骤，他问到就照这个答：\n${it.more}" }.orEmpty()
}

@Composable
internal fun OldCard(l: String) {
    val n = remember(l) { OldCards.read(l) } ?: return
    if (n.more.isEmpty()) { Txt(n.line, Page.muted, 13.sp, lineHeight = 20.sp); return }
    var open by remember(l) { mutableStateOf(false) }
    Column(Modifier.animateContentSize(tween(280, easing = Curves.standard))) {
        Pressable({ open = !open }, Modifier.padding(vertical = 6.dp), label = n.line) { on -> Txt(n.line + (if (open) "" else " ›"), if (on) Page.ink else Page.muted, 13.sp, lineHeight = 20.sp) }
        if (open) Txt(n.more, Page.muted, 13.sp, Modifier.padding(bottom = 4.dp), lineHeight = 22.sp)
    }
}
