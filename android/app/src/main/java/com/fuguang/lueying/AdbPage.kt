package com.fuguang.lueying

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val adbIc = Ic("M4 6h16v12H4zM7.500 10l2.500 2-2.500 2M12.500 14.500h4")

/**
 * 「我的 › 功能 › 无线调试」（原型 PYbPXZtqea1RoPJhgjsVE8）：开关、让不让另一台调、正在开着的两样，最下面诊断。
 * 要做什么都在聊天里跟她说，这里不放按钮。
 */
@Composable
internal fun AdbPage(onBack: () -> Unit) {
    val into = expandVertically(tween(360, easing = Curves.decel), expandFrom = Alignment.Top) + fadeIn(tween(260, 60))
    val out = shrinkVertically(tween(240, easing = Curves.standard), shrinkTowards = Alignment.Top) + fadeOut(tween(130))
    var diag by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { if (Adb.on) Adb.connect() }
    // 要读文件、翻系统的退出记录，不在界面线程上算
    LaunchedEffect(Adb.on, Adb.state) { while (true) { diag = withContext(Dispatchers.IO) { Adb.diag() }; delay(1000) } }
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
        CardPageHead("无线调试", onBack = onBack)
        Block {
            Row2("无线调试", if (Adb.on && Adb.note.isNotEmpty()) Adb.note else Adb.word()) { CardSwitch(Adb.on, "无线调试") { v -> Adb.set(v); if (v && !Adb.granted) AppSheet.open { AdbSheet() } } }
        }
        AnimatedVisibility(Adb.on && (Adb.state == "need" || Adb.state == "bad"), enter = into, exit = out) {
            PressSurface({ if (Adb.state == "need") AppSheet.open { AdbSheet() } else Adb.connect() }, Modifier.padding(top = 10.dp).fillMaxWidth().height(48.dp), fill = Skin.accent, pressedFill = Skin.accent.copy(alpha = .8f), pressScale = .97f, label = "去授权") {
                Txt(if (Adb.state == "need") "去授权" else "再连一次", Skin.onAccent, 15.sp, weight = FontWeight.SemiBold)
            }
        }
        AnimatedVisibility(Adb.on && AdbLink.paired, enter = into, exit = out) {
            Column(Modifier.padding(top = 10.dp)) {
                Block {
                    Row2("让${AdbLink.peer}调这台", if (AdbLink.given && Duo.role == "screen" && !AdbLink.linked) "等${AdbLink.peer}连过来" else "") { CardSwitch(AdbLink.given, "让${AdbLink.peer}调这台") { AdbLink.allow(it) } }
                    Row2("一小时后自动关", "") { CardSwitch(AdbLink.hour, "一小时后自动关") { AdbLink.hour(it) } }
                }
            }
        }
        // 正在开着的：在这儿也能停
        AnimatedVisibility(AdbMock.place.isNotEmpty() || AdbLink.clipOn, enter = into, exit = out) {
            Column(Modifier.padding(top = 10.dp)) {
                Block {
                    AnimatedVisibility(AdbMock.place.isNotEmpty(), enter = into, exit = out) { Row2("虚拟定位", AdbMock.place) { Stop { AdbMock.stop() } } }
                    AnimatedVisibility(AdbLink.clipOn, enter = into, exit = out) { Row2("剪贴板互通", if (AdbLink.linked || Duo.role == "screen") "" else "${AdbLink.peer}没连着") { Stop { AdbLink.clip(false) } } }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        DiagBox(diag)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Block(body: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().background(CardBlock, RoundedCornerShape(16.dp)).padding(vertical = 4.dp)) { body() }

@Composable
private fun Row2(title: String, sub: String, end: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(title, Page.ink, 15.5.sp)
            AnimatedContent(sub, transitionSpec = { fadeIn(tween(200, 40)) togetherWith fadeOut(tween(100)) }, label = "rowSub") { s -> if (s.isNotEmpty()) Txt(s, Page.muted, 13.sp, Modifier.padding(top = 2.dp), lineHeight = 19.sp) else Box(Modifier) }
        }
        Spacer(Modifier.width(12.dp)); end()
    }
}

@Composable
private fun Stop(onClick: () -> Unit) = PressSurface(onClick, Modifier.height(38.dp), fill = veil(.09f), label = "停下") { Txt("停下", Page.ink, 13.5.sp, Modifier.padding(horizontal = 16.dp)) }

/** 授权：和隐藏状态栏、双机互联同一套，授权过一次几处都能用。成了自己收起来。 */
@Composable
internal fun AdbSheet() {
    val ctx = LocalContext.current
    fun go() {
        Adb.begin(); BarPad.show(); DuoHost.go(ctx, "pair")
        if (!develop(ctx, "toggle_adb_wireless")) { Adb.note = "先在「关于手机」里连点 7 下版本号，再回来点「去授权」"; Toast.makeText(ctx, "连点 7 下版本号，再回 Amor", Toast.LENGTH_LONG).show() }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) go() else Adb.note = "要允许通知，配对码在通知里填" }
    val eyes = remember(Keep.ver) { PhoneA11y.live != null }
    var tried by remember { mutableStateOf(false) }
    LaunchedEffect(Adb.state) { if (Adb.state == "ok") { delay(900); AppSheet.close() } }
    val done = Adb.state == "ok"; val busy = Adb.state == "go"
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(if (done) "连上了" else "授权一次就好", Page.ink, 20.sp, Modifier.padding(top = 10.dp), weight = FontWeight.SemiBold, align = TextAlign.Center)
        val say = if (done) "" else if (busy) "正在连接" else Adb.note.ifEmpty { if (eyes) "在「无线调试」里把开关打开，别的 Amor 自己点、自己填" else "连着 Wi-Fi，在「无线调试」里点写着「配对码」的那一行，弹窗别关，下拉通知，把那 6 位码填进去" }
        AnimatedContent(say, transitionSpec = { fadeIn(tween(200, 40)) togetherWith fadeOut(tween(100)) }, label = "say") { s -> if (s.isNotEmpty()) Txt(s, Page.muted, 14.sp, Modifier.padding(top = 8.dp), align = TextAlign.Center, lineHeight = 22.sp) else Box(Modifier) }
        PressSurface({
            when {
                Build.VERSION.SDK_INT < 30 -> Adb.note = "这台系统太旧，要安卓 11 以上"
                !HideBar.wifi() -> Adb.note = "先连上一个 Wi-Fi，再点「去授权」"
                !eyes && Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED -> ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                else -> { tried = true; go() }
            }
        }, Modifier.padding(top = 22.dp).fillMaxWidth().height(52.dp), fill = Skin.accent, pressedFill = Skin.accent, pressScale = .97f, enabled = !done && !busy, label = "去授权") {
            if (busy) LoadRing(Skin.onAccent, 18.dp) else Txt(if (done) "好了" else "去授权", Skin.onAccent, 16.sp, weight = FontWeight.SemiBold)
        }
        if (!eyes && !done) PressSurface({ runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, Modifier.padding(top = 4.dp).fillMaxWidth().height(46.dp), fill = Color.Transparent, label = "打开无障碍，让 Amor 自己填") {
            Txt("打开无障碍，让 Amor 自己填", Skin.accent, 14.sp)
        }
        // 授权完想让它重启后自己连、想改系统设置，小米都差这一个，只在真配过一回还没成时说
        if (tried && Adb.mi && !done) Txt("改系统设置还要打开「USB 调试（安全设置）」，在同一页里", Page.muted, 13.sp, Modifier.padding(top = 6.dp), align = TextAlign.Center, lineHeight = 19.sp)
    }
}
