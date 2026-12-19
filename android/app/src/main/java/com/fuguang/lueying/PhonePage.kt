package com.fuguang.lueying

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val chev = Ic("M9.5 6l6 6-6 6")
private val a11yIc = Ic("M5 9h14M12 9v6M12 15l-3.500 5M12 15l3.500 5", circles = listOf(floatArrayOf(12f, 5f, 1.8f)))
private val bellIc = Ic("M6 17V11a6 6 0 0 1 12 0v6l1.500 2h-15zM10 21h4")
private val askIc = Ic("M9.500 9.500a2.500 2.500 0 1 1 4 2c-1 .7-1.500 1.200-1.500 2.300M12 17v.1", circles = listOf(floatArrayOf(12f, 12f, 8f)))
private val listIc = Ic("M4 7l1.500 1.500L8 6M4 13l1.500 1.500L8 12M4 19l1.500 1.500L8 18M12 7h8M12 13h8M12 19h8")

private fun go(ctx: Context, i: Intent) { runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
private fun modeName(m: String) = when (m) { PhoneGate.TURN -> "本轮问一次"; PhoneGate.NEVER -> "无须询问"; else -> "每次都询问" }
private fun ruleName(r: String) = when (r) { PhoneGate.OFF -> "不碰"; PhoneGate.EVERY -> "每步确认"; else -> "照常" }

/**
 * 「我的 › 功能 › 手机操控」（原型 Ji1ECkG3itQXY9u7LJR3w7）。
 * 开关 → 准备（无障碍、通知、开关点不动时的做法）→ 通路（眼、手各有哪几条路，现在通不通）→ 规则（应用名单、确认方式）→ 诊断。
 * 状态都在 `Phone` 里，不是 Compose 的状态：这一页每秒重读一遍（无障碍是在系统设置里开的，回来时才知道）。
 */
@Composable
internal fun PhonePage(onBack: () -> Unit, onTry: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick += 1 } }
    val on = remember(tick) { Phone.on() }
    val a11y = remember(tick) { PhoneA11y.live != null }
    val notify = remember(tick) { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled() }
    val mode = remember(tick) { Phone.mode }
    val own = remember(tick) { Phone.rules() }
    val diag = remember(tick) { Phone.diag(ctx) }
    val ready = on && a11y
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
        CardPageHead("手机操控", onBack = onBack)
        Row(Modifier.fillMaxWidth().background(CardBlock, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("手机操控", Page.ink, 16.sp, weight = FontWeight.SemiBold)
                Txt(if (!on) "未开启" else if (a11y) "已开启" else "还差一步", Page.muted, 13.sp, Modifier.padding(top = 2.dp))
            }
            CardSwitch(on, "手机操控") { v ->
                if (v) AppSheet.open { ConsentSheet { Phone.setOn(true); tick += 1 } } else { Phone.setOn(false); tick += 1 }
            }
        }

        PhoneLabel("准备")
        val dim by animateFloatAsState(if (on) 1f else .38f, tween(320, easing = Curves.standard), label = "prep")
        Column(Modifier.fillMaxWidth().alpha(dim).background(CardBlock, RoundedCornerShape(16.dp))) {
            PrepRow(a11yIc, "无障碍服务", if (a11y) "已开启" else "去开启", a11y, on) { go(ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            PrepRow(bellIc, "通知", if (notify) "已允许" else "去开启", notify, on) {
                go(ctx, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
            LinkRow(askIc, "开关点不动？", "", on) { AppSheet.open { StuckSheet { go(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))) } } }
        }

        PhoneLabel("通路")
        Column(Modifier.fillMaxWidth().background(CardBlock, RoundedCornerShape(16.dp)).padding(vertical = 6.dp)) {
            WayRow("眼", Phone.ways.filter { it.eye }, tick)
            WayRow("手", Phone.ways.filter { !it.eye }, tick)
        }

        PhoneLabel("规则")
        Column(Modifier.fillMaxWidth().background(CardBlock, RoundedCornerShape(16.dp))) {
            val off = (PhoneGate.DENY + own.keys).distinct().count { PhoneGate.rule(it, own) == PhoneGate.OFF }
            val every = (PhoneGate.EVERY_STEP + own.keys).distinct().count { PhoneGate.rule(it, own) == PhoneGate.EVERY }
            LinkRow(listIc, "应用名单", "$off 个不碰 · $every 个每步确认", true) { AppSheet.open { AppsSheet() } }
            LinkRow(KI.hand, "确认方式", modeName(mode), true) { AppSheet.open { ModeSheet { tick += 1 } } }
        }

        if (ready) Box(Modifier.fillMaxWidth().padding(top = 22.dp), contentAlignment = Alignment.Center) {
            LiquidPill("去对话里试试", KI.hand, onTry)
        }
        Spacer(Modifier.height(22.dp))
        DiagBox(diag)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PhoneLabel(text: String) = Txt(text, Page.muted, 11.sp, Modifier.padding(start = 8.dp, top = 16.dp, bottom = 8.dp), spacing = ls(2.75f, 11f))

/** 准备里的一行：右边一颗小胶囊，没好是「去开启」（暖色实心），好了是「已开启」。 */
@Composable
private fun PrepRow(icon: Ic, title: String, state: String, done: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SvgIcon(icon, Skin.soft, 20.dp, stroke = 1.6f)
        Spacer(Modifier.width(12.dp))
        Txt(title, Page.ink, 15.sp, Modifier.weight(1f), maxLines = 1)
        PressSurface(onClick, shape = RoundedCornerShape(50), fill = if (done) Color.Transparent else Skin.accent, pressedFill = if (done) CardBlockPress else Skin.accent, pressScale = .95f, enabled = enabled && !done, label = state) {
            Txt(state, if (done) Page.muted else Skin.onAccent, 13.sp, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), weight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun LinkRow(icon: Ic, title: String, sub: String, enabled: Boolean, onClick: () -> Unit) {
    PressSurface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), fill = Color.Transparent, pressScale = 1f, enabled = enabled, label = title) {
        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SvgIcon(icon, Skin.soft, 20.dp, stroke = 1.6f)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Txt(title, Page.ink, 15.sp, maxLines = 1)
                if (sub.isNotEmpty()) Txt(sub, Page.muted, 12.5.sp, Modifier.padding(top = 1.dp), maxLines = 1)
            }
            SvgIcon(chev, Page.muted.copy(alpha = .6f), 15.dp, stroke = 1.8f)
        }
    }
}

/** 眼或手的一排：每条路一粒，通着的带绿点。窄屏放不下就横着滑。 */
@Composable
private fun WayRow(name: String, ways: List<Phone.Way>, tick: Int) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt(name, Page.muted, 13.sp, Modifier.width(24.dp))
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            ways.forEach { w ->
                val live = remember(tick, w.key) { w.ready() }
                Row(Modifier.padding(end = 8.dp).background(CardBlockPress, RoundedCornerShape(50)).padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(if (live) Color(0xFF3FA35E) else Page.muted.copy(alpha = .4f), CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Txt(w.title, if (live) Page.ink else Page.muted, 12.5.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SheetTitle(text: String) = Txt(text, Page.ink, 20.sp, Modifier.padding(bottom = 12.dp), weight = FontWeight.SemiBold)

@Composable
private fun Bullet(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Box(Modifier.padding(top = 8.dp).size(6.dp).background(Skin.accent, CircleShape))
        Spacer(Modifier.width(12.dp))
        Txt(text, Skin.soft, 15.sp, Modifier.weight(1f), lineHeight = 22.sp)
    }
}

@Composable
private fun SheetButton(text: String, strong: Boolean, modifier: Modifier, onClick: () -> Unit) {
    PressSurface(onClick, modifier.height(50.dp), shape = RoundedCornerShape(50), fill = if (strong) Skin.accent else CardBlock, pressedFill = if (strong) Skin.accent else CardBlockPress, pressScale = .97f, label = text) {
        Txt(text, if (strong) Skin.onAccent else Page.ink, 15.5.sp, Modifier.align(Alignment.Center), weight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** 第一次打开开关：说清读什么、发给谁、哪些由人自己来。 */
@Composable
private fun ConsentSheet(onYes: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
        SheetTitle("开启手机操控")
        Bullet("读屏幕上的文字和按钮位置")
        Bullet("执行任务时发给你选的模型")
        Bullet("银行卡号、身份证号先打码")
        Bullet("密码、验证码、付款由你来")
        Row(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            SheetButton("先不用", false, Modifier.weight(1f)) { AppSheet.close() }
            Spacer(Modifier.width(10.dp))
            SheetButton("同意并开启", true, Modifier.weight(1f)) { onYes(); AppSheet.close() }
        }
    }
}

/** 侧载安装的包，无障碍开关会被「受限制的设置」挡住：按牌子说去哪儿放开。 */
@Composable
private fun StuckSheet(onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
        SheetTitle("允许受限制的设置")
        Bullet("三星：设置 › 应用程序 › Amor › 右上角 ⋮ › 允许受限制的设置")
        Bullet("小米：设置 › 应用设置 › 应用管理 › Amor › 右上角 ⋮ › 允许受限制的设置")
        Bullet("回到无障碍页再开一次")
        Row(Modifier.fillMaxWidth().padding(top = 16.dp)) {
            SheetButton("知道了", false, Modifier.weight(1f)) { AppSheet.close() }
            Spacer(Modifier.width(10.dp))
            SheetButton("打开应用信息", true, Modifier.weight(1f)) { onOpen(); AppSheet.close() }
        }
    }
}

/** 确认方式：三档，选中的打勾。 */
@Composable
private fun ModeSheet(onPick: () -> Unit) {
    var now by remember { mutableIntStateOf(0) }
    val cur = remember(now) { Phone.mode }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 18.dp)) {
        Box(Modifier.padding(start = 10.dp)) { SheetTitle("确认方式") }
        listOf(
            Triple(PhoneGate.ASK, "每次都询问", "进新应用、发送、删除前问你"),
            Triple(PhoneGate.TURN, "本轮问一次", "同意后这一轮不再问"),
            Triple(PhoneGate.NEVER, "无须询问", "直接操作；密码、验证码、付款仍交给你"),
        ).forEach { (key, title, sub) ->
            PressSurface({ Phone.mode = key; now += 1; onPick(); AppSheet.close() }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), fill = Color.Transparent, pressScale = 1f, label = title) {
                Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(title, Page.ink, 16.sp)
                        Txt(sub, Page.muted, 13.sp, Modifier.padding(top = 1.dp))
                    }
                    if (cur == key) SvgIcon(KI.check, Skin.accent, 20.dp, stroke = 2.2f)
                }
            }
        }
    }
}

/** 应用名单：手机上能打开的应用，一行一个，点右边在「照常 / 每步确认 / 不碰」之间换。改过的和默认不碰的排前面。 */
@Composable
private fun AppsSheet() {
    val ctx = LocalContext.current
    var now by remember { mutableIntStateOf(0) }
    val own = remember(now) { Phone.rules() }
    val apps = remember {
        val pm = ctx.packageManager
        runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }.distinctBy { it.second }.filter { it.second != ctx.packageName }
        }.getOrDefault(emptyList())
    }
    val first = remember { Phone.rules() }
    val sorted = remember(apps) { apps.sortedWith(compareBy<Pair<String, String>>({ PhoneGate.rule(it.second, first) == PhoneGate.NORMAL }, { it.first })) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 18.dp)) {
        Box(Modifier.padding(start = 10.dp)) { SheetTitle("应用名单") }
        sorted.forEach { (name, pkg) ->
            val r = PhoneGate.rule(pkg, own)
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(name, Page.ink, 15.sp, Modifier.weight(1f), maxLines = 1)
                PressSurface({
                    Phone.setRule(pkg, when (r) { PhoneGate.NORMAL -> PhoneGate.EVERY; PhoneGate.EVERY -> PhoneGate.OFF; else -> PhoneGate.NORMAL })
                    now += 1
                }, shape = RoundedCornerShape(50), fill = if (r == PhoneGate.NORMAL) Color.Transparent else CardBlock, pressScale = .95f, label = name + "：" + ruleName(r)) {
                    Txt(ruleName(r), if (r == PhoneGate.OFF) Skin.accent else if (r == PhoneGate.EVERY) Page.ink else Page.muted, 13.sp, Modifier.padding(horizontal = 14.dp, vertical = 9.dp), maxLines = 1)
                }
            }
        }
    }
}
