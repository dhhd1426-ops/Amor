package com.fuguang.lueying

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 她动过手机哪些地方：改之前先记原来的值，才能恢复。两台都记在下命令的这台上，[Row.dev] 分开。
 * 写在 files/adb/log.json，先写临时文件再换名字，写到一半断电也不坏。
 */
internal object AdbLog {
    /** [job]/[step] 是聊天里哪张卡的哪一行；[was]→[now] 给人看；[back] 空的是恢复不了，原因在 [gone]；[off] 已经恢复了。 */
    class Row(
        val seq: Long, val at: Long, val dev: Int, val job: String, val step: Int, val name: String, val was: String, val now: String,
        val key: String, val back: String, val gone: String, val off: Boolean,
    ) {
        val spot: String get() = "$job/$dev/$step"
        fun done() = Row(seq, at, dev, job, step, name, was, now, key, back, gone, true)
    }

    private lateinit var file: File
    private var rows = ArrayList<Row>()
    /** 每变一次加一，界面跟着它重画。 */
    var ver by mutableIntStateOf(0)
        private set

    @Synchronized fun init(ctx: Context) {
        if (::file.isInitialized) return
        file = File(ctx.filesDir, "adb/log.json").apply { parentFile?.mkdirs() }
        rows = runCatching {
            val a = JSONArray(file.readText())
            ArrayList((0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
                Row(o.getLong("q"), o.getLong("at"), o.optInt("d"), o.optString("j"), o.optInt("s"), o.optString("n"), o.optString("w"), o.optString("t"), o.optString("k"), o.optString("b"), o.optString("g"), o.optBoolean("x"))
            } })
        }.getOrDefault(ArrayList())
    }

    private fun save() {
        // 恢复过的留最近 200 笔，还没恢复的一笔都不丢
        val gone = rows.filter { it.off }; if (gone.size > 200) rows.removeAll(gone.take(gone.size - 200).toSet())
        val a = JSONArray(); rows.forEach { r -> a.put(JSONObject().put("q", r.seq).put("at", r.at).put("d", r.dev).put("j", r.job).put("s", r.step).put("n", r.name).put("w", r.was).put("t", r.now).put("k", r.key).put("b", r.back).put("g", r.gone).put("x", r.off)) }
        val t = File(file.path + ".new"); t.writeText(a.toString()); if (!t.renameTo(file)) { file.writeText(a.toString()); t.delete() }
        ver += 1
    }

    @Synchronized fun add(dev: Int, job: String, step: Int, name: String, was: String, now: String, key: String, back: String, gone: String): Long {
        val q = (rows.maxOfOrNull { it.seq } ?: 0) + 1
        rows.add(Row(q, System.currentTimeMillis(), dev, job, step, name, was, now, key, back, gone, false)); save()
        return q
    }

    /** 没改成：这一笔当没有过。 */
    @Synchronized fun drop(seq: Long) { if (rows.removeAll { it.seq == seq }) save() }
    @Synchronized fun off(seqs: Set<Long>) { var hit = false; rows.forEachIndexed { i, r -> if (r.seq in seqs && !r.off) { rows[i] = r.done(); hit = true } }; if (hit) save() }
    @Synchronized fun all(): List<Row> = rows.toList()
    fun live(): List<Row> = all().filter { !it.off }
    fun of(job: String, dev: Int, step: Int): List<Row> = all().filter { it.job == job && it.dev == dev && it.step == step }
    fun marks(): List<AdbRules.Mark> = live().filter { it.back.isNotEmpty() }.map { AdbRules.Mark(it.seq, it.dev, it.key, it.back) }
}
