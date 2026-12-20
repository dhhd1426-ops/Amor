package com.fuguang.lueying

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar

/**
 * 新对话正中那一句问候：由她自己想。
 * 她看得到此刻几点、星期几、他多久没来、认识第几天、这几天的节气节日、她记得的事、上次聊到哪，
 * 口吻是她自己的（成熟、温和，不撒娇），一句不超过十六个字、带标点。
 * 开新对话时：手上有刚想好的（一个半小时内）就直接用，没有就当场问她（最多等 [WAIT] 毫秒），再不行用备用表。
 * 用掉一句后，后台接着想下一句。
 * 你一开口，这句就存成这段对话的第一条，算她说的（ChatState.send；原型 EkuW1rM2ENvUpBxWmDmpHk）：往回翻看得到，她也知道是自己先开的口。没开口就不存，不会多出空对话。
 */
object Greet {
    private const val WAIT = 2600L
    private const val FRESH = 90L * 60_000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 每位助理想好、还没用的一句：(想好的时间, 句子)。 */
    private val ready = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()
    /** 每位助理最近说过的几句，叫她别重复。 */
    private val said = HashMap<String, ArrayDeque<String>>()

    /** 想好的那句只当天用：过了零点，「今天」「晚安」就不对了。 */
    private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

    /** 开新对话时拿一句。 */
    suspend fun line(p: Persona, store: AssistantStore, convs: ConvStore): String {
        val now = System.currentTimeMillis()
        val got = ready.remove(p.id)?.takeIf { now - it.first < FRESH && dayOf(it.first) == dayOf(now) }?.second
            ?: withTimeoutOrNull(WAIT) { ask(p, store, convs) }
            ?: spare(p)
        remember(p.id, got)
        scope.launch { ask(p, store, convs)?.let { ready[p.id] = System.currentTimeMillis() to it } }
        return got
    }

    /**
     * 对话是她先开口的（问候、按约定来找你的那句）：发给模型的第一条必须是用户的，有的供应商还不收连着两条同一边的，
     * 所以最前面垫一句说明。只改发出去的那份；每轮一样，能缓存。[whole] 这段是从第一条发起的（没清空、没折成前情）。
     */
    fun opened(history: List<ChatMsg>, whole: Boolean, who: String): List<ChatMsg> =
        if (!whole || history.firstOrNull()?.role != "assistant") history
        else listOf(ChatMsg("user", "（这段对话刚打开，${who}还没开口，你先说的话。下面第一句就是你自己说的。）", at = history[0].at)) + history

    private fun remember(id: String, s: String) {
        val q = said.getOrPut(id) { ArrayDeque() }
        q.addLast(s); while (q.size > 6) q.removeFirst()
    }

    private suspend fun ask(p: Persona, store: AssistantStore, convs: ConvStore): String? {
        val c = store.config(store.activeProvider)
        val model = store.activeModel
        if (!c.configured || model.isBlank()) return null
        val raw = runCatching { ChatApi.complete(provider(store.activeProvider), c, model, Prompt.system(p, model), prompt(p, convs), maxTokens = 200) }.getOrNull()
        return clean(raw)
    }

    private fun prompt(p: Persona, convs: ConvStore): String {
        val who = Memory.userCall
        val sb = StringBuilder(Prompt.aside(p, emptyList(), p.lastAt))
        season()?.let { sb.append("\n（").append(it).append("）") }
        convs.of(p.id).maxByOrNull { it.updated }?.let { last ->
            val tail = last.msgs.takeLast(4).joinToString(" / ") { (if (it.role == "user") who else "你") + "：" + it.text.replace("\n", " ").take(50) }
            if (tail.isNotBlank()) sb.append("\n（你们上次聊的是「").append(last.title).append("」，最后几句：").append(tail).append("）")
        }
        said[p.id]?.takeIf { it.isNotEmpty() }?.let { sb.append("\n（你最近打招呼说过：").append(it.joinToString(" ")).append(" 这次换个说法。）") }
        sb.append("\n\n").append(who).append("刚来找你，还没开口。你先跟").append(who).append("打个招呼，只说一句：不超过十六个字，带标点，")
            .append("像你平时那样自然地说。语气成熟、温和，像知性的大姐姐，不撒娇，不卖萌，不用表情和颜文字。")
            .append("可以从此刻、节令、").append(who).append("最近的事或你们上次聊的说起；日子照上面写的来，没到的节气节日不说成今天。只写这一句，不加引号。")
        // 和聊天里一样带上此刻的时刻（手机的钟），同一个写法：她两边看到的是同一个今天
        return sb.append("\n\n").append(AssistantExt.timeTag(System.currentTimeMillis())).toString()
    }

    /** 只留第一行、去掉引号；太长或空的不要；没有标点结尾补一个句号。 */
    private fun clean(raw: String?): String? {
        var s = raw?.let { ToolText.clean(it) }?.trim()?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: return null
        s = s.trim('"', '“', '”', '「', '」', '『', '』', '\'', ' ')
        if (s.isEmpty() || s.length > 24) return null
        if (s.last() !in "。！？…，～.!?") s += "。"
        return s
    }

    /** 这几天的节气、节日（节气见 SolarTerm：写清是今天、明天还是后天）。 */
    private fun season(): String? {
        val c = Calendar.getInstance()
        val m = c.get(Calendar.MONTH) + 1
        val d = c.get(Calendar.DAY_OF_MONTH)
        FESTIVALS[m * 100 + d]?.let { return "今天是$it" }
        return SolarTerm.line(LocalDate.now())
    }

    private val FESTIVALS = mapOf(101 to "元旦", 214 to "情人节", 501 to "劳动节", 1001 to "国庆节", 1224 to "平安夜", 1225 to "圣诞节", 1231 to "一年的最后一天")

    /** 想不出来时（没网、没配好）：按情形从备用表里挑，口吻同上。{n} 是他的名字，没填名字时连逗号一起去掉。 */
    fun spare(p: Persona): String {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        val wd = c.get(Calendar.DAY_OF_WEEK)
        val now = System.currentTimeMillis()
        val gap = if (p.lastAt > 0) now - p.lastAt else -1L
        val pool = when {
            p.chats <= 0 -> FIRST
            gap > 3 * 86_400_000L -> LONG
            gap in 0..3_600_000L -> BACK
            (wd == Calendar.SATURDAY || wd == Calendar.SUNDAY) && h in 9..17 -> WEEKEND
            wd == Calendar.FRIDAY && h >= 18 -> FRIDAY
            else -> SLOTS.first { h in it.first }.second
        }
        val recent = said[p.id].orEmpty()
        val pick = pool.filter { it !in recent }.ifEmpty { pool }.random()
        val n = Memory.userName.trim()
        return if (n.isNotEmpty()) pick.replace("{n}", n) else pick.replace(Regex("，?\\{n\\}"), "")
    }

    private val SLOTS = listOf(
        0..4 to listOf("这么晚了，还没睡？", "又睡不着了？我在。", "夜深了，{n}。", "说好的早睡呢？"),
        5..8 to listOf("早，{n}。", "醒了？先喝口温水。", "早安，昨晚睡得好吗？", "吃了早饭再出门。"),
        9..10 to listOf("上午好，{n}。", "今天打算做些什么？", "忙起来了吗？"),
        11..13 to listOf("午饭吃了吗？", "中午了，歇一歇吧。", "先去吃饭，我等你。"),
        14..17 to listOf("下午好，{n}。", "困了就喝口茶。", "下午过得还好吗？"),
        18..19 to listOf("下班了吗？", "傍晚了，{n}。", "今天辛苦了。"),
        20..23 to listOf("晚上好，{n}。", "今天累不累？", "忙完了？过来坐会儿。", "今天过得怎么样？"),
    )
    private val FIRST = listOf("你好，{n}。", "终于见到你了。", "初次见面，{n}。")
    private val LONG = listOf("好久不见，{n}。", "这几天，过得还好吗？", "回来就好。", "我一直在等你。")
    private val BACK = listOf("又回来了？", "还有话没说完吧。", "我还在这儿。")
    private val WEEKEND = listOf("周末了，好好歇歇。", "难得周末，{n}。", "今天不用忙了吧？")
    private val FRIDAY = listOf("周五了，这周辛苦了。", "总算到周五了。", "这周过得还好吗？")
}
