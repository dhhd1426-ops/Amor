package com.fuguang.lueying

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.security.MessageDigest

/**
 * 两台之间扔文件，原样传，两个方向一样：谁发都先说名字和大小，收的那边回「收到哪了」，从那儿接着传，最后对一遍 sha256，对不上就扔掉。
 * 收到的存进「下载/双机互联」。断了留着半截，再传同一个就接上，隔了重启也行。
 */
internal object AdbSend {
    /** 要发的东西。[at] 是改动时间，和名字、大小一起认是不是同一个。[from] 给一个位置，从那儿开始读。 */
    class Src(val name: String, val len: Long, val at: Long, val from: (Long) -> InputStream) { val id: String get() = hash("$name|$len|$at".toByteArray()).take(32) }

    private fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).hex()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun sum(i: InputStream): String { val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(256 * 1024); i.use { while (true) { val n = it.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().hex() }

    /** 这台上的一个文件，走 shell 读。 */
    fun local(p: String): Src {
        if (!AdbFiles.ok(p)) throw IOException("这个地方不能动")
        val q = AdbRules.quote(p); val s = Adb.sh("stat -c '%s|%Y' $q").out.split('|')
        val len = s[0].toLongOrNull() ?: throw IOException("文件不在了")
        return Src(p.substringAfterLast('/'), len, s.getOrNull(1)?.toLongOrNull() ?: 0) { at ->
            val pipe = DuoSh.open("shell:" + if (at > 0) "tail -c +${at + 1} $q" else "cat $q")
            object : java.io.FilterInputStream(pipe.input) { override fun close() { pipe.close() } }
        }
    }

    /** 从系统的选文件那页挑来的。 */
    fun picked(ctx: Context, u: Uri): Src {
        var n = "文件"; var len = -1L
        ctx.contentResolver.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) {
            c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME).let { if (it >= 0) n = c.getString(it) ?: n }
            c.getColumnIndex(android.provider.OpenableColumns.SIZE).let { if (it >= 0 && !c.isNull(it)) len = c.getLong(it) }
        } }
        if (len < 0) len = ctx.contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length } ?: -1
        if (len < 0) throw IOException("不知道它多大，传不了")
        return Src(n, len, u.toString().hashCode().toLong()) { at ->
            val i = ctx.contentResolver.openInputStream(u) ?: throw IOException("打不开这个文件")
            var left = at; while (left > 0) { val k = i.skip(left); if (k <= 0) { if (i.read() < 0) break; left -= 1 } else left -= k }; i
        }
    }

    private fun flow(i: InputStream, o: java.io.OutputStream, at: Long, len: Long, tick: (Float) -> Unit) {
        val b = ByteArray(64 * 1024); var n = at; var last = -1f
        while (n < len) { val k = i.read(b, 0, minOf(len - n, b.size.toLong()).toInt()); if (k < 0) throw IOException("传到一半断了"); o.write(b, 0, k); n += k; (n.toFloat() / len).let { if (it - last >= .004f || it == 1f) { last = it; tick(it) } } }
        o.flush()
    }
    private fun say(s: Socket, o: JSONObject) = s.getOutputStream().run { write((o.toString() + "\n").toByteArray()); flush() }
    private fun hear(s: Socket) = JSONObject(Duo.line(s.getInputStream()) ?: throw IOException("传到一半断了")).also { if (it.has("err")) throw IOException(it.getString("err")) }

    // ---- 自己这头要传 ----

    /** 发给另一台。 */
    fun put(f: Src, clip: Boolean = false, tick: (Float) -> Unit) = AdbLink.reach(JSONObject().put("op", "put").put("name", f.name).put("len", f.len).put("id", f.id).put("clip", clip)).use { s -> s.soTimeout = 30_000; out(s, f, tick) }
    private fun out(s: Socket, f: Src, tick: (Float) -> Unit) {
        val at = hear(s).getLong("at")
        f.from(at).use { flow(it, s.getOutputStream(), at, f.len, tick) }
        // 对一遍要把整个文件再读一次，大的要一会儿
        s.soTimeout = 180_000
        say(s, JSONObject().put("sha", sum(f.from(0)))); hear(s)
    }

    /** 从另一台拿过来，存进「下载/双机互联」。 */
    fun get(path: String, tick: (Float) -> Unit) = AdbLink.reach(JSONObject().put("op", "get").put("path", path)).use { s ->
        s.soTimeout = 30_000; val h = hear(s); box(s, h.getString("name"), h.getLong("len"), h.getString("id"), tick)
    }
    /** 只是拿来看一眼，不存。 */
    fun fetch(path: String, to: File) = AdbLink.reach(JSONObject().put("op", "get").put("path", path)).use { s ->
        s.soTimeout = 30_000; val h = hear(s); say(s, JSONObject().put("at", 0)); to.outputStream().use { flow(s.getInputStream(), it, 0, h.getLong("len")) {} }
        s.soTimeout = 180_000; hear(s); say(s, JSONObject().put("ok", true))
    }

    // ---- 另一台要传（AdbLink.serve 叫） ----

    fun give(c: Socket, o: JSONObject, say: (JSONObject) -> Unit) { val f = local(o.optString("path")); say(JSONObject().put("name", f.name).put("len", f.len).put("id", f.id)); c.soTimeout = 30_000; out(c, f) {} }
    fun take(ctx: Context, c: Socket, o: JSONObject, say: (JSONObject) -> Unit) {
        val n = o.optString("name"); val len = o.optLong("len")
        if (!o.optBoolean("clip")) return box(c, n, len, o.optString("id")) {}
        if (len !in 1..30_000_000) return say(JSONObject().put("err", "这张图太大"))
        val f = File(ctx.cacheDir, "share/clip-in.${n.substringAfterLast('.', "png").filter { it.isLetterOrDigit() }.take(5)}").apply { parentFile?.mkdirs() }
        say(JSONObject().put("at", 0)); f.outputStream().use { flow(c.getInputStream(), it, 0, len) {} }; hear(c)
        AdbClip.take(f, AdbFiles.mime(f.name)); say(JSONObject().put("ok", true))
    }

    private val lock = Any()
    /** 收下来。 */
    private fun box(s: Socket, name: String, len: Long, id: String, tick: (Float) -> Unit) {
        require(Regex("[0-9a-f]{32}").matches(id) && len >= 0) { "这个文件收不了" }
        val r = Adb.ctx.contentResolver; val key = "adb-part-$id"
        synchronized(lock) {
            fun size(u: Uri) = runCatching { r.openFileDescriptor(u, "r")?.use { it.statSize } }.getOrNull()
            var u = Duo.get(key).takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }?.takeIf { x -> size(x).let { it != null && it <= len } }
            if (u == null) {
                if (android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes < len + 200_000_000) throw IOException("${Duo.brand.ifEmpty { "那台" }}空间不够了")
                u = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name.map { if (it in "/\\:*?\"<>|" || it < ' ') '_' else it }.joinToString("").takeLast(120).ifBlank { "文件" })
                    put(MediaStore.Downloads.MIME_TYPE, AdbFiles.mime(name)); put(MediaStore.Downloads.RELATIVE_PATH, "Download/双机互联"); put(MediaStore.Downloads.IS_PENDING, 1)
                }) ?: throw IOException("「下载」里存不进去")
                Duo.put(key, u.toString())
            }
            val at = size(u) ?: 0
            say(s, JSONObject().put("at", at)); tick(if (len == 0L) 1f else at.toFloat() / len)
            (r.openFileDescriptor(u, "rw") ?: throw IOException("「下载」里存不进去")).use { f -> FileOutputStream(f.fileDescriptor).use { o -> o.channel.position(at); runCatching { flow(s.getInputStream(), o, at, len, tick) }.onFailure { Adb.log("收「$name」从 $at 接，停在 ${runCatching { o.channel.position() }.getOrDefault(-1)}，共 $len：${DuoHost.raw(it)}"); throw it } } }
            s.soTimeout = 180_000
            val want = hear(s).getString("sha")
            Duo.put(key, "")
            if (sum(r.openInputStream(u) ?: throw IOException("读不回来")) != want) { runCatching { r.delete(u, null, null) }; say(s, JSONObject().put("err", "传过来的和原来的不一样，没留")); throw IOException("传过来的和原来的不一样，没留") }
            r.update(u, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            say(s, JSONObject().put("ok", true))
        }
    }
}
