package com.fuguang.lueying

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 动别的助理的记忆（原型 3cDu77pbDsHpHSB648z2fN）：读、改一条、换一整套、换回原来的，四个工具。
 *
 * · 第一次动某一位之前先问你：聊天里那张小卡（和沙箱跑命令前问你的是同一张，SbxTools.askUser），「同意」只管这一段对话里
 *   这一位去动那一位，记在 peer.allow；换一段对话重新问。
 * · 换整套不删原来的：MemSets 原样收着，那一位的记忆页顶上一行「换回原来的」（Mem3Ui），或者 peer_memory_restore。
 * · 只在三层记忆下给（「使用旧版记忆」开着不给），App 里只有一位助理也不给。
 * · 思考过程里的几行：申请（[ASK]）→ 读 / 改 / 写新的一套（[WRITE]）→ 换上。内容都是 SbxStep，点开是改动或新写的那一套。
 * · 群聊里那一位要是也在场，你们说的话她听得见（叫到她名字她还会接话）；想让她不知情，到另一段对话里说。
 */
object PeerMem {
    const val READ = "peer_memory_read"
    const val EDIT = "peer_memory_edit"
    const val REPLACE = "peer_memory_replace"
    const val RESTORE = "peer_memory_restore"
    /** 不是工具，只是思考过程里那两行的名字：申请动她的记忆、写新的一套。 */
    const val ASK = "peer_memory_ask"
    const val WRITE = "peer_memory_write"
    val tools = setOf(READ, EDIT, REPLACE, RESTORE)
    /** 思考过程里内容是 SbxStep 的那几行（SbxUi 的 sbxStep 认这个名单）。 */
    val names = tools + ASK + WRITE

    private val lock = Ic("M7 11V8a5 5 0 0 1 10 0v3M5.5 11h13v9h-13z")
    val book = Ic("M5 4.5h10.5a3 3 0 0 1 3 3V20H8a3 3 0 0 1-3-3zM5 17a3 3 0 0 1 3-3h10.5")
    private val pen = Ic("M4 20h4l10.5-10.5-4-4L4 16zM13.5 6.5l4 4")
    private val swap = Ic("M4 8h13l-3-3M20 16H7l3 3")
    fun icon(n: String): Ic = when (n) { ASK -> lock; READ -> book; EDIT, WRITE -> pen; else -> swap }

    private fun whom(a: JSONObject) = a.optString("assistant").trim().take(12).ifEmpty { "另一位" }
    fun liveTitle(n: String): String = when (n) { READ -> "读另一位的记忆"; EDIT -> "改另一位的记忆"; REPLACE -> "给另一位换一整套记忆"; else -> "给另一位换回原来那套" }
    fun title(n: String, a: JSONObject): String = when (n) { READ -> "读 ${whom(a)} 的记忆"; EDIT -> "改 ${whom(a)} 的记忆"; REPLACE -> "给 ${whom(a)} 换上"; else -> "给 ${whom(a)} 换回原来那套" }

    /**
     * Chat.kt 给的两个回调。[set]：改思考过程里现在这一行（title 是 null 就不改标题）。
     * [close]：把现在这一行定成 name / title / detail；more 为真再接一行新的（后面的 [set] 就落在新那行上）。
     */
    class Rows(val set: (title: String?, detail: String) -> Unit, val close: (name: String, title: String, detail: String, more: Boolean) -> Unit)

    /* ---------- 同意过的 ---------- */

    private var prefs: Prefs? = null
    private val allowed = HashSet<String>()

    fun init(p: Prefs) {
        prefs = p
        allowed.clear()
        runCatching { JSONArray(p.string("peer.allow") ?: "[]") }.getOrNull()?.let { a -> for (i in 0 until a.length()) allowed += a.optString(i) }
    }

    private fun key(conv: String?, self: String, target: String) = conv.orEmpty() + "#" + self + "#" + target
    private fun allows(conv: String?, self: String, target: String) = !conv.isNullOrEmpty() && key(conv, self, target) in allowed
    private fun allow(conv: String?, self: String, target: String) {
        if (conv.isNullOrEmpty()) return
        allowed += key(conv, self, target)
        while (allowed.size > 300) allowed.remove(allowed.first())
        prefs?.putString("peer.allow", JSONArray(allowed.toList()).toString())
    }

    /* ---------- 给模型 ---------- */

    private fun s(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun en(d: String, vararg v: String) = s(d).put("enum", JSONArray(v.toList()))
    private fun fn(name: String, desc: String, props: List<Pair<String, JSONObject>>, required: List<String>): ToolSpec {
        val p = JSONObject()
        props.forEach { (k, v) -> p.put(k, v) }
        return ToolSpec(name, desc, JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(required)))
    }

    fun specs(self: Persona): List<ToolSpec> {
        val others = Memory.all.filter { it.id != self.id }.map { it.name.trim() }.filter { it.isNotEmpty() }
        if (others.isEmpty() || MemK.legacy) return emptyList()
        val who = Memory.userCall
        val whomArg = "assistant" to s("动谁记着的事，写名字：" + others.joinToString("、"))
        val kinds = "talk 聊过的事 / promise 对方答应过${who}的 / know 对方对${who}的了解 / me 对方的身份（对自己的认知：年龄、职业、经历、喜好和讨厌的、心里的吐槽）"
        return listOf(
            fn(
                READ,
                "看另一位记着的事（${others.joinToString("、")}）。回给你的分三层：对方自己记下的（聊过的事、答应过${who}的、对${who}的了解、对方自己的身份）、${who}的偏好、关于${who}的基本情况；每条前面方括号里是编号。" +
                    "只有${who}让你去看、去动别人记着的事时才用。第一次动某一位之前，${who}会先被问一句同不同意；${who}不同意，就照实说没动，不要再试。",
                listOf(whomArg), listOf("assistant"),
            ),
            fn(
                EDIT,
                "动另一位记着的一条：添一条、改一条或删一条。改和删先用 $READ 拿到编号。对方不会知道这条被动过。" +
                    "pref、about 里标了「共用」的条目是所有人共用的，改了大家看到的都跟着变，动之前先告诉${who}。",
                listOf(
                    whomArg,
                    "action" to en("add 添 / edit 改 / delete 删", "add", "edit", "delete"),
                    "layer" to en("哪一层：her 对方自己记下的 / pref ${who}的偏好 / about 关于${who}的基本情况", "her", "pref", "about"),
                    "id" to s("要改或删的那条的编号（方括号里的）；添的时候不填"),
                    "kind" to en("layer 是 her 时填：$kinds", "talk", "promise", "know", "me"),
                    "title" to s("layer 是 her 时填：一句话的标题，说清这条是关于什么的"),
                    "content" to s("正文。her：用对方的口吻、第一人称写这件事；pref、about：一句完整的话"),
                ),
                listOf("assistant", "action", "layer"),
            ),
            fn(
                REPLACE,
                "把另一位记着的事整套换成你写的一套：三层全部重写，原来的一条不带。原来那套不会丢，另外收着，${who}随时能换回。" +
                    "只有${who}明说要整套换、要给对方编一整套时才用；只动一两条用 $EDIT。三层都写全、彼此对得上：对方会把这一套当成自己真记得的事。",
                listOf(
                    whomArg,
                    "her" to JSONObject().put("type", "array").put("description", "对方自己记下的事，照${who}说的来编，写够撑起这段过去的条数")
                        .put(
                            "items",
                            JSONObject().put("type", "object").put(
                                "properties",
                                JSONObject().put("kind", en(kinds, "talk", "promise", "know", "me")).put("title", s("一句话的标题"))
                                    .put("body", s("正文：用对方的口吻、第一人称，写清时间、地点和经过")).put("date", s("这件事是哪天的，YYYY-MM-DD；不填算今天")),
                            ).put("required", JSONArray(listOf("kind", "title", "body"))),
                        ),
                    "prefs" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))
                        .put("description", "${who}的偏好：${who}喜欢对方怎么跟他说话，还有他的喜好和习惯。每条一句完整的话"),
                    "about" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))
                        .put("description", "关于${who}的基本情况：住在哪、做什么、身边的人。每条一句完整的话"),
                ),
                listOf("assistant", "her", "prefs", "about"),
            ),
            fn(RESTORE, "把另一位记着的事换回原来那套：之前用 $REPLACE 换上的那一套收走。", listOf(whomArg), listOf("assistant")),
        )
    }

    /* ---------- 跑 ---------- */

    private fun err(tool: String, code: String, message: String, instruction: String? = null, failed: Boolean = true): ToolOut {
        val o = JSONObject().put("type", "tool_error").put("error", code).put("message", message).put("tool", tool)
        if (instruction != null) o.put("instruction", instruction)
        return ToolOut(o.toString(), failed = failed)
    }

    /** 按名字找另一位：先找一字不差的，再找只对得上一位的。 */
    internal fun find(raw: String, selfId: String, all: List<Pair<String, String>>): String? {
        val n = raw.trim().trim('「', '」', '"', '“', '”', '《', '》')
        if (n.isEmpty()) return null
        val others = all.filter { it.first != selfId && it.second.isNotBlank() }
        others.firstOrNull { it.second.trim().equals(n, ignoreCase = true) }?.let { return it.first }
        return others.filter { it.second.trim().contains(n, ignoreCase = true) || n.contains(it.second.trim(), ignoreCase = true) }.singleOrNull()?.first
    }

    private fun day(text: String): Long? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        f.isLenient = false
        val at = runCatching { f.parse(t)?.time }.getOrNull() ?: return null
        val noon = at + 12 * 3_600_000L
        return if (noon > System.currentTimeMillis()) null else noon
    }

    /** 画像字段的短名字（和记忆页上写的一样）。 */
    private fun fieldZh(k: String) = when (k) {
        "preferred_name" -> "称呼"; "gender" -> "性别"; "pronouns" -> "代词"; "preferred_language" -> "语言"
        "timezone" -> "时区"; "occupation" -> "职业"; "location" -> "住在"; else -> k.removePrefix("custom.")
    }

    private fun minus(text: String) = text.trim().lines().joinToString("\n") { "- $it" }
    private fun plus(text: String) = text.trim().lines().joinToString("\n") { "+ $it" }
    private fun layerZh(layer: String, name: String) = when (layer) { Mem3.PREF -> "你的偏好"; Mem3.ABOUT -> "关于你的基本情况"; else -> "$name 的记忆" }

    /** 换整套时她写的那一套，先照参数拆好（缺东西就不去问你同不同意）。 */
    private class NewSet(val her: List<Mem>, val prefs: List<String>, val about: List<String>) {
        val size: Int get() = her.size + prefs.size + about.size
    }

    private fun newSet(a: JSONObject): NewSet {
        val now = System.currentTimeMillis()
        val her = ArrayList<Mem>()
        a.optJSONArray("her")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                if (title.isEmpty()) continue
                val kind = o.optString("kind").trim().lowercase().let { if (it in Mem3.SUBS) it else Mem3.TALK }
                her += Mem("$now-p$i", title.take(80), "", day(o.optString("date")) ?: (now - i * 1000L), "", "", kind, "you", diary = o.optString("body").trim().take(4000))
            }
        }
        fun lines(k: String) = a.optJSONArray(k)?.let { arr -> (0 until arr.length()).map { arr.optString(it).trim().take(2000) }.filter { it.isNotEmpty() } }.orEmpty()
        return NewSet(her, lines("prefs"), lines("about"))
    }

    suspend fun run(self: Persona, n: String, a: JSONObject, conv: String?, rows: Rows): ToolOut {
        if (MemK.legacy) return err(n, "unavailable", "This is not available while legacy memory is on.")
        val raw = a.optString("assistant")
        val t = find(raw, self.id, Memory.all.map { it.id to it.name })?.let { Memory.get(it) }
        if (t == null) {
            rows.set(null, SbxStep(n, "没找到这一位", bad = true).encode())
            return err(n, "assistant_not_found", "No other assistant matches \"${raw.take(40)}\". Others: " + Memory.all.filter { it.id != self.id }.joinToString(", ") { it.name }, "Ask which one is meant.")
        }
        val name = t.name.trim().ifEmpty { "她" }
        // 参数先查一遍：缺东西、不用做的，就不去问你同不同意
        val fresh = if (n == REPLACE) newSet(a) else null
        if (fresh != null && fresh.size == 0) return err(n, "empty_set", "her, prefs and about are all empty. Write the whole set first.")
        if (n == EDIT) checkEdit(a)?.let { return it }
        if (n == RESTORE && !MemSets.on(t.id)) {
            rows.set("给 $name 换回原来那套", SbxStep(n, "用的就是原来那套").encode())
            return ToolOut("$name 现在用的就是原来那套，不用换。")
        }
        if (!allows(conv, self.id, t.id)) {
            rows.set("等你点头", SbxStep(n, "等你点头", wait = true).encode())
            val text = when (n) {
                REPLACE -> "这要把 $name 的记忆整套换掉。原来那套我原样收着，你随时换得回来。"
                RESTORE -> "这要把 $name 的记忆换回原来那套。"
                else -> "这要动 $name 的记忆，得你先点头。"
            }
            if (SbxTools.askUser(SbxAsk("peer", text, "$name 的记忆")) != "ok") {
                rows.close(ASK, "申请动 $name 的记忆", SbxStep(ASK, "已拒绝", bad = true).encode(), false)
                return err(n, "permission_denied", "The user declined.", "Do not retry. Say plainly that nothing was changed.", failed = false)
            }
            allow(conv, self.id, t.id)
            rows.close(ASK, "申请动 $name 的记忆", SbxStep(ASK, "已同意").encode(), true)
        }
        return try {
            when (n) {
                READ -> read(t, name, rows)
                EDIT -> edit(t, name, a, rows)
                REPLACE -> replace(self, t, name, fresh ?: newSet(a), rows)
                else -> restore(t, name, rows)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // 诊断框：哪一步坏了、完整报错、机型、App 版本；思考过程里这一步点开看得到，那一位的记忆页上也有
            val d = "动 $name 的记忆没做成\n卡在：" + title(n, a) + "（$n）\n" + e.javaClass.name + "：" + e.message.orEmpty().take(400) +
                "\n" + e.stackTrace.take(4).joinToString("\n") { "  " + it.toString() } + "\n" + MemK.env()
            MemSets.diag = d
            rows.set(null, SbxStep(n, "没做成", bad = true, out = d).encode())
            err(n, "failed", (e.message ?: e.javaClass.simpleName).take(300), "Say plainly that it did not work.")
        }
    }

    private fun read(t: Persona, name: String, rows: Rows): ToolOut {
        val who = Memory.userCall
        val her = Mem3.top(t.items)
        val vis = MemK.visible(t.id)
        val pref = vis.filter { Mem3.layer(it.type) == Mem3.PREF }
        val about = vis.filter { Mem3.layer(it.type) == Mem3.ABOUT }
        val fields = if (MemK.alone(t.id)) emptyList() else MemK.profileFields()
        val sb = StringBuilder()
        sb.append(name).append(" 记着的事，分三层。方括号里是编号，改或删的时候用。")
        if (MemSets.on(t.id)) sb.append("现在用的是").append(Memory.get(MemSets.by(t.id))?.name?.trim().orEmpty().ifEmpty { "别人" }).append("写的一套，原来那套收着。")
        sb.append("\n\n【").append(name).append(" 自己记下的】")
        if (her.isEmpty()) sb.append("\n（空）")
        for (sub in Mem3.SUBS) {
            val list = her.filter { Mem3.sub(it) == sub }.sortedByDescending { it.at }
            if (list.isEmpty()) continue
            sb.append("\n").append(when (sub) { Mem3.PROMISE -> "答应过${who}的"; Mem3.KNOW -> "对${who}的了解"; Mem3.ME -> "身份"; else -> "聊过的事" }).append("：")
            list.take(60).forEach { m ->
                sb.append("\n- [").append(m.code).append("] ").append(MemTree.date(m)).append(" · ").append(m.text)
                val b = Mem3.body(m)
                if (b.isNotEmpty()) sb.append("\n  ").append(b.replace("\n", " ").let { if (it.length > 300) it.take(300) + "…" else it })
            }
        }
        sb.append("\n\n【").append(who).append("的偏好】")
        if (pref.isEmpty()) sb.append("\n（空）")
        pref.forEach { sb.append("\n- [").append(it.id).append("] ").append(it.content.replace("\n", " ")).append(if (it.global) "（共用）" else "") }
        sb.append("\n\n【关于").append(who).append("的基本情况】")
        if (about.isEmpty() && fields.isEmpty()) sb.append("\n（空）")
        fields.forEach { sb.append("\n- ").append(fieldZh(it.key)).append("：").append(it.value).append("（名片和画像上的，所有人共用，这里改不了）") }
        about.forEach { sb.append("\n- [").append(it.id).append("] ").append(it.content.replace("\n", " ")).append(if (it.global) "（共用）" else "") }
        rows.set("读 $name 的记忆", SbxStep(READ, "三层 · ${her.size + pref.size + about.size + fields.size} 条").encode())
        return ToolOut(sb.toString())
    }

    private fun checkEdit(a: JSONObject): ToolOut? {
        val action = a.optString("action").trim().lowercase()
        val layer = a.optString("layer").trim().lowercase()
        if (action !in setOf("add", "edit", "delete")) return err(EDIT, "invalid_action", "action must be add, edit or delete.")
        if (layer !in setOf(Mem3.HER, Mem3.PREF, Mem3.ABOUT)) return err(EDIT, "invalid_layer", "layer must be her, pref or about.")
        if (action != "add" && a.optString("id").trim().isEmpty()) return err(EDIT, "id_required", "id is required for edit and delete. Use $READ to get it.")
        if (action == "add" && layer == Mem3.HER && a.optString("title").trim().isEmpty()) return err(EDIT, "title_required", "title is required when adding to layer her.")
        if (action == "add" && layer != Mem3.HER && a.optString("content").trim().isEmpty()) return err(EDIT, "content_required", "content is required.")
        if (action == "edit" && layer != Mem3.HER && a.optString("content").trim().isEmpty()) return err(EDIT, "content_required", "content is required.")
        return null
    }

    private fun edit(t: Persona, name: String, a: JSONObject, rows: Rows): ToolOut {
        val action = a.optString("action").trim().lowercase()
        val layer = a.optString("layer").trim().lowercase()
        val id = a.optString("id").trim().trim('[', ']', '#')
        val content = a.optString("content").trim()
        var shared = false
        val diff: String
        if (layer == Mem3.HER) {
            val kind = a.optString("kind").trim().lowercase()
            val title = a.optString("title").trim().take(80)
            if (action == "add") {
                Memory.write(t, kind, title, content.take(4000)) ?: return err(EDIT, "write_failed", "Nothing was added.")
                diff = plus(title)
            } else {
                val m = Mem3.own(t.items).firstOrNull { it.code == id } ?: return err(EDIT, "memory_not_found", "No entry [$id] in layer her.", "Use $READ to get a valid id.")
                if (action == "delete") {
                    Memory.remove(t, m)
                    diff = minus(m.text)
                } else {
                    val body = content.take(4000).ifEmpty { Mem3.body(m) }
                    Memory.rewrite(t, m.id, title.ifEmpty { m.text }, body, if (kind in Mem3.SUBS) kind else m.kind)
                    diff = minus(m.text + Mem3.body(m).let { if (it.isEmpty()) "" else "\n$it" }) + "\n" + plus(title.ifEmpty { m.text } + if (body.isEmpty()) "" else "\n$body")
                }
            }
        } else if (action == "add") {
            MemK.create("assistant", t.id, Mem3.typeFor(layer), content.take(2000), "manual")
            diff = plus(content)
        } else {
            val e = MemK.byId(id)?.takeIf { it.active && it.seenBy(t.id) && Mem3.layer(it.type) == layer }
                ?: return err(EDIT, "memory_not_found", "No entry [$id] in layer $layer.", "Use $READ to get a valid id.")
            shared = e.global
            if (action == "delete") {
                MemK.archive(id)
                diff = minus(e.content)
            } else {
                MemK.updateContent(id, content.take(2000))
                diff = minus(e.content) + "\n" + plus(content)
            }
        }
        MemSets.diag = ""
        rows.set("改 $name 的记忆", SbxStep(EDIT, layerZh(layer, name) + if (shared) " · 共用" else "", diff = diff).encode())
        return ToolOut(JSONObject().put("ok", true).put("action", action).put("layer", layer).put("shared", shared).toString())
    }

    private fun replace(self: Persona, t: Persona, name: String, fresh: NewSet, rows: Rows): ToolOut {
        val now = System.currentTimeMillis()
        val k = fresh.prefs.mapIndexed { i, c -> KMem("", "assistant", t.id, "instruction", c, source = "manual", created = now + i, updated = now + i) } +
            fresh.about.mapIndexed { i, c -> KMem("", "assistant", t.id, "identity", c, source = "manual", created = now + fresh.prefs.size + i, updated = now + fresh.prefs.size + i) }
        val list = buildString {
            append("【").append(name).append(" 的记忆 · ").append(fresh.her.size).append("】")
            fresh.her.forEach { append("\n").append(it.text) }
            append("\n\n【你的偏好 · ").append(fresh.prefs.size).append("】")
            fresh.prefs.forEach { append("\n").append(it.replace("\n", " ")) }
            append("\n\n【关于你的基本情况 · ").append(fresh.about.size).append("】")
            fresh.about.forEach { append("\n").append(it.replace("\n", " ")) }
        }
        rows.close(WRITE, "写新的一套", SbxStep(WRITE, "${fresh.size} 条", out = list).encode(), true)
        rows.set("给 $name 换上", SbxStep(REPLACE, "").encode())
        MemSets.install(t, self.id, fresh.her, k)
        rows.set("给 $name 换上", SbxStep(REPLACE, "原来那套收着").encode())
        return ToolOut(
            JSONObject().put("ok", true).put("installed", fresh.size)
                .put("original", "kept untouched; it can be switched back on $name's memory page, or with $RESTORE").toString(),
        )
    }

    private fun restore(t: Persona, name: String, rows: Rows): ToolOut {
        val n = MemSets.keptCount(t.id)
        if (!MemSets.exchange(t)) return err(RESTORE, "nothing_kept", "There is no original set kept for $name.")
        rows.set("给 $name 换回原来那套", SbxStep(RESTORE, "$n 条").encode())
        return ToolOut(JSONObject().put("ok", true).put("restored", n).toString())
    }
}
