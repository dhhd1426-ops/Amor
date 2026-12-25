package com.fuguang.lueying

import android.opengl.GLES30 as G
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Random
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/*
 * 天气卡的画面（着色器在 assets/wx 里，和原型一字不差，只有水珠那张贴图改成预乘）。每帧三遍：
 * 天和云（低分辨率）→ 风景底片、分层的云、水面、雾（scene）→ 玻璃上的雨、冰花、光（直接上屏）。
 * 整个文件只碰 GLES30 和纯计算，不碰界面：电脑上垫一层壳就能真跑出图来核对。
 */

/** 解好的一张图：RGBA，从上到下。 */
internal class WxPix(val w: Int, val h: Int, val px: ByteBuffer)

/** 一张卡正在演的那一场：拖到第几格、闪电、玻璃上的水珠。聊天里那张和悬浮那张共用一份，升起来时云和雨都接着走。 */
internal class WxLive(val info: WxInfo) {
    @Volatile var x = 0f
    /** 从玻璃上滑到卡片底边的水：[x（0..1）, 大小]，界面那头拿去溅水花。 */
    val drips = ConcurrentLinkedQueue<FloatArray>()
    @Volatile var flash = 0f
    var seed = 1f; private var boltAt = 0f
    internal var rain: WxRain? = null

    /** 闪电：隔几秒一次，亮两下就暗。t 是秒。 */
    fun storm(t: Float, th: Float, still: Boolean) {
        if (still || th < .5f) { flash = 0f; return }
        val ms = t * 1000
        if (boltAt == 0f || ms > boltAt + 900) { boltAt = ms + (if (boltAt != 0f) 3500 + Math.random().toFloat() * 4500 else 900f); seed = Math.random().toFloat() * 90 }
        val d = ms - boltAt
        flash = if (d < 0 || d > 900) 0f else (if (d < 60) d / 60 else exp(-(d - 60) / 130)) * .75f + (if (d > 240) exp(-(d - 240) / 230) * .45f else 0f)
    }
}

/** 生活卡片（LifeCard.kt）那片湖：几点的光、水面在多高、船划到哪（-1 没有船）、关着的闹钟压暗多少。 */
internal class LifeLive { @Volatile var hour = 7f; @Volatile var hz = .32f; @Volatile var boat = -1f; @Volatile var dim = 0f }

/** 一块屏幕面自己的几张中间图（大小跟着面走）。 */
internal class WxTargets { var sceneT = 0; var sceneF = 0; var cutT = 0; var cutF = 0; var w = 0; var h = 0; var cutW = 0; var cutH = 0 }

internal class WxGl(private val text: (String) -> String, private val pix: (String, Boolean) -> WxPix) {
    private class Prog(val id: Int) { private val m = HashMap<String, Int>(); fun u(n: String) = m.getOrPut(n) { G.glGetUniformLocation(id, n) } }

    private lateinit var fs: Prog; private lateinit var ss: Prog; private lateinit var gs: Prog; private lateinit var cv: Prog; internal lateinit var bead: Prog0
    private val tex = HashMap<String, Int>()
    private var noise = 0; private var blank = 0; private var skyT = 0; private var skyF = 0
    private lateinit var cuts: HashMap<Char, Cut>
    private val tri = floats(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f))

    private class Layer(val a: FloatArray, val p: FloatArray, val v: FloatArray, val l: Float, val m: Float, val f: Float, val g: Float, val kd: Int)
    private class Cut(val f: String, val cr: FloatArray, val fl: Float, val wk: Float, val g: FloatArray) { var w = 0f; var h = 0f; var aw = 0f; var ah = 0f; var pad = 0f; var layers: List<Layer>? = null }

    /** 画圆珠和抹痕那支小程序（WxRain 用）。 */
    internal class Prog0(val id: Int, val kd: Int)

    companion object {
        const val VS = "attribute vec2 p;void main(){gl_Position=vec4(p,0,1);}"
        const val BV = "attribute vec2 p;attribute vec2 q;attribute vec2 k;varying vec2 a;varying vec2 b;void main(){a=q;b=k;gl_Position=vec4(p,0,1);}"
        /** Kd 0：一颗水珠（法线 + 厚度，预乘）；1：一道抹痕；2：整片铺。 */
        const val BF = "precision highp float;varying vec2 a;varying vec2 b;uniform float Kd;void main(){" +
            "if(Kd<.5){float q=dot(a,a);if(q>=1.)discard;float e=min(1.,.78/max(.001,sqrt(q)));float h=1.-q;gl_FragColor=vec4(vec3(a.x*1.28*e*.5+.5,-a.y*1.28*e*.5+.5,1.)*h,h);return;}" +
            "float o=b.x;if(Kd<1.5){float d=length(vec2(max(abs(a.x)-b.y,0.),a.y));o*=1.-smoothstep(.82,1.12,d);}gl_FragColor=vec4(vec3(o),o);}"
        fun floats(v: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(v).also { it.position(0) }
        private val STARS = floatArrayOf(1f, .62f, .10f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, .50f, .80f)
        private val AUR = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
        private val MIST = floatArrayOf(.18f, .70f, .50f, .62f, .30f, 0f, 0f, 0f, .10f, .18f, .22f, .15f)
        private val LAY = arrayOf(
            floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, .55f), floatArrayOf(0f, .35f, .7f), floatArrayOf(0f, .75f, .9f), floatArrayOf(0f, .25f, .9f), floatArrayOf(0f, 1f, 1f),
            floatArrayOf(0f, .55f, 1f), floatArrayOf(1f, 1f, 1f), floatArrayOf(0f, 1f, 1f), floatArrayOf(.55f, 1f, 1f), floatArrayOf(0f, .9f, .7f), floatArrayOf(0f, 0f, .35f),
        )
        /** 一天里落在山上的光：时刻、红、绿、蓝。 */
        private val GK = arrayOf(
            floatArrayOf(0f, .17f, .24f, .37f), floatArrayOf(5.2f, .18f, .25f, .40f), floatArrayOf(6f, .52f, .50f, .66f), floatArrayOf(6.6f, 1f, .96f, .98f), floatArrayOf(7.6f, 1.04f, .93f, .84f),
            floatArrayOf(9f, .95f, .94f, .93f), floatArrayOf(12f, .93f, .94f, .95f), floatArrayOf(15f, .95f, .93f, .90f), floatArrayOf(16.2f, 1.02f, .90f, .76f), floatArrayOf(16.9f, 1.08f, .98f, .94f),
            floatArrayOf(17.5f, .86f, .76f, .82f), floatArrayOf(18f, .50f, .46f, .62f), floatArrayOf(18.7f, .25f, .30f, .46f), floatArrayOf(20f, .17f, .24f, .37f), floatArrayOf(24.01f, .17f, .24f, .37f),
        )
        fun gainAt(h: Float): FloatArray {
            var i = 0; while (i < GK.size - 2 && GK[i + 1][0] < h) i++
            val a = GK[i]; val b = GK[i + 1]; val k = ((h - a[0]) / (b[0] - a[0])).coerceIn(0f, 1f)
            return FloatArray(3) { Wx.lerp(a[it + 1], b[it + 1], k) }
        }
    }

    private fun shader(kind: Int, src: String): Int {
        val o = G.glCreateShader(kind); G.glShaderSource(o, src); G.glCompileShader(o)
        val ok = IntArray(1); G.glGetShaderiv(o, G.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("着色器没编过：" + G.glGetShaderInfoLog(o).take(600))
        return o
    }
    private fun link(v: String, f: String, vararg at: String): Int {
        val q = G.glCreateProgram(); G.glAttachShader(q, shader(G.GL_VERTEX_SHADER, v)); G.glAttachShader(q, shader(G.GL_FRAGMENT_SHADER, f))
        at.forEachIndexed { i, n -> G.glBindAttribLocation(q, i, n) }
        G.glLinkProgram(q); val ok = IntArray(1); G.glGetProgramiv(q, G.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("着色器没连上：" + G.glGetProgramInfoLog(q).take(600))
        return q
    }

    fun init() {
        fs = Prog(link(VS, text("fs.glsl"), "p")); ss = Prog(link(VS, text("ss.glsl"), "p")); gs = Prog(link(VS, text("gs.glsl"), "p")); cv = Prog(link(text("cv.glsl"), text("cf.glsl")))
        link(BV, BF, "p", "q", "k").let { bead = Prog0(it, G.glGetUniformLocation(it, "Kd")) }
        G.glDisable(G.GL_DITHER); G.glDisable(G.GL_BLEND); G.glDisable(G.GL_DEPTH_TEST)
        noise(); blank = make(1, 1, ByteBuffer.allocateDirect(4), mip = false)
        cuts = hashMapOf(
            'S' to Cut("sunflower", floatArrayOf(0f, 170f, 1248f, 624f), -1f, 1f, floatArrayOf(118f, 867f, .0125f, 1f)),
            'R' to Cut("reeds", floatArrayOf(0f, 62f, 1248f, 624f), 1f, 1.25f, FloatArray(4)),
            'B' to Cut("grass", floatArrayOf(0f, 0f, 1280f, 640f), 1f, 1f, FloatArray(4)),
        )
    }

    /** 噪声贴图：第二个通道是平移后的第一个通道，拼成立体噪声。 */
    private fun noise() {
        val v = ByteArray(65536); var z = 20261224; for (i in v.indices) { z = z * 1664525 + 1013904223; v[i] = (z ushr 24).toByte() }
        val d = ByteBuffer.allocateDirect(262144)
        for (y in 0 until 256) for (i in 0 until 256) { d.put(v[((y + 17 and 255) shl 8) + (i + 37 and 255)]); d.put(v[(y shl 8) + i]); d.put(0); d.put(-1) }
        d.position(0); noise = make(256, 256, d, mip = false, rep = true)
    }

    private fun make(w: Int, h: Int, px: ByteBuffer?, mip: Boolean, rep: Boolean = false, repS: Boolean = rep): Int {
        val t = IntArray(1); G.glGenTextures(1, t, 0); G.glActiveTexture(G.GL_TEXTURE15); G.glBindTexture(G.GL_TEXTURE_2D, t[0])
        G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 4)
        G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, w, h, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, px)
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MIN_FILTER, if (mip) G.GL_LINEAR_MIPMAP_LINEAR else G.GL_LINEAR); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MAG_FILTER, G.GL_LINEAR)
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_WRAP_S, if (repS) G.GL_REPEAT else G.GL_CLAMP_TO_EDGE); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_WRAP_T, if (rep) G.GL_REPEAT else G.GL_CLAMP_TO_EDGE)
        if (mip) G.glGenerateMipmap(G.GL_TEXTURE_2D)
        return t[0]
    }
    fun target(w: Int, h: Int, mip: Boolean): IntArray {
        val t = make(w, h, null, mip); val f = IntArray(1); G.glGenFramebuffers(1, f, 0); G.glBindFramebuffer(G.GL_FRAMEBUFFER, f[0])
        G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, t, 0)
        return intArrayOf(t, f[0])
    }
    fun drop(t: Int, f: Int) { if (t != 0) G.glDeleteTextures(1, intArrayOf(t), 0); if (f != 0) G.glDeleteFramebuffers(1, intArrayOf(f), 0) }
    fun free(o: WxTargets) { drop(o.sceneT, o.sceneF); drop(o.cutT, o.cutF); o.sceneT = 0; o.sceneF = 0; o.cutT = 0; o.cutF = 0; o.w = 0; o.cutW = 0 }

    /** 用到哪张取哪张。贴图坐标朝上，图是朝下存的，所以上下翻过来放；抠好的单片（cut）不翻。 */
    private fun tex(n: String): Int = tex.getOrPut(n) {
        val cut = "-cut" in n; val p = pix(n, cut)
        if (!cut) {
            val row = p.w * 4; val a = ByteArray(row); val b = ByteArray(row)
            for (y in 0 until p.h / 2) { val lo = p.h - 1 - y; p.px.position(y * row); p.px.get(a); p.px.position(lo * row); p.px.get(b); p.px.position(y * row); p.px.put(b); p.px.position(lo * row); p.px.put(a) }
        }
        p.px.position(0)
        make(p.w, p.h, p.px, mip = n != "rime-m.jpg", repS = n == "CL.webp" || n == "woods.png")
    }
    private fun cut(k: Char): Cut {
        val c = cuts.getValue(k); if (c.layers != null) return c
        val j = JSONObject(text(c.f + ".json")); c.w = j.getDouble("w").toFloat(); c.h = j.getDouble("h").toFloat(); c.aw = j.getDouble("aw").toFloat(); c.ah = j.getDouble("ah").toFloat(); c.pad = j.optDouble("pad", 0.0).toFloat()
        val a = j.getJSONArray("layers"); val kinds = mapOf("still" to 1, "rot" to 2, "bend" to 3, "reed" to 4, "bird" to 5)
        c.layers = List(a.length()) { i ->
            val o = a.getJSONObject(i)
            fun arr(n: String, z: Int) = o.optJSONArray(n)?.let { q -> FloatArray(z) { q.optDouble(it, 0.0).toFloat() } } ?: FloatArray(z)
            fun one(n: String, d: Float) = o.optDouble(n, 0.0).toFloat().let { if (it == 0f) d else it }
            Layer(arr("a", 4), arr("p", 2), arr("v", 2), one("l", 1f), one("m", 0f), one("f", 1f), one("g", 0f), kinds.getValue(o.getString("t")))
        }
        return c
    }
    /** 几百帧没用到的湖景先放掉：一张连同缩小的几级有 5 MB。按「多久没用」放，不按离现在多远：天气卡在中午、闹钟卡在清晨，两张一起露着时不能互相挤掉。 */
    private val lakeAge = LongArray(12); private var beat = 0L
    private fun lake(n: Int): Int {
        lakeAge[n] = beat; for (i in 0 until 12) if (beat - lakeAge[i] > 240) tex.remove("L$i.jpg")?.let { drop(it, 0) }
        return tex("L$n.jpg")
    }

    private fun bind(unit: Int, t: Int) { G.glActiveTexture(G.GL_TEXTURE0 + unit); G.glBindTexture(G.GL_TEXTURE_2D, t) }
    private fun full() {
        G.glBindBuffer(G.GL_ARRAY_BUFFER, 0); G.glEnableVertexAttribArray(0); G.glVertexAttribPointer(0, 2, G.GL_FLOAT, false, 0, tri)
        G.glDrawArrays(G.GL_TRIANGLES, 0, 3); G.glDisableVertexAttribArray(0)
    }

    private fun f3(p: Prog, n: String, v: FloatArray) = G.glUniform3f(p.u(n), v[0], v[1], v[2])
    private fun f1(p: Prog, n: String, v: Float) = G.glUniform1f(p.u(n), v)
    private fun nz(v: FloatArray) = FloatArray(3) { v[it] / 255f }
    private fun c3(a: Float, b: Float, c: Float) = floatArrayOf(a, b, c)

    /** 太阳、月亮这一刻在哪、多亮：clouds 算出来，后两遍接着用。 */
    private var sunX = .6f; private var sunY = .6f; private var low = 0f; private var disc = 0f; private var dayP = true; private var starP = 0f
    private var skyOf: WxLive? = null; private var skyX = -1f; private var skyN = 0; private var flashed = false

    private fun lakeAt(x: WxInfo, v: Float): Triple<Int, Int, Float> { val q = Wx.lake(x, v).coerceIn(0f, 11.999f); val i = floor(q).toInt(); return Triple(i, (i + 1) % 12, Wx.sm(.18f, .82f, q - i)) }
    private fun horizon(s: WxScene) = when { s.photo -> 0f; s.vw == "sea" -> .34f; s.vw == "lake" -> .44f; s.vw == "mist" -> .40f; s.pl == 'A' -> .50f; s.pl == 'B' -> .555f; s.pl == 'L' -> .32f; else -> 0f }

    private fun clouds(live: WxLive, l: WxLook, h: Float, t: Float) {
        val x = live.info; val s = x.s; val fl = live.flash; val sm = Wx::sm
        if (skyT == 0) { val o = target(448, 224, true); skyT = o[0]; skyF = o[1] }
        val day = h > 5.7f && h < 18.5f; val k = if (day) (h - 6.5f) / 10.9f else ((h - 18.5f + 24) % 24) / 11.2f
        val lit = Wx.mix(l.li, Wx.mix(c3(74f, 86f, 112f), c3(202f, 211f, 221f), l.l), l.dk); val shd = Wx.mix(l.sh, Wx.mix(c3(26f, 33f, 50f), c3(90f, 103f, 120f), l.l), l.dk)
        val fk = fl * .75f; val gl = 1 - .42f * l.th * (1 - fl * .6f); val v = { c: FloatArray -> FloatArray(3) { c[it] / 255f * gl } }
        val pi = PI.toFloat(); val alt = sin(k.coerceIn(-.08f, 1.08f) * pi); low = if (day) 1 - sm(.12f, .62f, alt) else 0f
        if (day) { sunX = .55f + k * .25f; sunY = .06f + alt * .70f } else { sunX = .52f + k * .30f; sunY = .34f + sin(k * pi) * .36f }
        val hz = horizon(s); val sea = s.vw == "sea"
        if (hz > 0) { if (day) sunY = hz - (if (sea) .10f else .03f) + alt * (.85f - hz) else { sunX = (if (sea) .385f else .56f) + k * (if (sea) .09f else .26f); sunY = hz + (if (sea) .36f else .13f) + sin(k * pi) * (if (sea) .13f else .20f) } }
        if (s.photo && !day) when (s.pl) { 'S' -> { sunX = .40f + k * .12f; sunY = .80f }; 'R' -> { sunX = .72f; sunY = .74f + sin(k * 3.14f) * .08f }; else -> { sunX = .76f; sunY = .80f } }
        disc = (if (day) sm(5.7f, 6.5f, h) * (1 - sm(17.5f, 18.5f, h)) else min(1f, min(k * 40 + .2f, (1 - k) * 40 + .2f))) * max(0f, 1 - l.dk * 2.2f) * (1 - l.rb) *
            (if (s.photo && (day || s.pl == 'M')) 0f else 1f) * (if (s.aur && !day) 0f else 1f) * (if (day && s.pl == 'A' && s.vw != "mist") sm(.25f, .60f, alt) else 1f)
        dayP = day
        if (s.pl == 'L') { val (a, b, q) = lakeAt(x, live.x); val mo = { n: Int -> if (n == 10) 1f else 0f }; disc = Wx.lerp(mo(a), mo(b), q); if (disc > .01f) { dayP = false; sunX = .60f; sunY = .80f } else dayP = l.l > .05f || h > 5 && h < 18 }
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, skyF); G.glViewport(0, 0, 448, 224); G.glUseProgram(fs.id); bind(0, noise); G.glUniform1i(fs.u("N"), 0)
        G.glUniform2f(fs.u("R"), 448f, 224f); f1(fs, "T", t); f1(fs, "cov", l.cl); f1(fs, "dk", l.dk); f1(fs, "day", if (day) 1f else 0f); f1(fs, "fog", l.f)
        f1(fs, "star", max(0f, 1 - l.l * 2.4f - l.du * 1.3f) * max(0f, 1 - l.dk * 1.5f)); f1(fs, "disc", if (s.pl == 'L') 0f else disc); f1(fs, "low", low); f1(fs, "rb", l.rb)
        f3(fs, "M", v(l.m)); f3(fs, "A", v(l.a)); f3(fs, "B", v(l.b)); f3(fs, "litU", v(Wx.mix(lit, c3(222f, 228f, 255f), fk))); f3(fs, "shd", v(Wx.mix(shd, c3(132f, 140f, 182f), fk)))
        f1(fs, "cir", l.ci); f1(fs, "floc", l.fc); f1(fs, "flt", if (s.flat) 1f else 0f); f1(fs, "fl", fl); f1(fs, "seed", live.seed); f1(fs, "hz", hz); G.glUniform2f(fs.u("sun"), sunX, (sunY - hz) / (1 - hz))
        full(); bind(0, skyT); G.glGenerateMipmap(G.GL_TEXTURE_2D)
    }

    /** 每穗草、每片花瓣绕自己的根部动，画到一张透明的图上。 */
    private fun cutouts(o: WxTargets, k: Char, l: WxLook, t: Float, w: Int, h: Int) {
        val c = cut(k); val at = tex(c.f + "-cut.webp")
        if (o.cutW != w || o.cutH != h) { drop(o.cutT, o.cutF); val n = target(w, h, false); o.cutT = n[0]; o.cutF = n[1]; o.cutW = w; o.cutH = h }
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, o.cutF); G.glViewport(0, 0, w, h); G.glClearColor(0f, 0f, 0f, 0f); G.glClear(G.GL_COLOR_BUFFER_BIT)
        G.glUseProgram(cv.id); G.glEnable(G.GL_BLEND); G.glBlendFunc(G.GL_ONE, G.GL_ONE_MINUS_SRC_ALPHA); bind(0, at); G.glUniform1i(cv.u("P"), 0)
        G.glUniform2f(cv.u("AT"), c.aw, c.ah); G.glUniform2f(cv.u("AM"), if (k == 'B') 1 + min(1f, l.r) * .8f else 1f, c.fl); f1(cv, "T", 40 + t % 3600 * c.wk)
        G.glUniform4f(cv.u("CR"), c.cr[0], c.cr[1], c.cr[2], c.cr[3]); G.glUniform4f(cv.u("Gv"), c.g[0], c.g[1], c.g[2], c.g[3])
        for (q in c.layers!!) {
            if (q.kd == 5 && l.l < .05f) continue
            G.glUniform4f(cv.u("a"), q.a[0], q.a[1], q.a[2], q.a[3]); G.glUniform2f(cv.u("p0"), q.p[0], q.p[1]); G.glUniform4f(cv.u("m0"), q.v[0], q.v[1], q.l, q.m)
            G.glUniform4f(cv.u("m1"), 0f, q.f, q.g, 0f); G.glUniform1i(cv.u("Kd"), q.kd); G.glDrawArrays(G.GL_TRIANGLES, 0, 672)
        }
        G.glDisable(G.GL_BLEND)
    }

    private fun plate(live: WxLive, o: WxTargets, l: WxLook, h: Float, t: Float, w: Int, ht: Int) {
        val x = live.info; val s = x.s; val pl = s.pl; val fl = live.flash; val sm = Wx::sm; val lerp = Wx::lerp
        val ck = if (pl == 'S' || pl == 'R' || pl == 'B') pl else ' '
        if (ck != ' ') cutouts(o, ck, l, t, w, ht)
        if (o.w != w || o.h != ht) { drop(o.sceneT, o.sceneF); val n = target(w, ht, true); o.sceneT = n[0]; o.sceneF = n[1]; o.w = w; o.h = ht }
        val lk = if (pl == 'L') lakeAt(x, live.x) else null
        val p1: Int; val p2: Int; val mk: Int
        when {
            lk != null -> { p1 = lake(lk.first); p2 = lake(lk.second); mk = tex("LM.png") }
            ck == 'S' || ck == 'R' -> { p1 = o.cutT; p2 = noise; mk = noise }
            pl == 'I' -> { p1 = tex("rime.jpg"); p2 = noise; mk = tex("rime-m.jpg") }
            pl == 'M' -> { p1 = tex("maple.jpg"); p2 = noise; mk = noise }
            pl == 'A' -> { p1 = tex("A1.jpg"); p2 = tex("A2.jpg"); mk = tex("MA.jpg") }
            pl == 'B' -> { p1 = o.cutT; p2 = noise; mk = tex("MB.jpg") }
            else -> { p1 = noise; p2 = noise; mk = noise }
        }
        val sk = if (ck == 'S' || ck == 'R') tex(cuts.getValue(ck).f + "-sky.jpg") else if (s.skB) tex("SB.jpg") else noise
        val moon = tex("lunar.png"); val woods = tex("woods.png"); val cl = if (s.lay != null) tex("CL.webp") else noise
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, o.sceneF); G.glViewport(0, 0, w, ht); G.glUseProgram(ss.id)
        listOf("K" to skyT, "N" to noise, "MO" to moon, "TR" to woods, "P1" to p1, "P2" to p2, "SK" to sk, "MK" to mk, "CL" to cl).forEachIndexed { i, (n, tx) -> bind(i, tx); G.glUniform1i(ss.u(n), i) }
        val f = { n: String, v: Float -> f1(ss, n, v) }; val v3 = { n: String, v: FloatArray -> f3(ss, n, v) }
        val col = Wx.tone(h); val ll = l.l; val st = max(0f, 1 - ll * 2.4f - l.du * 1.3f) * max(0f, 1 - l.dk * 1.5f) * max(0f, 1 - l.r * 8); starP = st
        G.glUniform2f(ss.u("R"), w.toFloat(), ht.toFloat()); f("T", t % 600); G.glUniform2f(ss.u("sun"), sunX, sunY); f("star", st); f("moon", if (dayP) 0f else disc); f("day", if (dayP) 1f else 0f); f("fog", l.f); f("land", if (s.land) 1f else 0f)
        val fd = Wx.mix(c3(128f, 143f, 156f), col[2], .20f); val fn = c3(30f, 48f, 72f)
        v3("fc", nz(Wx.mix(Wx.mix(fn, fd, ll), Wx.mix(l.m, l.b, .6f), (1 - l.f) * .75f)))
        v3("fl2", if (dayP) Wx.mix(c3(.16f, .14f, .13f), c3(.40f, .27f, .17f), 1 - sm(7f, 10.5f, h)).let { q -> FloatArray(3) { q[it] * l.f } } else c3(.11f * disc, .17f * disc, .24f * disc))
        v3("tc", nz(Wx.mix(c3(5f, 9f, 17f), c3(24f, 34f, 37f), ll)))
        val wetd = min(1f, l.r * 1.1f); val ov = min(1f, l.dk * 2.2f); val b = pl == 'B'
        val we = (if (b) lerp(1.65f, 1.42f, ov) else lerp(1f, .80f, ov)) * (1 - .14f * wetd) * (1 - .14f * l.th) * (1 + fl * .9f) * (if (b) 1 + .8f * min(1f, sm(18f, 19.2f, h) + 1 - sm(5f, 6f, h)) else 1f)
        val gm = c3(lerp(1f, .90f, ov), lerp(1f, .97f, ov), lerp(1f, 1.05f, ov)); val gn = gainAt(h).let { q -> FloatArray(3) { q[it] * we * gm[it] } }
        val w2 = if (pl == 'A') (if (h > 12) sm(16f, 16.8f, h) * (1 - sm(18f, 19f, h)) else sm(5f, 5.9f, h) * (1 - sm(7f, 8.4f, h))) * (1 - ov * .85f) else 0f; val dn = sm(18f, 19.2f, h) + 1 - sm(5f, 6f, h)
        val sea = s.vw == "sea"
        f("hz", horizon(s)); f("wl", if (lk != null) .32f else if (s.vw == "lake") .30f else if (sea) .34f else 0f); f("wav", if (sea) 1f else if (lk != null) .22f else 0f)
        f("crop", if (s.vw == "lake") 1f else if (s.vw == "mist") 2f else 0f); f("mist", if (s.vw == "mist") 1f else 0f); f("lmist", if (lk != null) lerp(MIST[lk.first], MIST[lk.second], lk.third) else 0f)
        if (lk != null) { starP = lerp(STARS[lk.first], STARS[lk.second], lk.third); f("star", starP) }
        f("city", if (s.vw == "city") lerp(1f, 0f, sm(.2f, .9f, ll)) else 0f)
        f("aur", if (lk != null) lerp(AUR[lk.first], AUR[lk.second], lk.third) * .8f else if (s.aur) starP * (.75f + .25f * sin(t / 7)) else 0f)
        val wm = if (dayP) Wx.mix(c3(1f, .90f, .70f), c3(1f, .46f, .20f), low) else c3(.62f, .76f, 1f)
        v3("fl3", FloatArray(3) { wm[it] * (if (dayP) disc else .15f * disc) }); v3("glc", FloatArray(3) { wm[it] * disc * (if (dayP) .85f else .42f) }); v3("hcw", nz(l.b))
        f("pl", when (pl) { ' ' -> 0f; 'A' -> 1f; 'B' -> 2f; 'L' -> 3f; 'S', 'R' -> 4f; else -> 5f }); f("gcut", if (b) 1f else 0f)
        val h0 = when (pl) { 'S' -> 17.3f; 'R' -> 17f; 'I' -> 7.6f; 'M' -> 8f; else -> 0f }; var pg = c3(1f, 1f, 1f); var sw = 0f; val cutP = ck == 'S' || ck == 'R'
        // 照片是在某个钟点拍的：别的钟点按那时的光换算；阴雨雪压暗、压灰一点
        if (h0 > 0) { val x0 = gainAt(h0); val g1 = gainAt(h); val gy = lerp(1f, .72f, ov) * (1 + fl * .7f) * (if (cutP) 1f else 1 + .7f * min(1f, dn)); pg = FloatArray(3) { min(1.12f, g1[it] / x0[it]) * gy }; if (cutP) sw = (if (h > 12) 1 - sm(17.7f, 18.9f, h) else 0f) * (1 - ov * .9f) }
        v3("pg", pg); f("sw", sw); f("flp", if (cutP) cuts.getValue(ck).fl else 1f)
        if (cutP) { val c = cut(ck); val q = c.cr; val p = c.pad; G.glUniform4f(ss.u("skc"), (q[0] + p) / (c.w + 2 * p), 1 - (q[1] + q[3] + p) / (c.h + 2 * p), q[2] / (c.w + 2 * p), q[3] / (c.h + 2 * p)) } else G.glUniform4f(ss.u("skc"), 0f, 0f, 1f, 1f)
        f("noon", if (h0 > 0 && !cutP) sm(8.5f, 11f, h) * (1 - sm(14.5f, 16.5f, h)) else 0f); f("mfog", if (pl == 'M') max(l.f, lerp(1f, .12f, sm(8f, 11.5f, h)) + .45f * sm(19f, 23f, h)) else 0f)
        f("psky", if (s.skB) min(1f, ov * 1.3f) else 0f); f("gray", if (s.skB) 1f else 0f); f("nat", sm(7.6f, 9f, h) * (1 - sm(15f, 16.2f, h))); f("wind", if (s.skB) .075f else .040f); f("w2", lk?.third ?: w2)
        f("sat", lerp(if (b) 1.1f else 1.04f, .84f, ov) * (1 - .08f * wetd) * (1 - .55f * l.sn)); f("nite", min(1f, dn)); f("snow", if (s.photo) 0f else min(1f, l.sn))
        f("hza", min(1f, .16f + .10f * l.du + .13f * wetd + .40f * l.sn + .06f * ov)); f("cs", (1 - ov) * sm(.5f, 1f, ll) * .34f); f("fl", fl); f("seed", live.seed); f("lowl", l.du)
        f("lamp", if (s.vw.isNotEmpty()) 0f else max(1 - sm(.05f, .75f, ll), .62f * ov * (if (l.sn > .05f || wetd > .2f) 1f else .3f))); f("smk", if (l.th > .5f) 0f else .62f * (1 - wetd * .7f) * (if (pl == 'A' && s.vw.isEmpty()) 1f else 0f))
        G.glUniform2f(ss.u("skv"), if (s.skB) .375f else 0f, if (s.skB) 1.6f else 1f); v3("gain", gn)
        val sg = gainAt(h); val se = 1.3f * (1 - .04f * wetd) * (1 - .24f * l.th) * (1 + fl * 1.3f) * (1 + .7f * min(1f, dn))
        v3("skg", c3(sg[0] * lerp(.97f, .88f, wetd) * se, sg[1] * lerp(1f, .98f, wetd) * se, sg[2] * lerp(1.04f, 1.16f, wetd) * se)); v3("litc", nz(l.li)); v3("shc", nz(l.sh))
        f("cx", if (s.lay != null) 1f else 0f)
        s.lay?.forEachIndexed { i, q ->
            // 白云只在晴天、多云时出来；真下起雨雪、阴下来，就让给灰云
            val op = (if (lk != null) lerp(LAY[lk.first][i], LAY[lk.second][i], lk.third) else if (s.skB) (if (i < 2) ov else 0f) else 1f) * (if (s.skB) 1f else 1 - min(1f, ov * 1.2f)); v3("l$i", c3(q[0] * op, q[1], q[2]))
        }
        if (s.lay != null) {
            val li = nz(l.li); val sh = nz(l.sh); val bk = l.du
            if (s.skB) { val e = (sg[0] + sg[1]) / 2 * se; v3("cS", c3(.34f * e, .36f * e, .38f * e)); v3("cL", c3(.26f * e, .27f * e, .28f * e)); v3("cB", c3(fl * .5f, fl * .5f, fl * .6f)) }
            else { val n = 1 - sm(0f, .4f, ll); val bb = c3(1.10f, .92f, .80f); v3("cS", FloatArray(3) { sh[it] * lerp(lerp(1f, .86f, bk), 1.25f, n) }); v3("cL", FloatArray(3) { li[it] * lerp(lerp(1f, .22f, bk), .62f, n) }); v3("cB", FloatArray(3) { li[it] * lerp(bk * bb[it], .16f, n) }) }
        }
        full(); bind(0, o.sceneT); G.glGenerateMipmap(G.GL_TEXTURE_2D)
    }

    /** 画一帧到现在这块面上。w、h 是像素；t 秒。 */
    fun draw(live: WxLive, o: WxTargets, t: Float, w: Int, h: Int, out: Int = 0, still: Boolean = false, q: Float = 1f) {
        beat++; val x = live.info; val v = live.x; val l = Wx.blend(x, v); val hr = Wx.hour(x, v)
        live.storm(t, l.th, still)
        G.glDisable(G.GL_BLEND)
        // 天每三帧算一次就够；换了卡、正在拖、打闪时当帧就算
        if (skyOf !== live || skyX != v || live.flash > 0 || flashed || skyN++ % 3 == 0) { clouds(live, l, hr, t); skyOf = live; skyX = v; flashed = live.flash > 0 }
        plate(live, o, l, hr, t, max(2, (w * q).toInt()), max(2, (h * q).toInt()))
        val r = live.rain ?: WxRain(this, live.drips).also { live.rain = it }
        r.step(t, l.r)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, out); G.glViewport(0, 0, w, h); G.glUseProgram(gs.id)
        bind(0, o.sceneT); bind(1, noise); bind(2, if (l.r > .02f && r.dropT != 0) r.dropT else blank); bind(3, if (l.r > .02f && r.fogT != 0) r.fogT else blank)
        G.glUniform1i(gs.u("K"), 0); G.glUniform1i(gs.u("N"), 1); G.glUniform1i(gs.u("DR"), 2); G.glUniform1i(gs.u("FG"), 3)
        G.glUniform2f(gs.u("R"), w.toFloat(), h.toFloat()); f1(gs, "T", t % 600); f1(gs, "rain", l.r); f1(gs, "ice", min(1f, l.sn)); f1(gs, "sv", if (dayP) disc * (1 - min(1f, l.sn)) else 0f); f1(gs, "low", low); f1(gs, "star", starP)
        G.glUniform2f(gs.u("sun"), sunX, sunY); f3(gs, "rc", Wx.mix(c3(.48f, .55f, .70f), c3(.92f, .96f, 1f), min(1f, l.l + live.flash)))
        full()
    }

    private var lf: Prog? = null
    /** 生活卡片：只有湖、天光、星星、薄雾，一遍直接上屏。 */
    fun life(v: LifeLive, t: Float, w: Int, h: Int, out: Int = 0) {
        beat++; val p = lf ?: Prog(link(VS, text("life.glsl"), "p")).also { lf = it }; val hr = v.hour; val (a, b, k) = Life.plates(hr); val pa = lake(a); val pb = lake(b); val mk = tex("LM.png")
        G.glDisable(G.GL_BLEND); G.glBindFramebuffer(G.GL_FRAMEBUFFER, out); G.glViewport(0, 0, w, h); G.glUseProgram(p.id)
        listOf("A" to pa, "B" to pb, "MK" to mk, "N" to noise, "O" to blank).forEachIndexed { i, (n, tx) -> bind(i, tx); G.glUniform1i(p.u(n), i) }
        G.glUniform2f(p.u("R"), w.toFloat(), h.toFloat()); f1(p, "T", t % 600); f1(p, "k", k); f1(p, "hz", v.hz); f1(p, "star", Life.star(hr)); f1(p, "nite", Life.night(hr)); f1(p, "dim", v.dim); f1(p, "boat", v.boat)
        f1(p, "road", 0f); f1(p, "s", 0f); f1(p, "car", 0f); f1(p, "jx", 0f); G.glUniform3f(p.u("tint"), 1f, 1f, 1f); G.glUniform4f(p.u("at"), -1f, -1f, -1f, -1f); G.glUniform4f(p.u("hot"), 2f, -1f, 0f, 0f)
        full()
    }

    fun freeRain(live: WxLive) { live.rain?.free(); live.rain = null }
}

/**
 * 玻璃上的水珠：小的停着慢慢长大，够重了才滑；走走停停、左右蛇行，撞上谁就吃掉谁，身后留几颗碎珠，把雾擦出一道。
 * 坐标按 280×140 的卡算。算在这里，画在显卡上：micro 是贴在玻璃上不动的细珠（一直攒着），drop 是每帧重画的整张，fog 是雾。
 */
internal class WxRain(private val gl: WxGl, private val drips: ConcurrentLinkedQueue<FloatArray>) {
    private class D(var x: Float, var y: Float, var r: Float, var tp: Float, var cr: Float, var ph: Float, val sq: Float) { var v = 0f; var go = 0; var ds = 0f; var dead = false; var fresh = false }
    private val w = 280f; private val h = 140f; private val pw = 490; private val ph = 245
    private val rnd = Random(); private fun q() = rnd.nextFloat()
    private var ds = ArrayList<D>(); private var on = false; private var last = -1f; private var mb = 0f; private var fogAt = 0f
    var dropT = 0; private var dropF = 0; private var micT = 0; private var micF = 0; var fogT = 0; private var fogF = 0
    private var buf = FloatArray(6 * 6 * 1024); private var n = 0
    private var fb = WxGl.floats(FloatArray(buf.size))

    private fun quad(cx: Float, cy: Float, ux: Float, uy: Float, vx: Float, vy: Float, qx: Float, qy: Float, k0: Float, k1: Float) {
        if (n + 36 > buf.size) { buf = buf.copyOf(buf.size * 2); fb = WxGl.floats(FloatArray(buf.size)) }
        for (i in 0 until 6) {
            val a = if (i == 1 || i == 2 || i == 4) 1f else -1f; val b = if (i == 2 || i == 4 || i == 5) 1f else -1f
            val x = cx + ux * a + vx * b; val y = cy + uy * a + vy * b
            buf[n++] = x / w * 2 - 1; buf[n++] = 1 - y / h * 2; buf[n++] = a * qx; buf[n++] = b * qy; buf[n++] = k0; buf[n++] = k1
        }
    }
    private fun bead(x: Float, y: Float, rx: Float, ry: Float) = quad(x, y, rx * 1.28f, 0f, 0f, ry * 1.28f, 1f, 1f, 1f, 0f)
    /** 从 (a) 抹到 (b)，粗 r（半径），浓 o。 */
    private fun wipe(ax: Float, ay: Float, bx: Float, by: Float, r: Float, o: Float) {
        val l = hypot(bx - ax, by - ay).coerceAtLeast(.01f); val ux = (bx - ax) / l; val uy = (by - ay) / l; val e = l / 2 + r * 1.2f; val s = r * 1.2f
        quad((ax + bx) / 2, (ay + by) / 2, ux * e, uy * e, -uy * s, ux * s, e / r, 1.2f, o, l / 2 / r)
    }
    private fun flush(f: Int, kd: Float, erase: Boolean, tw: Int, th: Int) {
        if (n == 0) return
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, f); G.glViewport(0, 0, tw, th); G.glUseProgram(gl.bead.id); G.glUniform1f(gl.bead.kd, kd); G.glEnable(G.GL_BLEND)
        G.glBlendFunc(if (erase) G.GL_ZERO else G.GL_ONE, G.GL_ONE_MINUS_SRC_ALPHA)
        fb.position(0); fb.put(buf, 0, n); G.glBindBuffer(G.GL_ARRAY_BUFFER, 0)
        for (i in 0..2) { fb.position(i * 2); G.glEnableVertexAttribArray(i); G.glVertexAttribPointer(i, 2, G.GL_FLOAT, false, 24, fb) }
        G.glDrawArrays(G.GL_TRIANGLES, 0, n / 6)
        for (i in 0..2) G.glDisableVertexAttribArray(i)
        G.glDisable(G.GL_BLEND); n = 0
    }
    private fun clear(f: Int, a: Float) { G.glBindFramebuffer(G.GL_FRAMEBUFFER, f); G.glClearColor(a, a, a, a); G.glClear(G.GL_COLOR_BUFFER_BIT) }
    private fun new(x: Float, y: Float, r: Float) = D(x, y, r, q() * 3, 3.3f + q() * 2.3f, q() * 9, .88f + q() * .26f)
    private fun micro(k: Int) { repeat(k) { val s = .42f + q().pow(2.5f) * 1.15f; bead(q() * w, q() * h, s * (.9f + q() * .25f), s) } }

    fun step(t: Float, r: Float) {
        if (r < .02f) { on = false; ds.clear(); last = t; return }
        val fresh = !on; on = true
        // 同一拍里两块面（聊天里那张和悬浮那张）都来画：只往前走一次
        if (!fresh && t == last) return
        if (dropT == 0) { gl.target(pw, ph, false).let { dropT = it[0]; dropF = it[1] }; gl.target(pw, ph, false).let { micT = it[0]; micF = it[1] }; gl.target(140, 70, false).let { fogT = it[0]; fogF = it[1] } }
        val dt = if (fresh) 0f else (t - last).coerceIn(0f, .034f); last = t
        if (fresh) { clear(micF, 0f); clear(fogF, 1f); ds.clear(); micro((900 * min(1f, r + .25f)).toInt()); repeat((95 * min(1f, r + .15f)).toInt()) { ds.add(new(q() * w, q() * h, 1.3f + q().pow(2) * 3.6f)) } }
        mb += dt * 120 * r; if (mb > 1) { micro(mb.toInt()); mb %= 1f }
        flush(micF, 0f, false, pw, ph)
        if (q() < dt * 22 * r && ds.size < 150) ds.add(new(q() * w, q().pow(1.5f) * h * .9f, 1.2f + q().pow(2) * 3.2f))
        fogAt += dt; if (fogAt > .12f) { fogAt = 0f; quad(w / 2, h / 2, w / 2, 0f, 0f, h / 2, 1f, 1f, .02f, 0f); flush(fogF, 2f, false, 140, 70) }
        val trail = ArrayList<FloatArray>(); val born = ArrayList<D>()
        for (o in ds) {
            if (o.dead) continue
            if (o.go == 0) { o.r += dt * r * (.10f + .05f * o.sq); o.tp -= dt; if (o.r > o.cr && o.tp < 0) { o.go = 1; o.tp = .35f + q() * 1.1f }; continue }
            o.tp -= dt; val vm = 38 + o.r * o.r * 4.2f
            if (o.go == 1) { o.v += (vm - o.v) * min(1f, dt * 3.8f); if (o.tp < 0) { o.go = 2; o.tp = .12f + q() * .65f } } else { o.v *= exp(-dt * 9); if (o.tp < 0) { o.go = 1; o.tp = .30f + q() * 1.2f } }
            o.ph += dt * (1.5f + o.v * .045f); val dy = o.v * dt; val dx = sin(o.ph) * sin(o.ph * .37f + 1) * dy * .55f; val x0 = o.x; val y0 = o.y; o.x += dx; o.y += dy; o.ds += dy
            trail.add(floatArrayOf(x0, y0 - 1, o.x, o.y, o.r))
            if (o.ds > o.r * (1.6f + o.sq * 2.2f) && o.v > 14) { o.ds = 0f; val s = o.r * (.16f + q() * .24f); born.add(new(o.x + (q() - .5f) * o.r * .5f, o.y - o.r * 1.5f, s).also { it.cr = 9f }); o.r *= .982f }
            for (p in ds) if (p !== o && !p.dead && abs(p.x - o.x) < o.r + p.r && hypot(p.x - o.x, (p.y - o.y) * .8f) < (o.r + p.r) * .82f && (p.go == 0 || p.r <= o.r)) {
                p.dead = true; o.r = min(7.6f, cbrt(o.r * o.r * o.r + p.r * p.r * p.r)); o.x += (p.x - o.x) * .25f; o.v += 22; o.go = 1; o.tp = max(o.tp, .25f)
            }
            if (o.r < 2.1f) { o.go = 0; o.cr = 9f }
            if (o.y > h - 5) { o.dead = true; if (drips.size < 24) drips.add(floatArrayOf(o.x / w, min(1.5f, o.r * .24f))) }
        }
        for (k in trail) wipe(k[0], k[1], k[2], k[3], k[4] * .95f, 1f); flush(micF, 1f, true, pw, ph)
        for (k in trail) wipe(k[0], k[1], k[2], k[3], k[4] * .95f, .55f); flush(fogF, 1f, true, 140, 70)
        ds.removeAll { it.dead }; ds.addAll(born); if (ds.size > 210) ds = ArrayList(ds.subList(ds.size - 210, ds.size))
        // 整张 = 细珠 + 大珠：先把细珠那张原样搬过来，再叠大的
        G.glBindFramebuffer(G.GL_READ_FRAMEBUFFER, micF); G.glBindFramebuffer(G.GL_DRAW_FRAMEBUFFER, dropF); G.glBlitFramebuffer(0, 0, pw, ph, 0, 0, pw, ph, G.GL_COLOR_BUFFER_BIT, G.GL_NEAREST)
        for (o in ds) {
            val e = min(.75f, o.v * .005f)
            if (e > .06f) bead(o.x - cos(o.ph) * o.r * .10f * e, o.y - o.r * (1.05f + e * .8f), o.r * (.70f - e * .12f), o.r * (.80f + e * .5f))
            bead(o.x, o.y, o.r * (1.04f - e * .10f) * (2 - o.sq).pow(.5f), o.r * (1 + e * .28f) * o.sq.pow(.5f))
        }
        flush(dropF, 0f, false, pw, ph)
    }

    fun free() { gl.drop(dropT, dropF); gl.drop(micT, micF); gl.drop(fogT, fogF); dropT = 0; micT = 0; fogT = 0 }
}
