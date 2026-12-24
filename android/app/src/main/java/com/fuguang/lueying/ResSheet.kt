package com.fuguang.lueying

import android.app.Activity
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val RWarm: Color get() = Skin.accent
private val downIc = Ic("M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19h14")
private val findIc = Ic("M20 20l-4.2-4.2", circles = listOf(floatArrayOf(11f, 11f, 6.5f)))
private val foldIc = Ic("M7 10l5 5 5-5")

/** 文件类型的图标：资源清单、下载页共用。 */
internal fun typeIcon(type: String): Ic = TYPES[type] ?: docIc
private val docIc = Ic("M7 3h7l4 4v14H7zM14 3v4h4M10 12h5M10 16h5")
private val TYPES = mapOf(
    "app" to Ic("M12 4v10M8 10.5l4 4 4-4M5 15v5h14v-5"),
    "zip" to Ic("M5 4h14v16H5zM12 4v3M12 9v2M12 13v3"),
    "mus" to Ic("M9 18V6l10-2v12M9 18a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0ZM19 16a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0Z"),
    "vid" to Ic("M8 5.5v13l10.5-6.5Z"),
    "pic" to Ic("M4 5h16v14H4zM4 16l4.5-4.5 4 4 2.5-2.5 5 5M15.5 9.5h.01"),
)

/** 打开下好的文件：安装包交给系统安装器（第一次会让他允许「安装未知应用」），别的挑个能打开的 App。 */
internal fun openFile(ctx: android.content.Context, d: Dl) {
    val u = Downloads.uri(d) ?: return
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(u, Torrent.mime(d.realName)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(i) }.onFailure { Downloads.note = "手机上没有能打开它的 App" }
}

/** 右下角的胶囊：找资源 → 缩成圆转圈 → 展开成「N 个资源」；没找到抖一下。往下滑网页时淡掉。 */
@Composable
internal fun ResPill(hidden: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val phase = ResFind.phase
    val a by animateFloatAsState(if (hidden) 0f else 1f, tween(220, easing = Curves.standard), label = "pillA")
    if (a <= 0f) return
    val dx = remember { Animatable(0f) }
    LaunchedEffect(phase) { if (phase == 3) dx.animateTo(0f, keyframes { durationMillis = 300; -4f at 75; 4f at 150; -2f at 225 }) }
    PressSurface(
        onClick, modifier.graphicsLayer { alpha = a; translationY = (1f - a) * 12.dp.toPx(); translationX = dx.value * density }.height(40.dp),
        shape = RoundedCornerShape(20.dp), fill = Color(0xF2262A32), pressedFill = Color(0xFF343943), ripple = Page.INK, pressScale = .95f, enabled = !hidden,
        label = when (phase) { 1 -> "正在找资源"; 2 -> "看资源"; else -> "找资源" },
    ) {
        AnimatedContent(
            phase,
            transitionSpec = {
                (fadeIn(tween(220, 80)) + slideInVertically(tween(220, 80, Curves.standard)) { it / 5 }) togetherWith
                    (fadeOut(tween(160)) + slideOutVertically(tween(160, easing = Curves.standard)) { -it / 5 }) using SizeTransform(clip = false) { _, _ -> tween(320, easing = Curves.standard) }
            },
            contentAlignment = Alignment.Center, label = "pill",
        ) { p ->
            if (p == 1) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { LoadRing(RWarm, 18.dp) }
            else Row(Modifier.height(40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (p != 3) { SvgIcon(if (p == 2) downIc else findIc, RWarm, 16.dp, stroke = 2f); Spacer(Modifier.width(6.dp)) }
                Txt(when (p) { 2 -> "${ResFind.items.size} 个资源"; 3 -> "没找到资源"; else -> "找资源" }, Page.INK, 13.sp, maxLines = 1)
            }
        }
    }
}

/**
 * 从下面升起的下载弹层。[one] 不为空：网页上点到的那一个文件；为空：这一页找到的全部资源。
 * 进 420ms decel、出 280ms accel；清单以外的地方可以往下拖着关。
 */
@Composable
internal fun ResSheet(open: Boolean, one: Sniffer.Media?, onClose: () -> Unit, onSaid: (String) -> Unit) {
    val k by animateFloatAsState(if (open) 1f else 0f, tween(if (open) 420 else 280, easing = if (open) Curves.decel else Curves.accel), label = "ressheet")
    var drag by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) { if (open) drag = 0f }
    // 收起的那一段还画着刚才那一个，不变成清单
    var keep by remember { mutableStateOf<Sniffer.Media?>(null) }
    if (open) keep = one
    if (k <= 0f) return
    val ctx = LocalContext.current
    val act = ctx.activity()
    var gallery by remember { mutableStateOf(true) }
    var wifi by remember { mutableStateOf(false) }
    val den = LocalDensity.current
    val far = with(den) { 80.dp.toPx() }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = k }.background(Color(0x80000000)).pointerInput(Unit) { detectTapGestures { onClose() } })
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth()
                .graphicsLayer { translationY = (1f - k) * size.height + drag }
                .background(Color(0xFF1F232A), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .pointerInput(Unit) { detectTapGestures { } }
                .draggable(rememberDraggableState { drag = (drag + it).coerceAtLeast(0f) }, Orientation.Vertical, onDragStopped = { v ->
                    if (drag > far || v > 1600f) onClose() else androidx.compose.animation.core.animate(drag, 0f, animationSpec = tween(220, easing = Curves.decel)) { x, _ -> drag = x }
                })
                .windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(40.dp, 4.dp).background(Color.White.copy(alpha = .25f), RoundedCornerShape(2.dp)))
            val m = keep
            if (m != null) {
                val type = FileName.kind(FileName.ext(m.name))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TypeBox(type, 46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Txt(m.name, Page.INK, 16.sp, maxLines = 3, lineHeight = 22.sp)
                        Txt(listOf(FileName.ext(m.name).uppercase(), mb(m.size)).filter { it.isNotBlank() }.joinToString(" · "), Page.MUTED, 12.5.sp, Modifier.padding(top = 2.dp), maxLines = 1)
                    }
                }
                Options(type == "vid" || type == "mus", gallery, wifi, { gallery = !gallery }) { wifi = !wifi }
                CardButton(0, BtnTone.Primary, "下载", {
                    Downloads.start(act, m.name, m, "", null, false, gallery, wifi)
                    onSaid("开始下载，切到别的页面也会接着下")
                }, Modifier.fillMaxWidth()) { _, ink -> BtnLabel("下载", ink) { SvgIcon(downIc, ink, 16.dp, stroke = 2f) } }
            } else {
                val items = ResFind.items
                if (items.isEmpty()) {
                    Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (ResFind.phase == 1) { LoadRing(RWarm, 15.dp); Spacer(Modifier.width(8.dp)) }
                        Txt(if (ResFind.phase == 1) "在找这一页的资源…" else "没找到资源。先让视频放起来，再找一次。", Page.MUTED, 13.sp)
                    }
                } else {
                    Txt("${items.size} 个资源", Page.INK, 16.sp, Modifier.padding(bottom = 4.dp), maxLines = 1)
                    val most = with(den) { LocalWindowInfo.current.containerSize.height.toDp() } * .52f
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = most).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                            drawContent()
                            val h = 24.dp.toPx()
                            drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - h, size.height), topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - h), size = androidx.compose.ui.geometry.Size(size.width, h), blendMode = BlendMode.DstIn)
                        },
                        contentPadding = PaddingValues(bottom = 20.dp),
                    ) {
                        itemsIndexed(items, key = { _, r -> r.media.kind + r.media.url }) { _, r -> ResRow(r, act, gallery, wifi) { onClose(); Downloads.open = true } }
                    }
                    Options(items.any { it.type == "vid" || it.type == "mus" }, gallery, wifi, { gallery = !gallery }) { wifi = !wifi }
                }
            }
        }
    }
}

@Composable
private fun TypeBox(type: String, size: Dp) = Box(Modifier.size(size).background(Color(0xFF3A2A20), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) { SvgIcon(typeIcon(type), RWarm, 20.dp, stroke = 1.8f) }

@Composable
private fun Options(media: Boolean, gallery: Boolean, wifi: Boolean, onGallery: () -> Unit, onWifi: () -> Unit) =
    Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (media) ChoiceChip("存到相册", gallery, onGallery)
        ChoiceChip("只在 Wi-Fi 下载", wifi, onWifi)
    }

/** 一个资源：右边圆钮点了就下；整页视频、分段视频先展开选清晰度。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResRow(r: ResFind.Res, act: Activity?, gallery: Boolean, wifi: Boolean, onSee: () -> Unit) {
    val key = r.media.kind + r.media.url
    // 在下载页删掉了的不算，又能重新下
    val d = ResFind.got[key]?.takeIf { x -> Downloads.list.any { it === x } }
    var fold by remember { mutableStateOf(false) }
    var qs by remember { mutableStateOf<List<Triple<String, String?, Long>>?>(null) }
    LaunchedEffect(fold) {
        if (fold && qs == null) qs = (r.yt?.fmts?.map { Triple(it.label, it.height.toString() as String?, it.size) }?.ifEmpty { listOf(Triple("最清楚", "0", 0L)) }
            ?: Downloads.qualities(r.media).map { Triple(it.first, it.second, 0L) }) + (if (r.media.kind == "hls") emptyList() else listOf(Triple("只要声音", null, r.yt?.audioSize ?: 0L)))
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TypeBox(r.type, 46.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Txt(r.name, Page.INK, 14.sp, maxLines = 2, lineHeight = 20.sp)
                val sz = if (r.pick) r.yt?.fmts?.firstOrNull()?.size ?: 0L else ResFind.sizes[r.media.url] ?: 0L
                Txt(listOf(FileName.ext(r.name).uppercase(), mb(sz)).filter { it.isNotBlank() }.joinToString(" · "), Page.MUTED, 12.5.sp, maxLines = 1)
            }
            Spacer(Modifier.width(10.dp))
            DlGauge(d, if (r.pick) foldIc else downIc, if (r.pick) "选清晰度" else "下载") {
                when {
                    d == null && r.pick -> fold = !fold
                    d == null -> ResFind.got[key] = Downloads.start(act, r.name, r.media, "", null, false, gallery, wifi)
                    d.state == 3 -> onSee()
                    d.state == 4 || d.state == 5 -> Downloads.resume(d)
                    else -> Downloads.pause(d)
                }
            }
        }
        AnimatedVisibility(
            fold && d == null,
            enter = expandVertically(tween(280, easing = Curves.standard)) + fadeIn(tween(200)), exit = shrinkVertically(tween(200, easing = Curves.accel)) + fadeOut(tween(140)),
        ) {
            val list = qs
            if (list == null) Row(Modifier.padding(start = 58.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) { LoadRing(RWarm, 14.dp) }
            else FlowRow(Modifier.padding(start = 58.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                list.forEach { (label, v, sz) ->
                    PressSurface({
                        val only = label == "只要声音"
                        ResFind.got[key] = Downloads.start(act, r.name.substringBeforeLast('.'), r.media, label, if (only) null else v, only, gallery, wifi)
                        fold = false
                    }, Modifier.height(36.dp), shape = RoundedCornerShape(18.dp), fill = Color.White.copy(alpha = .06f), pressedFill = Color.White.copy(alpha = .12f), ripple = Page.INK, label = label) {
                        Txt(listOf(label, mb(sz)).filter { it.isNotBlank() }.joinToString(" · "), Page.MUTED, 12.sp, Modifier.padding(horizontal = 12.dp), maxLines = 1)
                    }
                }
            }
        }
    }
}
