package com.fuguang.lueying

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 记忆设置页「全部记忆」下面的两页（原型 Dj2paLCCjqGTkMqP4qXCPT）：
 * 用户画像（照 Kelivo user_profile_page.dart）、旧版记忆只读页和迁移弹层（照 legacy_memory_page.dart）。
 * 小组件用 MemKUi.kt 里现成的那套。
 */
private object MKX {
    val search = Ic("m21 21-4.3-4.3", listOf(floatArrayOf(11f, 11f, 8f)))
    val copy = Ic("M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2zM4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2")
    val upload = Ic("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12")
    val download = Ic("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3")
    val imp = Ic("M12 3v12M8 11l4 4 4-4M8 5H4a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-4")
}

/* ---------- 用户画像 ---------- */

private val PROFILE_LABELS = mapOf(
    "preferred_name" to "希望怎么称呼我", "gender" to "性别", "pronouns" to "代词", "preferred_language" to "偏好语言",
    "timezone" to "时区", "occupation" to "职业", "location" to "所在地",
)
private fun profileLabel(k: String) = PROFILE_LABELS[k] ?: k

/** 七个固定字段一张卡，自定义字段一张卡；点一行从底下升起编辑层。称呼这一行和名片上你的名字是同一个值。 */
@Composable
internal fun ColumnScope.MemProfileScreen(compact: Boolean, nav: MineNav) {
    Title("用户画像", compact, onBack = { nav.back() })
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
            val all = MemK.profileFields()
            val by = all.associateBy { it.key }
            MkCard(pad = 0) {
                MemK.KNOWN_KEYS.forEachIndexed { i, k ->
                    if (i > 0) MkDivider(14.dp, 12.dp, 1.dp)
                    ProfileRow(profileLabel(k), by[k]?.value.orEmpty()) { profileEdit(k) }
                }
            }
            Spacer(Modifier.height(10.dp))
            MkLabel("自定义字段")
            MkCard(pad = 0) {
                all.filter { it.key.startsWith("custom.") }.forEach { f ->
                    key(f.key) {
                        ProfileRow(f.key, f.value) { profileEdit(f.key) }
                        MkDivider(14.dp, 12.dp, 1.dp)
                    }
                }
                Pressable({ profileEdit(null) }, Modifier.fillMaxWidth(), label = "添加自定义字段") { pr ->
                    Row(
                        Modifier.fillMaxWidth().background(if (pr) MK.on(.07f) else Color.Transparent).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SvgIcon(KI.plus, K.acc, 18.dp, stroke = 2f)
                        Spacer(Modifier.width(8.dp))
                        Txt("添加自定义字段", K.acc, 15.sp, weight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
        MkUndoBar(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
    }
}

@Composable
private fun ProfileRow(title: String, value: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val bg by animateColorAsState(if (pressed) MK.on(.07f) else Color.Transparent, tween(if (pressed) 70 else 200, easing = MK.eoc), label = "pfrow")
    Row(
        Modifier.fillMaxWidth().background(bg).clickable(src, null, onClickLabel = title, role = Role.Button) { onClick() }
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, MK.on(.9f), 15.sp, weight = FontWeight.Medium, maxLines = 1)
            Txt(value.ifEmpty { "未设置" }, MK.on(if (value.isEmpty()) .4f else .85f), 13.5.sp, Modifier.padding(top = 4.dp), lineHeight = 18.sp)
        }
        Spacer(Modifier.width(6.dp))
        SvgIcon(KI.chev, MK.on(.35f), 18.dp, stroke = 2f)
    }
}

/** field 是空的 = 新建自定义字段。三层记忆页「关于你的基本情况」里点画像字段也开这个（Mem3Ui.kt）。 */
internal fun profileEdit(field: String?) {
    val n = ++mkSeq
    AppSheet.openK { key(n) { ProfileEditBody(field) } }
}

/** 清掉一个字段：照 Amor 的规矩不先问，底下给 4 秒撤销。 */
private fun profileClear(name: String) {
    val old = MemK.profileFields().firstOrNull { it.key == name } ?: return
    MemK.profileRemove(name)
    MkUndo.show("清除了「${profileLabel(name)}」") { MemK.profilePut(old.key, old.value, old.source) }
}

/**
 * 编辑层（_UserProfileEditSheet）：新建时多一行键名，先填好 custom.，光标落在它后面；值 1 到 4 行。
 * 和原版不同的两处：键名填错时弹层留着、在下面标红（原版直接关掉，填的值就丢了）；存空值等于清除。
 */
@Composable
private fun ProfileEditBody(field: String?) {
    val isNew = field == null
    val cur = remember { if (field == null) "" else MemK.profileValue(field) }
    var k by remember { mutableStateOf(TextFieldValue("custom.", TextRange(7))) }
    var v by remember { mutableStateOf(TextFieldValue(cur, TextRange(cur.length))) }
    var bad by remember { mutableStateOf(false) }
    val focusK = remember { FocusRequester() }
    val focusV = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(120); runCatching { (if (isNew) focusK else focusV).requestFocus() } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        MkSheetTitle(if (field == null) "添加自定义字段" else profileLabel(field))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(K.card).padding(vertical = 4.dp)) {
            if (isNew) Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Txt("键名", MK.on(.85f), 13.sp, Modifier.padding(bottom = 6.dp), weight = FontWeight.Medium, maxLines = 1)
                MkField(k, { k = it; bad = false }, "键名（custom.name）", 1, false, focusK)
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Txt("值", MK.on(.85f), 13.sp, Modifier.padding(bottom = 6.dp), weight = FontWeight.Medium, maxLines = 1)
                MkField(v, { v = it }, "值", 1, false, focusV, grow = 4)
            }
        }
        MkFold(bad) {
            Txt("键名须为 custom. 后跟 1–32 位字母、数字、_ 或 -", MK.err, 12.sp, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), lineHeight = 16.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (field != null && cur.isNotEmpty()) MkDangerTile("清除", MKI.trash, Modifier.weight(1f)) { AppSheet.close(); profileClear(field) }
            MkTile("取消", MKI.x, false, true, Modifier.weight(1f)) { AppSheet.close() }
            MkTile("保存", KI.check, true, true, Modifier.weight(1f)) {
                val name = field ?: k.text.trim()
                val value = v.text.trim()
                when {
                    value.isEmpty() -> { AppSheet.close(); if (field != null) profileClear(field) }
                    !MemK.validKey(name) -> bad = true
                    else -> { AppSheet.close(); MemK.profilePut(name, value, "manual") }
                }
            }
        }
    }
}

/** 红色的那颗（清除）：和 MkTile 一个样子，颜色换成报错色。 */
@Composable
private fun MkDangerTile(label: String, icon: Ic, modifier: Modifier, onClick: () -> Unit) {
    Pressable(onClick, modifier, label = label) { pr ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MK.err.copy(alpha = if (pr) .27f else .2f))
                .border(1.dp, MK.err.copy(alpha = .55f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            SvgIcon(icon, MK.err, 18.dp, stroke = 2f)
            Spacer(Modifier.width(8.dp))
            Txt(label, MK.err, 14.sp, weight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/* ---------- 旧版记忆（只读）和迁移 ---------- */

private class LegacyRow(val id: String, val title: String, val body: String)

/** 每位助理记忆本里能迁的那些（周、月、年的小结不在里面），按助理分组；右上角开迁移。 */
@Composable
internal fun ColumnScope.MemLegacyScreen(compact: Boolean, nav: MineNav) {
    val ctx = LocalContext.current
    var note by remember { mutableStateOf("") }
    LaunchedEffect(note) { if (note.isNotEmpty()) { delay(2600); note = "" } }
    // 导出：存成一份文字（格式照 Kelivo 的旧版记忆导出）；导入：读回这样一份，按助理的名字放回她的记忆本，已经有的不重复放
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { u: Uri? ->
        if (u == null) return@rememberLauncherForActivityResult
        val all = Memory.all.map { p -> p.name to KMigrate.inputs(listOf(p)).map { it.content } }
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
        note = runCatching {
            (ctx.contentResolver.openOutputStream(u) ?: error("这个位置写不进去")).use { it.write(KMigrate.exportText(all, stamp).toByteArray()) }
            "已导出 ${all.sumOf { it.second.size }} 条"
        }.getOrElse { "导出失败：" + (it.message ?: it.javaClass.simpleName).take(40) }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u == null) return@rememberLauncherForActivityResult
        val raw = runCatching { ctx.contentResolver.openInputStream(u)?.bufferedReader()?.use { it.readText() } }.getOrNull()
        if (raw.isNullOrBlank()) { note = "文件是空的"; return@rememberLauncherForActivityResult }
        val r = legacyImport(raw)
        if (r.added.isNotEmpty()) {
            val skipped = r.same + r.strangers
            MkUndo.show("导入了 ${r.added.size} 条" + (if (skipped > 0) "，跳过 $skipped 条" else "")) {
                r.added.forEach { (p, m) -> p.items.remove(m) }
                Memory.save()
            }
        } else note = when {
            r.total == 0 -> "这份文件里没有认出旧版记忆"
            r.strangers == r.total -> "这些记忆的助理不在这台手机上"
            else -> "没有新的：${r.same} 条已经有了" + (if (r.strangers > 0) "，${r.strangers} 条的助理不在" else "")
        }
    }
    Title("旧版记忆", compact, onBack = { nav.back() }) {
        Row {
            MkIconBtn(MKX.upload, MK.on(.8f), "导出", 40) {
                if (KMigrate.inputs(Memory.all).isEmpty()) note = "没有旧版记忆"
                else exporter.launch("Amor-旧版记忆-" + java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date()) + ".txt")
            }
            MkIconBtn(MKX.download, MK.on(.8f), "导入", 40) { importer.launch(arrayOf("text/plain", "text/*", "*/*")) }
            MkIconBtn(MKX.imp, K.acc, "迁移到现在的记忆", 40) { migrateSheet() }
        }
    }
    var q by remember { mutableStateOf(TextFieldValue("")) }
    val find = q.text.trim()
    val groups = Memory.all.map { p ->
        p to p.items.filter { !it.span }.map { m ->
            val body = m.diary.ifBlank { m.detail }.trim()
            LegacyRow(m.id, m.text.trim(), if (body == m.text.trim()) "" else body)
        }.filter { (it.title.isNotEmpty() || it.body.isNotEmpty()) && (find.isEmpty() || it.title.contains(find, true) || it.body.contains(find, true)) }
    }.filter { it.second.isNotEmpty() }
    Box(Modifier.weight(1f).fillMaxWidth()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item(key = "top") {
            Column {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MK.sec.copy(alpha = .13f)).padding(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    SvgIcon(MKI.info, MK.sec, 18.dp, stroke = 2f)
                    Spacer(Modifier.width(8.dp))
                    Txt(
                        "这些记忆来自旧版本" + (if (MemK.legacy) "" else "：聊过的、答应的在「她的记忆」里接着用，其余几类不参与对话") + "；你可以将它们迁移到当前记忆系统。",
                        MK.on(.8f), 12.5.sp, Modifier.weight(1f), lineHeight = 17.sp,
                    )
                }
                Row(
                    Modifier.padding(vertical = 12.dp).fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(K.card).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SvgIcon(MKX.search, MK.on(.55f), 18.dp, stroke = 2f)
                    Spacer(Modifier.width(8.dp))
                    BasicTextField(
                        value = q, onValueChange = { q = it }, modifier = Modifier.weight(1f), singleLine = true,
                        textStyle = TextStyle(color = MK.on(.92f), fontSize = 15.sp, lineHeight = 20.sp, fontFamily = Sans),
                        cursorBrush = SolidColor(K.acc),
                        decorationBox = { inner -> Box { if (q.text.isEmpty()) Txt("搜索旧版记忆", MK.on(.42f), 15.sp, lineHeight = 20.sp); inner() } },
                    )
                }
            }
        }
        if (groups.isEmpty()) item(key = "empty") {
            Txt(if (find.isEmpty()) "没有旧版记忆" else "没有匹配的记忆", MK.on(.55f), 14.sp, Modifier.fillMaxWidth().padding(vertical = 24.dp), align = androidx.compose.ui.text.style.TextAlign.Center)
        }
        groups.forEach { (p, rows) ->
            item(key = "h:" + p.id) { Txt("助手：${p.name}", MK.on, 14.sp, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 6.dp), weight = FontWeight.Medium, maxLines = 1) }
            rows.forEach { r -> item(key = p.id + ":" + r.id) { LegacyCard(r) } }
        }
    }
    // 导出好了、没有可导入的：底下浮一句话，2.6 秒自己收；导入成功走撤销条
    LegacyNote(note, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
    MkUndoBar(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
    }
}

/** 底下浮的那句话。单独一个函数：在 Box 里直接写 AnimatedVisibility 会撞上 ColumnScope 的那个同名扩展，编不过。 */
@Composable
private fun LegacyNote(note: String, modifier: Modifier) {
    var last by remember { mutableStateOf(note) }
    if (note.isNotEmpty()) last = note
    AnimatedVisibility(note.isNotEmpty(), modifier, enter = fadeIn(tween(200)), exit = fadeOut(tween(160))) {
        Txt(last, K.ink, 14.sp, Modifier.clip(RoundedCornerShape(50)).background(K.pill).padding(horizontal = 18.dp, vertical = 11.dp), maxLines = 2)
    }
}

private class LegacyImported(val added: List<Pair<Persona, Mem>>, val same: Int, val strangers: Int, val total: Int)

/** 导入：按名字找到那位助理，把她还没有的放回记忆本最前面。名字对不上的助理、已经有的内容都跳过。 */
private fun legacyImport(raw: String): LegacyImported {
    val groups = KMigrate.parseExport(raw)
    val added = ArrayList<Pair<Persona, Mem>>()
    var same = 0; var strangers = 0; var seq = 0
    val now = System.currentTimeMillis()
    for ((name, items) in groups) {
        val p = Memory.all.firstOrNull { it.name.trim() == name }
        if (p == null) { strangers += items.size; continue }
        val have = KMigrate.inputs(listOf(p)).map { it.content }.toHashSet()
        for (c in items) {
            val (title, body) = KMigrate.splitContent(c)
            val content = KMigrate.contentOf(title, body)
            if (content.isBlank() || !have.add(content)) { same++; continue }
            added += p to Mem("$now-${seq++}-i", title, "", now, "", "", "know", "you", diary = body)
        }
    }
    added.groupBy({ it.first }, { it.second }).forEach { (p, ms) -> p.items.addAll(0, ms) }
    if (added.isNotEmpty()) Memory.save()
    return LegacyImported(added, same, strangers, groups.sumOf { it.second.size })
}

@Composable
private fun LegacyCard(r: LegacyRow) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1200); copied = false } }
    Row(
        Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(K.card).padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
            if (r.title.isNotEmpty()) Txt(r.title, MK.on, 14.sp, lineHeight = 20.sp)
            if (r.body.isNotEmpty()) Txt(r.body, MK.on(.6f), 13.sp, Modifier.padding(top = if (r.title.isEmpty()) 0.dp else 3.dp), lineHeight = 18.sp)
        }
        Spacer(Modifier.width(4.dp))
        MkIconBtn(if (copied) KI.check else MKX.copy, if (copied) K.acc else MK.on(.7f), "复制") {
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            runCatching { cm?.setPrimaryClip(android.content.ClipData.newPlainText("旧版记忆", KMigrate.contentOf(r.title, r.body))) }
            copied = true
        }
    }
}

private fun migrateSheet() {
    val n = ++mkSeq
    AppSheet.openK { key(n) { MigrateBody() } }
}

/** 迁移进度那一条：6dp 高，走到哪 200ms 跟到哪（AnimatedProgressBar）。 */
@Composable
private fun MkBar(fraction: Float) {
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(200, easing = MK.eoc), label = "mkbar")
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(MK.on(.08f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(RoundedCornerShape(50)).background(K.acc))
    }
}

@Composable
private fun MigLabel(text: String) {
    Txt(text, MK.on(.8f), 13.sp, Modifier.padding(top = 16.dp, bottom = 8.dp), weight = FontWeight.Medium, maxLines = 1)
}

/**
 * 迁移弹层（_LegacyMemoryMigrationPanel）：选去处、怎么处理、每批几条，然后开始。迁移在后台跑（MemK.migrate），
 * 弹层收下去也接着跑，再打开看得到进度和结果；没迁成的可以接着迁，迁过的不会重复。
 * Amor 这边默认「模型整理」「原助手」：旧记忆是「标题 + 一段正文」，原样搬过去每条都很长。
 */
@Composable
private fun MigrateBody() {
    val st = KMigrate.state
    var global by remember { mutableStateOf(false) }
    var keep by remember { mutableStateOf(false) }
    var batch by remember { mutableIntStateOf(12) }
    val total = remember(st.running) { KMigrate.inputs(Memory.all.toList()).size }
    val out = st.outcome
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(K.acc.copy(alpha = .16f)), contentAlignment = Alignment.Center) {
                SvgIcon(MKX.imp, K.acc, 20.dp, stroke = 2f)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Txt(if (out != null && !st.running && out.failed == 0) "迁移完成" else "迁移旧版记忆", MK.on, 18.sp, weight = FontWeight.Medium, maxLines = 1)
                Txt(
                    when {
                        st.running -> "正在整理并分类 ${st.processed} / ${st.total}"
                        out != null -> "已迁移 ${out.created} 条 · 跳过已有 ${out.skipped} 条" + (if (out.failed > 0) " · 没迁成 ${out.failed} 条" else "")
                        else -> "使用模型整理并分类 $total 条旧版记忆，原数据不会改变。"
                    },
                    MK.on(.62f), 13.sp, Modifier.padding(top = 3.dp), lineHeight = 17.sp,
                )
            }
        }
        when {
            st.running -> {
                Spacer(Modifier.height(20.dp))
                MkBar(if (st.total == 0) 0f else st.processed.toFloat() / st.total)
                Spacer(Modifier.height(8.dp))
            }
            out != null -> {
                if (out.failed > 0) {
                    Txt("没迁成的原因：" + KMigrate.label(out.error), MK.err, 13.sp, Modifier.padding(top = 14.dp, bottom = 10.dp), lineHeight = 18.sp)
                    DiagBox(
                        "旧版记忆迁移 · " + KMigrate.label(out.error) + "\n哪一步：记忆模型整理并分类\n完整报错：" + (out.error ?: "（没有）") +
                            "\n已迁 ${out.created} · 跳过 ${out.skipped} · 没迁成 ${out.failed}\nApp：第 ${MemK.build.substringAfterLast('.')} 版\n手机：${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · 安卓 ${android.os.Build.VERSION.RELEASE}",
                    )
                } else Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (out.failed > 0) MkTile("继续迁移", MKI.restore, false, true, Modifier.weight(1f)) { MemK.migrate(global, keep, batch) }
                    MkTile("完成", KI.check, true, true, Modifier.weight(1f)) { AppSheet.close(); KMigrate.state = KMigrate.State() }
                }
            }
            else -> {
                MigLabel("保存到")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MkChip("原助手", !global) { global = false }
                    MkChip("全局", global) { global = true }
                }
                MigLabel("内容处理")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MkChip("模型整理", !keep) { keep = false }
                    MkChip("保留原文", keep) { keep = true }
                }
                MigLabel("批大小")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KMigrate.BATCHES.forEach { n -> MkChip(n.toString(), batch == n) { batch = n } }
                }
                Spacer(Modifier.height(22.dp))
                MkTile("开始迁移", MKX.imp, true, total > 0, Modifier.fillMaxWidth()) { MemK.migrate(global, keep, batch) }
            }
        }
    }
}
