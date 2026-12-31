package com.fuguang.lueying

import android.opengl.GLES30 as G
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/*
 * 响铃页（RingPage.kt）那片湖的画面：只有湖、天光、星星、薄雾，一遍直接上屏。着色器和十二幅湖景在 assets/lake。
 * 整个文件只碰 GLES30 和纯计算，不碰界面。渲染线程在 LakeStage.kt，几点用哪两幅在 RingData.kt 的 [Life]。
 */

/** 解好的一张图：RGBA，从上到下。 */
internal class LakePix(val w: Int, val h: Int, val px: ByteBuffer)

/** 几点的光、水面在多高、船划到哪（-1 没有船）。 */
internal class LakeLive { @Volatile var hour = 7f; @Volatile var hz = .32f; @Volatile var boat = -1f }

internal class LakeGl(private val text: (String) -> String, private val pix: (String) -> LakePix) {
    private class Prog(val id: Int) { private val m = HashMap<String, Int>(); fun u(n: String) = m.getOrPut(n) { G.glGetUniformLocation(id, n) } }

    private lateinit var p: Prog
    private val tex = HashMap<String, Int>()
    private var noise = 0; private var blank = 0
    private val tri: FloatBuffer = ByteBuffer.allocateDirect(24).order(ByteOrder.nativeOrder()).asFloatBuffer().put(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f)).also { it.position(0) }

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
        p = Prog(link("attribute vec2 p;void main(){gl_Position=vec4(p,0,1);}", text("life.glsl"), "p"))
        G.glDisable(G.GL_DITHER); G.glDisable(G.GL_BLEND); G.glDisable(G.GL_DEPTH_TEST)
        noise(); blank = make(1, 1, ByteBuffer.allocateDirect(4), mip = false)
    }

    /** 噪声贴图：第二个通道是平移后的第一个通道，拼成立体噪声。 */
    private fun noise() {
        val v = ByteArray(65536); var z = 20261224; for (i in v.indices) { z = z * 1664525 + 1013904223; v[i] = (z ushr 24).toByte() }
        val d = ByteBuffer.allocateDirect(262144)
        for (y in 0 until 256) for (i in 0 until 256) { d.put(v[((y + 17 and 255) shl 8) + (i + 37 and 255)]); d.put(v[(y shl 8) + i]); d.put(0); d.put(-1) }
        d.position(0); noise = make(256, 256, d, mip = false, rep = true)
    }

    private fun make(w: Int, h: Int, px: ByteBuffer, mip: Boolean, rep: Boolean = false): Int {
        val t = IntArray(1); G.glGenTextures(1, t, 0); G.glActiveTexture(G.GL_TEXTURE15); G.glBindTexture(G.GL_TEXTURE_2D, t[0])
        G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 4)
        G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, w, h, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, px)
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MIN_FILTER, if (mip) G.GL_LINEAR_MIPMAP_LINEAR else G.GL_LINEAR); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MAG_FILTER, G.GL_LINEAR)
        val wrap = if (rep) G.GL_REPEAT else G.GL_CLAMP_TO_EDGE
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_WRAP_S, wrap); G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_WRAP_T, wrap)
        if (mip) G.glGenerateMipmap(G.GL_TEXTURE_2D)
        return t[0]
    }

    /** 用到哪张取哪张。贴图坐标朝上，图是朝下存的，所以上下翻过来放。 */
    private fun tex(n: String): Int = tex.getOrPut(n) {
        val p = pix(n); val row = p.w * 4; val a = ByteArray(row); val b = ByteArray(row)
        for (y in 0 until p.h / 2) { val lo = p.h - 1 - y; p.px.position(y * row); p.px.get(a); p.px.position(lo * row); p.px.get(b); p.px.position(y * row); p.px.put(b); p.px.position(lo * row); p.px.put(a) }
        p.px.position(0)
        make(p.w, p.h, p.px, mip = true)
    }

    private fun bind(unit: Int, t: Int) { G.glActiveTexture(G.GL_TEXTURE0 + unit); G.glBindTexture(G.GL_TEXTURE_2D, t) }
    private fun full() {
        G.glBindBuffer(G.GL_ARRAY_BUFFER, 0); G.glEnableVertexAttribArray(0); G.glVertexAttribPointer(0, 2, G.GL_FLOAT, false, 0, tri)
        G.glDrawArrays(G.GL_TRIANGLES, 0, 3); G.glDisableVertexAttribArray(0)
    }
    private fun f1(n: String, v: Float) = G.glUniform1f(p.u(n), v)

    /** 画一帧到现在这块面上。w、h 是像素；t 秒。 */
    fun draw(v: LakeLive, t: Float, w: Int, h: Int) {
        val (a, b, k) = Life.plates(v.hour); val pa = tex("L$a.jpg"); val pb = tex("L$b.jpg"); val mk = tex("LM.png")
        G.glDisable(G.GL_BLEND); G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0); G.glViewport(0, 0, w, h); G.glUseProgram(p.id)
        listOf("A" to pa, "B" to pb, "MK" to mk, "N" to noise, "O" to blank).forEachIndexed { i, (n, tx) -> bind(i, tx); G.glUniform1i(p.u(n), i) }
        G.glUniform2f(p.u("R"), w.toFloat(), h.toFloat()); f1("T", t % 600); f1("k", k); f1("hz", v.hz); f1("star", Life.star(v.hour)); f1("nite", Life.night(v.hour)); f1("dim", 0f); f1("boat", v.boat)
        f1("road", 0f); f1("s", 0f); f1("car", 0f); f1("jx", 0f); G.glUniform3f(p.u("tint"), 1f, 1f, 1f); G.glUniform4f(p.u("at"), -1f, -1f, -1f, -1f); G.glUniform4f(p.u("hot"), 2f, -1f, 0f, 0f)
        full()
    }
}
