package com.fuguang.lueying

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Base64
import io.github.muntashirakon.adb.AdbStream
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** 一条通到 shell 那边的口子：命令的输出，或者 scrcpy-server 的本地口。 */
internal class DuoPipe(val input: InputStream, val output: OutputStream, private val end: Closeable) : Closeable {
    override fun close() { runCatching { end.close() } }
}

/** 主机这头：等 [DuoShell] 那个常驻小进程连进来，要它开口子。只听本机，两边互验口令。 */
internal object DuoGate {
    /** 小进程起不来时，原因在这里。 */
    const val LOG = "/data/local/tmp/amor_shell.log"

    private var server: ServerSocket? = null
    @Volatile private var ctl: Socket? = null
    private val waits = ConcurrentHashMap<String, ArrayBlockingQueue<Any>>()
    private val ids = AtomicInteger()

    val ready: Boolean get() = ctl != null
    private val key: String get() = Duo.get("gate-key").ifEmpty { (DuoShell.nonce() + DuoShell.nonce()).also { Duo.put("gate-key", it) } }

    /** 端口记着：Amor 重启后还用同一个，那边才找得回来。 */
    @Synchronized fun start(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val home = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val old = Duo.get("gate-port").toIntOrNull() ?: 0
        val s = runCatching { ServerSocket(old, 20, home) }.getOrElse { ServerSocket(0, 20, home) }
        server = s; Duo.put("gate-port", s.localPort.toString())
        thread(name = "duo-gate") {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: continue
                thread(name = "duo-gate-in") { runCatching { greet(c) }.onFailure { runCatching { c.close() } } }
            }
        }
        return s.localPort
    }

    private fun greet(c: Socket) {
        c.soTimeout = 5000; c.tcpNoDelay = true
        val hi = DuoShell.line(c.getInputStream())?.split(" ").orEmpty()
        if (hi.size != 3 || hi[0] != DuoShell.HELLO) return c.close()
        val k = key.toByteArray(); val mine = DuoShell.nonce()
        c.getOutputStream().apply { write((DuoShell.sign(k, "host" + hi[1] + hi[2]) + " " + mine + "\n").toByteArray()); flush() }
        val r = DuoShell.line(c.getInputStream()) ?: return c.close()
        if (!DuoShell.same(r, DuoShell.sign(k, "shell" + hi[1] + mine))) return c.close()
        c.soTimeout = 0
        if (hi[1].startsWith("data:")) { if (waits.remove(hi[1].drop(5))?.offer(c) != true) c.close(); return }
        // 新来的顶掉旧的，旧的叫它退
        synchronized(this) { ctl?.let { old -> runCatching { say(old, "quit"); old.close() } }; ctl = c }
        try {
            while (true) {
                val p = (DuoShell.line(c.getInputStream()) ?: break).split(" ")
                if (p[0] == "fail" && p.size == 3) waits.remove(p[1])?.offer(String(Base64.decode(p[2], Base64.NO_WRAP)))
            }
        } finally {
            synchronized(this) { if (ctl === c) ctl = null }
            runCatching { c.close() }
        }
    }

    private fun say(c: Socket, s: String) = synchronized(c) { c.getOutputStream().apply { write((s + "\n").toByteArray()); flush() } }

    fun open(what: String): DuoPipe {
        val c = ctl ?: throw IOException("授权通道断了")
        val id = ids.incrementAndGet().toString(); val q = ArrayBlockingQueue<Any>(1)
        waits[id] = q
        try {
            say(c, "open $id " + Base64.encodeToString(what.toByteArray(), Base64.NO_WRAP))
            val s = when (val r = q.poll(10, TimeUnit.SECONDS)) { is Socket -> r; null -> throw IOException("授权通道没有应答"); else -> throw ConnectException(r.toString()) }
            return DuoPipe(s.getInputStream(), s.getOutputStream(), s)
        } finally { waits.remove(id) }
    }

    fun quit() { val c = ctl ?: return; runCatching { say(c, "quit"); c.close() } }

    @Volatile private var booted = 0L
    /** 刚叫过它起来，还在启动：多等一会儿。平时只等它每秒一次的重连。 */
    val patience: Long get() = if (System.currentTimeMillis() - booted < 15_000) 10_000 else 1500

    /**
     * 在 shell 里跑这句，把常驻小进程拉起来。无线调试和数据线都用它。
     * adb 的 shell: 是带终端的，命令一结束就给整组发 HUP，nohup 往往还没来得及生效，所以外层先屏蔽。
     */
    fun boot(ctx: Context): String = "trap '' HUP; nohup setsid env CLASSPATH='${ctx.applicationInfo.sourceDir}' AMOR_K=$key app_process /system/bin --nice-name=amor_shell ${DuoShell::class.java.name} ${start()} </dev/null >$LOG 2>&1 & echo ok".also { booted = System.currentTimeMillis() }

    fun await(ms: Long): Boolean { val end = System.currentTimeMillis() + ms; while (!ready && System.currentTimeMillis() < end) Thread.sleep(80); return ready }
}

/** 主机要 shell 权限都走这里：常驻小进程在就用它，不在就用无线调试现拉。 */
internal object DuoSh {
    @Synchronized fun ensure(ctx: Context) {
        DuoGate.start()
        // Amor 刚重启：小进程每秒来连一次，等它一下
        if (!DuoGate.await(DuoGate.patience)) {
            if (!Duo.granted) throw IOException("这台重启过或还没授权，插一下数据线，或者开无线调试授权")
            DuoAdb.ensure(ctx)
            DuoAdb.shell(DuoGate.boot(ctx))
            Duo.note(if (DuoGate.await(8000)) "授权进程起来了，断 Wi-Fi 也不影响" else "授权进程没起来，先直接用无线调试，断 Wi-Fi 会断")
        }
        // 上次中途断掉、没来得及还原的熄屏时间
        Duo.get("timeout").takeIf { it.isNotEmpty() }?.let { shell("settings put system screen_off_timeout $it"); Duo.put("timeout", "") }
        DuoHost.calm()
        // 三星爱把后台应用冻住，冻住就谁也叫不应。只给 Amor 自己放行，同「后台耗电不受限制」
        if (!eased) { val p = ctx.packageName; eased = true; runCatching { shell("cmd deviceidle whitelist +$p; am set-standby-bucket $p active; cmd appops set $p RUN_ANY_IN_BACKGROUND allow; am unfreeze --sticky $p") } }
    }
    private var eased = false

    fun open(what: String): DuoPipe {
        if (DuoGate.ready) return DuoGate.open(what)
        val s: AdbStream = DuoAdb.openStream(what)
        return DuoPipe(s.openInputStream(), s.openOutputStream(), s)
    }

    /** 跑一条命令，等它结束，最多 [sec] 秒。 */
    fun shell(cmd: String, sec: Long = 10): String {
        val p = open("shell:$cmd")
        val out = java.io.ByteArrayOutputStream()
        val t = thread(name = "duo-sh") {
            val b = ByteArray(8192)
            runCatching { while (true) { val n = p.input.read(b, 0, b.size); if (n < 0) break; synchronized(out) { out.write(b, 0, n) } } }
        }
        t.join(sec * 1000)
        p.close()
        return synchronized(out) { out.toString("UTF-8") }.trim()
    }
}

/**
 * 数据线那头进来的门：拿手上那台经 adb 用 shell 身份来问，把配对码和拉起小进程的命令给它，不用扫码。
 * 只认 shell（清单里要 DUMP 权限，这里再查一遍来的是谁）。
 */
class DuoDoor : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val who = Binder.getCallingUid()
        if (who != Process.SHELL_UID && who != Process.ROOT_UID) throw SecurityException("shell only")
        val ctx = context!!.applicationContext
        Duo.init(ctx)
        val r = JSONObject()
        // 断着的时候，对面从线上来要诊断
        if (method == "diag" && Duo.role == "host") return Bundle().apply { putString("d", Base64.encodeToString(DuoDiag.pack(ctx).toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)) }
        // 拉着不放：这次调用不返回，系统就一直把 Amor 当前台的用，见 DuoHost 的 hold
        if (method == "hold") { DuoHost.stay(); return Bundle() }
        // 更新完由授权进程来叫一声，接着等人连
        if (method == "back") { DuoHost.sync(ctx); return Bundle() }
        if (method != "join") return Bundle()
        if (Duo.role != "host") r.put("err", "先在那台的 Amor 里打开双机互联，选「放兜里」")
        else if (!Duo.awake) r.put("err", "那台的双机互联关着，打开就能连")
        else {
            DuoHost.go(ctx)
            var n = 0
            while (Duo.port == 0 && n++ < 50) Thread.sleep(100)
            if (Duo.port == 0) r.put("err", "那台的 Amor 没在运行，打开它再插一次")
            else {
                DuoGate.start()
                if (!DuoGate.await(1200)) r.put("boot", DuoGate.boot(ctx))
                Duo.link(runCatching { String(Base64.decode(arg.orEmpty(), Base64.URL_SAFE)) }.getOrDefault("").take(40).ifBlank { "另一台" })
                r.put("code", Duo.code())
            }
        }
        return Bundle().apply { putString("d", Base64.encodeToString(r.toString().toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)) }
    }

    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
