package com.fuguang.lueying

import java.io.File
import java.nio.file.Files

/**
 * 沙箱里的文件这一层：路径怎么对到手机上、七个文件工具怎么读写。照 Kelivo lib/core/services/workspace/
 * workspace_paths.dart、host_file_tools.dart、edit_matchers.dart、unified_diff.dart。
 *
 * 模型看到的是三块地方：/workspace（做事的地方）、/chat（这段对话的附件和输出）、/tmp（草稿）。
 * 文件工具直接在手机上读写这三个目录，不经过 PRoot，所以沙箱没装时也能用；shell 才需要装好的系统。
 * 这个文件不碰安卓，单元测试（SbxFilesTest）直接跑。
 */
class SbxPathError(message: String) : Exception(message)
class SbxFileError(message: String) : Exception(message)

class SbxResolved(val host: File, val model: String, val zone: String)

class SbxPaths(val workspace: File, val chat: File, val tmp: File) {
    companion object {
        const val WORKSPACE = "/workspace"
        const val CHAT = "/chat"
        const val TMP = "/tmp"
        val VOCAB = listOf(WORKSPACE, CHAT, TMP)

        /** 把 a/./b/../c 这种写法收拾成干净的绝对路径；想用 .. 跳到根外面的直接拒掉。 */
        fun normalize(path: String, cwd: String): String {
            if (path.contains('\u0000')) throw SbxPathError("Path contains a NUL byte")
            val raw = if (path.startsWith("/")) path else cwd.trimEnd('/') + "/" + path
            val out = ArrayList<String>()
            for (part in raw.replace('\\', '/').split('/')) {
                when (part) {
                    "", "." -> {}
                    ".." -> if (out.isEmpty()) throw SbxPathError("Path escapes the sandbox root") else out.removeAt(out.lastIndex)
                    else -> out += part
                }
            }
            return "/" + out.joinToString("/")
        }
    }

    private val zones: List<Pair<String, File>> get() = listOf(WORKSPACE to workspace, CHAT to chat, TMP to tmp)

    fun binds(): List<SbxBind> = zones.map { (guest, host) -> SbxBind(host.absolutePath, guest) }

    fun ensure() {
        workspace.mkdirs(); tmp.mkdirs()
        File(chat, "attachments").mkdirs(); File(chat, "outputs").mkdirs()
    }

    fun cwd(value: String?): String {
        val c = value?.trim().orEmpty()
        if (c.isEmpty()) return WORKSPACE
        val n = normalize(c, WORKSPACE)
        if (zones.none { (g, _) -> n == g || n.startsWith("$g/") }) throw SbxPathError("cwd is outside sandbox zones: $n")
        return n
    }

    /** 模型写的路径 → 手机上的文件。落点（连同路上的软链接解开以后）必须还在三块地方里面。 */
    fun resolve(path: String, cwd: String = WORKSPACE): SbxResolved {
        val model = normalize(path.trim().ifEmpty { "." }, cwd)
        for ((guest, hostRoot) in zones) {
            if (model != guest && !model.startsWith("$guest/")) continue
            val rel = model.removePrefix(guest).trimStart('/')
            val host = if (rel.isEmpty()) hostRoot else File(hostRoot, rel)
            val root = hostRoot.canonicalFile
            val real = host.canonicalFile
            if (real.path != root.path && !real.path.startsWith(root.path + File.separator)) throw SbxPathError("Path resolves outside the sandbox: $model")
            return SbxResolved(host, model, guest)
        }
        throw SbxPathError("Path is outside sandbox zones (${VOCAB.joinToString(", ")}): $model")
    }

    fun toModel(host: File): String {
        val p = host.absolutePath
        for ((guest, hostRoot) in zones) {
            val r = hostRoot.absolutePath
            if (p == r) return guest
            if (p.startsWith(r + File.separator)) return guest + "/" + p.substring(r.length + 1).replace(File.separatorChar, '/')
        }
        return p
    }
}

/* ---------- edit_file 的三档匹配（照 edit_matchers.dart） ---------- */

object SbxEdit {
    const val NOT_FOUND = "old_string was not found, even with whitespace-tolerant matching; " +
        "read the file again and copy old_string exactly from its current content"

    fun ambiguous(count: Int, strategy: String) = "old_string matches $count locations (strategy: $strategy); " +
        "add more surrounding context to make it unique, or set replace_all=true"

    class Applied(val updated: String, val replacements: Int, val strategy: String)
    class Failed(message: String) : Exception(message)

    private class Match(val start: Int, val endExclusive: Int, val replacement: String)
    private class Line(val start: Int, val endExclusive: Int, val text: String)

    /** 先找一模一样的；找不到就每行去掉首尾空白再比；再找不到就只比首尾两行（至少三行）。哪一档先找到用哪一档。 */
    fun apply(original: String, oldText: String, newText: String, replaceAll: Boolean = false): Applied {
        if (oldText.isEmpty()) throw Failed(NOT_FOUND)
        for (strategy in listOf("exact", "line_trimmed", "block_anchor")) {
            val matches = when (strategy) {
                "exact" -> exact(original, oldText, newText)
                "line_trimmed" -> window(original, oldText, newText, 1, false) { w, o -> w == o }
                else -> window(original, oldText, newText, 3, true) { w, o -> w.first() == o.first() && w.last() == o.last() }
            }
            if (matches.isEmpty()) continue
            if (!replaceAll && matches.size > 1) throw Failed(ambiguous(matches.size, strategy))
            val applied = (if (replaceAll) matches else listOf(matches.minByOrNull { it.start }!!)).sortedBy { it.start }
            val sb = StringBuilder()
            var cursor = 0
            for (m in applied) {
                sb.append(original, cursor, m.start)
                sb.append(m.replacement)
                cursor = m.endExclusive
            }
            sb.append(original, cursor, original.length)
            return Applied(sb.toString(), applied.size, strategy)
        }
        throw Failed(NOT_FOUND)
    }

    private fun exact(content: String, oldText: String, newText: String): List<Match> {
        val out = ArrayList<Match>()
        var i = content.indexOf(oldText)
        while (i >= 0) {
            out += Match(i, i + oldText.length, newText)
            i = content.indexOf(oldText, i + oldText.length)
        }
        return out
    }

    private fun window(content: String, oldText: String, newText: String, minLines: Int, anchors: Boolean, same: (List<String>, List<String>) -> Boolean): List<Match> {
        val rawOld = oldText.split('\n')
        val dropTrailing = rawOld.size > 1 && rawOld.last().isEmpty()
        val oldLines = if (dropTrailing) rawOld.dropLast(1) else rawOld
        val oldTrimmed = oldLines.map { it.trim() }
        if (oldLines.size < minLines) return emptyList()
        if (oldTrimmed.all { it.isEmpty() }) return emptyList()
        if (anchors && (oldTrimmed.first().isEmpty() || oldTrimmed.last().isEmpty())) return emptyList()
        val adjusted = if (!dropTrailing) newText else if (newText.endsWith("\r\n")) newText.dropLast(2) else if (newText.endsWith("\n")) newText.dropLast(1) else newText
        val lines = splitLines(content)
        val out = ArrayList<Match>()
        var i = 0
        while (i + oldLines.size <= lines.size) {
            val w = lines.subList(i, i + oldLines.size)
            if (same(w.map { it.text.trim() }, oldTrimmed)) {
                out += Match(w.first().start, w.last().endExclusive, reindent(adjusted, indentOf(oldLines.first()), indentOf(w.first().text)))
                i += oldLines.size
            } else i++
        }
        return out
    }

    private fun splitLines(content: String): List<Line> {
        val lines = ArrayList<Line>()
        var start = 0
        for (i in content.indices) {
            if (content[i] != '\n') continue
            val end = if (i > start && content[i - 1] == '\r') i - 1 else i
            lines += Line(start, end, content.substring(start, end))
            start = i + 1
        }
        lines += Line(start, content.length, content.substring(start))
        return lines
    }

    private fun indentOf(line: String): String = line.takeWhile { it == ' ' || it == '\t' }

    private fun reindent(text: String, oldIndent: String, newIndent: String): String {
        if (oldIndent == newIndent) return text
        return text.split('\n').joinToString("\n") { line ->
            if (line.trim().isEmpty()) line else if (line.startsWith(oldIndent)) newIndent + line.substring(oldIndent.length) else line
        }
    }
}

/* ---------- 改动前后对一对（给思考过程里那张「编辑文件」卡看） ---------- */

object SbxDiff {
    class Result(val text: String, val added: Int, val removed: Int, val truncated: Boolean)

    private const val CONTEXT = 2
    private const val MAX_LINES = 120
    private const val MAX_LCS = 400_000

    /** 每行前面一个记号：空格是没动的，+ 是加的，- 是删的；两处改动之间隔着的写一行 ⋯。 */
    fun compute(before: String, after: String): Result {
        val a = before.split('\n'); val b = after.split('\n')
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val am = a.subList(head, a.size - tail); val bm = b.subList(head, b.size - tail)
        // ops：' ' 没动、'-' 删、'+' 加
        val ops = ArrayList<Pair<Char, String>>()
        if (am.size.toLong() * bm.size > MAX_LCS) {
            am.forEach { ops += '-' to it }; bm.forEach { ops += '+' to it }
        } else {
            val n = am.size; val m = bm.size
            val t = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) t[i][j] = if (am[i] == bm[j]) t[i + 1][j + 1] + 1 else maxOf(t[i + 1][j], t[i][j + 1])
            var i = 0; var j = 0
            while (i < n && j < m) {
                if (am[i] == bm[j]) { ops += ' ' to am[i]; i++; j++ }
                else if (t[i + 1][j] >= t[i][j + 1]) { ops += '-' to am[i]; i++ }
                else { ops += '+' to bm[j]; j++ }
            }
            while (i < n) { ops += '-' to am[i]; i++ }
            while (j < m) { ops += '+' to bm[j]; j++ }
        }
        val all = ArrayList<Pair<Char, String>>()
        a.subList(maxOf(0, head - CONTEXT), head).forEach { all += ' ' to it }
        all += ops
        a.subList(a.size - tail, minOf(a.size, a.size - tail + CONTEXT)).forEach { all += ' ' to it }
        val added = ops.count { it.first == '+' }; val removed = ops.count { it.first == '-' }
        // 改动行前后各留 CONTEXT 行，其余没动的折成 ⋯
        val keep = BooleanArray(all.size)
        all.forEachIndexed { k, op -> if (op.first != ' ') for (x in maxOf(0, k - CONTEXT)..minOf(all.lastIndex, k + CONTEXT)) keep[x] = true }
        val out = ArrayList<String>()
        var gap = false
        var truncated = false
        for (k in all.indices) {
            if (!keep[k]) { gap = true; continue }
            if (out.size >= MAX_LINES) { truncated = true; break }
            if (gap && out.isNotEmpty()) out += "⋯"
            gap = false
            out += all[k].first + all[k].second.take(400)
        }
        return Result(out.joinToString("\n"), added, removed, truncated)
    }
}

/* ---------- glob（**、*、?、[abc]、{a,b}） ---------- */

object SbxGlob {
    /** 模式变成正则：* 不跨目录，** 跨目录，开头或中间的 **／ 可以一层目录都不占（所以 **／*.md 也匹配根下的 a.md）。 */
    fun regex(pattern: String): Regex {
        val sb = StringBuilder("^")
        var i = 0
        var brace = 0
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                c == '*' && i + 1 < pattern.length && pattern[i + 1] == '*' -> {
                    if (i + 2 < pattern.length && pattern[i + 2] == '/') { sb.append("(?:.*/)?"); i += 2 } else { sb.append(".*"); i += 1 }
                }
                c == '*' -> sb.append("[^/]*")
                c == '?' -> sb.append("[^/]")
                c == '[' -> {
                    val end = pattern.indexOf(']', i + 1)
                    if (end < 0) sb.append("\\[") else {
                        var body = pattern.substring(i + 1, end)
                        if (body.startsWith("!")) body = "^" + body.substring(1)
                        sb.append('[').append(body.replace("\\", "\\\\")).append(']')
                        i = end
                    }
                }
                c == '{' -> { brace++; sb.append("(?:") }
                c == '}' && brace > 0 -> { brace--; sb.append(')') }
                c == ',' && brace > 0 -> sb.append('|')
                c == '\\' && i + 1 < pattern.length -> { sb.append(Regex.escape(pattern[i + 1].toString())); i++ }
                else -> sb.append(Regex.escape(c.toString()))
            }
            i++
        }
        repeat(brace) { sb.append(')') }
        return Regex(sb.append('$').toString())
    }
}

/* ---------- 文件工具（照 host_file_tools.dart，上限也照它） ---------- */

class SbxFileTools(private val paths: SbxPaths, private val alive: () -> Unit = {}) {
    companion object {
        const val READ_CAP = 32 * 1024
        const val BINARY_PROBE = 8 * 1024
        const val LIST_CAP = 500
        const val GLOB_CAP = 500
        const val GREP_LIMIT = 100
        const val MAX_FILE = 2 * 1024 * 1024
        val IMAGE_EXT = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp")
        fun imageMime(name: String): String? = IMAGE_EXT[name.substringAfterLast('.', "").lowercase()]
        private fun isL2s(name: String) = name.startsWith(".l2s.")
        private fun hasNul(b: ByteArray, n: Int = b.size): Boolean { for (i in 0 until minOf(n, b.size)) if (b[i] == 0.toByte()) return true; return false }
        private fun isLink(f: File) = Files.isSymbolicLink(f.toPath())
    }

    class Read(val text: String? = null, val nextOffset: Int? = null, val binary: Boolean = false, val hex: String = "", val image: File? = null, val mime: String = "", val lines: Int = 0, val model: String = "")
    class Written(val bytes: Int, val created: Boolean, val lines: Int, val model: String, val host: File)
    class Edited(val model: String, val replacements: Int, val strategy: String, val diff: SbxDiff.Result, val host: File)
    class Entry(val path: String, val dir: Boolean, val size: Long)
    class Listed(val model: String, val entries: List<Entry>, val truncated: Boolean)
    class Globbed(val paths: List<String>, val truncated: Boolean)
    class Hit(val path: String, val line: Int, val text: String)
    class Grepped(val hits: List<Hit>, val truncated: Boolean)

    fun read(path: String, offset: Int?, limit: Int?, cwd: String): Read {
        val r = paths.resolve(path, cwd)
        val file = r.host
        if (!file.exists()) throw SbxFileError("file not found: ${r.model}")
        if (file.isDirectory) throw SbxFileError("not a file: ${r.model}")
        imageMime(file.name)?.let { return Read(image = file, mime = it, model = r.model) }
        file.inputStream().use { input ->
            val probe = ByteArray(BINARY_PROBE)
            val got = maxOf(0, input.read(probe))
            if (hasNul(probe, got)) return Read(binary = true, hex = (0 until minOf(got, 256)).joinToString(" ") { "%02x".format(probe[it]) }, model = r.model)
        }
        val start = maxOf(1, offset ?: 1)
        val page = limit?.let { maxOf(1, it) }
        val sb = StringBuilder()
        var encoded = 0
        var included = 0
        var next: Int? = null
        // 一个字节一个字节切行：一行再长（压缩过的 JS）也只留一页那么多，不会把内存撑开。
        val line = java.io.ByteArrayOutputStream()
        var number = 1
        var truncated = false
        var has = false
        var afterCr = false
        fun emit(): Boolean {
            if (number < start) return true
            alive()
            if (page != null && included >= page) { next = number; return false }
            val bytes = line.toByteArray()
            val prefix = number.toString().padStart(6) + "|"
            val size = prefix.length + bytes.size + 1
            if (encoded + size > READ_CAP && included > 0) { next = number; return false }
            val marker = " [line truncated]"
            val cut = truncated || size > READ_CAP
            val max = READ_CAP - prefix.length - 1 - (if (cut) marker.length else 0)
            var end = minOf(bytes.size, maxOf(0, max))
            // 截断不能落在一个汉字的中间
            if (end < bytes.size) while (end > 0 && (bytes[end].toInt() and 0xc0) == 0x80) end--
            val formatted = prefix + String(bytes, 0, end, Charsets.UTF_8) + (if (cut) marker else "") + "\n"
            sb.append(formatted)
            encoded += formatted.toByteArray(Charsets.UTF_8).size
            included++
            return true
        }
        java.io.BufferedInputStream(file.inputStream(), 64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024)
            loop@ while (true) {
                val n = input.read(buf)
                if (n < 0) break
                for (k in 0 until n) {
                    val b = buf[k].toInt()
                    if (afterCr && b == 10) { afterCr = false; continue }
                    afterCr = b == 13
                    if (b == 10 || b == 13) {
                        if (!emit()) break@loop
                        number++; line.reset(); truncated = false; has = false
                    } else {
                        has = true
                        if (number >= start) { if (line.size() < READ_CAP) line.write(b) else truncated = true }
                    }
                }
            }
        }
        if (next == null && has) emit()
        return Read(text = sb.toString(), nextOffset = next, lines = included, model = r.model)
    }

    fun write(path: String, content: String, cwd: String): Written {
        val r = paths.resolve(path, cwd)
        if (r.host.isDirectory) throw SbxFileError("not a file: ${r.model}")
        val created = !r.host.exists()
        alive()
        r.host.parentFile?.mkdirs()
        r.host.writeText(content, Charsets.UTF_8)
        return Written(content.toByteArray(Charsets.UTF_8).size, created, if (content.isEmpty()) 0 else content.trimEnd('\n').count { it == '\n' } + 1, r.model, r.host)
    }

    fun edit(path: String, oldText: String, newText: String, replaceAll: Boolean, cwd: String): Edited {
        val r = paths.resolve(path, cwd)
        if (!r.host.isFile) throw SbxFileError("file not found: ${r.model}")
        if (r.host.length() > 8L * 1024 * 1024) throw SbxFileError("file is too large to edit: ${r.model}")
        val original = r.host.readText(Charsets.UTF_8)
        val applied = try { SbxEdit.apply(original, oldText, newText, replaceAll) } catch (e: SbxEdit.Failed) { throw SbxFileError(e.message ?: "edit failed") }
        alive()
        r.host.writeText(applied.updated, Charsets.UTF_8)
        return Edited(r.model, applied.replacements, applied.strategy, SbxDiff.compute(original, applied.updated), r.host)
    }

    fun list(path: String, depth: Int, cwd: String): Listed {
        val r = paths.resolve(path.ifEmpty { "." }, cwd)
        if (!r.host.exists()) throw SbxFileError("directory not found: ${r.model}")
        if (!r.host.isDirectory) throw SbxFileError("not a directory: ${r.model}")
        val out = ArrayList<Entry>()
        val truncated = walk(r.host, maxOf(1, depth), out)
        return Listed(r.model, out, truncated)
    }

    private fun walk(dir: File, remaining: Int, out: MutableList<Entry>): Boolean {
        alive()
        val kids = (dir.listFiles() ?: emptyArray()).sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
        var truncated = false
        for (f in kids) {
            if (out.size >= LIST_CAP) return true
            if (isLink(f) || isL2s(f.name)) continue
            val isDir = f.isDirectory
            out += Entry(paths.toModel(f), isDir, if (isDir) 0 else f.length())
            if (isDir && remaining > 1 && !f.name.startsWith(".")) truncated = walk(f, remaining - 1, out) || truncated
        }
        return truncated || out.size >= LIST_CAP
    }

    /** 一层层往下走：不跟软链接，默认不进点开头的目录。 */
    private fun entities(root: File, skipDot: Boolean, each: (File) -> Boolean) {
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            alive()
            if (isLink(dir)) continue
            for (f in dir.listFiles() ?: emptyArray()) {
                if (isLink(f) || isL2s(f.name)) continue
                if (f.isDirectory) {
                    if (skipDot && f.name.startsWith(".")) continue
                    stack.addLast(f)
                }
                if (!each(f)) return
            }
        }
    }

    fun glob(pattern: String, path: String?, cwd: String): Globbed {
        val r = paths.resolve(path?.takeIf { it.isNotBlank() } ?: SbxPaths.WORKSPACE, cwd)
        if (!r.host.exists()) return Globbed(emptyList(), false)
        val rx = SbxGlob.regex(pattern)
        if (r.host.isFile) return if (!isL2s(r.host.name) && rx.matches(r.host.name)) Globbed(listOf(r.model), false) else Globbed(emptyList(), false)
        val out = ArrayList<String>()
        var truncated = false
        val base = r.host.absolutePath
        entities(r.host, !pattern.startsWith(".")) { f ->
            val rel = f.absolutePath.substring(base.length + 1).replace(File.separatorChar, '/')
            if (rx.matches(rel)) { out += paths.toModel(f); if (out.size >= GLOB_CAP) { truncated = true; return@entities false } }
            true
        }
        out.sort()
        return Globbed(out, truncated)
    }

    fun grep(pattern: String, path: String?, ignoreCase: Boolean, limit: Int, cwd: String): Grepped {
        val r = paths.resolve(path?.takeIf { it.isNotBlank() } ?: SbxPaths.WORKSPACE, cwd)
        val opts = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        val rx = try { Regex(pattern, opts) } catch (_: Exception) { Regex(Regex.escape(pattern), opts) }
        val cap = maxOf(1, limit)
        val hits = ArrayList<Hit>()
        fun scan(f: File): Boolean {
            alive()
            if (isLink(f) || f.length() > MAX_FILE) return false
            val bytes = f.readBytes()
            if (hasNul(bytes, BINARY_PROBE)) return false
            val model = paths.toModel(f)
            String(bytes, Charsets.UTF_8).lineSequence().forEachIndexed { i, line ->
                if (rx.containsMatchIn(line)) {
                    hits += Hit(model, i + 1, line.take(400))
                    if (hits.size >= cap) return true
                }
            }
            return false
        }
        if (r.host.isFile) return Grepped(hits, scan(r.host))
        if (!r.host.exists()) return Grepped(emptyList(), false)
        var truncated = false
        entities(r.host, true) { f -> if (f.isFile && scan(f)) { truncated = true; false } else true }
        return Grepped(hits, truncated)
    }
}

/** 留头留尾的输出缓冲（照 output_buffer.dart 的 BoundedStreamBuffer，默认 128 KB）：命令刷再多屏也只占这么多内存。 */
class SbxBuffer(private val max: Int = 128 * 1024) {
    private val half = max / 2
    private val head = java.io.ByteArrayOutputStream()
    private var tail = ByteArray(0)
    private var total = 0L

    @Synchronized
    fun append(b: ByteArray, n: Int) {
        if (n <= 0) return
        total += n
        var off = 0
        if (tail.isEmpty() && head.size() < max) {
            val take = minOf(n, max - head.size())
            head.write(b, 0, take); off = take
            if (off >= n) return
        }
        // 满了以后：头留前一半，尾巴留最后一半，中间的丢掉
        if (tail.isEmpty() && head.size() > half) {
            val all = head.toByteArray()
            head.reset(); head.write(all, 0, half)
            tail = all.copyOfRange(half, all.size)
        }
        val rest = n - off
        tail = if (rest >= half) b.copyOfRange(n - half, n) else {
            val keep = minOf(tail.size, half - rest)
            tail.copyOfRange(tail.size - keep, tail.size) + b.copyOfRange(off, n)
        }
    }

    val truncated: Boolean @Synchronized get() = total > head.size() + tail.size

    @Synchronized
    fun text(): String {
        val h = String(head.toByteArray(), Charsets.UTF_8)
        if (tail.isEmpty()) return h
        val t = String(tail, Charsets.UTF_8)
        return if (truncated) h + "\n...[truncated]...\n" + t else h + t
    }
}
