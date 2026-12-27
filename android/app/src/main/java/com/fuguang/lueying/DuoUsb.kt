package com.fuguang.lueying

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.muntashirakon.adb.AdbConnection
import io.github.muntashirakon.adb.AdbStream
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * 拿手上这台的数据线：这台当 USB 主控，用 adb 协议跟兜里那台说话（那台只要开 USB 调试，不用 Wi-Fi，不用配对码）。
 *
 * 线上只做三件事：问那台的 Amor 要配对码（DuoDoor）、拉起它那边的常驻小进程（DuoShell）、把那台 Amor 的端口接到本机一个口子上。
 * 之后走的还是同一套加密连接（[Duo.dial] 先试这个口子），所以拔线就换回无线，插线就换过来，那边开着的应用不受影响。
 */
internal object DuoUsb {
    /** 卡在哪一步、怎么办，界面上显示。空的就是没事。 */
    var note by mutableStateOf("")
        private set
    /** 线那头接到本机的口子，0 是没有。 */
    @Volatile var port = 0
        private set

    private const val ASK = "com.fuguang.lueying.DUO_USB"
    private const val STATE = "android.hardware.usb.action.USB_STATE"
    private const val REFUSED = "另一台没点「允许」"
    private const val SAMSUNG = 0x04e8
    private const val XIAOMI = 0x2717

    private lateinit var app: Context
    private var on = false
    private var turned = false
    private var asked = ""
    private var adb: AdbConnection? = null
    private var bridge: ServerSocket? = null
    private var name = ""   // 正用着的那个设备
    private var miss = 0    // 接连几次没连上
    @Volatile private var poke = false
    private val work = Executors.newSingleThreadScheduledExecutor { Thread(it, "duo-usb") }
    private val um by lazy { app.getSystemService(Context.USB_SERVICE) as UsbManager }

    /** 从这会儿起盯着线。多次调没关系。 */
    fun start(ctx: Context) {
        if (Duo.role != "screen") return
        if (!on) {
            on = true; app = ctx.applicationContext
            val f = IntentFilter(ASK).apply { addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED); addAction(STATE) }
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.action == STATE) turned = i.getBooleanExtra("connected", false) && !i.getBooleanExtra("host_connected", false)
                    if (i.action == UsbManager.ACTION_USB_DEVICE_DETACHED) {
                        // 抖一下时新设备可能已经插上了，所以认名字，不看现在有没有设备
                        @Suppress("DEPRECATION") val gone = i.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)?.deviceName
                        asked = ""
                        work.execute { miss = 0; if (gone == null || gone == name) drop("线拔了，或者松了一下") }
                    }
                    look()
                }
            }
            ear = r
            // USB 的广播是系统发的；授权结果是自己的 PendingIntent，指了包名
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") app.registerReceiver(r, f)
        }
        look()
    }

    private var ear: BroadcastReceiver? = null

    /** 总开关关了：不再盯着线，手上这条也放掉。留半秒让「结束」先说出去。 */
    fun stop() {
        if (!on) return
        on = false; asked = ""; note = ""
        ear?.let { runCatching { app.unregisterReceiver(it) } }; ear = null
        work.schedule({ if (!on) drop("") }, 600, TimeUnit.MILLISECONDS)
    }

    private fun find(): Pair<UsbDevice, UsbInterface>? {
        for (d in um.deviceList.values) for (n in 0 until d.interfaceCount) {
            val i = d.getInterface(n)
            if (i.interfaceClass == 0xff && i.interfaceSubclass == 0x42 && i.interfaceProtocol == 1) return d to i
        }
        return null
    }

    private fun look() {
        if (!on || Duo.role != "screen") { note = ""; return }
        if (port != 0) { note = ""; return }
        val hit = find()
        if (hit == null) {
            note = when {
                um.deviceList.values.any { it.vendorId == SAMSUNG } -> "线插上了，另一台没开 USB 调试。去它的开发者选项里打开"
                turned -> "线接反了，现在是另一台在主控。在它的通知栏点「USB」那条，把 USB 控制方改成「连接的设备」"
                else -> ""
            }
            return
        }
        val d = hit.first
        if (!um.hasPermission(d)) {
            note = "在弹窗里点「确定」，让 Amor 用这根线"
            if (asked != d.deviceName) {
                asked = d.deviceName
                val pi = PendingIntent.getBroadcast(app, 0, Intent(ASK).setPackage(app.packageName), if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                um.requestPermission(d, pi)
            } else note = "没允许用这根线，拔下来再插一次"
            return
        }
        work.execute {
            if (port == 0) try { join(hit.first, hit.second); miss = 0 } catch (e: Exception) {
                drop(""); miss += 1
                Duo.note("数据线没连上（第 $miss 次）：" + DuoHost.raw(e))
                val no = e.message == REFUSED
                note = "数据线没连上：" + DuoHost.why(e) + if (no) "。拔下来再插一次" else ""
                // 没点允许的不反复弹；别的原因线还插着就接着试
                if (!no) again(minOf(30L, 2L + miss * 3))
            }
        }
    }

    private fun again(sec: Long) { work.schedule({ if (port == 0) look() }, sec, TimeUnit.SECONDS) }

    /** 操控断了：马上问一声线那头还在不在，不在就整个重接。 */
    fun check() { poke = true }

    private fun answers(c: AdbConnection): Boolean {
        val ok = java.util.concurrent.atomic.AtomicBoolean()
        thread(name = "duo-usb-ask") { runCatching { if (shell(c, "echo ok", 4) == "ok") ok.set(true) } }.join(6000)
        return ok.get()
    }

    private fun join(d: UsbDevice, i: UsbInterface) {
        note = "正在用数据线连接"
        name = d.deviceName
        val link = UsbSocket(um.openDevice(d) ?: throw IOException("打不开"), i, if (miss > 0) d.getConfiguration(0) else null)
        val c = try { AdbConnection.over(link, Duo.identity.key, Duo.identity.cert, "Amor@" + Duo.myName.filter { it.code in 33..126 }, 28) } catch (e: Exception) { link.close(); throw e }
        adb = c
        val slow = thread(name = "duo-usb-wait") { try { Thread.sleep(1500); note = "去另一台上点「允许」，勾上「一律允许」" } catch (e: InterruptedException) { } }
        val ok = try { c.connect(90, TimeUnit.SECONDS, false) } finally { slow.interrupt() }
        if (!ok) throw IOException(REFUSED)
        note = "正在用数据线连接"
        val me = Base64.encodeToString(Duo.myName.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        var r = ask(c, me)
        // 那台的 Amor 没开着：替他打开，再问一次
        if (r == null || r.optString("err").contains("没在运行")) { shell(c, "am start -n ${app.packageName}/.MainActivity"); Thread.sleep(2500); r = ask(c, me) ?: throw IOException("另一台没装这一版 Amor") }
        r.optString("err").takeIf { it.isNotEmpty() }?.let { throw IOException(it) }
        r.optString("boot").takeIf { it.isNotEmpty() }?.let { shell(c, it); val s = shell(c, "sleep 2; pidof amor_shell || tail -c 300 ${DuoGate.LOG}"); Duo.note(if (s.firstOrNull()?.isDigit() == true) "授权进程起来了" else "授权进程没起来：" + s.ifEmpty { "没留下原因" }) }
        val host = Duo.parse(r.getString("code")) ?: throw IOException("另一台回的不对")
        val far = host.getInt("port")
        val s = ServerSocket(0, 20, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        bridge = s
        thread(name = "duo-usb-bridge") {
            while (!s.isClosed) { val a = runCatching { s.accept() }.getOrNull() ?: continue; thread(name = "duo-usb-pipe") { pipe(a, c, far) } }
        }
        val fresh = Duo.peer.isEmpty() || Duo.need
        Duo.put("code", host.toString()); Duo.link(host.optString("n").ifBlank { "另一台" })
        port = s.localPort; note = ""
        if (fresh) { Duo.lack(false); Duo.fresh = true }
        DuoStay.moved()
        // 线断了 adb 连接自己会结束；线还在、那头却不吭声的，只有问了才知道
        thread(name = "duo-usb-watch") {
            var t = 0; var bad = 0; var why = "线那头关了"
            while (adb === c && c.isConnectionEstablished) {
                Thread.sleep(500)
                if (!poke && ++t < 30) continue
                val now = poke; poke = false; t = 0
                if (answers(c)) { bad = 0; if (now) wake(c, me); continue }
                if (++bad >= if (now) 1 else 2) { why = "线还插着，那头没有回应"; break }
                t = 20
            }
            if (adb === c) work.execute { if (adb === c) { miss = 1; drop(why); again(2) } }
        }
        Duo.note("数据线接通了")
    }

    private var dead = 0; private var forced = 0L
    /**
     * 线是好的，那台的 Amor 却不应：多半被系统冻住或者卡死了。先从线上叫一声（系统会解冻来接），
     * 连着三次都没用，再把它整个重开，三分钟最多一次。
     */
    private fun wake(c: AdbConnection, me: String) {
        Thread.sleep(3000)
        if (DuoStay.phase == "on" || DuoStay.phase == "") { dead = 0; return }
        val p = app.packageName
        if (dead == 0) Duo.note("线是好的，那台的 Amor 没应：" + shell(c, "dumpsys activity processes $p | grep -iE 'frozen|curProcState|mCurSchedGroup' | head -4; dumpsys activity exit-info $p | grep -E 'timestamp|reason' | head -2").replace(Regex("\\s+"), " ").take(300))
        var r = ask(c, me)
        // 它回话说关着、没选主机：是人关的，不去动它
        if (r?.optString("err").orEmpty().isNotEmpty()) { dead = 0; return }
        dead += 1
        val now = System.currentTimeMillis()
        if (dead >= 3 && now - forced > 180_000) { forced = now; dead = 0; Duo.note("叫不应，把那台的 Amor 重开一次"); shell(c, "am force-stop $p; am start -n $p/.MainActivity"); Thread.sleep(2500); r = ask(c, me) }
        r?.optString("boot")?.takeIf { it.isNotEmpty() }?.let { shell(c, it); Duo.note("那台的授权进程没了，重新拉起来") }
        if (r != null && DuoStay.phase != "on") DuoStay.moved()
    }

    /** 断着的时候从线上拿那台的诊断。 */
    fun diag(): String? {
        val c = adb ?: return null
        return runCatching { Regex("""\bd=([\w-]+)""").find(shell(c, "content call --uri content://${app.packageName}.duo --method diag", 8))?.groupValues?.get(1)?.let { String(Base64.decode(it, Base64.URL_SAFE)) } }.getOrNull()
    }

    private fun ask(c: AdbConnection, me: String): JSONObject? {
        val t = shell(c, "content call --uri content://${app.packageName}.duo --method join --arg $me", 15)
        val d = Regex("""\bd=([\w-]+)""").find(t)?.groupValues?.get(1) ?: run { Duo.note("数据线问那台：" + t.take(160)); return null }
        return runCatching { JSONObject(String(Base64.decode(d, Base64.URL_SAFE))) }.getOrNull()
    }

    private fun shell(c: AdbConnection, cmd: String, sec: Long = 8): String {
        val s = c.open("shell:$cmd"); val out = java.io.ByteArrayOutputStream()
        val t = thread(name = "duo-usb-sh") { val b = ByteArray(8192); runCatching { while (true) { val n = s.read(b, 0, b.size); if (n < 0) break; synchronized(out) { out.write(b, 0, n) } } } }
        t.join(sec * 1000); runCatching { s.close() }
        return synchronized(out) { out.toString("UTF-8") }.trim()
    }

    private fun pipe(a: Socket, c: AdbConnection, far: Int) {
        Duo.rush()
        var s: AdbStream? = null
        try {
            a.tcpNoDelay = true
            s = c.open("tcp:$far")
            val up = s
            thread(name = "duo-usb-up") { Duo.rush(); runCatching { Duo.pump(a.getInputStream(), up.openOutputStream()) }; runCatching { up.close() }; runCatching { a.close() } }
            Duo.pump(s.openInputStream(), a.getOutputStream())
        } catch (e: Exception) { /* 一头断了，两头都关 */ }
        runCatching { s?.close() }; runCatching { a.close() }
    }

    /** 等一会儿再接：放手要一秒多。 */
    private fun drop(why: String) {
        if (port != 0 && why.isNotEmpty()) { Duo.note("数据线断了：$why"); last = why }
        port = 0; name = ""
        runCatching { bridge?.close() }; bridge = null
        val c = adb; adb = null
        runCatching { c?.close() }
    }

    private var last = ""

    /** 诊断用：现在什么样，算不算正常。 */
    fun state(ctx: Context, host: Boolean): Pair<String, Boolean?> {
        val m = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
        val i = ctx.registerReceiver(null, IntentFilter(STATE))
        val far = i?.getBooleanExtra("connected", false) == true
        if (host) return when {
            hostNote(ctx).isNotEmpty() -> "插着，方向反了" to false
            far -> "插着" + (if (i?.getBooleanExtra("adb", false) == true) "，调试通着" else "，调试没通") to (i?.getBooleanExtra("adb", false) == true)
            else -> "没插" to null
        }
        val was = if (last.isEmpty()) "" else "。上次断开：$last"
        return when {
            port != 0 -> "插着，通着$was" to true
            m.deviceList.values.any { it.vendorId == SAMSUNG } -> "插着，没通" + (if (note.isEmpty()) "" else "：$note") + was to false
            far && turned -> "插着，方向反了$was" to false
            else -> "没插$was" to null
        }
    }

    /** 兜里那台用：它要是成了主控，对面就连不过来，告诉他怎么切。 */
    fun hostNote(ctx: Context): String = runCatching {
        val m = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
        if (m.deviceList.values.any { it.vendorId == XIAOMI }) "线接反了，现在是这台在主控。下拉通知点「USB」那条，把 USB 控制方改成「连接的设备」" else ""
    }.getOrDefault("")
}

/** 把 USB 上的 adb 口子当成一个 Socket 用：一次 write 是一整包，头 24 字节和内容要分两次传。 */
private class UsbSocket(private val c: UsbDeviceConnection, private val face: UsbInterface, again: android.hardware.usb.UsbConfiguration?) : Socket() {
    private val inp: UsbEndpoint
    private val outp: UsbEndpoint
    private val req = UsbRequest()
    @Volatile private var shut = false

    init {
        val e = (0 until face.endpointCount).map { face.getEndpoint(it) }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
        inp = e.first { it.direction == UsbConstants.USB_DIR_IN }; outp = e.first { it.direction == UsbConstants.USB_DIR_OUT }
        // 上次没接通或者半路不吭声了：让那头的 USB 重新来过，丢掉上次剩下的半截话
        if (again != null) c.setConfiguration(again)
        if (!c.claimInterface(face, true)) { c.close(); throw IOException("这根线正被别的占着") }
        req.initialize(c, inp)
    }

    private val input = object : InputStream() {
        private var buf = ByteArray(0); private var at = 0; private var need = 0; private var empty = 0

        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 255 }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (at >= buf.size) if (!fill()) return -1
            val n = minOf(len, buf.size - at)
            System.arraycopy(buf, at, b, off, n); at += n
            return n
        }

        private fun fill(): Boolean {
            val pack = inp.maxPacketSize
            if (need == 0) {
                val h = get(pack) ?: return false
                if (h.size != 24) return true   // 上一次连接剩下的，丢掉
                need = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
                buf = h; at = 0
            } else {
                // 要读整数个包；那边不会为了凑整补空包
                val d = get(minOf(CHUNK, (need + pack - 1) / pack * pack)) ?: return false
                val n = minOf(d.size, need)
                need -= n; buf = if (n == d.size) d else d.copyOf(n); at = 0
            }
            return true
        }

        private fun get(size: Int): ByteArray? {
            val bb = ByteBuffer.allocate(size)
            if (shut || !req.queue(bb)) return null
            while (true) {
                if (shut) { req.cancel(); return null }
                try { c.requestWait(1000) ?: return null; break } catch (e: TimeoutException) { continue }
            }
            // 传输出错时系统不报，只给一个空的；口子一卡住就永远是空的。偶尔一个是正常的收尾，连着来就是坏了
            if (bb.position() > 0) empty = 0 else if (++empty > 3) { Duo.note("数据线传输出错，整条重接"); return null }
            return bb.array().copyOf(bb.position())
        }
    }

    private val output = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) {
            val head = minOf(24, len)
            put(b, off, head)
            if (len > head) put(b, off + head, len - head)
        }

        private fun put(b: ByteArray, off: Int, len: Int) {
            var o = off; val end = off + len
            while (o < end) {
                if (shut) throw IOException("线断了")
                val n = c.bulkTransfer(outp, b, o, minOf(CHUNK, end - o), 5000)
                // 一条消息只发出去半截，后面全乱了：整条线作废，重新接
                if (n <= 0) { close(); throw IOException("线断了") }
                o += n
            }
            // 正好是整包时补一个空包，那边才知道完了
            if (len % outp.maxPacketSize == 0) c.bulkTransfer(outp, b, 0, 0, 1000)
        }
    }

    override fun getInputStream() = input
    override fun getOutputStream() = output
    override fun isConnected() = !shut
    override fun isClosed() = shut
    override fun setTcpNoDelay(on: Boolean) {}

    override fun close() {
        synchronized(this) { if (shut) return; shut = true }
        // 读的线程最多一秒后看到 shut 退出来，再放手
        thread(name = "duo-usb-close") { Thread.sleep(1300); runCatching { req.close() }; runCatching { c.releaseInterface(face) }; runCatching { c.close() } }
    }

    private companion object { const val CHUNK = 16 * 1024 }
}
