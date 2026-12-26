package com.fuguang.lueying

import android.opengl.GLES30 as G
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * 渐变主题的流沙（原型 GJJgdSquc1EH8nHHf5f54R 第 5 版）。着色器在 assets/sand，和原型一字不差。
 * 每帧：六条带子的形状和受光先算进一张小表 → 铺底色 → 从远到近六层，每层先记下哪一面在前、落影子、垫一层很淡的同色底，再放沙粒。
 * 每粒沙的位置由编号和时间直接算出来，不存状态。整个文件只碰 GLES30 和纯计算：电脑上垫一层壳就能真跑出图来核对。
 */
internal class SandGl(private val text: (String) -> String) {
    private class Prog(val id: Int) { private val m = HashMap<String, Int>(); fun u(n: String) = m.getOrPut(n) { G.glGetUniformLocation(id, n) } }

    /** 一层：r 哪条带子；x y 位置、k 大小、v 沙跑多快（每秒几圈）、d 离人多近；g z 沙粒浓淡、大小；s 影子多重、h 沙缝里同色的底有多浓；n 分到多少沙。从远到近。 */
    private class Layer(val r: Int, val h: Float, val x: Float, val y: Float, val k: Float, val v: Float, val d: Float, val g: Float, val z: Float, val s: Float, val n: Float)
    private class Rib(val wild: Double, val w: Double, val ww: Double, val s: Double)

    companion object {
        /** 最多放多少粒、影子多少粒。 */
        const val FULL = 860_000
        private const val SHADE = 110_000
        private const val TAU = Math.PI * 2
        /** 带子收窄多少：铺满整屏时留白才透得出来。 */
        private const val SLIM = .44
        private val LAYERS = listOf(
            Layer(2, .20f, .10f, .34f, .92f, .020f, -1.0f, .62f, .80f, .05f, .13f),
            Layer(5, .25f, -.12f, .10f, .98f, .024f, -.6f, .74f, .86f, .07f, .10f),
            Layer(1, .31f, -.06f, .12f, 1.02f, .030f, -.1f, .82f, .93f, .12f, .18f),
            Layer(4, .37f, .12f, -.10f, 1.06f, .036f, .4f, .88f, 1.0f, .15f, .18f),
            Layer(3, .43f, .04f, -.22f, 1.12f, .043f, .9f, .93f, 1.1f, .19f, .20f),
            Layer(0, .50f, -.08f, -.42f, 1.24f, .052f, 1.6f, .97f, 1.25f, .22f, .21f),
        )
        /** 「沙」项目沙球的六条带子。 */
        private val RIBS = listOf(
            doubleArrayOf(.4, .22, .55), doubleArrayOf(.8, .12, .65), doubleArrayOf(1.05, .08, .50),
            doubleArrayOf(.4, .24, .60), doubleArrayOf(.75, .10, .42), doubleArrayOf(1.1, .05, .34),
        ).mapIndexed { i, q -> Rib(q[0], q[1], q[2], i * 2.399 + 1.3) }

        private fun h1(n: Double): Double { val s = sin(n * 127.1) * 43758.5453; return s - floor(s) }
        private fun noise(x0: Double, s: Double): Double {
            val x = x0 + s * 57.3; val i = floor(x); val f = x - i; val u = f * f * f * (f * (f * 6 - 15) + 10)
            return (h1(i) * (1 - u) + h1(i + 1) * u) * 2 - 1
        }
    }

    private val mB = FloatArray(54); private val p1 = FloatArray(18); private val p2 = FloatArray(18)
    private val w1 = FloatArray(18); private val w2 = FloatArray(18); private val qS = FloatArray(24); private val qQ = FloatArray(24)
    private val ha = FloatArray(18); private val hb = FloatArray(18)

    private lateinit var bg: Prog; private lateinit var form: Prog; private lateinit var mesh: Prog; private lateinit var dustP: Prog
    private var table = 0; private var fbo = 0; private var vao = 0

    private fun shader(kind: Int, name: String): Int {
        // 注释去掉再交给驱动：有的驱动不认中文
        val src = text(name).lineSequence().joinToString("\n") { it.substringBefore("//") }
        val o = G.glCreateShader(kind); G.glShaderSource(o, src); G.glCompileShader(o)
        val ok = IntArray(1); G.glGetShaderiv(o, G.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "着色器 $name 没编过：" + G.glGetShaderInfoLog(o).orEmpty().take(500) }
        return o
    }
    private fun prog(v: String, f: String): Prog {
        val q = G.glCreateProgram(); val a = shader(G.GL_VERTEX_SHADER, v); val b = shader(G.GL_FRAGMENT_SHADER, f)
        G.glAttachShader(q, a); G.glAttachShader(q, b); G.glLinkProgram(q); G.glDeleteShader(a); G.glDeleteShader(b)
        val ok = IntArray(1); G.glGetProgramiv(q, G.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "着色器 $v 没连上：" + G.glGetProgramInfoLog(q).orEmpty().take(500) }
        return Prog(q)
    }

    /** 建不起来就抛出原因，外面退回静态渐变。 */
    fun init() {
        bg = prog("full.vert", "bg.frag"); form = prog("full.vert", "form.frag"); mesh = prog("mesh.vert", "mesh.frag"); dustP = prog("dust.vert", "dust.frag")
        val a = IntArray(1)
        G.glGenVertexArrays(1, a, 0); vao = a[0]; G.glBindVertexArray(vao)
        G.glGenTextures(1, a, 0); table = a[0]; G.glActiveTexture(G.GL_TEXTURE0); G.glBindTexture(G.GL_TEXTURE_2D, table)
        G.glTexStorage2D(G.GL_TEXTURE_2D, 1, G.GL_RGBA32F, 512, 102)
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MIN_FILTER, G.GL_NEAREST); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MAG_FILTER, G.GL_NEAREST)
        G.glGenFramebuffers(1, a, 0); fbo = a[0]; G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo)
        G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, table, 0)
        val st = G.glCheckFramebufferStatus(G.GL_FRAMEBUFFER)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
        check(st == G.GL_FRAMEBUFFER_COMPLETE) { "这块显卡画不了浮点表（$st）" }
        G.glDisable(G.GL_DITHER); G.glDepthFunc(G.GL_LEQUAL)
    }

    /** 六条带子此刻的姿态，算法照「沙」项目的 ribbons()。 */
    private fun posture(t: Double) = RIBS.forEachIndexed { i, r ->
        val s = r.s; val wild = r.wild * (.72 + .28 * noise(t * .13, s + 1))
        fun n(f: Double, k: Int) = noise(t * f, s + k)
        fun wrap(v: Double) = (v - floor(v / TAU) * TAU).toFloat()
        fun put(a: FloatArray, x: Double, y: Double, z: Double) { a[i * 3] = wrap(x); a[i * 3 + 1] = wrap(y); a[i * 3 + 2] = wrap(z) }
        val a = s * 2.1 + t * .11 + n(.10, 2) * 1.5; val b = s * 3.7 + t * .083 + n(.12, 3) * 1.3; val c = s + t * .06 + n(.08, 4) * 1.6
        val ca = cos(a); val sa = sin(a); val cb = cos(b); val sb = sin(b); val cc = cos(c); val sc = sin(c)
        val m = i * 9
        mB[m] = (cb * cc).toFloat(); mB[m + 1] = (cb * sc).toFloat(); mB[m + 2] = (-sb).toFloat()
        mB[m + 3] = (sa * sb * cc - ca * sc).toFloat(); mB[m + 4] = (sa * sb * sc + ca * cc).toFloat(); mB[m + 5] = (sa * cb).toFloat()
        mB[m + 6] = (ca * sb * cc + sa * sc).toFloat(); mB[m + 7] = (ca * sb * sc - sa * cc).toFloat(); mB[m + 8] = (ca * cb).toFloat()
        put(p1, s + t * .31 + n(.2, 5) * 1.4, s * 1.7 - t * .23 + n(.17, 6) * 1.6, s * 2.9 + t * .19)
        put(p2, s * 4.1 - t * .27 + n(.21, 7) * 1.2, s * .6 + t * .35, s * 3.3 - t * .16 + n(.15, 8) * 1.8)
        put(w1, s + t * .29, s * 2.3 - t * .21, s * 1.1 + t * .25 + n(.19, 10))
        put(w2, s * 3 - t * .33, s * 1.9 + t * .27 + n(.16, 11), s * .4 + t * .37)
        val q = i * 4
        qS[q] = (.315 * wild).toFloat(); qS[q + 1] = (.136 * wild).toFloat(); qS[q + 2] = (.42 * wild).toFloat(); qS[q + 3] = ((.93 - .20 * min(1.0, wild)) * .92).toFloat()
        qQ[q] = (SLIM * r.w * (1 + n(.14, 12) * .8)).toFloat(); qQ[q + 1] = (SLIM * r.ww * (1 + n(.18, 13) * .45)).toFloat(); qQ[q + 2] = (.22 * wild).toFloat(); qQ[q + 3] = (.35 * n(.11, 14)).toFloat()
    }

    /** 每条带子一个色相，都从这套配色里来：两色相混会发灰，所以不混；黄色压深会发土，留亮一点。c 是上色、下色、字色三个 OKLab。 */
    private fun dye(c: FloatArray) {
        val y = if (c[2] > .05f && kotlin.math.abs(c[1]) < .03f) .11f else 0f
        fun one(i: Int, at: Int, l0: Float, m0: Float, lo: Float, l1: Float, m1: Float) {
            val q = hypot(c[at + 1], c[at + 2]).let { if (it == 0f) 1f else it }
            val n0 = max(q * m0, lo) / q; val n1 = max(q * m1, lo * .62f) / q
            ha[i * 3] = l0; ha[i * 3 + 1] = c[at + 1] * n0; ha[i * 3 + 2] = c[at + 2] * n0
            hb[i * 3] = l1; hb[i * 3 + 1] = c[at + 1] * n1; hb[i * 3 + 2] = c[at + 2] * n1
        }
        one(0, 6, .70f, 1.2f, .085f, .86f, .9f); one(1, 3, .75f, 2.3f, .09f, .89f, 1.4f); one(2, 0, .79f + y, 1.8f, .10f, .92f + y * .4f, 1.3f)
        one(3, 6, .79f, 1.0f, .065f, .91f, .6f); one(4, 3, .82f, 2.4f, .075f, .92f, 1.4f); one(5, 6, .95f, .25f, .010f, .99f, .1f)
    }

    /**
     * 画一帧。pw ph 画布像素，den 每 dp 几个像素，time 沙走过的秒数，lab 配色（九个数），calm 0..1 聊天时退淡多少，
     * dust 放多少粒：少放时剩下的自动大一点；每层各占一段编号，减沙只是少画尾巴上那些，别的沙不跳。
     */
    fun draw(pw: Int, ph: Int, den: Float, time: Double, lab: FloatArray, calm: Float, dust: Int) {
        posture(40 + (time - 40) * .42) // 带子自己转得慢，眼睛才看得见沙在里面跑
        dye(lab)
        val t = time.toFloat(); val w = pw / den; val h = ph / den
        val zx = max(w * .86f, h * .36f); val zy = max(h * .42f, w * .5f)
        val px = min(1.35f, sqrt(FULL.toFloat() / dust)) * max(1f, sqrt(zx * zy / 118000f) * .92f)
        G.glBindVertexArray(vao); G.glActiveTexture(G.GL_TEXTURE0); G.glBindTexture(G.GL_TEXTURE_2D, table)
        G.glDisable(G.GL_BLEND); G.glDisable(G.GL_DEPTH_TEST)
        // 形状表
        G.glUseProgram(form.id)
        G.glUniformMatrix3fv(form.u("B"), 6, false, mB, 0)
        G.glUniform3fv(form.u("P1"), 6, p1, 0); G.glUniform3fv(form.u("P2"), 6, p2, 0); G.glUniform3fv(form.u("W1"), 6, w1, 0); G.glUniform3fv(form.u("W2"), 6, w2, 0)
        G.glUniform4fv(form.u("S"), 6, qS, 0); G.glUniform4fv(form.u("Q"), 6, qQ, 0)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo); G.glViewport(0, 0, 512, 102); G.glDrawArrays(G.GL_TRIANGLES, 0, 3)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0); G.glViewport(0, 0, pw, ph)
        // 底色
        G.glDepthMask(true); G.glClear(G.GL_COLOR_BUFFER_BIT or G.GL_DEPTH_BUFFER_BIT)
        G.glUseProgram(bg.id); G.glUniform4f(bg.u("V"), pw.toFloat(), ph.toFloat(), den, t)
        G.glUniform3f(bg.u("BA"), lab[0], lab[1], lab[2]); G.glUniform3f(bg.u("BB"), lab[3], lab[4], lab[5]); G.glDrawArrays(G.GL_TRIANGLES, 0, 3)
        for (p in arrayOf(mesh, dustP)) {
            G.glUseProgram(p.id); G.glUniform1i(p.u("T"), 0); G.glUniform4f(p.u("V"), pw.toFloat(), ph.toFloat(), den, t); G.glUniform2f(p.u("Z"), zx, zy)
            G.glUniform3fv(p.u("HA"), 6, ha, 0); G.glUniform3fv(p.u("HB"), 6, hb, 0); G.glUniform4f(p.u("X"), .12f, 1f, calm, px)
        }
        // 从后往前一层层叠
        G.glEnable(G.GL_BLEND); G.glBlendFuncSeparate(G.GL_SRC_ALPHA, G.GL_ONE_MINUS_SRC_ALPHA, G.GL_ZERO, G.GL_ONE); G.glEnable(G.GL_DEPTH_TEST)
        val cx = sin(time * .21).toFloat(); val cy = cos(time * .17).toFloat(); var from = 0; val part = dust.toFloat() / FULL
        for (l in LAYERS) {
            fun at(p: Prog) { G.glUniform1i(p.u("I"), l.r); G.glUniform4f(p.u("F"), l.x + cx * .05f * l.d, l.y + cy * .035f * l.d, l.k, l.v) }
            G.glDepthMask(true); G.glClear(G.GL_DEPTH_BUFFER_BIT)
            G.glUseProgram(mesh.id); at(mesh); G.glUniform4f(mesh.u("E"), 0f, 0f, 0f, 0f)
            G.glColorMask(false, false, false, false); G.glDrawArrays(G.GL_TRIANGLES, 0, 256 * 16 * 6); G.glColorMask(true, true, true, true); G.glDepthMask(false)
            G.glUseProgram(dustP.id); at(dustP)
            if (l.s > .1f) { G.glUniform4f(dustP.u("E"), l.s, l.g, l.z, 1f); G.glDrawArrays(G.GL_POINTS, from, (SHADE * l.n).toInt()) }
            G.glUseProgram(mesh.id); G.glUniform4f(mesh.u("E"), l.h, 0f, 0f, 1f); G.glDrawArrays(G.GL_TRIANGLES, 0, 256 * 16 * 6)
            G.glUseProgram(dustP.id); G.glUniform4f(dustP.u("E"), 0f, l.g, l.z, 0f)
            val all = (FULL * l.n).toInt(); G.glDrawArrays(G.GL_POINTS, from, (all * part).toInt()); from += all
        }
        G.glDepthMask(true)
    }
}
