package com.fuguang.lueying

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 单独导出 / 导入一位助理（原型 Lqt555doLUmf8tmrK2CD3R）。
 * 导出在助理列表的选择状态（垃圾桶左边朝上的箭头），存成「下载 / Amor / Amor-助理-名字-日期.fgly」；
 * 导入走「我的 → 备份 → 恢复」，同一个入口自己认是整份备份还是一位助理（[Backup.stage]）。
 *
 * 文件里：fgly.txt（第一行是 [MARK]）、assistant.json（她的一切设置、记忆、对话、约定、用到的世界书）、files/（对话里的照片、文件、作品，头像）。
 * 不带供应商密钥和网页登录，也不带她的自定义 Header（里面常是密钥）：这份文件可能会发给别人。
 * 和整份恢复不同，导入是当场放进内存再各自落盘，不用重启；只动她自己名下的，别的助理、全局记忆、已有的世界书不动。
 */
object OnePack {
    const val MARK = "Amor 助理备份 1"
    const val JSON = "assistant.json"
    /** 这份文件里允许放进 files/ 的几个地方；别的一概不收（文件可能是别人发来的）。 */
    private val TOPS = setOf("attach", "pics", "sent", "works", "novels")
    private const val AVATAR = "avatar.jpg"

    /** 刚导进来的那位（Persona.id）：助理列表里亮一下。 */
    var lit by mutableStateOf<String?>(null)

    /** 选中的那份里是谁。[here] 这台手机上已经有她。 */
    class Info(val id: String, val name: String, val sub: String, val here: Boolean, internal val root: JSONObject)

    /** 一位助理的全部：[meta] 是除对话以外的，[avatar] 头像原始字节。 */
    internal class Bundle(val meta: JSONObject, val convs: List<Conv>, val avatar: ByteArray?)

    /** 撤销要用的：[old] 换掉之前的她（null = 原来没有，撤销就是拿走）；[books]、[cards] 是这次新加进来的世界书、指令卡。 */
    class Undo internal constructor(internal val id: String, val name: String, internal val old: Bundle?, internal val books: List<String>, internal val cards: List<String>) { val swapped: Boolean get() = old != null }

    private val store: ConvStore get() = Chats.current?.history ?: error("对话记录还没读好")

    /** 她是不是正在回答（手上的、后台的、群聊里轮到的）：这时候换掉她，那句话会写回旧的对话。 */
    private fun busy(id: String): Boolean = (Chats.running.values + listOfNotNull(Chats.current)).any { it.busy && (it.turnWho == id || store.get(it.convId)?.who == id) }

    /* ---------- 收拢、放回 ---------- */

    /** [out] 给文件用的：不带自定义 Header，全局记忆里她看得见的也带上（换手机时她还记得）。 */
    private fun gather(p: Persona, out: Boolean): Bundle {
        val convs = store.of(p.id).filter { it.msgs.isNotEmpty() }
        val ids = convs.mapTo(HashSet()) { it.id }
        val ext = AssistantExt.json(p.id)
        val picks = WorldBooks.picksOf(ids)
        val books = HashSet<String>().apply {
            ext.optJSONArray("worldBooks")?.let { addAll(strings(it)) }
            picks.keys().forEach { k -> picks.optJSONArray(k)?.let { addAll(strings(it)) } }
        }
        val cardPicks = Injections.picksOf(ids)
        val cards = HashSet(Injections.pickedBy(p.id)).apply { cardPicks.keys().forEach { k -> cardPicks.optJSONArray(k)?.let { addAll(strings(it)) } } }
        if (out) ext.remove("headers")
        val k = if (out) MemK.visible(p.id, archived = true) else MemK.items.filter { !it.global && it.aid == p.id }
        val meta = JSONObject().put("persona", Memory.json(p)).put("ext", ext)
            .put("tags", JSONArray(p.items.map { it.kind }.filter { it.startsWith("t:") }.map { it.removePrefix("t:") }.distinct()))
            .put("k", JSONArray(k.map { MemK.entryJson(it) })).put("progress", MemK.progress(ids))
            .put("seen", JSONObject(Memory.seen.filterKeys { it in ids } as Map<*, *>))
            .put("cuts", CtxCut.cutsOf(ids)).put("groups", Groups.jsonOf(ids)).put("skills", ConvSkills.picksOf(ids))
            .put("bookPicks", picks).put("books", JSONArray(WorldBooks.books.filter { it.id in books }.map { it.toJson() }))
            .put("cardPicks", cardPicks).put("cardsOn", JSONArray(Injections.pickedBy(p.id)))
            .put("cards", JSONArray(Injections.items.filter { it.id in cards }.map { it.json() }))
            .put("pacts", JSONArray(Pacts.of(p.id).map { Pacts.json(it) }))
        MemSets.json(p.id)?.let { meta.put("set", it) }
        return Bundle(meta, convs, Avatars.bytes(p.id))
    }

    /** 把 [b] 放成 [id] 这位：原来名下的整个换掉，没有就新添。返回这次新加的世界书、指令卡。 */
    private fun place(b: Bundle, id: String): Pair<List<String>, List<String>> {
        val m = b.meta
        val hist = store
        // 手上正开着她的对话：先退出来，免得旧内容又存回去
        Chats.current?.let { c -> if (c.convId != null && hist.get(c.convId)?.who == id) c.reset() }
        val books = objects(m, "books").map { WorldBook.fromJson(it) }.filter { WorldBooks.get(it.id) == null }
        books.forEach { WorldBooks.put(it) }
        val cards = objects(m, "cards").map { Injection.of(it) }.filter { c -> Injections.items.none { it.id == c.id } }
        cards.forEach { Injections.put(it) }
        m.optJSONArray("tags")?.let { t -> strings(t).forEach { if (it !in Memory.tags) Memory.tags += it } }
        m.optJSONObject("seen")?.let { s -> s.keys().forEach { k -> Memory.seen[k] = s.optInt(k) } }
        MemSets.put(id, m.optJSONObject("set"))
        Memory.place(Memory.of(m.getJSONObject("persona")))
        val ext = JSONObject(m.optJSONObject("ext")?.toString() ?: "{}")
        // 文件里没带 Header：这台手机上她原来有的留着
        if (!ext.has("headers")) AssistantExt.json(id).optJSONArray("headers")?.let { ext.put("headers", it) }
        AssistantExt.put(id, ext)
        // 全局记忆：这台手机上有一样的就不管，没有的只记在她名下，不动别的助理
        val known = MemK.items.filter { it.global }.mapTo(HashSet()) { it.content }
        MemK.swapOwn(id, objects(m, "k").mapNotNull { MemK.entryOf(it) }.filter { !it.global || it.content !in known }.map { it.copy(scope = "assistant", aid = id) })
        m.optJSONObject("progress")?.let { MemK.putProgress(it) }
        hist.swapOwn(id, b.convs)
        m.optJSONObject("cuts")?.let { CtxCut.putCuts(it) }
        m.optJSONObject("groups")?.let { Groups.put(it) }
        m.optJSONObject("skills")?.let { ConvSkills.putPicks(it) }
        m.optJSONObject("bookPicks")?.let { WorldBooks.putPicks(it) }
        m.optJSONObject("cardPicks")?.let { Injections.putPicks(it) }
        Injections.pickFor(id, m.optJSONArray("cardsOn")?.let { strings(it) }.orEmpty())
        Pacts.swapOwn(id, objects(m, "pacts"))
        Avatars.put(id, b.avatar)
        return books.map { it.id } to cards.map { it.id }
    }

    /* ---------- 导出 ---------- */

    /** 导出这几位，一位一个文件。step：0 对话和记忆写好了，1 照片和作品写好了。 */
    suspend fun export(ctx: Context, who: List<Persona>, step: suspend (Int) -> Unit): List<Backup.Result> {
        val packs = who.map { it.name to gather(it, true) }
        val stamp = SimpleDateFormat("MMdd-HHmm", Locale.CHINA).format(Date())
        val used = HashSet<String>()
        val done = mutableListOf<Backup.Result>()
        try {
            packs.forEachIndexed { i, (name, b) ->
                val last = i == packs.lastIndex
                done += withContext(Dispatchers.IO) { write(ctx, fileName(name, stamp, used), b) { s -> if (last) step(s) } }
            }
        } catch (e: Throwable) {
            // 几位里有一位没成：已经存好的也撤掉，不留半套
            done.forEach { r -> runCatching { ctx.contentResolver.delete(r.uri, null, null) } }
            throw e
        }
        return done
    }

    /** 文件名：名字里不能当文件名的字去掉；同一批里撞名的加序号。 */
    internal fun fileName(name: String, stamp: String, used: MutableSet<String>): String {
        val base = name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(24).ifEmpty { "未命名" }
        var n = base; var k = 2
        while (!used.add(n)) n = "$base ${k++}"
        return "Amor-助理-$n-$stamp.fgly"
    }

    private suspend fun write(ctx: Context, name: String, b: Bundle, step: suspend (Int) -> Unit): Backup.Result {
        val files = files(ctx, b)
        val need = files.sumOf { it.second.length() } + 4_000_000L
        val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        if (free < need) throw Backup.NoRoom(need - free)
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + Backup.FOLDER)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }) ?: error("下载文件夹打不开")
        try {
            resolver.openOutputStream(uri)!!.use { os ->
                ZipOutputStream(os.buffered(1 shl 16)).use { z ->
                    z.putNextEntry(ZipEntry("fgly.txt"))
                    z.write("$MARK\n${System.currentTimeMillis()}\n".toByteArray())
                    z.closeEntry()
                    z.putNextEntry(ZipEntry(JSON))
                    val root = JSONObject().put("meta", b.meta).put("convs", JSONArray(b.convs.map { ConvStore.json(it) }))
                    z.write(root.toString().toByteArray())
                    z.closeEntry()
                    step(0)
                    b.avatar?.let { z.putNextEntry(ZipEntry("files/$AVATAR")); z.write(it); z.closeEntry() }
                    files.forEach { (n, f) -> z.putNextEntry(ZipEntry("files/$n")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
                    step(1)
                }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
        val bytes = resolver.query(uri, arrayOf(MediaStore.Downloads.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else need } ?: need
        return Backup.Result(uri, name, bytes)
    }

    /** 对话里用到的文件：（files/ 下的相对路径，文件）。 */
    private fun files(ctx: Context, b: Bundle): List<Pair<String, File>> {
        val root = ctx.filesDir
        val out = LinkedHashMap<String, File>()
        fun add(f: File) { if (f.isFile) out[f.relativeTo(root).path] = f }
        val msgs = b.convs.flatMap { it.msgs }
        folders(msgs).forEach { d -> File(root, d).listFiles()?.forEach { add(it) } }
        val works = msgs.flatMapTo(HashSet()) { m -> m.works.filter { ':' !in it && '/' !in it } }
        if (works.isNotEmpty()) {
            val media = Regex("https://work\\.fuguang\\.local/media/([A-Za-z0-9._-]+)")
            File(root, "works").listFiles()?.filter { it.isFile && it.name.substringBefore('.') in works }?.forEach { f ->
                add(f)
                if (f.extension == "json" || f.extension == "html") runCatching { f.readText() }.getOrNull()?.let { t ->
                    media.findAll(t).forEach { add(File(root, "works/media/" + it.groupValues[1])) }
                }
            }
            works.forEach { id -> Works.artworkPng(id)?.let { add(it) } }
        }
        objects(b.meta, "books").map { it.optString("id") }.filter { Regex("[A-Za-z0-9_-]+").matches(it) }.forEach { add(File(root, "novels/$it.txt")) }
        return out.map { it.key to it.value }
    }

    /** 你发的照片文件、她发的图、她发的文件各在哪个文件夹（files/ 下的相对路径）。 */
    internal fun folders(msgs: List<ChatMsg>): Set<String> {
        val out = LinkedHashSet<String>()
        fun add(top: String, ref: String) { val d = ref.substringBefore('/', ""); if (d.isNotEmpty() && d != "." && d != "..") out += "$top/$d" }
        msgs.forEach { m ->
            m.files.forEach { add("attach", it) }
            m.imgs.filter { it.startsWith(SentPics.PREFIX) }.forEach { add("pics", it.removePrefix(SentPics.PREFIX)) }
            m.works.filter { it.startsWith(SentFiles.PREFIX) }.forEach { add("sent", it.removePrefix(SentFiles.PREFIX)) }
        }
        return out
    }

    fun share(ctx: Context, list: List<Backup.Result>) {
        if (list.size == 1) { Backup.share(ctx, list[0]); return }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/octet-stream"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(list.map { it.uri }))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "发给…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /* ---------- 导入 ---------- */

    /** 暂存目录里那份是谁（[Backup.stage] 解开以后调）。 */
    internal fun peek(dir: File): Info {
        val root = JSONObject(File(dir, JSON).readText())
        val p = root.getJSONObject("meta").getJSONObject("persona")
        val chats = p.optInt("chats")
        val sub = listOfNotNull(if (p.optBoolean("on", true)) "记得 ${p.optJSONArray("m")?.length() ?: 0} 件事" else "记忆已关", if (chats > 0) "聊过 $chats 次" else null).joinToString(" · ")
        val id = p.getString("id")
        // 编号会拿去当头像的文件名
        if (!Regex("[A-Za-z0-9_-]+").matches(id)) throw Backup.NotBackup()
        return Info(id, p.optString("name", "Amor"), sub, Memory.get(id) != null, root)
    }

    /** 放进来。[both] 她还在，两个都留：新的一份换新编号、名字加 2，约定不再带一份（不然到点发两遍）。step：0 照片和作品放好了。 */
    suspend fun bring(ctx: Context, info: Info, both: Boolean, step: suspend (Int) -> Unit): Undo {
        val hist = store
        if (!both && busy(info.id)) error("${info.name} 正在回答，等她说完")
        val now = System.currentTimeMillis()
        val id = if (both) "$now-p" else info.id
        // 对话编号撞上别人名下的（或者要多留一份）就换新的；跟着编号走的那些表一起换
        val taken = hist.all.filter { it.who != id }.mapTo(HashSet()) { it.id }
        val names = Memory.all.mapTo(HashSet()) { it.name }
        val dir = File(Backup.stageDir(ctx), "files")
        val b = withContext(Dispatchers.IO) {
            TOPS.forEach { top ->
                val from = File(dir, top)
                from.walkTopDown().filter { it.isFile }.toList().forEach { f ->
                    val to = File(ctx.filesDir, f.relativeTo(dir).path)
                    // 同名的已经在了就是同一份，不盖
                    if (!to.exists()) { to.parentFile?.mkdirs(); if (!f.renameTo(to)) f.copyTo(to) }
                }
            }
            val swap = HashMap<String, String>()
            if (both) swap[info.id] = id
            val convs = info.root.optJSONArray("convs") ?: JSONArray()
            for (i in 0 until convs.length()) { val c = convs.getJSONObject(i).getString("id"); if (both || c in taken) swap[c] = "$now$i" }
            val root = if (swap.isEmpty()) info.root else remap(info.root, swap) as JSONObject
            val meta = root.getJSONObject("meta")
            if (both) {
                meta.getJSONObject("persona").put("name", freeName(info.name, names))
                meta.remove("pacts")
            }
            val list = root.optJSONArray("convs")?.let { a -> List(a.length()) { ConvStore.read(a.getJSONObject(it)).copy(who = id) } }.orEmpty().filter { it.msgs.isNotEmpty() }
            Bundle(meta, list, File(dir, AVATAR).takeIf { it.isFile }?.readBytes())
        }
        step(0)
        if (!both && busy(info.id)) error("${info.name} 正在回答，等她说完")
        val old = Memory.get(id)?.let { gather(it, false) }
        try {
            val (books, cards) = place(b, id)
            Backup.discard(ctx)
            return Undo(id, Memory.get(id)?.name ?: info.name, old, books, cards)
        } catch (e: Exception) {
            // 放到一半出错：退回原来的样子
            runCatching { if (old != null) place(old, id) else if (Memory.get(id) != null) take(id) }
            throw e
        }
    }

    /** 撤销导入：换掉的换回来，新添的拿走。 */
    fun undo(u: Undo) {
        if (busy(u.id)) error("${u.name} 正在回答，等她说完")
        if (u.old != null) place(u.old, u.id) else take(u.id)
        u.books.forEach { WorldBooks.remove(it) }
        u.cards.forEach { Injections.remove(it) }
    }

    /** 把一位连同她名下的整个拿走。 */
    private fun take(id: String) {
        Chats.current?.let { c -> if (c.convId != null && store.get(c.convId)?.who == id) c.reset() }
        store.swapOwn(id, emptyList())
        Pacts.swapOwn(id, emptyList())
        Memory.get(id)?.let { Memory.delete(it) }
        AssistantExt.put(id, null)
        MemSets.put(id, null)
        MemK.swapOwn(id, emptyList())
        Injections.pickFor(id, emptyList())
        Avatars.put(id, null)
    }

    internal fun freeName(name: String, used: Set<String>): String { var k = 2; while ("$name $k" in used) k++; return "$name $k" }

    /** 整棵 JSON 里，正好等于某个旧编号的键和值换成新的；别的字不动。 */
    internal fun remap(v: Any?, m: Map<String, String>): Any? = when (v) {
        is JSONObject -> JSONObject().also { n -> v.keys().forEach { k -> n.put(m[k] ?: k, remap(v.get(k), m)) } }
        is JSONArray -> JSONArray().also { n -> for (i in 0 until v.length()) n.put(remap(v.get(i), m)) }
        is String -> m[v] ?: v
        else -> v
    }

    private fun strings(a: JSONArray): List<String> = (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
    private fun objects(o: JSONObject, k: String): List<JSONObject> = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()

    /** 没做成时给诊断框的整段。 */
    fun diag(what: String, e: Throwable): String =
        "$what\n${e.javaClass.simpleName}：${e.message.orEmpty()}\n" + e.stackTrace.filter { it.className.startsWith("com.fuguang") }.take(4).joinToString("\n") { "${it.fileName}:${it.lineNumber} ${it.methodName}" } + "\n" + MemK.env()
}
