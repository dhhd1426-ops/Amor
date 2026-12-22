package com.fuguang.lueying

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Warm: Color get() = Skin.accent
private val FileIc = Ic("M7 3.5h7l4 4V20.5H7zM14 3.5v4h4")

/** 打开系统相机。清单里写了 CAMERA（双机互联扫码用），没授予时系统会拒绝拍照请求，所以先要到权限再开；不给就当没拍。 */
@Composable
internal fun rememberCamera(onDone: (Boolean) -> Unit): (android.net.Uri) -> Unit {
    val ctx = LocalContext.current
    var to by remember { mutableStateOf<android.net.Uri?>(null) }
    val shoot = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { onDone(it) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val u = to; to = null
        if (!ok || u == null || runCatching { shoot.launch(u) }.isFailure) onDone(false)
    }
    return { u ->
        if (ctx.checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) shoot.launch(u)
        else { to = u; ask.launch(android.Manifest.permission.CAMERA) }
    }
}

/** ＋ 工具面板的三格接到系统：0 照片（系统相册，不要权限）、1 拍照（系统相机，第一次要相机权限）、2 文件（系统选文件）。选好的存进来排进输入框。 */
@Composable
fun rememberAttachPick(chat: ChatState): (Int) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var shot by remember { mutableStateOf<java.io.File?>(null) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9)) { us ->
        scope.launch { us.forEach { u -> Attach.save(ctx, u, asImage = false)?.let { chat.atts.add(it); Novel.maybeOffer(it) } } }
    }
    val camera = rememberCamera { ok ->
        val f = shot; shot = null
        if (f != null) scope.launch { if (ok) Attach.fromCamera(f)?.let { chat.atts.add(it) } else runCatching { f.delete() } }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { us ->
        scope.launch { us.take(9).forEach { u -> Attach.save(ctx, u, asImage = false)?.let { chat.atts.add(it); Novel.maybeOffer(it) } } }
    }
    return { k ->
        runCatching {
            when (k) {
                0 -> photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                1 -> { val (f, u) = Attach.cameraTarget(ctx); shot = f; camera(u) }
                else -> files.launch(arrayOf("*/*"))
            }
        }
    }
}

/** 输入框里排着要发的照片、文件：一个个浮进来，× 去掉。她看不了图时下面一行说明。 */
@Composable
fun AttachTray(chat: ChatState, vision: Boolean, model: String) {
    androidx.compose.animation.AnimatedVisibility(
        chat.atts.isNotEmpty(),
        enter = androidx.compose.animation.expandVertically(tween(300, easing = Curves.decel)) + androidx.compose.animation.fadeIn(tween(240)),
        exit = androidx.compose.animation.shrinkVertically(tween(220, easing = Curves.accel)) + androidx.compose.animation.fadeOut(tween(160)),
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp, end = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chat.atts.toList().forEach { r -> key(r) { TrayItem(r, chat) { chat.atts.remove(r); PhotoView.marks.remove(r); Attach.drop(r) } } }
            }
            if (!vision && chat.atts.any(Attach::isImage)) Txt(
                "${model.ifBlank { "这个型号" }} 看不了图，换成 Claude、Gemini、GPT 或 Grok 她才看得见", Page.muted, 11.5.sp,
                Modifier.padding(start = 2.dp, top = 8.dp), maxLines = 2, lineHeight = 17.sp,
            )
        }
    }
}

@Composable
private fun TrayItem(ref: String, chat: ChatState, onRemove: () -> Unit) {
    // 刚圈好飞进来的那张不再自己浮进来：看图页飞到这里时由它接手
    val k = remember { Animatable(if (PhotoView.landing == ref) 1f else 0f) }
    LaunchedEffect(Unit) { k.animateTo(1f, tween(320, easing = Curves.decel)) }
    val marked = PhotoView.marks.containsKey(ref)
    val ctx = LocalContext.current
    Box(Modifier.graphicsLayer { alpha = k.value; val s = .6f + .4f * k.value; scaleX = s; scaleY = s; translationY = (1f - k.value) * 8.dp.toPx() }) {
        if (Attach.isImage(ref)) Pressable({ PhotoView.show(ref, chat, tray = true) }, label = "看照片") { _ ->
            Box {
                Thumb(ref, Modifier.size(84.dp).clip(RoundedCornerShape(14.dp)), spot = true)
                if (marked) Txt("圈过", Page.INK, 9.5.sp, Modifier.align(Alignment.BottomStart).padding(4.dp).background(Color.Black.copy(alpha = .5f), RoundedCornerShape(5.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
            }
        }
        else if (Attach.isVideo(ref)) VideoAttachment(ref, Modifier.widthIn(max = 240.dp)) {
            openVideoAttachment(ctx, ref)
        }
        else if (Attach.isPaste(ref)) Pressable({ PasteView.open(ref) }, label = "看粘贴的内容") { _ -> PasteCard(84.dp) }
        else FileChip(ref, Modifier.widthIn(max = 180.dp).height(84.dp))
        // × 收在卡片里（照 Claude App）：实心圆、反色叉
        Pressable(onRemove, Modifier.align(Alignment.TopEnd).padding(5.dp).size(24.dp), label = "去掉") { p ->
            Box(Modifier.size(22.dp).background(Page.ink.copy(alpha = if (p) .75f else 1f), CircleShape), contentAlignment = Alignment.Center) {
                SvgIcon(Icons.close, Page.ground, 12.dp, stroke = 2f)
            }
        }
    }
}

@Composable
private fun FileChip(ref: String, modifier: Modifier) {
    Row(modifier.background(veil(.07f), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        SvgIcon(FileIc, Warm, 18.dp, stroke = 1.5f)
        Spacer(Modifier.width(8.dp))
        Column {
            Txt(Attach.name(ref), Page.ink, 12.5.sp, maxLines = 1)
            Txt(Attach.kb(Attach.size(ref)), Page.muted, 10.5.sp, maxLines = 1)
        }
    }
}

/** 「粘贴的内容」卡片（照 Claude App）：正方形，比底下暗一档，一圈细边；左上 TXT，左下名字。 */
@Composable
internal fun PasteCard(side: Dp) {
    val shape = RoundedCornerShape(if (side > 90.dp) 16.dp else 14.dp)
    Column(
        Modifier.size(side).clip(shape).background(if (Skin.light) veil(.04f) else Color.Black.copy(alpha = .14f))
            .border(1.dp, veil(.2f), shape).padding(start = 9.dp, end = 9.dp, top = 8.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Txt("TXT", Page.ink.copy(alpha = .75f), 10.sp, Modifier.border(1.dp, veil(.2f), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 1.dp), weight = FontWeight.SemiBold, maxLines = 1)
        Txt("粘贴的内容", Page.ink, if (side > 90.dp) 13.sp else 12.5.sp, maxLines = 1)
    }
}

/** 点「粘贴的内容」：弹层里看全文，左上关、右上复制，正文可长按选字。 */
object PasteView {
    fun open(ref: String) = AppSheet.openBare { PasteSheet(ref) }
}

@Composable
private fun ColumnScope.PasteSheet(ref: String) {
    val ctx = LocalContext.current
    val text by produceState("", ref) { value = withContext(Dispatchers.IO) { runCatching { Attach.file(ref).readText() }.getOrDefault("") } }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1400); copied = false } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pressable({ AppSheet.close() }, label = "关闭") { p ->
            Box(Modifier.size(44.dp).background(veil(if (p) .08f else 0f), CircleShape), contentAlignment = Alignment.Center) { SvgIcon(Icons.close, Page.ink, 20.dp, stroke = 1.6f) }
        }
        Txt("粘贴的内容", Page.ink, 16.sp, Modifier.weight(1f), weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 1)
        Pressable({
            runCatching { (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("粘贴的内容", text)) }
            copied = true
        }, label = "复制") { p ->
            Box(Modifier.size(44.dp).background(veil(if (p) .08f else 0f), CircleShape), contentAlignment = Alignment.Center) {
                SvgIcon(if (copied) PasteOk else PasteCopy, Page.ink, 20.dp, stroke = 1.6f)
            }
        }
    }
    SelectionContainer(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        Txt(text, Page.ink.copy(alpha = .88f), 15.sp, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 30.dp), lineHeight = 28.sp)
    }
}

private val PasteCopy = Ic("M10 8h8.5A1.5 1.5 0 0 1 20 9.5V18a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2zM16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2")
private val PasteOk = Ic("M5 12.5l4.5 4.5L19 7.5")

/** 小图：按要的大小缩着读，免得大照片撑爆内存。 */
@Composable
internal fun Thumb(ref: String, modifier: Modifier, px: Int = 360, spot: Boolean = false) {
    val img by produceState<ImageBitmap?>(null, ref) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val f = Attach.file(ref)
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.path, o)
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= px) s *= 2
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
            }.getOrNull()
        }
    }
    if (spot) DisposableEffect(ref) { onDispose { PhotoView.spots.remove(ref) } }
    Box(
        (if (spot) Modifier.onGloballyPositioned { PhotoView.spots[ref] = it.boundsInWindow() }
            .graphicsLayer { alpha = if (PhotoView.hidden == ref) 0f else if (PhotoView.landing == ref) PhotoView.landK else 1f } else Modifier)
            .then(modifier).background(veil(.06f)),
    ) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** 你发出去的那条消息上面：照片（一张大一点，几张两列）+ 文件。点照片在 App 里看（能圈画再发，见 PhotoLayer.kt），文件交给系统打开。 */
@Composable
fun SentFiles(files: List<String>, compact: Boolean, chat: ChatState) {
    if (files.isEmpty()) return
    val ctx = LocalContext.current
    fun open(ref: String) = runCatching {
        val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", Attach.file(ref))
        val mime = if (Attach.isImage(ref)) "image/*" else ctx.contentResolver.getType(u) ?: "*/*"
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    val imgs = files.filter(Attach::isImage)
    val docs = files.filterNot(Attach::isImage)
    val w: Dp = if (compact) 240.dp else 300.dp
    Column(Modifier.padding(bottom = 6.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (imgs.size == 1) Pressable({ PhotoView.show(imgs[0], chat) }, label = "看照片") { _ -> Thumb(imgs[0], Modifier.width(w * .8f).aspectRatio(1f).clip(RoundedCornerShape(16.dp)), 900, spot = true) }
        else imgs.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { r -> Pressable({ PhotoView.show(r, chat) }, label = "看照片") { _ -> Thumb(r, Modifier.size(w / 2 - 2.dp).clip(RoundedCornerShape(14.dp)), 600, spot = true) } }
            }
        }
        docs.forEach { r ->
            if (Attach.isVideo(r)) VideoAttachment(r, Modifier.widthIn(max = w)) { openVideoAttachment(ctx, r) }
            else if (Attach.isPaste(r)) Pressable({ PasteView.open(r) }, label = "看粘贴的内容") { _ -> PasteCard(104.dp) }
            else Pressable({ open(r) }, label = "打开文件") { _ -> FileChip(r, Modifier.widthIn(max = w).height(54.dp)) }
        }
    }
}


private fun openVideoAttachment(ctx: android.content.Context, ref: String) {
    runCatching {
        val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", Attach.file(ref))
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun VideoAttachment(ref: String, modifier: Modifier, open: () -> Unit) {
    val cover by produceState<android.graphics.Bitmap?>(null, ref) { value = VideoFrames.cover(ref) }
    val ownedCover = cover
    DisposableEffect(ownedCover) { onDispose { ownedCover?.recycle() } }
    Pressable(open, modifier, label = "播放视频 ${Attach.name(ref)}") { pressed ->
        Row(Modifier.background(veil(if (pressed) .11f else .07f), RoundedCornerShape(14.dp)).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                cover?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                SvgIcon(Icons.play, Color.White, 22.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.widthIn(max = 180.dp)) {
                Txt(Attach.name(ref), Page.ink, 12.5.sp, maxLines = 1)
                Txt("视频 · " + Attach.kb(Attach.size(ref)), Page.muted, 10.5.sp)
            }
        }
    }
}
