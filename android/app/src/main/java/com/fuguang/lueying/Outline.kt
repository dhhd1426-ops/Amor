package com.fuguang.lueying

import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.key
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 对话大纲（照 Claude App，第 586 版改成弹层，原型 G3U74Evz96VmXNgaokGpme）：右上角 ⋮ →「对话大纲」，从底下升起全 App 共用的弹层：
 * 左上 ×、标题居中、带细边的搜索框 + 每条消息（头像、谁、前两行、时间）。最宽 560dp，宽屏上居中，长消息不拉满整屏。
 * 搜到的词淡淡标出来；点一条，弹层收起，聊天滚到那条亮一下（借前情的 FoldUi.jump）。
 */
object OutlineCard {
    private var n = 0
    fun show(id: String, @Suppress("UNUSED_PARAMETER") at: Offset) {
        val k = ++n
        AppSheet.openBare(handle = false, maxW = 560.dp) { key(k) { OutlineBody(id) } }
    }
}

private val searchIc = Ic("M10.5 17a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13ZM15.5 15.5 20 20")
private val dayFmt = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)

@Composable
private fun ColumnScope.OutlineBody(id: String) {
    val c = Chats.current?.history?.get(id)
    var q by remember { mutableStateOf("") }
    val her = c?.who?.let { Memory.get(it) }
    val rows = remember(c?.msgs, q) {
        val k = q.trim()
        c?.msgs.orEmpty().withIndex().filter { (_, m) -> m.role == "user" || m.role == "assistant" }
            .filter { (_, m) -> k.isEmpty() || m.text.contains(k, ignoreCase = true) }
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(52.dp), contentAlignment = Alignment.Center) {
        Txt("对话大纲", K.ink, 17.sp, weight = FontWeight.SemiBold, maxLines = 1)
        Pressable({ AppSheet.close() }, Modifier.align(Alignment.CenterStart), label = "关闭") { p ->
            Box(Modifier.size(44.dp).background(if (p) K.line else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) {
                SvgIcon(Icons.close, K.ink, 20.dp, stroke = 1.6f)
            }
        }
    }
    // 搜索框照 Claude App 带一圈细边（「不描边」的例外）
    val box = RoundedCornerShape(14.dp)
    Row(
        Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 6.dp).fillMaxWidth().height(48.dp)
            .border(1.dp, K.ink.copy(alpha = .18f), box).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SvgIcon(searchIc, K.sub, 19.dp, stroke = 1.6f)
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            q, { q = it }, Modifier.weight(1f),
            textStyle = TextStyle(color = K.ink, fontSize = 16.sp, fontFamily = Sans),
            cursorBrush = SolidColor(Skin.accent),
            singleLine = true,
            decorationBox = { inner -> Box { if (q.isEmpty()) Txt("消息里的词", K.sub, 16.sp, maxLines = 1); inner() } },
        )
    }
    if (rows.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth()) {
        Txt(if (q.isBlank()) "这段对话还没有消息" else "没有找到", K.sub, 14.sp, Modifier.fillMaxWidth().padding(top = 40.dp), align = TextAlign.Center)
    }
    else LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 20.dp)) {
        // 群聊（Groups.kt）：每条是谁说的就画谁
        val multi = Groups.multi(c?.id)
        items(rows, key = { it.index }) { (i, m) -> Line(i, m, if (multi && m.role != "user") Memory.get(GroupTalk.speaker(m, c?.who.orEmpty())) else her, q.trim()) }
    }
}

@Composable
private fun Line(i: Int, m: ChatMsg, her: Persona?, k: String) {
    val me = m.role == "user"
    Pressable({
        AppSheet.close()
        FoldUi.jump = (i + 1)..(i + 1)
    }, Modifier.fillMaxWidth(), label = "跳到这条") { pressed ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (pressed) K.line else Color.Transparent).padding(horizontal = 8.dp, vertical = 12.dp),
        ) {
            if (me) AvatarFace(Avatars.ME, "你", Brush.linearGradient(listOf(veil(.16f), veil(.16f))), 30.dp, ink = K.ink)
            else if (her != null) PersonaDot(her, 30.dp)
            else Box(Modifier.size(30.dp).background(veil(.16f), RoundedCornerShape(15.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Txt(if (me) "你" else her?.name?.trim().orEmpty().ifEmpty { "她" }, K.ink, 14.sp, weight = FontWeight.SemiBold, maxLines = 1)
                BasicText(
                    preview(m, k),
                    style = TextStyle(color = K.ink.copy(alpha = .92f), fontSize = 15.sp, lineHeight = 23.sp, fontFamily = Sans),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Txt(dayFmt.format(Date(m.at)), K.sub, 12.sp, maxLines = 1)
            }
        }
    }
}

/** 前两行：去掉 Markdown 记号；有搜索词时从词前面一点开始，词标上主题色的淡底。 */
private fun preview(m: ChatMsg, k: String): AnnotatedString {
    var t = m.text.replace(Regex("[*#`>]"), "").replace(Regex("\\s+"), " ").trim()
    if (t.isEmpty()) {
        val n = m.files.size + m.imgs.size
        t = if (n > 0) "（$n 个附件）" else "…"
    }
    if (k.isEmpty()) return AnnotatedString(t.take(200))
    val p = t.indexOf(k, ignoreCase = true)
    if (p > 14) t = "…" + t.substring(p - 14)
    t = t.take(200)
    return buildAnnotatedString {
        append(t)
        var s = t.indexOf(k, ignoreCase = true)
        while (s >= 0) {
            addStyle(SpanStyle(background = Skin.accent.copy(alpha = .22f)), s, s + k.length)
            s = t.indexOf(k, s + k.length, ignoreCase = true)
        }
    }
}
