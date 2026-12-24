package com.fuguang.lueying

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val Warm: Color get() = Skin.accent
private val Ink2 = Color(0xFF2A211B)
private val playIc = Ic("M8 5.5v13l10.5-6.5Z")
private val back = Ic("M14.5 6l-6 6 6 6")
private val trash = Ic("M5 7h14M10 7V4.5h4V7M7 7l1 13h8l1-13")

internal fun mb(b: Long) = if (b <= 0) "" else if (b >= 1 shl 30) "%.2f GB".format(b / 1073741824.0) else "%.1f MB".format(b / 1048576.0)

/** 下载页：从右边滑进来；每个一行，进度数字（DlGauge）、速度、暂停继续；好了按类型播放、安装、打开，能分享、删除。 */
@Composable
fun DownloadsLayer() {
    val open = Downloads.open
    // 打开时才挂上返回：挂得最晚，排在内置浏览器等别的返回前面（以前浏览器先接走了返回手势）
    if (open) BackHandler { Downloads.open = false }
    // 关掉下载页时，正在放的也停掉
    LaunchedEffect(open) { if (!open) { DlPlay.close(); risen.clear() } else openedAt = System.currentTimeMillis() }
    // 开着下载页、刚关上：下好的都算看过（侧栏那颗杏色小点灭掉）
    LaunchedEffect(open, Downloads.list.count { it.state == 3 }) { if (open) DlSeen.mark() }
    val k by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 340 else 220, easing = if (open) Curves.decel else Curves.accel), label = "dls")
    if (k <= 0f) return
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().graphicsLayer { translationX = (1f - k) * size.width }.background(Color(0xFF121418)).pointerInput(Unit) { detectTapGestures { } }) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                PressSurface({ Downloads.open = false }, Modifier.size(44.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .88f, label = "返回") { SvgIcon(back, Page.INK, 20.dp, stroke = 1.8f) }
                Txt("下载", Page.INK, 17.sp, Modifier.weight(1f), family = Serif, align = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.width(44.dp))
            }
            // 两栏：左「正在下载」，右「已完成」（DownloadTabs.kt）
            Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.navigationBars)) {
                Column {
                    DlTabs { d, i, going -> DlRow(d, i, going) { u, act ->
                        when (act) {
                            "play" -> if (d.plays) DlPlay.toggle(ctx, d) else openFile(ctx, d)
                            "share" -> runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(Torrent.mime(d.realName).let { if (it == "application/octet-stream" && d.plays) "video/*" else it }).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), d.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                    } }
                }
            }
        }
        // 删完的提示：浮上来停 2.4 秒
        LaunchedEffect(Downloads.note) { if (Downloads.note != null) { delay(2400); Downloads.note = null } }
        val na by animateFloatAsState(if (Downloads.note != null) 1f else 0f, tween(240, easing = Curves.decel), label = "note")
        var lastNote by remember { mutableStateOf("") }
        Downloads.note?.let { lastNote = it }
        if (na > 0f) Txt(lastNote, Page.INK, 13.sp, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 28.dp)
            .graphicsLayer { alpha = na; translationY = (1f - na) * 10.dp.toPx() }.background(Color(0xFF3A404C), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 9.dp), maxLines = 1)
        DlFull(Downloads.list.firstOrNull { it.id == DlPlay.id })
    }
}

/** 这次打开下载页已经浮出过的行：滑出屏幕再滑回来不再淡入一遍（以前上下滑会像刷新了一下）。关掉下载页清空。 */
private val risen = HashSet<String>()
/** 打开下载页的时刻：只有这一刻就在屏幕上的行才浮出；之后滑进来的行直接显示（第一次快速往下滑时，新行等着延迟会空一下）。 */
private var openedAt = 0L

@Composable
private fun DlRow(d: Dl, i: Int, going: Boolean, onAct: (android.net.Uri, String) -> Unit) {
    val first = remember { risen.add(d.id) && System.currentTimeMillis() - openedAt < 400 }
    val rise = remember { Animatable(if (first) 0f else 1f) }
    LaunchedEffect(Unit) { if (first) { delay(40L * i.coerceAtMost(8)); rise.animateTo(1f, tween(360, easing = Curves.decel)) } }
    val ctx = LocalContext.current
    // 刚下完：勾画好以后这一行往右滑走，归到「已完成」（DlTabs 留它 1.5 秒）
    val bye = remember { Animatable(0f) }
    LaunchedEffect(going && d.state == 3) { if (going && d.state == 3) { delay(1240); bye.animateTo(1f, tween(260, easing = Curves.accel)) } else bye.snapTo(0f) }
    Column(
        Modifier.graphicsLayer { alpha = rise.value * (1f - bye.value); translationY = (1f - rise.value) * 8.dp.toPx(); translationX = bye.value * 24.dp.toPx() }.fillMaxWidth()
            .background(Color.White.copy(alpha = .04f), RoundedCornerShape(16.dp)).padding(10.dp),
    ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // 缩略图：视频声音点了展开成播放器，边下边看；正在看时盖一层「在看」。别的文件下好了点它就打开
        val watching = DlPlay.id == d.id
        PressSurface({ if (d.plays) DlPlay.toggle(ctx, d) else if (d.state == 3) openFile(ctx, d) }, Modifier.width(76.dp).aspectRatio(16f / 9f), shape = RoundedCornerShape(8.dp), fill = Color(0xFF3A2A20), pressScale = .95f, label = if (watching) "收起播放" else if (d.plays) "边下边看" else "打开") {
            SvgIcon(typeIcon(d.type), Warm.copy(alpha = .8f), 18.dp, stroke = 1.6f, modifier = Modifier.align(Alignment.Center))
            val wa by animateFloatAsState(if (watching) 1f else 0f, tween(200), label = "watch")
            if (wa > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = wa }.background(Color(0x8C121418)), contentAlignment = Alignment.Center) { Txt("在看", Warm, 10.5.sp, maxLines = 1) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Txt(d.name, Page.INK, 13.5.sp, maxLines = if (d.plays) 1 else 2, lineHeight = 19.sp)
            val line = when (d.state) {
                3 -> listOf(d.quality.ifBlank { FileName.ext(d.realName).uppercase() }, mb(d.total), if (!d.out.startsWith("content://")) "在 App 里" else if (!d.plays) "在「下载」文件夹" else if (Torrent.mime(d.realName).startsWith("audio")) "在音乐里" else "在相册里").filter { it.isNotBlank() }.joinToString(" · ")
                4 -> "没下成：" + d.error
                5 -> listOf(if (d.total > 0) mb(d.done).ifBlank { "0 MB" } + " / " + mb(d.total) else mb(d.done), "已暂停").filter { it.isNotBlank() }.joinToString(" · ")
                6 -> "等 Wi-Fi"
                2 -> d.note.ifBlank { "正在合成…" }
                0 -> "排队中"
                else -> listOf(d.quality, if (d.total > 0) mb(d.done).ifBlank { "0 MB" } + " / " + mb(d.total) else mb(d.done), if (d.speed > 0) DownloadService.speed(d.speed) else "", if (d.media.kind == "magnet") d.note else "").filter { it.isNotBlank() }.joinToString(" · ")
            }
            // 磁力：点状态字展开排查信息（连上几个人、Tracker 哪些能用），每秒刷新
            var diag by remember { mutableStateOf(false) }
            val magnet = d.media.kind == "magnet"
            Txt(line, if (d.state == 4) Color(0xFFD79A94) else Page.MUTED.copy(alpha = .7f), 11.5.sp,
                Modifier.padding(top = 3.dp).then(if (magnet) Modifier.pointerInput(Unit) { detectTapGestures { diag = !diag } } else Modifier), maxLines = 2)
            if (magnet && diag) {
                var text by remember { mutableStateOf("") }
                LaunchedEffect(Unit) { while (true) { text = withContext(kotlinx.coroutines.Dispatchers.IO) { Thunder.diag(d.id) ?: Torrent.diag(d.id) }; delay(1000) } }
                val ctx2 = LocalContext.current
                // 长按复制（连磁力链接一起），发过来好照着排查
                Txt(text + "\n长按复制", Page.MUTED.copy(alpha = .8f), 10.5.sp, Modifier.padding(top = 6.dp).background(Color.White.copy(alpha = .04f), RoundedCornerShape(8.dp))
                    .pointerInput(Unit) { detectTapGestures(onLongPress = {
                        (ctx2.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                            .setPrimaryClip(android.content.ClipData.newPlainText("磁力排查", d.title + "\n" + d.media.url + "\n" + text))
                        Downloads.note = "排查信息已复制"
                    }) }.padding(8.dp), lineHeight = 16.sp)
            }
            // 磁力一直没进度：回原网页下在线那份
            if (magnet && d.state in setOf(1, 4, 5) && d.done < (1 shl 20) && d.media.page.startsWith("http")) Row(Modifier.padding(top = 8.dp)) {
                SmallAct("回网页下在线版", false) { Downloads.open = false; DlPlay.close(); InBrowser.open(d.media.page) }
            }
            if (d.state == 3 && !going) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val u = Downloads.uri(d)
                SmallAct(if (d.plays) "播放" else if (d.type == "app") "安装" else "打开", true) { u?.let { onAct(it, "play") } }
                SmallAct("分享", false) { u?.let { onAct(it, "share") } }
                SmallAct("删除", false) { Downloads.delete(d) }
            }
        }
        // 还在「正在下载」这一栏：右边是带进度数字的胶囊；暂停、没下成时多一个删除
        if (going) {
            if (d.state in setOf(4, 5)) PressSurface({ Downloads.delete(d) }, Modifier.size(40.dp, 44.dp), shape = CircleShape, fill = Color.Transparent, pressScale = .88f, label = "删除") { SvgIcon(trash, Page.MUTED, 16.dp, stroke = 1.6f) }
            Spacer(Modifier.width(8.dp))
            DlGauge(d, playIc, "继续") { when (d.state) { 3 -> {}; 4, 5 -> Downloads.resume(d); else -> Downloads.pause(d) } }
        }
    }
    DlInline(d)
    }
}

@Composable
private fun SmallAct(text: String, main: Boolean, onClick: () -> Unit) {
    PressSurface(onClick, Modifier.height(30.dp), shape = RoundedCornerShape(10.dp), fill = if (main) Warm else Color.White.copy(alpha = .07f), pressScale = .94f, label = text) {
        Txt(text, if (main) Ink2 else Page.INK, 12.sp, Modifier.padding(horizontal = 12.dp), maxLines = 1)
    }
}

