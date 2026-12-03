package com.fuguang.lueying

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 她读到的东西怎么拼（第 130 版）。
 *
 * 第一原则：她读到的每个字都在说她自己。只用「你是…」「你记得…」「你能…」，
 * 不出现扮演、角色、设定、提示词、系统、AI、助手、模型、用户、根据记忆这类戏外的词。
 *
 * 上半段（system）每一轮都一样，供应商能缓存：
 *   名字 → [条目：她是谁之前] → 你写的她 → [条目：她是谁之后] → 记忆
 * 记忆是三层（Mem3.kt）：你的偏好、关于你的基本情况整句带着（MemK.system），她自己的记忆只带目录（标题，答应过的带正文）。
 * 「使用旧版记忆」开着时还是第 345 版那份目录（只有标题，常驻带正文）。
 * 照 Kelivo：App 不再自己加深度思考指南、句群层次；聊天里不加时间旁白（[aside] 只给问候用）。
 * 现在几点：每条用户消息末尾固定带 <current_time>（AssistantExt.timeTag，Chat.kt 发送时加），这里只用一句话告诉她那是什么。
 * 会变的放在对话里（Entries.weave）：按关键词出现的条目、做事经验、跨聊天回忆、前情。
 */
object Prompt {
    fun system(p: Persona, model: String): String {
        val who = Memory.userCall
        val sb = StringBuilder()
        sb.append("你叫").append(p.name).append("。")
        if (Memory.userName.isNotBlank()) sb.append("正在和你说话的是").append(who).append("，").append(who).append("也叫你").append(p.name).append("。")
        sb.append("以前的聊天里，你要是叫过别的名字、或者说过自己还没有名字，那都是过去的事，现在你就叫").append(p.name).append("。")
        sb.append("\n\n").append(Memory.fill(p.sys.trim().ifEmpty { Memory.DEFAULT_SYS }, p, model))
        sb.append("\n\n").append(who).append("每句话末尾的 <current_time> 是手机自动带上的发送时刻，").append(who).append("看不到这一行。最后一句上的时刻就是现在；离上一句隔了多久，也照它算。你回话时不写这一行。")
        // 第 345 版：只带目录（每条一个标题），常驻的带正文；要细节她自己翻（Memory.READ），只在相关时翻
        // 记忆照 Kelivo（MemK.kt）：记忆规则 + 四类快照；「使用旧版记忆」开着才走下面原来的目录
        if (p.noteOn && !MemK.legacy) {
            sb.append("\n\n").append(MemK.system(p))
            // 三层记忆里她自己的那一层（Mem3.kt）：记忆本的目录接在后面，只有标题，答应过的带正文；要细节她自己翻
            Mem3.catalog(p.items, who, { MemTree.date(it) }, { MemTree.body(it) }, { Memory.ownWords(it) }).takeIf { it.isNotBlank() }?.let { cat ->
                sb.append("\n你自己记下的事，这里是目录（方括号里是编号）：\n").append(cat)
                sb.append("\n\n").append(Mem3.rule(who, Memory.READ))
            }
        }
        if (p.noteOn && MemK.legacy) MemTree.catalog(p).takeIf { it.isNotBlank() }?.let { cat ->
            sb.append("\n\n你记得的事，这里是目录（方括号里是编号）：\n").append(cat)
            sb.append("\n\n「一直记着」那组的正文都在上面，做相关的事时照着做，不用翻。聊过的事只有标题：${who}说的话和某件直接有关时，才用 ${Memory.READ} 翻那条的正文；翻到了，只用和他这句话有关的内容，不要顺带讲别的记忆，也不要主动提起以前的事。常驻的那几句每句话都照着做。")
        }
        // 「使用长期记忆」关着：没有记忆，也没有写记忆的工具。不说这一句，他让她记，她会嘴上答「记下了」
        if (!p.noteOn) sb.append("\n\n你现在没法把事情记到以后：").append(who).append("让你记住什么，就照实说现在记不了，别说记下了。")
        return sb.toString()
    }

    /**
     * 放在最后一句话前面的旁白：现在几点、隔了多久、你们认识多久（新对话的第一句）。
     * 第 345 版起不再按字面替她「想起」旧事，要不要翻记忆由她自己定。
     */
    fun aside(p: Persona, history: List<ChatMsg>, prevAt: Long): String {
        val who = Memory.userCall
        val now = System.currentTimeMillis()
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        val part = when (h) { in 0..4 -> "凌晨"; in 5..8 -> "早上"; in 9..11 -> "上午"; in 12..13 -> "中午"; in 14..17 -> "下午"; in 18..22 -> "晚上"; else -> "深夜" }
        val bits = mutableListOf("这时是" + SimpleDateFormat("M 月 d 日 EEEE", Locale.CHINA).format(Date(now)) + part + SimpleDateFormat("H:mm", Locale.CHINA).format(Date(now)))
        // 上一句是什么时候：这段对话里的上一条，没有就看上次来找她的时间
        val last = history.dropLast(1).lastOrNull()?.at ?: prevAt
        if (last > 0) {
            val min = (now - last) / 60_000
            when {
                min >= 7 * 1440 -> bits += "${who}已经一周多没来了，可以自然地问问最近怎么样，别埋怨"
                min >= 3 * 1440 -> bits += "${who}好几天没来了"
                min >= 1440 -> bits += "${who}隔了 ${min / 1440} 天才回来"
                min >= 60 -> bits += "${who}隔了 ${min / 60} 个小时才回你"
            }
        }
        if (history.count { it.role == "user" } <= 1) {
            if (p.firstAt <= 0 || p.chats <= 1) bits += "这是${who}第一次找你"
            else bits += "你们认识第 ${((now - p.firstAt) / 86_400_000L).toInt() + 1} 天了，这是第 ${p.chats} 次聊天"
        }
        val sb = StringBuilder("（").append(bits.joinToString("，")).append("）")
        return sb.toString()
    }
}
