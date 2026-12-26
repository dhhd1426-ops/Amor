package com.fuguang.lueying

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val duoIc = Ic("M5.5 3.5h6A1.5 1.5 0 0 1 13 5v3M8 17.5H5.5A1.5 1.5 0 0 1 4 16V5a1.5 1.5 0 0 1 1.5-1.5M12.500 8h6A1.5 1.5 0 0 1 20 9.5v9.500a1.5 1.5 0 0 1-1.5 1.5h-6A1.5 1.5 0 0 1 11 19V9.5A1.5 1.5 0 0 1 12.500 8M14.700 17.800h1.600")
private val pulseIc = Ic("M3.500 12.500h4l2.500-7 4 13 2.500-6h4")
private val keyIc = Ic("M11.200 12.300L20 3.500M16 7.500l3 3", circles = listOf(floatArrayOf(8f, 15.500f, 4.500f)))
private val cableIc = Ic("M12 21v-6M8 9h8v3a4 4 0 0 1-8 0zM10 9V4.500M14 9V4.500")
private val phoneIc = Ic("M8.500 3h7A1.5 1.5 0 0 1 17 4.500v15a1.5 1.5 0 0 1-1.5 1.5h-7A1.5 1.5 0 0 1 7 19.500v-15A1.5 1.5 0 0 1 8.500 3M11 18h2")

/**
 * 「我的 › 功能 › 双机互联」（原型 Xo9MTQTXF9uYcrFaV2f3Tz）：先选这台放兜里还是拿手上。
 * 放兜里：插数据线，或者授权无线调试再亮码 → 等用 / 连着。拿手上：插线或扫码 → 操控页（DuoView）；开着时点进来直接就是操控页。
 * 配好以后右上角是总开关：关着什么都不跑，只有自己点才打开，不用重新配对。
 */
@Composable
internal fun DuoPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    remember { Duo.init(ctx); 0 }
    // 还没配上时才在这儿盯着线；配好以后跟着总开关走
    LaunchedEffect(Duo.role) { if (Duo.role == "screen" && Duo.peer.isEmpty()) DuoUsb.start(ctx) }
    DisposableEffect(Unit) { onDispose { if (!Duo.hold) DuoUsb.stop() } }
    LaunchedEffect(Duo.hold, Duo.fresh, Duo.peer) {
        if (Duo.role == "screen" && Duo.peer.isNotEmpty() && (Duo.hold || Duo.fresh)) { Duo.keep(true); Duo.fresh = false; DuoView.open(ctx); onBack() }
    }
    val step = when {
        Duo.role == "" -> "pick"
        Duo.role == "screen" -> if (Duo.peer.isEmpty()) "scan" else "enter"
        Duo.peer.isNotEmpty() -> "ready"   // 插线配上的不用再授权无线
        !Duo.granted -> "grant"
        else -> "code"
    }
    // 配对到一半：服务得在，二维码和授权才有
    LaunchedEffect(step) { if ((step == "grant" || step == "code") && !Duo.awake) DuoHost.on(ctx) }
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
        Box {
            CardPageHead("双机互联", onBack = {
                // 还没配上时，返回先回到「选哪台」
                if (step == "scan" || step == "grant" || step == "code") { DuoHost.off(ctx); DuoUsb.stop(); Duo.pick("") } else onBack()
            })
            if (Duo.role != "") Row(Modifier.align(Alignment.TopEnd).padding(end = 44.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                PressSurface({ DuoDiagView.open(ctx) }, Modifier.size(40.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .9f, label = "诊断") { SvgIcon(pulseIc, Page.muted, 20.dp, stroke = 1.6f, modifier = Modifier.align(Alignment.Center)) }
                if (step == "ready" || step == "enter") { Spacer(Modifier.width(6.dp)); Power(ctx) }
            }
        }
        AnimatedContent(step, Modifier.weight(1f).fillMaxWidth(), transitionSpec = { fadeIn(tween(260, 60)) togetherWith fadeOut(tween(180)) }, label = "duo") { s ->
            when (s) {
                "pick" -> Pick(ctx)
                "scan" -> Scan()
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    when (s) {
                        "grant" -> Grant(ctx)
                        "code" -> Code()
                        "enter" -> Enter(ctx)
                        else -> {
                            Sleepy(Duo.awake) { Art(if (Duo.live) "pocket-in" else "pocket", Modifier.height(260.dp)) }
                            Big(Duo.peer)
                            How(if (Duo.live) "正在使用" else if (Duo.awake) "等它连接" else "")
                            if (!Duo.awake) Forget { DuoHost.forget(ctx) }
                        }
                    }
                    if (s == "ready" || s == "enter") Stay(ctx)
                    if (Duo.log.isNotEmpty()) Log(ctx)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun Pick(ctx: Context) {
    Column(Modifier.fillMaxSize().padding(bottom = 8.dp)) {
        Tile("放兜里", "pocket", Modifier.weight(1f)) { Duo.pick("host"); DuoHost.on(ctx) }
        Spacer(Modifier.height(10.dp))
        Tile("拿手上", "hand", Modifier.weight(1f)) { Duo.pick("screen") }
    }
}

@Composable
private fun Tile(name: String, art: String, modifier: Modifier, onClick: () -> Unit) {
    PressSurface(onClick, modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), pressScale = .975f, label = name) {
        Art(art, Modifier.align(Alignment.BottomEnd).padding(end = 26.dp, top = 14.dp).fillMaxHeight())
        Txt(name, Page.ink, 24.sp, Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 20.dp), weight = FontWeight.SemiBold)
    }
}

@Composable
private fun Art(name: String, modifier: Modifier) {
    val ctx = LocalContext.current
    Crossfade(name, modifier.aspectRatio(200f / 276f), tween(420), label = "art") { n ->
        val bmp = remember(n) {
            runCatching {
                val svg = com.caverock.androidsvg.SVG.getFromAsset(ctx.assets, "duo/$n.svg")
                svg.setDocumentWidth("600"); svg.setDocumentHeight("828")
                Bitmap.createBitmap(600, 828, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(android.graphics.Canvas(it)) }.asImageBitmap()
            }.getOrNull()
        }
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize())
    }
}

/** 关着的时候画淡下去，像睡了。 */
@Composable
private fun Sleepy(on: Boolean, art: @Composable () -> Unit) {
    val a by animateFloatAsState(if (on) 1f else .42f, tween(420), label = "sleep")
    Box(Modifier.graphicsLayer { alpha = a }) { art() }
}

@Composable
private fun How(text: String) = Crossfade(text, Modifier.height(24.dp), tween(200), label = "how") { Txt(it, Page.muted, 14.sp, align = TextAlign.Center) }

/** 总开关。三星上还开着应用时，先说清楚哪些会一起关；拿手上那台关的时候在操控页里问，这里只管打开。 */
@Composable
private fun Power(ctx: Context) {
    val scope = rememberCoroutineScope()
    val host = Duo.role == "host"
    var ask by remember { mutableStateOf<List<String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    CardSwitch(if (host) Duo.awake else Duo.hold, "双机互联") { v ->
        if (busy) return@CardSwitch
        if (!host) { if (v) Duo.fresh = true }
        else if (v) DuoHost.on(ctx)
        else if (!Duo.live) DuoHost.off(ctx)
        else { busy = true; scope.launch { val a = withContext(Dispatchers.IO) { DuoHost.apps() }; busy = false; if (a.isEmpty()) DuoHost.off(ctx) else ask = a } }
    }
    Ask(ask, { ask = null }) { ask = null; DuoHost.off(ctx) }
}

@Composable
private fun Ask(apps: List<String>?, onNo: () -> Unit, onYes: () -> Unit) {
    val t = remember { Animatable(0f) }
    var kept by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(apps) {
        if (apps != null) { kept = apps; t.animateTo(1f, spring(dampingRatio = .78f, stiffness = 380f)) }
        else if (kept != null) { t.animateTo(0f, tween(200)); kept = null }
    }
    val a = apps ?: kept ?: return
    Popup(
        popupPositionProvider = remember { object : PopupPositionProvider { override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset.Zero } },
        onDismissRequest = onNo, properties = PopupProperties(focusable = true),
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = t.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = .5f)).pointerInput(Unit) { detectTapGestures { onNo() } }, contentAlignment = Alignment.Center) {
            Column(Modifier.padding(horizontal = 40.dp).widthIn(max = 320.dp).fillMaxWidth().graphicsLayer { val k = .9f + .1f * t.value; scaleX = k; scaleY = k }
                .pointerInput(Unit) { detectTapGestures { } }.background(Skin.pop, RoundedCornerShape(22.dp)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(a.take(4).joinToString("、") + if (a.size > 4) " 等 ${a.size} 个应用会一起关" else " 会一起关", Page.ink, 16.sp, Modifier.padding(vertical = 6.dp), align = TextAlign.Center, lineHeight = 24.sp)
                Spacer(Modifier.height(12.dp))
                Row {
                    PressSurface(onNo, Modifier.weight(1f).height(42.dp), RoundedCornerShape(12.dp), fill = CardBlock, pressScale = .96f, label = "取消") { Txt("取消", Page.ink, 14.5.sp, Modifier.align(Alignment.Center)) }
                    Spacer(Modifier.width(8.dp))
                    PressSurface(onYes, Modifier.weight(1f).height(42.dp), RoundedCornerShape(12.dp), fill = Skin.accent, pressedFill = Skin.accent, pressScale = .96f, label = "关掉") { Txt("关掉", Skin.onAccent, 14.5.sp, Modifier.align(Alignment.Center), weight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable
private fun Big(text: String) = Txt(text, Page.ink, 20.sp, Modifier.fillMaxWidth().padding(vertical = 18.dp), weight = FontWeight.SemiBold, align = TextAlign.Center)

@Composable
private fun Dot() { Box(Modifier.size(6.dp).background(Color(0xFF3FA35E), CircleShape)); Spacer(Modifier.width(7.dp)) }

@Composable
private fun Line(icon: Ic, title: String, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).background(CardBlock, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SvgIcon(icon, Skin.accent, 20.dp, stroke = 1.6f)
        Spacer(Modifier.width(12.dp))
        Txt(title, Page.ink, 15.sp, Modifier.weight(1f), maxLines = 1)
        end()
    }
}

@Composable
private fun Forget(onClick: () -> Unit) {
    PressSurface(onClick, Modifier.padding(top = 14.dp), fill = Color.Transparent, label = "解除配对") { Txt("解除配对", Page.muted, 14.sp, Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
}

/** 授权：配对码在系统设置里，切走就没了，所以在通知里填。通知没开先要通知。 */
@Composable
private fun Grant(ctx: Context) {
    fun toSettings(key: String = "toggle_adb_wireless") {
        if (key != "enable_adb") DuoHost.go(ctx, "pair")
        val i = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(":settings:fragment_args_key", key).putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) })
        val dev = Settings.Global.getInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        // 开发者选项还没开：先去「关于手机」连点版本号
        if (!dev || runCatching { ctx.startActivity(i) }.isFailure) {
            Duo.pairNote = "先连点 7 下「编译编号」打开开发者选项"
            runCatching { ctx.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) toSettings() else Duo.pairNote = "要允许通知，配对码在通知里填" }
    // 线接反了要到系统那边切，这里盯着
    var turned by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { turned = DuoUsb.hostNote(ctx); delay(2000) } }
    val usb = remember(Keep.ver, turned) { Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1 }
    Art("pocket", Modifier.height(260.dp))
    Spacer(Modifier.height(18.dp))
    Line(cableIc, if (usb) "插上数据线就行" else "数据线") {
        if (usb) Dot() else Go("去打开") { toSettings("enable_adb") }
    }
    Spacer(Modifier.height(10.dp))
    Line(keyIc, "无线") {
        PressSurface({
            if (Build.VERSION.SDK_INT < 30) Duo.pairNote = "这台系统太旧，要安卓 11 以上"
            else if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            else toSettings()
        }, fill = Skin.accent, pressedFill = Skin.accent, label = "去授权") { Txt("去授权", Skin.onAccent, 13.5.sp, Modifier.padding(horizontal = 16.dp, vertical = 9.dp), weight = FontWeight.SemiBold) }
    }
    val note = turned.ifEmpty { Duo.pairNote }
    if (note.isNotEmpty()) Txt(note, Page.muted, 13.5.sp, Modifier.padding(top = 14.dp), align = TextAlign.Center)
}

@Composable
private fun Code() {
    // 换了网络地址会变：隔几秒重出一张
    var text by remember { mutableStateOf("") }
    LaunchedEffect(Duo.port) { while (true) { text = withContext(Dispatchers.IO) { if (Duo.port > 0) Duo.code() else "" }; delay(4000) } }
    val bmp = remember(text) {
        if (text.isEmpty()) null else runCatching {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.CHARACTER_SET to "UTF-8"))
            val k = 12
            Bitmap.createBitmap(m.width * k, m.height * k, Bitmap.Config.ARGB_8888).apply { for (y in 0 until height) for (x in 0 until width) setPixel(x, y, if (m[x / k, y / k]) 0xFF111111.toInt() else -1) }.asImageBitmap()
        }.getOrNull()
    }
    Box(Modifier.padding(top = 26.dp).size(270.dp).background(Color.White, RoundedCornerShape(24.dp)).padding(18.dp), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp, "配对二维码", Modifier.fillMaxSize()) else LoadRing(Color(0xFF111111), 26.dp)
    }
    Big("用另一台扫一扫")
}

@Composable
private fun Scan() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ok by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok = it; if (!it) note = "要允许相机才能扫码" }
    LaunchedEffect(Unit) { if (!ok) ask.launch(Manifest.permission.CAMERA) }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.padding(top = 26.dp).size(300.dp).clip(RoundedCornerShape(26.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
            if (ok) {
                val cam = remember { BarcodeView(ctx).apply { decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE)) } }
                DisposableEffect(cam) {
                    cam.decodeContinuous { r ->
                        val t = r.text ?: return@decodeContinuous
                        if (busy) return@decodeContinuous
                        busy = true; note = "正在配对"
                        scope.launch {
                            val got = withContext(Dispatchers.IO) { runCatching { DuoView.pair(t) } }
                            got.onSuccess { Duo.fresh = true; Duo.link(it) }.onFailure { note = "没连上：" + DuoHost.why(it); delay(1800); busy = false }
                        }
                    }
                    cam.resume()
                    onDispose { cam.pauseAndWait() }
                }
                AndroidView({ cam }, Modifier.fillMaxSize())
            }
            if (busy) LoadRing(Color.White, 30.dp)
        }
        Big("插数据线，或扫另一台上的码")
        val say = note.ifEmpty { DuoUsb.note }
        if (say.isNotEmpty()) Txt(say, Page.muted, 13.5.sp, align = TextAlign.Center)
    }
}

@Composable
private fun Enter(ctx: Context) {
    Sleepy(false) { Art("hand", Modifier.height(300.dp)) }
    Big(Duo.peer)
    Forget { DuoStay.stop(ctx); DuoView.bye(); Duo.forget() }
}

@Composable
private fun Go(text: String, onClick: () -> Unit) {
    PressSurface(onClick, fill = Skin.accent, pressedFill = Skin.accent, label = text) { Txt(text, Skin.onAccent, 13.5.sp, Modifier.padding(horizontal = 16.dp, vertical = 9.dp), weight = FontWeight.SemiBold) }
}

/** 这台手机还差哪几步才不会在后台把 Amor 关掉（和「让她能按时找你」同一套，开过的不再列）。 */
@Composable
private fun Stay(ctx: Context) {
    val steps = remember(Keep.ver) { runCatching { Keep.needs(ctx).filter { it.key != "exact" } }.getOrDefault(emptyList()) }
    Spacer(Modifier.height(8.dp))
    for (s in steps) { Line(keyIc, s.title) { Go("去打开") { s.go(ctx) } }; Spacer(Modifier.height(10.dp)) }
}

/** 主机最近一场的记录：测熄屏时看黑没黑过，能整段复制。 */
@Composable
private fun Log(ctx: Context) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    Column(Modifier.padding(top = 18.dp).fillMaxWidth().background(CardBlock, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("最近一次", Page.ink, 15.sp, Modifier.weight(1f))
            PressSurface({ (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("双机互联", Duo.log)); copied = true }, fill = Color.Transparent, label = "复制记录") {
                Txt(if (copied) "已复制" else "复制", Skin.accent, 13.5.sp, Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
        Txt(Duo.log.trim().lines().takeLast(12).joinToString("\n"), Page.muted, 12.sp, Modifier.padding(end = 6.dp), lineHeight = 19.sp)
    }
}
