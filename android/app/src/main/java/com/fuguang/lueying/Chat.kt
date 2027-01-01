package com.fuguang.lueying

import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.boundsInWindow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.layout
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Stable
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** 问候用的细意大利斜体（Cormorant Garamond Light Italic，打包时下载生成）。 */

private object ChatIcons {
    val newChat = Ic("M12 3.5a8.5 8.5 0 1 1-4.3 15.8L3.5 20.5l1.2-4.1A8.5 8.5 0 0 1 12 3.5zM12 8.5v7M8.5 12h7")
    val plus = Ic("M12 5v14M5 12h14")
    val mic = Ic("M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v2.5M9 6.5a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0Z")
    val wave = Ic("M4 10v4M8 7v10M12 4.5v15M16 7v10M20 10v4")
    val up = Ic("M12 19V5M6 11l6-6 6 6")
    val stop = Ic("M7.5 7.5h9v9h-9Z")
    val down = Ic("M12 5v14M6 13l6 6 6-6")
}

/**
 * 一段对话的状态。回复的书写方式照云朵天气的 Amor：
 * 网络数据一阵一阵到，这里把它变成匀速、连续的书写——积压得多就写快一点，积压得少就放慢，
 * 最后几个字淡淡浮现；写到一半的 ** 符号先不露出来。
 */
class ChatState(val history: ConvStore) {
    init { Memory.seed(history) }
    val messages = mutableStateListOf<ChatMsg>()
    /** 当前这段对话在记录里的 id；还没发过消息时为 null。 */
    var convId by mutableStateOf<String?>(null)
    /** 这段对话在哪个项目里（Projects.kt）；项目里点「新建会话」时先定下，第一次存盘时记进项目。 */
    var project by mutableStateOf<String?>(null)
    var partial by mutableStateOf("")
    var shown by mutableFloatStateOf(0f)
    var busy by mutableStateOf(false)
    var thinking by mutableStateOf(false)
    /** 正在进行的这轮思考原文。 */
    var thinkText by mutableStateOf("")
    /** 这一轮的思考最后收进了哪条消息（-1 = 还没有）；开着思考抽屉时这轮结束，抽屉接着看那条。 */
    var landed by mutableIntStateOf(-1)
    /** 这一轮是哪家答的、什么时候开始想、最后一次想到什么时候（算「思考了 N 秒」）。 */
    var turnPid by mutableStateOf("")
    private var thinkAt = 0L
    private var thinkEnd = 0L
    /** 她在做事时你发的话：先排在聊天末尾，她做完手上一步就收到；这轮结束还没收到就接着发。 */
    val queue = mutableStateListOf<String>()
    /** 点了「立即发送」：停下这轮后马上把排着的发出去。 */
    private var sendNowAfterStop = false
    /** 发出去被拒说太长了、整理前情后重发过的那一句（序号）：同一句只重发一次。 */
    private var overflowAt = -1
    /** 这轮用过 / 正在用的工具，和思考段落排在同一条时间线上。 */
    val liveSteps = mutableStateListOf<ToolStep>()
    /** 这轮回答里带出来的图片引用。 */
    val pendingImgs = mutableStateListOf<String>()
    /** 这次回复里做好的作品 id。 */
    val pendingWorks = mutableStateListOf<String>()
    /** 每张卡插在正文（partial）第几个字后面：她动手做的时候写到哪儿，卡就在哪儿。 */
    val pendingWorkAt = mutableStateListOf<Int>()
    /** 正在写 / 正在改的那件：卡先占好位置，写好了原地换成作品卡。 */
    var workDraft by mutableStateOf<WorkDraft?>(null)
    /** 这轮她解析 / 存过、这条对话里还没有卡的抖音：挂到她这条回复上。 */
    val pendingClips = mutableStateListOf<String>()
    var error by mutableStateOf<String?>(null)
    var needsSetup by mutableStateOf(false)
    /** 这一轮出的岔子、这一轮真做了的事（work / photo / web）、这一轮想起的做事经验（Lessons.kt）。 */
    private val slips = mutableSetOf<String>()
    private val happened = mutableSetOf<String>()
    private var shownLessons: List<Mem> = emptyList()
    var draft by mutableStateOf("")
    /** 输入框里排着要发的照片、文件（Attach.kt 的引用）。 */
    val atts = mutableStateListOf<String>()
    /** 新对话正中那句问候（ChatHello 打出来时记下）：是谁说的、哪句、什么时候；你一开口就成为这段对话的第一条。 */
    var hello: Greeting? = null
    /** 你刚开口：那句问候正从正中飞到对话最上面（HelloLand.kt）；飞完清掉。 */
    var landing by mutableStateOf<HelloAt?>(null)
    /** 每发一条消息加一，用来触发“把这条消息滑到屏幕上方”。 */
    var sent by mutableIntStateOf(0)
    private var streamDone = false
    private var job: Job? = null
    private var replyAt = 0L
    private var checkpointKey = ""
    private var userStopped = false
    /** 是不是手上正看着的这段；切走后在后台写完（Chats.kt）。 */
    var onScreen = true
    /** 群聊（Groups.kt）：这一轮正在说话的是谁（Persona.id）；单聊时就是这段对话自己的那位。 */
    var turnWho by mutableStateOf("")
    /** 群聊：这一轮后面还排着谁（叫到名字的在前，其余按进群先后）。出错时留着，「重试」后接着轮；点停止、开新一轮时清掉。 */
    private val roster = ArrayDeque<String>()
    /** 群聊这一轮出的岔子，给诊断框看（GroupUi.kt 的 GroupDiag）；没出岔子是空的。 */
    var turnDiag by mutableStateOf("")
    /** 群聊：这一轮的这位决定不出声（GroupTalk.QUIET），名字那一行正在淡掉（ChatScreen 里画，160ms）。 */
    var hushing by mutableStateOf(false)

    fun reset() {
        job?.cancel(); job = null
        messages.clear(); queue.clear(); partial = ""; shown = 0f; busy = false; thinking = false; thinkText = ""; error = null; needsSetup = false
        convId = null
        project = null
        roster.clear(); turnWho = ""; turnDiag = ""; hushing = false; landing = null
    }

    /** 打开记录里的一段对话。 */
    fun open(c: Conv) {
        // 对话只属于一位助理：打开别人的对话，就换到她那边
        if (c.who.isNotEmpty() && c.who != Memory.activeId) Memory.get(c.who)?.let { Memory.use(it) }
        reset()
        hello = null
        messages.addAll(c.msgs)
        convId = c.id
        project = Projects.of(c.id)
        if (messages.lastOrNull()?.interrupted == true)
            error = "上次回答中断，已恢复收到的内容，可以继续"
        Notify.cancel(c.id)
        sent++
    }

    private fun persist() {
        convId = history.save(convId, messages)
        val pj = project; val id = convId
        if (pj != null && id != null) Projects.link(id, pj)
    }

    /** 她按约定主动来找你，正好开着这段：接在后面，存好，返回对话 id。 */
    fun arrive(m: ChatMsg): String? { messages.add(m); persist(); return convId }

    /** 换了助理：手上这段对话不是她的，就换成和她的新对话。 */
    fun followPersona() {
        val c = history.get(convId) ?: return
        if (c.who.isNotEmpty() && c.who != Memory.activeId) { if (busy) Chats.fresh() else reset() }
    }

    /** 上下文消息限制：这段对话到顶了，只能开新对话。 */
    val full: Boolean get() = Memory.active.limit > 0 && messages.size - CtxCut.at(convId) >= Memory.active.limit

    /** 正在编辑重发第几条消息：-1 = 没有。 */
    var editing by mutableIntStateOf(-1)
    /** 输入框在屏幕上的位置：编辑时气泡往这里飞。 */
    var inputAt by mutableStateOf(androidx.compose.ui.geometry.Rect.Zero)
    /** 让输入框拿到焦点（每加一次就要一次）。 */
    var focusTick by mutableIntStateOf(0)

    /** 发出输入框里的话；编辑重发时，先删掉那条及之后的内容。返回新消息的序号，没发出去是 -1。 */
    fun send(scope: CoroutineScope, store: AssistantStore): Int {
        val text = draft.trim()
        if ((text.isEmpty() && atts.isEmpty()) || (full && editing < 0)) return -1
        // 她还在做：话排在末尾，不打断她；照片、文件留在输入框里，等她做完再一起发
        if (busy) { if (text.isEmpty()) return -1; draft = ""; editing = -1; queue.add(text); return -1 }
        draft = ""
        error = null; needsSetup = false
        // 这句是在纠正她、或是改了话重发：记成岔子，这一轮完了她给自己记一句
        val correcting = editing < 0 && Lessons.isCorrection(text, messages.lastOrNull())
        Lessons.settleTalk(Memory.active, text, correcting)
        if (correcting) slips += Lessons.CORRECT
        if (editing in messages.indices) { slips += Lessons.REDO; while (messages.size > editing) messages.removeAt(messages.lastIndex) }
        editing = -1
        // 新对话的第一句：她那句问候先进对话，算她说的
        if (messages.isEmpty()) hello?.takeIf { it.who == Memory.activeId }?.let { h -> messages.add(ChatMsg("assistant", h.text, at = h.at)); landing = h.place }
        hello = null
        // 文字里有抖音链接：卡片挂在这条消息下面（先是「正在认」，认出了就填满）
        messages.add(ChatMsg("user", AssistantExt.applyRegex(AssistantExt.of(Memory.active), text, false, AssistantExt.Target.PERSIST), clips = listOfNotNull(VideoStore.offer(text)?.link, PanStore.offer(text)?.link), files = atts.toList()))
        atts.clear()
        Memory.touch(newChat = messages.count { it.role == "user" } == 1)
        // 每天第一次来找她：后台把之前没理过的记忆理一遍、过完的周月年收拢（MemoryLearn.kt）
        Reflect.daily(Memory.active)
        persist()
        sent++
        begin(store)
        return messages.lastIndex
    }

    /** 让 Amor 对最后一个问题重新回答。 */
    fun regenerate(scope: CoroutineScope, store: AssistantStore) {
        if (busy) return
        // 群聊里只重答最后这一条，还是她来说（她已经不在群里了就照单聊的规矩）
        val old = messages.lastOrNull()
        val again = old?.takeIf { it.role == "assistant" && Groups.multi(convId) }?.let { member(GroupTalk.speaker(it, convHost())) }
        if (messages.lastOrNull()?.role == "assistant") messages.removeAt(messages.lastIndex)
        if (again == null && messages.lastOrNull()?.role != "user") return
        error = null; needsSetup = false
        slips += Lessons.REDO
        persist()
        if (again != null) { roster.clear(); ask(store, again, old) } else begin(store)
    }

    /** 上一次出错时，用同样的对话再问一次。 */
    fun retry(scope: CoroutineScope, store: AssistantStore) {
        if (busy) return
        val last = messages.lastOrNull() ?: return
        // 群聊：写到一半断掉的那位接着写；这一轮是谁出的错就还是她来（后面排着的照旧接着轮）
        val again = when {
            !Groups.multi(convId) -> null
            last.role == "assistant" && last.interrupted -> member(GroupTalk.speaker(last, convHost()))
            error != null && turnWho.isNotEmpty() -> member(turnWho)
            else -> null
        }
        if (again == null && last.role != "user" && !last.interrupted) return
        error = null; needsSetup = false
        if (again != null) ask(store, again) else begin(store)
    }

    /** 这段对话自己的那位（Conv.who）；还没存过就是现在选着的这位。 */
    private fun convHost(): String = history.get(convId)?.who?.ifEmpty { null } ?: Memory.activeId

    /** 现在还在这段对话里的这位助理；不在了（被请出去、被删了）是 null。 */
    private fun member(id: String): Persona? = Groups.members(history.get(convId)).firstOrNull { it.id == id }

    /** 开始一轮。单聊：她回。群聊：每位都问到，叫到名字的排前面，其余按进群先后；开口还是不出声她自己定（GroupTalk）。 */
    private fun begin(store: AssistantStore) {
        roster.clear()
        val ms = Groups.members(history.get(convId))
        if (ms.size < 2) { ask(store, Memory.active); return }
        val ids = GroupTalk.order(messages.lastOrNull { it.role == "user" }?.text.orEmpty(), ms.map { it.id to it.name })
        roster.addAll(ids.drop(1))
        ask(store, ms.firstOrNull { it.id == ids.firstOrNull() } ?: ms.first())
    }

    /** 群聊的诊断：轮到谁、她用的哪家哪个模型、卡在哪一步、完整报错、群里有谁、后面还排着谁。 */
    private fun groupDiag(who: Persona, provider: String, model: String, step: String, err: String): String {
        val ms = Groups.members(history.get(convId))
        return "群聊 · 轮到「${who.name}」时出错\n哪一步：$step\n完整报错：$err\n她用的模型：$provider · ${model.ifBlank { "（没选）" }}" +
            "\n群里：${ms.joinToString("、") { it.name }}\n后面还排着：${roster.mapNotNull { id -> ms.firstOrNull { it.id == id }?.name }.joinToString("、").ifEmpty { "没有了" }}"
    }

    /** [kept] 群聊「重新回答」时她原来那句：这回她要是决定不出声，把原话放回去，免得一句话凭空没了。 */
    private fun ask(store: AssistantStore, who: Persona, kept: ChatMsg? = null) {
        val scope = ReplyRuntime.scope
        // 群里别的助理：她设了自己的默认聊天模型就用她的，没设就跟着现在这个
        val own = if (who.id == Memory.activeId) null else AssistantExt.of(who).chatModel?.split("|", limit = 2)?.takeIf { it.size == 2 && PROVIDERS.any { x -> x.id == it[0] } }
        val pid0 = own?.get(0) ?: store.activeProvider
        val model0 = own?.get(1) ?: store.activeModel
        val p = provider(pid0)
        val c = store.config(pid0)
        turnWho = who.id; turnDiag = ""
        if (!c.configured || model0.isBlank()) {
            needsSetup = true
            error = "还没设置好 ${c.name} 的密钥或模型"
            if (Groups.multi(convId)) turnDiag = groupDiag(who, c.name, model0, "还没发出去", "这家没填密钥，或者没选模型")
            return
        }
        busy = true; thinking = false; thinkText = ""; partial = ""; shown = 0f; streamDone = false; landed = -1; turnPid = pid0; thinkAt = 0L; thinkEnd = 0L
        pendingImgs.clear(); pendingWorks.clear(); pendingWorkAt.clear(); workDraft = null; pendingClips.clear(); liveSteps.clear(); happened.clear()
        userStopped = false
        // 群聊：这段对话有过别人，每条回复就记上是谁说的；她读到的对话里，别人的话换成「名字：……」
        val hostId = convHost()
        val grouped = Groups.multi(convId)
        replyAt = System.currentTimeMillis()
        checkpointKey = ""
        val previous = messages.toList()
        // 接着写只对她自己断掉的那条说（群聊里断的是别人的，就照常回她的）
        val history = if (previous.lastOrNull()?.let { it.interrupted && (!grouped || GroupTalk.speaker(it, hostId) == who.id) } == true) previous + ChatMsg("user",
            "上一条回答因连接中断未完成，请接着已有内容继续，不要重复前文。已完成的工具操作不要重做；需要操作时先确认当前结果。") else previous
        // 做事经验：按这一轮要做的事想起几条，时间线上记一步「想起上次」
        val pv = pid0 + "|" + model0.trim().lowercase()
        shownLessons = Lessons.pick(who, history, pv)
        if (shownLessons.isNotEmpty()) liveSteps.add(ToolStep(0, Lessons.STEP, "想起上次", shownLessons.joinToString("；") { it.text }, done = true))
        if (history.lastOrNull()?.files?.any { Attach.isImage(it) } == true) happened += "photo"
        // 思考档位照 Claude App：选哪档就原样发哪档（每个型号各记各的），App 不替模型猜
        val effort = store.effort(pid0, model0)
        ChatApi.temperature = if (who.tempOn) who.temp else null
        ChatApi.topP = if (who.topOn) who.top else null
        // 助理设置（Kelivo）：最大 Token 数、自定义请求、工具开关、提示词模板、世界书……
        val ax = AssistantExt.of(who)
        ChatApi.ext = ax
        // 你切走了她也接着回完；回好了、你不在这里，就发通知（Notify.kt）
        val roundAt = System.currentTimeMillis()
        val mine = history.lastOrNull { it.role == "user" }?.text
        val live = Notify.startLive(convId, this@ChatState.history, mine)
        ReplyRuntime.note("turn_started")
        job = scope.launch {
            val checkpoints = launch {
                while (true) {
                    delay(1_000)
                    runCatching { checkpoint() }.onFailure { ReplyRuntime.note("checkpoint_failed ${it.javaClass.simpleName}") }
                }
            }
            // 前情（Fold.kt）：这段聊长了整理过，发出去的是前情 + 后面的原话；sentEst 是估的这轮发出去多少
            var sentEst = 0
            var tooLong = false
            // 群聊：她决定这一句不出声
            var quiet = false
            try {
                // 她看不了图：先请能看图的帮她看一眼（AttachLook.kt），时间线上记一步
                if (!Attach.vision(p.id, model0)) {
                    val pics = history.filter { it.role == "user" && it.files.isNotEmpty() }.takeLast(2).flatMap { it.files }.filter { Attach.isImage(it) && AttachLook.seen(it) == null }
                    if (pics.isNotEmpty()) {
                        val idx = liveSteps.size
                        liveSteps.add(ToolStep(0, Materials.LOOK, "正在看照片", "", done = false))
                        val err = AttachLook.ensure(pics, store)
                        if (idx < liveSteps.size) liveSteps[idx] = liveSteps[idx].copy(title = if (err == null) "看了${if (pics.size > 1) " ${pics.size} 张" else ""}照片" else "照片没看清", detail = err.orEmpty(), done = true)
                        if (err != null) { slips += Lessons.PHOTO; happened -= "photo" }
                    }
                }
                // 开着跨聊天回忆：给一个翻以前聊天的工具
                // 翻以前的聊天按现在选着的助理翻（Recall.kt 的 store.of()）：群里被拉进来的那位翻到的会是别人的聊天，先不给她
                val recall = who.memOn && who.id == hostId
                val store0 = this@ChatState.history
                val cur = convId
                // 勾着的小说世界书（子助理读成的）：查原文的工具
                val novels = Novel.usable(who, cur)
                Steps.startTurn(cur)
                val conv0 = store0.get(cur)
                val folded = Fold.of(conv0)
                Fold.shown = folded
                // ＋ › 上下文管理 › 清空上下文：清空点以前的不发（CtxCut.view 里再走前情）
                val sent0 = CtxCut.view(conv0, history)
                ConvSkills.turn = cur
                SbxTools.startTurn(cur)
                PhoneTools.startTurn()
                val question = history.lastOrNull { it.role == "user" }?.text.orEmpty()
                // 本地工具页关掉的那几组不带（照 Kelivo：助理勾了哪些才带哪些）
                fun on(k: String) = LocalTools.on(ax, k)
                val mcp = Mcp.specs.filter { s -> ax.mcpIds?.let { ids -> s.name.substringBefore("__") in ids } ?: true }
                // 开着千问自带搜索：她自己会查，App 的 web_search 这一轮不给（免得查两遍）
                val native = store.search(pid0, model0)
                val web = WebSearch.usable && !native && on("search")
                val skills = Skills.specs()
                val videoRefs = MotionTools.references(history)
                val motionReviewer = AttachLook.helper(store)?.let { (id, name) -> ArtworkJob.Model(provider(id), store.config(id), name, store.effort(id, name)) }
                val motion = MotionTools.Session(videoRefs, Attach.vision(p.id, model0), motionReviewer)
                val specs = listOf(Steps.spec) + (if (!who.noteOn) emptyList() else if (MemK.legacy) Memory.toolSpecs else MemK.specs(AssistantExt.of(who)).filter { it.name != MemK.PROFILE || !MemK.alone(who.id) } + Memory.ownSpecs(who)) + PeerMem.specs(who) +
                    (if (on("works")) Works.specs.filter { it.name != Works.MAKE } + WorkJobs.spec + WorkJobs.statusSpec + WorkJobs.stopSpec + WorkJobs.resumeSpec else emptyList()) +
                    (if (on("file")) listOf(SentFiles.spec) else emptyList()) + (if (on("pic")) listOf(SentPics.spec) else emptyList()) +
                    (if (on("pact")) Pacts.specs else emptyList()) + (if (on("worldbook")) listOf(WbTools.spec) else emptyList()) + (if (on("material")) Materials.specs else emptyList()) + (if (on("video")) VideoParse.specs else emptyList()) +
                    (if (!on("motion")) emptyList() else if (videoRefs.isEmpty()) MotionTools.specs.filter { it.name == MotionTools.RENDER } else MotionTools.specs) +
                    (if (on("pan")) PanTools.specs else emptyList()) + (if (on(BookTools.GROUP)) BookTools.specs else emptyList()) + (if (on("clock")) ClockTools.specs else emptyList()) + (if (on(CookTools.GROUP)) listOf(CookTools.spec) else emptyList()) + (if (Whale.active) listOf(WhaleTools.spec) else emptyList()) +
                    WebHand.specs.filter { if (it.name == WebHand.ASK) on("ask") else on("web") } + skills + (if (web) listOf(WebSearch.spec) else emptyList()) +
                    (if (novels.isNotEmpty()) listOf(Novel.spec) else emptyList()) + (if (recall) listOf(Recall.spec, Recall.openSpec) else emptyList()) + (if (folded != null) listOf(Fold.spec) else emptyList()) + mcp +
                    LocalTools.specs(ax) + (if (on(SbxTools.GROUP)) SbxTools.specs else emptyList()) +
                    // 手机操控（PhoneTools.kt）：「我的 › 功能 › 手机操控」开着才带
                    (if (Phone.on() && on(PhoneTools.GROUP)) PhoneTools.specs else emptyList()) +
                    // 无线调试（AdbTools.kt）：没打开也带着，用到时在卡里打开
                    (if (on(AdbTools.GROUP)) AdbTools.specs else emptyList())
                val convTitle0 = store0.get(cur)?.title ?: firstSentence(question, 18)
                // 对方发来的照片，最近的在前：send_image / send_file 里 photo:1 就是最近那张
                fun photos(): List<java.io.File> = history.filter { it.role == "user" }.flatMap { it.files }.filter { Attach.isImage(it) }.reversed().map { Attach.file(it) }
                val extra = buildString {
                    append("\n\n你手边还有这些东西，需要时再用，不需要就不用：")
                    if (who.noteOn && MemK.legacy) append("\n").append(Memory.toolRule())
                    append(Steps.note(cur))
                    if (on("works")) append("\n").append(Works.system(Memory.userCall, history, who.id))
                    if (on("works")) append(WorkJobs.brief(cur, history.flatMap { it.works }))
                    if (on("file")) append("\n").append(SentFiles.system(Memory.userCall))
                    if (on("pic")) append("\n").append(SentPics.system(Memory.userCall))
                    if (on(SbxTools.GROUP)) append("\n").append(SbxTools.system(on("pic"), on("file")))
                    if (Phone.on() && on(PhoneTools.GROUP)) append("\n").append(PhoneTools.system(Memory.userCall))
                    if (on(AdbTools.GROUP)) append("\n").append(AdbTools.system(Memory.userCall))
                    if (on("pact")) append("\n").append(Pacts.system(who, Memory.userCall))
                    if (on("material")) append("\n").append(Materials.system())
                    if (on("video")) append("\n").append(VideoParse.system(Memory.userCall))
                    if (videoRefs.isNotEmpty() && on("motion")) append("\n").append(MotionTools.rule).append(MotionTools.context(videoRefs))
                    if (on("pan")) append("\n").append(PanTools.system(Memory.userCall))
                    if (on(BookTools.GROUP)) append("\n").append(BookTools.system(Memory.userCall))
                    if (on("clock")) append("\n").append(ClockTools.system(Memory.userCall))
                    if (on(CookTools.GROUP)) append("\n").append(CookTools.system(Memory.userCall)).append(CookTools.note(history.takeLast(16).flatMap { it.clips }))
                    WhaleTools.system(Memory.userCall).takeIf { it.isNotEmpty() }?.let { append("\n").append(it) }
                    if (on("web") || on("ask")) append("\n").append(WebHand.system(Memory.userCall))
                    if (on("works") || on("file")) append("\n\n").append(Craft.system())
                    if (skills.isNotEmpty()) append("\n").append(Skills.system())
                    if (web) append("\n").append(WebSearch.system())
                    if (on(LocalTools.WEATHER)) append("\n").append(LocalTools.weatherRule(Memory.userCall))
                    if (native) append("\n").append("你这会儿能直接上网查（用的是你自己带的搜索）：问到新闻、价格、谁现在是什么职位这类会变的事，先查再说；查到的照实说，拿不准的说拿不准。")
                    if (recall) append("\n").append(Recall.system())
                    if (folded != null) append("\n").append(Fold.system())
                    if (novels.isNotEmpty()) append("\n").append(Novel.system(novels))
                    if (mcp.isNotEmpty()) append("\n").append(Mcp.system())
                }
                val stepNudge = Steps.Nudge()
                // 他明说让她记、她答应了却没写：收尾前核对一次（NoteNudge）。群里被拉进来的那位也一样
                val noteNudge = NoteNudge(who.noteOn && Claims.asksNote(question), if (MemK.legacy) Memory.REMEMBER else "${MemK.UPDATE}（他的事）或 ${Memory.WRITE}（你自己的事）")
                var searchedOnce = false
                // 项目里的对话：自定义指令和文字资料接在最后（每轮一样，能缓存）
                // 群聊：告诉她还有谁在、别人的话在对话里长什么样（每轮一样，能缓存）
                val here = Groups.members(conv0)
                val groupNote = if (!grouped) "" else GroupTalk.system(
                    Memory.userCall,
                    here.filter { it.id != who.id }.map { it.name.trim() }.filter { it.isNotEmpty() },
                    history.filter { it.role == "assistant" }.map { GroupTalk.speaker(it, hostId) }.distinct()
                        .filter { id -> id != who.id && here.none { it.id == id } }.map { Groups.nameOf(it, cur) }.filter { it.isNotEmpty() },
                )
                val sysBase = AssistantExt.fillVars(Prompt.system(who, model0), AssistantExt.placeholders(who, model0, null)) + Projects.system(this@ChatState.project ?: Projects.of(cur)) + groupNote + (if (Talk.open) Talk.RULE else "") +
                    // ＋ › 指令注入：勾上的卡片追加在系统提示词末尾（Kelivo injectInstructionPrompts）
                    Injections.prompt(who, cur).let { if (it.isEmpty()) "" else "\n\n$it" }
                // 照 Kelivo：发出去的每条先过「仅替换」正则；你的话套聊天内容模板、末尾追加时间；最前面放预设对话；再按世界书放条目
                val shaped = sent0.map { m ->
                    if (m.role == "user") {
                        var t = AssistantExt.applyRegex(ax, m.text, false, AssistantExt.Target.SEND)
                        t = AssistantExt.applyTemplate(ax.template, "user", t, m.at)
                        if (m.at > 0) t = t + "\n\n" + AssistantExt.timeTag(m.at)
                        m.copy(text = t)
                    } else if (m.role == "assistant") m.copy(text = AssistantExt.applyRegex(ax, m.text, true, AssistantExt.Target.SEND)) else m
                }
                val heard = Greet.opened(if (grouped) GroupTalk.view(shaped, who.id, hostId, { t -> ToolText.clean(t) }) { id -> Groups.nameOf(id, cur) } else shaped, sent0.firstOrNull() == history.firstOrNull(), Memory.userCall)
                val woven = Entries.weave(who, heard, (Lessons.aside(shownLessons, slips) + Fold.note(conv0).let { if (it.isEmpty()) "" else "\n$it" }).trim())
                val withPresets = ax.presets.map { ChatMsg(it.role, it.text, at = woven.firstOrNull()?.at ?: System.currentTimeMillis()) } + woven
                val lore = WorldBooks.inject(who, cur, sysBase, withPresets, ax.perConvInject)
                val sys0 = lore.system
                sentEst = CtxWin.est(lore.history) + CtxWin.est(sys0) + CtxWin.est(extra)
                val held = StringBuilder()
                // 群聊：开头还可能是「（不出声）」时先扣着不显示（GroupTalk.Gate）；只剩她一位时没有不出声这回事
                val gate = if (grouped && here.size > 1) GroupTalk.Gate() else null
                ChatApi.stream(
                    p, c, model0, sys0, lore.history, effort,
                    onThink = { thinkText += it; thinking = true; val t = System.currentTimeMillis(); if (thinkAt == 0L) thinkAt = t; thinkEnd = t },
                    onRoundEnd = {
                        if (thinkText.length > (liveSteps.lastOrNull { it.name == THINK_ROUND_END }?.at ?: 0))
                            liveSteps.add(ToolStep(thinkText.length, THINK_ROUND_END, ""))
                        checkpoint()
                    },
                    tools = if (specs.isNotEmpty()) Tools(
                        specs,
                        { n, a ->
                            val idx = liveSteps.size
                            liveSteps.add(ToolStep(thinkText.length, n, Trail.liveTitle(n), Trail.detail(n, a), done = false))
                            // 这次调用最后落在思考过程的哪一行：一般就是 idx；PeerMem 会先把「申请」「写新的一套」定成单独一行，再接一行新的（-1 = 那一行已经定好，收尾时不再改）
                            var row = idx
                            var made = n != Works.MAKE && n != Works.EDIT
                            if (!made && workDraft == null) workDraft = WorkDraft(partial.length, n, 0, WorkDraft.title(n, a.toString()))
                            when (n) { Works.MAKE, Works.EDIT, WorkJobs.START, SentFiles.TOOL -> happened += "work"; SentPics.TOOL -> happened += "photo"; Materials.LOOK -> happened += "photo"; WebSearch.TOOL -> happened += "web" }
                            var halfKey: String? = null
                            try {
                            halfKey = Steps.begin(cur, n, a)
                            val out = if (n == Steps.TOOL) Steps.run(cur, a).also { r ->
                                stepNudge.touched = true
                                if (!r.failed && idx < liveSteps.size) liveSteps[idx] = liveSteps[idx].copy(detail = Steps.encode(a))
                            }
                            else if (n == Memory.REMEMBER || n == Memory.FORGET || n == Memory.READ || n == Memory.WRITE) Memory.runTool(who, n, a, cur.orEmpty(), convTitle0)
                            else if (MemK.isTool(n)) MemK.runTool(who, n, a)
                            else if (n == Fold.LOOK) Fold.look(store0, cur, a)
                            else if (n == Recall.TOOL) Recall.run(store0, cur, a.optString("query"))
                            else if (n == Recall.OPEN) Recall.open(store0, a)
                            else if (n == WebSearch.TOOL) WebSearch.run(a.optString("query"))
                            else if (n in MotionTools.names) {
                                val out = motion.run(n, a)
                                made = !out.failed
                                if (idx < liveSteps.size) liveSteps[idx] = liveSteps[idx].copy(detail = out.text)
                                out
                            }
                            else if (n == VideoParse.TOOL || n == VideoParse.SAVE) VideoParse.run(n, a) { l -> if (messages.none { l in it.clips } && l !in pendingClips) pendingClips.add(l) }
                            else if (n == PanTools.OPEN || n == PanTools.GET) PanTools.run(n, a) { l -> if (messages.none { l in it.clips } && l !in pendingClips) pendingClips.add(l) }
                            else if (n == WhaleTools.ACT) WhaleTools.run(a)
                            // 找书下书（BookTools.kt）：卡片插在她动手时写到的地方；进度写在这一行上（从后台线程来，切回主线程再改）
                            else if (n in BookTools.names) BookTools.run(n, a, { ref -> pendingWorks.add(ref); pendingWorkAt.add(partial.length) }) { d ->
                                android.os.Handler(android.os.Looper.getMainLooper()).post { if (idx < liveSteps.size) liveSteps[idx] = liveSteps[idx].copy(detail = d) }
                            }
                            else if (n in ClockTools.names) ClockTools.run(n, a, who.id) { l -> RingData.parse(l)?.id?.let { x -> pendingClips.removeAll { q -> RingData.isRef(q) && RingData.parse(q)?.id == x } }; if (l !in pendingClips) pendingClips.add(l) }
                            else if (n == CookTools.TOOL) CookTools.run(a, who.id) { l -> pendingClips.removeAll(CookData::isRef); pendingClips.add(l) }
                            else if (n == Materials.OPEN || n == Materials.LOOK) Materials.run(n, a, Attach.vision(p.id, model0))
                            else if (n == Skills.OPEN || n == Skills.FIND || n == Skills.LEARN) Skills.run(n, a)
                            else if (n == Pacts.SET || n == Pacts.DROP) Pacts.run(n, a, who) { ref -> pendingWorks.add(ref); pendingWorkAt.add(partial.length) }
                            else if (n == WbTools.WRITE) WbTools.run(a, who, cur) { ref -> pendingWorks.add(ref); pendingWorkAt.add(partial.length) }
                            else if (n == SentFiles.TOOL) SentFiles.run(a, photos()) { ref -> pendingWorks.add(ref); pendingWorkAt.add(partial.length) }
                            else if (n == SentPics.TOOL) SentPics.run(a, photos()) { r -> if (r !in pendingImgs) pendingImgs.add(r) }
                            else if (n == "get_work_status") WorkJobs.status(a, cur, history.flatMap { it.works })
                            else if (n == WorkJobs.STOP) WorkJobs.stopTool(a, cur)
                            else if (n == WorkJobs.RESUME) WorkJobs.resumeTool(a, this@ChatState, store)
                            else if (n == WorkJobs.START) WorkJobs.start(a, this@ChatState, store, who.id, history) { ref ->
                                pendingWorks.add(ref)
                                pendingWorkAt.add(partial.length)
                                if (idx < liveSteps.size) {
                                    liveSteps[idx] = liveSteps[idx].copy(detail = ref)
                                }
                            }
                            else if (n == Works.MAKE || n == Works.READ || n == Works.EDIT) Works.run(n, a, who.id) { id -> made = true; if (id !in pendingWorks) { pendingWorks.add(id); pendingWorkAt.add(workDraft?.at ?: partial.length) } }
                            else if (n in WebHand.names) WebHand.run(n, a)
                            else if (n in LocalTools.names) LocalTools.run(n, a) { ref -> pendingClips.removeAll(Wx::isRef); pendingClips.add(ref) }
                            else if (n in AdbTools.names) AdbTools.run(n, a) { ref -> pendingWorks.add(ref); pendingWorkAt.add(partial.length) }
                            else if (n in PhoneTools.names) PhoneTools.run(n, a, Attach.vision(p.id, model0))
                            else if (n in SbxTools.names) SbxTools.run(n, a, cur, history.filter { it.role == "user" }.flatMap { it.files }, Attach.vision(p.id, model0)) { d ->
                                if (idx < liveSteps.size) liveSteps[idx] = liveSteps[idx].copy(detail = d)
                            }
                            else if (n in PeerMem.tools) PeerMem.run(who, n, a, cur, PeerMem.Rows(
                                { t, d -> if (row in liveSteps.indices) liveSteps[row] = liveSteps[row].copy(title = t ?: liveSteps[row].title, detail = d) },
                                { name, title, d, more ->
                                    if (row in liveSteps.indices) liveSteps[row] = liveSteps[row].copy(name = name, title = title, detail = d, done = true)
                                    if (more) { row = liveSteps.size; liveSteps.add(ToolStep(thinkText.length, n, Trail.liveTitle(n), "", done = false)) } else row = -1
                                },
                            ))
                            else if (Mcp.owns(n)) Mcp.run(n, a)
                            else if (n in Novel.names) Novel.run(a, novels)
                            else ToolOut("没有这个工具：$n", failed = true)
                            made = !out.failed && made
                            if (!out.failed) noteNudge.did(n)
                            // 有了结果（成没成都知道了）：划掉「做到一半」那笔
                            Steps.end(cur, halfKey)
                            out
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                made = false
                                throw e
                            } catch (e: Exception) {
                                made = false
                                // 工具自己出错不拖垮整轮：告诉她没成，她可以重来或如实说
                                if (n == WebSearch.TOOL) slips += Lessons.WEB
                                ToolOut("没做成：" + (e.message ?: e.javaClass.simpleName).take(160) +
                                    if (halfKey != null) "。这一下可能已经做了一部分，先看看实际状态，别直接再做一遍。" else "", failed = true)
                            } finally {
                                // 没做成的作品如实标出来，不显示「做好了」
                                val t = if (made) Trail.doneTitle(n, a) else Trail.failTitle(n, a)
                                if (!made && n !in MotionTools.names && n != Steps.TOOL) slips += Lessons.WORK
                                if (row in liveSteps.indices) liveSteps[row] = liveSteps[row].copy(title = t, done = true, detail = if (n == Recall.OPEN) Recall.lastOpen.ifEmpty { liveSteps[row].detail } else liveSteps[row].detail)
                                if (n == Works.MAKE || n == Works.EDIT) workDraft = null
                                checkpoint()
                            }
                        },
                        { },
                        inbox = { takeQueue() },
                        beforeFinish = {
                            stepNudge.beforeFinish(cur, queue.isNotEmpty()) ?: noteNudge.beforeFinish(partial + held)
                        },
                        imageHistoryBatches = if (videoRefs.isEmpty()) 0 else 3,
                        onDraft = { n, len, head -> val d = workDraft; workDraft = WorkDraft(d?.at ?: partial.length, n, len, WorkDraft.title(n, head) ?: d?.title) },
                    ) else null,
                    fallback = if (specs.isNotEmpty()) ({
                        listOfNotNull(
                            if (recall) Recall.context(store0, cur).takeIf { it.isNotEmpty() } else null,
                        ).joinToString("\n\n")
                    }) else null,
                    toolNote = extra,
                    // 真查了（usage 里有 x_tools）：时间线记一步，一轮只记一次
                    search = if (native) ({
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            if (!searchedOnce) {
                                searchedOnce = true; happened += "web"
                                liveSteps.add(ToolStep(thinkText.length, QwenSearch.STEP, Trail.doneTitle(QwenSearch.STEP, org.json.JSONObject())))
                            }
                        }
                    }) else null,
                ) { val s = gate?.feed(it) ?: it; if (ax.stream) partial += s else held.append(s); thinking = false }
                quiet = gate?.quiet == true && pendingWorks.isEmpty() && pendingClips.isEmpty()
                // 不是不出声、但还扣着的那一两个字：放出来
                gate?.rest()?.let { held.append(it) }
                // 流式输出关着（Kelivo）：回完了一次放出来
                if (held.isNotEmpty()) partial += held.toString()
                streamDone = true
                // 等书写追上再收尾（切到后台没有画面推进书写，直接写完）
                while (shown < partial.length) { if (!Notify.foreground || !onScreen) shown = partial.length.toFloat(); kotlinx.coroutines.delay(32) }
                if (quiet) {
                    // 她决定这一句不出声：不留消息，也不算出错。名字那一行至少露够 640ms，再淡掉 160ms（ChatScreen 里画），然后轮到下一位（照原型）
                    if (Notify.foreground && onScreen) {
                        val shownFor = System.currentTimeMillis() - replyAt
                        if (shownFor < 640) kotlinx.coroutines.delay(640 - shownFor)
                        hushing = true
                        kotlinx.coroutines.delay(180)
                    }
                    kept?.let { messages.add(it) }
                } else if (partial.isNotBlank() || pendingWorks.isNotEmpty() || pendingClips.isNotEmpty()) {
                    messages.add(replyMsg(partial.trim()))
                    Pacts.clearMissed(who.id)
                    // 记忆：不是每句都记，等这段聊停了再整段回想（换对话时马上回想上一段）
                    val cid = convId.orEmpty()
                    val title = this@ChatState.history.get(convId)?.title ?: firstSentence(question, 18)
                    // 助理设置 › 记忆：自动整理记忆关着就不回看；整理频率 = 攒够几轮就马上回看（照 Kelivo）
                    val mx = AssistantExt.of(who)
                    // 照 Kelivo 的记忆（MemK.kt）：守门 → 提取 → 去重，外加会话摘要，记的是你的偏好和基本情况；「使用旧版记忆」开着时不跑
                    // 群聊各记各的：每位只回看你的话和她自己的话；客人的整理进度另记（MemK.after 的 guest），旧版回想只跟这段对话自己的那位
                    val guest = grouped && who.id != hostId
                    val hers = if (grouped) messages.filter { it.role == "user" || GroupTalk.speaker(it, hostId) == who.id } else messages.toList()
                    if (!MemK.legacy) MemK.after(who, this@ChatState.history, cid, hers, guest)
                    // 她自己的那一本（三层记忆里聊过的、答应的、了解的；旧版记忆里是整本）：两边都等这段聊停了再回看
                    if (mx.autoOrganize && !guest) Reflect.later(cid, hers, mx.organizeEvery) { w -> Reflect.run(who, w, cid, title) }
                    // 前情：这轮发出去的快到窗口的 75% 了，后台整理（供应商回了用量就按它，顺手校准估算）
                    val real = ChatApi.firstInput
                    if (real > 0) CtxWin.calibrate(p.id, model0, real, sentEst)
                    Fold.check(this@ChatState.history, convId, p.id, model0, if (real > 0) real else CtxWin.tokens(p.id, model0, sentEst))
                    // 做事经验：想起过的这一轮算不算用上；出了岔子就请帮手给她记一句，挂在这条回复下面
                    slips += ChatApi.slips
                    Lessons.settle(who, shownLessons, slips, happened)
                    if (slips.isNotEmpty() && who.lessonsOn && who.noteOn) {
                        val win = messages.toList(); val at = win.last().at; val s = slips.toSet()
                        scope.launch { Lessons.learn(who, store, win, s, pv, cid, title)?.let { m -> attachLesson(cid, at, m.id) } }
                    }
                } else {
                    error = "没有收到回复，换个模型再试"
                    if (grouped) turnDiag = groupDiag(who, c.name, model0, "回答是空的", "供应商回了，但一个字也没有")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 她已经决定不出声、正在淡掉时被停下：照样不留消息
                if (!quiet && (partial.isNotBlank() || thinkText.isNotBlank() || liveSteps.isNotEmpty() || pendingWorks.isNotEmpty() || pendingClips.isNotEmpty()))
                    messages.add(replyMsg(partial.trim()).copy(interrupted = !userStopped))
                throw e
            } catch (e: ContextFull) {
                // 太长了被拒：记下这个模型的窗口，收尾后整理前情、再发一遍（finally 里）
                if (partial.isNotBlank() || pendingWorks.isNotEmpty() || pendingClips.isNotEmpty()) messages.add(replyMsg(partial.trim()))
                CtxWin.full(p.id, model0, e.limit, CtxWin.tokens(p.id, model0, sentEst))
                tooLong = true
            } catch (e: Exception) {
                if (partial.isNotBlank() || thinkText.isNotBlank() || liveSteps.isNotEmpty() || pendingWorks.isNotEmpty() || pendingClips.isNotEmpty())
                    messages.add(replyMsg(partial.trim()).copy(interrupted = true))
                error = ReplyRuntime.failureHint().ifBlank { e.message ?: "出错了" }
                if (grouped) turnDiag = groupDiag(who, c.name, model0, if (partial.isNotBlank()) "回答写到一半断了" else "请求发出去了，没收到回答", e.javaClass.simpleName + "：" + e.message.orEmpty())
                ReplyRuntime.note("turn_failed ${e.javaClass.simpleName}")
            } finally {
                checkpoints.cancel()
                // 这一轮操作过手机：收悬浮条，人还在别的应用里就回来看结果
                PhoneTools.endTurn()
                val stopped = job?.isCancelled == true
                slips.clear(); shownLessons = emptyList()
                partial = ""; shown = 0f; busy = false; thinking = false; thinkText = ""; pendingImgs.clear(); pendingWorks.clear(); pendingWorkAt.clear(); workDraft = null; pendingClips.clear(); liveSteps.clear(); hushing = false
                persist()
                Notify.stopLive(live)
                ReplyRuntime.note("turn_finished stopped=$stopped failed=${error != null}")
                if (!stopped) {
                    val err = error
                    val r = messages.lastOrNull()?.takeIf { it.role == "assistant" && it.at >= roundAt }
                    val seen = Notify.foreground && onScreen
                    if (err != null) Notify.failed(convId, this@ChatState.history, err, seen)
                    else if (r != null) Notify.replied(convId, this@ChatState.history, mine, Notify.preview(r), seen)
                }
                // 太长了被拒：整理前情后再发这一句（同一句只重发一次）；关着前情就请他开新对话
                if (tooLong && !stopped) {
                    val id = convId
                    if (id != null && Memory.active.foldOn && overflowAt != messages.size) {
                        overflowAt = messages.size
                        scope.launch {
                            if (Fold.run(this@ChatState.history, id, true)) {
                                // 群聊：是谁这一轮太长就还是她重发（后面排着的照旧接着轮）；她已经写了一截的不重发
                                val last = messages.lastOrNull()
                                val again = if (Groups.multi(id)) member(turnWho) else null
                                val waiting = last?.role == "user" || (again != null && last != null && last.role == "assistant" && GroupTalk.speaker(last, convHost()) != again.id)
                                if (convId == id && !busy && waiting) { if (again != null) ask(store, again) else begin(store) }
                            }
                            else if (convId == id) error = "这段聊天太长了，前面没整理成：" + MemModel.lastError.ifBlank { "整理用的模型没回应" }
                        }
                    } else error = if (Memory.active.foldOn) "这段聊天太长了，开个新对话接着聊吧" else "这段聊天太长了。开个新对话，或者在记忆页打开前情"
                }
                // 语音续句：停下是为了把两截拼成一句重问
                val amendTo = amendAfterStop; amendAfterStop = null
                if (amendTo != null) scope.launch { applyAmend(amendTo, store) }
                // 这轮结束还有排着的话：接着发（你自己点停止的不发，出错的也不发，留着等你）
                val go = amendTo == null && !tooLong && (sendNowAfterStop || (!stopped && error == null))
                sendNowAfterStop = false
                // 群聊：这位说完了，轮到下一位（中途被请出去的跳过）。你点了停止就不往下轮；出了错、太长了先留着，等重试
                if (stopped || amendTo != null) roster.clear()
                var next: Persona? = null
                if (!stopped && error == null && !tooLong && amendTo == null) while (next == null && roster.isNotEmpty()) next = member(roster.removeFirst())
                val turn = next
                // 直接接上，中间不留「没在回答」的一拍：留了，这一拍里切走对话，后面几位就不说了
                if (turn != null) ask(store, turn)
                else if (go && queue.isNotEmpty()) scope.launch { flushQueue(scope, store) }
                else if (!onScreen) Chats.finished(this@ChatState)
            }
        }
    }

    fun stop() { userStopped = true; roster.clear(); job?.cancel() }

    /** 语音续句：等这轮停完再拼（null = 没有） */
    private var amendAfterStop: String? = null

    /**
     * 语音续句：上一句是你 10 秒内刚说的、她还没开口，就把这句拼到上一句后面、她写了一半的作废、重问一次。
     * 不合适（太久了、中间有别的话、在编辑重发）返回 false，照常发。
     */
    fun amend(extra: String, store: AssistantStore): Boolean {
        val i = messages.indexOfLast { it.role == "user" }
        if (i < 0 || editing >= 0 || queue.isNotEmpty()) return false
        val u = messages[i]
        if (System.currentTimeMillis() - u.at > 10_000 || u.files.isNotEmpty()) return false
        val merged = Talk.join(u.text, extra)
        if (busy) { amendAfterStop = merged; stop(); return true }
        applyAmend(merged, store)
        return true
    }

    /**
     * 语音对话里说的一句（照 OpenAI Realtime / Pipecat：语音里不排队）：
     * - 上一条是你的、她还没回（在想，或出错了）→ 拼进那一条重问；和那条重复（等不到回你又说了一遍）就不拼、也不重来；
     * - 她已经在回（写着或读着）→ 停下（写好的留着），马上发这句；
     * - 否则照常发。返回给断句浮窗看的一句话。
     */
    fun voiceSay(text: String, scope: CoroutineScope, store: AssistantStore): String {
        val i = messages.indexOfLast { it.role == "user" }
        val u = messages.getOrNull(i)
        val waiting = u != null && i == messages.lastIndex && editing < 0 && u.files.isEmpty() && queue.isEmpty() && partial.isBlank() &&
            (busy || error != null) && System.currentTimeMillis() - u.at < 60_000
        if (waiting && u != null) {
            fun core(t: String) = t.filter { it.isLetterOrDigit() }
            if (core(u.text).contains(core(text))) { if (!busy) { error = null; begin(store) }; return "和上一句重复，接着等她" }
            val merged = Talk.join(u.text, text)
            if (busy) { amendAfterStop = merged; stop() } else applyAmend(merged, store)
            return "她还没回：拼到上一句，重问"
        }
        if (busy) { queue.add(text); sendNowAfterStop = true; stop(); return "她在回：停下，马上发" }
        draft = text
        return if (send(scope, store) >= 0) "新的一条" else "没发出去"
    }

    private fun applyAmend(merged: String, store: AssistantStore) {
        val i = messages.indexOfLast { it.role == "user" }
        if (i < 0) return
        while (messages.size > i + 1) messages.removeAt(messages.lastIndex)
        messages[i] = messages[i].copy(text = merged)
        error = null
        persist()
        begin(store)
    }

    /** Immutable snapshot, independent of animation position; saving must not reset think timing. */
    fun checkpoint() {
        if (!busy || convId == null) return
        val key = "${messages.size}:${partial.length}:${thinkText.length}:${liveSteps.hashCode()}:${pendingWorks.hashCode()}:${pendingClips.hashCode()}:${pendingImgs.hashCode()}"
        if (key == checkpointKey) return
        checkpointKey = key
        val text = partial.trim()
        val lead = partial.length - partial.trimStart().length
        val pending = ChatMsg("assistant", text, thinkText, pendingImgs.toList(), at = replyAt,
            works = pendingWorks.toList(), steps = liveSteps.toList(), clips = pendingClips.toList(),
            workAt = pendingWorkAt.map { (it - lead).coerceIn(0, text.length) }, pid = turnPid,
            thinkMs = if (thinkAt > 0) (thinkEnd - thinkAt).coerceAtLeast(0) else 0, interrupted = true, by = if (Groups.multi(convId)) turnWho else "")
        history.save(convId, messages.toList() + pending)
    }

    /** 「立即发送」：她在做就先停下（写好的留着），然后马上发。 */
    fun sendNow(scope: CoroutineScope, store: AssistantStore) {
        if (busy) { sendNowAfterStop = true; stop() } else flushQueue(scope, store)
    }

    /** 把排着的几句合成一条发出去。 */
    private fun flushQueue(scope: CoroutineScope, store: AssistantStore) {
        if (queue.isEmpty() || busy || full) return
        val text = queue.joinToString("\n"); queue.clear()
        error = null; needsSetup = false
        messages.add(ChatMsg("user", text))
        persist(); sent++
        begin(store)
    }

    /** 做完一步工具时收排着的话：这一段先收成一条回复，你的话进对话，她接着做。 */
    private fun takeQueue(): String? {
        if (queue.isEmpty()) return null
        val q = queue.joinToString("\n"); queue.clear()
        if (partial.isNotBlank() || pendingWorks.isNotEmpty() || pendingClips.isNotEmpty() || thinkText.isNotBlank() || liveSteps.isNotEmpty())
            messages.add(replyMsg(partial.trim()))
        messages.add(ChatMsg("user", q))
        partial = ""; shown = 0f; thinkText = ""; liveSteps.clear(); pendingImgs.clear(); pendingWorks.clear(); pendingWorkAt.clear(); workDraft = null; pendingClips.clear()
        replyAt = System.currentTimeMillis(); checkpointKey = ""
        persist(); sent++
        return q
    }

    /** 存进消息的工具步骤：中途停下的也算用过。 */
    /** 后台写好了一件（WorkJobs）：把占位的引用换成真的作品 id，存回那段对话。 */
    fun swapWork(conv: String?, from: String, to: String) {
        val i = pendingWorks.indexOf(from); if (i >= 0) pendingWorks[i] = to
        fun fix(m: ChatMsg) = if (from in m.works) m.copy(works = m.works.map { if (it == from) to else it }) else m
        if (messages.any { from in it.works }) {
            messages.indices.forEach { k -> messages[k] = fix(messages[k]) }
            persist()
        } else if (conv != null && conv != convId) history.get(conv)?.let { c -> if (c.msgs.any { from in it.works }) history.save(conv, c.msgs.map(::fix)) }
    }

    /** 她记下了一条做事经验：挂到那条回复上（换了对话也找得到）。 */
    private fun attachLesson(conv: String, msgAt: Long, id: String) {
        fun fix(m: ChatMsg) = if (m.role == "assistant" && m.at == msgAt) m.copy(lesson = id) else m
        if (messages.any { it.role == "assistant" && it.at == msgAt }) {
            messages.indices.forEach { k -> messages[k] = fix(messages[k]) }
            persist()
        } else if (conv.isNotEmpty() && conv != convId) history.get(conv)?.let { c -> history.save(conv, c.msgs.map(::fix)) }
    }

    /** 收成一条她的回复：卡的位置换算到去掉开头空白后的正文里。 */
    private fun replyMsg(text: String): ChatMsg {
        landed = messages.size
        // 群聊：记上是谁说的；她学着对话里的样子在开头写了「自己的名字：」就去掉
        val multi = Groups.multi(convId)
        val her = Memory.get(turnWho) ?: Memory.active
        val body = if (multi) GroupTalk.unname(text, her.name) else text
        val lead = partial.length - partial.trimStart().length + (text.length - body.length)
        // 正则替换里「改存下来的」那种（不勾仅视觉、仅替换）：存之前先换掉（Kelivo persist）
        return ChatMsg("assistant", AssistantExt.applyRegex(AssistantExt.of(her), body, true, AssistantExt.Target.PERSIST), thinkText, pendingImgs.filter { SentPics.fail(it) == null }, works = pendingWorks.toList(), steps = doneSteps(), clips = pendingClips.toList(),
            workAt = pendingWorkAt.map { (it - lead).coerceIn(0, body.length) }, pid = turnPid,
            thinkMs = if (thinkAt > 0L) (thinkEnd - thinkAt).coerceAtLeast(0L) else 0L, by = if (multi) her.id else "").also { thinkAt = 0L; thinkEnd = 0L }
    }

    private fun doneSteps() = liveSteps.map { if (it.done) it else it.copy(title = it.title.removePrefix("正在"), done = true) }

    /** 每帧推进一点书写进度。dt 单位秒。 */
    fun step(dt: Float) {
        val backlog = partial.length - shown
        if (backlog <= 0f) return
        val fast = streamDone
        val rate = max(if (fast) 90f else 26f, backlog / (if (fast) .35f else .9f))
        shown = min(partial.length.toFloat(), shown + rate * dt)
    }
}

/**
 * 底部导航“聊天”页。没有消息时：正中一颗浮光四角星 + 斜体问候 + 一道短暖线。
 * 有消息后：你发的消息会滑到屏幕上方，回复在下面慢慢写出来，屏幕不跟着滚，由你来滑。
 */
@Composable
fun ChatPage(
    compact: Boolean,
    tiny: Boolean,
    width: Dp,
    blur: Dp,
    hour: Int,
    store: AssistantStore,
    chat: ChatState,
    onMine: () -> Unit,
    onSetup: () -> Unit,
    /** 侧栏「管理助理」：去「我的 → 助理」。 */
    onAssistants: () -> Unit = onMine,
) {
    // 新版外壳（Shell.kt）：对话在内容卡里，离卡边 16dp
    val side = if (compact) 16.dp else (width * .052f)
    // 宽屏（Fold 展开、平板）：标签栏换成最左边一列，整页和侧栏都从它右边开始
    val wide = width >= 600.dp
    if (Shell.wide != wide) Shell.wide = wide
    val rail = if (wide) Shell.RailW else 0.dp
    val scope = rememberCoroutineScope()
    val title = Memory.active.name
    LaunchedEffect(Memory.activeId) { chat.followPersona() }
    NotifyHooks(chat, store, scope)
    // 群聊（Groups.kt）：输入框里写着这句话会发给哪几位；「拉进助理」的勾选单收起时把进出定下来
    val toTitle = Groups.members(chat.convId?.let { chat.history.get(it) }).takeIf { it.size > 1 }?.joinToString("、") { it.name.trim() } ?: title
    GroupSheetHook()
    val subtitle = "${Memory.active.name} · ${store.config(store.activeProvider).name} · ${store.activeModel}"

    // 书写节奏：有积压时每帧推进
    LaunchedEffect(chat) {
        while (true) {
            snapshotFlow { chat.partial.length > chat.shown }.first { it }
            var last = 0L
            while (chat.partial.length > chat.shown) {
                withFrameNanos { t ->
                    val dt = if (last == 0L) 1f / 60 else ((t - last) / 1e9f).coerceAtMost(.1f)
                    last = t
                    chat.step(dt)
                }
            }
        }
    }

    var picker by remember { mutableStateOf(false) }
    val attach = rememberAttachPick(chat)
    AttachLook.store = store
    val flight = remember { SendFlight() }
    // ＋ 的工具面板（ChatTools.kt）：返回键收起；被点暗处、下拖收起时 ＋ 转回来；面板里要提示的一句接到底部提示
    androidx.activity.compose.BackHandler(enabled = ChatSheets.sheet.shown) { ChatSheets.sheet.close() }
    LaunchedEffect(ChatSheets.sheet.shown) { if (!ChatSheets.sheet.shown) { kotlinx.coroutines.delay(320); ChatTools.sync() } }
    /** 正在看哪条消息的思考：-1 = 正在进行的这一轮。 */
    var thinkOf by remember { mutableIntStateOf(-1) }
    var thinkOpen by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    // 正在全屏看的作品
    var workOpen by remember { mutableStateOf<String?>(null) }
    // 侧栏「画板」：计划、安排、日程
    // 长按菜单、选择文字、小提示
    var press by remember { mutableStateOf<MsgPress?>(null) }
    var selectText by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ChatTools.toast) { ChatTools.toast?.let { toast = it; ChatTools.toast = null } }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    androidx.activity.compose.BackHandler(enabled = thinkOpen) { thinkOpen = false }
    androidx.activity.compose.BackHandler(enabled = picker) { picker = false }
    // 左侧菜单：从左边滑出，盖在聊天页上面（聊天页不动，只压暗）；点右边露出的部分收回，也能横着拖开、拖回
    var menu by remember { mutableStateOf(false) }
    val dressing = Whale.dressing
    var editFly by remember { mutableStateOf<Pair<String, androidx.compose.ui.geometry.Rect>?>(null) }
    var flyHost by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    // 底部标签（Shell.kt）：在项目 / 沙箱 / 作品页按返回，回到对话；换到别的页时收键盘
    androidx.activity.compose.BackHandler(enabled = Shell.tab != Shell.CHAT) { Shell.tab = Shell.CHAT }
    // 顶栏的搜索开着：返回先收搜索
    androidx.activity.compose.BackHandler(enabled = Shell.search) { Shell.search = false }
    val focusOwner = androidx.compose.ui.platform.LocalFocusManager.current
    val softKeys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Shell.tab) { if (Shell.tab != Shell.CHAT) { focusOwner.clearFocus(); softKeys?.hide() } }
    val tabA by animateFloatAsState(if (Shell.chatShown) 1f else 0f, if (Shell.chatShown) tween(200, 40, Curves.standard) else tween(120, easing = Curves.accel), label = "tabA")
    val scrubA by animateFloatAsState(if (Shell.scrub) .12f else 1f, tween(200, easing = Curves.standard), label = "scrubA")
    androidx.activity.compose.BackHandler(enabled = menu && !dressing) { menu = false }
    LaunchedEffect(Projects.chatTick) { if (Projects.chatTick > 0) menu = false }
    // 侧栏收起：铺满整屏的「全部对话 / 搜索」跟着收回；它开着时侧栏放宽到整屏（soft 弹簧，和侧栏开合同一条）
    LaunchedEffect(menu) { if (!menu) SideAll.open = false }
    LaunchedEffect(Shell.menuTick) { if (Shell.menuTick > 0) menu = true }
    val sideWide by animateFloatAsState(if (menu && SideAll.open) 1f else 0f, androidx.compose.animation.core.spring(dampingRatio = .894f, stiffness = 180f), label = "sideWide")
    LaunchedEffect(dressing) { if (dressing) menu = false }
    // 侧栏跟手拖（原型 18wFrtuDFDTLLPcaZ6eVHz）：拖动中的位置放 menuDrag，松手交回 menuA，用 soft 弹簧（k180 c24）接着手指的速度走完。
    // 点按钮、返回、点遮罩也走同一条弹簧。值只在 graphicsLayer 里读，整页只在「开始露出 / 完全收起」时重组
    val menuA = remember { androidx.compose.animation.core.Animatable(0f) }
    var menuDrag by remember { mutableStateOf<Float?>(null) }
    var menuFling by remember { mutableStateOf(0f) }
    var menuSettle by remember { mutableIntStateOf(0) }
    fun menuP() = menuDrag ?: menuA.value
    LaunchedEffect(menu, dressing, menuSettle) {
        if (dressing) { menuDrag = null; menuA.snapTo(0f); return@LaunchedEffect }
        menuDrag?.let { menuA.snapTo(it); menuDrag = null }
        val v = menuFling
        menuFling = 0f
        menuA.animateTo(if (menu) 1f else 0f, androidx.compose.animation.core.spring(dampingRatio = .894f, stiffness = 180f), v)
    }
    // 换装面板入场的同一帧移除侧栏及遮罩，不等侧栏动画结束。
    val menuVisible by remember { derivedStateOf { (menuDrag ?: menuA.value) > 0f } }
    val menuOn = !dressing && menuVisible
    // 换助理的长胶囊开合（AssistantPill）：侧栏一收它也收；完全收起时直接归零，下次拉开是收着的
    LaunchedEffect(menu) { if (!menu) SideRail.open = false }
    LaunchedEffect(menuOn, SideRail.open) {
        if (menuOn) SideRail.settle() else { SideRail.open = false; SideRail.k.snapTo(0f) }
    }
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val imeOpen by remember(density) { derivedStateOf { ime.getBottom(density) > 0 } }
    // 内置浏览器里「让她看看这页」：写进输入框
    androidx.compose.runtime.DisposableEffect(chat) {
        InBrowser.ask = { t -> if (chat.busy) chat.draft = t else { chat.draft = t }; chat.focusTick++ }
        // 长条上「让她看看」：直接发出去（她在忙就排队）
        ClipLink.ask = { t -> chat.draft = t; val n = chat.send(scope, store); if (n >= 0) scope.launch { flight.launch(n) } }
        onDispose { InBrowser.ask = null; ClipLink.ask = null }
    }
    // 以前在 SideEffect 里读 chat.draft：每打一个字整页重组。现在在后台跟着这些值，变了才写
    LaunchedEffect(chat) {
        snapshotFlow { Whale.dressing || menu || workOpen != null || thinkOpen || picker || press != null || viewing != null || selectText != null || chat.draft.isNotBlank() || imeOpen || ChatTools.open || chat.atts.isNotEmpty() }
            .collect { Zen.held = it }
    }
    // 鲸鱼娘让路：助理在回复、键盘开着、输入框里有字时不说自己的话；侧栏完全拉开、整页卡片打开时停帧
    LaunchedEffect(chat) { snapshotFlow { chat.busy || imeOpen || chat.draft.isNotBlank() }.collect { Whale.hold("chat", it) } }
    LaunchedEffect(Unit) { snapshotFlow { (!Whale.dressing && menuP() > .98f) || MineCard.open || !Shell.chatShown }.collect { Whale.cover(it) } }
    // 换装时输入框和对话退下去，主页标志收起
    val dressA by animateFloatAsState(if (Whale.dressing && Whale.active) 1f else 0f, tween(if (Whale.dressing) 320 else 200, easing = androidx.compose.animation.core.CubicBezierEasing(.2f, 0f, 0f, 1f)), label = "dress")
    val hello = chat.messages.isEmpty() && !chat.busy
    val bottomGap = if (compact) 22.dp else 30.dp
    // 侧栏拉开的样子（主题 → 侧边栏）：flat 原版（SideFloat.kt）、cube 方块、fold 内折。原版 56% 宽，内折 52%，方块 86%
    val sideStyle = Skin.side
    androidx.compose.runtime.SideEffect { Shell.sideDim = { if (sideStyle == "flat") 0f else .68f * menuP().coerceIn(0f, 1f) } }
    // 磨砂侧栏不透明时大概的颜色：内折时补卡片最底下磨砂画不到的那一条
    val sidePanel = if (sideStyle == "flat") SideFloat.fill else Skin.panel
    val foldBase = Skin.panel.compositeOver(Skin.page)
    // 原版在宽屏（折叠屏展开）时：侧栏从屏幕最左边铺出来，垫在左边那一列（ShellRail）底下，字从那一列右边开始排
    val sideUnder = if (sideStyle == "flat") rail else 0.dp
    val sideFrom = rail - sideUnder
    val menuW = (when (sideStyle) { "fold" -> min(width.value * .52f, 300f); "cube" -> min(width.value * .86f, 340f); else -> SideFloat.width(width.value) }).dp + sideUnder
    val menuPx = with(density) { menuW.toPx() }
    // 镜头离多远：安卓的 cameraDistance 一个单位是 72 个真实像素、不跟屏幕密度走（默认 8 才 576px，在手机上近得离谱，画面会被扯歪）。这里按屏宽的 2.75 倍算，等于原型 400 宽配 perspective 1100
    val sideCam = with(density) { width.toPx() } * 2.75f / 72f
    val flingPx = with(density) { 350.dp.toPx() }
    // 横着拖整页：关着往右拉开、开着往左收回；竖着划还是滚对话，横向滚动的块（代码等）自己先吃掉手势。别的弹层开着时不接
    // 卡里开着网页时不接（侧栏已经拉开的除外）：WebView 不会告诉外面它在竖着滚，手指稍微带点斜就把侧栏拉出来了；侧栏用菜单键开
    val webInCard = InBrowser.card && InBrowser.url != null && !InBrowser.cardHome.value && Shell.tab == Shell.SBX && Shell.web
    val menuDraggable = !(webInCard && !menu) && !Shell.search && !SideAll.open && !dressing && !picker && !thinkOpen && workOpen == null && viewing == null && press == null && selectText == null && !Talk.open && !Whale.editing
    Box(
        Modifier.fillMaxSize().background(Skin.shade(.38f))
            // 不用 draggable：它只数横向位移，竖着划带一点斜（主页没有能滚的东西来接竖划）就把侧栏拉出来。这里自己判方向：手指走出触摸距离时，横向要比竖向多一半以上才算拖侧栏，否则这一下整段不接
            .pointerInput(menuDraggable, menuPx) {
                if (!menuDraggable) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val vt = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    vt.addPosition(down.uptimeMillis, down.position)
                    var sum = androidx.compose.ui.geometry.Offset.Zero
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        // 里面的东西（对话列表、横向滚的代码块）先接了，或者手抬了：不管
                        if (!c.pressed || c.isConsumed) return@awaitEachGesture
                        vt.addPosition(c.uptimeMillis, c.position)
                        sum += c.position - c.previousPosition
                        if (sum.getDistance() > viewConfiguration.touchSlop) {
                            if (kotlin.math.abs(sum.x) <= kotlin.math.abs(sum.y) * 1.5f) return@awaitEachGesture
                            c.consume(); break
                        }
                    }
                    menuDrag = menuA.value
                    // 认定是拖侧栏之后抢在里面的东西前头拿事件，手指再带点竖向也不会同时滚对话
                    // 放在 finally：拖到一半这段手势被取消（比如弹层开了）也照样交回去落定，侧栏不会停在半路
                    try {
                        while (true) {
                            val c = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            vt.addPosition(c.uptimeMillis, c.position)
                            menuDrag = ((menuDrag ?: menuA.value) + (c.position.x - c.previousPosition.x) / menuPx).coerceIn(0f, 1f)
                            c.consume()
                        }
                    } finally {
                        val v = vt.calculateVelocity().x
                        val at = menuDrag ?: menuA.value
                        menu = if (kotlin.math.abs(v) > flingPx) v > 0f else at > .5f
                        menuFling = v / menuPx
                        menuSettle++
                    }
                }
            },
    ) {
      // 方块 / 内折：两面后面垫一层暗底，卡片的边才看得出来
      if (menuOn && sideStyle != "flat") Box(Modifier.fillMaxSize().graphicsLayer { alpha = menuP().coerceIn(0f, 1f) }.background(Skin.scrim(.68f)))
      Box(
          Modifier.fillMaxSize().padding(start = rail).then(
              // 原版：侧栏浮在上面，聊天页往后退一点
              if (sideStyle == "flat") with(SideFloat) { Modifier.sideBack { menuP() } }
              // 聊天页这一面：绕着和侧栏共用的那条棱（自己的左边）转。方块也留 14dp 的缝，侧栏贴着屏幕左边不动，缝全让给这一面。方块往后转 64°；内折朝前斜 40°，缩成一张圆角卡片，和侧栏隔一道 14dp 的缝。搜索铺满整屏时转到看不见
              else Modifier.graphicsLayer {
                  val p = menuP()
                  if (p <= .002f) return@graphicsLayer
                  val q = p.coerceIn(0f, 1f)
                  val fold = sideStyle == "fold"
                  val f = if (fold) q * (1f - sideWide) else 0f
                  transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                  cameraDistance = sideCam
                  translationX = p * (menuPx + (size.width - menuPx) * sideWide) + 14.dp.toPx() * (if (fold) f / 2 else q * (1f - sideWide))
                  rotationY = if (fold) -q * (40f + 49f * sideWide) else q * (64f + 25f * sideWide)
                  val sc = sideScale(fold, q, f)
                  scaleX = sc; scaleY = sc
                  if (f > 0f) { shape = RoundedCornerShape(28.dp * f); clip = true }
              }.then(if (menuOn && (Skin.id == Skin.DARK || Skin.id == Skin.LIGHT)) Modifier.background(Page.ground) else Modifier),
          ),
      ) {
        WhaleHooks(chat)
        SpeechHooks(chat)
        // 新版外壳（Shell.kt）：最底下是内容卡，顶栏在卡外，对话和输入框在卡里
        ShellCard(hello)
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                // 键盘收着：输入框停在标签栏上方；键盘升起：跟着键盘走，标签栏留在键盘后面
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars.add(WindowInsets(bottom = if (wide) Shell.CardGap else Shell.TabsH + 6.dp - bottomGap))))
                .padding(bottom = bottomGap, end = if (wide) Shell.CardGap else 0.dp),
        ) {
            ShellBar(hello, false, chat.convId?.let { chat.history.get(it) }, chat.project, menuEnabled = !dressing, onMenu = { menu = true }) { Chats.fresh() }
            Box(
                // 两侧留白交给里面：右边的刻度（ChatDial）要画到内容卡的边上
                Modifier.weight(1f).fillMaxWidth()
                    .onGloballyPositioned { val r = it.boundsInWindow(); Whale.room(r.top, r.bottom - if (hello) 0f else with(density) { InputUnder.toPx() }) }
                    .graphicsLayer { alpha = (1f - dressA * (if (hello) 1f else .75f)) * tabA },
                contentAlignment = Alignment.Center,
            ) {
                // 问候放在标题和输入框之间这一块：键盘升起、输入框变两行时，这块跟着变矮，问候始终在剩下空间的正中间（逐帧跟键盘走）
                if (hello) Box(Modifier.fillMaxSize().padding(horizontal = side), contentAlignment = Alignment.Center) { ChatHello(compact, store, chat) }
                if (!hello) Conversation(chat, store, compact, side, flight, onSetup = onSetup, onRetry = { chat.retry(scope, store) }, onThink = { thinkOf = it; thinkOpen = true }, onImage = { viewing = it }, onWork = { workOpen = it },
                    pressed = press?.index ?: -1, onLong = { if (!chat.busy || it.index < chat.messages.size) press = it })
                WhaleTouch()
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = if (compact) 12.dp else side).graphicsLayer { alpha = (1f - dressA) * tabA * scrubA; translationY = dressA * 24.dp.toPx() }, contentAlignment = Alignment.Center) {
                ChatInput(
                    compact, blur, toTitle, store.activeModel, store.activeProvider, store.effort(), chat, attach, flight,
                    pickerOpen = picker,
                    onPick = { picker = true },
                    onSend = {
                        val said = chat.draft
                        val n = chat.send(scope, store)
                        if (n >= 0) { Whale.sent(said); scope.launch { flight.launch(n) } }
                    },
                    onStop = { chat.stop() },
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                    under = if (hello) 0.dp else InputUnder,
                    tilted = { menuVisible },
                )
            }
        }
        // 鲸鱼娘站在对话上面（不透字）；触摸照样落到下面的对话列表，点她、拖她由 WhaleTouch 转过去。只有「位置与大小」时她自己收
        // 语音对话：她先退场（语音页暂时不放人像）；页面本身在下面 VoiceBackdrop，盖住整块屏幕
        VoiceGate(
            onText = { said, _ -> val r = chat.voiceSay(said, scope, store); if (r == "新的一条") Whale.sent(said); Talk.log(r) },
            onBarge = { Speech.stopMessages(); if (chat.busy) chat.stop() },
        )
        Whale.Stage(Modifier.fillMaxSize().graphicsLayer { alpha = tabA * (1 - Talk.shown) }.then(if (Whale.editing) Modifier.zIndex(5f) else Modifier.passTouches()))
        SendFlightLayer(flight)
        WhaleDressSheet()
        // 项目 / 沙箱 / 作品三页盖在内容卡上，标签栏在最底下；语音页、换装、摆她的位置时标签栏让开
        ShellPages(compact, chat.history, onWork = { workOpen = it }) {
            Chats.fresh()
            Chats.current?.let { it.draft = "帮我搭一块画板："; it.focusTick++ }
        }
        ShellSearchPage(chat.history)
        if (!wide && !dressing && !Talk.open && Talk.shown <= 0f && !Whale.editing) ShellTabs(Modifier.align(Alignment.BottomCenter))
        if (menuOn && sideStyle != "flat") {
            Box(
                Modifier.fillMaxSize().graphicsLayer { alpha = menuP() * .6f }.background(Skin.scrim(.68f))
                    .pointerInput(Unit) { detectTapGestures { menu = false } },
            )
        }
      }
        // 原版的压暗不能放进聊天页里：聊天页缩小了，四边会漏出一圈没压暗的
        if (menuOn && sideStyle == "flat") Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = menuP().coerceIn(0f, 1f) }.background(SideFloat.dim)
                .pointerInput(Unit) { detectTapGestures { menu = false } },
        )
        if (menuOn) {
            // 菜单本体：对话记录
            val sideLit by animateFloatAsState(if (SideRail.lit) .8f else .32f, tween(240, easing = Curves.standard), label = "sideLit")
            val glow by androidx.compose.animation.animateColorAsState(railGlow(), tween(320, easing = Curves.standard), label = "railGlow")
            Box(
                Modifier.fillMaxHeight().padding(start = sideFrom)
                    // 平时宽 menuPx；「全部对话 / 搜索」开着时放宽到整屏。宽度只在排版时读，不带着整页重组
                    .layout { m, c ->
                        val w = (menuPx + (c.maxWidth - menuPx) * sideWide).toInt().coerceIn(0, c.maxWidth)
                        val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(w, c.maxHeight))
                        layout(w, p.height) { p.place(0, 0) }
                    }
                    // 侧栏这一面：绕着自己的右边转。方块从侧面（88°）转到正面；内折从另一侧翻过来，拉到底还朝里斜 12°、缩成圆角卡片
                    .graphicsLayer {
                        val p = menuP()
                        if (sideStyle == "flat") { translationX = (p - 1f) * size.width; return@graphicsLayer }
                        val q = p.coerceIn(0f, 1f)
                        val fold = sideStyle == "fold"
                        val f = if (fold) q * (1f - sideWide) else 0f
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, .5f)
                        cameraDistance = sideCam
                        translationX = (p - 1f) * size.width - 14.dp.toPx() * f / 2
                        rotationY = if (fold) (1f - q) * 88f + 12f * f else -(1f - q) * 88f
                        alpha = .5f + .5f * q
                        val sc = sideScale(fold, q, f)
                        scaleX = sc; scaleY = sc
                        if (f > 0f) { shape = RoundedCornerShape(28.dp * f); clip = true }
                    }
                    .then(if (sideStyle == "flat") with(SideFloat) { Modifier.sideShadow { menuP() * (1f - sideWide) }.sideClip { sideWide }.sideRim { sideWide } } else Modifier)
                    .then(sidePanel.let { if (Skin.glass) Modifier.frost(RectangleShape, it) else Modifier.background(it) })
                    // 内折时这张卡片是缩小了画的，磨砂却按没缩的位置去取背景：最底下那一条取到屏幕外面，什么都画不出来，卡片像被一刀切平、底下两个圆角看不见。
                    // 这一条用实底补上，往上 56dp 渐变接住磨砂，整张卡片四个角才完整
                    .then(if (Skin.glass && sideStyle == "fold") Modifier.drawBehind {
                        val q = menuP().coerceIn(0f, 1f)
                        val gap = size.height * (1f - sideScale(true, q, q * (1f - sideWide))) / 2f
                        if (gap > 1f) {
                            val solid = size.height - gap * 1.25f - 8.dp.toPx()
                            val from = solid - 56.dp.toPx()
                            drawRect(
                                androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, 1f to foldBase, startY = from, endY = solid),
                                topLeft = androidx.compose.ui.geometry.Offset(0f, from), size = androidx.compose.ui.geometry.Size(size.width, size.height - from),
                            )
                        }
                    } else Modifier)
                    // 磨砂主题：名字背后一团光，是现在这位助理的颜色，换人时跟着换
                    .then(if (Skin.frost) Modifier.drawBehind {
                        val at = androidx.compose.ui.geometry.Offset((size.width + sideUnder.toPx()) / 2, 130.dp.toPx())
                        drawRect(androidx.compose.ui.graphics.Brush.radialGradient(listOf(glow.copy(alpha = .28f), glow.copy(alpha = 0f)), at, size.width * .85f))
                    } else Modifier)
                    .pointerInput(Unit) { detectTapGestures { } }
                    // 宽屏：字要从左边那一列底下经过，快到位才显出来，不和那几个图标叠在一起
                    .then(if (sideUnder > 0.dp) Modifier.graphicsLayer { alpha = ((menuP() - .7f) / .28f).coerceIn(0f, 1f) } else Modifier)
                    // 长胶囊浮在侧栏上面时，底下的字退暗；换完人亮回来一些。宽屏没挡着字，不用退
                    .then(if (wide) Modifier else Modifier.graphicsLayer { alpha = 1f - (1f - sideLit) * SideRail.k.value.coerceIn(0f, 1f) })
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(start = sideUnder),
            ) {
                HistoryMenu(
                    chat.history, chat.convId, chat.busy,
                    onOpen = { Chats.open(it); menu = false },
                    onNew = { Chats.fresh(); menu = false },
                    onJournal = { menu = false; NoteCard.open = true },
                    onTasks = { menu = false; ChatTools.go?.invoke("tasks") },
                    onProject = { menu = false; Projects.showing = it; Projects.open = true },
                    onMine = { onMine() },
                )
            }
        }
        // 宽屏最左边那一列：钉着不动，侧栏拉开时不跟着折
        if (wide && !dressing && Talk.shown < 1f && !Whale.editing) ShellRail(
            // 长胶囊弹出来正好落在这一列：图标先退干净，收回去再露出来
            Modifier.align(Alignment.CenterStart).fillMaxHeight().graphicsLayer { val k = SideRail.k.value.coerceIn(0f, 1f); alpha = 1f - (k * 2.2f).coerceAtMost(1f); translationX = 10.dp.toPx() * k; scaleX = 1f - .06f * k; scaleY = scaleX },
            onNew = { Chats.fresh(); menu = false }, onSearch = { menu = false; Shell.search = true }, onMine = onMine,
        )
        // 换助理的长胶囊：浮在侧栏和图标列上面
        if (menuOn) AssistantPill(chat.history, side = { (menuP() - 1f) * menuPx }) { menu = false; onAssistants() }
        // 语音页盖住整块屏幕，宽屏连左边那列一起盖：沙球才在屏幕正中
        if (Talk.open || Talk.shown > 0f) { VoiceBackdrop(chat); VoiceControls(chat, title) }
        ModelDrawer(picker, store, compact, onClose = { picker = false })
        // 正在看这一轮的思考时她想完了：接着看收进去的那条；什么都没留下就收起抽屉
        LaunchedEffect(chat.busy) {
            if (!chat.busy && thinkOpen && thinkOf < 0) {
                val i = chat.landed
                if (i in chat.messages.indices && (chat.messages[i].think.isNotBlank() || chat.messages[i].steps.isNotEmpty())) thinkOf = i else thinkOpen = false
            }
        }
        // 思考原文、正文每来一个字都在变：放进自己的小范围里读，不让整个聊天页跟着重组
        LiveThinkDrawer(chat, store, thinkOpen, thinkOf) { thinkOpen = false }
        NoteImageViewer(viewing) { viewing = null }
        WorkViewer(workOpen, onClose = { workOpen = null }, onFix = { msg ->
            // 关掉作品页，把问题当作一条消息发给她，她自己读原稿改
            workOpen = null
            if (!chat.busy) {
                chat.draft = msg
                val n = chat.send(scope, store)
                if (n >= 0) scope.launch { flight.launch(n) }
            } else chat.draft = msg
        })
        val pm = press?.let { chat.messages.getOrNull(it.index) }
        val pIdx = press?.index ?: -1
        val pBounds = press?.bounds
        MsgMenu(
            press = if (pm != null) press else null, msg = pm,
            isLast = press?.index == chat.messages.lastIndex && !chat.busy,
            side = side,
            onClose = { press = null },
            onCopy = { pm?.let { clipboard.setText(AnnotatedString(it.text)); toast = "已复制" } },
            onSelect = { selectText = pm?.text },
            onEdit = {
                // 菜单先关再执行：这里用打开菜单时记下的那一条，别再读已经清空的 press
                if (pm != null && pIdx >= 0 && !chat.busy) {
                    chat.editing = pIdx
                    if (pBounds != null && chat.inputAt != androidx.compose.ui.geometry.Rect.Zero) editFly = pm.text to pBounds
                    else { chat.draft = pm.text; chat.focusTick++ }
                }
            },
            onRegen = { chat.regenerate(scope, store) },
        )
        // 编辑重发：那条气泡飞回输入框，落进去变成可以改的文字
        editFly?.let { (text, from) ->
            val k = remember(from) { androidx.compose.animation.core.Animatable(0f) }
            LaunchedEffect(from) {
                k.animateTo(1f, tween(420, easing = androidx.compose.animation.core.CubicBezierEasing(.4f, 0f, .2f, 1f)))
                chat.draft = text; chat.focusTick++
                editFly = null
            }
            val to = chat.inputAt
            Box(Modifier.matchParentSize().onGloballyPositioned { flyHost = it.positionInRoot() }) {
                Box(
                    Modifier
                        .offset {
                            val x = from.left + (to.left + 12.dp.toPx() - from.left) * k.value - flyHost.x
                            val y = from.top + (to.top + 8.dp.toPx() - from.top) * k.value - flyHost.y
                            androidx.compose.ui.unit.IntOffset(x.toInt(), y.toInt())
                        }
                        .graphicsLayer {
                            val sc = 1f - .1f * k.value; scaleX = sc; scaleY = sc
                            alpha = 1f - .8f * k.value
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                        },
                ) { UserBubble(text, compact, Modifier) }
            }
        }
        ProjNewSheet()
        ShellSortMenu()
        SelectTextPage(selectText) { selectText = null }
        ConvMenuLayer(chat.history)
        BoxToast(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 150.dp)) { toast = null }
    }
}

/* ---------------- 对话区 ---------------- */

/** 正在写的这一轮：思考那一行、正文、图片、视频卡。 */
@Composable
private fun LiveTurn(chat: ChatState, store: AssistantStore, compact: Boolean, onThink: (Int) -> Unit, onImage: (String) -> Unit, onWork: (String) -> Unit) {
    // 思考、用工具、开始回答都在同一行：进行中三点 + 最新一句，结束换时钟
    // 列表拷贝只在内容真变了时换一份：每帧都换新的，下面的思考行、图片行、视频卡就没法跳过
    val steps by remember(chat) { derivedStateOf { chat.liveSteps.toList() } }
    val works by remember(chat) { derivedStateOf { chat.pendingWorks.toList() } }
    val workAt by remember(chat) { derivedStateOf { chat.pendingWorkAt.toList() } }
    val imgs by remember(chat) { derivedStateOf { chat.pendingImgs.toList() } }
    val clips by remember(chat) { derivedStateOf { chat.pendingClips.toList() } }
    val trailLive = chat.partial.isEmpty() || steps.any { !it.done }
    if (chat.thinkText.isBlank() && steps.isEmpty()) {
        if (chat.partial.isEmpty()) ThinkingMotion("", Modifier.padding(start = 2.dp, top = 6.dp))   // 没开深度思考也没用工具：只有三点
    } else ThinkRow(chat.thinkText, steps, trailLive, summary = ThinkTidy.summaryStyle(chat.turnPid.ifEmpty { store.activeProvider }), fetch = true) { onThink(-1) }
    SkillAskHost(compact)
    WbAskHost(compact)
    SbxAskHost(compact)
    ReplyFlow(chat.partial.take(ceil(chat.shown).toInt()), works, workAt, chat.workDraft, chat.shown < chat.partial.length + 1, onWork, chat, store) { t, f -> Reply(t, compact, f) }
    NoteImageRow(imgs, onImage)
    // 天气卡、闹钟卡、计时卡、步骤卡等她把话说完再跟上来，免得被一行行长出来的字往下顶
    ClipCards(remember(clips) { clips.filterNot { Wx.isRef(it) || RingData.isRef(it) || CookData.isRef(it) } })
}

@Composable
private fun LiveThinkDrawer(chat: ChatState, store: AssistantStore, open: Boolean, thinkOf: Int, onClose: () -> Unit) {
    val liveThink = thinkOf < 0 || thinkOf >= chat.messages.size
    ThinkDrawer(
        open = open,
        raw = if (liveThink) chat.thinkText else chat.messages[thinkOf].think,
        savedSteps = if (liveThink) chat.liveSteps.toList() else chat.messages[thinkOf].steps,
        live = liveThink && chat.busy && (chat.partial.isEmpty() || chat.liveSteps.any { !it.done }),
        summary = ThinkTidy.summaryStyle(if (liveThink) chat.turnPid.ifEmpty { store.activeProvider } else chat.messages[thinkOf].pid.ifEmpty { store.activeProvider }),
        onClose = onClose,
    )
}

@Composable
private fun Conversation(
    chat: ChatState, store: AssistantStore, compact: Boolean, side: Dp, flight: SendFlight, onSetup: () -> Unit, onRetry: () -> Unit,
    onThink: (Int) -> Unit, onImage: (String) -> Unit, onWork: (String) -> Unit, pressed: Int, onLong: (MsgPress) -> Unit,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // 翻对话时鲸鱼娘别插话；停手 0.9 秒后才放开
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress }.collectLatest { if (it) Whale.hold("scroll", true) else { delay(900); Whale.hold("scroll", false) } }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Whale.hold("scroll", false) } }
    var viewport by remember { mutableIntStateOf(0) }
    var lastUserTop by remember { mutableFloatStateOf(0f) }
    var endY by remember { mutableFloatStateOf(0f) }
    val gapPx = with(density) { 14.dp.toPx() }
    // 这一块的下沿垫在输入胶囊身后（InputUnder）：量「看得见的高度」时要减掉
    val underPx = with(density) { InputUnder.toPx() }
    val tailPx = with(density) { (InputUnder + 40.dp).toPx() }
    val lastUser = chat.messages.indexOfLast { it.role == "user" }
    // 前情（Fold.kt）：分隔线插在整理过的和原样留着的中间；整理时先画在要整理到的那一条
    val convNow = chat.convId?.let { chat.history.get(it) }
    val foldBusy = chat.convId?.let { Fold.busy[it] }
    val foldAt = foldBusy ?: Fold.of(convNow)?.upto ?: -1
    // 群聊（Groups.kt）：这段对话有过别人，每条回复上面就标是谁说的；谁进来、谁离开按时间插在对话里
    val multi = Groups.multi(chat.convId)
    val notes = chat.convId?.let { Groups.events[it] }.orEmpty()
    val hostId = convNow?.who.orEmpty()
    // 前情卡里点「看原话」：滚到那几条，亮一下再褪掉
    val jump = FoldUi.jump
    val glowA = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(FoldUi.glow) {
        if (FoldUi.glow == null) return@LaunchedEffect
        glowA.snapTo(0f)
        glowA.animateTo(1f, tween(200))
        kotlinx.coroutines.delay(700)
        glowA.animateTo(0f, tween(900, easing = Curves.standard))
        FoldUi.glow = null
    }

    // 她先开口的对话，你的第一句不往上滑：一滑，她那句刚落下就被推出屏幕（她开头说得长、你那句已经在下面的照旧滑）
    val opening = lastUser > 0 && chat.messages.take(lastUser).none { it.role == "user" }
    val stay = opening && lastUserTop < viewport * .4f
    fun restAt() = if (opening && lastUserTop < viewport * .4f) 0 else (lastUserTop - gapPx).toInt().coerceAtLeast(0)
    // 发出一条消息后，把它滑到屏幕上方（之后回复写出来时屏幕不动）
    LaunchedEffect(chat.sent) {
        if (chat.sent == 0) return@LaunchedEffect
        repeat(3) { withFrameNanos { } }
        scroll.animateScrollTo(restAt())
    }
    // 打开时停在最新处
    LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; scroll.scrollTo(restAt()) }
    // 刚有人进来或离开：那一行要是落在屏幕下面，滑下去露出来
    LaunchedEffect(notes.size) {
        if (notes.isEmpty() || System.currentTimeMillis() - notes.last().at > 1200) return@LaunchedEffect
        repeat(3) { withFrameNanos { } }
        val to = (endY - viewport + underPx + with(density) { 40.dp.toPx() }).toInt()
        if (to > scroll.value) scroll.animateScrollTo(to)
    }

    // 最后一条你的消息下面留足空白，让它能滑到屏幕上方；回答越长空白越少，屏幕位置不变
    // 滑到最末，最后一行停在胶囊上方 50dp（tailPx），不落进底下的渐隐里
    val spacerPx = if (lastUser < 0) tailPx else max(tailPx, viewport - (endY - if (stay) 0f else lastUserTop) - with(density) { 22.dp.toPx() })

    // 两头渐隐，不被一刀切开（docs/界面.md）。顶上：字滑上去慢慢淡掉，淡的高度跟着滑动距离长到 40dp，还在最顶上时第一行不淡（原型 XYDpQVepjD8DweQeihE8EX）。
    // 底下：对话垫到输入胶囊身后，从胶囊上沿往上 40dp 起淡，到这一块的下沿（胶囊中线）淡完；只淡字和卡片，壁纸不压暗（原型 HvP3Z9jwvvRDhj6xciZhyR）。
    // 画在滚动那一列上：「回到最新」不在这一层里，不跟着淡。
    // 右边的刻度（ChatDial.kt）：每句话滚到顶是多少，由下面每条消息摆放时报上来
    var room by remember { mutableIntStateOf(0) }
    val tops = remember(chat) { androidx.compose.runtime.mutableStateMapOf<Int, Float>() }
    val turns by remember(chat) {
        derivedStateOf {
            val said = chat.messages.indices.filter { chat.messages[it].role == "user" && it in tops }
            // 她先开口的对话：最前面那段也算一根
            if (said.isNotEmpty() && said[0] > 0) listOf(0) + said else said
        }
    }
    val marks by remember(chat) { derivedStateOf { DialMarks.of(turns.map { (tops[it] ?: 0f) - gapPx }, scroll.maxValue.toFloat(), with(density) { 60.dp.toPx() }) } }
    val dial = remember(chat) { ChatDialState(scroll, scope) { marks } }
    val dialOn by remember(chat) { derivedStateOf { marks.at.size > 1 && scroll.maxValue in 1 until Int.MAX_VALUE } }
    // 用 snapshotFlow 推，不在这里直接读：读了，手指一碰整段对话就重组一次
    val growA = remember(chat) { androidx.compose.animation.core.Animatable(0f) }
    val litA = remember(chat) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(dial) { snapshotFlow { dialOn && dial.open }.collectLatest { growA.animateTo(if (it) 1f else 0f, tween(if (it) 200 else 320, easing = if (it) Curves.decel else Curves.standard)) } }
    LaunchedEffect(dial) { snapshotFlow { scroll.isScrollInProgress }.collectLatest { litA.animateTo(if (it) 1f else 0f, tween(240)) } }
    val dialGrow = growA.asState()
    val dialLit = litA.asState()
    val dialRoomy = with(density) { maxOf(side.toPx(), (room - 720.dp.toPx()) / 2) >= 44.dp.toPx() }
    Box(Modifier.fillMaxSize().onSizeChanged { viewport = it.height; room = it.width }) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = side)
                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val f = min(scroll.value.toFloat(), 40.dp.toPx())
                    if (f > .5f) drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = f),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                    )
                    val band = (InputUnder + 30.dp).toPx()
                    if (size.height > band) drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to Color.Black, .15f to Color.Black.copy(alpha = .92f), .35f to Color.Black.copy(alpha = .7f),
                            .6f to Color.Black.copy(alpha = .32f), .8f to Color.Black.copy(alpha = .1f), 1f to Color.Transparent,
                            startY = size.height - band, endY = size.height,
                        ),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                    )
                    // 右边没有空白的屏：刻度推出来时，底下的字让淡
                    val g = if (dialRoomy) 0f else dialGrow.value
                    if (g > .002f) {
                        val from = size.width + side.toPx() - (dialOut(false, g) + 4f).dp.toPx()
                        drawRect(
                            androidx.compose.ui.graphics.Brush.horizontalGradient(
                                0f to Color.Black, 1f to Color.Black.copy(alpha = 1f - .93f * g), startX = from - 76.dp.toPx(), endX = from,
                            ),
                            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                        )
                    }
                }
                .verticalScroll(scroll).padding(top = 6.dp),
        ) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().align(Alignment.CenterHorizontally)) {
                // 她先开口的对话，第一行是她的字，没有气泡撑开：和卡的上沿多留一截（原型 EkuW1rM2ENvUpBxWmDmpHk）
                if (chat.messages.firstOrNull()?.role == "assistant") Spacer(Modifier.height(34.dp))
                chat.messages.forEachIndexed { i, m ->
                    // 编辑重发时：那条自己变淡，后面的回复也变淡（发送后会被替换）
                    val dim by animateFloatAsState(
                        if (chat.editing >= 0 && i >= chat.editing) (if (i == chat.editing) .35f else .28f) else 1f, tween(320), label = "editDim",
                    )
                    // 位置要按这一层（列表的直接子项）来量：包了一层之后，里面量到的只是相对这一层的位置
                    val topPad = if (i == 0) 0.dp else 26.dp
                    if (i == foldAt && chat.convId != null) FoldDivider(chat.convId.orEmpty(), convNow?.fold, foldBusy)
                    val prevAt = if (i == 0) 0L else chat.messages[i - 1].at
                    if (multi) GroupNotes(notes, prevAt, m.at)
                    Column(
                        Modifier.graphicsLayer { alpha = dim }
                            .then(if (m.role == "user") Modifier.onPlaced { tops[i] = it.positionInParent().y + with(density) { topPad.toPx() } } else Modifier)
                            .then(if (i == lastUser && m.role == "user") Modifier.onGloballyPositioned { lastUserTop = it.positionInParent().y + with(density) { topPad.toPx() } } else Modifier)
                            .then(if (jump != null && i == jump.first - 1) Modifier.onGloballyPositioned {
                                if (FoldUi.jump != null) {
                                    val y = it.positionInParent().y + with(density) { topPad.toPx() }
                                    FoldUi.jump = null; FoldUi.glow = jump
                                    scope.launch { scroll.animateScrollTo((y - gapPx).toInt().coerceAtLeast(0)) }
                                }
                            } else Modifier)
                            .then(if (FoldUi.glow?.contains(i + 1) == true) Modifier.drawBehind {
                                drawRoundRect(Skin.accent.copy(alpha = .13f * glowA.value), cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
                            } else Modifier),
                    ) {
                    if (m.role == "user") {
                        Box(
                            Modifier.fillMaxWidth().padding(top = topPad, bottom = 16.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Column(horizontalAlignment = Alignment.End) {
                                SentFiles(m.files, compact, chat)
                                if (m.text.isNotBlank() || m.files.isEmpty()) UserBubble(m.text, compact, Modifier.longPressMsg(i, pressed == i, onLong).flightBubble(flight, i == flight.idx, 18.dp))
                            }
                        }
                        if (m.clips.isNotEmpty()) Box(Modifier.fillMaxWidth().padding(top = 0.dp), contentAlignment = Alignment.CenterEnd) {
                            Box(Modifier.fillMaxWidth(.86f), contentAlignment = Alignment.CenterEnd) { ClipCards(m.clips) }
                        }
                    } else {
                        // 连着两条回复之间空 20dp；上面刚有一行「进来了」就只空 10dp
                        SpeakerTag(multi, GroupTalk.speaker(m, hostId), chat.convId, if (notes.any { it.at > prevAt && it.at <= m.at }) 10.dp else if (i > 0 && chat.messages[i - 1].role != "user") 20.dp else 0.dp)
                        if (m.pact.isNotEmpty()) PactTag(m.pact) else ThinkRow(m.think, m.steps, live = false, summary = ThinkTidy.summaryStyle(m.pid.ifEmpty { store.activeProvider }), thinkMs = m.thinkMs, fetch = i == chat.landed) { onThink(i) }
                        Box(Modifier.fillMaxWidth().then(if (i == 0) Modifier.helloLand(chat, replyStyle) else Modifier).longPressMsg(i, pressed == i, onLong)) {
                            ReplyFlow(remember(m.text) { ToolText.clean(m.text) }, m.works, m.workAt, null, false, onWork, chat, store) { t, f -> Reply(t, compact, f) }
                        }
                        UsedSkills(m.steps)
                        LessonRow(m.lesson)
                        NoteImageRow(m.imgs, onImage)
                        ClipCards(m.clips)
                        if (Speech.btn && Speech.ready && m.text.isNotBlank()) SpeakPill("msg:${m.at}", m.text)
                    }
                    }
                }
                val lastAt = chat.messages.lastOrNull()?.at ?: 0L
                if (multi) GroupNotes(notes, lastAt, Long.MAX_VALUE)
                // 正在写的这一轮单独成一块：每帧推进的字、思考原文只让这一块重组，前面的对话不跟着动
                if (chat.busy) {
                    if (multi) {
                        // 她决定这一句不出声（ChatState.hushing）：名字那一行和三点淡掉、上移 4dp（160ms 加速，照原型），再轮到下一位；下一位进来时直接回到原样，由 LiveSpeakerTag 自己浮出来
                        val gone by animateFloatAsState(if (chat.hushing) 1f else 0f, if (chat.hushing) tween<Float>(160, easing = Curves.accel) else snap<Float>(), label = "hush")
                        Column(Modifier.fillMaxWidth().graphicsLayer { alpha = 1f - gone; translationY = -4.dp.toPx() * gone }) {
                            LiveSpeakerTag(chat.turnWho, chat.convId, if (notes.any { it.at > lastAt }) 10.dp else if (chat.messages.lastOrNull()?.role == "assistant") 20.dp else 0.dp)
                            LiveTurn(chat, store, compact, onThink, onImage, onWork)
                        }
                    } else LiveTurn(chat, store, compact, onThink, onImage, onWork)
                }
                if (chat.queue.isNotEmpty()) QueuedBubbles(chat, compact) { chat.sendNow(scope, store) }
                chat.error?.let { err ->
                    Column(Modifier.padding(top = 6.dp, start = 2.dp)) {
                        Txt(err, Skin.danger, 13.sp, lineHeight = 21.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (chat.needsSetup) SmallButton("去设置", onSetup)
                            else SmallButton(if (chat.messages.lastOrNull()?.interrupted == true) "继续" else "重试", onRetry)
                            if (err.contains("后台联网") || err.contains("后台保活")) {
                                val ctx = androidx.compose.ui.platform.LocalContext.current
                                SmallButton("后台运行设置", {
                                    Keep.needs(ctx).firstOrNull { it.key == "battery" || it.key == "vendor" }?.go?.invoke(ctx)
                                        ?: ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.parse("package:" + ctx.packageName)))
                                })
                            }
                        }
                        // 群聊里出的错：下面带诊断框（轮到谁、她用的哪个模型、卡在哪一步）
                        if (multi && chat.turnDiag.isNotEmpty()) { Spacer(Modifier.height(12.dp)); GroupDiag(chat.turnDiag) }
                    }
                }
                Box(Modifier.fillMaxWidth().onGloballyPositioned { endY = it.positionInParent().y }.height(with(density) { spacerPx.toDp() }))
            }
        }
        if (dialOn) ChatDial(
            dial, dialGrow, dialLit, dialRoomy, with(density) { min(250.dp.toPx(), room * .56f).toDp() },
            label = { n -> turns.getOrNull(n.coerceAtMost(turns.lastIndex))?.let { chat.messages.getOrNull(it) }?.let { m -> m.text.ifBlank { if (m.files.isNotEmpty()) "附件" else "" }.take(60).replace('\n', ' ') }.orEmpty() },
            modifier = Modifier.align(Alignment.CenterEnd).padding(bottom = InputUnder),
        )
        // 内容（不算末尾空白）还在屏幕下面时，显示「↓ 回到最新」
        // 以前直接读 scroll.value：滚一个像素整段对话重组一次。现在只在跨过门槛那一下变
        val below by remember(density) { derivedStateOf { endY - (scroll.value + viewport - underPx) > with(density) { 60.dp.toPx() } } }
        if (below) {
            Pressable(
                { scope.launch { scroll.animateScrollTo((endY - viewport + underPx + with(density) { 40.dp.toPx() }).toInt().coerceAtLeast(0)) } },
                Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp + InputUnder),
                label = "回到最新",
            ) { _ ->
                Box(
                    Modifier.size(40.dp).background(Skin.tint(.88f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { SvgIcon(ChatIcons.down, Page.ink, 18.dp) }
            }
        }
    }
}

@Composable
fun UserBubble(raw: String, compact: Boolean, modifier: Modifier = Modifier) {
    // 正则替换里「仅视觉」的只改显示（Kelivo visual）
    val text = AssistantExt.applyRegex(AssistantExt.of(Memory.active), raw, false, AssistantExt.Target.VISUAL)
    Box(
        modifier.widthIn(max = if (compact) 300.dp else 460.dp)
            .background(veil(.1f), RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 11.dp),
    ) { BasicText(userLinks(text), style = TextStyle(fontFamily = Sans, color = Page.ink, fontSize = 15.sp, lineHeight = 24.sp)) }
}

/** 对话垫到输入胶囊身后的那一截：胶囊上方 10dp 空隙 + 一行胶囊的上半截（27dp）。字从这一截往上 30dp（胶囊上沿往上 40dp）起淡，到胶囊中线淡完。 */
private val InputUnder = 37.dp

private val urlRe = Regex("https?://[A-Za-z0-9._~:/?#\\[\\]@!$&'*+,;=%-]+")

/** 你发的话里的网址也能点：只认网址里能出现的字符，紧跟着的中文不会算进去；点了在内置浏览器开。 */
private fun userLinks(text: String): AnnotatedString = buildAnnotatedString {
    append(text)
    urlRe.findAll(text).forEach { m ->
        val u = m.value.trimEnd('.', ',', ')', ';', '!', '?', ':', '\'', ']')
        if (u.length > 10) addLink(androidx.compose.ui.text.LinkAnnotation.Clickable(u, androidx.compose.ui.text.TextLinkStyles(SpanStyle(color = Skin.accent, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))) { InBrowser.open(u) }, m.range.first, m.range.first + u.length)
    }
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    Pressable(onClick, label = text) { pressed ->
        Txt(
            text, Page.ink, 13.sp,
            Modifier.background(veil(if (pressed) .16f else .09f), RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/* ---------------- 回复的排版：段落、**粗体**、列表、标题、代码 ---------------- */

private val replyStyle get() = TextStyle(fontFamily = Sans, color = Page.ink.copy(alpha = .9f), fontSize = 15.5.sp, lineHeight = 27.sp, letterSpacing = .01.em)

@Composable
private fun Reply(raw: String, compact: Boolean, fadeTail: Boolean) {
    // 两个正则编好一次反复用（以前写着时每帧都新编一遍）；正则替换里「仅视觉」的只改显示（Kelivo visual）
    var text = AssistantExt.applyRegex(AssistantExt.of(Memory.active), raw, true, AssistantExt.Target.VISUAL)
    if (fadeTail) {
        // 写到一半的 **粗体** 或 `代码`，先不露出符号
        if (BoldMark.findAll(text).count() % 2 == 1) text = text.substring(0, text.lastIndexOf("**")) + text.substring(text.lastIndexOf("**") + 2)
        if (text.replace("```", "").count { it == '`' } % 2 == 1) text = text.substring(0, text.lastIndexOf('`')) + text.substring(text.lastIndexOf('`') + 1)
    }
    val blocks = text.split(ParaBreak).filter { it.isNotBlank() }
    Column(Modifier.fillMaxWidth().padding(start = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        blocks.forEachIndexed { bi, block ->
            val last = bi == blocks.lastIndex
            if (block.trimStart().startsWith("```")) {
                val code = block.trim().removePrefix("```").substringAfter('\n', "").removeSuffix("```").trimEnd()
                BasicText(
                    code,
                    Modifier.fillMaxWidth().background(Skin.well(.25f), RoundedCornerShape(12.dp)).padding(14.dp),
                    style = replyStyle.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 21.sp),
                )
            } else {
                // 写着的时候每帧都会进来：只有还在长的最后一段重新排，前面写好的段落沿用（颜色跟主题走，换主题也会重排）
                val fade = if (fadeTail && last) 8 else 0
                val styled = remember(block, fade, Page.ink, Skin.accent) { inline(block, fade) }
                BasicText(styled, style = replyStyle)
            }
        }
    }
}

private val BoldMark = Regex("\\*\\*")
private val ParaBreak = Regex("\\n{2,}")

/** 一段文字转成带样式的文字；fade > 0 时最后几个字由淡到实。 */
private fun inline(block: String, fade: Int): AnnotatedString {
    val lines = block.lines().map { l ->
        val t = l.trimStart()
        when {
            t.startsWith("### ") || t.startsWith("## ") || t.startsWith("# ") -> "**" + t.trimStart('#').trim() + "**"
            t.startsWith("- ") || t.startsWith("* ") -> "•  " + t.drop(2)
            else -> l
        }
    }
    // 链接：[字](网址) 先换成「\u0001字\u0002」，网址按顺序记下，最后变成能点的（在内置浏览器开）
    val urls = ArrayList<String>()
    val src = Regex("\\[([^\\]\\n]{1,80})]\\((https?://[^)\\s]+)\\)").replace(lines.joinToString("\n")) { m -> urls += m.groupValues[2]; "\u0001" + m.groupValues[1] + "\u0002" }
    // 先算出纯文字和粗体区间
    val plain = StringBuilder()
    val bold = mutableListOf<IntRange>()
    var i = 0
    var start = -1
    while (i < src.length) {
        if (src.startsWith("**", i)) {
            if (start < 0) start = plain.length else { bold += start until plain.length; start = -1 }
            i += 2
        } else { plain.append(src[i]); i++ }
    }
    val s0 = plain.toString().replace(Regex("`([^`]*)`"), "$1")
    // 去掉链接记号，同时把粗体区间挪到新位置
    val map = IntArray(s0.length + 1); val sb = StringBuilder(); val links = ArrayList<Triple<Int, Int, String>>(); var open = -1; var li = 0
    for (k in s0.indices) {
        map[k] = sb.length
        when (s0[k]) { '\u0001' -> open = sb.length; '\u0002' -> { if (open >= 0 && li < urls.size) links += Triple(open, sb.length, urls[li]); li++; open = -1 }; else -> sb.append(s0[k]) }
    }
    map[s0.length] = sb.length
    val s = sb.toString()
    // 光秃秃的网址也能点
    urlRe.findAll(s).forEach { m -> if (links.none { m.range.first in it.first until it.second }) { val u = m.value.trimEnd('.', ',', ')', ';', '!', '?', ':', '\'', ']'); links += Triple(m.range.first, m.range.first + u.length, u) } }
    return buildAnnotatedString {
        append(s)
        bold.forEach { r -> val a = map[min(r.first, s0.length)]; val b = map[min(r.last + 1, s0.length)]; if (a < b) addStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Page.ink), a, b) }
        links.forEach { (a, b, u) ->
            addLink(androidx.compose.ui.text.LinkAnnotation.Clickable(u, androidx.compose.ui.text.TextLinkStyles(SpanStyle(color = Skin.accent, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))) { InBrowser.open(u) }, a, b)
        }
        if (fade > 0) {
            val n = min(fade, s.length)
            for (k in 0 until n) {
                val pos = s.length - 1 - k
                val a = .2f + .8f * k / fade
                addStyle(SpanStyle(color = Page.ink.copy(alpha = .9f * a)), pos, pos + 1)
            }
        }
    }
}

/* ---------------- 输入框 ---------------- */

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatInput(
    compact: Boolean,
    blur: Dp,
    title: String,
    model: String,
    provider: String,
    think: String?,
    chat: ChatState,
    attach: (Int) -> Unit,
    flight: SendFlight,
    pickerOpen: Boolean,
    onPick: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier,
    under: Dp = 0.dp,
    tilted: () -> Boolean = { false },
) {
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun handOffKeyboard(open: () -> Unit) {
        keyboard?.hide()
        focus.clearFocus()
        open()
    }
    // 她在做时也能发：有字就是 ↑（排在末尾），没字才是 ■
    val canSend = (chat.draft.isNotBlank() || (chat.atts.isNotEmpty() && !chat.busy)) && (!chat.full || chat.editing >= 0)
    // 方案 2：开始打字，发送球从输入框里拉出来；删空了再被吸回去
    val t by androidx.compose.animation.core.animateFloatAsState(
        if (canSend) 1f else 0f,
        androidx.compose.animation.core.spring(dampingRatio = .62f, stiffness = 210f), label = "sep",
    )
    // 方案 3：发出去那一下，球先挤一下再弹回
    val pulse = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(flight.count) {
        if (flight.count == 0) return@LaunchedEffect
        pulse.animateTo(.62f, tween(110))
        pulse.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = .42f, stiffness = 320f))
    }
    var pressed by remember { mutableStateOf(false) }
    // 方案 1 收矮：发送球、留白都小一号
    val ball = 36.dp
    val inset = 9.dp
    val sep = 46.dp
    val density = androidx.compose.ui.platform.LocalDensity.current
    val inputFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(chat.focusTick) { if (chat.focusTick > 0) runCatching { inputFocus.requestFocus() } }
    val fold = rememberInputFold(chat, pickerOpen, density)
    val shapeNow = fold.shape()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pasteScope = androidx.compose.runtime.rememberCoroutineScope()
    // 输入框用 TextFieldState（Compose 的 contentReceiver 只认这一种）；chat.draft 仍是别处读写的那份，两边互相跟
    val field = remember(chat) { androidx.compose.foundation.text.input.TextFieldState(chat.draft) }
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect { if (it != chat.draft) chat.draft = it } }
    LaunchedEffect(field) { snapshotFlow { chat.draft }.collect { if (it != field.text.toString()) field.setTextAndPlaceCursorAtEnd(it) } }
    // 一次贴进来（长按粘贴、键盘剪贴板）超过 Attach.PASTE_MIN 字：退回这次输入，存成「粘贴的内容」卡片（照 Claude App、Kelivo）
    val longPaste = remember(chat) {
        androidx.compose.foundation.text.input.InputTransformation {
            var big: String? = null
            for (i in 0 until changes.changeCount) {
                val r = changes.getRange(i)
                if (r.length > Attach.PASTE_MIN) { big = asCharSequence().substring(r.start, r.end); break }
            }
            val t = big
            if (t != null) { revertAllChanges(); pasteScope.launch { Attach.savePaste(t)?.let { chat.atts.add(it) } } }
        }
    }
    // 两行时的整块高度（量出来的）：一行时字从上面那行挪到 ＋ 右边
    val fullH = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val pillH = 54.dp
    val pillPx = with(density) { pillH.roundToPx() }
    val bottomGap = if (compact) 22.dp else 30.dp
    // 身后有没有内容卡（新对话时卡片沉下去）：四周的颜色不一样，聊天框要跟着算（InputGlass.kt）
    val cardK by androidx.compose.animation.core.animateFloatAsState(
        if (Shell.cardDown(chat.messages.isEmpty() && !chat.busy)) 0f else 1f,
        tween(200, easing = Curves.standard), label = "inputGlass",
    )
    Box(modifier.padding(top = 10.dp)
        // 贴着键盘：真的往下伸进页面底边留白（报给上面的高度少掉这一截），上面的对话跟着往下多露出来。
        // 以前用 translationY 只是画下去，位置还占着，对话底下空出一条底色，像一层遮罩把卡片切掉（真机 461 版）
        .layout { m, c ->
            val pl = m.measure(c)
            // 展开时是一整块（照 Claude App）：不贴死键盘，离键盘留 10dp，四角都圆
            val sink = ((bottomGap - 10.dp).toPx() * fold.dock.coerceIn(0f, 1f)).toInt().coerceIn(0, pl.height)
            // 再少报 under 这一截、自己往上画回原位：胶囊位置不变，上面的对话垫到胶囊身后（底下那段渐隐在 Conversation 里）
            val u = under.roundToPx().coerceIn(0, pl.height - sink)
            layout(pl.width, pl.height - sink - u) { pl.place(0, -u) }
        }
        .graphicsLayer {
            // 收回一行弹过头时往下沉一下，展开弹过头时往上撑一点（只是一瞬间的弹性，不占位置）
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
            translationY = 22.dp.toPx() * (-fold.over).coerceAtLeast(0f)
            scaleY = 1f + .22f * fold.over.coerceAtLeast(0f)
        }) {
      // 磨砂单独一层垫在字下面：侧栏拉开、整页在转时沿用没转之前那一张，胶囊右端才不会被切平（holdWhile）
      Box(Modifier.matchParentSize().padding(end = sep * t.coerceAtLeast(0f)).clip(shapeNow).inputGlass(tilted, blur, cardK))
      Box(
        Modifier
            .fillMaxWidth()
            .padding(end = sep * t.coerceAtLeast(0f))
            .clip(shapeNow)
            .border(1.dp, if (chat.editing >= 0) Skin.accent.copy(alpha = .55f) else Color.Transparent, shapeNow)
            .pointerInput(Unit) { detectTapGestures { runCatching { inputFocus.requestFocus() } } }
            .layout { m, c ->
                val pl = m.measure(c)
                fullH.intValue = pl.height
                val o = fold.open.coerceIn(0f, 1f)
                val h = (pillPx + (pl.height - pillPx) * o).toInt().coerceAtLeast(minOf(pillPx, pl.height))
                layout(pl.width, h) { pl.place(0, h - pl.height) }
            },
      ) {
        Column(
            Modifier
                .fillMaxWidth()
                // ＋ 离胶囊左边和右边的球一样远（照 Claude App）；字和提示行各自补回 7dp，位置不变
                .padding(start = inset, end = inset, top = 12.dp, bottom = inset),
        ) {
            // 上下文消息限制到顶：输入框上方展开一行杏色提示，发送键变灰，提示里直接开新对话
            androidx.compose.animation.AnimatedVisibility(
                chat.full && chat.editing < 0,
                enter = androidx.compose.animation.expandVertically(tween(280)) + androidx.compose.animation.fadeIn(tween(280)),
                exit = androidx.compose.animation.shrinkVertically(tween(220)) + androidx.compose.animation.fadeOut(tween(180)),
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 11.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).background(Skin.accent, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    val lim = Memory.active.limit
                    Txt("这段对话已经到上限（$lim/$lim）", Skin.accent, 12.5.sp, Modifier.weight(1f), maxLines = 1)
                    Pressable({ Chats.fresh() }, label = "开新对话") { pr ->
                        Txt(
                            "开新对话", Skin.accent, 12.5.sp,
                            Modifier.background(Skin.accent.copy(alpha = if (pr) .28f else .15f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
            // 编辑重发：不再写提示句。输入框描一圈杏色边，右上角一个 ×；要重答的那条和后面的回复本来就变淡了
            AttachTray(chat, AttachLook.sees(provider, AttachLook.store, model), model)
            BasicTextField(
                state = field,
                inputTransformation = longPaste,
                textStyle = TextStyle(fontFamily = Sans, color = Page.ink, fontSize = if (compact) 15.sp else 16.sp, lineHeight = 24.sp),
                cursorBrush = SolidColor(Page.accent),
                lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp).padding(start = 11.dp)
                    // 一行时：字挪到 ＋ 右边、在胶囊里竖着居中；两行时回到上面那行
                    .graphicsLayer {
                        val k = 1f - fold.open.coerceIn(0f, 1f)
                        translationX = 37.dp.toPx() * k
                        translationY = (fullH.intValue - 51.dp.toPx()) * k
                    }
                    .onFocusChanged { fold.focused = it.isFocused }
                    .focusRequester(inputFocus)
                    .onGloballyPositioned { chat.inputAt = it.boundsInRoot() }
                    // 键盘剪贴板、长按粘贴、键盘插图进来的图片：排进输入框上方（三星键盘要声明 image/*，contentReceiver 已带上）
                    .contentReceiver { tc ->
                        if (!tc.hasMediaType(androidx.compose.foundation.content.MediaType.Image)) return@contentReceiver tc
                        tc.consume { item ->
                            val u = item.uri ?: return@consume false
                            // 键盘给的读取权限只在这一下有效：先原样拷进缓存，再慢慢转正、压缩
                            val tmp = runCatching {
                                val dir = java.io.File(ctx.cacheDir, "kb-" + System.nanoTime()).apply { mkdirs() }
                                java.io.File(dir, "照片").also { f -> ctx.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } } }
                            }.getOrNull() ?: return@consume false
                            pasteScope.launch {
                                Attach.save(ctx, android.net.Uri.fromFile(tmp), asImage = true)?.let { chat.atts.add(it) }
                                runCatching { tmp.parentFile?.deleteRecursively() }
                            }
                            true
                        }
                    },
                decorator = { inner ->
                    Box(Modifier.fillMaxWidth()) {
                        Box(Modifier.padding(end = if (chat.editing >= 0) 30.dp else 0.dp)) {
                            if (field.text.isEmpty()) ReplyTo(title, if (compact) 15.sp else 16.sp)
                            inner()
                        }
                        if (chat.editing >= 0) Pressable({ chat.editing = -1; chat.draft = "" }, Modifier.align(Alignment.TopEnd), label = "放弃编辑") { pr ->
                            SvgIcon(Icons.close, if (pr) Page.ink else Page.muted, 15.dp, modifier = Modifier.background(veil(if (pr) .14f else .08f), CircleShape).padding(5.dp))
                        }
                    }
                },
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlusButton { handOffKeyboard { ChatTools.toggle(ChatTools.Ctx(chat, provider, model, attach)) } }
                // 模型胶囊：一行时藏起来（不占点按），展开时从 ＋ 旁边长出来
                if (fold.open > .05f) Pressable({ handOffKeyboard(onPick) }, Modifier.graphicsLayer {
                    val o = fold.open.coerceIn(0f, 1f)
                    alpha = o; scaleX = .92f + .08f * o; scaleY = scaleX; translationY = 8.dp.toPx() * (1f - o)
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                }, enabled = !chat.busy, label = "选择模型") { p ->
                    Row(
                        Modifier.widthIn(max = 240.dp)
                            .background(veil(if (p) .13f else .07f), RoundedCornerShape(50))
                            .padding(horizontal = 13.dp, vertical = 8.dp)
                            .alpha(if (chat.busy) .45f else 1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Txt(model.ifBlank { "选择模型" }, Page.ink, 12.sp, maxLines = 1)
                        // 关着思考就什么都不写：没有杏色后缀本身就是「不思考」
                        if (think != null && think != Effort.OFF && think != Effort.AUTO) Txt(" · " + Effort.label(think), Page.accent, 12.sp, maxLines = 1)
                    }
                }
                // 快捷短语（照 Kelivo 输入框下面那排）：展开时跟模型胶囊一起长出来。世界书只留在「＋」菜单里，这里不重复
                if (fold.open > .05f) {
                    val o = fold.open.coerceIn(0f, 1f)
                    val fade = Modifier.graphicsLayer { alpha = o; translationY = 8.dp.toPx() * (1f - o) }
                    if (AssistantExt.of(Memory.active).phrases.isNotEmpty()) Pressable({ handOffKeyboard { ChatSheets.phrases { chat.draft = (chat.draft + it).take(20000) } } }, fade, label = "快捷短语") { pr ->
                        SvgIcon(KI.quote, Page.muted, 16.dp, stroke = 1.8f, modifier = Modifier.background(veil(if (pr) .13f else .07f), CircleShape).padding(9.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                // 给球在框里留的位置：球拉出去后，这块空位也跟着收拢
                Spacer(Modifier.width((ball - 10.dp) * (1f - t).coerceIn(0f, 1f)))
            }
        }
      }
        // 杏色的液体球（带黏连），画在输入框外层
        Box(Modifier.matchParentSize()) { SendGoo(t, pulse.value, pressed, inset, sep, ball) }
        val icon = when { canSend -> ChatIcons.up; chat.busy -> ChatIcons.stop; else -> ChatIcons.wave }
        Pressable(
            { if (canSend) { onSend(); keyboard?.hide(); focus.clearFocus() } else if (chat.busy) onStop() else { keyboard?.hide(); focus.clearFocus(); Talk.want = true } },  // 发出去就收起键盘；空着点 = 语音对话
            Modifier.align(Alignment.BottomEnd).offset(x = -inset * (1f - t), y = -inset)
                .onGloballyPositioned { flight.from = it.boundsInRoot().center; Talk.from = it.boundsInWindow().center },
            label = when { canSend -> "发送"; chat.busy -> "停止"; else -> "语音" },
        ) { p ->
            LaunchedEffect(p) { pressed = p }
            Box(Modifier.size(ball).graphicsLayer { scaleX = pulse.value; scaleY = pulse.value }, contentAlignment = Alignment.Center) {
                SvgIcon(icon, Skin.onAccent, 18.dp, stroke = 1.6f)
            }
        }
    }
}


/**
 * 输入框平时一行、跟着键盘自己展开成两行（第 4xx 版，原型 QbLXGUhShvQa6z6s86QyUp 第 4 版，照 Claude App 录屏）：
 * 只看键盘升到哪了（ime 当前高度 / 要去的高度）——升过六成开始变，到位时正好变完；收的时候一动就先缩回一行。
 * 有字、有附件、编辑重发、到上限提示、模型抽屉或 ＋ 菜单开着时一直展开；外接键盘（有焦点却没有软键盘）也展开。
 * open / dock 用弹簧追（阻尼 .6 / .62，过冲约 9% / 8%，守住动效指南「非庆祝场景过冲 ≤ 10%」）：弹一下不晃。open 可以略超出 0..1，over 就是弹过头的那点。
 */
@Stable
private class InputFold {
    var open by mutableFloatStateOf(0f)
    var dock by mutableFloatStateOf(0f)
    var focused by mutableStateOf(false)
    val over: Float get() = open - open.coerceIn(0f, 1f)
    fun shape(): androidx.compose.ui.graphics.Shape {
        val o = open.coerceIn(0f, 1f)
        // 一行胶囊 27 → 展开成块 22，下面两角不再压平
        return RoundedCornerShape((27f - 5f * o).dp)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun rememberInputFold(chat: ChatState, pickerOpen: Boolean, density: androidx.compose.ui.unit.Density): InputFold {
    val fold = remember { InputFold() }
    val ime = WindowInsets.ime
    val goal = WindowInsets.imeAnimationTarget
    val latch = remember { booleanArrayOf(false) }
    val tall = remember { intArrayOf(0) }
    // 键盘进度 0..1：升起时看「要去的高度」；到位后锁住（切表情 / 语音面板高度变也不闪）；收起时按刚才最高的那次算
    val kb by remember(density) {
        derivedStateOf {
            val now = ime.getBottom(density); val to = goal.getBottom(density)
            if (to > 0) {
                tall[0] = maxOf(tall[0], to)
                if (now >= to) latch[0] = true
                if (latch[0]) 1f else (now.toFloat() / to).coerceIn(0f, 1f)
            } else {
                latch[0] = false
                if (tall[0] == 0) 0f else (now.toFloat() / tall[0]).coerceIn(0f, 1f)
            }
        }
    }
    // 有焦点 0.4 秒了还没有软键盘：外接键盘 / 悬浮窗，按展开处理
    var noSoft by remember { mutableStateOf(false) }
    LaunchedEffect(fold.focused) {
        noSoft = false
        if (fold.focused) { kotlinx.coroutines.delay(400); noSoft = goal.getBottom(density) == 0 && ime.getBottom(density) == 0 }
    }
    fun smooth(x: Float): Float { val k = ((x - .62f) / .38f).coerceIn(0f, 1f); return k * k * (3f - 2f * k) }
    val kbOpen = smooth(kb)
    val force = chat.draft.isNotEmpty() || chat.atts.isNotEmpty() || chat.editing >= 0 || chat.full || pickerOpen || ChatTools.open || (noSoft && fold.focused)
    val still = Toy.still()
    val open by androidx.compose.animation.core.animateFloatAsState(
        maxOf(kbOpen, if (force) 1f else 0f),
        if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(dampingRatio = .6f, stiffness = 300f), label = "inputOpen",
    )
    val dock by androidx.compose.animation.core.animateFloatAsState(
        kbOpen,
        if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(dampingRatio = .62f, stiffness = 380f), label = "inputDock",
    )
    fold.open = open
    fold.dock = dock
    return fold
}

/* ---------------- 选择模型抽屉（方案 1：无边框，选中项淡暖色块） ---------------- */

/**
 * 第 385 版：上面两页（ModelPicker.kt 的 ModelPages），下面深度思考钉住。「更多模型」按钮去掉了；
 * 没填 Key 的那家点「去填 Key」，配置小卡片（ProviderCard.kt）从深度思考上沿往上长，开着时抽屉压暗。
 */
@Composable
private fun ModelDrawer(open: Boolean, store: AssistantStore, compact: Boolean, onClose: () -> Unit) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    var searchFocused by remember { mutableStateOf(false) }
    var searchOwnsIme by remember { mutableStateOf(false) }
    LaunchedEffect(ime, density) {
        snapshotFlow { !searchFocused && ime.getBottom(density) == 0 }.collect { clear ->
            if (clear) searchOwnsIme = false
        }
    }
    fun releaseSearch() {
        if (searchFocused) {
            keyboard?.hide()
            focus.clearFocus()
        }
    }
    fun closeDrawer() {
        releaseSearch()
        onClose()
    }
    val shown by androidx.compose.animation.core.animateFloatAsState(
        if (open) 1f else 0f, tween(if (open) 320 else 220, easing = androidx.compose.animation.core.CubicBezierEasing(.2f, .8f, .2f, 1f)), label = "drawer",
    )
    val card = remember { ProviderCardState() }
    // 第 385 版：两页（ModelPicker.kt 的 ModelPages）。view = 第一页列哪一家；more = 在「所有模型」页。
    // 收起后等抽屉沉下去（260ms）再回到第一页、清空找型号，免得收的途中看见页面滑回去。
    var find by remember { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf(store.activeProvider) }
    LaunchedEffect(open) {
        if (open) { if (!more) view = store.activeProvider }
        else { releaseSearch(); kotlinx.coroutines.delay(260); find = ""; more = false; view = store.activeProvider }
    }
    var host by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var moreAt by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var anchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val dim by androidx.compose.animation.core.animateFloatAsState(if (card.open || card.sink) 1f else 0f, tween(260), label = "dim")
    androidx.activity.compose.BackHandler(enabled = card.open) { if (card.pid != null) card.back(store) else card.dismiss(store) }
    androidx.activity.compose.BackHandler(enabled = open && more && !card.open) { releaseSearch(); more = false }
    LaunchedEffect(open) { if (!open && card.open) card.dismiss(store) }
    LaunchedEffect(card.note) { if (card.note != null) { kotlinx.coroutines.delay(2200); card.note = null } }
    fun openCard() {
        val h = host; val m = moreAt
        if (h != null && m != null && m.isAttached) anchor = h.localBoundingBoxOf(m)
        card.show()
    }
    if (shown <= 0f && !card.open && !card.sink) return
    val sheet = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    Box(Modifier.fillMaxSize().onGloballyPositioned { host = it }) {
        // 暗幕：点空白处收起
        Box(
            Modifier.fillMaxSize().alpha(shown).background(Skin.scrim(.5f))
                .pointerInput(Unit) { detectTapGestures { closeDrawer() } },
        )
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            val h = maxHeight
            Column(
                Modifier
                    .widthIn(max = 560.dp).fillMaxWidth()
                    .graphicsLayer { translationY = (1f - shown) * h.toPx() * .6f; alpha = shown }
                    .drawWithContent {
                        drawContent()
                        if (dim > 0f) drawOutline(sheet.createOutline(size, layoutDirection, this), rgba(0, 0, 0, .4f * dim))
                    }
                    .background(Skin.sheet, sheet)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding((if (searchOwnsIme) WindowInsets.safeDrawing else WindowInsets.navigationBars).only(WindowInsetsSides.Bottom))
                    .heightIn(max = h * .88f),
            ) {
                // 上：把手；下面两页（选择模型 ⇄ 所有模型），只有列表那一段滚
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp).width(40.dp).height(4.dp).background(veil(.25f), RoundedCornerShape(2.dp)))
                ModelPages(
                    store, more, view, find,
                    onFind = { find = it }, onMore = { if (!it) releaseSearch(); more = it }, onView = { view = it },
                    onSearchFocus = { focused ->
                        searchFocused = focused
                        if (focused) searchOwnsIme = true
                    },
                    onPick = { pid, m -> store.use(pid, m); closeDrawer() },
                    onSetup = { id -> releaseSearch(); openCard(); if (id != null) card.openDetail(store, id) },
                    modifier = Modifier.weight(1f, fill = false),
                    onAdd = { releaseSearch(); openAddProvider(store) { id -> openCard(); card.openDetail(store, id) } },
                )
                // 下：思考档、自带搜索钉住不动（第 385 版去掉了上面那道线和「更多模型」按钮；没填 Key 的配置卡从这里往上长）
                Column(Modifier.onGloballyPositioned { moreAt = it }.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 14.dp)) {
                // 深度思考六档：液体色块，可点可拖
                ThinkSegment(Effort.spec(store.activeProvider, store.activeModel), store.effort()) { store.setEffort(it) }
                // 这个型号有自带搜索才长出开关（QwenSearch）：长出来 320ms 减速，收起 220ms 加速
                androidx.compose.animation.AnimatedVisibility(
                    QwenSearch.offered(store.activeProvider, store.activeModel),
                    enter = androidx.compose.animation.expandVertically(tween(320, easing = androidx.compose.animation.core.CubicBezierEasing(.05f, .7f, .1f, 1f))) +
                        androidx.compose.animation.fadeIn(tween(260, delayMillis = 60)),
                    exit = androidx.compose.animation.shrinkVertically(tween(220, easing = androidx.compose.animation.core.CubicBezierEasing(.3f, 0f, .8f, .15f))) +
                        androidx.compose.animation.fadeOut(tween(160)),
                ) { NativeSearchRow(store) }
                val note = card.note
                val noteA by androidx.compose.animation.core.animateFloatAsState(if (note != null) 1f else 0f, tween(200), label = "note")
                if (noteA > 0f) Txt(note ?: "", Page.accent, 12.sp, Modifier.fillMaxWidth().padding(top = 10.dp).alpha(noteA), align = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
        ProviderCardLayer(card, store, anchor) { card.sink = true; card.open = false; closeDrawer() }
    }
}

private val searchGlobe = Ic("M4 12h16M12 4c2.4 2.5 2.4 13.5 0 16M12 4c-2.4 2.5-2.4 13.5 0 16", circles = listOf(floatArrayOf(12f, 12f, 8f)))

/** 选择模型面板里「千问自带搜索」那一行（原型 5ryWctBCsAJGzBfFf5nFyH）。 */
@Composable
private fun NativeSearchRow(store: AssistantStore) {
    val on = store.search()
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).background(veil(.06f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).background(Skin.accent.copy(alpha = .16f), CircleShape), contentAlignment = Alignment.Center) {
            SvgIcon(searchGlobe, Skin.accent, 17.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Txt("千问自带搜索", Page.ink, 14.5.sp)
            Txt(
                if (on) "开着：她自己判断要不要上网查，App 的搜索这轮不用" else "关着：照旧用「我的 → 联网搜索」里选的那家",
                Page.muted, 11.5.sp, Modifier.padding(top = 2.dp), lineHeight = 17.sp,
            )
        }
        Spacer(Modifier.width(10.dp))
        CardSwitch(on, "千问自带搜索") { store.setSearch(it) }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/** 回答下面「这次用了」：这一轮翻开过的本事，一样一个小标签，点了去看它。 */
@Composable
private fun UsedSkills(steps: List<ToolStep>) {
    val names = remember(steps) { steps.filter { it.name == Skills.OPEN }.flatMap { it.detail.split('、') }.map { it.trim() }.filter { it.isNotEmpty() }.distinct() }
    if (names.isEmpty()) return
    androidx.compose.foundation.layout.FlowRow(
        Modifier.padding(top = 2.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Txt("这次用了", Page.muted.copy(alpha = .55f), 11.5.sp, Modifier.padding(end = 2.dp))
        names.forEach { n ->
            val s = Skills.of().firstOrNull { it.title == n || it.id == n }
            PressSurface({ s?.let { Skills.show?.invoke(it.id) } }, Modifier.height(28.dp), shape = RoundedCornerShape(50), fill = veil(.06f), pressScale = .94f, label = n) {
                Row(Modifier.padding(start = 4.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    SkillTile(s?.id ?: n, n, 20.dp)
                    Spacer(Modifier.width(6.dp))
                    Txt(n, Page.ink.copy(alpha = .86f), 12.sp, maxLines = 1)
                }
            }
        }
    }
}

