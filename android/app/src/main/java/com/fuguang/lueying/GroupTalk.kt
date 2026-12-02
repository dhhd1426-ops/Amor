package com.fuguang.lueying

/**
 * 群聊里谁来回、每位读到的对话长什么样。纯逻辑，不碰安卓和界面，GroupTalkTest 直接测；存在哪、怎么画在 Groups.kt、GroupUi.kt。
 * 回话顺序照 SillyTavern 群聊的两条：话里叫到名字的只让她回；没叫名字，群里每位按进群先后各回一句（它的 List Order）。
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

    /** 这一轮谁来回：叫到谁谁回；谁也没叫，每位按进群先后各回一句。 */
    fun speakers(text: String, members: List<Pair<String, String>>): List<String> =
        called(text, members).ifEmpty { members.map { it.first } }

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
        if (others.isNotEmpty()) sb.append("轮到你开口时只说你自己的话：不替别人说话，开头不写自己的名字；别人说过的不用再说一遍，可以接着往下聊。")
        else sb.append("你回话时开头不写自己的名字。")
        return sb.toString()
    }
}
