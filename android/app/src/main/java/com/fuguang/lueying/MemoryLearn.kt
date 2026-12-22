package com.fuguang.lueying

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 回想：对话停下来以后，她把这一段从头看一遍，决定记忆要不要变。
 * 照 Claude App 和 RikkaHub：不是每句都记，而是整段看完再整理；能新增，也能改写、删掉旧的；
 * 只记对方自己说过、一个月后还用得上的事。剧情里发生的事、寒暄、一次性的问题都不记。
 */
object Reflect {
    /** 停手多久算这段聊完了。 */
    private const val QUIET = 90_000L
    /** 一次最多回看几条消息。 */
    private const val WINDOW = 16

    /** 不跟着页面走：离开聊天页也照样回想。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pendingConv: String? = null
    private var pendingJob: Job? = null
    private var pendingRun: (suspend () -> Unit)? = null
    /** 每段对话已经回想到第几条：存在 [Memory.seen] 里，重开 App 也接着上次往下看（第 357 版）。 */
    private val upTo get() = Memory.seen

    /** 攒够几轮就不等停手，马上回看（长聊时小结也跟得上，第 361 版）。 */
    private const val ROUNDS = 6

    /**
     * 每轮回答完调一次：等对方停手一会儿再回想。期间又说话就重新等；
     * 换到别的对话时，上一段马上回想，不等；上次回看后又聊满 [ROUNDS] 轮，也不等。
     */
    fun later(conv: String, msgs: List<ChatMsg>, rounds: Int = ROUNDS, run: suspend (List<ChatMsg>) -> Unit) {
        if (conv.isEmpty()) return
        val from = (upTo[conv] ?: 0).coerceAtMost(msgs.size)
        val window = msgs.subList(maxOf(from, msgs.size - WINDOW), msgs.size).toList()
        if (window.none { it.role == "user" }) return
        val block: suspend () -> Unit = { upTo[conv] = msgs.size; Memory.save(); run(window) }
        val prev = pendingRun
        pendingJob?.cancel()
        if (pendingConv != null && pendingConv != conv && prev != null) scope.launch { runCatching { prev() } }
        pendingConv = conv; pendingRun = block
        val wait = if (window.count { it.role == "user" } >= rounds) 0L else QUIET
        pendingJob = scope.launch {
            delay(wait)
            if (pendingRun === block) { pendingRun = null; pendingConv = null }
            runCatching { block() }
        }
    }

    /** App 退到后台：等着的那段马上回看，免得划掉 App 就漏了（第 361 版）。 */
    fun flush() {
        val b = pendingRun ?: return
        pendingJob?.cancel(); pendingRun = null; pendingConv = null
        scope.launch { runCatching { b() } }
    }

    /** 证件号、银行卡、手机号这类，提示词说了不记，写入前再硬拦一道（照 RikkaHub 的 MemoryContentGuard）。 */
    private val secret = listOf(
        Regex("\\d{17}[\\dXx]"),
        Regex("(?<!\\d)\\d{16,19}(?!\\d)"),
        Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)"),
        Regex("(密码|验证码|口令)\\s*[:：是为]?\\s*\\S{4,}"),
    )

    fun sensitive(s: String) = secret.any { it.containsMatchIn(s) }

    /* ---------- 第 345 版：记忆模型写「标题 + 正文」，每天整理，按周月年收拢 ---------- */

    /** 记忆模型的活一件一件做：记下、整理、收拢都改同一份记忆，不能同时动。 */
    private val lock = Mutex()
    private val kinds = setOf("about", "pref", "self", "lesson", "promise", "talk")
    private fun kindOf(s: String, fallback: String) = s.trim().lowercase().let { when { it in kinds -> it; it == "know" -> "talk"; else -> fallback } }

    private fun sys(her: Persona) = "你是${her.name}的记忆，替她记下和整理她记得的事。称${Memory.userCall}为“他”或他的名字，她自己用“我”。只输出 JSON，不要别的文字。"
    private fun today() = SimpleDateFormat("yyyy年M月d日 EEEE", Locale.CHINA).format(Date())

    /** 给记忆模型看的目录：编号、日期、类别、标题，不是周月年那份的带正文（截一截）；mark 里的标 *。 */
    private fun listing(p: Persona, mark: Set<String> = emptySet()): String {
        // 三层记忆：记忆模型只看得见她这一层（Mem3.sections），人和规矩那几类不归它管
        val secs = if (MemK.legacy) MemTree.sections(p).map { it.name to it.items } else Mem3.sections(p.items, Memory.userCall).map { it.name to it.items }
        if (secs.isEmpty()) return "（还没有）"
        return secs.joinToString("\n\n") { (name, items) ->
            "【$name】\n" + items.joinToString("\n") { m ->
                (if (m.id in mark) "* " else "- ") + "[${m.code}] ${MemTree.date(m)} · ${kindZh(m)}" +
                    (if (m.pin) " · 常驻" else "") + (if (m.by == "you") " · 他亲手写的" else "") + " · 标题：" + m.text +
                    (if (!m.span) "\n  正文：" + MemTree.body(m).replace("\n", " / ").take(if (m.id in mark) 1500 else 240) else "")
            }
        }
    }

    /** 给记忆模型看的类别名。旧版里 know 和 talk 都叫「聊过的」；三层记忆里 know 是「了解的」，单独一类。 */
    private fun kindZh(m: Mem): String = if (MemK.legacy || m.span) MemTree.kindZh(m.kind) else when (Mem3.sub(m)) { Mem3.PROMISE -> "答应的"; Mem3.KNOW -> "了解的"; Mem3.ME -> "自我认知"; else -> "聊过的" }

    /** 记忆模型读的写法、回的格式、看的最上层：三层记忆时写法后面接一句「这一本只记四小类」，格式和最上层都只算她这一层。 */
    private fun style(): String = if (MemK.legacy) MemModel.text else MemModel.text + "\n\n" + Mem3.scope(Memory.userCall)
    /** 替她写心里话得知道她是什么性子：她的系统提示词开头那一截。 */
    private fun nature(her: Persona): String = her.sys.trim().takeIf { it.isNotEmpty() }?.let { "\n她是什么样的人（只用来拿准她的语气和性子，这里写过的不用再记）：\n" + it.take(1500) + "\n" }.orEmpty()
    private fun ops(): String = if (MemK.legacy) OPS else Mem3.OPS
    private fun top(p: Persona): List<Mem> = if (MemK.legacy) MemTree.top(p) else Mem3.top(p.items)

    /**
     * 三层记忆里她这一本没记上时的诊断（记忆页「她的记忆」里出诊断框）；记上了就清空。旧版记忆照旧不打扰。
     */
    var diag by mutableStateOf("")
        private set

    private fun failed(her: Persona, step: String, why: String) {
        diag = "她的记忆 · 没记上\n哪一步：$step\n完整报错：$why\n助理：${her.name}\n" + MemK.env()
    }

    private const val OPS = """输出：{"ops":[{"op":"add","kind":"pref","title":"…","body":"…","pin":false},{"op":"update","id":"编号","title":"…","body":"…","kind":"…","pin":false},{"op":"delete","id":"编号"}]}
kind 只能是 about（关于你）/ pref（你喜欢的，也包括他对她的纠正）/ lesson（我学会的，做事上的）/ self（关于我，她自己）/ talk（聊过的、发生的事）/ promise（答应你的）。
update 只写要改的字段；正文分段用换行。没什么要变就返回 {"ops":[]}。"""

    /** 聊完回头看这一段：新开、更新，或者不动。失败就算了，不打扰用户。 */
    suspend fun run(her: Persona, window: List<ChatMsg>, conv: String, convTitle: String) {
        // 停用了记忆（第 375 版）：不回看。聊天摘要第 394 版废弃，换成前情（Fold.kt）
        if (her.noteOn) lock.withLock {
            val who = Memory.userCall
            val talk = window.joinToString("\n") { (if (it.role == "user") "$who：" else "${her.name}：") + it.text.take(800) }.take(8000)
            val ask = """
${style()}

今天是 ${today()}。
${if (MemK.legacy) "" else nature(her)}
她现在的目录（方括号里是编号）：
${listing(her)}

刚聊完的这一段：
$talk

${ops()}
""".trim()
            if (MemK.legacy) MemModel.ask(sys(her), ask, 3000)?.let { raw -> apply(her, raw, conv, convTitle, emptySet()) }
            else {
                val raw = MemModel.ask(sys(her), ask, 3000)
                if (raw == null) { failed(her, "聊完回看", MemModel.lastError.ifBlank { "记忆模型没有回应" }) }
                else if (!apply(her, raw, conv, convTitle, emptySet())) { failed(her, "读记忆模型的回答", "回的不是能读的 JSON：" + raw.take(400)) }
                else { diag = "" }
            }
        }
    }

    /** 她当场记下的、你手写的、做事上记的一句：交给记忆模型写成标题 + 正文，或者并进说同一件事的那条。 */
    fun place(p: Persona, m: Mem) { scope.launch { runCatching { placeNow(p, m) } } }

    private suspend fun placeNow(p: Persona, m: Mem) {
        if (!p.noteOn) return
        lock.withLock {
            if (p.items.none { it.id == m.id }) return
            val ask = """
${style()}

今天是 ${today()}。

她刚记下一件事：目录里标 * 的那条（编号 ${m.code}），现在只有原话。${if (m.by == "you") "这是他亲手写下的，正文用他的原话，一个字不改，只在前面加一句时间。" else ""}

她的目录：
${listing(p, setOf(m.id))}

把标 * 的这条写好：是新的事，就 update 它，给标题、正文、类别、要不要常驻；和目录里另一条说的是同一件事，就把内容并进那条（update 那条），再 delete 标 * 的这条。

${ops()}
""".trim()
            val raw = MemModel.ask(sys(p), ask, 2000) ?: return
            apply(p, raw, m.conv, m.convTitle, setOf(m.id))
        }
    }

    /**
     * 每天第一次来找她（发出第一句时调）：后台把之前还没整理过的理一遍，再把过完的周、月、年收拢。
     * 按聊过的那天算：今天新记的留到下次来再理。
     */
    fun daily(p: Persona) {
        val today = MemTree.dayKey(System.currentTimeMillis())
        // 两种记忆都按天整理她的记忆本：旧版是整本，三层记忆是她自己的那一层（MemK 那几类不按天收拢）
        if (!p.noteOn || p.tidyDay == today || p.id in tidying) return
        // 理完才标「今天理过」；中途失败的，今天之后发消息再试，一天最多 3 次（第 357 版）
        val key = p.id + today
        val n = tries[key] ?: 0
        if (n >= 3) return
        tries[key] = n + 1
        tidying += p.id
        scope.launch {
            val ok = runCatching { tidy(p) }.getOrDefault(false)
            runCatching { roll(p) }
            if (ok) { p.tidyDay = today; Memory.save() }
            tidying -= p.id
        }
    }

    private val tidying = mutableSetOf<String>()
    private val tries = mutableMapOf<String, Int>()

    /** 理完（或没有要理的）返回 true；记忆模型没回、回的不是能读的 JSON，返回 false，这批不标「已整理」。 */
    private suspend fun tidy(her: Persona): Boolean {
        val start = MemTree.dayStart(System.currentTimeMillis())
        repeat(20) {
            val ok = lock.withLock {
                val batch = top(her).filter { !it.done && !it.span && it.at < start }.sortedBy { it.at }.take(10)
                if (batch.isEmpty()) return true
                val ids = batch.map { it.id }.toSet()
                val ask = """
${style()}

今天是 ${today()}。现在是每天的整理：目录里标 * 的那几条还没整理过。

${listing(her, ids)}

把标 * 的这几条理一遍，对照整个目录：
- 和别的条说的是同一件事：并成一条（update 留下的那条，可以改标题、补正文），delete 多余的。
- 被后来的话推翻了、过时了、事情已经办完不再有用的：改掉或删掉。
- 标题不够准、类别贴错的改过来；正文不合上面写法的（抒情多、事实少、没有层次），照写法重写。
- 他亲手写的，原话不改。
${if (MemK.legacy) "" else Mem3.tidy(Memory.userCall)}
- 大多数条目不用动。

${ops()}
""".trim()
                val raw = MemModel.ask(sys(her), ask, 4000) ?: return@withLock false
                if (!apply(her, raw, "", "", emptySet())) return@withLock false
                ids.forEach { id -> val i = her.items.indexOfFirst { it.id == id }; if (i >= 0) her.items[i] = her.items[i].copy(done = true) }
                Memory.save()
                true
            }
            if (!ok) return false
        }
        return true
    }

    /** 收拢：过完的周归成「这一周」，过完的月把几周归成「这个月」，过完的年把几个月归成「这一年」。 */
    private suspend fun roll(her: Persona) {
        val now = System.currentTimeMillis()
        up(her, "week", "周", MemTree.weekStart(now), { MemTree.weekStart(it) }, { s -> s + 7 * MemTree.DAY - 1 }) { if (MemK.legacy) !it.rule && !it.span && it.done else Mem3.rolls(it) && it.done }
        up(her, "month", "个月", MemTree.monthStart(now), { MemTree.monthStart(it) }, { s -> Calendar.getInstance().apply { timeInMillis = s; add(Calendar.MONTH, 1) }.timeInMillis - 1 }) { it.kind == "week" }
        up(her, "year", "年", MemTree.yearStart(now), { MemTree.yearStart(it) }, { s -> Calendar.getInstance().apply { timeInMillis = s; add(Calendar.YEAR, 1) }.timeInMillis - 1 }) { it.kind == "month" }
    }

    private suspend fun up(her: Persona, kind: String, unit: String, current: Long, startOf: (Long) -> Long, endOf: (Long) -> Long, pick: (Mem) -> Boolean) {
        val groups = lock.withLock { top(her).filter(pick).groupBy { startOf(it.at) }.filterKeys { it < current }.toSortedMap() }
        for ((start, ms) in groups) {
            lock.withLock {
                val live = ms.mapNotNull { m -> her.items.firstOrNull { it.id == m.id } }
                if (live.isEmpty()) return@withLock
                // 这一段已经归过一份（后来又理出几天）：并进那份，重写
                val old = top(her).firstOrNull { it.kind == kind && it.at == start }
                val all = (old?.let { MemTree.kids(her, it) }.orEmpty() + live).distinctBy { it.id }.sortedBy { it.at }
                val ask = """
今天是 ${today()}。把下面这一${unit}里的记忆归成一份「这一$unit」，以后她先看这一份，需要细节再往下翻。

${all.joinToString("\n\n") { "[${it.code}] ${MemTree.date(it)} · ${MemTree.kindZh(it.kind)} · ${it.text}\n" + MemTree.body(it) }}

写一份：
- title：一句话，说清这一${unit}里最要紧的是什么。
- body：她的第一人称，他用名字或「他」，照事实，不添不猜。先总说这一${unit}里哪些时候聊过，再分几块说发生了什么、有什么变化；比下面每条概括，答应了还没做的事要写上。分段用换行。
输出：{"title":"…","body":"…"}
""".trim()
                val raw = MemModel.ask(sys(her), ask, 2500) ?: return@withLock
                val o = obj(raw) ?: return@withLock
                val title = o.optString("title").trim().trimEnd('。').take(60)
                val body = o.optString("body").trim().take(3000)
                if (title.isEmpty() || body.isEmpty()) return@withLock
                val span = if (old != null) old.copy(text = title, diary = body).also { n -> her.items[her.items.indexOf(old)] = n }
                else Mem("${System.currentTimeMillis()}-$kind", title, "", start, "", "", kind, "her", diary = body, done = true, till = endOf(start)).also { her.items.add(it) }
                live.forEach { m -> val i = her.items.indexOfFirst { it.id == m.id }; if (i >= 0) her.items[i] = her.items[i].copy(under = span.id) }
                Memory.save()
            }
        }
    }

    /**
     * 读记忆模型回的 JSON：取第一个 { 到最后一个 }，字符串里夹着的真换行、制表符换成转义再读（org.json 遇到会整份读不懂）。
     */
    private fun obj(raw: String): JSONObject? {
        val s = raw.substringAfter('{', "").substringBeforeLast('}', "").ifEmpty { return null }
        val b = StringBuilder("{")
        var inStr = false; var esc = false
        for (ch in s) {
            if (inStr) {
                when {
                    esc -> { b.append(ch); esc = false }
                    ch == '\\' -> { b.append(ch); esc = true }
                    ch == '"' -> { b.append(ch); inStr = false }
                    ch == '\n' -> b.append("\\n")
                    ch == '\r' -> {}
                    ch == '\t' -> b.append("\\t")
                    else -> b.append(ch)
                }
            } else { if (ch == '"') inStr = true; b.append(ch) }
        }
        b.append('}')
        return runCatching { JSONObject(b.toString()) }.getOrNull()
    }

    /** 读懂了记忆模型的回答就返回 true（哪怕没什么要改）。 */
    private fun apply(her: Persona, raw: String, conv: String, convTitle: String, mark: Set<String>): Boolean {
        val ops = obj(raw)?.optJSONArray("ops") ?: return false
        val now = System.currentTimeMillis()
        var changed = false
        for (i in 0 until ops.length()) {
            val o = ops.optJSONObject(i) ?: continue
            val title = o.optString("title").trim().trimEnd('。').take(60)
            val body = o.optString("body").trim().take(3000)
            // 三层记忆：只动得了她这一层的条目，人和规矩那几类就算编号对上了也不碰
            val pool = if (MemK.legacy) her.items.toList() else Mem3.own(her.items)
            val old = o.optString("id").trim().trim('[', ']', '#', '*', ' ').takeIf { it.isNotEmpty() }?.let { c -> pool.firstOrNull { it.code == c } }
            when (o.optString("op")) {
                "add" -> {
                    if (title.isEmpty() || sensitive(title) || sensitive(body) || her.items.any { it.text == title }) continue
                    // 三层记忆：记成人和规矩那几类的不收（Mem3.kind 返回 null），那些 MemK 在记
                    val k = if (MemK.legacy) kindOf(o.optString("kind"), "talk") else Mem3.kind(o.optString("kind"), Mem3.TALK) ?: continue
                    her.items.add(0, Mem("$now-$i", title, "", now, conv, convTitle, k, "her", diary = body, pin = MemK.legacy && o.optBoolean("pin"), scene = if (k == Lessons.KIND) Lessons.guessScene(title + body) else ""))
                    changed = true
                }
                "update" -> {
                    if (old == null || old.span || sensitive(title) || sensitive(body)) continue
                    val at = her.items.indexOf(old).takeIf { it >= 0 } ?: continue
                    val k = if (!o.has("kind") || old.kind.startsWith(Mem.TAG)) old.kind
                    else if (MemK.legacy) kindOf(o.optString("kind"), old.kind) else Mem3.kind(o.optString("kind"), old.kind) ?: old.kind
                    // 他亲手写的：原话不改（第一次写正文时照原话加时间，由模型照提示词做）
                    val keep = old.by == "you" && old.diary.isNotBlank()
                    her.items[at] = old.copy(
                        text = title.ifEmpty { old.text },
                        diary = if (keep || body.isEmpty()) old.diary else body,
                        kind = k, pin = if (o.has("pin")) o.optBoolean("pin") else old.pin,
                        scene = if (k == Lessons.KIND && old.scene.isEmpty()) Lessons.guessScene(title + body) else old.scene,
                    )
                    changed = true
                }
                "delete" -> {
                    if (old == null || old.span || (old.by == "you" && old.id !in mark)) continue
                    changed = her.items.remove(old) || changed
                }
            }
        }
        if (changed) Memory.save()
        return true
    }
}
