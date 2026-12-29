package com.fuguang.lueying

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val duoIc = Ic("M5.5 3.5h6A1.5 1.5 0 0 1 13 5v3M8 17.5H5.5A1.5 1.5 0 0 1 4 16V5a1.5 1.5 0 0 1 1.5-1.5M12.500 8h6A1.5 1.5 0 0 1 20 9.5v9.500a1.5 1.5 0 0 1-1.5 1.5h-6A1.5 1.5 0 0 1 11 19V9.5A1.5 1.5 0 0 1 12.500 8M14.700 17.800h1.600")
internal val farIc = Ic("M5.500 4.500h13v6.500h-13zM5.500 13h13v6.500h-13zM8.500 7.700h0.010M8.500 16.200h0.010")
private val fullIc = Ic("M4 16.500a8.500 8.500 0 1 1 16 0M12 14.500l4-5.500M11.990 14.500h0.020")
private val pulseIc = Ic("M3.500 12.500h4l2.500-7 4 13 2.500-6h4")
private val keyIc = Ic("M11.200 12.300L20 3.500M16 7.500l3 3", circles = listOf(floatArrayOf(8f, 15.500f, 4.500f)))
private val cableIc = Ic("M12 21v-6M8 9h8v3a4 4 0 0 1-8 0zM10 9V4.500M14 9V4.500")
private val phoneIc = Ic("M8.500 3h7A1.5 1.5 0 0 1 17 4.500v15a1.5 1.5 0 0 1-1.5 1.5h-7A1.5 1.5 0 0 1 7 19.500v-15A1.5 1.5 0 0 1 8.500 3M11 18h2")

/**
 * 「我的 › 功能 › 双机互联」（原型 Xo9MTQTXF9uYcrFaV2f3Tz）：先选这台当主机还是当遥控。
 * 主机：亮 6 位码 → 还没授权就再插一次线（没有线走系统的无线调试）→ 等用 / 连着。遥控：找主机 → 输码 → 操控页（DuoView）；开着时点进来直接就是操控页。
 * 任何一步直接插上数据线都行，不用输码。
 * 配好以后右上角是总开关：关着什么都不跑，只有自己点才打开，不用重新配对。
 */
@Composable
internal fun DuoPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    remember { Duo.init(ctx); 0 }
    // 还没配好时才在这儿盯着线；配好以后跟着总开关走
    LaunchedEffect(Duo.role) { if (Duo.role == "screen" && (Duo.peer.isEmpty() || Duo.need)) DuoUsb.start(ctx) }
    DisposableEffect(Unit) { onDispose { if (!Duo.hold) DuoUsb.stop() } }
    LaunchedEffect(Duo.hold, Duo.fresh, Duo.peer, Duo.need) {
        if (Duo.role == "screen" && Duo.peer.isNotEmpty() && !Duo.need && (Duo.hold || Duo.fresh)) { Duo.keep(true); Duo.fresh = false; DuoView.open(ctx); onBack() }
    }
    // 遥控：盯着附近有没有正亮着码的主机。找不到要连着两次才算没了，别闪
    var spot by remember { mutableStateOf<Duo.Spot?>(null) }
    LaunchedEffect(Duo.role, Duo.peer) {
        var miss = 0
        while (Duo.role == "screen" && Duo.peer.isEmpty()) {
            val s = withContext(Dispatchers.IO) { Duo.scout() }
            if (s != null) { miss = 0; if (s.ip != spot?.ip || s.port != spot?.port) spot = s } else if (++miss >= 2) spot = null
            delay(if (spot == null) 1500 else 5000)
        }
    }
    // 主机：授权在不在。常驻小进程每几秒来连一次，刚打开时多等等；刚输完码的不用等
    var auth by remember { mutableStateOf(true) }
    LaunchedEffect(Duo.role, Duo.peer, Duo.awake) {
        var miss = 0
        while (Duo.role == "host" && Duo.peer.isNotEmpty() && Duo.awake) { miss = if (DuoHost.ready) 0 else miss + 1; auth = miss < if (Duo.paired) 1 else 9; delay(800) }
        auth = true
    }
    var nowire by remember { mutableStateOf(false) }
    val step = when {
        Duo.role == "" -> "pick"
        Duo.role == "screen" -> if (Duo.peer.isEmpty()) { if (spot == null) "find" else "pin" } else if (Duo.need) "wire" else "enter"
        Duo.peer.isEmpty() -> "code"
        Duo.awake && !Duo.live && (!auth || Duo.paired && !DuoHost.ready) -> if (nowire) "nowire" else "wire"
        else -> "ready"
    }
    LaunchedEffect(step) {
        if (step == "code") { if (!Duo.awake) DuoHost.on(ctx); Duo.freshPin() }
        if (step == "ready") nowire = false
        // 遥控等着的时候，主机也可能走无线调试授权好了
        if (step == "wire" && Duo.role == "screen") { val h = Duo.parse(Duo.get("code")); while (h != null && Duo.need) { if (withContext(Dispatchers.IO) { Duo.granted(h) }) { Duo.lack(false); Duo.fresh = true } else delay(2500) } }
    }
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize()) {
        Box {
            CardPageHead(if (step == "nowire") "没有线" else if (Duo.role == "host") "主机" else if (Duo.role == "screen") "遥控" else "双机互联", onBack = {
                // 还没配上时，返回先回到「选哪台」
                if (step == "nowire") nowire = false else if (step == "find" || step == "pin" || step == "code") { DuoHost.off(ctx); DuoUsb.stop(); Duo.pick("") } else onBack()
            })
            if (Duo.role != "") Row(Modifier.align(Alignment.TopEnd).padding(end = 44.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                PressSurface({ DuoDiagView.open(ctx) }, Modifier.size(40.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .9f, label = "诊断") { SvgIcon(pulseIc, Page.muted, 20.dp, stroke = 1.6f, modifier = Modifier.align(Alignment.Center)) }
                if (step == "ready" || step == "enter" || step == "wire" && Duo.role == "host") { Spacer(Modifier.width(6.dp)); Power(ctx) }
            }
        }
        AnimatedContent(step, Modifier.weight(1f).fillMaxWidth(), transitionSpec = { fadeIn(tween(260, 60)) togetherWith fadeOut(tween(180)) }, label = "duo") { s ->
            when (s) {
                "pick" -> Pick(ctx)
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    when (s) {
                        "find" -> { Art("hand", Modifier.height(260.dp)); Say("正在找主机", "在另一台手机上打开双机互联，选「当主机」") ; if (DuoUsb.note.isNotEmpty()) Tip(DuoUsb.note) }
                        "pin" -> Pin(spot)
                        "code" -> Code(ctx)
                        "wire" -> Wire(ctx) { nowire = true }
                        "nowire" -> NoWire(ctx)
                        "enter" -> Enter(ctx)
                        else -> {
                            Sleepy(Duo.awake) { Art(if (Duo.live) "pocket-in" else "pocket", Modifier.height(260.dp)) }
                            Big(Duo.peer)
                            How(if (Duo.live) "正在使用" else if (Duo.awake) "等它连接" else "")
                            if (!Duo.awake) Forget { DuoHost.forget(ctx) }
                        }
                    }
                    if (s == "ready") {
                        Spacer(Modifier.height(8.dp))
                        Line(farIc, "出门也能连") { if (DuoFar.set) CardSwitch(DuoFar.on, "出门也能连") { DuoFar.turn(it) } else Txt("在${Duo.peer}上设置", Page.muted, 14.sp, maxLines = 1) }
                        Spacer(Modifier.height(8.dp))
                        var full by remember { mutableStateOf(Duo.get("full") == "1") }
                        Line(fullIc, "熄屏跑满帧") { CardSwitch(full, "熄屏跑满帧") { full = it; DuoHost.full(it) } }
                    }
                    if (s == "enter") {
                        Spacer(Modifier.height(8.dp))
                        PressSurface({ DuoFarView.open(ctx) }, Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), fill = Color.Transparent, pressScale = .98f, label = "出门也能连") {
                            Line(farIc, "出门也能连") { Txt(if (!DuoFar.set) "没设置" else if (DuoFar.given) "已配好" else "差${Duo.peer}", Page.muted, 14.sp, maxLines = 1) }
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
        Txt("这台是${Duo.brand} ${Duo.myName}，用来".replace("是 ", "是"), Page.muted, 14.sp, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 12.dp), maxLines = 1)
        Tile("当主机", "放口袋里", "pocket", Modifier.weight(1f)) { Duo.pick("host"); DuoHost.on(ctx) }
        Spacer(Modifier.height(10.dp))
        Tile("当遥控", "拿手上操控主机", "hand", Modifier.weight(1f)) { Duo.pick("screen") }
    }
}

@Composable
private fun Tile(name: String, use: String, art: String, modifier: Modifier, onClick: () -> Unit) {
    PressSurface(onClick, modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp), pressScale = .975f, label = "$name，$use") {
        Art(art, Modifier.align(Alignment.BottomEnd).padding(end = 26.dp, top = 14.dp).fillMaxHeight())
        Column(Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 20.dp)) {
            Txt(name, Page.ink, 24.sp, weight = FontWeight.SemiBold)
            Txt(use, Page.muted, 14.sp, Modifier.padding(top = 7.dp))
        }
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

/** 一页就说一件事：大字是现在做什么，小字是怎么做。 */
@Composable
private fun Say(big: String, small: String) {
    Txt(big, Page.ink, 18.sp, Modifier.padding(top = 18.dp), weight = FontWeight.SemiBold, align = TextAlign.Center)
    if (small.isNotEmpty()) Tip(small)
}

@Composable
private fun Tip(text: String) = Txt(text, Page.muted, 14.sp, Modifier.padding(top = 8.dp).widthIn(max = 300.dp), align = TextAlign.Center, lineHeight = 22.sp)

/** 去开发者选项，[key] 那一行会高亮。还没开的先带去「关于手机」，返回 false。 */
internal fun develop(ctx: Context, key: String): Boolean {
    val i = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra(":settings:fragment_args_key", key).putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) })
    val dev = Settings.Global.getInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
    // 开发者选项还没开：先去「关于手机」连点版本号
    if (!dev || runCatching { ctx.startActivity(i) }.isFailure) {
        Duo.pairNote = "先连点 7 下「编译编号」打开开发者选项"
        runCatching { ctx.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        return false
    }
    return true
}

/** 主机亮码。插线不用码，但要先开 USB 调试，没开的在这儿带过去。 */
@Composable
private fun Code(ctx: Context) {
    AnimatedContent(Duo.pin, Modifier.padding(top = 30.dp), transitionSpec = { fadeIn(tween(260, 60)) togetherWith fadeOut(tween(160)) }, label = "pin") { p ->
        Txt(if (p.length == 6) p.take(3) + " " + p.drop(3) else " ", Page.ink, 62.sp, weight = FontWeight.SemiBold, spacing = 3.sp, maxLines = 1)
    }
    Say("在另一台手机上输入这个码", "")
    Spacer(Modifier.height(18.dp))
    Art("pocket", Modifier.height(200.dp))
    Spacer(Modifier.height(26.dp))
    Usb(ctx, "有数据线就直接插上，不用输码")
}

/** 数据线那一行：USB 调试没开就给去打开的按钮；线接反了说怎么换。 */
@Composable
private fun Usb(ctx: Context, text: String) {
    var turned by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { while (true) { turned = DuoUsb.hostNote(ctx); delay(2000) } }
    val usb = remember(Keep.ver, turned) { Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1 }
    if (usb) Row(verticalAlignment = Alignment.CenterVertically) { SvgIcon(cableIc, Page.muted, 18.dp, stroke = 1.6f); Spacer(Modifier.width(8.dp)); Txt(text, Page.muted, 14.sp) }
    else Line(cableIc, "用数据线要开 USB 调试") { Go("去打开") { develop(ctx, "enable_adb") } }
    val note = turned.ifEmpty { if (usb) "" else Duo.pairNote }
    if (note.isNotEmpty()) Tip(note)
}

/** 遥控输码：六个格子，满六位自己去配，错了抖一下清空重来。 */
@Composable
private fun Pin(spot: Duo.Spot?) {
    val s = remember { spot } ?: return
    val at = spot ?: s
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val shake = remember { Animatable(0f) }
    val touch = LocalHapticFeedback.current
    var v by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var ok by remember { mutableStateOf(false) }
    val who = at.brand.ifEmpty { "主机" }
    val ask = "输入${who}屏幕上的 6 位码"
    var say by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { delay(350); runCatching { focus.requestFocus() } }
    fun go() {
        busy = true; say = "正在配对"
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Duo.join(at, v) } }
            r.onSuccess { ok = true; say = "" }.onFailure {
                say = if (it is Duo.WrongPin) "码不对，看一眼${who}上现在的码" else "没连上：" + DuoHost.why(it)
                touch.performHapticFeedback(HapticFeedbackType.LongPress)
                for (x in listOf(-7f, 7f, -7f, 7f, 0f)) shake.animateTo(x, tween(72))
                v = ""; busy = false
            }
        }
    }
    // 键盘会占掉下半屏：画收小，提示放在格子上面，别被键盘盖住
    Art("pocket", Modifier.height(140.dp))
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { Dot(); Txt(at.name, Page.ink, 20.sp, weight = FontWeight.SemiBold, maxLines = 1) }
    Crossfade(say.ifEmpty { ask }, animationSpec = tween(180), label = "say") { Tip(it) }
    BasicTextField(
        v, { t -> if (!busy) { v = t.filter { it.isDigit() }.take(6); if (say.isNotEmpty()) say = ""; if (v.length == 6) go() } },
        Modifier.padding(top = 18.dp, bottom = 8.dp).widthIn(max = 300.dp).fillMaxWidth().graphicsLayer { translationX = shake.value.dp.toPx() }.focusRequester(focus).semantics { contentDescription = ask },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done), cursorBrush = SolidColor(Color.Transparent),
        decorationBox = { _ ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in 0 until 6) {
                    val fill by animateColorAsState(if (ok) Skin.accent else CardBlock, tween(180), label = "cell")
                    val ring by animateColorAsState(if (!busy && i == v.length) Skin.accent else Color.Transparent, tween(180), label = "ring")
                    Box(Modifier.weight(1f).height(58.dp).background(fill, RoundedCornerShape(15.dp)).border(2.dp, ring, RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                        Txt(v.getOrNull(i)?.toString().orEmpty(), if (ok) Skin.onAccent else Page.ink, 26.sp, weight = FontWeight.SemiBold)
                    }
                }
            }
        },
    )
    if (DuoUsb.note.isNotEmpty()) Tip(DuoUsb.note)
}

/** 码对上了还差授权：安卓要插一次线。插上了画里的插头也插上。 */
@Composable
private fun Wire(ctx: Context, onNo: () -> Unit) {
    val host = Duo.role == "host"
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { on = runCatching { (ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra("plugged", 0) ?: 0) != 0 || !host && (ctx.getSystemService(Context.USB_SERVICE) as UsbManager).deviceList.isNotEmpty() }.getOrDefault(false); delay(700) } }
    Art(if (on) "cable-in" else "cable", Modifier.height(260.dp))
    Say("再插一次数据线", if (host) "插好后在这里点「允许」。之后拔掉就走无线，这台重启后再插一次" else "插好后点「确定」，再去${Duo.peer}上点「允许」")
    if (host) {
        val usb = remember(Keep.ver) { Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1 }
        Spacer(Modifier.height(18.dp))
        if (!usb) Usb(ctx, "")
        PressSurface(onNo, Modifier.padding(top = 6.dp), fill = Color.Transparent, label = "没有线") { Txt("没有线", Page.muted, 14.sp, Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
        Forget { DuoHost.forget(ctx) }
    } else {
        if (DuoUsb.note.isNotEmpty()) { Spacer(Modifier.height(12.dp)); Tip(DuoUsb.note) }
        Forget { DuoUsb.stop(); DuoView.bye(); Duo.forget() }
    }
}

/** 没有线：走系统的无线调试。系统的配对码切走就没了，所以在通知里填，通知没开先要通知。 */
@Composable
private fun NoWire(ctx: Context) {
    fun go() { DuoHost.go(ctx, "pair"); develop(ctx, "toggle_adb_wireless") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) go() else Duo.pairNote = "要允许通知，配对码在通知里填" }
    Art("hand", Modifier.height(260.dp))
    Say("这台先连上一个 Wi-Fi", "要用系统的无线调试授权，它只在连着 Wi-Fi 时能开，自己开的热点不算。授权完再换回热点")
    Spacer(Modifier.height(24.dp))
    PressSurface({
        if (Build.VERSION.SDK_INT < 30) Duo.pairNote = "这台系统太旧，要安卓 11 以上"
        else if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else go()
    }, fill = Skin.accent, pressedFill = Skin.accent, label = "去打开无线调试") { Txt("去打开无线调试", Skin.onAccent, 15.sp, Modifier.padding(horizontal = 24.dp, vertical = 14.dp), weight = FontWeight.SemiBold) }
    if (Duo.pairNote.isNotEmpty()) Tip(Duo.pairNote)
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
