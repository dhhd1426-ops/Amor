package com.fuguang.lueying

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/** 选虚拟定位用的小地图：OpenStreetMap 的公开瓦片，只取看得见的那几张，存一份在缓存里。 */
internal object AdbTiles {
    private val mem = LruCache<String, ImageBitmap>(48)
    private val line = Semaphore(2)
    fun had(k: String): ImageBitmap? = mem.get(k)
    suspend fun get(z: Int, x: Int, y: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val k = "$z/$x/$y"
        mem.get(k)?.let { return@withContext it }
        line.withPermit {
            val f = File(Adb.ctx.cacheDir, "tiles/$z-$x-$y.png")
            runCatching {
                if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 30L * 86400_000) {
                    val c = URL("https://tile.openstreetmap.org/$k.png").openConnection() as HttpURLConnection
                    c.connectTimeout = 6000; c.readTimeout = 8000; c.setRequestProperty("User-Agent", "Amor-Android")
                    try { if (c.responseCode == 200) { f.parentFile?.mkdirs(); val b = c.inputStream.use { it.readBytes() }; f.writeBytes(b) } } finally { c.disconnect() }
                }
                BitmapFactory.decodeFile(f.path)?.asImageBitmap()?.also { mem.put(k, it) }
            }.getOrNull()
        }
    }
}

private fun wx(lng: Double, z: Int) = (lng + 180) / 360 * 2.0.pow(z)
private fun wy(lat: Double, z: Int) = (lat * PI / 180).let { (1 - ln(tan(it) + 1 / cos(it)) / PI) / 2 } * 2.0.pow(z)
private fun lng(x: Double, z: Int) = x / 2.0.pow(z) * 360 - 180
private fun lat(y: Double, z: Int) = atan(sinh(PI * (1 - 2 * y / 2.0.pow(z)))) * 180 / PI

internal val PIN = Ic("M12 22s7.500-7 7.500-12.500a7.500 7.500 0 0 0-15 0C4.500 15 12 22 12 22z", circles = listOf(floatArrayOf(12f, 9.5f, 2.6f)))

/** 点一下换地方，拖着看别处，右边加减放大缩小。[lock] 换过去以后只看不改。 */
@Composable
internal fun AdbMap(la: Double, lo: Double, lock: Boolean, onPick: (Double, Double) -> Unit) {
    var z by remember { mutableIntStateOf(14) }
    var ca by remember { mutableDoubleStateOf(la) }; var co by remember { mutableDoubleStateOf(lo) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val tiles = remember { mutableStateMapOf<String, ImageBitmap>() }
    var none by remember { mutableStateOf(false) }
    val dark = !Skin.light
    val locked by rememberUpdatedState(lock); val picked by rememberUpdatedState(onPick)
    val hop = remember { Animatable(0f) }
    var last by remember { mutableStateOf(la to lo) }
    // 从常用的几处点过来的、已经不在画面里的，把地图挪过去
    LaunchedEffect(la, lo) {
        if (box.width > 0) { val u = box.width / 2.0; if (Math.abs(wx(lo, z) - wx(co, z)) * u > box.width * .46 || Math.abs(wy(la, z) - wy(ca, z)) * u > box.height * .42) { ca = la; co = lo } }
        if (last != la to lo) { last = la to lo; hop.snapTo(-14f); hop.animateTo(0f, spring(dampingRatio = .5f, stiffness = 500f)) }
    }
    Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(14.dp)).background(if (dark) Color(0xFF2C323B) else Color(0xFFE6E4DE)).onSizeChanged { box = it }
        .pointerInput(Unit) { detectTapGestures { p -> if (!locked) { val u = size.width / 2.0; picked(lat(wy(ca, z) + (p.y - size.height / 2.0) / u, z), lng(wx(co, z) + (p.x - size.width / 2.0) / u, z)) } } }
        .pointerInput(Unit) { detectDragGestures { c, d -> c.consume(); val u = size.width / 2.0; co = lng((wx(co, z) - d.x / u), z).coerceIn(-180.0, 180.0); ca = lat(wy(ca, z) - d.y / u, z).coerceIn(-84.0, 84.0) } }) {
        // 一张瓦片画成半个宽，字够大，张数也少
        val u = box.width / 2.0
        val x0 = wx(co, z); val y0 = wy(ca, z)
        val need = if (box.width == 0) emptyList() else {
            val w = box.width / u / 2; val h = box.height / u / 2; val max = 2.0.pow(z).toInt()
            (floor(x0 - w).toInt()..floor(x0 + w).toInt()).flatMap { x -> (floor(y0 - h).toInt()..floor(y0 + h).toInt()).map { y -> x to y } }.filter { it.first in 0 until max && it.second in 0 until max }
        }
        need.forEach { (x, y) -> val k = "$z/$x/$y"; LaunchedEffect(k) { if (k !in tiles) { val b = AdbTiles.had(k) ?: AdbTiles.get(z, x, y); if (b != null) { if (tiles.size > 60) tiles.clear(); tiles[k] = b; none = false } else if (tiles.isEmpty()) none = true } } }
        // 深色主题把地图反过来，再转半圈颜色，水还是蓝的
        val tone = remember(dark) { if (!dark) null else androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
            .47f, -1.17f, -.118f, 0f, 237f, -.35f, -.353f, -.118f, 0f, 237f, -.35f, -1.17f, .7f, 0f, 237f, 0f, 0f, 0f, 1f, 0f))) }
        Canvas(Modifier.fillMaxSize()) {
            for ((x, y) in need) {
                val b = tiles["$z/$x/$y"] ?: continue
                val l = (size.width / 2 + (x - x0) * u).roundToInt(); val t = (size.height / 2 + (y - y0) * u).roundToInt()
                val r = (size.width / 2 + (x + 1 - x0) * u).roundToInt(); val d = (size.height / 2 + (y + 1 - y0) * u).roundToInt()
                drawImage(b, dstOffset = IntOffset(l, t), dstSize = IntSize(r - l, d - t), colorFilter = tone, filterQuality = FilterQuality.Medium)
            }
            val p = Offset((size.width / 2 + (wx(lo, z) - x0) * u).toFloat(), (size.height / 2 + (wy(la, z) - y0) * u).toFloat())
            drawOval(Color.Black.copy(alpha = .3f), Offset(p.x - 6.dp.toPx(), p.y - 2.dp.toPx()), androidx.compose.ui.geometry.Size(12.dp.toPx(), 4.dp.toPx()))
        }
        val dens = androidx.compose.ui.platform.LocalDensity.current.density
        if (box.width > 0) Box(Modifier.offset { IntOffset((box.width / 2 + (wx(lo, z) - x0) * u - 17 * dens).roundToInt(), (box.height / 2 + (wy(la, z) - y0) * u - 32 * dens + hop.value * dens).roundToInt()) }.size(34.dp)) {
            Canvas(Modifier.size(34.dp)) { drawCircle(Color.White, 6.5.dp.toPx(), Offset(size.width / 2, size.height * .4f)) }
            SvgIcon(PIN, Color(0xFFD9653B), 34.dp, stroke = 2.4f)
        }
        if (none) Txt("地图没载出来，下面的地方照样能选", Page.muted, 12.5.sp, Modifier.align(Alignment.Center))
        Txt("© OpenStreetMap", if (dark) Color.White.copy(alpha = .6f) else Color.Black.copy(alpha = .55f), 9.sp, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 5.dp))
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp)) {
            for ((s, d) in listOf("+" to 1, "−" to -1)) PressSurface({ z = (z + d).coerceIn(3, 18) }, Modifier.padding(vertical = 3.dp).size(40.dp), shape = CircleShape, fill = if (dark) Color(0xE61E222A) else Color(0xE6FFFFFF), pressScale = .88f, enabled = z + d in 3..18, label = if (d > 0) "放大" else "缩小") { Txt(s, Page.ink, 20.sp) }
        }
    }
}

