package com.fuguang.lueying

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 新对话还没说话时正中的问候（照 Claude App：上面一行名字，下面一句问候）。
 * 上面是杏色手写「Amor」，一笔一笔写出来（AmorMark.kt）；
 * 下面是她自己想的一句（Greet.kt），用衬线字，打字机出场（原型 P4fvohkBDmfqfjPa2urDm6 第 5 版）：
 * 名字写到八成、句子也想好了，就一个字一个字弹出来，每字 [CHAR] 毫秒、节奏均匀；
 * 杏色竖线光标跟着一格一格跳，打完灭、亮、灭、亮（每下 [HALF] 毫秒），第二下亮完直接收掉。
 * 整句先按全长排好，只在绘制时裁到打到的位置，句子不跟着往左挪。系统关了动画就整句直接出来、没有光标。
 */
private const val CHAR = 90L
private const val HALF = 420L

@Composable
internal fun ChatHello(compact: Boolean, store: AssistantStore, chat: ChatState) {
    val her = Memory.active
    val born = remember { System.currentTimeMillis() }
    var line by remember(her.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(her.id) { line = Greet.line(her, store, chat.history) }
    val still = Toy.still()
    // 标志和问候此刻在窗口的哪儿：你开口时从这里飞上去（HelloLand.kt）。键盘升降时逐帧更新，不引起重组
    val place = remember(her.id) { HelloAt() }
    // 上次打出来、你没接话的那句作废：新的一句还没出来你就开口，不把旧的算进来
    androidx.compose.runtime.DisposableEffect(chat, her.id) { chat.hello = null; onDispose { } }
    // 打字开始后过了多少毫秒；-1 = 还没开始。只在绘制里读
    val clock = remember { mutableLongStateOf(-1L) }
    LaunchedEffect(line) {
        val text = line ?: return@LaunchedEffect
        clock.longValue = -1L
        delay(((InkPlan.total * .82f).toLong() - (System.currentTimeMillis() - born)).coerceAtLeast(0L))
        Whale.say(text)
        // 从这一刻起她算说过这句了：你一开口，它就成为对话的第一条
        chat.hello = Greeting(her.id, text, System.currentTimeMillis(), place)
        val end = text.length * CHAR + HALF * 4
        if (still) { clock.longValue = end; return@LaunchedEffect }
        val t0 = withFrameMillis { it }
        clock.longValue = 0L
        while (clock.longValue < end) withFrameMillis { clock.longValue = it - t0 }
        clock.longValue = end
    }
    // 鲸鱼娘真的站出来了（不是「开着」而已）才让位：标志缩小上移、问候落到底部，中间留给她。
    // 她没加载好、出错、没导入时，主页和没有她时一模一样（标志和问候挨着居中）。0→1 用 420ms 滑过去。
    val stage by animateFloatAsState(
        if (Whale.onStage) 1f else 0f,
        if (still) snap() else tween(420, easing = CubicBezierEasing(.2f, 0f, 0f, 1f)), label = "whaleStage",
    )
    val big = if (compact) 140f else 154f
    val small = if (compact) 88f else 100f
    // 键盘升起后空间变矮：标志跟着剩下的高度缩，问候那一行始终放得下（高度逐帧跟键盘走，标志也就逐帧缩）
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    // 留给标志的高度（扣掉问候那行和间距），换成标志宽度
    val room = ((maxHeight.value - (if (compact) 64f else 72f)) * AmorInk.W / AmorInk.H).coerceAtLeast(48f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 8.dp).fillMaxHeight().padding(bottom = (8f * stage).dp),
    ) {
        // 三段空白按比例分：stage=0 时上下各半、中间没有（居中）；stage=1 时全给中间（一上一下）
        Spacer(Modifier.weight(1.001f - stage))
        AmorMark(minOf(big + (small - big) * stage, room).dp, Skin.accent, Modifier.onGloballyPositioned { place.mark = it.boundsInWindow() })
        Spacer(Modifier.height(6.dp))
        Spacer(Modifier.weight(.001f + 2f * stage))
        val text = line.orEmpty()
        val base = if (compact) 23f else 26f
        // 长一点的句子字号往下收，始终一行
        val fs = if (text.length > 10) maxOf(base - 6f, base - (text.length - 10) * 1.1f) else base
        androidx.compose.runtime.SideEffect { place.size = fs }
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        val caret = Skin.accent
        BasicText(
            text,
            Modifier.onGloballyPositioned { place.line = it.positionInWindow() }.drawWithContent {
                val t = clock.longValue
                if (t < 0L || text.isEmpty()) return@drawWithContent
                val n = text.length
                val typed = minOf(n, (t / CHAR + 1).toInt())
                val lay = layout
                if (typed >= n || lay == null) drawContent()
                else {
                    val x = lay.getHorizontalPosition(typed, true)
                    clipRect(left = -size.width, right = x, top = -size.height, bottom = size.height * 2) { this@drawWithContent.drawContent() }
                }
                // 光标：打字时常亮；打完后灭-亮-灭-亮，然后收掉
                val done = n * CHAR
                val on = if (t < done) true else { val k = (t - done) / HALF; k < 4 && k % 2 == 1L }
                if (on && lay != null && !still) {
                    val x = lay.getHorizontalPosition(typed, true) + 1.dp.toPx()
                    val line0 = lay.getLineTop(0); val line1 = lay.getLineBottom(0)
                    val h = (line1 - line0) * .62f
                    val top = line0 + (line1 - line0 - h) / 2f
                    drawRoundRect(caret, Offset(x, top), Size(1.6.dp.toPx(), h), CornerRadius(1.dp.toPx()))
                }
            },
            style = TextStyle(
                color = Page.ink.copy(alpha = .94f), fontSize = fs.sp, letterSpacing = (fs * .02f).sp,
                fontFamily = FontFamily.Serif, textAlign = TextAlign.Center,
                shadow = if (Skin.light) null else Shadow(Color.Black.copy(alpha = .35f), blurRadius = 18f),
            ),
            onTextLayout = { layout = it },
            maxLines = 1,
        )
        Spacer(Modifier.weight(1.001f - stage))
    }
    }
}
