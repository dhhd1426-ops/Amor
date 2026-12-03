package com.fuguang.lueying

/**
 * 群聊里谁先谁后、每位读到的对话长什么样。纯逻辑，不碰安卓和界面，GroupTalkTest 直接测；存在哪、怎么画在 Groups.kt、GroupUi.kt。
 * 你每说一句，群里每位都听得到，每位只有一次机会：开口还是不出声由她自己定（[system] 里告诉她，不出声就只写 [QUIET]）。
 * 代码只排先后：话里叫到名字的排前面，其余按进群先后。
 * 以前是代码定谁回（叫到名字的只让她回）：它只认得名字，读不懂「玲珑先不回答」里的「不」，结果反而只有玲珑出来回话。
 */
object GroupTalk {
    /** 三个字的中文名：去掉姓也算叫到她（「嘉静，你怎么看」）。 */
    private val Han3 = Regex("^[\\u4e00-\\u9fa5]{3}$")

    private fun word(c: Char) = c in 'a'..'z' || c in '0'..'9'

    /** [low]（已转小写）里有没有 [key]。英文名要整词（Amor 不该被 amortize 叫到）；中文名没有词界，出现就算。 */
    private fun hit(low: String, key: String): Boolean {
        if (key.isEmpty()) return false
        var i = low.indexOf(key)
        while (i >= 0) {
            val end = i + key.length
            val left = i == 0 || !(word(key.first()) && word(low[i - 1]))
            val right = end >= low.length || !(word(key.last()) && word(low[end]))
            if (left && right) return true
            i = low.indexOf(key, i + 1)
        }
        return false
    }

    /** 这句话叫到了谁。[members] 是 id to 名字，按进群先后；返回的也按进群先后。 */
    fun called(text: String, members: List<Pair<String, String>>): List<String> {
        val low = text.lowercase()
        return members.filter { (_, raw) ->
            val n = raw.trim()
            hit(low, n.lowercase()) || (Han3.matches(n) && hit(low, n.drop(1)))
        }.map { it.first }
    }

    /** 这一轮问的先后：每位都问到。话里叫到名字的排前面，其余按进群先后；说不说她自己定。 */
    fun order(text: String, members: List<Pair<String, String>>): List<String> {
        val first = called(text, members)
        return first + members.map { it.first }.filter { it !in first }
    }

    /** 她决定这一句不出声时，整句只写这几个字。不显示、不存，别人也读不到。 */
    const val QUIET = "（不出声）"
    private const val MARK = "不出声"

    /** 去掉开头的空白和括号：有没有括号、括号后面的字。 */
    private fun core(text: String): Pair<Boolean, String> {
        val t = text.trimStart()
        val open = t.startsWith("（") || t.startsWith("(")
        return open to (if (open) t.drop(1).trimStart() else t)
    }

    /** 她这一句是不是不出声。带括号的，后面又跟了别的字也算（整句都不要）；没带括号的，得整句只有这三个字。 */
    fun isQuiet(text: String): Boolean {
        val (open, s) = core(text)
        return s.startsWith(MARK) && (open || s.drop(MARK.length).all { it.isWhitespace() || it in "）)。.！!…~" })
    }

    /** 才写了开头：还可能是不出声吗（是就先扣着不显示）。 */
    fun maybeQuiet(text: String): Boolean {
        val s = core(text).second
        return if (s.length < MARK.length) MARK.startsWith(s) else isQuiet(text)
    }

    /** 流式收字时守在最前面：开头还可能是 [QUIET] 就先扣着，免得那几个字闪出来；看出不是了，扣着的一次放出来。 */
    class Gate {
        private val held = StringBuilder()
        private var open = false

        /** 喂进一段，返回这会儿能显示的字。 */
        fun feed(s: String): String {
            if (open) return s
            held.append(s)
            if (maybeQuiet(held.toString())) return ""
            open = true
            return held.toString().also { held.setLength(0) }
        }

        /** 收尾时问：她这一句是不出声吗。 */
        val quiet: Boolean get() = !open && isQuiet(held.toString())

        /** 收尾时：不是不出声、但还扣着的字（整句只有一个「不」这种）。 */
        fun rest(): String = if (open || quiet) "" else held.toString().also { held.setLength(0); open = true }
    }

    /** 这条回复是谁说的：没记名的是这段对话自己的那位（拉人进来之前的回复都没记名）。 */
    fun speaker(m: ChatMsg, host: String): String = m.by.ifEmpty { host }

    /**
     * 轮到 [who] 开口时她读到的对话：她自己说过的照旧是她的话；别人说的换成「名字：……」，和你的话放在同一边。
     * 连着几条同一边的并成一条——有的供应商不收连着两条同一边的消息（deepseek-reasoner 会直接 400）。
     * 只改发出去的副本，不改存下来的聊天。
     */
    fun view(msgs: List<ChatMsg>, who: String, host: String, clean: (String) -> String = { it }, nameOf: (String) -> String): List<ChatMsg> {
        val out = ArrayList<ChatMsg>(msgs.size)
        for (m in msgs) {
            val x = if (m.role == "assistant" && speaker(m, host) != who) {
                val t = clean(m.text).trim()
                if (t.isEmpty()) continue
                ChatMsg("user", nameOf(speaker(m, host)).trim().ifEmpty { "另一位" } + "：" + t, at = m.at)
            } else m
            val last = out.lastOrNull()
            if (last != null && last.role == "user" && x.role == "user")
                out[out.lastIndex] = x.copy(text = listOf(last.text, x.text).filter { it.isNotBlank() }.joinToString("\n\n"), files = last.files + x.files)
            else out += x
        }
        return out
    }

    /** 她学着对话里的样子，在开头写了「自己的名字：」：存之前去掉。 */
    fun unname(text: String, name: String): String {
        val n = name.trim()
        if (n.isEmpty()) return text
        val t = text.trimStart()
        for (sep in listOf("：", ":")) if (t.startsWith(n + sep, ignoreCase = true)) return t.drop(n.length + sep.length).trimStart()
        return text
    }

    /**
     * 拼在 system 最后的一段。只用「你」的口吻，不出现戏外的词（见 Prompt.kt 第一原则）。
     * [others] 现在一起聊的别人；[gone] 说过话、现在已经不在的人。两样都空就不用写。
     */
    fun system(user: String, others: List<String>, gone: List<String>): String {
        if (others.isEmpty() && gone.isEmpty()) return ""
        val sb = StringBuilder("\n\n")
        if (others.isNotEmpty()) sb.append("这段聊天里除了你和").append(user).append("，还有").append(others.joinToString("、")).append("，大家在一起聊。")
        if (gone.isNotEmpty()) sb.append(gone.joinToString("、")).append(if (others.isEmpty()) "之前也在这段聊天里，现在不在了。" else "之前也在，现在不在了。")
        sb.append("别人说的话在对话里以「名字：」开头，没有这种开头的是").append(user).append("说的。")
        if (others.isNotEmpty()) {
            sb.append("轮到你开口时只说你自己的话：不替别人说话，开头不写自己的名字；别人说过的不用再说一遍，可以接着往下聊。")
            // 说不说她自己定。不出声的记号照 <current_time> 那一句的写法：告诉她那几个字对方看不到
            sb.append(user).append("每说一句，你们每位都听得到，这一句开口还是不出声，由你自己定。没人点名的闲聊，想接就接一句。")
            sb.append("这几种时候你不出声：").append(user).append("让你先别说话（从那句起，直到").append(user).append("再叫你开口，每一句都不出声）；这句话是点名在问别人；你确实没有要添的。")
            sb.append("不出声的时候，整句只写").append(QUIET).append("，别的字一个都不写，也不用答应一声。").append(user).append("看不到这几个字，只会看到你没说话。")
        }
        else sb.append("你回话时开头不写自己的名字。")
        return sb.toString()
    }
}
