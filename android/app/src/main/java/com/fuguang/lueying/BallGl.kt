package com.fuguang.lueying

import android.opengl.GLES30 as G
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** 界面写、画的线程读：现在什么状态、声音多大、球多大、底色、手指在做什么。 */
internal class BallIn {
    /** 0 在听，1 在想，2 在说，3 静音。 */
    @Volatile var st = 0
    @Volatile var mic = 0f
    @Volatile var amp = 0f
    val bands = FloatArray(45)
    /** 球的单位长度（像素），由屏幕中间的空地算出来。 */
    @Volatile var unit = 0f
    @Volatile var bg = floatArrayOf(.922f, .906f, .875f)
    /** 打断那一下：松一口气再合上。 */
    @Volatile var puff = false

    // 手指：按住不动是拨沙，滑动是转
    @Volatile var press = false
    @Volatile var held = false
    @Volatile var px = 0f
    @Volatile var py = 0f
    private var dx = 0f; private var dy = 0f; private var vx = 0f; private var vy = 0f; private var fling = false
    @Synchronized fun down() { held = true; press = true; dx = 0f; dy = 0f; vx = 0f; vy = 0f; fling = true }
    /** 角度（弧度）和这一下隔了几秒。 */
    @Synchronized fun move(a: Float, b: Float, h: Float) {
        dx += a; dy += b
        vx += ((a / h).coerceIn(-7f, 7f) - vx) * .35f; vy += ((b / h).coerceIn(-7f, 7f) - vy) * .35f
    }
    @Synchronized fun up(still: Boolean) { if (still) { vx = 0f; vy = 0f }; held = false; press = false; fling = true }
    /** 取走攒下的转动：[左右, 上下, 新余劲左右, 新余劲上下, 有没有新余劲]。 */
    @Synchronized fun take(o: FloatArray) { o[0] = dx; o[1] = dy; o[2] = vx; o[3] = vy; o[4] = if (fling) 1f else 0f; dx = 0f; dy = 0f; fling = false }
}

/*
 * 语音页的沙球（原型 LjayVufTprTdAYTbALBiK9）。着色器在 assets/ball，和原型一样，只多了「刚放进来的沙直接就位」。
 * 每帧：六条绸的形状和朝向在这里算好传上去 → 每粒沙往自己的位置淌一步（变换反馈，存着上一帧的位置和速度）→
 * 先记下哪一面在前 → 画被挡住的 → 画前面的。只碰 GLES30 和纯计算，管线程的在 BallSky.kt。
 */
internal class BallGl(private val text: (String) -> String, private val inp: BallIn) {
    private class Prog(val id: Int) { private val m = HashMap<String, Int>(); fun u(n: String) = m.getOrPut(n) { G.glGetUniformLocation(id, n) } }
    private class Rib(val wild: Double, val w: Double, val ww: Double, val s: Double)

    companion object {
        const val FULL = 900_000
        private const val TN = 96; private const val VN = 11; private const val GN = TN + 1
        private const val CN = 32; private const val CELL = 8
        private val RIBS = listOf(
            doubleArrayOf(.4, .22, .55), doubleArrayOf(.8, .12, .65), doubleArrayOf(1.05, .08, .50),
            doubleArrayOf(.4, .24, .60), doubleArrayOf(.75, .10, .42), doubleArrayOf(1.1, .05, .34),
        ).mapIndexed { i, q -> Rib(q[0], q[1], q[2], i * 2.399 + 1.3) }

        /* 声音怎么推沙球：每条绸听一段频率，声音来了舒展开、推过一道浪，没声音就是安静的沙球。你说话时蓝、青动得多，她说话时粉、黄动得多。 */
        private val EAR = arrayOf(floatArrayOf(.6f, .6f, 1f, .6f, 1f, .6f), floatArrayOf(.3f, .3f, .3f, .3f, .3f, .3f), floatArrayOf(1f, 1f, .6f, 1f, .6f, 1f), FloatArray(6))
        private val RATE = floatArrayOf(1f, 1.7f, 1.15f, .35f)
        private val SIZE = floatArrayOf(.62f, .54f, .635f, .56f)
        private const val WAVE = .15; private const val OPEN = .34; private const val SWELL = .05f
        private val HUE = intArrayOf(228, 64, 124, 255, 144, 180, 232, 170, 0, 255, 214, 70, 30, 64, 190, 90, 136, 236, 228, 64, 124, 255, 144, 180, 0, 148, 150, 76, 206, 196, 232, 170, 0, 255, 214, 70)
            .let { v -> FloatArray(v.size) { v[it] / 255f } }

        private fun h1(n: Double): Double { val s = sin(n * 127.1) * 43758.5453; return s - floor(s) }
        private fun noise(x0: Double, s: Double): Double {
            val x = x0 + s * 57.3; val i = floor(x); val f = x - i; val u = f * f * f * (f * (f * 6 - 15) + 10)
            return (h1(i) * (1 - u) + h1(i + 1) * u) * 2 - 1
        }
        private fun mat(a: Double, b: Double, c: Double, o: DoubleArray) {
            val ca = cos(a); val sa = sin(a); val cb = cos(b); val sb = sin(b); val cc = cos(c); val sc = sin(c)
            o[0] = cb * cc; o[1] = cb * sc; o[2] = -sb
            o[3] = sa * sb * cc - ca * sc; o[4] = sa * sb * sc + ca * cc; o[5] = sa * cb
            o[6] = ca * sb * cc + sa * sc; o[7] = ca * sb * sc - sa * cc; o[8] = ca * cb
        }
        private fun floats(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        private fun floats(v: FloatArray): FloatBuffer = floats(v.size).also { it.put(v); it.position(0) }

        /** 转动：a 左右，b 上下，都按屏幕的方向，乘在已有的姿态前面。 */
        internal fun spin(a: Double, b: Double, m: DoubleArray): DoubleArray {
            val c = cos(a); val s = sin(a); val cb = cos(b); val sb = sin(b); val r = DoubleArray(9)
            for (k in 0..2) {
                val x = c * m[k] + s * m[6 + k]; val y = m[3 + k]; val z = -s * m[k] + c * m[6 + k]
                r[k] = x; r[3 + k] = cb * y - sb * z; r[6 + k] = sb * y + cb * z
            }
            return r
        }
        /** 转多了会走样，扶正。 */
        internal fun tidy(m: DoubleArray): DoubleArray {
            val l = sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]); val x0 = m[0] / l; val x1 = m[1] / l; val x2 = m[2] / l
            val k = x0 * m[3] + x1 * m[4] + x2 * m[5]; var y0 = m[3] - k * x0; var y1 = m[4] - k * x1; var y2 = m[5] - k * x2
            val n = sqrt(y0 * y0 + y1 * y1 + y2 * y2); y0 /= n; y1 /= n; y2 /= n
            return doubleArrayOf(x0, x1, x2, y0, y1, y2, x1 * y2 - x2 * y1, x2 * y0 - x0 * y2, x0 * y1 - x1 * y0)
        }
    }

    private val mesh = FloatArray(6 * GN * VN * 3); private val pl = FloatArray(mesh.size); private val no = FloatArray(mesh.size)
    private val bufs = arrayOf(floats(mesh.size), floats(mesh.size), floats(mesh.size))
    private val env = FloatArray(6); private val vel = FloatArray(6); private val di = FloatArray(6); private val ve = FloatArray(6)
    private val mb = DoubleArray(9); private val mb2 = DoubleArray(9); private val mid = DoubleArray(3); private var hasMid = false; private var lagged = false
    private var lvl = 0f; private var size0 = SIZE[0]; private var rate = 1.0; private var dim = 0f; private var wph = 0.0; private var t = 0.0; private var sky = 40.0
    private var u = 0f; private var had = 0; private var poke = 0f; private var wx = 0.0; private var wy = 0.0
    private var pose = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
    private val hand = FloatArray(5); private val rot = FloatArray(9)

    private lateinit var sim: Prog; private lateinit var dustP: Prog; private lateinit var meshP: Prog
    private val vbo = IntArray(2); private val vao = IntArray(2); private var mvao = 0; private var tf = 0; private val tex = IntArray(4); private var ic = 0; private var cur = 0

    private fun shader(kind: Int, src0: String, name: String): Int {
        // 注释去掉再交给驱动：有的驱动不认中文
        val src = src0.lineSequence().joinToString("\n") { it.substringBefore("//") }
        val o = G.glCreateShader(kind); G.glShaderSource(o, src); G.glCompileShader(o)
        val ok = IntArray(1); G.glGetShaderiv(o, G.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "着色器 $name 没编过：" + G.glGetShaderInfoLog(o).orEmpty().take(500) }
        return o
    }
    private fun prog(v: String, f: String, back: Array<String>? = null): Prog {
        val q = G.glCreateProgram(); val a = shader(G.GL_VERTEX_SHADER, text("lib.vert") + text(v), v); val b = shader(G.GL_FRAGMENT_SHADER, text(f), f)
        G.glAttachShader(q, a); G.glAttachShader(q, b)
        if (back != null) G.glTransformFeedbackVaryings(q, back, G.GL_INTERLEAVED_ATTRIBS)
        G.glLinkProgram(q); G.glDeleteShader(a); G.glDeleteShader(b)
        val ok = IntArray(1); G.glGetProgramiv(q, G.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "着色器 $v 没连上：" + G.glGetProgramInfoLog(q).orEmpty().take(500) }
        return Prog(q)
    }

    /** 建不起来就抛出原因，外面留着那张静止的沙球。 */
    fun init() {
        sim = prog("sim.vert", "nul.frag", arrayOf("oA", "oB")); dustP = prog("dust.vert", "dust.frag"); meshP = prog("mesh.vert", "nul.frag")
        val a = IntArray(1)
        G.glGenTransformFeedbacks(1, a, 0); tf = a[0]
        G.glGenBuffers(2, vbo, 0); G.glGenVertexArrays(2, vao, 0)
        for (i in 0..1) {
            G.glBindVertexArray(vao[i]); G.glBindBuffer(G.GL_ARRAY_BUFFER, vbo[i]); G.glBufferData(G.GL_ARRAY_BUFFER, FULL * 32, null, G.GL_DYNAMIC_COPY)
            for (l in 0..1) { G.glEnableVertexAttribArray(l); G.glVertexAttribPointer(l, 4, G.GL_FLOAT, false, 32, l * 16) }
        }
        G.glBindVertexArray(0)
        ribbons(); centre(0f); faces(0f)
        G.glGenTextures(4, tex, 0); G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 4)
        for (k in 0..2) {
            G.glActiveTexture(G.GL_TEXTURE0 + k); G.glBindTexture(G.GL_TEXTURE_2D, tex[k])
            for (p in intArrayOf(G.GL_TEXTURE_MIN_FILTER, G.GL_TEXTURE_MAG_FILTER)) G.glTexParameteri(G.GL_TEXTURE_2D, p, G.GL_NEAREST)
            for (p in intArrayOf(G.GL_TEXTURE_WRAP_S, G.GL_TEXTURE_WRAP_T)) G.glTexParameteri(G.GL_TEXTURE_2D, p, G.GL_CLAMP_TO_EDGE)
            G.glTexStorage2D(G.GL_TEXTURE_2D, 1, G.GL_RGB32F, VN, 6 * GN)
        }
        G.glActiveTexture(G.GL_TEXTURE3); G.glBindTexture(G.GL_TEXTURE_3D, tex[3])
        for (p in intArrayOf(G.GL_TEXTURE_MIN_FILTER, G.GL_TEXTURE_MAG_FILTER)) G.glTexParameteri(G.GL_TEXTURE_3D, p, G.GL_LINEAR)
        for (p in intArrayOf(G.GL_TEXTURE_WRAP_S, G.GL_TEXTURE_WRAP_T, G.GL_TEXTURE_WRAP_R)) G.glTexParameteri(G.GL_TEXTURE_3D, p, G.GL_REPEAT)
        G.glTexImage3D(G.GL_TEXTURE_3D, 0, G.GL_RGBA16F, CN, CN, CN, 0, G.GL_RGBA, G.GL_FLOAT, curl())
        // 记前后的那张网
        val g = FloatArray(6 * GN * VN * 2); val ix = ShortArray(6 * TN * (VN - 1) * 6); var o = 0; var q = 0
        for (r in 0 until 6) for (i in 0 until GN) for (k in 0 until VN) {
            val v = (r * GN + i) * VN + k; g[o++] = k.toFloat(); g[o++] = (r * GN + i).toFloat()
            if (i < TN && k < VN - 1) for (e in intArrayOf(v, v + 1, v + VN, v + 1, v + VN + 1, v + VN)) ix[q++] = e.toShort()
        }
        ic = q
        val two = IntArray(2); G.glGenBuffers(2, two, 0); G.glGenVertexArrays(1, a, 0); mvao = a[0]; G.glBindVertexArray(mvao)
        G.glBindBuffer(G.GL_ARRAY_BUFFER, two[0]); G.glBufferData(G.GL_ARRAY_BUFFER, g.size * 4, floats(g), G.GL_STATIC_DRAW)
        G.glEnableVertexAttribArray(0); G.glVertexAttribPointer(0, 2, G.GL_FLOAT, false, 0, 0)
        val ib: ShortBuffer = ByteBuffer.allocateDirect(ix.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().also { it.put(ix); it.position(0) }
        G.glBindBuffer(G.GL_ELEMENT_ARRAY_BUFFER, two[1]); G.glBufferData(G.GL_ELEMENT_ARRAY_BUFFER, ix.size * 2, ib, G.GL_STATIC_DRAW)
        G.glBindVertexArray(0); G.glBindBuffer(G.GL_ARRAY_BUFFER, 0)
        G.glDisable(G.GL_DITHER)
    }

    /** 音量表和六根弹簧：起得快、落得慢。 */
    private fun voice(dt: Float) {
        val st = inp.st; val raw = if (st == 0) inp.mic else if (st == 2) inp.amp else 0f
        lvl += (raw - lvl) * min(1f, dt * (if (raw > lvl) 14f else 3.5f))
        for (i in 0 until 6) {
            var b = 0f
            if (st == 0) { for (k in 0 until 7) b = max(b, inp.bands[2 + i * 7 + k]); b = .55f * b + .45f * raw }
            else if (st == 2) b = raw * (.7f + .3f * sin(t * (3 + i * 1.3) + i * 2).toFloat())
            val k = 90f + i * 14; vel[i] += (k * (b * EAR[st][i] - env[i]) - 1.56f * sqrt(k) * vel[i]) * dt; env[i] += vel[i] * dt
        }
        val e = 1 - exp(-dt * 3); rate += (RATE[st] - rate) * e; size0 += (SIZE[st] - size0) * e; dim += ((if (st == 3) 1f else 0f) - dim) * e; wph += dt * (2.2 + lvl * 3)
    }

    /** 六条绸此刻的样子，算法照原型的 ribbons()。 */
    private fun ribbons() {
        val t = sky; var o = 0
        for (ri in 0 until 6) {
            val r = RIBS[ri]; val e = max(0f, env[ri]).toDouble(); val s = r.s
            fun n(f: Double, k: Int) = noise(t * f, s + k)
            val wild = r.wild * (.72 + .28 * n(.13, 1)) * (1 + OPEN * .5 * e)
            mat(s * 2.1 + t * .11 + n(.10, 2) * 1.5, s * 3.7 + t * .083 + n(.12, 3) * 1.3, s + t * .06 + n(.08, 4) * 1.6, mb)
            val p0 = s + t * .31 + n(.2, 5) * 1.4; val p1 = s * 1.7 - t * .23 + n(.17, 6) * 1.6; val p2 = s * 2.9 + t * .19
            val q0 = s * 4.1 - t * .27 + n(.21, 7) * 1.2; val q1 = s * .6 + t * .35; val q2 = s * 3.3 - t * .16 + n(.15, 8) * 1.8
            val a0 = s + t * .29; val a1 = s * 2.3 - t * .21; val a2 = s * 1.1 + t * .25 + n(.19, 10)
            val b0 = s * 3 - t * .33; val b1 = s * 1.9 + t * .27 + n(.16, 11); val b2 = s * .4 + t * .37
            val c1 = .315 * wild; val c2 = .136 * wild; val c3 = .42 * wild; val sh = (.93 - .20 * min(1.0, wild)) * .92
            val w0 = r.w * (1 + n(.14, 12) * .8) * (1 + OPEN * e); val w1 = r.ww * (1 + n(.18, 13) * .45) * (1 + OPEN * e); val sk = .22 * wild; val op = .35 * n(.11, 14)
            val m0 = sin(a0) * .5; val m1 = sin(a1) * .5; val m2 = sin(a2) * .5
            for (i in 0..TN) {
                val th = i / TN.toDouble() * 6.2831853; val w = w0 + w1 * (sin(th + p0) * .65 + sin(2 * th - q1) * .5); val tw = sin(th * 2 + q2)
                for (j in 0 until VN) {
                    val v = j / (VN - 1.0) * 2 - 1; val a = th + v * sk * tw
                    var x = cos(a) + c1 * sin(2 * a + p0) + c2 * cos(3 * a + q0); var y = sin(a) + c1 * cos(2 * a + p1) + c2 * sin(3 * a + q1); var z = c1 * 1.5 * sin(2 * a + p2) + c2 * 1.3 * cos(3 * a + q2) + v * w
                    val k = 1 + v * w * op; x *= k; y *= k
                    val gx = mb[0] * x + mb[3] * y + mb[6] * z; val gy = mb[1] * x + mb[4] * y + mb[7] * z; val gz = mb[2] * x + mb[5] * y + mb[8] * z; val c = v * .3; val g = v * .45
                    x = gx + c3 * (sin(gy * 1.8 + a0 + c) - m0); y = gy + c3 * (sin(gz * 1.8 + a1 + c) - m1); z = gz + c3 * (sin(gx * 1.8 + a2 + c) - m2)
                    val h0 = x; val h1 = y; val h2 = z
                    x += c3 * .55 * sin(h2 * 3.1 - b0 + g); y += c3 * .55 * sin(h0 * 3.1 - b1 + g); z += c3 * .55 * sin(h1 * 3.1 - b2 + g)
                    val l = (1 - sh + sh / sqrt(x * x + y * y + z * z + .10)) * (1 + WAVE * e * (.62 * sin(4 * th - wph * 1.6 + v * .9 + s) + .38 * sin(7 * th + wph * 2.1 - v * 1.3 + s * 2)))
                    mesh[o++] = (x * l).toFloat(); mesh[o++] = (y * l).toFloat(); mesh[o++] = (z * l).toFloat()
                }
            }
        }
    }

    /** 绸怎么飘，整颗球都留在正中：量出外框的中点，挪回来。 */
    private fun centre(dt: Float) {
        val e = if (hasMid) 1 - exp(-dt * 6.0) else 1.0
        for (k in 0..2) {
            var a = 9f; var b = -9f; var i = k
            while (i < mesh.size) { val v = mesh[i]; if (v < a) a = v; if (v > b) b = v; i += 3 }
            mid[k] += ((a + b) / 2 - mid[k]) * e; val d = mid[k].toFloat(); i = k
            while (i < mesh.size) { mesh[i] -= d; i += 3 }
        }
        hasMid = true
    }

    /** 每一处朝哪边（受光用），比形状慢半拍，沙才像有分量。 */
    private fun faces(dt: Float) {
        val m = if (lagged) 1 - exp(-dt / .095f) else 1f; lagged = true
        for (i in pl.indices) pl[i] += (mesh[i] - pl[i]) * m
        for (r in 0 until 6) for (i in 0 until GN) for (k in 0 until VN) {
            val b0 = r * GN; val o = ((b0 + i) * VN + k) * 3
            val a = ((b0 + (if (i == TN) 1 else i + 1)) * VN + k) * 3; val b = ((b0 + (if (i > 0) i - 1 else TN - 1)) * VN + k) * 3
            val c = ((b0 + i) * VN + min(VN - 1, k + 1)) * 3; val d = ((b0 + i) * VN + max(0, k - 1)) * 3
            val ax = pl[a] - pl[b]; val ay = pl[a + 1] - pl[b + 1]; val az = pl[a + 2] - pl[b + 2]; val bx = pl[c] - pl[d]; val by = pl[c + 1] - pl[d + 1]; val bz = pl[c + 2] - pl[d + 2]
            val nx = ay * bz - az * by; val ny = az * bx - ax * bz; val nz = ax * by - ay * bx; val l = sqrt(nx * nx + ny * ny + nz * nz); val q = if (l > 0f) 1 / l else 1f
            no[o] = nx * q; no[o + 1] = ny * q; no[o + 2] = nz * q
        }
    }

    private fun spinOf(i: Int): Double {
        val s = RIBS[i].s; val h = .02
        fun b(t: Double, o: DoubleArray) = mat(s * 2.1 + t * .11 + noise(t * .10, s + 2) * 1.5, s * 3.7 + t * .083 + noise(t * .12, s + 3) * 1.3, s + t * .06 + noise(t * .08, s + 4) * 1.6, o)
        b(sky, mb); b(sky + h, mb2)
        return ((mb2[0] - mb[0]) * mb[3] + (mb2[1] - mb[1]) * mb[4] + (mb2[2] - mb[2]) * mb[5]) / h
    }

    /** 四方连续的卷曲水流：打断、拨沙松开的时候用。 */
    private fun curl(): FloatBuffer {
        val gn = CN / CELL; val m = CN * CN * CN; val rnd = java.util.Random(7)
        fun s(x: Double) = x * x * x * (x * (x * 6 - 15) + 10)
        val f = Array(3) {
            val v = DoubleArray(gn * gn * gn * 3)
            for (i in v.indices step 3) { val z = rnd.nextDouble() * 2 - 1; val a = rnd.nextDouble() * 6.2831853; val r = sqrt(1 - z * z); v[i] = r * cos(a); v[i + 1] = r * sin(a); v[i + 2] = z }
            val o = DoubleArray(m); var q = 0
            for (z in 0 until CN) for (y in 0 until CN) for (x in 0 until CN) {
                val i = x / CELL; val j = y / CELL; val k = z / CELL; val fx = x / CELL.toDouble() - i; val fy = y / CELL.toDouble() - j; val fz = z / CELL.toDouble() - k; val ux = s(fx); val uy = s(fy); val uz = s(fz); var e = 0.0
                for (c in 0 until 8) {
                    val a = c and 1; val b = c shr 1 and 1; val d = c shr 2; val n = (((k + d) % gn * gn + (j + b) % gn) * gn + (i + a) % gn) * 3
                    e += (v[n] * (fx - a) + v[n + 1] * (fy - b) + v[n + 2] * (fz - d)) * (if (a == 1) ux else 1 - ux) * (if (b == 1) uy else 1 - uy) * (if (d == 1) uz else 1 - uz)
                }
                o[q++] = e
            }
            o
        }
        fun w(i: Int) = (i + CN) % CN
        fun at(x: Int, y: Int, z: Int) = (w(z) * CN + w(y)) * CN + w(x)
        val o = FloatArray(m * 4); var e = 0.0; var q = 0
        for (z in 0 until CN) for (y in 0 until CN) for (x in 0 until CN) {
            fun dx(p: DoubleArray) = p[at(x + 1, y, z)] - p[at(x - 1, y, z)]
            fun dy(p: DoubleArray) = p[at(x, y + 1, z)] - p[at(x, y - 1, z)]
            fun dz(p: DoubleArray) = p[at(x, y, z + 1)] - p[at(x, y, z - 1)]
            val a = dy(f[2]) - dz(f[1]); val b = dz(f[0]) - dx(f[2]); val c = dx(f[1]) - dy(f[0])
            o[q] = a.toFloat(); o[q + 1] = b.toFloat(); o[q + 2] = c.toFloat(); q += 4; e += a * a + b * b + c * c
        }
        val k = (1 / sqrt(e / m)).toFloat(); for (i in o.indices) o[i] *= k
        return floats(o)
    }

    /** 画一帧。pw ph 画布像素，k 画布比屏幕小了多少（降清晰度时小于 1），n 放多少粒。 */
    fun draw(pw: Int, ph: Int, k: Float, dt: Float, n: Int, slow: Float) {
        t += dt
        voice(dt); sky += dt * rate * slow; ribbons(); centre(dt); faces(dt)
        for (r in 0 until 6) { ve[r] += (.125f * tanh(spinOf(r) * 13).toFloat() - ve[r]) * (1 - exp(-dt * 3.2f)); di[r] = (di[r] + ve[r] * dt * rate.toFloat() * slow) % 1f }
        inp.take(hand)
        if (hand[4] > 0f) { wx = hand[2].toDouble(); wy = hand[3].toDouble() }
        if (hand[0] != 0f || hand[1] != 0f) pose = tidy(spin(hand[0].toDouble(), hand[1].toDouble(), pose))
        else if (!inp.held && (wx != 0.0 || wy != 0.0)) {
            pose = tidy(spin(wx * dt, wy * dt, pose)); val f = exp(-dt * 2.4); wx *= f; wy *= f; if (hypot(wx, wy) < .01) { wx = 0.0; wy = 0.0 }
        }
        if (inp.press) poke = 1f else { poke *= exp(-dt * 7); if (poke < .03f) poke = 0f }
        val goal = inp.unit; u = if (u <= 0f) goal else u + (goal - u) * (1 - exp(-dt * 8))
        val size = u * k; val m = spin(.15 * sin((sky - 40) * .31), .035 * sin((sky - 40) * .23), pose); for (i in 0..8) rot[i] = m[i].toFloat()

        G.glBindVertexArray(0)
        for (i in 0..2) {
            val b = bufs[i]; b.position(0); b.put(if (i == 0) mesh else if (i == 1) no else pl); b.position(0)
            G.glActiveTexture(G.GL_TEXTURE0 + i); G.glBindTexture(G.GL_TEXTURE_2D, tex[i]); G.glTexSubImage2D(G.GL_TEXTURE_2D, 0, 0, 0, VN, 6 * GN, G.GL_RGB, G.GL_FLOAT, b)
        }
        fun use(p: Prog, rib: Int) {
            G.glUseProgram(p.id); G.glUniform1i(p.u("uRib"), rib); G.glUniform1i(p.u("uNor"), 1); G.glUniform1f(p.u("uClock"), sky.toFloat())
            G.glUniform1fv(p.u("uD"), 6, di, 0); G.glUniform1fv(p.u("uV"), 6, ve, 0); G.glUniform1f(p.u("uSz"), size0 * (1 + SWELL * lvl))
            G.glUniformMatrix3fv(p.u("uRot"), 1, true, rot, 0); G.glUniform4f(p.u("uView"), size, pw.toFloat(), ph.toFloat(), 0f)
        }
        // 沙走一步
        use(sim, 0); G.glUniform1f(sim.u("uDt"), dt); G.glUniform1i(sim.u("uCurl"), 3)
        G.glUniform4f(sim.u("uDo"), 0f, had.toFloat(), if (inp.puff) 1f else 0f, 0f); inp.puff = false; had = n
        G.glUniform4f(sim.u("uPoke"), if (u > 0f) inp.px / u else 0f, if (u > 0f) inp.py / u else 0f, poke, 0f)
        G.glBindBuffer(G.GL_ARRAY_BUFFER, 0); G.glBindVertexArray(vao[cur]); G.glBindTransformFeedback(G.GL_TRANSFORM_FEEDBACK, tf); G.glBindBufferBase(G.GL_TRANSFORM_FEEDBACK_BUFFER, 0, vbo[1 - cur])
        G.glEnable(G.GL_RASTERIZER_DISCARD); G.glBeginTransformFeedback(G.GL_POINTS); G.glDrawArrays(G.GL_POINTS, 0, n); G.glEndTransformFeedback(); G.glDisable(G.GL_RASTERIZER_DISCARD)
        G.glBindBufferBase(G.GL_TRANSFORM_FEEDBACK_BUFFER, 0, 0); G.glBindTransformFeedback(G.GL_TRANSFORM_FEEDBACK, 0); cur = 1 - cur
        // 画
        val bg = inp.bg
        G.glViewport(0, 0, pw, ph); G.glDepthMask(true); G.glClearColor(bg[0], bg[1], bg[2], 1f); G.glClear(G.GL_COLOR_BUFFER_BIT or G.GL_DEPTH_BUFFER_BIT); G.glEnable(G.GL_DEPTH_TEST); G.glDisable(G.GL_BLEND)
        use(meshP, 2); G.glColorMask(false, false, false, false); G.glDepthFunc(G.GL_LEQUAL); G.glBindVertexArray(mvao); G.glDrawElements(G.GL_TRIANGLES, ic, G.GL_UNSIGNED_SHORT, 0)
        G.glColorMask(true, true, true, true); G.glDepthMask(false)
        use(dustP, 0); val z = (size / 535f * 1.36f * sqrt(820_000f / n)).coerceIn(1f, 1.9f)
        G.glUniform4f(dustP.u("uFine"), z * 1.24f, min(1.3f, 1.45f * size * size * 4.45f / (n.toFloat() * z * z)), dim, 0f)
        G.glUniform3fv(dustP.u("uHue"), 12, HUE, 0); G.glUniform3f(dustP.u("uBg"), bg[0], bg[1], bg[2])
        G.glEnable(G.GL_BLEND); G.glBlendFuncSeparate(G.GL_SRC_ALPHA, G.GL_ONE_MINUS_SRC_ALPHA, G.GL_ZERO, G.GL_ONE); G.glBindVertexArray(vao[cur])
        G.glUniform1f(dustP.u("uHid"), 1f); G.glDepthFunc(G.GL_GREATER); G.glDrawArrays(G.GL_POINTS, 0, n)
        G.glUniform1f(dustP.u("uHid"), 0f); G.glDepthFunc(G.GL_LEQUAL); G.glDrawArrays(G.GL_POINTS, 0, n)
        G.glDepthMask(true); G.glBindVertexArray(0)
    }
}
