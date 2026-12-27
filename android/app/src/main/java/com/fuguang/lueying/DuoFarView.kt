package com.fuguang.lueying

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.concurrent.thread

/**
 * 出门也能连的设置页（原型 T2FFQGMMkK6SEWEyJNGVPt）：填一次服务器的地址和密码，两台一起配好。只在小米（遥控）上有，三星只有一个开关。
 * 从操控页顶上那颗「走哪条路」的图标进，或者从双机互联页的那一行进。
 */
class DuoFarView : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)   // 这页要填服务器密码，不进截图和最近任务
        Duo.init(this); Skin.init(Prefs(this))
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        setContent {
            // 图标深浅跟 Amor 的主题走，不跟系统的
            val light = Skin.light
            SideEffect { bars.isAppearanceLightStatusBars = light; bars.isAppearanceLightNavigationBars = light }
            Box(Modifier.fillMaxSize().background(Page.ground), Alignment.TopCenter) { FarPage { finish() } }
        }
    }

    companion object { fun open(ctx: Context) = ctx.startActivity(Intent(ctx, DuoFarView::class.java)) }
}

/** 正在配的那一趟。放在进程里：页面关了也接着配完。密码不放这儿。 */
private object FarRun {
    /** 0 登上服务器、1 装好服务器、2 配好小米、3 配好三星、4 试连一次；-1 没在配。 */
    var step by mutableIntStateOf(-1)
    var both by mutableStateOf(true)
    var err by mutableStateOf("")
    var wrong by mutableStateOf(false)
    var diag by mutableStateOf("")
    /** 错一次加一，页面拿它抖一下。 */
    var bad by mutableIntStateOf(0)

    private fun go(first: Int, f: () -> Unit) {
        if (step >= 0) return
        step = first; err = ""; wrong = false; diag = ""
        thread(name = "duo-far-set") {
            try { f() } catch (e: Throwable) {
                val at = step
                wrong = e is DuoFarSsh.BadPassword
                err = if (wrong) "看一眼服务器上设的密码" else DuoHost.why(e)
                if (!wrong) diag = "出门也能连没配成\n哪一步：${WHAT.getOrElse(at) { "" }}\n手机：${android.os.Build.MODEL}，安卓 ${android.os.Build.VERSION.RELEASE}\n" + generateSequence(e) { it.cause }.take(4).joinToString("\n") { "${it.javaClass.simpleName}：${it.message.orEmpty().take(400)}" }
                bad++
            }
            step = -1
        }
    }

    fun start(ip: String, pw: String) { val b = both; go(0) { DuoFar.setup(ip, pw, b) { step = it } } }
    fun share() = go(3) { DuoFar.share() }
    fun reset() { err = ""; diag = ""; wrong = false; thread(name = "duo-far") { DuoFar.forget() } }
    val WHAT = listOf("登上服务器", "装好服务器", "配好这台", "配好另一台", "试连一次")
}

@Composable
private fun FarPage(onBack: () -> Unit) {
    val go = FarRun.step >= 0
    val done = DuoFar.set && !go
    val focus = LocalFocusManager.current
    val touch = LocalHapticFeedback.current
    var ip by remember { mutableStateOf(DuoFar.ip) }
    var pw by remember { mutableStateOf("") }
    val shake = remember { Animatable(0f) }
    var seen by remember { mutableIntStateOf(FarRun.bad) }
    LaunchedEffect(FarRun.bad) {
        if (FarRun.bad == seen) return@LaunchedEffect
        seen = FarRun.bad
        touch.performHapticFeedback(HapticFeedbackType.LongPress)
        if (FarRun.wrong) for (x in listOf(-7f, 7f, -7f, 7f, 0f)) shake.animateTo(x, tween(72))
    }
    LaunchedEffect(done) { if (done) pw = "" }
    val peer = Duo.peer.ifEmpty { "另一台" }
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val mapH by animateDpAsState(if (typing) 0.dp else 232.dp, tween(280), label = "map")

    fun start() { if (ip.isBlank() || pw.isEmpty() || go) return; focus.clearFocus(); FarRun.start(ip, pw) }

    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 14.dp)) {
        CardPageHead("出门也能连", onBack = onBack)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            // 键盘升起来时让出地方，填的两行要都看得见
            Box(Modifier.height(mapH).graphicsLayer { alpha = (mapH.value / 232f).coerceIn(0f, 1f) }, Alignment.Center) {
                FarMap(FarRun.step, FarRun.both, DuoFar.set, DuoStay.phase == "on" && !go, DuoFar.via, Duo.myName, peer)
            }
            Swap(when {
                go -> listOf("登上服务器", "装好服务器", "配好这台", "配好$peer", "试连一次")[FarRun.step.coerceIn(0, 4)]
                FarRun.wrong -> "密码不对"
                FarRun.err.isNotEmpty() -> "没配成"
                DuoFar.given -> "出门也能连了"
                DuoFar.set -> "这台配好了"
                else -> "填一次服务器"
            }, 20, Page.ink)
            Swap(when {
                go -> ""
                FarRun.err.isNotEmpty() -> FarRun.err
                DuoFar.given -> ""
                DuoFar.set -> "${peer}连上时自动配"
                else -> "密码只用这一次，不保存"
            }, 14, if (FarRun.err.isNotEmpty() && !go) Page.accent else Page.muted)
            Spacer(Modifier.height(18.dp))
            AnimatedContent(if (go) 1 else if (done) 2 else 0, Modifier.fillMaxWidth(), transitionSpec = { fadeIn(tween(260, 60)) togetherWith fadeOut(tween(160)) }, label = "far") { s ->
                when (s) {
                    0 -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FarRow("地址") { FarField(ip, "公网 IP", false, KeyboardType.Uri, ImeAction.Next, {}) { ip = it; FarRun.err = ""; FarRun.wrong = false } }
                        FarRow("密码", Modifier.graphicsLayer { translationX = shake.value.dp.toPx() }) { FarField(pw, "root 的密码", true, KeyboardType.Password, ImeAction.Done, ::start) { pw = it; FarRun.err = ""; FarRun.wrong = false } }
                        FarRow("两台一起配", wide = true) { CardSwitch(FarRun.both, "两台一起配") { FarRun.both = it } }
                        Spacer(Modifier.height(10.dp))
                        val ready = ip.isNotBlank() && pw.isNotEmpty()
                        val a by animateFloatAsState(if (ready) 1f else .4f, tween(200), label = "ready")
                        PressSurface(::start, Modifier.fillMaxWidth().height(52.dp).graphicsLayer { alpha = a }, fill = Skin.accent, pressedFill = Skin.accent, pressScale = .97f, enabled = ready, label = "开始配置") {
                            Txt("开始配置", Skin.onAccent, 16.sp, Modifier.align(Alignment.Center), weight = FontWeight.SemiBold)
                        }
                    }
                    2 -> Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        PressSurface({ FarRun.share() }, Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), fill = Color.Transparent, pressScale = .98f, enabled = !DuoFar.given, label = peer) {
                            FarRow(peer, wide = true) { Txt(if (DuoFar.given) "已配好" else "现在配", if (DuoFar.given) Page.muted else Page.accent, 14.sp) }
                        }
                        FarRow("出门画质", wide = true) { Pair2(DuoFar.clear) { DuoFar.quality(it); if (DuoFar.via) DuoStay.moved() } }
                        // 按码率算的上限：3 兆或 8 兆的画面，加 0.4 兆声音
                        FarRow("一小时最多", wide = true) { Swap(if (DuoFar.clear) "3.8 GB" else "1.5 GB", 14, Page.muted, 0) }
                        PressSurface({ FarRun.reset() }, Modifier.padding(top = 8.dp), fill = Color.Transparent, label = "换服务器") { Txt("换服务器", Page.muted, 14.sp, Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
                    }
                    else -> Spacer(Modifier.height(1.dp))
                }
            }
            if (FarRun.diag.isNotEmpty() && !go) Column(Modifier.padding(top = 14.dp)) { DiagBox(FarRun.diag) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Swap(text: String, size: Int, color: Color, gap: Int = 6) = AnimatedContent(text, Modifier.padding(top = gap.dp), transitionSpec = { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(140)) }, label = "say") {
    Txt(it.ifEmpty { " " }, color, size.sp, Modifier.widthIn(max = 310.dp), weight = if (size > 16) FontWeight.SemiBold else FontWeight.Normal, align = TextAlign.Center, lineHeight = (size * 1.5f).sp)
}

@Composable
private fun FarRow(name: String, modifier: Modifier = Modifier, wide: Boolean = false, end: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 58.dp).background(CardBlock, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(name, if (wide) Page.ink else Page.muted, if (wide) 15.sp else 14.sp, if (wide) Modifier.weight(1f) else Modifier.width(56.dp), maxLines = 1)
        end()
    }
}

@Composable
private fun RowScope.FarField(v: String, hint: String, secret: Boolean, type: KeyboardType, act: ImeAction, onDone: () -> Unit, onChange: (String) -> Unit) {
    BasicTextField(
        v, { onChange(it.replace("\n", "")) }, Modifier.weight(1f).semantics { contentDescription = hint }, singleLine = true,
        textStyle = TextStyle(fontFamily = Sans, color = Page.ink, fontSize = 16.sp), cursorBrush = SolidColor(Page.accent),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = act, autoCorrectEnabled = false), keyboardActions = KeyboardActions(onDone = { onDone() }),
        decorationBox = { inner -> Box(Modifier.fillMaxWidth().heightIn(min = 40.dp), Alignment.CenterStart) { if (v.isEmpty()) Txt(hint, Page.muted.copy(alpha = .5f), 16.sp, maxLines = 1); inner() } },
    )
}

/** 省流量 / 清楚：滑块。 */
@Composable
private fun Pair2(right: Boolean, onPick: (Boolean) -> Unit) {
    val x by animateFloatAsState(if (right) 1f else 0f, spring(dampingRatio = .92f, stiffness = 380f), label = "seg")
    Box(Modifier.width(152.dp).height(40.dp).background(Skin.well(.35f), RoundedCornerShape(20.dp)).padding(4.dp)) {
        Box(Modifier.graphicsLayer { translationX = x * 72.dp.toPx() }.width(72.dp).height(32.dp).background(Skin.accent, RoundedCornerShape(16.dp)))
        Row { for ((i, n) in listOf("省流量", "清楚").withIndex()) Pressable({ onPick(i == 1) }, label = n) { _ ->
            Box(Modifier.width(72.dp).height(32.dp), Alignment.Center) { Txt(n, if (right == (i == 1)) Skin.onAccent else Page.muted, 14.sp, maxLines = 1) }
        } }
    }
}

// ---- 两台手机和服务器 ----

private val dusk = Brush.verticalGradient(0f to Color(0xFF3A4672), .6f to Color(0xFFC08A86), 1f to Color(0xFFE9B48E), startY = 5f, endY = 113f)

/** 348 × 232 的一幅画：小米在左，三星在右，服务器在上面。点点往哪边流，就是现在走哪条路。 */
@Composable
private fun FarMap(step: Int, both: Boolean, set: Boolean, on: Boolean, far: Boolean, mine: String, peer: String) {
    val go = step >= 0
    @Composable fun f(v: Boolean, bounce: Boolean = false) = animateFloatAsState(if (v) 1f else 0f, if (bounce) spring(dampingRatio = .62f, stiffness = 420f) else tween(300), label = "m")
    val up by f(set || go, true)
    val led1 by f(set || step >= 1); val led2 by f(set || step >= 2)
    val left by f(if (go) step < 3 || step == 4 else on && far)
    val right by f(if (go) step == 4 && both else on && far)
    val flat by f(if (go) step == 3 else on && !far)
    val tick1 by f(step >= 3, true); val tick2 by f(step >= 4 && both, true)
    val dim by f(set || go || on)
    val moving = go || on
    val phase = if (moving) rememberInfiniteTransition(label = "flow").animateFloat(0f, -16f, infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Restart), label = "p") else null
    val road = Page.muted.copy(alpha = .4f); val dot = Page.accent; val case = Page.muted.copy(alpha = .6f)
    val l1 = remember { Path().apply { moveTo(57f, 84f); cubicTo(62f, 56f, 88f, 48f, 128f, 48f) } }
    val l2 = remember { Path().apply { moveTo(220f, 48f); cubicTo(260f, 48f, 286f, 56f, 291f, 84f) } }
    val l3 = remember { Path().apply { moveTo(94f, 150f); lineTo(254f, 150f) } }
    val ok = remember { Path().apply { moveTo(-5.5f, .5f); lineTo(-1.5f, 4.5f); lineTo(5.5f, -3.5f) } }
    Box(Modifier.widthIn(max = 348.dp).fillMaxWidth().aspectRatio(348f / 232f)) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 348f, Offset.Zero) {
                fun way(p: Path, c: Color, w: Float, gap: Float, a: Float, at: Float = 0f) { if (a > 0f) drawPath(p, c, a.coerceAtMost(1f), Stroke(w, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(.1f, gap), at))) }
                for (p in listOf(l1, l2)) way(p, road, 3f, 9.9f, 1f)
                way(l3, road, 3f, 9.9f, 1f)
                val at = phase?.value ?: 0f
                way(l1, dot, 4f, 15.9f, left, at); way(l2, dot, 4f, 15.9f, right, at); way(l3, dot, 4f, 15.9f, flat, at)
                scale(.92f + .08f * up, Offset(174f, 54f)) {
                    val a = .45f + .55f * up.coerceIn(0f, 1f)
                    for ((y, c, l) in listOf(Triple(18f, Color(0xFF44546C), led1), Triple(56f, Color(0xFF3B495F), led2))) {
                        drawRoundRect(c, Offset(138f, y), Size(72f, 34f), CornerRadius(9f), alpha = a)
                        drawLine(Color(0xFF26303F), Offset(168f, y + 17f), Offset(198f, y + 17f), 4f, StrokeCap.Round, alpha = a)
                        drawCircle(Color(0xFF26303F), 4.5f, Offset(152f, y + 17f), alpha = a); drawCircle(Color(0xFFE9B48E), 4.5f, Offset(152f, y + 17f), alpha = l * a)
                    }
                }
                phone(26f, case, 1f, tick1, ok); phone(260f, case, .3f + .7f * dim, tick2, ok)
            }
        }
        // 名字用系统的字，跟着字号走
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Txt(mine, Page.muted, 13.sp, Modifier.weight(1f).padding(end = 60.dp), align = TextAlign.Center, maxLines = 1)
            Txt(peer, Page.muted, 13.sp, Modifier.weight(1f).padding(start = 60.dp), align = TextAlign.Center, maxLines = 1)
        }
    }
}

private fun DrawScope.phone(x: Float, case: Color, lit: Float, tick: Float, ok: Path) = translate(x, 92f) {
    drawRoundRect(case, Offset(.5f, .5f), Size(61f, 117f), CornerRadius(12f))
    drawRoundRect(Color(0xFF0D0D0D), Offset(2.5f, 2.5f), Size(57f, 113f), CornerRadius(9.5f))
    drawRoundRect(dusk, Offset(5f, 5f), Size(52f, 108f), CornerRadius(7f), alpha = lit)
    for (i in 0..5) drawRoundRect(Color.White, Offset(12f + i % 3 * 14f, 76f + i / 3 * 14f), Size(10f, 10f), CornerRadius(3f), alpha = .85f * lit)
    if (tick > 0f) translate(60f, 6f) { scale(tick, Offset.Zero) { drawCircle(Color(0xFFE9B48E), 12f, Offset.Zero); drawPath(ok, Color(0xFF2A211B), style = Stroke(2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
}
