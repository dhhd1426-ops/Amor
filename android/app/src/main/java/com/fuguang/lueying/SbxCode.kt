package com.fuguang.lueying

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * Code 页左边那一页的三样内容（开关和平推在 SbxWeb.kt）：
 * 任务 = 她用过沙箱工具的那些对话，点一条回到那段对话；底下输入一句 = 新开一段对话把这句话发给她。
 * 文件 = 手机上直接看 /workspace（不经过 PRoot，没装系统也能看）。
 * 终端 = 敲一条命令在沙箱里跑（Sbx.exec，目录 /workspace，每条都是新的 bash），输出里的网址长成一颗链接，点了开在右边的浏览器里。
 */

private val CkIc = Ic("M5 12.5l4.5 4.5L19 7.5")
private val RunIc = Ic("M12 4a8 8 0 1 0 8 8")
private val DirIc = Ic("M4 7.5a2 2 0 0 1 2-2h3.5l2 2H18a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z")
private val DocIc = Ic("M7 3.5h7l4 4V19a1.5 1.5 0 0 1-1.5 1.5h-9.5A1.5 1.5 0 0 1 5.5 19V5A1.5 1.5 0 0 1 7 3.5zM14 3.5v4h4")
private val UpIc = Ic("M12 19V5M6 11l6-6 6 6")
private val LinkIc = Ic("M3.5 12h17M12 3.5c3 3 3 14 0 17M12 3.5c-3 3-3 14 0 17", circles = listOf(floatArrayOf(12f, 12f, 8.5f)))
private val Mono = FontFamily.Monospace

@Composable
internal fun SbxCodePane(compact: Boolean) {
    val view = if (Shell.sbxEnv) 9 else Shell.sbxView
    key(view) {
        // 换页：新内容从下面 8dp 浮上来（260ms 减速）
        val a = remember { Animatable(0f) }
        LaunchedEffect(Unit) { a.animateTo(1f, tween(260, easing = Curves.decel)) }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 8.dp.toPx() }) {
            when (view) {
                9 -> Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) { SandboxScreen(compact, null) }
                1 -> SbxFilesView()
                2 -> SbxTermView()
                else -> SbxTasksView()
            }
        }
    }
}

/** 输入条停的地方：平时在标签栏上方，键盘升起时贴着键盘。 */
@Composable
private fun inputBottom(): Dp {
    val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val rest = shellBottom() + 12.dp
    return if (ime + 8.dp > rest) ime + 8.dp else rest
}

@Composable
private fun SbxInput(hint: String, prompt: Boolean, busy: Boolean, modifier: Modifier, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val fm = LocalFocusManager.current
    fun fire() { val t = text.trim(); if (t.isEmpty() || busy) return; text = ""; fm.clearFocus(); onSend(t) }
    Row(
        modifier.padding(horizontal = 12.dp).fillMaxWidth().height(54.dp).background(ShellBlock, RoundedCornerShape(27.dp)).padding(start = 20.dp, end = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prompt) { Txt("›", Skin.accent, 15.sp, family = Mono, maxLines = 1); Spacer(Modifier.width(8.dp)) }
        BasicTextField(
            text, { text = it }, Modifier.weight(1f), singleLine = true,
            textStyle = TextStyle(fontFamily = if (prompt) Mono else Sans, color = Page.ink, fontSize = 15.sp), cursorBrush = SolidColor(Skin.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { fire() }),
            decorationBox = { inner -> Box { if (text.isEmpty()) Txt(hint, Page.muted, 15.sp, maxLines = 1); inner() } },
        )
        Spacer(Modifier.width(8.dp))
        PressSurface({ fire() }, Modifier.size(36.dp), shape = CircleShape, fill = Skin.accent, pressedFill = Skin.accent, pressScale = .92f, label = "发送") {
            SvgIcon(if (busy) RunIc else UpIc, Skin.onAccent, 18.dp, stroke = 2f, modifier = Modifier.align(Alignment.Center))
        }
    }
}

/* ---------- 任务 ---------- */

@Composable
private fun SbxTasksView() {
    val all = Chats.current?.history?.all ?: emptyList()
    val jobs = all.filter { c -> c.msgs.any { m -> m.steps.any { it.detail.startsWith("sbx:") } } }.sortedByDescending { it.updated }
    Box(Modifier.fillMaxSize()) {
        if (jobs.isEmpty()) Txt("她在沙箱里做过事的对话，会列在这儿", Page.muted, 14.sp, Modifier.align(Alignment.Center).padding(bottom = 160.dp))
        else Column(Modifier.fillMaxSize().shellFade().verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = shellBottom() + 90.dp)) {
            jobs.forEach { c ->
                val live = Chats.isRunning(c.id)
                Pressable({ Chats.open(c) }, Modifier.fillMaxWidth(), label = c.title) { p ->
                    Row(
                        Modifier.fillMaxWidth().background(if (p) ShellUp else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(14.dp)).padding(horizontal = 20.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SvgIcon(if (live) RunIc else CkIc, if (live) Skin.accent else Page.muted, 20.dp, stroke = 1.7f)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Txt(c.title.ifBlank { "新对话" }, Page.ink, 15.sp, maxLines = 1)
                            Txt(ago(c.updated) + if (live) " · 她在做" else "", Page.muted, 12.5.sp, Modifier.padding(top = 2.dp), maxLines = 1)
                        }
                    }
                }
            }
        }
        SbxInput("让她在沙箱里做点什么…", false, false, Modifier.align(Alignment.BottomCenter).padding(bottom = inputBottom())) { t ->
            // 新开一段对话把这句话发给她（她在忙的那段留在后台写完）；等对话页换到新的那段再发
            Chats.fresh()
            MainScope().launch { delay(160); ClipLink.ask?.invoke(t) }
        }
    }
}

/* ---------- 文件 ---------- */

private fun sizeText(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> "${n / 1024} KB"
    else -> "${n / 1024 / 1024} MB"
}

@Composable
private fun SbxFilesView() {
    val root = remember { Sbx.paths(null).workspace }
    var rel by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<File?>(null) }
    val dir = if (rel.isEmpty()) root else File(root, rel)
    val items = remember(rel) { (dir.listFiles()?.toList() ?: emptyList()).sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) }
    BackHandler(enabled = open != null || rel.isNotEmpty()) { if (open != null) { open = null } else { rel = rel.substringBeforeLast('/', "") } }
    Column(Modifier.fillMaxSize()) {
        // 路径：每一段都能点回去
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            val segs = rel.split('/').filter { it.isNotEmpty() }
            val parts = listOf("workspace") + segs + listOfNotNull(open?.name)
            parts.forEachIndexed { i, n ->
                if (i > 0) Txt("/", Page.muted.copy(alpha = .6f), 13.5.sp)
                val last = i == parts.lastIndex
                Pressable({ if (i <= segs.size) { open = null; rel = segs.take(i).joinToString("/") } }, label = n) { p ->
                    Txt(n, if (last) Page.ink else Page.muted.copy(alpha = if (p) .6f else 1f), 13.5.sp, Modifier.padding(6.dp), weight = if (last) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                }
            }
        }
        val f = open
        if (f != null) SbxFileText(f)
        else if (items.isEmpty()) Box(Modifier.fillMaxSize()) { Txt("这里还是空的", Page.muted, 14.sp, Modifier.align(Alignment.Center).padding(bottom = 160.dp)) }
        else Column(Modifier.fillMaxSize().shellFade().verticalScroll(rememberScrollState()).padding(bottom = shellBottom() + 24.dp)) {
            items.forEach { it0 ->
                val isDir = it0.isDirectory
                Pressable({ if (isDir) { rel = if (rel.isEmpty()) it0.name else rel + "/" + it0.name } else { open = it0 } }, Modifier.fillMaxWidth(), label = it0.name) { p ->
                    Row(
                        Modifier.fillMaxWidth().background(if (p) ShellUp else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(14.dp)).padding(horizontal = 20.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SvgIcon(if (isDir) DirIc else DocIc, Page.muted, 20.dp, stroke = 1.6f)
                        Spacer(Modifier.width(14.dp))
                        Txt(it0.name, Page.ink, 15.sp, Modifier.weight(1f), maxLines = 1)
                        if (!isDir) Txt(sizeText(it0.length()), Page.muted, 12.5.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** 看一个文件：文本带行号，最多读前 200 KB；不是文本的只说大小。 */
@Composable
private fun SbxFileText(f: File) {
    var text by remember(f) { mutableStateOf<String?>(null) }
    var note by remember(f) { mutableStateOf("") }
    LaunchedEffect(f) {
        val r = withContext(Dispatchers.IO) {
            runCatching {
                val cap = 200 * 1024
                val bytes = f.inputStream().use { s -> val b = ByteArray(cap); var n = 0; while (n < cap) { val k = s.read(b, n, cap - n); if (k < 0) break; n += k }; b.copyOf(n) }
                if (bytes.any { it == 0.toByte() }) null to "不是文本文件，${sizeText(f.length())}"
                else String(bytes, Charsets.UTF_8) to (if (f.length() > cap) "只显示了前 200 KB，全文 ${sizeText(f.length())}" else "")
            }.getOrElse { null to "打不开：${it.message ?: it.javaClass.simpleName}" }
        }
        text = r.first; note = r.second
    }
    val t = text
    Column(Modifier.fillMaxSize().shellFade().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = shellBottom() + 24.dp)) {
        if (note.isNotEmpty()) Txt(note, Page.muted, 12.5.sp, Modifier.padding(horizontal = 6.dp, vertical = 8.dp))
        if (t != null) Row(Modifier.fillMaxWidth().background(ShellBlock, RoundedCornerShape(20.dp)).padding(vertical = 14.dp)) {
            val lines = t.split('\n')
            Txt(lines.indices.joinToString("\n") { (it + 1).toString() }, Page.muted.copy(alpha = .6f), 12.5.sp, Modifier.width(46.dp).padding(end = 12.dp), lineHeight = 21.sp, family = Mono, align = androidx.compose.ui.text.style.TextAlign.End)
            Box(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(end = 14.dp)) { Txt(t, Page.ink.copy(alpha = .82f), 12.5.sp, lineHeight = 21.sp, family = Mono) }
        }
    }
}

/* ---------- 终端 ---------- */

/** 终端里的一行：u 你敲的、o 输出、e 出错或退出码、w 正在跑、l 一条能点的网址。 */
private class TermLine(val kind: String, val text: String)

/** 终端的记录留在内存里：换页、切标签再回来还在，退出 App 就清掉。 */
private object SbxTerm {
    val lines = mutableStateListOf<TermLine>()
    var busy by mutableStateOf(false)
    var tick by mutableIntStateOf(0)
    private val url = Regex("https?://[^\\s\"'<>)]+|\\blocalhost:\\d{2,5}[^\\s\"'<>)]*|\\b127\\.0\\.0\\.1:\\d{2,5}[^\\s\"'<>)]*")

    fun run(cmd: String) {
        if (busy) return
        lines.add(TermLine("u", cmd))
        if (!Sbx.ready) { lines.add(TermLine("e", "沙箱还没装好，命令跑不了。点右上角的叠层钮去装。")); tick++; return }
        busy = true
        val wait = TermLine("w", "")
        lines.add(wait); tick++
        MainScope().launch {
            val p = Sbx.paths(null)
            val env = linkedMapOf("NO_COLOR" to "1", "CI" to "true", "PAGER" to "cat", "TERM" to "dumb", "LANG" to "C.UTF-8", "HOME" to "/root", "TMPDIR" to "/tmp", "TMP" to "/tmp", "TEMP" to "/tmp")
            val x = runCatching { Sbx.exec(cmd, "/workspace", p.binds(), env, 900_000L) }
            lines.remove(wait)
            val r = x.getOrNull()
            if (r == null) lines.add(TermLine("e", "没跑起来：${x.exceptionOrNull()?.message ?: "未知原因"}"))
            else {
                val out = (r.stdout.trimEnd() + (if (r.stderr.isBlank()) "" else "\n" + r.stderr.trimEnd())).trim()
                if (out.isNotEmpty()) lines.add(TermLine("o", if (out.length > 24_000) out.take(12_000) + "\n…（中间略去）…\n" + out.takeLast(12_000) else out))
                if (r.timedOut) lines.add(TermLine("e", "超时，停掉了")) else if (r.exit != 0) lines.add(TermLine("e", "退出码 ${r.exit}"))
                url.findAll(cmd + "\n" + out).map { it.value.trimEnd('.', ',', ';') }.distinct().take(3).forEach { lines.add(TermLine("l", it)) }
            }
            busy = false; tick++
        }
    }
}

@Composable
private fun SbxTermView() {
    val scroll = rememberScrollState()
    LaunchedEffect(SbxTerm.tick, SbxTerm.lines.size) { delay(30); scroll.animateScrollTo(scroll.maxValue) }
    Box(Modifier.fillMaxSize()) {
        if (SbxTerm.lines.isEmpty()) Txt("在 /workspace 里敲命令，每条都是新的 bash", Page.muted, 14.sp, Modifier.align(Alignment.Center).padding(bottom = 160.dp))
        Column(Modifier.fillMaxSize().shellFade().verticalScroll(scroll).padding(horizontal = 20.dp).padding(top = 2.dp, bottom = inputBottom() + 70.dp)) {
            SbxTerm.lines.forEach { l ->
                when (l.kind) {
                    "u" -> Row(Modifier.padding(top = 10.dp)) { Txt("$ ", Skin.accent, 13.sp, lineHeight = 22.sp, family = Mono); Txt(l.text, Page.ink, 13.sp, lineHeight = 22.sp, family = Mono) }
                    "w" -> Txt("…", Page.muted, 13.sp, lineHeight = 22.sp, family = Mono)
                    "e" -> Txt(l.text, Skin.accent, 13.sp, lineHeight = 22.sp)
                    "l" -> PressSurface(
                        { Shell.web = true; InBrowser.openCard(if (l.text.startsWith("http")) l.text else "http://" + l.text) },
                        Modifier.padding(top = 4.dp, bottom = 6.dp).height(40.dp), fill = ShellBlock, pressedFill = ShellUp, label = l.text,
                    ) {
                        Row(Modifier.align(Alignment.Center).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            SvgIcon(LinkIc, Skin.accent, 18.dp, stroke = 1.6f); Spacer(Modifier.width(8.dp)); Txt(l.text, Page.ink, 14.sp, maxLines = 1)
                        }
                    }
                    else -> Txt(l.text, Page.muted, 13.sp, lineHeight = 22.sp, family = Mono)
                }
            }
        }
        SbxInput("敲命令…", true, SbxTerm.busy, Modifier.align(Alignment.BottomCenter).padding(bottom = inputBottom())) { SbxTerm.run(it) }
    }
}
