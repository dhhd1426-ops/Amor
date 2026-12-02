package com.fuguang.lueying

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 群聊的界面（原型 https://claude.ai/artifact/SVANmr4j3Vbmm11U2f9z1r）：
 * ⋮ 菜单里「拉进助理」→ 勾选单；对话里每条回复上面的头像 + 名字、「进来了 / 离开了」那一行；输入框里「回信给 A、B…」。
 * 数据在 Groups.kt，谁来回在 GroupTalk.kt。
 */
internal object GroupIcons {
    /** ⋮ 菜单里「拉进助理」：一个人 + 加号。 */
    val invite = Ic("M4 19c.8-3.2 3-5 5.5-5s4.7 1.8 5.5 5M18.5 7.5v6M15.5 10.5h6", circles = listOf(floatArrayOf(9.5f, 8.5f, 3.2f)))
    /** 侧栏里群聊那一行：两个人。 */
    val group = Ic("M3.5 19c.8-3.2 3-5 5.5-5s4.7 1.8 5.5 5M15.4 5.6a3.2 3.2 0 0 1 0 5.8M17.2 14.4c1.7 .7 2.8 2.3 3.3 4.6", circles = listOf(floatArrayOf(9f, 8.5f, 3.2f)))
}

/**
 * 「拉进助理」的勾选单：和聊天里选世界书是同一个弹层（ChatSheets.sheet）。勾上就在群里，去掉就请出去；
 * 这段对话自己的那位一直勾着、去不掉。勾的先记在这里，弹层收起时才算数——勾了又去掉，对话里不留进出记录。
 */
object GroupSheet {
    private var conv: String? = null
    private val picked = mutableStateListOf<String>()

    fun open(c: Conv) {
        conv = c.id
        picked.clear(); picked.addAll(Groups.guests[c.id].orEmpty())
        val host = c.who
        ChatSheets.sheet.open {
            KSheetTitle("拉进助理")
            Memory.all.forEach { p ->
                key(p.id) {
                    val mine = p.id == host
                    Pressable({ if (p.id in picked) picked.remove(p.id) else picked.add(p.id) }, Modifier.fillMaxWidth(), enabled = !mine, label = p.name) { pr ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (pr) K.card2 else Color.Transparent).padding(horizontal = 4.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PersonaDot(p, 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Txt(p.name.trim().ifEmpty { "未命名" }, K.ink, 15.sp, Modifier.weight(1f), maxLines = 1)
                            Box(Modifier.graphicsLayer { alpha = if (mine) .4f else 1f }) { KCheck(mine || p.id in picked) }
                        }
                    }
                }
            }
        }
    }

    /** 弹层收起了：把勾的定下来（Groups.set 记进出）。开的不是这张单子时什么也不做。 */
    fun commit() {
        val id = conv ?: return
        conv = null
        Groups.set(id, picked.toList())
    }
}

/** 聊天页挂着：勾选单收起 170ms 后（弹层正往下收）把进出定下来，对话里那行「进来了」跟着浮出来。 */
@Composable
internal fun GroupSheetHook() {
    val on = ChatSheets.sheet.shown
    LaunchedEffect(on) { if (!on) { delay(170); GroupSheet.commit() } }
}

/** 头像 + 名字那一行。她已经不在助理列表里了：灰底首字 + 进出记录上的名字。 */
@Composable
private fun SpeakerRow(id: String, convId: String?, top: Dp) {
    Row(Modifier.fillMaxWidth().padding(start = 2.dp, top = top, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        val p = Memory.get(id)
        val name = Groups.nameOf(id, convId)
        if (p != null) PersonaDot(p, 22.dp) else AvatarFace(id, name.take(1), SolidColor(veil(.16f)), 22.dp, ink = Page.muted)
        Spacer(Modifier.width(8.dp))
        Txt(name, Page.muted, 13.sp, maxLines = 1)
    }
}

/**
 * 群聊里每条回复上面那一行。单聊时不占地方；拉进第一个人以后，所有回复上一起长出来（320ms）。
 * [id] 这条是谁说的；[top] 上面留多少空。
 */
@Composable
internal fun SpeakerTag(show: Boolean, id: String, convId: String?, top: Dp) {
    AnimatedVisibility(
        show,
        enter = expandVertically(tween(320, easing = Curves.standard)) + fadeIn(tween(240, 60, Curves.standard)),
        exit = shrinkVertically(tween(280, easing = Curves.accel)) + fadeOut(tween(160, easing = Curves.accel)),
    ) { SpeakerRow(id, convId, top) }
}

/** 正在写的这一轮上面那一行：换人说话时浮出来（淡入 240ms、上移 320ms 减速）。 */
@Composable
internal fun LiveSpeakerTag(id: String, convId: String?, top: Dp) {
    val st = remember(id) { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(st, enter = fadeIn(tween(240, easing = Curves.decel)) + slideInVertically(tween(320, easing = Curves.decel)) { it / 3 }) {
        SpeakerRow(id, convId, top)
    }
}

/** 进出记录里落在 (after, upTo] 这段时间的几行：「陆嘉静进来了」。刚发生的浮出来，以前的直接在。 */
@Composable
internal fun GroupNotes(notes: List<Groups.Event>, after: Long, upTo: Long) {
    notes.forEachIndexed { i, e ->
        if (e.at > after && e.at <= upTo) key(i) {
            val st = remember { MutableTransitionState(System.currentTimeMillis() - e.at > 1200).apply { targetState = true } }
            AnimatedVisibility(st, enter = fadeIn(tween(240, easing = Curves.decel)) + slideInVertically(tween(320, easing = Curves.decel)) { it / 3 }) {
                Txt(e.name + if (e.joined) "进来了" else "离开了", Page.muted, 12.5.sp, Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), align = TextAlign.Center, maxLines = 1)
            }
        }
    }
}

/** 群聊里出错时的诊断框：ChatState.turnDiag 那几行，后面补上 App 版本和机型（规矩：每个新功能带诊断框）。 */
@Composable
internal fun GroupDiag(text: String) {
    val ctx = LocalContext.current
    val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?" }
    DiagBox(text + "\nApp：" + ver + "\n手机：" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + " · 安卓 " + android.os.Build.VERSION.RELEASE)
}

/** 输入框里那句「回信给 …」：群聊时写上每一位；换了人，旧的往上淡出、新的从下面进来。 */
@Composable
internal fun ReplyTo(title: String, size: TextUnit) {
    AnimatedContent(title, transitionSpec = {
        (fadeIn(tween(200, easing = Curves.standard)) + slideInVertically(tween(200, easing = Curves.standard)) { it / 4 }) togetherWith
            (fadeOut(tween(140, easing = Curves.accel)) + slideOutVertically(tween(140, easing = Curves.accel)) { -it / 4 })
    }, label = "replyTo") { Txt("回信给 $it…", Page.muted, size, maxLines = 1) }
}
