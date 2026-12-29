package com.fuguang.lueying

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * 剪贴板互通。安卓 10 起后台的应用读不到剪贴板，shell 身份可以，所以读靠授权进程里单跑的一个小东西（DuoShell clip），
 * 它一有新的就往外说一行；写不受这个限制，收到的由 Amor 直接放进剪贴板。
 * 应用标成敏感的（密码管理器、验证码键盘）默认不传。
 */
internal object AdbClip {
    @Volatile private var pipe: DuoPipe? = null
    @Volatile private var run = 0
    /** 给人看的状态。 */
    @Volatile var state = "没开"
        private set
    @Volatile private var ready = false
    /** 刚从另一台来的那句：放进剪贴板时系统也会通知一声，不能再传回去。 */
    @Volatile private var echo = ""
    private val main = Handler(Looper.getMainLooper())

    var pics: Boolean get() = Duo.get("adb-clip-pic").isNotEmpty(); set(v) = Duo.put("adb-clip-pic", if (v) "1" else "")
    var secrets: Boolean get() = Duo.get("adb-clip-key").isNotEmpty(); set(v) = Duo.put("adb-clip-key", if (v) "1" else "")

    private fun mark(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

    @Synchronized fun start() {
        if (pipe != null || state == "正在接") return
        val my = ++run; state = "正在接"; ready = false
        thread(name = "adb-clip") {
            var miss = 0
            while (my == run) {
                try {
                    if (!Adb.ensure()) throw IOException(Adb.note.ifEmpty { "还没授权" })
                    val p = DuoSh.open("shell:pkill -f '^amor_clip'; exec env CLASSPATH='${Adb.ctx.applicationInfo.sourceDir}' app_process /system/bin --nice-name=amor_clip ${DuoShell::class.java.name} clip")
                    pipe = p
                    if (my != run) { p.close(); break }
                    while (true) { val l = line(p) ?: break; if (my == run) hear(l) }
                    throw IOException("读剪贴板的那个退了")
                } catch (e: Exception) { if (my == run) { state = DuoHost.raw(e); if (miss == 0) Adb.log("剪贴板：" + state) } }
                pipe?.close(); pipe = null; ready = false
                if (my == run) Thread.sleep(minOf(60_000L, 2000L shl minOf(miss++, 5)))
            }
        }
    }

    @Synchronized fun stop() { run++; state = "没开"; ready = false; val p = pipe; pipe = null; thread(name = "adb-clip-end") { p?.close(); if (DuoGate.ready) runCatching { DuoSh.shell("pkill -f '^amor_clip'") } } }

    /** 刚开起来时等它说好了没有。返回空的是能读到。 */
    fun wait(): String { repeat(60) { if (ready) return ""; Thread.sleep(150) }; return if (state == "正在接") "没读到剪贴板" else state }

    /** 一行可能很长（一大段字），不能用 Duo.line 的 64 KB。 */
    private fun line(p: DuoPipe): String? {
        val b = java.io.ByteArrayOutputStream()
        while (true) { val c = p.input.read(); if (c < 0) return null; if (c == 10) return b.toString("UTF-8"); if (b.size() < 2_000_000) b.write(c) }
    }

    private fun hear(l: String) {
        val key = l.startsWith("!"); val s = l.removePrefix("!")
        when {
            s == "ok" -> { ready = true; state = "能读到" }
            s.startsWith("T ") -> {
                val t = String(Base64.decode(s.drop(2), Base64.NO_WRAP))
                if (t.isEmpty() || mark(t.toByteArray()) == echo) return
                if (key && !secrets) return
                // 头一行最多 64 KB，太长的一大篇不传
                if (t.toByteArray().size > 40_000) return Adb.log("剪贴板里的字太长，没传")
                push { AdbLink.call(JSONObject().put("op", "clip").put("t", t), 12_000).let { if (!it.optBoolean("on")) throw IOException("${AdbLink.peer}那边没开互通") } }
            }
            s.startsWith("I ") -> {
                if (!pics || key && !secrets) return
                val type = s.drop(2).ifBlank { "image/png" }
                push {
                    val f = File(Adb.ctx.cacheDir, "share/clip-out").apply { parentFile?.mkdirs() }
                    AdbFiles.pull(TEMP, f)
                    if (f.length() !in 1..30_000_000 || mark(f.readBytes()) == echo) return@push
                    AdbSend.put(AdbSend.Src("剪贴板." + type.substringAfter('/').take(5), f.length(), 0) { at -> f.inputStream().also { it.skip(at) } }, true) {}
                }
            }
            else -> { Adb.log("剪贴板：$s"); state = s.take(60) }
        }
    }
    const val TEMP = "/data/local/tmp/amor_clip.img"

    @Volatile private var turn = 0
    /** 排队传，只管先后。不能借 [start]、[stop] 那把锁：传一次要等另一台十几秒，界面上开关剪贴板就跟着卡住。 */
    private val going = Any()
    /** 传过去。中途又复制了新的，旧的就不传了。 */
    private fun push(f: () -> Unit) { val my = ++turn; thread(name = "adb-clip-go") { synchronized(going) { if (my == turn) runCatching(f).onFailure { Adb.log("剪贴板没传过去：" + DuoHost.raw(it)) } } } }

    private fun put(c: ClipData) = main.post { runCatching { (Adb.ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(c) }.onFailure { Adb.log("剪贴板没放进去：" + DuoHost.raw(it)) } }
    /** 最近从另一台收到的那句有多长，诊断用。 */
    @Volatile var last = "还没收到"
        private set
    fun take(t: String) { last = "收到 ${t.length} 个字"; echo = mark(t.toByteArray()); put(ClipData.newPlainText("", t)) }
    fun take(f: File, type: String) { echo = mark(f.readBytes()); put(ClipData(android.content.ClipDescription("图片", arrayOf(type)), ClipData.Item(FileProvider.getUriForFile(Adb.ctx, Adb.ctx.packageName + ".files", f)))) }
}
