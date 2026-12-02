package com.fuguang.lueying

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 沙箱的八个工具，照 Kelivo lib/core/services/workspace/workspace_tools_service.dart：
 * shell、read_file、view_image、write_file、edit_file、list_dir、glob、grep。名字、参数、说明、返回的样子都照它
 * （它的工具说明只有英文，这里原样用英文）。
 *
 * 和 Kelivo 不一样的地方：
 * · 路径只有 /workspace、/chat、/tmp 三块（它还有 /skills 和外挂目录，后面的包再做）。
 * · shell 要跑之前先问你一声（它默认不问）；沙箱页有开关，也可以在卡片上点「这段对话都不用问」。
 * · 沙箱还没装时，shell 会先长出一张「现在装吗」的小卡片。
 */
class SbxAsk(val kind: String, val text: String, val command: String = "") {
    /** install：ok 装好了 / no 先不用。command：ok 可以 / all 这段对话都不用问 / no 先不要。peer（PeerMem）：ok 同意 / no 先不要。 */
    val answer = CompletableDeferred<String>()
}

/** 思考过程里一步的内容：标题右边的小字 meta，点开后的命令、输出、文件名、代码、改动、图片。存在 ToolStep.detail 里。 */
class SbxStep(
    val tool: String, val meta: String = "", val wait: Boolean = false, val bad: Boolean = false,
    val cmd: String = "", val out: String = "", val files: List<String> = emptyList(), val more: Int = 0,
    val code: String = "", val diff: String = "", val img: String = "",
) {
    fun encode(): String = PREFIX + JSONObject().put("k", tool).put("m", meta).put("w", wait).put("b", bad).put("c", cmd).put("o", out)
        .put("f", JSONArray(files)).put("n", more).put("s", code).put("d", diff).put("i", img).toString()

    companion object {
        const val PREFIX = "sbx:"
        fun decode(detail: String): SbxStep? {
            if (!detail.startsWith(PREFIX)) return null
            val o = runCatching { JSONObject(detail.substring(PREFIX.length)) }.getOrNull() ?: return null
            val f = o.optJSONArray("f")
            return SbxStep(
                o.optString("k"), o.optString("m"), o.optBoolean("w"), o.optBoolean("b"), o.optString("c"), o.optString("o"),
                if (f == null) emptyList() else List(f.length()) { f.optString(it) }, o.optInt("n"), o.optString("s"), o.optString("d"), o.optString("i"),
            )
        }
    }
}

object SbxTools {
    const val SHELL = "shell"
    const val READ = "read_file"
    const val VIEW = "view_image"
    const val WRITE = "write_file"
    const val EDIT = "edit_file"
    const val LIST = "list_dir"
    const val GLOB = "glob"
    const val GREP = "grep"
    val names = setOf(SHELL, READ, VIEW, WRITE, EDIT, LIST, GLOB, GREP)
    /** 助理设置「本地工具」里这一组的 key。 */
    const val GROUP = "sandbox"

    private const val PREVIEW = 4096
    private const val INLINE = 32 * 1024
    private const val CHANGED_CAP = 50
    private const val SNAP_CAP = 5000
    private const val IMAGE_EDGE = 1568

    fun title(n: String): String = when (n) {
        SHELL -> "运行命令"; READ -> "读取文件"; VIEW -> "查看图片"; WRITE -> "写入文件"
        EDIT -> "编辑文件"; LIST -> "列出目录"; GLOB -> "查找文件"; else -> "搜索内容"
    }

    /* ---------- 给模型 ---------- */

    private fun s(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun i(d: String) = JSONObject().put("type", "integer").put("description", d)
    private fun b(d: String) = JSONObject().put("type", "boolean").put("description", d)
    private fun fn(name: String, desc: String, props: List<Pair<String, JSONObject>>, required: List<String>): ToolSpec {
        val p = JSONObject(); props.forEach { (k, v) -> p.put(k, v) }
        val schema = JSONObject().put("type", "object").put("properties", p)
        if (required.isNotEmpty()) schema.put("required", JSONArray(required))
        return ToolSpec(name, desc, schema)
    }
    private val VOCAB = SbxPaths.VOCAB.joinToString(", ")

    val specs: List<ToolSpec> by lazy {
        listOf(
            fn(
                SHELL,
                "Fresh non-interactive bash -lc per call; no cwd/env persists. Use bash syntax. " +
                    "Runs in an Ubuntu 24.04 sandbox on the user's phone (PRoot, arm64, as root). This is not an interactive shell; do not assume ~/.bashrc is loaded. " +
                    "Use non-interactive flags (e.g. -y). Output is capped; long output is saved to /chat/outputs/<id>.txt. Network is available on mobile sandboxes.",
                listOf(
                    "command" to s("Shell command to run with bash -lc."),
                    "cwd" to s("Working directory in model path vocabulary ($VOCAB)."),
                    "timeout_seconds" to i("Command timeout in seconds (default 900, range 1-3600). Choose a longer timeout for package installs, downloads, builds, or other long-running commands. Values outside this range are clamped.")
                        .put("default", 900).put("minimum", 1).put("maximum", 3600),
                ),
                listOf("command"),
            ),
            fn(
                READ, "Read a file as numbered lines. Use offset/limit to page through long files. Paths: $VOCAB.",
                listOf("path" to s("File path to read."), "offset" to i("1-based line number to start from."), "limit" to i("Maximum number of lines to return.")),
                listOf("path"),
            ),
            fn(
                VIEW,
                "Inspect a local image or a direct public HTTP(S) image URL. Local paths: $VOCAB. Supports PNG, JPEG, GIF, WebP, and BMP; animated images use the first frame. " +
                    "Returns image content to inspect. Large images are resized to at most $IMAGE_EDGE pixels on the longest edge.",
                listOf("path" to s("Local image file path or public HTTP(S) image URL.")),
                listOf("path"),
            ),
            fn(
                WRITE, "Create or overwrite a file with the given content. Write to the workspace, chat, and tmp directories.",
                listOf("path" to s("File path to write."), "content" to s("Full file contents.")),
                listOf("path", "content"),
            ),
            fn(
                EDIT,
                "Replace old_string with new_string. Matching is whitespace-tolerant (exact, then line-trimmed, then block-anchor). old_string must match a unique location unless replace_all is true. Read the file before editing.",
                listOf(
                    "path" to s("File path to edit."), "old_string" to s("Exact or whitespace-tolerant text to find."), "new_string" to s("Replacement text."),
                    "replace_all" to b("Replace every match instead of requiring a unique one."),
                ),
                listOf("path", "old_string", "new_string"),
            ),
            fn(
                LIST, "List directory entries. Directories are suffixed with /; files include size. Default path is the current workspace cwd.",
                listOf("path" to s("Directory to list."), "depth" to i("How many directory levels to walk (default 1).")),
                emptyList(),
            ),
            fn(
                GLOB, "Find files whose relative paths match a glob pattern (e.g. **/*.dart).",
                listOf("pattern" to s("Glob pattern to match."), "path" to s("Directory to search (default: workspace root).")),
                listOf("pattern"),
            ),
            fn(
                GREP, "Search file contents with a regex (falls back to a literal if invalid).",
                listOf(
                    "pattern" to s("Regex or literal to find."), "path" to s("File or directory to search (default: workspace root)."),
                    "ignore_case" to b("Case-insensitive search."), "limit" to i("Maximum matches to return (default 100)."),
                ),
                listOf("pattern"),
            ),
        )
    }

    /** 系统提示词里的一段（照 buildPromptFragment）：三块地方各是什么、现在在哪、东西怎么交到对方手里。 */
    fun system(sendPic: Boolean, sendFile: Boolean): String = buildString {
        append("<workspace>\nPath zones:\n")
        append("- /workspace — project files (writable, kept across chats)\n")
        append("- /chat — this chat's attachments/ and outputs/ (writable). Files the user sent in this chat are in /chat/attachments/ under their original names.\n")
        append("- /tmp — scratch (writable, ephemeral)\n")
        append("cwd: /workspace\n")
        append("Runtime: Ubuntu 24.04 in PRoot on the user's Android phone (arm64, root inside the sandbox). ")
        append(if (Sbx.ready) "Installed and ready." else "Not installed yet: file tools already work on the three zones; the first shell call asks the user to install it (about 600 MB).")
        if (sendPic || sendFile) {
            append("\nThe user cannot open sandbox paths. To hand something over: ")
            if (sendPic) append("call send_image with the image's sandbox path as url (e.g. /workspace/plot.png). ")
            if (sendFile) append("call send_file with path set to the file's sandbox path (any file type; set format to txt and content to an empty string).")
        }
        append("\n</workspace>")
    }

    /* ---------- 问你一声 ---------- */

    var asking by mutableStateOf<SbxAsk?>(null)
        private set
    private val askLock = Mutex()
    /** 这一轮里你说过「先不用装」的对话：同一轮不再问第二遍。 */
    @Volatile private var declined: String? = null

    /** Chat.kt 每轮开始时叫一次。 */
    fun startTurn(conv: String?) { Sbx.turn = conv; declined = null }

    /** 别处也要「先问你一声」时借这张小卡（PeerMem：动别的助理的记忆）。kind = "peer"：text 是她说的话，command 是要动的东西；回 ok / no。 */
    internal suspend fun askUser(a: SbxAsk): String = ask(a)

    private suspend fun ask(a: SbxAsk): String = askLock.withLock {
        withContext(Dispatchers.Main) { asking = a }
        try { a.answer.await() } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { if (asking === a) asking = null } }
    }

    /* ---------- 跑工具 ---------- */

    private fun err(tool: String, code: String, message: String, instruction: String? = null, failed: Boolean = true): ToolOut {
        val o = JSONObject().put("type", "tool_error").put("error", code).put("message", message).put("tool", tool)
        if (instruction != null) o.put("instruction", instruction)
        return ToolOut(o.toString(), failed = failed)
    }

    private fun name(model: String) = model.substringAfterLast('/')
    private fun tailCut(t: String, n: Int) = if (t.length <= n) t else t.substring(t.length - n)
    private fun headTail(t: String, n: Int) = if (t.length <= n) t else t.substring(0, n / 2) + "\n...[truncated]...\n" + t.substring(t.length - n / 2)

    /**
     * conv：这段对话的 id（决定 /chat 是哪个目录）。files：这段对话里对方发来的文件（Attach 的引用），跑之前同步到 /chat/attachments。
     * vision：当前模型看不看得了图。onStep：把这一步的内容写回思考过程（等你点头、跑完的结果）。
     */
    suspend fun run(n: String, a: JSONObject, conv: String?, files: List<String>, vision: Boolean, onStep: (String) -> Unit): ToolOut {
        val paths = Sbx.paths(conv)
        val step: (SbxStep) -> Unit = { onStep(it.encode()) }
        return try {
            withContext(Dispatchers.IO) { syncAttachments(paths, files) }
            when (n) {
                SHELL -> shell(a, conv, paths, step)
                READ -> read(a, paths, vision, step)
                VIEW -> view(a, paths, vision, step)
                WRITE -> write(a, paths, step)
                EDIT -> edit(a, paths, step)
                LIST -> list(a, paths, step)
                GLOB -> glob(a, paths, step)
                else -> grep(a, paths, step)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SbxPathError) {
            step(SbxStep(n, "路径不对", bad = true, out = e.message.orEmpty()))
            err(n, "path_error", e.message ?: "path error")
        } catch (e: SbxFileError) {
            step(SbxStep(n, "没做成", bad = true, out = e.message.orEmpty()))
            err(n, when (n) { READ -> "read_failed"; WRITE -> "write_failed"; EDIT -> "edit_failed"; LIST -> "list_failed"; GLOB -> "glob_failed"; GREP -> "grep_failed"; else -> "failed" }, e.message ?: "failed")
        } catch (e: Exception) {
            step(SbxStep(n, "没做成", bad = true, out = Sbx.diag(title(n), e)))
            err(n, if (n == SHELL) "shell_failed" else "failed", (e.message ?: e.javaClass.simpleName).take(300))
        }
    }

    private suspend fun shell(a: JSONObject, conv: String?, paths: SbxPaths, step: (SbxStep) -> Unit): ToolOut {
        val command = a.optString("command").trim()
        if (command.isEmpty()) return err(SHELL, "invalid_arguments", "command is required")
        var fresh = false
        if (!Sbx.ready) {
            if (declined == (conv ?: "")) return notReady(step, command)
            step(SbxStep(SHELL, "等你点头", wait = true, cmd = command))
            val r = ask(SbxAsk("install", "这件事我想放到沙箱里做，要跑命令。沙箱还没装，现在装吗？"))
            if (r != "ok" || !Sbx.ready) { declined = conv ?: ""; return notReady(step, command) }
            fresh = true
        }
        if (Sbx.askFirst && !Sbx.allows(conv)) {
            step(SbxStep(SHELL, "等你点头", wait = true, cmd = command))
            when (ask(SbxAsk("command", (if (fresh) "沙箱装好了。" else "") + "我想在沙箱里跑这条命令：", command))) {
                "all" -> Sbx.allow(conv)
                "ok" -> {}
                else -> {
                    step(SbxStep(SHELL, "已拒绝", bad = true, cmd = command))
                    return err(SHELL, "permission_denied", "The user declined to run this command.", "Do not retry the same command. Continue without it or ask the user what they prefer.", failed = false)
                }
            }
        }
        val timeout = (if (a.has("timeout_seconds")) a.optInt("timeout_seconds", 900) else 900).coerceIn(1, 3600)
        val cwd = paths.cwd(a.optString("cwd"))
        val env = linkedMapOf("NO_COLOR" to "1", "CI" to "true", "PAGER" to "cat", "TERM" to "dumb", "LANG" to "C.UTF-8", "HOME" to "/root", "TMPDIR" to "/tmp", "TMP" to "/tmp", "TEMP" to "/tmp")
        step(SbxStep(SHELL, cmd = command))
        val before = withContext(Dispatchers.IO) { snapshot(paths) }
        val x = Sbx.exec(command, cwd, paths.binds(), env, timeout * 1000L)
        val changed = withContext(Dispatchers.IO) {
            val after = snapshot(paths)
            after.filter { (k, v) -> before[k] != v }.keys.sorted()
        }
        val o = JSONObject()
        var truncated = x.truncated
        var tail = ""
        if (x.stdout.toByteArray().size + x.stderr.toByteArray().size > INLINE) {
            // 太长：整份写进 /chat/outputs，给模型一头一尾
            val id = System.currentTimeMillis().toString(36) + (100..999).random()
            val f = File(paths.chat, "outputs/$id.txt")
            withContext(Dispatchers.IO) {
                f.parentFile?.mkdirs()
                f.writeText("=== stdout ===\n" + x.stdout + (if (x.stdout.isNotEmpty() && !x.stdout.endsWith("\n")) "\n" else "") + "=== stderr ===\n" + x.stderr)
            }
            o.put("stdout", headTail(x.stdout, PREVIEW)).put("stderr", headTail(x.stderr, PREVIEW)).put("output_file", "/chat/outputs/$id.txt")
            truncated = true
            tail = "\nFull output written to /chat/outputs/$id.txt; use read_file or grep to inspect it."
        } else o.put("stdout", x.stdout).put("stderr", x.stderr)
        o.put("exit_code", x.exit).put("duration_ms", x.ms).put("timed_out", x.timedOut).put("cancelled", false).put("interrupted", false)
        if (truncated) o.put("truncated", true)
        if (changed.isNotEmpty()) o.put("changed_files", JSONArray(changed.take(CHANGED_CAP)))
        if (changed.size > CHANGED_CAP) o.put("changed_files_truncated", true)
        val secs = String.format(java.util.Locale.US, "%.1fs", x.ms / 1000.0)
        val shown = (x.stdout.trimEnd() + (if (x.stderr.isBlank()) "" else (if (x.stdout.isBlank()) "" else "\n") + x.stderr.trimEnd()))
        step(SbxStep(
            SHELL, if (x.timedOut) "超时 · $secs" else "exit ${x.exit} · $secs", bad = x.timedOut || x.exit != 0, cmd = command, out = tailCut(shown, PREVIEW),
            files = changed.take(6).map { name(it) }, more = maxOf(0, changed.size - 6),
        ))
        return ToolOut(o.toString() + tail)
    }

    private fun notReady(step: (SbxStep) -> Unit, command: String): ToolOut {
        step(SbxStep(SHELL, "沙箱没装", bad = true, cmd = command))
        return err(
            SHELL, "environment_not_ready", "Sandbox environment is not installed; the user chose not to install it now.",
            "Do not call shell again in this reply. Tell the user this needs the sandbox, which they can install under 我的 › 功能 › 沙箱.", failed = false,
        )
    }

    private suspend fun read(a: JSONObject, paths: SbxPaths, vision: Boolean, step: (SbxStep) -> Unit): ToolOut {
        val path = a.optString("path").trim()
        if (path.isEmpty()) return err(READ, "invalid_arguments", "path is required")
        val r = withContext(Dispatchers.IO) {
            SbxFileTools(paths).read(path, if (a.has("offset")) a.optInt("offset") else null, if (a.has("limit")) a.optInt("limit") else null, SbxPaths.WORKSPACE)
        }
        if (r.image != null) return image(READ, r.image, r.model, vision, step)
        if (r.binary) {
            step(SbxStep(READ, name(r.model) + " · 二进制", files = listOf(name(r.model))))
            return ToolOut(JSONObject().put("binary", true).put("hex_preview", r.hex).toString())
        }
        val text = r.text.orEmpty()
        step(SbxStep(READ, name(r.model) + " · " + r.lines + " 行", files = listOf(name(r.model)), code = text.take(PREVIEW)))
        return ToolOut(if (r.nextOffset == null) text.ifEmpty { "(empty file)" } else text + "(more lines: use offset=${r.nextOffset})")
    }

    private suspend fun view(a: JSONObject, paths: SbxPaths, vision: Boolean, step: (SbxStep) -> Unit): ToolOut {
        val path = a.optString("path").trim()
        if (path.isEmpty()) return err(VIEW, "invalid_arguments", "path is required")
        if (path.startsWith("http://", true) || path.startsWith("https://", true)) {
            if (!vision) return err(VIEW, "image_unsupported", "The current model cannot view images.")
            val bytes = try { SentPics.fetch(path) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                step(SbxStep(VIEW, "没拿到", bad = true, out = e.message.orEmpty()))
                return err(VIEW, "image_failed", (e.message ?: "download failed").take(200))
            }
            val img = withContext(Dispatchers.IO) { shrink(bytes, "") } ?: return err(VIEW, "image_failed", "not a supported image")
            step(SbxStep(VIEW, path.substringAfterLast('/').substringBefore('?').take(40)))
            return ToolOut("Image from $path attached.", listOf(img))
        }
        val r = withContext(Dispatchers.IO) { paths.resolve(path) }
        if (!r.host.isFile) throw SbxFileError("file not found: ${r.model}")
        if (SbxFileTools.imageMime(r.host.name) == null) return err(VIEW, "image_failed", "not a supported image type: ${r.model}")
        return image(VIEW, r.host, r.model, vision, step)
    }

    private suspend fun image(tool: String, file: File, model: String, vision: Boolean, step: (SbxStep) -> Unit): ToolOut {
        step(SbxStep(tool, name(model), img = file.absolutePath))
        if (!vision) return err(tool, "image_unsupported", "The current model cannot view images. $model is an image file (${file.length()} bytes).")
        val img = withContext(Dispatchers.IO) { shrink(file.readBytes(), SbxFileTools.imageMime(file.name).orEmpty()) }
            ?: return err(tool, "image_failed", "cannot decode image: $model")
        return ToolOut("Image $model attached.", listOf(img))
    }

    /** 给模型看的图：长边不超过 1568；本来就不大的 PNG / JPEG / WebP 原样给，其余转成 JPEG。 */
    private fun shrink(bytes: ByteArray, mime: String): ToolImage? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val long = maxOf(o.outWidth, o.outHeight)
        if (long <= IMAGE_EDGE && bytes.size <= 1_500_000 && mime in setOf("image/png", "image/jpeg", "image/webp")) return ToolImage(mime, Base64.encodeToString(bytes, Base64.NO_WRAP))
        var sample = 1
        while (long / (sample * 2) >= IMAGE_EDGE) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val k = IMAGE_EDGE.toFloat() / maxOf(bmp.width, bmp.height)
        val fit = if (k < 1f) Bitmap.createScaledBitmap(bmp, maxOf(1, (bmp.width * k).toInt()), maxOf(1, (bmp.height * k).toInt()), true) else bmp
        val out = ByteArrayOutputStream()
        val png = fit.hasAlpha()
        fit.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 88, out)
        return ToolImage(if (png) "image/png" else "image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }

    private suspend fun write(a: JSONObject, paths: SbxPaths, step: (SbxStep) -> Unit): ToolOut {
        val path = a.optString("path").trim()
        if (path.isEmpty()) return err(WRITE, "invalid_arguments", "path is required")
        if (!a.has("content")) return err(WRITE, "invalid_arguments", "content is required")
        val content = a.optString("content")
        val w = withContext(Dispatchers.IO) { SbxFileTools(paths).write(path, content, SbxPaths.WORKSPACE) }
        step(SbxStep(WRITE, name(w.model) + " · " + w.lines + " 行", files = listOf(name(w.model)), code = content.take(PREVIEW)))
        return ToolOut(JSONObject().put("ok", true).put("path", w.model).put("bytes", w.bytes).put("created", w.created).toString())
    }

    private suspend fun edit(a: JSONObject, paths: SbxPaths, step: (SbxStep) -> Unit): ToolOut {
        val path = a.optString("path").trim()
        if (path.isEmpty()) return err(EDIT, "invalid_arguments", "path is required")
        if (!a.has("old_string") || !a.has("new_string")) return err(EDIT, "invalid_arguments", "old_string and new_string are required")
        val e = withContext(Dispatchers.IO) { SbxFileTools(paths).edit(path, a.optString("old_string"), a.optString("new_string"), a.optBoolean("replace_all"), SbxPaths.WORKSPACE) }
        step(SbxStep(EDIT, name(e.model) + " · +" + e.diff.added + " −" + e.diff.removed, files = listOf(name(e.model)), diff = e.diff.text))
        return ToolOut(JSONObject().put("ok", true).put("path", e.model).put("replacements", e.replacements).put("strategy", e.strategy).put("added", e.diff.added).put("removed", e.diff.removed).toString())
    }

    private suspend fun list(a: JSONObject, paths: SbxPaths, step: (SbxStep) -> Unit): ToolOut {
        val l = withContext(Dispatchers.IO) { SbxFileTools(paths).list(a.optString("path").trim().ifEmpty { SbxPaths.WORKSPACE }, if (a.has("depth")) a.optInt("depth", 1) else 1, SbxPaths.WORKSPACE) }
        val lines = l.entries.map { if (it.dir) it.path + "/" else it.path + "  " + it.size } + (if (l.truncated) listOf("... truncated") else emptyList())
        step(SbxStep(LIST, name(l.model).ifEmpty { "/" } + " · " + l.entries.size + " 项", files = l.entries.take(6).map { name(it.path) + (if (it.dir) "/" else "") }, more = maxOf(0, l.entries.size - 6)))
        return ToolOut(lines.joinToString("\n").ifEmpty { "(empty directory)" })
    }

    private suspend fun glob(a: JSONObject, paths: SbxPaths, step: (SbxStep) -> Unit): ToolOut {
        val pattern = a.optString("pattern").trim()
        if (pattern.isEmpty()) return err(GLOB, "invalid_arguments", "pattern is required")
        val g = withContext(Dispatchers.IO) { SbxFileTools(paths).glob(pattern, a.optString("path"), SbxPaths.WORKSPACE) }
        step(SbxStep(GLOB, pattern.take(24) + " · " + g.paths.size + " 个", files = g.paths.take(6).map { name(it) }, more = maxOf(0, g.paths.size - 6)))
        return ToolOut((g.paths + (if (g.truncated) listOf("... truncated") else emptyList())).joinToString("\n").ifEmpty { "(no matches)" })
    }

    private suspend fun grep(a: JSONObject, paths: SbxPaths, step: (SbxStep) -> Unit): ToolOut {
        val pattern = a.optString("pattern")
        if (pattern.isEmpty()) return err(GREP, "invalid_arguments", "pattern is required")
        val g = withContext(Dispatchers.IO) {
            SbxFileTools(paths).grep(pattern, a.optString("path"), a.optBoolean("ignore_case"), if (a.has("limit")) a.optInt("limit", SbxFileTools.GREP_LIMIT) else SbxFileTools.GREP_LIMIT, SbxPaths.WORKSPACE)
        }
        val lines = g.hits.map { it.path + ":" + it.line + ": " + it.text }
        step(SbxStep(GREP, pattern.take(24) + " · " + g.hits.size + " 处", out = lines.take(40).joinToString("\n").take(PREVIEW)))
        return ToolOut((lines + (if (g.truncated) listOf("... truncated") else emptyList())).joinToString("\n").ifEmpty { "(no matches)" })
    }

    /* ---------- 附件、改动 ---------- */

    /** 这段对话里对方发来的文件，复制一份摆进 /chat/attachments（不用硬链接：沙箱里改它不能动到你发的原件）。已经在的不动。 */
    private fun syncAttachments(paths: SbxPaths, refs: List<String>) {
        if (refs.isEmpty()) return
        val dir = File(paths.chat, "attachments").apply { mkdirs() }
        for (ref in refs.distinct()) {
            val src = runCatching { Attach.file(ref) }.getOrNull()?.takeIf { it.isFile } ?: continue
            val base = Attach.name(ref).replace('/', '_').ifEmpty { "file" }
            var dst = File(dir, base)
            var k = 2
            while (dst.exists() && dst.length() != src.length()) {
                dst = File(dir, base.substringBeforeLast('.', base) + " ($k)" + (if ('.' in base) "." + base.substringAfterLast('.') else ""))
                k++
            }
            if (dst.exists()) continue
            runCatching { src.copyTo(dst, overwrite = true) }
        }
    }

    /** /workspace 和 /chat 里每个文件的大小和改动时间：跑命令前后各记一次，一比就知道它动了哪些。 */
    private fun snapshot(paths: SbxPaths): Map<String, Long> {
        val out = HashMap<String, Long>()
        fun walk(dir: File) {
            for (f in dir.listFiles() ?: return) {
                if (out.size >= SNAP_CAP) return
                if (java.nio.file.Files.isSymbolicLink(f.toPath())) continue
                if (f.isDirectory) walk(f) else out[paths.toModel(f)] = f.length() * 31 + f.lastModified()
            }
        }
        walk(paths.workspace); walk(paths.chat)
        return out
    }

    /** send_image / send_file 里写的沙箱路径 → 手机上的文件；不是沙箱路径返回 null。 */
    fun hostFile(path: String): File? {
        val p = path.trim()
        if (SbxPaths.VOCAB.none { p == it || p.startsWith("$it/") }) return null
        return runCatching { Sbx.paths(Sbx.turn).resolve(p).host }.getOrNull()
    }
}
