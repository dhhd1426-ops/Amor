package com.fuguang.lueying

import android.content.Intent
import android.graphics.Color as AColor
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

/** 响着的时候锁屏上直接亮起来的那一页：响铃那一刻的湖，底下两个按钮。声音不在这里放（RingLive），这页没弹出来也照样响。 */
class RingPage : ComponentActivity() {
    private var id by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true); setTurnScreenOn(true); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); volumeControlStream = AudioManager.STREAM_ALARM
        Rings.init(this); id = intent?.getStringExtra("id").orEmpty()
        setContent { val r = Rings.get(id); if (r == null) LaunchedEffect(Unit) { finish() } else RingScreen(r) { finish() } }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); id = intent.getStringExtra("id").orEmpty() }
    override fun onStart() { super.onStart(); LakeStage.page = true }
    override fun onStop() { LakeStage.page = false; super.onStop() }
}

@Composable
private fun RingScreen(r: Ring, close: () -> Unit) {
    val hour = if (r.timer) 20.2f else r.h + r.m / 60f
    val live = remember(r.id) { LakeLive() }
    live.hour = hour; live.hz = if (r.timer) .34f else .32f; live.boat = if (r.timer) BOAT else -1f
    // 停了（通知上点的、自己响完的）就跟着关；刚开的头两秒服务可能还没起来
    LaunchedEffect(r.id) { delay(2_000); while (Rings.ringing == r.id) delay(250); close() }
    LaunchedEffect(Rings.ringing) { if (Rings.ringing.isEmpty()) { delay(2_200); if (Rings.ringing.isEmpty()) close() } }
    BackHandler { }
    val a = remember { Animatable(0f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(500, easing = Curves.decel)) }
    val dark = Life.panel(hour); val sky = rgb(Life.mix(Life.tint(hour, 0), dark, .55f)); val low = rgb(Life.mix(Life.tint(hour, 0), dark, .72f)); val ink = rgb(dark)
    val shadow = Shadow(Color.Black.copy(alpha = .3f), Offset(0f, 2f), 16f)
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(.4f to sky, .6f to low))) {
        val w = maxWidth
        Box(Modifier.align(BiasAlignment(0f, .06f)).requiredSize(w, w / 2)) {
            LakeSky(live, Modifier.fillMaxSize())
            if (r.timer) Boat(r.done)
            Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(0f to sky, .42f to sky.copy(alpha = 0f), .78f to low.copy(alpha = 0f), 1f to low)) })
        }
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 28.dp).graphicsLayer { alpha = a.value; translationY = (1 - a.value) * 16.dp.toPx() }, horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(.16f))
            if (r.label.isNotBlank() && !r.timer) Txt(r.label, Color.White, 18.sp, maxLines = 1, shadow = shadow)
            Txt(if (r.timer) r.short.ifBlank { "到点了" } else RingData.hm(r.h, r.m), Color.White, if (r.timer) 52.sp else 88.sp, lineHeight = if (r.timer) 64.sp else 96.sp, weight = FontWeight.Light, maxLines = 1, shadow = shadow)
            Txt(Rings.line(r), Color.White, 17.sp, Modifier.widthIn(max = 340.dp).padding(top = 6.dp), lineHeight = 27.sp, align = TextAlign.Center, maxLines = 3, shadow = shadow)
            Spacer(Modifier.weight(1f))
            Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Big(if (r.timer) "再加 1 分" else "再睡 10 分", Color.White.copy(alpha = .2f), Color.White) { Rings.more(r.id); close() }
                Big(if (r.timer) "知道了" else "起来了", Color.White, ink) { Rings.stop(r.id); close() }
            }
        }
    }
}

/** 船靠在右岸：到点了。 */
private const val BOAT = .88f

@Composable
private fun LakeSky(live: LakeLive, modifier: Modifier) {
    val ctx = LocalContext.current
    val face = remember(live) { arrayOfNulls<LakeStage.Face>(1) }
    remember { LakeStage.still = runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false); 0 }
    AndroidView(
        factory = { c ->
            TextureView(c).also { v ->
                v.isOpaque = false
                v.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { val f = LakeStage.Face(live, st, w, h); face[0] = f; LakeStage.add(c, f) }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { face[0]?.let { it.w = w; it.h = h; it.dirty = true }; LakeStage.wake() }
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { val ok = face[0]?.let { LakeStage.remove(it) } ?: true; face[0] = null; return ok }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun Boat(done: Boolean) {
    var t by remember { mutableLongStateOf(0L) }; val fx = remember { LifeFx() }
    LaunchedEffect(Unit) { while (!LakeStage.still) withFrameNanos { t = it } }
    Canvas(Modifier.fillMaxSize()) {
        val s = t % 3_600_000_000_000L / 1e9f
        drawIntoCanvas { c -> val n = c.nativeCanvas; n.save(); n.scale(density, density); fx.boat(n, size.width / density, size.height / density, s, BOAT, false, done); n.restore() }
    }
}

@Composable
private fun Big(t: String, fill: Color, ink: Color, onClick: () -> Unit) {
    Pressable(onClick, Modifier.fillMaxWidth().height(64.dp), label = t) { on ->
        val s by animateFloatAsState(if (on) .97f else 1f, tween(if (on) 70 else 180), label = "big")
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = s; scaleY = s }.background(fill, RoundedCornerShape(32.dp)), contentAlignment = Alignment.Center) { Txt(t, ink, 19.sp, weight = FontWeight.SemiBold, maxLines = 1) }
    }
}
private fun rgb(c: FloatArray) = Color(c[0].coerceIn(0f, 255f) / 255f, c[1].coerceIn(0f, 255f) / 255f, c[2].coerceIn(0f, 255f) / 255f)
