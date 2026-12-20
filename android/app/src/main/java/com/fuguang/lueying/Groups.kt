package com.fuguang.lueying

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 群聊（原型 https://claude.ai/artifact/SVANmr4j3Vbmm11U2f9z1r）：一段对话里拉进别的助理一起聊。
 * 存在 files/groups.json；谁在群里另记一张表，不改 Conv 的存法（照 Projects）。
 * 这段对话自己的那位（Conv.who）一直在，不记在表里；对话仍只列在她名下。
 * 谁来回、每位读到什么在 GroupTalk.kt；勾选单和对话里那几行在 GroupUi.kt。
 */
object Groups {
    /** 一次进出：谁、当时叫什么（她以后被删了，记录上还有名字）、进来还是离开。 */
    data class Event(val at: Long, val who: String, val name: String, val joined: Boolean)

    /** 对话 id → 拉进来的助理（Persona.id），按进群先后。 */
    val guests = mutableStateMapOf<String, List<String>>()
    /** 对话 id → 进出记录，按时间先后。有过记录的对话，每条回复上都标是谁说的。 */
    val events = mutableStateMapOf<String, List<Event>>()

    private var file: File? = null

    fun init(ctx: Context) {
        if (file != null) return
        val f = File(ctx.filesDir, "groups.json").also { file = it }
        runCatching {
            if (!f.exists()) return@runCatching
            load(JSONObject(f.readText()))
        }
    }

    private fun load(o: JSONObject) {
        o.optJSONObject("g")?.let { g ->
            g.keys().forEach { k ->
                val a = g.optJSONArray(k) ?: JSONArray()
                val ids = List(a.length()) { a.optString(it) }.filter { it.isNotEmpty() }
                if (ids.isNotEmpty()) guests[k] = ids
            }
        }
        o.optJSONObject("e")?.let { e ->
            e.keys().forEach { k ->
                val a = e.optJSONArray(k) ?: JSONArray()
                val log = List(a.length()) { a.getJSONObject(it).let { x -> Event(x.optLong("t"), x.optString("w"), x.optString("n"), x.optBoolean("j")) } }
                if (log.isNotEmpty()) events[k] = log
            }
        }
    }

    /** 单独导出 / 导入一位（OnePack）：这几段对话里拉进过谁。 */
    internal fun jsonOf(convs: Set<String>): JSONObject = json { it in convs }
    internal fun put(o: JSONObject) { load(o); persist() }

    private fun persist() {
        val f = file ?: return
        val text = json { true }.toString()
        ConvStore.Saver.put(f) { text }
    }

    private fun json(keep: (String) -> Boolean): JSONObject {
        val g = JSONObject(); guests.filterKeys(keep).forEach { (k, v) -> g.put(k, JSONArray(v)) }
        val e = JSONObject()
        events.filterKeys(keep).forEach { (k, v) -> e.put(k, JSONArray(v.map { x -> JSONObject().put("t", x.at).put("w", x.who).put("n", x.name).put("j", x.joined) })) }
        return JSONObject().put("g", g).put("e", e)
    }

    /** 现在在这段对话里的助理：它自己的那位排第一，后面按进群先后；已经删掉的助理不算。 */
    fun members(c: Conv?): List<Persona> {
        if (c == null) return emptyList()
        return (listOf(c.who) + guests[c.id].orEmpty().filter { it != c.who }).mapNotNull { Memory.get(it) }
    }

    /** 这段对话现在是不是群聊（除了它自己的那位还有别人）。 */
    fun isGroup(c: Conv?): Boolean = members(c).size > 1

    /** 这段对话有没有过别人：有过，每条回复上就一直标着是谁说的。 */
    fun multi(convId: String?): Boolean = convId != null && events[convId].orEmpty().isNotEmpty()

    /** 她叫什么：现在的名字；她已经不在助理列表里了，就用进出记录上的。 */
    fun nameOf(id: String, convId: String?): String =
        Memory.get(id)?.name?.trim().orEmpty().ifEmpty { convId?.let { events[it] }.orEmpty().lastOrNull { it.who == id }?.name.orEmpty() }

    /** 勾选单收起时定下谁在群里：新勾的记一行「进来了」，去掉的记一行「离开了」；没变就什么也不记。 */
    fun set(convId: String, next: List<String>) {
        val before = guests[convId].orEmpty()
        // 原来在的保持原来的先后，新来的接在后面
        val after = before.filter { it in next } + next.filter { it !in before }.distinct()
        if (after == before) return
        val now = System.currentTimeMillis()
        val log = events[convId].orEmpty().toMutableList()
        before.filter { it !in after }.forEach { log += Event(now, it, nameOf(it, convId), false) }
        after.filter { it !in before }.forEach { log += Event(now, it, nameOf(it, convId), true) }
        if (after.isEmpty()) guests.remove(convId) else guests[convId] = after
        events[convId] = log
        persist()
    }

    /** 启动时：对话已经删掉的，表里跟着清掉。 */
    fun prune(alive: Set<String>) {
        // 对话一段都没读出来（多半是记录文件没读成）：不动这张表
        if (alive.isEmpty()) return
        val dead = (guests.keys + events.keys).filter { it !in alive }
        if (dead.isEmpty()) return
        dead.forEach { guests.remove(it); events.remove(it) }
        persist()
    }
}
