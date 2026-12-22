package com.fuguang.lueying

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 拿手上这台：铺满屏显示主机的虚拟屏。协议照 scrcpy 5.1 的 Streamer（视频、声音）和 ControlMessageReader（触摸、按键）。
 * 返回手势给主机当返回；右边小把手点开是 返回 / 桌面 / 退出，能上下拖。断了自己重连。
 */
class DuoView : Activity(), SurfaceHolder.Callback {
    private lateinit var root: FrameLayout
    private lateinit var view: SurfaceView
    private lateinit var wait: LinearLayout
    private lateinit var waitText: TextView
    private lateinit var grip: View
    private lateinit var dock: LinearLayout
    private var link: Link? = null
    @Volatile private var surface: Surface? = null
    @Volatile private var vw = 0
    @Volatile private var vh = 0
    private var tries = 0
    private var quit = false

    private fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Duo.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        view = SurfaceView(this).apply { holder.addCallback(this@DuoView); setOnTouchListener { _, e -> touch(e); true } }
        root.addView(view, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        waitText = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER; setPadding(dp(36f), dp(14f), dp(36f), 0) }
        wait = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(0xE00A0B10.toInt()); isClickable = true
            addView(ProgressBar(context).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }, LinearLayout.LayoutParams(dp(34f), dp(34f)))
            addView(waitText, LinearLayout.LayoutParams(-2, -2))
        }
        root.addView(wait, FrameLayout.LayoutParams(-1, -1))
        handle()
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        root.post { connect() }
    }

    override fun onWindowFocusChanged(on: Boolean) {
        super.onWindowFocusChanged(on)
        if (!on) return
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.apply {
            systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(android.view.WindowInsets.Type.systemBars())
        } else @Suppress("DEPRECATION") run {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    @Deprecated("安卓 13 以前走这里") override fun onBackPressed() = back()

    override fun onDestroy() { quit = true; link?.close(); super.onDestroy() }

    // ---- 连接 ----

    private fun connect() {
        val host = Duo.parse(Duo.get("code")) ?: return finish()
        if (quit) return
        wait.visibility = View.VISIBLE; wait.alpha = 1f
        waitText.text = if (tries == 0) "正在连接" else "正在重连"
        val l = Link(host, root.width and -8, root.height and -8, resources.displayMetrics.densityDpi)
        link = l
        l.start()
    }

    /** 断了：隔几秒再试，6 次还不行就停下来说原因，点一下再试。 */
    private fun lost(l: Link, why: String) = runOnUiThread {
        if (quit || link !== l) return@runOnUiThread
        link = null; l.close(); tries += 1
        wait.visibility = View.VISIBLE; wait.alpha = 1f
        if (tries <= 6) { waitText.text = "正在重连\n$why"; root.postDelayed({ if (link == null) connect() }, if (tries == 1) 600L else 3000L) }
        else { waitText.text = "$why\n\n点一下再试"; wait.setOnClickListener { wait.setOnClickListener(null); wait.isClickable = true; tries = 0; connect() } }
    }

    private fun shown() = runOnUiThread { tries = 0; wait.animate().alpha(0f).setDuration(220).withEndAction { if (link != null) wait.visibility = View.GONE } }

    private fun fit(w: Int, h: Int) = runOnUiThread {
        vw = w; vh = h
        val k = min(root.width / w.toFloat(), root.height / h.toFloat())
        view.layoutParams = FrameLayout.LayoutParams((w * k).roundToInt(), (h * k).roundToInt(), Gravity.CENTER)
    }

    override fun surfaceCreated(h: SurfaceHolder) { surface = h.surface; link?.send(byteArrayOf(17)) }   // 要一份新的关键帧
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
    override fun surfaceDestroyed(h: SurfaceHolder) { surface = null; link?.video?.stop() }

    /** 一条连接：命令、视频、声音、控制各一个口。 */
    private inner class Link(val host: JSONObject, val w: Int, val h: Int, val dpi: Int) {
        private val socks = ArrayList<Socket>()
        private val out = LinkedBlockingQueue<ByteArray>(400)
        @Volatile var closed = false
        @Volatile var video: DuoCodec? = null
        private var cmd: Socket? = null

        private fun open(k: JSONObject): Socket = Duo.dial(host, k).also { s -> synchronized(socks) { if (closed) { s.close(); throw IOException("已退出") }; socks += s } }
        private fun run(name: String, f: () -> Unit) = thread(name = "duo-$name") { try { f(); fail("主机断开了") } catch (e: Exception) { fail(DuoHost.why(e)) } }
        private fun fail(s: String) { if (!closed) lost(this, s) }

        fun start() = run("cmd") {
            val c = open(JSONObject().put("k", "open").put("w", w).put("h", h).put("dpi", dpi))
            cmd = c
            c.soTimeout = 45_000
            val r = JSONObject(Duo.line(c.getInputStream()) ?: throw IOException("主机没有应答"))
            c.soTimeout = 0
            if (r.has("err")) throw IOException(r.getString("err"))
            val sid = r.getString("sid")
            val ctl = open(JSONObject().put("k", "c").put("sid", sid))
            run("ctl") { val o = ctl.getOutputStream(); while (!closed) { val b = out.poll(1, TimeUnit.SECONDS) ?: continue; o.write(b); o.flush() } }
            val v = open(JSONObject().put("k", "v").put("sid", sid))
            run("video") { video(DataInputStream(v.getInputStream().buffered(256 * 1024))) }
            val a = open(JSONObject().put("k", "a").put("sid", sid))
            thread(name = "duo-audio") { runCatching { audio(DataInputStream(a.getInputStream().buffered(32 * 1024))) } }
            while (true) when (Duo.line(c.getInputStream()) ?: break) { "dark" -> dark() }
        }

        private fun dark() = send(byteArrayOf(10, 0))

        private fun video(i: DataInputStream) {
            val id = i.readInt()
            if (id != 0x68323634) throw IOException("主机没有画面")
            var sw = 0; var sh = 0; var csd: ByteArray? = null; var first = true
            while (!closed) {
                val head = i.readLong(); val size = i.readInt()
                if (head < 0) { sw = (head and 0xffffffffL).toInt(); sh = size; fit(sw, sh); continue }   // 新尺寸：标记 4 字节、宽 4 字节、高 4 字节
                if (size !in 1..16_000_000) throw IOException("画面数据不对")
                val data = ByteArray(size); i.readFully(data)
                if (head and (1L shl 62) != 0L) { csd = data; video?.stop(); video = null; continue }
                val key = head and (1L shl 61) != 0L
                val s = surface; val cfg = csd
                if (s == null || cfg == null) { video?.stop(); video = null; continue }
                var d = video?.takeIf { it.alive }
                if (d == null) {
                    if (!key) continue   // 等关键帧再开
                    d = runCatching { DuoCodec(s, sw, sh, cfg) }.getOrElse { if (surface == null) null else throw it } ?: continue
                    video = d
                }
                d.feed(data, head and ((1L shl 61) - 1))
                if (first) { first = false; shown(); root.postDelayed({ dark() }, 700) }   // 画面到了，把主机的面板关掉
            }
        }

        private fun audio(i: DataInputStream) {
            if (i.readInt() != 0x00726177) return   // 主机录不到声音，只看画面
            val fmt = AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
            val least = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack.Builder().setAudioFormat(fmt).setBufferSizeInBytes(maxOf(least * 2, 48000 * 4 / 12)).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).build()
            try {
                t.play()
                while (!closed) {
                    val head = i.readLong(); val size = i.readInt()
                    if (size !in 1..1_000_000) return
                    val b = ByteArray(size); i.readFully(b)
                    if (head and (1L shl 62) != 0L) continue
                    t.write(b, 0, size, AudioTrack.WRITE_NON_BLOCKING)   // 塞不下就丢，不让声音越拖越晚
                }
            } finally { runCatching { t.stop() }; t.release() }
        }

        fun send(b: ByteArray) { out.offer(b) }
        fun say(s: String) { val c = cmd ?: return; thread { runCatching { synchronized(c) { c.getOutputStream().apply { write((s + "\n").toByteArray()); flush() } } } } }

        fun close() {
            synchronized(socks) { if (closed) return; closed = true }
            video?.stop()
            // 关 TLS 会发数据，不能在主线程
            thread { synchronized(socks) { socks.forEach { runCatching { it.close() } } } }
        }
    }

    // ---- 操作 ----

    private fun touch(e: MotionEvent) {
        val l = link ?: return
        if (vw == 0 || view.width == 0) return
        if (dock.visibility == View.VISIBLE && e.actionMasked == MotionEvent.ACTION_DOWN) fold()
        val kx = vw / view.width.toFloat(); val ky = vh / view.height.toFloat()
        fun one(i: Int, act: Int) {
            val b = ByteBuffer.allocate(32)
            b.put(2).put(act.toByte()).putLong(e.getPointerId(i).toLong())
            b.putInt((e.getX(i) * kx).roundToInt().coerceIn(0, vw - 1)).putInt((e.getY(i) * ky).roundToInt().coerceIn(0, vh - 1)).putShort(vw.toShort()).putShort(vh.toShort())
            b.putShort((if (act == MotionEvent.ACTION_UP) 0 else (e.getPressure(i).coerceIn(.01f, 1f) * 65535).toInt()).toShort()).putInt(0).putInt(0)
            l.send(b.array())
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> one(e.actionIndex, MotionEvent.ACTION_DOWN)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> one(e.actionIndex, MotionEvent.ACTION_UP)
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) one(i, MotionEvent.ACTION_MOVE)
            MotionEvent.ACTION_CANCEL -> for (i in 0 until e.pointerCount) one(i, MotionEvent.ACTION_UP)
        }
    }

    private fun back() {
        val l = link
        if (l == null) { finish(); return }
        l.send(byteArrayOf(4, 0)); l.send(byteArrayOf(4, 1))
    }

    private fun leave() { quit = true; link?.say("end"); root.postDelayed({ finish() }, 120) }

    @SuppressLint("ClickableViewAccessibility")
    private fun handle() {
        val bar = GradientDrawable().apply { cornerRadius = dp(3f).toFloat(); setColor(0xE6FFFFFF.toInt()); setStroke(1, 0x33000000) }
        grip = FrameLayout(this).apply {
            contentDescription = "展开操作"
            addView(View(context).apply { background = bar }, FrameLayout.LayoutParams(dp(5f), dp(44f), Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = dp(4f) })
        }
        var y0 = 0f; var t0 = 0f; var moved = false
        grip.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { y0 = e.rawY; t0 = v.translationY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawY - y0) > dp(6f)) moved = true
                    if (moved) { val m = root.height / 2f - dp(110f); v.translationY = (t0 + e.rawY - y0).coerceIn(-m, m); dock.translationY = v.translationY }
                }
                MotionEvent.ACTION_UP -> if (!moved) unfold()
            }
            true
        }
        root.addView(grip, FrameLayout.LayoutParams(dp(30f), dp(68f), Gravity.CENTER_VERTICAL or Gravity.END))
        dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(4f), dp(4f), dp(4f), dp(4f)); elevation = dp(8f).toFloat()
            background = GradientDrawable().apply { cornerRadius = dp(28f).toFloat(); setColor(0xF7212121.toInt()) }
            listOf<Triple<String, (Path) -> Unit, () -> Unit>>(
                Triple("返回", { it.moveTo(14.5f, 6f); it.lineTo(8.5f, 12f); it.lineTo(14.5f, 18f) }, { back() }),
                Triple("桌面", { it.moveTo(4.5f, 11f); it.lineTo(12f, 4.5f); it.lineTo(19.5f, 11f); it.moveTo(6.5f, 9.5f); it.lineTo(6.5f, 19f); it.lineTo(17.5f, 19f); it.lineTo(17.5f, 9.5f) }, { link?.say("home"); fold() }),
                Triple("退出", { it.moveTo(14f, 5f); it.lineTo(5f, 5f); it.lineTo(5f, 19f); it.lineTo(14f, 19f); it.moveTo(11f, 12f); it.lineTo(20f, 12f); it.moveTo(16.5f, 8.5f); it.lineTo(20f, 12f); it.lineTo(16.5f, 15.5f) }, { leave() }),
            ).forEach { (n, draw, act) ->
                addView(Glyph(context, draw).apply {
                    contentDescription = n; isClickable = true
                    background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
                    setOnClickListener { act() }
                }, LinearLayout.LayoutParams(dp(48f), dp(48f)))
            }
        }
        root.addView(dock, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END).apply { marginEnd = dp(8f) })
    }

    // 进 240ms 减速、出 150ms 加速（dongxiaosheji 的 decel / accel）
    private fun unfold() {
        dock.animate().cancel()
        dock.visibility = View.VISIBLE; dock.alpha = 0f; dock.translationX = dp(16f).toFloat()
        dock.animate().alpha(1f).translationX(0f).setDuration(240).setInterpolator(android.view.animation.PathInterpolator(.05f, .7f, .1f, 1f)).withEndAction(null)
        grip.animate().alpha(0f).setDuration(160)
    }

    private fun fold() {
        dock.animate().cancel()
        dock.animate().alpha(0f).translationX(dp(16f).toFloat()).setDuration(150).setInterpolator(android.view.animation.PathInterpolator(.3f, 0f, .8f, .15f)).withEndAction { dock.visibility = View.GONE }
        grip.animate().alpha(1f).setDuration(180)
    }

    private class Glyph(ctx: Context, draw: (Path) -> Unit) : View(ctx) {
        private val path = Path().also(draw)
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE }
        override fun onDraw(c: Canvas) { val s = 22 * resources.displayMetrics.density; c.translate((width - s) / 2, (height - s) / 2); c.scale(s / 24, s / 24); c.drawPath(path, pen) }
    }

    companion object {
        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, DuoView::class.java))

        /** 扫到码：和主机打个招呼，互相记下名字。在后台线程里调，失败会抛。 */
        fun pair(text: String): String {
            val host = Duo.parse(text) ?: throw IOException("这不是 Amor 的码")
            Duo.dial(host, JSONObject().put("k", "hello").put("n", Duo.myName)).use { s ->
                s.soTimeout = 8000
                val n = JSONObject(Duo.line(s.inputStream) ?: throw IOException("主机没有应答")).optString("n").ifBlank { host.optString("n") }
                Duo.put("code", host.toString())
                return n
            }
        }

        /** 解除配对时告诉主机一声，连不上就算了。 */
        fun bye() { val host = Duo.parse(Duo.get("code")) ?: return; thread { runCatching { Duo.dial(host, JSONObject().put("k", "bye")).close() } } }
    }
}

/** H.264 解码到屏幕：喂数据在调用的线程，出画面在自己的线程，来一帧显示一帧，不攒。 */
internal class DuoCodec(surface: Surface, w: Int, h: Int, csd: ByteArray) {
    private val c = MediaCodec.createDecoderByType("video/avc")
    @Volatile var alive = true
        private set
    private val out: Thread

    init {
        try {
            c.configure(MediaFormat.createVideoFormat("video/avc", w, h).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(csd))
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }, surface, null, 0)
            c.start()
        } catch (e: Exception) { alive = false; c.release(); throw e }
        out = thread(name = "duo-out") {
            val info = MediaCodec.BufferInfo()
            try {
                while (alive) { val i = c.dequeueOutputBuffer(info, 20_000); if (i >= 0) c.releaseOutputBuffer(i, info.size > 0) }
            } catch (e: IllegalStateException) { alive = false }
            synchronized(this) { alive = false; runCatching { c.stop() }; runCatching { c.release() } }
        }
    }

    fun feed(data: ByteArray, pts: Long) {
        while (alive) synchronized(this) {
            if (!alive) return
            try {
                val i = c.dequeueInputBuffer(5_000)
                if (i >= 0) { c.getInputBuffer(i)!!.apply { clear(); put(data) }; c.queueInputBuffer(i, 0, data.size, pts, 0); return }
            } catch (e: IllegalStateException) { alive = false }
        }
    }

    /** 等它真的放手再返回：Surface 销毁回调一结束就不能再往上画了。 */
    fun stop() { alive = false; if (Thread.currentThread() !== out) runCatching { out.join(600) } }
}
