package com.fuguang.lueying

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * 助理设置 › 记忆 里的三层（原型 https://claude.ai/artifact/4ofDmBVPaWG9ShHeNm91Je 样式 1；不碰界面的逻辑在 Mem3.kt）。
 * 三张大卡，点哪张哪张展开，一次只开一张：
 *   她的记忆 —— 记忆本（Memory.kt）：分四小类，平时只露标题和时间，点一条展开正文，正文下面是改、删两枚图标。
 *   你的偏好、关于你的基本情况 —— MemK：一句一行，点一行从底下升起编辑层；基本情况前面先列用户画像的字段。
 * 卡片上不放类型、范围的小标签：分区自己说明。只有「只有她知道」的那几条带一个标记。
 *
 * 动效照原型的数（dongxiaosheji 的 token）：卡片展开收起 340ms standard，内容晚 80ms 淡进来；一条展开 300ms standard；
 * 「＋」和两枚图标按下 90–100ms；图标弹进来 420ms（铅笔晚 140ms、垃圾桶晚 200ms）；删除时盖子先翘 160ms，再整条收起 300ms。
 */

/** 这一页的状态：展开着哪一层（空 = 都收着）、她的记忆里正看哪一小类、展开着哪一条、刚添刚改的那条（亮一下）。 */
internal class M3State {
    var open by mutableStateOf(Mem3.HER)
    var sub by mutableStateOf(Mem3.TALK)
    var expanded by mutableStateOf("")
    var fresh by mutableStateOf("")
    fun toggle(layer: String) { open = if (open == layer) "" else layer }
}

private object M3 {
    const val HER_SAY = "她自己记下的：你们聊过的事、她答应过你的、她对你的了解。"
    const val PREF_SAY = "你喜欢她怎么跟你说话，还有你的喜好和习惯。"
    const val ABOUT_SAY = "住在哪、做什么、身边的人，每次聊天都带上。"
    const val PREF_TITLE = "你的偏好"
    const val ABOUT_TITLE = "关于你的基本情况"
    /** 图标弹进来、图标里那一笔歪一下：带一点过冲（原型 cubic-bezier(.3,1.45,.5,1) / (.3,1.6,.5,1)）。 */
    val pop = CubicBezierEasing(.3f, 1.45f, .5f, 1f)
    val tilt = CubicBezierEasing(.3f, 1.6f, .5f, 1f)
    fun say(layer: String) = if (layer == Mem3.ABOUT) ABOUT_SAY else PREF_SAY
    fun title(layer: String) = if (layer == Mem3.ABOUT) ABOUT_TITLE else PREF_TITLE
    /** 画像字段在这一页的短名字。 */
    fun fieldZh(k: String) = when (k) {
        "preferred_name" -> "称呼"; "gender" -> "性别"; "pronouns" -> "代词"; "preferred_language" -> "语言"
        "timezone" -> "时区"; "occupation" -> "职业"; "location" -> "住在"; else -> k.removePrefix("custom.")
    }
    fun day(t: Long): String = if (t <= 0) "" else SimpleDateFormat("M月d日", Locale.CHINA).format(Date(t))
    /** 她的记忆标题下面那行：12月1日 晚上；周月年那几份只写那一段日子。 */
    fun whenOf(m: Mem): String {
        val d = MemTree.date(m)
        if (m.span || m.at <= 0) return d
        return d + " " + Mem3.part(Calendar.getInstance().apply { timeInMillis = m.at }.get(Calendar.HOUR_OF_DAY))
    }
}

@Composable
internal fun Mem3Layers(p: Persona) {
    val st = remember(p.id) { M3State() }
    val her = Mem3.top(p.items)
    val mine = MemK.visible(p.id)
    val pref = mine.filter { Mem3.layer(it.type) == Mem3.PREF }.sortedByDescending { it.updated }
    val about = mine.filter { Mem3.layer(it.type) == Mem3.ABOUT }.sortedByDescending { it.updated }
    // 记忆只归她自己（MemK.alone：新建的助理，或者正用着别人写的一整套）：画像是大家共用的，这一页也不列
    val fields = if (MemK.alone(p.id)) emptyList() else MemK.profileFields()

    if (MemSets.diag.isNotEmpty()) DiagBox(MemSets.diag)
    M3SwapRow(p, st)
    M3Layer(p.name.ifBlank { "她" } + " 的记忆", M3.HER_SAY, her.size, st.open == Mem3.HER, { st.toggle(Mem3.HER) }, { m3HerEdit(p, st, null) }) {
        if (Reflect.diag.isNotEmpty()) DiagBox(Reflect.diag)
        Row(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp).horizontalScroll(m3Follow(st.sub)), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Mem3.SUBS.forEach { s -> M3Chip(Mem3.subZh(s), her.count { Mem3.sub(it) == s }.toString(), st.sub == s, K.well) { st.sub = s; st.expanded = "" } }
        }
        val list = Mem3.list(p.items, st.sub)
        M3List(list.isEmpty()) { list.forEachIndexed { i, m -> key(m.id) { M3HerRow(p, st, m, i > 0) } } }
    }
    M3Layer(M3.PREF_TITLE, M3.PREF_SAY, pref.size, st.open == Mem3.PREF, { st.toggle(Mem3.PREF) }, { m3KEdit(p, st, Mem3.PREF, null) }) {
        M3List(pref.isEmpty()) { pref.forEachIndexed { i, m -> key(m.id) { M3KRow(p, st, Mem3.PREF, m, i > 0) } } }
    }
    M3Layer(M3.ABOUT_TITLE, M3.ABOUT_SAY, fields.size + about.size, st.open == Mem3.ABOUT, { st.toggle(Mem3.ABOUT) }, { m3KEdit(p, st, Mem3.ABOUT, null) }) {
        M3List(fields.isEmpty() && about.isEmpty()) {
            fields.forEachIndexed { i, f -> key("f:" + f.key) { M3FieldRow(f, i > 0) } }
            about.forEachIndexed { i, m -> key(m.id) { M3KRow(p, st, Mem3.ABOUT, m, i > 0 || fields.isNotEmpty()) } }
        }
    }
}

/**
 * 她正用着别的助理写的一整套记忆（MemSets，原型 3cDu77pbDsHpHSB648z2fN）：三层上面多这一行。
 * 「换回原来的」把现用的和收着的对调，底下那条撤销再调回去；原来那套一直原样收着。
 */
@Composable
private fun M3SwapRow(p: Persona, st: M3State) {
    val on = MemSets.on(p.id)
    // 收起的那 340ms 里名字还得在：记着最后一次是谁写的
    var author by remember(p.id) { mutableStateOf(MemSets.by(p.id)) }
    if (on) author = MemSets.by(p.id)
    M3Fold(on, 340) {
        val who = Memory.get(author)
        Row(
            Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(K.card).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (who != null) { PersonaDot(who, 22.dp); Spacer(Modifier.width(10.dp)) }
            Txt(who?.name?.trim().orEmpty().ifEmpty { "别人" } + "写的一套", K.ink, 15.5.sp, Modifier.weight(1f), maxLines = 1)
            Pressable({
                if (MemSets.exchange(p)) {
                    st.expanded = ""
                    MkUndo.show("换回了原来那套") { MemSets.exchange(p) }
                }
            }, label = "换回原来的") { pr ->
                val s by animateFloatAsState(if (pr) 1.06f else 1f, tween(if (pr) 90 else 250, easing = K.decel), label = "m3swap")
                Txt(
                    "换回原来的", K.onAcc, 14.5.sp,
                    Modifier.graphicsLayer { scaleX = s; scaleY = s }.clip(RoundedCornerShape(50)).background(K.acc).padding(horizontal = 18.dp, vertical = 10.dp),
                    weight = FontWeight.Medium, maxLines = 1,
                )
            }
        }
    }
}

/* ---------- 一层 ---------- */

@Composable
private fun M3Layer(title: String, say: String, count: Int, open: Boolean, onToggle: () -> Unit, onAdd: () -> Unit, content: @Composable () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val tint by animateColorAsState(if (pressed) MK.on(.04f) else Color.Transparent, tween(if (pressed) 90 else 200, easing = K.std), label = "m3head")
    Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(K.card)) {
        Row(
            Modifier.fillMaxWidth().background(tint).clickable(src, null, onClickLabel = title, role = Role.Button) { onToggle() }
                .padding(start = 18.dp, end = 9.dp, top = 17.dp, bottom = 16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Txt(title, K.ink, 18.sp, weight = FontWeight.Medium, maxLines = 1)
                Txt(say, K.sub, 13.5.sp, Modifier.padding(top = 6.dp), lineHeight = 21.sp)
            }
            Txt(count.toString(), K.dim, 14.sp, Modifier.padding(start = 10.dp, top = 3.dp), maxLines = 1)
            M3Add(open, onAdd)
        }
        M3Fold(open, 340) { Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) { content() } }
    }
}

/**
 * 展开收起：从上往下长出来，里面的内容晚 80ms 淡进来。
 * 单独一个函数：在 Row、Box 里直接写 AnimatedVisibility，会和外层的 ColumnScope 撞（界面.md 的编译坑）。
 */
@Composable
private fun M3Fold(open: Boolean, ms: Int, content: @Composable () -> Unit) {
    AnimatedVisibility(
        open,
        enter = expandVertically(tween(ms, easing = K.std), Alignment.Top) + fadeIn(tween(300, 80)),
        exit = shrinkVertically(tween(ms, easing = K.std), Alignment.Top) + fadeOut(tween(200)),
    ) { Column { content() } }
}

/** 删掉的那一条：整条往上收、淡出去（进来不做动画，新添的靠亮一下提示）。 */
@Composable
private fun M3Leave(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(visible, enter = EnterTransition.None, exit = shrinkVertically(tween(300, easing = K.std), Alignment.Top) + fadeOut(tween(200))) { Column { content() } }
}

/** 展开的那层右上角的「＋」：34 的圆，点按区 44。收着的时候看不见也点不到。 */
@Composable
private fun M3Add(show: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val a by animateFloatAsState(if (show) 1f else 0f, tween(220, easing = K.std), label = "m3addA")
    val s by animateFloatAsState(if (!show) .6f else if (pressed) 1.12f else 1f, tween(if (pressed) 90 else 320, easing = K.decel), label = "m3addS")
    val bg by animateColorAsState(if (pressed) MK.on(.08f).compositeOver(K.pill) else K.pill, tween(if (pressed) 90 else 200, easing = K.std), label = "m3addB")
    Box(
        Modifier.padding(start = 5.dp).offset(y = (-9).dp).size(44.dp).clickable(src, null, enabled = show, onClickLabel = "添加", role = Role.Button) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(34.dp).graphicsLayer { alpha = a; scaleX = s; scaleY = s }.clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            SvgIcon(KI.plus, K.acc, 16.dp, stroke = 2.4f)
        }
    }
}

/** 四格在窄屏上（小米、合上的 Fold）放不下：选中哪格就横着滑到哪格，边上的不会被切一半；放得下时不动。 */
@Composable
private fun m3Follow(sub: String): ScrollState {
    val row = rememberScrollState()
    LaunchedEffect(sub) {
        // 还没排好版时 maxValue 是 Int.MAX_VALUE，等它量完
        val max = snapshotFlow { row.maxValue }.first { it != Int.MAX_VALUE }
        val i = Mem3.SUBS.indexOf(sub).coerceAtLeast(0)
        row.animateScrollTo(max * i / Mem3.SUBS.lastIndex, tween(320, easing = K.decel))
    }
    return row
}

/** 小类的胶囊：选中的换成亮一档的底和点缀色的字；[count] 是后面那个小数字（编辑层里不带）。[off] 是没选中时的底色。 */
@Composable
private fun M3Chip(label: String, count: String?, on: Boolean, off: Color, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) K.pill else off, tween(200, easing = K.std), label = "m3chipB")
    val fg by animateColorAsState(if (on) K.acc else K.sub, tween(200, easing = K.std), label = "m3chipF")
    val num by animateColorAsState(if (on) K.acc.copy(alpha = .6f) else K.dim, tween(200, easing = K.std), label = "m3chipN")
    Pressable(onClick, label = label) { pr ->
        Row(
            Modifier.graphicsLayer { alpha = if (pr) .7f else 1f }.clip(RoundedCornerShape(16.dp)).background(bg).padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(label, fg, 13.5.sp, maxLines = 1)
            if (count != null) Txt(count, num, 12.sp, Modifier.padding(start = 5.dp), maxLines = 1)
        }
    }
}

/** 一层里的那块列表：比卡片暗一档的底，条目之间一道细线。 */
@Composable
private fun M3List(empty: Boolean, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(K.well)) {
        if (empty) Txt("还没有", K.dim, 14.sp, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 22.dp), align = TextAlign.Center)
        else content()
    }
}

@Composable
private fun M3Line() { Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(1.dp).background(K.line)) }

/** 刚添、刚改、刚撤销回来的那条：底色亮一下，1.8 秒退掉。 */
@Composable
private fun m3Glow(st: M3State, id: String): Float {
    val g = remember { Animatable(0f) }
    val hit = st.fresh == id
    LaunchedEffect(hit) {
        if (hit) {
            g.snapTo(.22f)
            g.animateTo(0f, tween(1800, easing = K.std))
            if (st.fresh == id) st.fresh = ""
        }
    }
    return g.value
}

/* ---------- 她的记忆：一条 ---------- */

@Composable
private fun M3HerRow(p: Persona, st: M3State, m: Mem, line: Boolean) {
    val open = st.expanded == m.id
    // 删除：盖子先翘起来（lid），160ms 后整条收上去（bye），收完才真的从记忆本里拿掉、底下出撤销
    var lid by remember { mutableStateOf(false) }
    var bye by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val glow = m3Glow(st, m.id)
    M3Leave(!bye) {
        if (line) M3Line()
        Column(
            Modifier.fillMaxWidth().background(K.acc.copy(alpha = glow)).background(if (pressed) MK.on(.04f) else Color.Transparent)
                .clickable(src, null, onClickLabel = m.text, role = Role.Button) { st.expanded = if (open) "" else m.id }
                .padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Txt(m.text, K.ink, 15.5.sp, lineHeight = 23.sp)
            Row(Modifier.padding(top = 4.dp)) {
                Txt(M3.whenOf(m), K.dim, 12.sp, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                Txt(if (m.by == "you") "你让她记的" else "她记下的", K.dim, 12.sp, maxLines = 1)
            }
            M3Fold(open, 300) {
                val body = Mem3.body(m)
                if (body.isNotEmpty()) Txt(body, K.ink.copy(alpha = .82f), 14.5.sp, Modifier.padding(top = 10.dp), lineHeight = 25.sp)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                    M3IconBtn(true, open, false, 140, "改") { m3HerEdit(p, st, m) }
                    Spacer(Modifier.width(6.dp))
                    M3IconBtn(false, open, lid, 200, "删") {
                        if (!lid) {
                            lid = true
                            scope.launch { delay(160); bye = true; delay(320); m3DropHer(p, st, m.id) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 正文下面的两枚圆图标：40 的圆，点按区 44。[pen] 铅笔（点缀色、亮一档的底），否则垃圾桶（红、淡红底）。
 * 这一条展开时从下面小幅弹进来；按住时铅笔的笔尖往左上歪、垃圾桶的盖子翘起一角，[lift] 让盖子一直翘着（正在删）。
 */
@Composable
private fun M3IconBtn(pen: Boolean, show: Boolean, lift: Boolean, wait: Int, label: String, onClick: () -> Unit) {
    // 刚进画面时先停在「没出来」的样子，下一拍再变，这样才有弹进来的过程
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(show) { on = show }
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val a by animateFloatAsState(if (on) 1f else 0f, if (on) tween(250, wait) else tween(180), label = "m3ibA")
    val pop by animateFloatAsState(if (on) 1f else 0f, if (on) tween(420, wait, M3.pop) else tween(200, easing = K.std), label = "m3ibP")
    val press by animateFloatAsState(if (pressed) .9f else 1f, tween(if (pressed) 100 else 200, easing = K.std), label = "m3ibS")
    val part by animateFloatAsState(if (pressed || lift) 1f else 0f, tween(300, easing = M3.tilt), label = "m3ibT")
    val tint = if (pen) K.acc else K.danger
    val bg = if (pen) (if (pressed) MK.on(.08f).compositeOver(K.pill) else K.pill) else K.danger.copy(alpha = if (pressed || lift) .24f else .13f)
    Box(Modifier.size(44.dp).clickable(src, null, enabled = show, onClickLabel = label, role = Role.Button) { onClick() }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(40.dp).graphicsLayer {
                alpha = a
                val s = (.5f + .5f * pop) * press
                scaleX = s; scaleY = s
                translationY = (1f - pop) * 6.dp.toPx()
            }.clip(CircleShape).background(bg),
            contentAlignment = Alignment.Center,
        ) { M3Glyph(pen, tint, part) }
    }
}

/** 图标分两笔画：会动的那一笔（笔身 / 盖子）跟着 [t] 转，不动的（桶身）原样。24 格，线宽 1.9。 */
@Composable
private fun M3Glyph(pen: Boolean, color: Color, t: Float) {
    val moving = remember(pen) { PathParser().parsePathString(if (pen) "M4 20l1-4L16 5l3 3L8 19zM14 7l3 3" else "M4 7h16M10 7V5h4v2").toPath() }
    val still = remember(pen) { if (pen) null else PathParser().parsePathString("M6 7l1 13h10l1-13M10 11v5M14 11v5").toPath() }
    Canvas(Modifier.size(19.dp)) {
        val s = size.minDimension / 24f
        scale(s, pivot = Offset.Zero) {
            val st = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            if (still != null) drawPath(still, color, style = st)
            if (pen) rotate(-14f * t, pivot = Offset(5f, 19f)) { translate(-t, -t) { drawPath(moving, color, style = st) } }
            else translate(0f, -2.5f * t) { rotate(14f * t, pivot = Offset(20f, 7f)) { drawPath(moving, color, style = st) } }
        }
    }
}

private fun m3DropHer(p: Persona, st: M3State, id: String) {
    val i = p.items.indexOfFirst { it.id == id }
    if (i < 0) return
    val cur = p.items[i]
    Memory.remove(p, cur)
    if (st.expanded == id) st.expanded = ""
    MkUndo.show("删掉了这一条") { Memory.restore(p, cur, i); st.fresh = id }
}

/* ---------- 你的偏好、关于你的基本情况：一条 ---------- */

@Composable
private fun M3Tap(label: String, glow: Float, line: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Column {
        if (line) M3Line()
        Column(
            Modifier.fillMaxWidth().background(K.acc.copy(alpha = glow)).background(if (pressed) MK.on(.04f) else Color.Transparent)
                .clickable(src, null, onClickLabel = label, role = Role.Button) { onClick() }.padding(horizontal = 14.dp, vertical = 13.dp),
        ) { content() }
    }
}

@Composable
private fun M3KRow(p: Persona, st: M3State, layer: String, m: KMem, line: Boolean) {
    M3Tap(m.content, m3Glow(st, m.id), line, { m3KEdit(p, st, layer, m) }) {
        Txt(m.content, K.ink, 15.5.sp, lineHeight = 23.sp)
        Row(Modifier.padding(top = 4.dp)) {
            Txt(M3.day(m.updated), K.dim, 12.sp, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Txt(MK.sourceZh(m.source), K.dim, 12.sp, maxLines = 1)
            // 整本都只归她自己时不用每条都标
            if (!m.global && !MemK.alone(p.id)) {
                Spacer(Modifier.width(8.dp))
                Txt("只有${p.name.ifBlank { "她" }}知道", K.acc.copy(alpha = .75f), 12.sp, maxLines = 1)
            }
        }
    }
}

/** 用户画像的一个字段：前面小字是字段名。点开就是画像页那个编辑层（同一功能只做一套）。 */
@Composable
private fun M3FieldRow(f: KField, line: Boolean) {
    M3Tap(M3.fieldZh(f.key), 0f, line, { profileEdit(f.key) }) {
        Row {
            Txt(M3.fieldZh(f.key), K.sub, 13.5.sp, Modifier.width(60.dp).padding(top = 2.dp), maxLines = 1)
            Txt(f.value, K.ink, 15.5.sp, Modifier.weight(1f), lineHeight = 23.sp)
        }
        if (f.updated > 0) Row(Modifier.padding(top = 4.dp)) {
            Txt(M3.day(f.updated), K.dim, 12.sp, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Txt(MK.sourceZh(f.source), K.dim, 12.sp, maxLines = 1)
        }
    }
}

private fun m3DropK(st: M3State, id: String) {
    MemK.remove(id)?.let { (old, i) -> MkUndo.show("删掉了这一条") { MemK.putBack(old, i); st.fresh = old.id } }
}

/* ---------- 底下升起来的编辑层（添、改共用；开在全 App 共用的那层上，样子是记忆页那套 openK） ---------- */

private fun m3HerEdit(p: Persona, st: M3State, m: Mem?) {
    val n = ++mkSeq
    AppSheet.openK { key(n) { M3HerBody(p, st, m) } }
}

private fun m3KEdit(p: Persona, st: M3State, layer: String, m: KMem?) {
    val n = ++mkSeq
    AppSheet.openK { key(n) { M3KBody(p, st, layer, m) } }
}

@Composable
private fun M3SheetHead(title: String, say: String) {
    Txt(title, MK.on, 17.sp, weight = FontWeight.Medium, maxLines = 1)
    Txt(say, MK.on(.6f), 13.sp, Modifier.padding(top = 4.dp, bottom = 12.dp), lineHeight = 19.sp)
}

/** 输入框：比弹层亮一档的块，圆角 16，字 15.5。一行的是标题，多行的是正文。 */
@Composable
private fun M3Field(v: TextFieldValue, on: (TextFieldValue) -> Unit, hint: String, lines: Int, focus: FocusRequester) {
    BasicTextField(
        value = v, onValueChange = on,
        modifier = Modifier.fillMaxWidth().focusRequester(focus).clip(RoundedCornerShape(16.dp)).background(K.card).padding(horizontal = 14.dp, vertical = 13.dp),
        textStyle = TextStyle(color = K.ink, fontSize = 15.5.sp, lineHeight = 25.sp, fontFamily = Sans),
        cursorBrush = SolidColor(K.acc),
        singleLine = lines == 1,
        minLines = lines,
        maxLines = if (lines == 1) 1 else 12,
        decorationBox = { inner -> Box { if (v.text.isEmpty()) Txt(hint, K.dim, 15.5.sp, lineHeight = 25.sp); inner() } },
    )
}

/** 最下面一行：左边红字「删除」（只有改的时候有），右边实心的「保存」，按下放大 1.06。 */
@Composable
private fun M3Buttons(del: Boolean, ok: Boolean, onDel: () -> Unit, onOk: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (del) Pressable(onDel, label = "删除") { pr ->
            Txt("删除", K.danger.copy(alpha = if (pr) .6f else 1f), 15.sp, Modifier.padding(horizontal = 4.dp, vertical = 10.dp), maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        Pressable(onOk, enabled = ok, label = "保存") { pr ->
            val s by animateFloatAsState(if (pr) 1.06f else 1f, tween(if (pr) 90 else 250, easing = K.decel), label = "m3ok")
            Txt(
                "保存", K.onAcc, 15.5.sp,
                Modifier.graphicsLayer { scaleX = s; scaleY = s }.clip(RoundedCornerShape(50)).background(K.acc).padding(horizontal = 26.dp, vertical = 11.dp),
                weight = FontWeight.Medium, maxLines = 1,
            )
        }
    }
}

/** 她的记忆：小类、标题、正文。周月年那几份不换小类。添的时候光标落在标题上。 */
@Composable
private fun M3HerBody(p: Persona, st: M3State, m: Mem?) {
    val t0 = m?.text.orEmpty()
    val b0 = m?.let { Mem3.body(it) }.orEmpty()
    var title by remember { mutableStateOf(TextFieldValue(t0, TextRange(t0.length))) }
    var body by remember { mutableStateOf(TextFieldValue(b0, TextRange(b0.length))) }
    var kind by remember { mutableStateOf(m?.let { Mem3.sub(it) } ?: st.sub) }
    val f1 = remember { FocusRequester() }
    val f2 = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (m == null) { delay(120); runCatching { f1.requestFocus() } } }
    val span = m?.span == true
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
        M3SheetHead(if (m == null) "添到「${p.name.ifBlank { "她" }} 的记忆」" else "改这一条", M3.HER_SAY)
        if (!span) Row(Modifier.padding(bottom = 10.dp).horizontalScroll(m3Follow(kind)), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Mem3.SUBS.forEach { s -> M3Chip(Mem3.subZh(s), null, kind == s, K.card) { kind = s } }
        }
        M3Field(title, { title = it }, "一句话说清这条是关于什么的", 1, f1)
        Spacer(Modifier.height(8.dp))
        M3Field(body, { body = it }, "正文，用她的口吻", 4, f2)
        M3Buttons(m != null, title.text.isNotBlank(), { AppSheet.close(); if (m != null) m3DropHer(p, st, m.id) }) {
            val id = if (m == null) Memory.write(p, kind, title.text, body.text)?.id else if (Memory.rewrite(p, m.id, title.text, body.text, kind)) m.id else null
            AppSheet.close()
            if (id != null) {
                st.open = Mem3.HER
                if (!span) st.sub = kind
                st.fresh = id
            }
        }
    }
}

/** 你的偏好、关于你的基本情况：一句话，加一个「只有她知道」。默认所有助理共用（照助理的「记忆写入范围」）。 */
@Composable
private fun M3KBody(p: Persona, st: M3State, layer: String, m: KMem?) {
    val t0 = m?.content.orEmpty()
    var v by remember { mutableStateOf(TextFieldValue(t0, TextRange(t0.length))) }
    var only by remember { mutableStateOf(if (m != null) !m.global else AssistantExt.of(p).writeScope.let { it == "alwaysAssistant" || it == "toolDefaultAssistant" }) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (m == null) { delay(120); runCatching { focus.requestFocus() } } }
    val name = p.name.ifBlank { "她" }
    val alone = MemK.alone(p.id)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
        M3SheetHead(if (m == null) "添到「${M3.title(layer)}」" else "改这一条", M3.say(layer))
        M3Field(v, { v = it }, "写一句完整的话", 4, focus)
        // 本来就只归她自己的，不用再问
        if (!alone) Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("只有${name}知道", MK.on(.9f), 15.sp, Modifier.weight(1f), maxLines = 1)
            MkSwitch(only, "只有${name}知道") { only = it }
        }
        M3Buttons(m != null, v.text.isNotBlank(), { AppSheet.close(); if (m != null) m3DropK(st, m.id) }) {
            val t = v.text.trim()
            val scope = if (only || alone) "assistant" else "global"
            val id = if (m == null) MemK.create(scope, p.id, Mem3.typeFor(layer), t, "manual").id
            else {
                if (t != m.content) MemK.updateContent(m.id, t)
                if (scope != m.scope) MemK.updateScope(m.id, scope, p.id)
                m.id
            }
            AppSheet.close()
            st.open = layer
            st.fresh = id
        }
    }
}
