package com.fuguang.lueying

/**
 * 三层记忆（用户定的框架，原型 4ofDmBVPaWG9ShHeNm91Je 样式 1）：
 *  · 她的记忆：她自己记下的——你们聊过的事、她答应过你的、她对你的了解、她的自我认知。存在记忆本里（Memory.kt 的 [Mem]），每位助理各一本，
 *    每条有标题和正文。新窗口只带目录（标题），答应过的和自我认知连正文一起带；要细节她自己用 read_memory 翻。
 *  · 你的偏好：你喜欢她怎么跟你说话，还有你的喜好和习惯。MemK 的语气、指令、工作流三类。
 *  · 关于你的基本情况：住在哪、做什么、身边的人，每次聊天都带上。MemK 的身份类，加用户画像。
 * 「使用旧版记忆」关着（默认）就是这三层；开着还是旧版那一整套，这里的不参与。
 *
 * 这个文件只放不碰界面、不碰存储的那部分，Mem3Test 直接测。
 */
object Mem3 {
    const val TALK = "talk"
    const val PROMISE = "promise"
    const val KNOW = "know"
    /** 自我认知（第 633 版以前叫「身份」，和用户的 identity 混）：她对自己的了解和认知——年龄、职业、经历、喜欢什么、讨厌什么，还有心里的吐槽和 OS。不叫 self：那是旧版「关于我」的类别，归人和规矩。 */
    const val ME = "me"
    /** 她的记忆里的四小类，页面上从左到右的顺序。 */
    val SUBS = listOf(TALK, PROMISE, KNOW, ME)

    const val HER = "her"
    const val PREF = "pref"
    const val ABOUT = "about"

    fun subZh(sub: String) = when (sub) { PROMISE -> "答应过你的"; KNOW -> "对你的了解"; ME -> "自我认知"; else -> "聊过的事" }

    /** 记忆本里属于她这一层的：人和规矩（关于你、你喜欢的、我学会的、关于我、自己起的标签）不算，那些现在由 MemK 记。 */
    fun own(items: List<Mem>): List<Mem> = items.filter { !it.rule }

    /** 一条归哪一小类：答应的、了解的、自我认知各一类，其余（聊过的、周月年那几份、认不出的）都算聊过的事。 */
    fun sub(m: Mem): String = when (m.kind) { PROMISE -> PROMISE; KNOW -> KNOW; ME -> ME; else -> TALK }

    /** MemK 的四类归哪一层：身份 = 关于你的基本情况，语气、指令、工作流 = 你的偏好。 */
    fun layer(type: String): String = if (type == "identity") ABOUT else PREF

    /** 在某一层手动添一条时写成 MemK 的哪一类：偏好写成指令（每句话都照着做），基本情况写成身份。 */
    fun typeFor(layer: String): String = if (layer == ABOUT) "identity" else "instruction"

    /**
     * 挂在最上层的：没收进周月年的（收进去的那份被删了，也算回最上层）。和 MemTree.top 一个算法，只看她这一层。
     * 旧版里已经收进某一周的答应、了解不翻出来（那会把几个月的旧条目一下子全摊进目录）；往后新记的不再收（[rolls]）。
     */
    fun top(items: List<Mem>): List<Mem> {
        val mine = own(items)
        val ids = mine.map { it.id }.toSet()
        return mine.filter { it.under.isEmpty() || it.under !in ids }
    }

    fun kids(items: List<Mem>, m: Mem): List<Mem> = items.filter { it.under == m.id }.sortedByDescending { it.at }

    /** 页面上某一小类列哪些：就是她身上那份目录里的（最上层的），新的在前。 */
    fun list(items: List<Mem>, sub: String): List<Mem> = top(items).filter { sub(it) == sub }.sortedByDescending { it.at }

    /** 只有聊过的事按周、月、年收拢；答应过的、对你的了解、自我认知一直单独挂着，有变化原地改。 */
    fun rolls(m: Mem): Boolean = !m.rule && !m.span && m.kind != PROMISE && m.kind != KNOW && m.kind != ME

    /**
     * 记忆模型回的类别该不该收：她这一本只收四小类。人和规矩那几类（MemK 在记）返回 null，这条不收；
     * 没写或认不出的用 [fallback]。
     */
    fun kind(raw: String, fallback: String): String? = when (val k = raw.trim().lowercase()) {
        TALK, PROMISE, KNOW, ME -> k
        "about", "pref", "self", "lesson" -> null
        else -> fallback
    }

    /** [note] 不空的这一段每条带正文，段名后面接着这句。 */
    class Section(val name: String, val note: String, val items: List<Mem>) { val full: Boolean get() = note.isNotEmpty() }

    /** 目录的分段：自我认知、答应过的（都带正文）、了解的、最近聊过的，再往前是周、月、年收拢的那几份。空的不出现。 */
    fun sections(items: List<Mem>, who: String): List<Section> {
        val t = top(items)
        return listOf(
            Section("你自己", "（这就是你：说话做事照着来，别说出对不上的；心里的吐槽到了合适的时候再自然带出来，不照着念）", t.filter { it.kind == ME }.sortedByDescending { it.at }),
            Section("答应过${who}的", "（正文都在，照着做）", t.filter { it.kind == PROMISE }.sortedByDescending { it.at }),
            Section("对${who}的了解", "", t.filter { it.kind == KNOW }.sortedByDescending { it.at }),
            Section("最近聊过的", "", t.filter { sub(it) == TALK && !it.span }.sortedByDescending { it.at }),
            Section("本月更早", "", t.filter { it.kind == "week" }.sortedByDescending { it.at }),
            Section("今年更早", "", t.filter { it.kind == "month" }.sortedByDescending { it.at }),
            Section("往年", "", t.filter { it.kind == "year" }.sortedByDescending { it.at }),
        ).filter { it.items.isNotEmpty() }
    }

    /** 自我认知里带正文的条数：他写的全带，她自己写的带最近这么多条，再早的只留标题，免得吐槽越攒越长。 */
    const val ME_MAX = 24

    /** 自我认知、答应过的每条正文最多带多少字。 */
    const val FULL_MAX = 300

    /**
     * 她身上带的那份目录：每条「- [编号] 日期 · 标题」；自我认知、答应过的下面接正文，常驻的另列。空的时候返回空串。
     * [date] 给日期，[body] 给正文，[fix] 把旧记忆里的「用户」换成称呼（MemTree.date / MemTree.body / Memory.ownWords）。
     */
    fun catalog(items: List<Mem>, who: String, date: (Mem) -> String, body: (Mem) -> String, fix: (String) -> String): String {
        val secs = sections(items, who)
        if (secs.isEmpty()) return ""
        val sb = StringBuilder()
        secs.forEach { s ->
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append("【").append(s.name).append("】")
            sb.append(s.note)
            val whole = if (s.items.firstOrNull()?.kind == ME) s.items.filter { it.by != "you" }.take(ME_MAX).mapTo(HashSet()) { it.id } else null
            s.items.forEach { m ->
                sb.append("\n- [").append(m.code).append("] ").append(date(m)).append(" · ").append(fix(m.text).trimEnd('。'))
                if (m.span) sb.append("（下面 ").append(kids(items, m).size).append(" 份）")
                // 只写了标题的，正文回来的就是标题，不重复带
                val b = if (s.full && !m.pin && (whole == null || m.by == "you" || m.id in whole)) body(m).trim() else ""
                if (b.isNotEmpty() && b != m.text.trim()) sb.append("\n  ").append(fix(b).replace("\n", " ").let { if (it.length > FULL_MAX) it.take(FULL_MAX) + "…" else it })
            }
        }
        val pins = own(items).filter { it.pin }
        if (pins.isNotEmpty()) {
            sb.append("\n\n【常驻：每句话都照着做】")
            pins.forEach { m -> sb.append("\n").append(fix(body(m)).replace("\n", " ")) }
        }
        return sb.toString()
    }

    /** 目录后面接的那句：怎么用这份目录，和 MemK 那几个工具怎么分。 */
    fun rule(who: String, read: String): String =
        "「你自己」和「答应过${who}的」正文都在上面（「你自己」里早些的只有标题，要细节也能翻）；答应过的照着做，到了该做的时候不用${who}提醒。其余只有标题：${who}说的话和某件直接有关时，才用 $read 翻那条的正文；" +
            "翻到了，只用和这句话有关的内容，不顺带讲别的，也不主动提起以前的事。" +
            "$read 翻的是这份目录，编号是方括号里那几个字；memory_read、memory_search_profile 查的是前面 <user_memory> 那几类，两边的编号不通用。"

    /** 接在记忆模型写法后面：她这一本只记四小类，别的不归这里。 */
    fun scope(who: String): String =
        "这一本只记她自己的四类：聊过的事、她答应${who}的、她对${who}的了解、她的自我认知。" +
            "自我认知是她对自己的了解，用「我」来写，分两种。" +
            "事实（年龄、职业、经历）：只记她自己说过的、或者${who}给她定下的，不许编；同一方面的改原来那条，不另开一条，冲突的以${who}定的为准。" +
            "感受（喜好、讨厌、吐槽、OS）：由你站在她的位置，替她写下当时心里想了、嘴上没说的那一句。" +
            "必须是这段聊天里真发生的事引起的，合她的性子，像心里话，不总结、不讲道理；一段聊天最多写一条，没什么感觉就不写，不硬凑。" +
            "上面写法里要事实多、有层次、带时间那些要求，不用在感受上。" +
            "${who}的基本情况（住在哪、做什么、身边的人）和${who}的偏好、对她的要求另有地方记，这里一条都不要记；" +
            "上面写法里说的「关于你、你喜欢的、我学会的、关于我」和「常驻」在这一本里不用。"

    /** 每天整理时接在规矩后面：感受不能被「抒情多、事实少就重写」那条改干巴了；攒多了归成性子。 */
    fun tidy(who: String): String =
        "- 类别是「自我认知」的：上面重写正文、过时就删那几条不用在感受（吐槽、OS、喜好）上，语气和原话都留着，只并掉说同一件事的；" +
            "同一种感受反复出现三次以上，就归成一条性子（比如「${who}一熬夜我就忍不住念叨」），把那几条并进去。年龄、职业、经历这些事实一条也不删。"

    /**
     * 要写进「关于你的基本情况」的一句，说的其实是她自己：用「我」开头，或者拿她的名字、「助手」「助理」当主语又没提到他。
     * 只拦这种一眼看得出的；「陆嘉静是用户的伴侣」这类两边都沾的照收。
     */
    fun aboutHer(content: String, her: String, who: String): Boolean {
        val c = content.trim().trimStart('「', '“', '"', '【')
        if (c.startsWith("我") && !c.startsWith("我们")) return true
        val name = her.trim()
        val subject = listOf(name, "助手", "助理").firstOrNull { it.isNotEmpty() && c.startsWith(it) } ?: return false
        val rest = c.removePrefix(subject)
        return "用户" !in rest && who !in rest
    }

    const val OPS = """输出：{"ops":[{"op":"add","kind":"talk","title":"…","body":"…"},{"op":"update","id":"编号","title":"…","body":"…","kind":"…"},{"op":"delete","id":"编号"}]}
kind 只能是 talk（聊过的事、发生的事）/ promise（她答应他的事，写清答应了什么、什么时候做）/ know（她对他的了解：从他说的话、做的事里看出来的习惯、性子、在意什么，要有这段聊天里的依据，不猜）/ me（她的自我认知：年龄、职业、经历、喜好和讨厌的；没说出口的吐槽和 OS 也记在这，title 写是哪件事，body 写那句心里话）。
update 只写要改的字段；正文分段用换行。没什么要变就返回 {"ops":[]}。"""

    /** 页面上展开看到的正文：写好了用正文，还没写好用原话；和标题一样就不重复。 */
    fun body(m: Mem): String = m.diary.trim().ifEmpty { m.detail.trim() }.let { if (it == m.text.trim()) "" else it }

    /** 一天里的哪一段：标题下面那行小字用（12月1日 晚上）。 */
    fun part(hour: Int): String = when (hour) { in 0..4 -> "凌晨"; in 5..8 -> "早上"; in 9..11 -> "上午"; in 12..13 -> "中午"; in 14..17 -> "下午"; in 18..22 -> "晚上"; else -> "深夜" }
}
