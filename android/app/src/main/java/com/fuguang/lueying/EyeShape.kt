package com.fuguang.lueying

import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 桌面沙眼的形状（原型 BJtFJcF7xrMA2rT53MXPyF 的 blade-trace.js，一比一搬过来，改形状先改网页）。
 * 照用户的「沙眼上妆」截图描的：黑白色块、一根根睫毛、一片刀一样的眉毛。
 *
 * 里面的坐标是截图裁到眼睛后 1600 宽；画出来的单位是整只眼 [WIDE] 宽，原点在眼睛正中偏右。
 * [set] 每一帧算一遍，几条 Path 反复用，不新建。
 */
internal class EyeShape {
    val eye = Path(); val iris = Path(); val slit = Path(); val gap = Path()
    val line = Path(); val lash = Path(); val brow = Path()
    /** 高光：在哪、多大（0 是不画）。 */
    var hx = 0f; var hy = 0f; var hr = 0f
    /** 爱心：在哪、最大放多大。 */
    var mx = 0f; var my = 0f; var mk = 0f

    private val go = FloatArray(N); private val up = FloatArray(N); private val dn = FloatArray(N)
    private val a = FloatArray(162); private val b = FloatArray(162)

    /**
     * [open] 睁多大（1 平时，0 闭上，往上看能到 1.24）；[x]、[y] 看哪，-1 到 1；
     * [far] 眉距，[fat] 眉毛粗细，[roll] 眼珠滚多远，[wide] 竖瞳多宽；
     * [big] 眼珠放大几成，[over] 翻白眼往上翻多少。
     */
    fun set(open: Float, x: Float, y: Float, far: Float, fat: Float, roll: Float, wide: Float, big: Float = 0f, over: Float = 0f) {
        val R = EYE * (1 + big)
        val gy = y.coerceIn(-1f, 1f); val s = 1 - open; val r0 = min(1f, roll)
        // 往左最远到 LEFT，用户截图定的，拉满也不越过；正对着手指时在眼眶正中 600；没人碰时回到 480
        val ix = max(LEFT + EYE * big, 600 + x * (if (x > 0) 390 * roll - 120 else leftOf(roll)))
        val rx = R * (1 - .13f * min(1f, max(0f, (ix - 480) / 390)).pow(2))
        // 眼皮：角膜鼓起来的地方把上眼皮顶高一点，跟着眼珠走；往下看时下眼皮跟着坠一点
        val bk = max(0f, 1 - abs(s) * 1.5f); val sk = 30 * max(0f, gy) * max(0f, 1 - s * 1.2f)
        fun hump(v: Float) = sqrt(max(0.0, sin(PI * (v - 35) / 1045))).toFloat()
        fun goAt(v: Float): Float = if (v >= 1080 || v <= 35) 0f else (S(v) - U(v)) * s - 9 * (bell(v, ix, 170f) - bell(v, 480f, 170f)) * hump(v) * bk
        fun sag(v: Float): Float = if (v >= 1080 || v <= 35) 0f else sk * bell(v, ix, 230f) * hump(v)
        fun upAt(v: Float) = U(v) + goAt(v)
        fun dnAt(v: Float) = D(v) + (S(v) - D(v)) * max(0f, s) + sag(v)
        for (i in 0 until N) { val v = XS[i]; go[i] = goAt(v); up[i] = US[i] + go[i]; dn[i] = DS[i] + (SS[i] - DS[i]) * max(0f, s) + sag(v) }

        eye.rewind(); gap.rewind(); line.rewind()
        for (i in 0 until N) { eye.to(i == 0, XS[i], up[i]); gap.to(i == 0, XS[i], up[i] - 1); line.to(i == 0, XS[i], TS[i] + go[i]) }
        line.cubicTo(px(1240f), py(218f), px(1400f), py(175f), px(1573f), py(58f))
        line.cubicTo(px(1500f), py(190f), px(1400f), py(330f), px(1260f), py(374f))
        line.cubicTo(px(1200f), py(392f), px(1130f), py(398f), px(1080f), py(398f))
        for (i in N - 1 downTo 0) { eye.to(false, XS[i], dn[i]); gap.to(false, XS[i], min(dn[i], up[i] + GAP)); line.to(false, XS[i], up[i]) }
        eye.close(); gap.close(); line.close()

        // 睫毛：根跟着眼皮走，整根平移
        lash.rewind()
        for (h in UPS) hair(h, goAt(h.root))
        for (h in LOS) { val v = min(1080f, h.root); hair(h, if (h.foot < 430) 0f else (dnAt(v) - D(v)) * .5f) }
        if (s < .6f && ix - rx > 150) { val g = goAt(128f); hair(Hair(floatArrayOf(128f, 530 + g, 156f, 558 + g * .6f, 104f, 585f, 9f), 0), 0f) }

        // 眼珠最多被下眼皮切掉一点点（26，往下看到底时 34），再低就整个往上让，不然下半边切平了不像圆的
        fun axis(v: Float) = (U(v) + D(v)) / 2
        var iy = 388 + (axis(ix) - axis(480f)) * .55f + gy * (if (gy > 0) 80 else 135) * r0 - 120 * over
        for (i in 3 until 30) { val t = i / 32.0 * PI; val v = ix - rx * cos(t).toFloat(); if (v > 60 && v < 1040) iy = min(iy, D(v) + sag(v) + 26 + 8 * max(0f, gy) - R * sin(t).toFloat()) }
        var n = 0
        for (i in 0..80) {
            val t = i / 80.0 * PI; val v = (ix - rx * cos(t).toFloat()).coerceIn(36f, 1079f); val h = R * sin(t).toFloat()
            val top = max(iy - h, upAt(v) - 3); val low = min(iy + h, dnAt(v) - 3)
            if (low >= top) { a[2 * n] = v; a[2 * n + 1] = top; b[2 * n] = v; b[2 * n + 1] = low; n++ }
        }
        iris.rewind()
        if (n > 4) { for (i in 0 until n) iris.to(i == 0, a[2 * i], a[2 * i + 1]); for (i in n - 1 downTo 0) iris.to(false, b[2 * i], b[2 * i + 1]); iris.close() }

        // 竖瞳：黑眼珠里竖着一片白刃，照眼皮之间看得见的那段来画，眼皮压下来也不会被切平
        slit.rewind()
        val t0 = max(iy - R * .86f, upAt(ix) + 30); val t1 = min(iy + R * .86f, dnAt(ix) - 24); val hh = t1 - t0
        if (hh > 12) {
            val hw = wide / 2 * rx / R * min(1f, hh / 130)
            for (k in 0 until 50) { val left = k < 25; val v = (if (left) k else 49 - k) / 12f - 1; val q = hw * max(0f, 1 - v * v).pow(1.25f); slit.to(k == 0, if (left) ix - q else ix + q, (t0 + t1) / 2 + v * hh / 2) }
            slit.close()
        }

        // 高光是房间里的光，眼珠转它几乎留在原处，所以看着往反方向错一点
        val lx = ix - 12 - (ix - 480) * .27f; val room = dnAt(lx) - upAt(lx)
        hx = px(lx); hy = py(max(upAt(lx) + GAP + 24, iy - R * .72f)); hr = if (room > 60) 22 * K else 0f
        mx = px(ix); val see0 = max(upAt(ix) + GAP, iy - R); val see1 = min(dnAt(ix), iy + R)   // 爱心放在眼珠看得见的那段正中
        my = py((see0 + see1) / 2); mk = max(0f, (see1 - see0 - 26) / 54 * K)

        // 眉：一片刀。闭眼、往下看时压一点，往上看时抬一点，眉头动得比眉尾多
        brow.rewind()
        for (i in 0 until 13) {
            val j = 12 - i; val ax = LONG[2 * i]; val ay = LONG[2 * i + 1]; val bx = LONG[2 * j]; val by = LONG[2 * j + 1]
            val p = ((ax + bx) / 2 + (ax - bx) / 2 * fat + 128) * 4.15f; val q = ((ay + by) / 2 + (ay - by) / 2 * fat + 18) * 4.15f
            val u = p * COS - q * SIN; val v = p * SIN + q * COS; val t = (u / 1150).coerceIn(0f, 1f)
            c[2 * i] = px(150 + u); c[2 * i + 1] = py(290 - 2 * far + v + (20 * max(0f, s) + 26 * max(0f, gy)) * (1 - .55f * t) + 76 * min(0f, gy))
        }
        brow.moveTo(c[0], c[1]); for (i in 0 until 4) { val k = 2 + i * 6; brow.cubicTo(c[k], c[k + 1], c[k + 2], c[k + 3], c[k + 4], c[k + 5]) }; brow.close()
    }
    private val c = FloatArray(26)

    private fun hair(h: Hair, m: Float) { val p = h.p; for (i in 0 until 26) { val x = p[2 * i]; val y = p[2 * i + 1] + m; if (i == 0) lash.moveTo(px(x), py(y)) else lash.lineTo(px(x), py(y)) }; lash.close() }
    private fun Path.to(first: Boolean, x: Float, y: Float) { if (first) moveTo(px(x), py(y)) else lineTo(px(x), py(y)) }

    /** 一根睫毛：根上宽、尖上收成针，两边沿着同一条弧。 */
    private class Hair(v: FloatArray, at: Int) {
        val root = v[at]; val foot = v[at + 1]; val p = FloatArray(52)
        init {
            val bx = v[at + 2]; val by = v[at + 3]; val ex = v[at + 4]; val ey = v[at + 5]; val w = v[at + 6]
            for (i in 0..12) {
                val t = i / 12f; val u = 1 - t
                val x = u * u * root + 2 * u * t * bx + t * t * ex; val y = u * u * foot + 2 * u * t * by + t * t * ey
                val dx = u * (bx - root) + t * (ex - bx); val dy = u * (by - foot) + t * (ey - by); val n = hypot(dx, dy)
                val h = w / 2 * u.pow(.8f) * min(1f, .2f + t * 3.2f)
                p[2 * i] = x + dy / n * h; p[2 * i + 1] = y - dx / n * h
                p[2 * (25 - i)] = x - dy / n * h; p[2 * (25 - i) + 1] = y + dx / n * h
            }
        }
    }

    /** 过这些点的顺滑曲线：单调三次插值，不会鼓包。 */
    private class Curve(vararg v: Float) {
        private val n = v.size / 2; private val x = FloatArray(n) { v[2 * it] }; private val y = FloatArray(n) { v[2 * it + 1] }
        private val d = FloatArray(n - 1) { (y[it + 1] - y[it]) / (x[it + 1] - x[it]) }
        private val m = FloatArray(n) { if (it == 0) d[0] else if (it == n - 1) d[n - 2] else if (d[it - 1] * d[it] <= 0) 0f else 2 * d[it - 1] * d[it] / (d[it - 1] + d[it]) }
        operator fun invoke(at: Float): Float {
            val v = at.coerceIn(x[0], x[n - 1]); var i = 0; while (i < n - 2 && v > x[i + 1]) i++
            val h = x[i + 1] - x[i]; val t = (v - x[i]) / h; val u = 1 - t
            return y[i] * (1 + 2 * t) * u * u + h * m[i] * t * u * u + y[i + 1] * t * t * (3 - 2 * t) - h * m[i + 1] * t * t * u
        }
    }

    companion object {
        /** 整只眼画出来多宽、多高，左上角在哪。 */
        const val WIDE = 420f; const val TALL = 325.5f; const val X0 = -212f; const val Y0 = -164f
        private const val K = .256f; private const val EYE = 198f; private const val LEFT = 450f; private const val GAP = 11f; private const val N = 101
        private val COS = cos(.14f); private val SIN = sin(.14f)
        private fun px(x: Float) = (x - 805) * K
        private fun py(y: Float) = (y - 418) * K
        private fun bell(v: Float, at: Float, w: Float) = exp(-((v - at) / w).pow(2))
        private fun leftOf(roll: Float) = 120 + 30 * min(1f, roll)
        /** 没人碰时眼珠在哪。 */
        fun rest(roll: Float) = -120 / leftOf(roll)
        /** 手指离眼睛 [v]，离那边的屏幕边 [all]：走到边上正好是 1，离得近时放大。 */
        fun reach(v: Float, all: Float, live: Float) = sign(v) * min(1f, abs(v) / max(1f, all)).pow(.95f - .5f * live)

        // 上眼皮、下眼皮、闭上时那条缝、眼线上沿
        private val U = Curve(35f, 590f, 90f, 540f, 150f, 490f, 250f, 425f, 285f, 404f, 400f, 352f, 500f, 324f, 600f, 311f, 700f, 305f, 800f, 316f, 880f, 331f, 960f, 357f, 1040f, 385f, 1080f, 398f)
        private val D = Curve(35f, 593f, 110f, 584f, 230f, 574f, 330f, 584f, 420f, 599f, 520f, 606f, 650f, 602f, 760f, 588f, 860f, 562f, 950f, 520f, 1020f, 462f, 1080f, 398f)
        private val S = Curve(35f, 593f, 110f, 586f, 230f, 580f, 420f, 592f, 600f, 588f, 760f, 560f, 900f, 505f, 1000f, 450f, 1080f, 398f)
        private val T = Curve(35f, 578f, 90f, 512f, 150f, 462f, 250f, 398f, 300f, 374f, 340f, 350f, 420f, 307f, 500f, 266f, 600f, 232f, 700f, 212f, 800f, 207f, 900f, 211f, 1000f, 216f, 1080f, 218f)
        private val XS = FloatArray(N) { 35 + 1045f * it / 100 }
        private val US = FloatArray(N) { U(XS[it]) }; private val DS = FloatArray(N) { D(XS[it]) }
        private val SS = FloatArray(N) { S(XS[it]) }; private val TS = FloatArray(N) { T(XS[it]) }

        // 睫毛，七个数一根：根、弯、尖、根多宽
        private fun hairs(v: FloatArray) = Array(v.size / 7) { Hair(v, it * 7) }
        private val UPS = hairs(floatArrayOf(
            255f, 412f, 185f, 402f, 125f, 380f, 10f, 275f, 398f, 205f, 388f, 165f, 343f, 11f, 305f, 382f, 245f, 372f, 220f, 320f, 12f,
            314f, 375f, 312f, 320f, 302f, 265f, 12f, 330f, 365f, 322f, 330f, 308f, 300f, 9f, 352f, 352f, 322f, 312f, 340f, 278f, 8f,
            388f, 335f, 384f, 290f, 372f, 240f, 12f, 410f, 322f, 395f, 290f, 378f, 262f, 9f, 432f, 310f, 422f, 240f, 405f, 180f, 14f,
            446f, 303f, 432f, 260f, 418f, 215f, 9f, 467f, 292f, 462f, 230f, 454f, 175f, 13f, 482f, 285f, 480f, 240f, 472f, 205f, 9f,
            512f, 275f, 512f, 220f, 510f, 175f, 12f, 525f, 270f, 525f, 220f, 523f, 178f, 11f, 556f, 258f, 556f, 244f, 556f, 228f, 9f,
            588f, 248f, 590f, 205f, 588f, 168f, 13f, 602f, 244f, 602f, 205f, 601f, 175f, 11f, 648f, 234f, 648f, 190f, 646f, 148f, 13f,
            662f, 232f, 662f, 205f, 662f, 183f, 8f, 673f, 230f, 675f, 190f, 678f, 155f, 11f, 708f, 224f, 711f, 210f, 716f, 194f, 9f,
            742f, 222f, 754f, 180f, 762f, 138f, 14f, 800f, 218f, 806f, 200f, 811f, 180f, 10f, 855f, 220f, 861f, 175f, 863f, 133f, 13f,
            905f, 222f, 913f, 180f, 919f, 138f, 13f, 945f, 224f, 968f, 180f, 988f, 142f, 14f, 960f, 224f, 968f, 195f, 976f, 164f, 9f,
            995f, 226f, 1014f, 185f, 1031f, 149f, 13f, 1012f, 226f, 1032f, 180f, 1051f, 142f, 13f, 1032f, 226f, 1054f, 188f, 1071f, 154f, 12f,
            1095f, 226f, 1106f, 214f, 1115f, 199f, 10f, 1165f, 226f, 1178f, 206f, 1189f, 185f, 11f, 1220f, 220f, 1233f, 200f, 1244f, 176f, 11f,
        ))
        private val LOS = hairs(floatArrayOf(
            1235f, 372f, 1370f, 342f, 1465f, 270f, 20f, 1225f, 384f, 1395f, 360f, 1500f, 291f, 24f, 1195f, 390f, 1380f, 374f, 1496f, 315f, 20f,
            1165f, 393f, 1330f, 396f, 1462f, 367f, 15f, 1135f, 396f, 1330f, 416f, 1496f, 386f, 17f, 1105f, 398f, 1250f, 412f, 1370f, 437f, 17f,
            1108f, 426f, 1205f, 426f, 1298f, 459f, 26f, 1085f, 463f, 1200f, 466f, 1324f, 512f, 26f, 1045f, 496f, 1150f, 496f, 1272f, 528f, 19f,
            1030f, 518f, 1180f, 520f, 1325f, 578f, 22f, 998f, 540f, 1120f, 538f, 1246f, 571f, 20f, 1060f, 564f, 1130f, 570f, 1200f, 605f, 11f,
            974f, 542f, 1130f, 588f, 1192f, 734f, 34f, 903f, 571f, 1070f, 582f, 1138f, 732f, 19f, 942f, 594f, 1010f, 632f, 1053f, 724f, 28f,
            838f, 600f, 970f, 610f, 1034f, 698f, 17f, 860f, 624f, 920f, 634f, 976f, 693f, 9f, 748f, 616f, 860f, 648f, 906f, 744f, 34f,
            650f, 626f, 765f, 652f, 809f, 775f, 38f, 698f, 634f, 714f, 660f, 715f, 697f, 9f, 580f, 624f, 664f, 668f, 668f, 775f, 30f,
            596f, 640f, 612f, 665f, 621f, 697f, 8f, 522f, 628f, 592f, 680f, 574f, 767f, 24f, 530f, 650f, 550f, 690f, 568f, 725f, 7f,
            492f, 640f, 498f, 700f, 488f, 752f, 16f, 468f, 634f, 482f, 662f, 489f, 702f, 9f, 520f, 638f, 502f, 665f, 493f, 702f, 9f,
            430f, 630f, 428f, 680f, 411f, 724f, 16f, 452f, 630f, 436f, 665f, 416f, 702f, 9f, 382f, 598f, 340f, 640f, 317f, 694f, 19f,
            408f, 606f, 392f, 628f, 374f, 654f, 9f, 318f, 608f, 268f, 616f, 249f, 662f, 14f, 288f, 590f, 215f, 590f, 190f, 629f, 11f,
            262f, 584f, 205f, 576f, 161f, 607f, 10f,
        ))
        // 眉毛那片刀的轮廓
        private val LONG = floatArrayOf(-128f, -18f, -98f, -62f, -46f, -91f, 6f, -98f, 62f, -104f, 108f, -117f, 148f, -146f, 126f, -108f, 84f, -85f, 30f, -80f, -30f, -75f, -84f, -54f, -128f, -18f)
/** 眼珠里能换上的几样，网页里那几条 SVG 路径原样。 */
        const val HEART = "M0,24C-11,14 -27,4 -27,-9C-27,-19 -20,-24 -13,-24C-7,-24 -2,-20 0,-14C2,-20 7,-24 13,-24C20,-24 27,-19 27,-9C27,4 11,14 0,24Z"
        const val STAR = "M0.0,-27.0L6.8,-9.3L25.7,-8.3L10.9,3.6L15.9,21.8L0.0,11.5L-15.9,21.8L-10.9,3.6L-25.7,-8.3L-6.8,-9.3Z"
        const val FIRE = "M10.0,0.0L22.0,-3.6L27.0,0.0L22.0,3.6ZM6.4,6.4L12.4,7.4L13.4,13.4L7.4,12.4ZM0.0,10.0L3.6,22.0L0.0,27.0L-3.6,22.0ZM-6.4,6.4L-7.4,12.4L-13.4,13.4L-12.4,7.4ZM-10.0,0.0L-22.0,3.6L-27.0,0.0L-22.0,-3.6ZM-6.4,-6.4L-12.4,-7.4L-13.4,-13.4L-7.4,-12.4ZM-0.0,-10.0L-3.6,-22.0L-0.0,-27.0L3.6,-22.0ZM6.4,-6.4L7.4,-12.4L13.4,-13.4L12.4,-7.4ZM-4.5,0A4.5,4.5 0 1 0 4.5,0A4.5,4.5 0 1 0 -4.5,0Z"
        const val CAKE = "M-23,24H23V7C19,12 15,12 11.5,7C8,12 4,12 0,7C-4,12 -8,12 -11.500,7C-15,12 -19,12 -23,7ZM-15,2C-11,6 -7,6 -4,2C-2,5 2,5 4,2C7,6 11,6 15,2V-9H-15ZM-2,-12H2V-20H-2ZM0,-30C4,-26 3,-22 0,-22C-3,-22 -4,-26 0,-30Z"
    }
}
