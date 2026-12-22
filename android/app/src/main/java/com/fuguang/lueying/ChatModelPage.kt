package com.fuguang.lueying

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 助理设置 › 基础设置 › 聊天模型（原型 https://claude.ai/artifact/6HSKhj5ydSJsSqNdEKijHN）。
 * 原来从底下弹一层、先选型号再点标题换家；用户要一整页。每家一张卡，点开就是它的型号，正在用的那家进来就开着。
 * 选了不自动退出，返回后设置里的值已经变了。列哪些型号、怎么搜和聊天里那层（ModelPicker.kt）用同一套 ModelSort。
 * 展开 320ms decel，收起 240ms accel；勾 240ms。
 */

private const val OFF = "\u0000off"

@Composable
internal fun ColumnScope.ChatModelScreen(store: AssistantStore, p: Persona, compact: Boolean, nav: MineNav) {
    val x = AssistantExt.of(p)
    val sel = x.chatModel
    var find by remember(p.id) { mutableStateOf("") }
    val open = remember(p.id) { mutableStateMapOf((sel?.substringBefore('|') ?: store.activeProvider) to true) }
    val q = find.trim().lowercase()
    val pick = { v: String? ->
        x.chatModel = v
        AssistantExt.save()
        if (v != null && Memory.active.id == p.id) store.use(v.substringBefore('|'), v.substringAfter('|'))
    }
    val setup = { id: String -> nav.providerFrom = "chatmodel"; nav.screen = "provider/$id" }

    Title("聊天模型", compact, onBack = { nav.back() })
    Column(Modifier.weight(1f).fillMaxWidth().edgeFade(10.dp, 24.dp).verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 32.dp)) {
        CmFind(find) { find = it }
        if (q.isEmpty()) KCard {
            KRow("使用全局默认", value = "${store.config(store.activeProvider).name} · ${store.activeModel}", onClick = { pick(null) }) { CmTick(sel == null) }
        }
        var any = false
        store.ready().forEach { pr ->
            val c = store.config(pr.id)
            val cur = sel?.takeIf { it.startsWith(pr.id + "|") }?.substringAfter('|')
            val hit = q.isNotEmpty() && (c.name.lowercase().contains(q) || pr.id.contains(q) || pr.note.lowercase().contains(q))
            val ms = if (q.isEmpty()) ModelSort.home(c.models, cur) else c.models.filter { hit || q in it.lowercase() }
            if (q.isNotEmpty() && ms.isEmpty() && !hit) return@forEach
            any = true
            key(pr.id) {
                val on = if (q.isEmpty()) open[pr.id] == true else true
                KCard {
                    CmHead(c.name, q, on, tail = if (on) "" else cur.orEmpty(), mono = true, logo = { ProviderLogo(pr.id, pr.letter, 34.dp) }) { if (q.isEmpty()) open[pr.id] = !on }
                    CmFold(on) {
                        ms.forEach { m -> key(m) { CmModel(m, q, Attach.vision(pr.id, m), QwenSearch.supports(pr.id, m), m == cur) { pick("${pr.id}|$m") } } }
                        if (ms.isEmpty()) CmModel("获取模型", "", false, false, false) { setup(pr.id) }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
        val todo = store.ordered().filter { !store.config(it.id).configured && it.id != Gpt.ID && (q.isEmpty() || store.config(it.id).name.lowercase().contains(q) || it.id.contains(q)) }
        if (todo.isNotEmpty()) key(OFF) {
            any = true
            val on = q.isNotEmpty() || open[OFF] == true
            KCard {
                CmHead("还没填 Key", "", on, tail = todo.size.toString(), mono = false, logo = null) { if (q.isEmpty()) open[OFF] = !on }
                CmFold(on) { todo.forEach { pr -> key(pr.id) { CmTodo(pr, store.config(pr.id).name) { setup(pr.id) } } }; Spacer(Modifier.height(6.dp)) }
            }
        }
        if (q.isEmpty()) KCard { KRow("添加供应商", KI.plus, onClick = { openAddProvider(store) { id -> setup(id) } }) }
        else if (!any) Txt("没有找到", K.sub, 14.sp, Modifier.fillMaxWidth().padding(vertical = 32.dp), align = TextAlign.Center)
    }
}

private val glass = Ic("M16 16l4 4", circles = listOf(floatArrayOf(11f, 11f, 6.5f)))
private val cross = Ic("M7 7l10 10M17 7L7 17")
private val check = Ic("M5 12.5l4.5 4.5L19 7.5")

@Composable
private fun CmFind(v: String, on: (String) -> Unit) {
    BasicTextField(
        v, on, singleLine = true, modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
        textStyle = TextStyle(color = K.ink, fontSize = 15.5.sp, fontFamily = Sans), cursorBrush = SolidColor(K.acc),
        decorationBox = { inner ->
            Row(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(20.dp)).background(K.card).padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SvgIcon(glass, K.sub, 18.dp, stroke = 1.8f)
                Box(Modifier.weight(1f).padding(start = 10.dp)) { if (v.isEmpty()) Txt("搜索", K.dim, 15.5.sp, maxLines = 1); inner() }
                val a by animateFloatAsState(if (v.isEmpty()) 0f else 1f, tween(180, easing = K.std), label = "cmClear")
                Box(
                    Modifier.size(44.dp).graphicsLayer { alpha = a; scaleX = .8f + .2f * a; scaleY = .8f + .2f * a }
                        .clickable(remember { MutableInteractionSource() }, null, enabled = v.isNotEmpty(), onClickLabel = "清除", role = Role.Button) { on("") },
                    contentAlignment = Alignment.Center,
                ) { SvgIcon(cross, K.sub, 18.dp, stroke = 1.8f) }
            }
        },
    )
}

/** 单独一个函数：在 Row、Box 里直接写 AnimatedVisibility 会和外层的 ColumnScope 撞。 */
@Composable
private fun CmFold(open: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(
        open,
        enter = expandVertically(tween(320, easing = K.decel), Alignment.Top) + fadeIn(tween(240, easing = K.std)),
        exit = shrinkVertically(tween(240, easing = K.accel), Alignment.Top) + fadeOut(tween(160)),
    ) { Column(Modifier.fillMaxWidth(), content = content) }
}

@Composable
private fun CmHead(name: String, q: String, open: Boolean, tail: String, mono: Boolean, logo: (@Composable () -> Unit)?, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(if (pressed) K.card2 else K.card, tween(if (pressed) 80 else 220), label = "cmHead")
    val turn by animateFloatAsState(if (open) -90f else 90f, tween(if (open) 320 else 240, easing = if (open) K.decel else K.std), label = "cmTurn")
    Row(
        Modifier.fillMaxWidth().background(bg).clickable(src, null, onClickLabel = if (open) "收起" else "展开", role = Role.Button) { onClick() }
            .heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        logo?.invoke()
        CmHit(name, q, K.ink, Sans, 15.5f, Modifier.weight(1f))
        if (tail.isNotEmpty()) Txt(tail, if (mono) K.acc else K.sub, 12.5.sp, Modifier.widthIn(max = 170.dp), family = if (mono) FontFamily.Monospace else Sans, maxLines = 1)
        SvgIcon(KI.chev, K.sub, 16.dp, stroke = 2.2f, modifier = Modifier.graphicsLayer { rotationZ = turn })
    }
}

@Composable
private fun CmModel(name: String, q: String, pic: Boolean, web: Boolean, on: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(if (pressed) K.card2 else K.card, tween(if (pressed) 80 else 220), label = "cmModel")
    Row(
        Modifier.fillMaxWidth().background(bg).clickable(src, null, onClickLabel = name, role = Role.RadioButton) { onClick() }
            .heightIn(min = 50.dp).padding(start = 64.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CmHit(name, q, if (on) K.ink else K.ink.copy(alpha = .8f), FontFamily.Monospace, 14.5f, Modifier.weight(1f))
        if (pic) CmTag("图")
        if (web) CmTag("搜")
        CmTick(on)
    }
}

@Composable
private fun CmTodo(p: Provider, name: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(if (pressed) K.card2 else K.card, tween(if (pressed) 80 else 220), label = "cmTodo")
    Row(
        Modifier.fillMaxWidth().background(bg).clickable(src, null, onClickLabel = "填 $name 的 Key", role = Role.Button) { onClick() }
            .heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProviderLogo(p.id, p.letter, 34.dp, dim = true)
        Txt(name, K.sub, 15.5.sp, Modifier.weight(1f), maxLines = 1)
        Txt("填 Key", K.onAcc, 12.5.sp, Modifier.clip(RoundedCornerShape(50)).background(K.acc).padding(horizontal = 12.dp, vertical = 5.dp), maxLines = 1)
    }
}

@Composable
private fun CmTag(t: String) = Txt(t, K.sub, 10.sp, Modifier.clip(RoundedCornerShape(6.dp)).background(K.ink.copy(alpha = .07f)).padding(horizontal = 6.dp, vertical = 2.dp))

/** 选中的勾：一直占着位置，字不会被挤动。 */
@Composable
private fun CmTick(on: Boolean) {
    val a by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 240 else 140, easing = if (on) K.decel else K.accel), label = "cmTick")
    SvgIcon(check, K.acc, 19.dp, stroke = 2.2f, modifier = Modifier.graphicsLayer { alpha = a; scaleX = .6f + .4f * a; scaleY = .6f + .4f * a })
}

/** 一行字，对上搜的那几个字标点缀色。 */
@Composable
private fun CmHit(text: String, q: String, ink: Color, family: FontFamily, size: Float, modifier: Modifier) {
    val i = if (q.isEmpty()) -1 else text.lowercase().indexOf(q)
    BasicText(
        buildAnnotatedString {
            if (i < 0 || i + q.length > text.length) append(text)
            else { append(text.substring(0, i)); withStyle(SpanStyle(color = K.acc)) { append(text.substring(i, i + q.length)) }; append(text.substring(i + q.length)) }
        },
        modifier, style = TextStyle(fontFamily = family, color = ink, fontSize = size.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}
