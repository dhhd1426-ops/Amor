package com.fuguang.lueying

import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** 翻手机里收到的和下载的文件。微信、QQ 的在它们自己的外部目录里，普通应用进不去，shell 能不能进看系统。 */
internal object AdbFiles {
    class F(val path: String, val from: String, val size: Long, val at: Long, val twin: Boolean) { val name: String get() = path.substringAfterLast('/') }

    private const val ROOT = "/sdcard"
    private val SPOTS = listOf(
        "微信" to "$ROOT/Android/data/com.tencent.mm/MicroMsg/Download",
        "QQ" to "$ROOT/Android/data/com.tencent.mobileqq/Tencent/QQfile_recv",
        "企业微信" to "$ROOT/Android/data/com.tencent.wework/files/filecache",
        "下载" to "$ROOT/Download",
        "文档" to "$ROOT/Documents",
    )
    private fun from(label: String, p: String) = when {
        p.contains("/Download/WeiXin/") || p.contains("/Download/WeChat/") -> "微信"
        p.contains("/Download/QQ") -> "QQ"; p.contains("/Download/Telegram") -> "Telegram"; p.contains("/Download/双机互联/") -> "另一台"
        else -> label
    }

    /** 能动的地方只有这几处，路径里不许往上跳。 */
    fun ok(p: String) = !p.contains("/../") && !p.contains('\n') && !p.contains('\u0000') && (SPOTS.any { p.startsWith(it.second + "/") } || p.startsWith("$ROOT/DCIM/") || p.startsWith("$ROOT/Pictures/") || p.startsWith("$ROOT/Movies/"))

    /** 新的在前。[q] 是名字里要有的字。返回文件和哪几处没看到。 */
    fun scan(q: String = ""): Pair<List<F>, List<String>> {
        val miss = ArrayList<String>(); val all = ArrayList<F>()
        val cmd = SPOTS.joinToString("\n") { (n, d) -> "echo '#$n'; ls -d '$d' 2>&1 >/dev/null | head -1; find '$d' -maxdepth 5 -type f ! -name '.*' -size +0 -exec stat -c '%s|%Y|%n' {} + 2>/dev/null | sort -t'|' -k2 -nr | head -400" }
        val r = Adb.sh(cmd, 40)
        if (r.cut) throw IOException("文件太多，翻到一半停了")
        var cur = ""
        for (l in r.out.lines()) {
            if (l.startsWith("#")) { cur = l.drop(1); continue }
            val p = l.split('|', limit = 3)
            val size = p[0].toLongOrNull()
            if (p.size < 3 || size == null) { if (l.contains("ermission denied")) miss += cur; continue }
            if (q.isNotEmpty() && !p[2].substringAfterLast('/').contains(q, true)) continue
            all += F(p[2], from(cur, p[2]), size, p[1].toLongOrNull() ?: 0, false)
        }
        val top = all.sortedByDescending { it.at }.take(250)
        return twins(top) to miss
    }

    /** 一样大的再比内容，留最早的那个，后来的算重复。 */
    private fun twins(l: List<F>): List<F> {
        val same = l.groupBy { it.size }.values.filter { it.size > 1 && it[0].size in 4096..300_000_000 }.flatten()
        var sum = 0L; val few = same.takeWhile { sum += it.size; sum < 1_500_000_000 }
        if (few.isEmpty()) return l
        val r = Adb.sh("md5sum " + few.joinToString(" ") { AdbRules.quote(it.path) } + " 2>/dev/null", 60)
        val md = r.out.lines().mapNotNull { Regex("^\\\\?([0-9a-f]{32})\\s+(.+)$").find(it.trim())?.destructured?.let { (h, p) -> p to h } }.toMap()
        val more = few.filter { md[it.path] != null }.groupBy { md[it.path] }.values.filter { it.size > 1 }.flatMap { g -> g.sortedBy { it.at }.drop(1) }.map { it.path }.toSet()
        return l.map { if (it.path in more) F(it.path, it.from, it.size, it.at, true) else it }
    }

    fun pack(q: String): JSONObject {
        val (l, miss) = scan(q); var n = l.size
        while (true) {
            val o = JSONObject().put("miss", JSONArray(miss)).put("all", l.size).put("f", JSONArray().apply { l.take(n).forEach { put(JSONArray(listOf(it.path, it.from, it.size, it.at, it.twin))) } })
            if (n < 10 || o.toString().toByteArray().size < 60_000) return o
            n = n * 4 / 5
        }
    }
    fun open(o: JSONObject): List<F> = o.optJSONArray("f")?.let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { F(it.getString(0), it.getString(1), it.getLong(2), it.getLong(3), it.optBoolean(4)) } } }.orEmpty()

    /** 存一份到「下载」。重名的加序号，不盖掉原来的。返回空的是成了。 */
    fun keep(p: String): String {
        if (!ok(p)) return "这个地方不能动"
        val n = p.substringAfterLast('/'); val dot = n.lastIndexOf('.').takeIf { it > 0 } ?: n.length
        val a = AdbRules.quote("$ROOT/Download/" + n.take(dot)); val b = AdbRules.quote(n.drop(dot)); val s = AdbRules.quote(p)
        val r = Adb.sh("t=$a$b; i=1; while [ -e \"\$t\" ]; do t=$a\"(\$i)\"$b; i=\$((i+1)); done; cp $s \"\$t\" && [ \"\$(stat -c %s $s)\" = \"\$(stat -c %s \"\$t\")\" ] && echo done && content call --uri content://media --method scan_file --arg \"\$t\" >/dev/null 2>&1", 600)
        return if (r.out.lines().any { it.trim() == "done" }) "" else if (r.out.contains("No space")) "空间不够，没存" else Adb.why(r.out)
    }

    fun remove(p: String): String {
        if (!ok(p)) return "这个地方不能动"
        val s = AdbRules.quote(p); val r = Adb.sh("rm $s 2>&1; [ -e $s ] && echo still; content call --uri content://media --method scan_file --arg $s >/dev/null 2>&1; true")
        return if (r.out.contains("still")) "正在用，没删" else ""
    }

    /** 从 shell 那边读一个文件出来。 */
    fun pull(p: String, to: File) {
        if (!Adb.ensure()) throw IOException(Adb.note.ifEmpty { "无线调试还没授权" })
        val s = DuoSh.open("shell:cat " + AdbRules.quote(p)); try { to.outputStream().use { s.input.copyTo(it, 64 * 1024) } } finally { s.close() }
    }

    fun mime(n: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

    /** 点名字看：拿出来一份，交给能打开它的应用。返回空的是打开了。 */
    fun see(p: String, dev: Int, size: Long): String = try {
        if (size > 400_000_000) "太大了，先存到「下载」再看" else {
            val d = File(Adb.ctx.cacheDir, "share/see").apply { deleteRecursively(); mkdirs() }; val f = File(d, p.substringAfterLast('/'))
            if (dev == 0) pull(p, f) else AdbSend.fetch(p, f)
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(Adb.ctx, Adb.ctx.packageName + ".files", f), mime(f.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (f.length() != size) "没读全" else if (runCatching { Adb.ctx.startActivity(i) }.isSuccess) "" else "手机上没有能打开它的 App"
        }
    } catch (e: Exception) { DuoHost.why(e) }

    fun size(n: Long) = when { n >= 1L shl 30 -> "%.1f GB".format(n / (1 shl 30).toDouble()); n >= 1L shl 20 -> "${(n + (1 shl 19)) shr 20} MB"; else -> "${maxOf(1, n shr 10)} KB" }
    fun day(sec: Long): String {
        val c = java.util.Calendar.getInstance(); val now = c.clone() as java.util.Calendar; c.timeInMillis = sec * 1000
        fun d(x: java.util.Calendar) = x.get(java.util.Calendar.YEAR) * 1000 + x.get(java.util.Calendar.DAY_OF_YEAR)
        val t = now.clone() as java.util.Calendar; t.add(java.util.Calendar.DATE, -1)
        return if (d(c) == d(now)) "今天 %d:%02d".format(c.get(11), c.get(12)) else if (d(c) == d(t)) "昨天" else "${if (c.get(1) != now.get(1)) "${c.get(1)}年" else ""}${c.get(2) + 1}月${c.get(5)}日"
    }
}
