package com.fuguang.lueying

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.io.File

/** 网址怎么算同一页：结尾的斜杠、页内锚点（#评论）不算；单页网站拿 #/ 和 #! 当路径用，要留着。 */
internal object MarkUrl {
    fun key(u: String): String {
        val i = u.indexOf('#')
        val s = if (i < 0 || u.startsWith("#/", i) || u.startsWith("#!", i)) u else u.substring(0, i)
        return s.trimEnd('/')
    }
    fun web(u: String) = u.startsWith("http://") || u.startsWith("https://")
    fun host(u: String) = u.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').lowercase().removePrefix("www.")

    /** 手机版（m.）和电脑版算同一个网站。 */
    private fun site(host: String) = host.removePrefix("m.")

    /**
     * 正在浏览的是哪一个收藏，回它的 key：这一页自己收藏过就是它；不然是进来的那个 [mark]（人还在这个网站里，[landed] 是它跳转后落地的网站）；
     * 再不然，这个网站只收藏过一个就是那一个。
     */
    fun current(u: String, marks: List<String>, mark: String, landed: String): String? {
        val h = site(host(u))
        if (h.isEmpty()) return null
        val k = key(u)
        val keys = marks.map { key(it) }
        if (k in keys) return k
        if (mark in keys && (h == site(host(mark)) || h == site(landed))) return mark
        return keys.filter { site(host(it)) == h }.singleOrNull()
    }
}

data class Mark(val url: String, val title: String) {
    val key: String get() = MarkUrl.key(url)
    val host: String get() = MarkUrl.host(url)
}

/**
 * 内置浏览器的网页收藏（原型 NWwUPG5qPV4pHK6L9Nyxy8）：看网页时点工具条的星收藏 / 取消，在主页点星、看网页时长按星打开清单。
 * 名单存在设置里（bookmarks），网站图标存在 files/bookmarks/，都跟着备份走。
 */
object Bookmarks {
    val list = mutableStateListOf<Mark>()
    /** 网站图标：host → 图。没收藏的也先放内存里，收藏的那一下才存盘。 */
    val icons = mutableStateMapOf<String, Bitmap>()
    /** 底下那条提示：一句话和一个动作（查看 / 撤销）。 */
    class Note(val text: String, val act: String, val run: () -> Unit)
    var note by mutableStateOf<Note?>(null)
    private var prefs: Prefs? = null
    private var dir: File? = null
    private var addedAt = 0L

    fun init(ctx: Context, p: Prefs) {
        prefs = p
        val d = File(ctx.applicationContext.filesDir, "bookmarks"); dir = d
        list.clear()
        runCatching {
            val a = JSONArray(p.string("bookmarks") ?: return@runCatching)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val m = Mark(o.getString("url"), o.optString("title"))
                // 清单的 key 不能重复
                if (list.none { it.key == m.key }) list += m
            }
        }
        val hosts = list.map { it.host }.toSet()
        Thread {
            runCatching {
                hosts.forEach { h -> BitmapFactory.decodeFile(File(d, "$h.png").path)?.let { b -> if (h !in icons) icons[h] = b } }
                // 已经取消的，图标到下次打开 App 才清（中间可能撤销）
                d.listFiles()?.forEach { f -> if (f.name.removeSuffix(".png") !in hosts) f.delete() }
            }
        }.start()
    }

    private fun save() {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("url", it.url).put("title", it.title)) }
        prefs?.putString("bookmarks", a.toString())
    }

    fun has(u: String): Boolean { val k = MarkUrl.key(u); return list.any { it.key == k } }

    fun add(u: String, title: String, at: Int = list.size) {
        if (!MarkUrl.web(u) || has(u)) return
        val m = Mark(u, title.trim())
        list.add(at.coerceIn(0, list.size), m)
        addedAt = System.currentTimeMillis()
        save(); icons[m.host]?.let { keep(m.host, it) }
    }

    /** 取消收藏，底下给一次撤销，回到原来的位置。 */
    fun remove(u: String) {
        val k = MarkUrl.key(u)
        val i = list.indexOfFirst { it.key == k }
        if (i < 0) return
        val m = list.removeAt(i)
        save()
        note = Note("已取消收藏", "撤销") { add(m.url, m.title, i) }
    }

    fun move(from: Int, to: Int) { if (from in list.indices && to in list.indices && from != to) list.add(to, list.removeAt(from)) }
    fun moved() = save()

    /** 网页还没读出标题就点了收藏：标题到了补上。只认刚收藏的 20 秒，以后不改。 */
    fun titled(u: String, title: String) {
        if (title.isBlank() || System.currentTimeMillis() - addedAt > 20_000) return
        val i = list.indexOfFirst { it.key == MarkUrl.key(u) }
        if (i != list.lastIndex || i < 0 || list[i].title == title) return
        list[i] = list[i].copy(title = title.trim()); save()
    }

    private var asked = false
    /** 系统网页默认不去取网站图标（onReceivedIcon 不来），要先开一次；内核起来以后再叫，免得拖慢打开 App。 */
    @Suppress("DEPRECATION")
    fun wantIcons(ctx: Context) {
        if (asked) return
        asked = true
        runCatching { android.webkit.WebIconDatabase.getInstance().open(ctx.cacheDir.path) }
    }

    fun icon(u: String, b: Bitmap) {
        val h = MarkUrl.host(u)
        if (h.isEmpty() || b.width < 8) return
        // 同一个网站会先后给几张，留大的
        val old = icons[h]
        if (old != null && old.width >= b.width) return
        icons[h] = b
        if (list.any { it.host == h }) keep(h, b)
    }

    private fun keep(h: String, b: Bitmap) {
        val d = dir ?: return
        Thread { runCatching { d.mkdirs(); File(d, "$h.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }.start()
    }

    private var n = 0
    /** [now]：正在浏览的那个收藏的 key，清单里标出来。 */
    fun openSheet(now: () -> String?, go: (String) -> Unit) {
        note = null
        val k = ++n
        AppSheet.openBare(maxW = 640.dp) { key(k) { MarkSheet(now, go) } }
    }
}

private val MarkWarm = Color(0xFFE9B48E)
private val starOutline = Ic(STAR)

/** 星：空心一直在，实心从中间长出来盖上（弹过头约一成再落定），取消时加速缩回去。 */
@Composable
internal fun MarkStar(on: Boolean, line: Color, fill: Color, size: Dp) {
    val k by animateFloatAsState(if (on) 1f else 0f, if (on) spring(.6f, 420f) else tween(200, easing = Curves.accel), label = "star")
    val path = remember { PathParser().parsePathString(STAR).toPath() }
    Box(Modifier.size(size)) {
        SvgIcon(starOutline, line, size, stroke = 1.8f, modifier = Modifier.graphicsLayer { alpha = (1f - k).coerceIn(0f, 1f) })
        Canvas(Modifier.fillMaxSize()) {
            if (k <= .01f) return@Canvas
            val s = this.size.minDimension / 24f
            scale(s, pivot = Offset.Zero) { scale(.2f + .8f * k, pivot = Offset(12f, 12.4f)) {
                val a = (k * 3f).coerceIn(0f, 1f)
                drawPath(path, fill, alpha = a)
                drawPath(path, fill, alpha = a, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            } }
        }
    }
}

/** 工具条上的星。点：看网页时收藏 / 取消，在主页时打开清单；长按都是打开清单。 */
@Composable
internal fun MarkButton(on: Boolean, home: Boolean, bw: Dp, bh: Dp, glyph: Dp, onTap: () -> Unit, onHold: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pressed) .88f else 1f, if (pressed) tween(80) else spring(.45f, 600f), label = "starPress")
    Box(
        Modifier.size(bw, bh).graphicsLayer { scaleX = sc; scaleY = sc }.clip(CircleShape)
            .combinedClickable(
                src, null, role = Role.Button, onClickLabel = if (home) "打开收藏" else if (on) "取消收藏" else "收藏", onLongClickLabel = "打开收藏",
                onLongClick = onHold, onClick = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) { MarkStar(on, Page.INK.copy(alpha = .9f), MarkWarm, glyph) }
}

/** 底下的提示：「已收藏 查看」「已取消收藏 撤销」，3.2 秒自己收走。浏览器里一份、清单里一份，看哪边开着。 */
@Composable
internal fun MarkNote(show: Boolean, modifier: Modifier) {
    val now = if (show) Bookmarks.note else null
    var last by remember { mutableStateOf<Bookmarks.Note?>(null) }
    if (now != null) last = now
    LaunchedEffect(now) { if (now != null) { delay(3200); if (Bookmarks.note === now) Bookmarks.note = null } }
    val a by animateFloatAsState(if (now != null) 1f else 0f, tween(if (now != null) 240 else 180, easing = if (now != null) Curves.decel else Curves.accel), label = "markNote")
    val s = last ?: return
    if (a <= 0f) return
    Row(
        modifier.graphicsLayer { alpha = a; translationY = (1f - a) * 10.dp.toPx() }
            .background(Color(0xFF3A404C), RoundedCornerShape(14.dp)).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(s.text, Page.INK, 13.sp, maxLines = 1)
        PressSurface({ if (Bookmarks.note === s) { Bookmarks.note = null; s.run() } }, Modifier.height(44.dp), shape = RoundedCornerShape(14.dp), fill = Color.Transparent, pressedFill = Color.White.copy(alpha = .06f), pressScale = .95f, label = s.act) {
            Txt(s.act, MarkWarm, 13.sp, Modifier.padding(horizontal = 14.dp), weight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** 收藏清单：点一行打开，点星取消，长按拖动排序。正在浏览的那一行铺淡杏底、图标描一圈、名字变色；点另一行时标记先落到它身上再收。 */
@Composable
private fun MarkSheet(now: () -> String?, go: (String) -> Unit) {
    // 整屏浏览器的返回键比弹层登记得晚，会抢先退网页：清单自己再登记一次
    BackHandler(enabled = AppSheet.shown) { AppSheet.close() }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<String?>(null) }
    val cur = picked ?: now()
    // 弹层升到一半标记才长出来；打开时直接停在它附近
    var lit by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(220); lit = true }
    val state = rememberLazyListState(remember { (Bookmarks.list.indexOfFirst { it.key == cur } - 2).coerceAtLeast(0) })
    val reorder = rememberReorderableLazyListState(state) { from, to ->
        Bookmarks.move(from.index, to.index)
        haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    // 长按拎起来又原地放下的那一下不算点
    val drag = remember { longArrayOf(0L) }
    Box(Modifier.fillMaxWidth().fillMaxHeight(.78f)) {
        Column(Modifier.fillMaxSize()) {
            Txt("收藏", K.ink, 18.sp, Modifier.padding(start = 22.dp, end = 22.dp, bottom = 10.dp), weight = FontWeight.SemiBold)
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = state, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 72.dp)) {
                items(Bookmarks.list, key = { it.key }) { m ->
                    ReorderableItem(reorder, key = m.key) { dragging ->
                        val up by animateFloatAsState(if (dragging) 1f else 0f, tween(180, easing = Curves.standard), label = "markLift")
                        val name = m.title.ifBlank { m.host }
                        val on = m.key == cur && (lit || picked != null)
                        val c by animateFloatAsState(if (on) 1f else 0f, tween(if (on) 320 else 180, easing = if (on) Curves.decel else Curves.accel), label = "markNow")
                        Row(
                            Modifier.fillMaxWidth().height(64.dp).graphicsLayer { scaleX = 1f + .02f * up; scaleY = 1f + .02f * up }
                                .background(K.card2.copy(alpha = up), RoundedCornerShape(16.dp))
                                .longPressDraggableHandle(
                                    onDragStarted = { drag[0] = Long.MAX_VALUE; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                    onDragStopped = { drag[0] = System.currentTimeMillis(); Bookmarks.moved() },
                                )
                                .padding(vertical = 3.dp).background(Skin.accent.copy(alpha = .14f * c), RoundedCornerShape(16.dp)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PressSurface({
                                if (picked == null && drag[0] != Long.MAX_VALUE && System.currentTimeMillis() - drag[0] > 300) {
                                    picked = m.key
                                    scope.launch { delay(140); AppSheet.close(); go(m.url) }
                                }
                            }, Modifier.weight(1f).fillMaxHeight().semantics { selected = m.key == cur }, shape = RoundedCornerShape(16.dp), fill = Color.Transparent, pressedFill = K.ink.copy(alpha = .05f), pressScale = 1f, label = "打开 $name") {
                                Row(Modifier.fillMaxSize().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(48.dp).border(2.dp, Skin.accent.copy(alpha = c), RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) { MarkIcon(m) }
                                    Spacer(Modifier.width(9.dp))
                                    Column(Modifier.weight(1f)) {
                                        Txt(name, lerp(K.ink, Skin.accent, c), 15.sp, maxLines = 1)
                                        if (m.title.isNotBlank()) Txt(m.host, K.sub, 12.5.sp, Modifier.padding(top = 2.dp), maxLines = 1)
                                    }
                                }
                            }
                            PressSurface({ Bookmarks.remove(m.url) }, Modifier.size(52.dp), shape = CircleShape, fill = Color.Transparent, pressedFill = K.ink.copy(alpha = .05f), pressScale = .88f, label = "取消收藏 $name") {
                                MarkStar(true, K.ink, Skin.accent, 20.dp)
                            }
                        }
                    }
                }
            }
        }
        val empty by animateFloatAsState(if (Bookmarks.list.isEmpty()) 1f else 0f, tween(240, easing = Curves.standard), label = "markEmpty")
        if (empty > 0f) Txt("还没有收藏", K.sub, 14.sp, Modifier.align(Alignment.Center).graphicsLayer { alpha = empty })
        MarkNote(AppSheet.shown, Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp))
    }
}

/** 网站自己的图标；还没拿到就用名字的第一个字。 */
@Composable
private fun MarkIcon(m: Mark) {
    val bmp = Bookmarks.icons[m.host]
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(K.card2), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(remember(bmp) { bmp.asImageBitmap() }, null, Modifier.size(24.dp), contentScale = ContentScale.Fit)
        else Txt(m.title.ifBlank { m.host }.take(1).uppercase(), K.ink, 16.sp, weight = FontWeight.SemiBold, maxLines = 1)
    }
}
