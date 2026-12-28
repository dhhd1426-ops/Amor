package com.fuguang.lueying

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** 卡上能勾的一行。[cmd] 一行一条命令；[kit] 是不靠命令、Amor 自己会做的几样。 */
internal class AdbItem(val name: String, val note: String, val value: String, val done: String, val was: String, val cmd: String, val kit: String, on: Boolean, val x: JSONObject = JSONObject()) { var on by mutableStateOf(on) }

/** 跑起来以后的一行：哪一样、在哪台上。[st]：wait、run、ok、bad、un（恢复了）。 */
internal class AdbStep(val item: Int, val dev: Int, st: String = "wait", say: String = "") {
    var st by mutableStateOf(st); var say by mutableStateOf(say)
    /** 传文件传到哪了，-1 是不画。 */
    var at by mutableFloatStateOf(-1f)
}

/**
 * 聊天里的一张运行卡，从头到尾是同一张：等他勾（ask）→ 一条条跑（run）→ 结果（done），或者他说不用（drop）。
 * 她那一轮停在这里等结果；他过了很久才点、她那一轮早没了也照样能跑，结果就写在卡上。
 * 存在 files/adb/<id>.json，引用是 "adb:<id>"。
 */
internal class AdbJob(val id: String, val kind: String, val yes: String, val back: String, var devs: List<Int>, items: List<AdbItem>, val x: JSONObject = JSONObject()) {
    val items = mutableStateListOf<AdbItem>().apply { addAll(items) }
    val steps = mutableStateListOf<AdbStep>()
    var phase by mutableStateOf("ask")
    /** 正在恢复。 */
    var undoing by mutableStateOf(false)
    /** 翻文件：他选了怎么处理。 */
    var act = ""
    /** 虚拟定位选的地方变了、翻文件换了方向：[x] 不是界面状态，改完加一。 */
    var ver by mutableIntStateOf(0)
    fun spot(n: String, a: Double, o: Double) { x.put("n", n).put("a", a).put("o", o); ver += 1 }
    fun pace(p: Int) { x.put("p", p); ver += 1 }
    /** 翻文件：正在翻另一台的、没翻成的原因。 */
    var load by mutableStateOf("")

    /** 这一行现在什么样：在别处（「动过哪些地方」）恢复了的也算恢复。 */
    fun face(s: AdbStep): String = if (s.st == "ok" && kind != "rec" && AdbLog.of(id, s.dev, s.item).let { l -> l.isNotEmpty() && l.all { it.off } }) "un" else if (kind == "clip" && s.item > 0 && s.st == "ok" && steps.firstOrNull()?.let { face(it) } == "un") "un" else s.st

    /** 她在等的结果。 */
    @Volatile var end = CompletableDeferred<String>()

    fun save() { runCatching {
        val o = JSONObject().put("k", kind).put("y", yes).put("u", back).put("d", JSONArray(devs)).put("p", phase).put("x", x)
        o.put("i", JSONArray().apply { items.forEach { put(JSONObject().put("n", it.name).put("s", it.note).put("v", it.value).put("t", it.done).put("w", it.was).put("c", it.cmd).put("k", it.kit).put("o", it.on).put("x", it.x)) } })
        o.put("s", JSONArray().apply { steps.forEach { put(JSONObject().put("i", it.item).put("d", it.dev).put("s", it.st).put("t", it.say)) } })
        File(dir(), "$id.json").writeText(o.toString())
    } }

    // ---- 跑 ----

    fun no() { if (phase != "ask") return; phase = "drop"; save(); end.complete("对方点了「不用」，什么都没动。") }

    fun go() {
        if (phase != "ask") return
        phase = "run"
        if (kind == "gate") { steps += AdbStep(0, devs[0], "run"); save(); thread(name = "adb-gate") { AdbRun.gate(this, steps[0]) }; return }
        steps.clear()
        // 翻出来的文件可能有两百多个，只留选中的
        if (kind == "files") items.removeAll { !it.on }
        for (d in devs) items.forEachIndexed { i, it -> if (it.on) steps += AdbStep(i, it.x.optInt("d", d)) }
        save()
        thread(name = "adb-job") {
            synchronized(line) { runCatching { AdbRun.run(this) }.onFailure { e -> steps.filter { it.st == "wait" || it.st == "run" }.forEach { it.st = "bad"; it.say = DuoHost.raw(e) } } }
            phase = "done"; save(); end.complete(tell())
        }
    }

    /** 没成的再来一遍：传到一半断了的，从断的地方接着。 */
    fun again() {
        if (phase != "done") return
        phase = "run"
        val l = steps.filter { it.st == "bad" }; l.forEach { it.st = "wait"; it.say = "" }
        thread(name = "adb-job") { synchronized(line) { runCatching { AdbRun.run(this, l) } }; phase = "done"; save() }
    }

    /** 给她看的结果。 */
    fun tell(): String {
        val n = steps.count { it.st == "ok" }
        return steps.joinToString("\n", "他点了「${if (act == "keep") "存到下载" else if (act == "rm") "删除" else if (act == "send") "扔给另一台" else yes}」，${steps.size} 样里成了 $n 样：\n") { s -> val i = items[s.item]; "${if (s.st == "ok") "成了" else "没成"}｜${if (devs.size > 1 || s.dev == 1) name(s.dev) + "｜" else ""}${i.name}：${s.say}" } +
            (if (items.any { !it.on } && kind == "do") "\n没勾的没动：" + items.filter { !it.on }.joinToString("、") { it.name } else "") + "\n结果已经写在卡片上，不用再逐条复述，用一两句说清成没成、还差什么。没成的照实说。"
    }

    // ---- 恢复 ----

    /** 还能恢复的那几行。 */
    fun left(): List<AdbStep> = steps.filter { s -> s.st == "ok" && AdbLog.of(id, s.dev, s.item).any { !it.off && it.back.isNotEmpty() } }

    fun undo() {
        if (undoing) return
        undoing = true
        thread(name = "adb-undo") {
            synchronized(line) {
                for (s in left()) {
                    s.st = "run"
                    val r = AdbRun.restore(AdbLog.of(id, s.dev, s.item).filter { !it.off && it.back.isNotEmpty() }.map { it.seq }.toSet())
                    s.st = if (r.isEmpty()) "un" else "ok"; s.say = r.ifEmpty { "已恢复" }
                    Thread.sleep(120)
                }
            }
            undoing = false; save()
        }
    }

    companion object {
        const val PREFIX = "adb:"
        /** 同一时间只跑一张卡，两张一起改会把「原来的值」记乱。 */
        private val line = Any()
        private val live = java.util.concurrent.ConcurrentHashMap<String, AdbJob>()
        private fun dir() = File(Adb.ctx.filesDir, "adb").apply { mkdirs() }
        fun name(dev: Int) = if (dev == 0) Adb.name else AdbLink.peer

        fun make(kind: String, yes: String, back: String, devs: List<Int>, items: List<AdbItem>, x: JSONObject = JSONObject()): AdbJob {
            val j = AdbJob(java.lang.Long.toString(System.currentTimeMillis(), 36) + (0..999).random(), kind, yes, back, devs, items, x)
            live[j.id] = j; j.save()
            // 只留最近 120 张，更早的卡显示「过期」
            thread(name = "adb-tidy") { dir().listFiles { f -> f.name != "log.json" && f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }?.drop(120)?.forEach { it.delete() } }
            return j
        }

        fun get(ref: String): AdbJob? {
            val id = ref.removePrefix(PREFIX)
            live[id]?.let { return it }
            val o = runCatching { JSONObject(File(dir(), "$id.json").readText()) }.getOrNull() ?: return null
            fun list(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
            val j = AdbJob(id, o.optString("k"), o.optString("y"), o.optString("u"), o.optJSONArray("d")?.let { a -> (0 until a.length()).map { a.getInt(it) } } ?: listOf(0),
                list("i").map { AdbItem(it.optString("n"), it.optString("s"), it.optString("v"), it.optString("t"), it.optString("w"), it.optString("c"), it.optString("k"), it.optBoolean("o"), it.optJSONObject("x") ?: JSONObject()) }, o.optJSONObject("x") ?: JSONObject())
            list("s").forEach { j.steps += AdbStep(it.optInt("i"), it.optInt("d"), it.optString("s"), it.optString("t")) }
            j.phase = o.optString("p"); j.act = j.x.optString("act")
            // 跑到一半 Amor 没了：说清楚，别一直转
            if (j.phase == "run") { j.phase = "done"; j.steps.filter { it.st == "wait" || it.st == "run" }.forEach { it.st = "bad"; it.say = "跑到这儿 Amor 被关掉了，没做完" }; j.save() }
            // 等着开关的卡，那一轮早没了
            if (j.kind == "gate" && j.phase == "ask") j.phase = "drop"
            return live.putIfAbsent(id, j) ?: j
        }

        /** 虚拟定位停了（通知上点的、开关关了）：扫描还回去。 */
        fun mockOff() { val s = AdbLog.live().filter { it.key.startsWith("mock ") && it.back.isNotEmpty() }.map { it.seq }.toSet(); if (s.isNotEmpty()) AdbRun.restore(s)
            AdbLog.off(AdbLog.live().filter { it.key == "kit mock" }.map { it.seq }.toSet()) }
    }
}

/** 真正动手的地方：先记原来的值，再改，再读一遍核对。 */
internal object AdbRun {
    private fun sh(dev: Int, cmd: String, sec: Long = 20) = if (dev == 0) Adb.sh(cmd, sec) else AdbLink.sh(cmd, sec)
    private fun kit(dev: Int, name: String, on: Boolean) = JSONObject().put("op", "kit").put("name", name).put("on", on).let { if (dev == 0) Adb.kit(it) else AdbLink.call(it, 40_000).optString("why") }

    fun run(j: AdbJob, l: List<AdbStep> = j.steps.toList()) {
        // 另一台断了就别一条条等超时，后面的都算没改
        var cut = false
        for (s in l) {
            if (s.dev == 1 && cut) { s.st = "bad"; s.say = "断开了，没改"; continue }
            s.st = "run"
            val i = j.items[s.item]
            val r = runCatching { one(j, i, s) }.getOrElse { e -> if (s.dev == 1 && e is IOException && AdbLink.peek().first == "off") cut = true; "!" + if (cut) "断开了，没改" else DuoHost.raw(e) }
            s.at = -1f
            if (r.startsWith("!")) { s.st = "bad"; s.say = r.drop(1); Adb.log("${i.name} 没成：${s.say}") } else { s.st = "ok"; s.say = r }
            Thread.sleep(120)
        }
    }

    /** 做一样。成了返回写在行上的话，没成前面带「!」。 */
    private fun one(j: AdbJob, i: AdbItem, s: AdbStep): String {
        fun say(e: String, ok: String) = if (e.isEmpty()) ok else "!$e"
        fun log(key: String, back: String) = AdbLog.add(s.dev, j.id, s.item, i.name, i.was, i.done, key, back, "")
        return when (i.kit) {
            "" -> change(j, i, s)
            "a11y" -> { val had = s.dev == 0 && Adb.seeing; say(kit(s.dev, "a11y", true), if (had) "本来就开着" else "开着").also { if (!it.startsWith("!") && !had) log("kit a11y", "kit a11y") } }
            "keep" -> say(kit(s.dev, "keep", true), "盯着").also { if (!it.startsWith("!")) log("kit keep", "kit keep") }
            "mock" -> mock(j, i, s)
            "clip" -> clip(j, i, s)
            "file" -> file(j, i, s)
            "rec" -> {
                val set = i.x.getJSONArray("q").let { a -> (0 until a.length()).map { a.getLong(it) }.toSet() }
                say(restore(set), if (i.was.isEmpty()) "已恢复" else "恢复成${i.was}")
            }
            else -> "!这个版本还不会"
        }
    }

    private fun change(j: AdbJob, i: AdbItem, s: AdbStep): String {
        if (AdbRules.check(i.cmd).let { it.kind != AdbRules.CHANGE }) return "!这条不能跑"
        val did = ArrayList<Long>()
        for (p in AdbRules.changes(i.cmd)) {
            val old = if (p.read.isEmpty()) "" else sh(s.dev, p.read).let { if (it.cut) return "!没读到原来的值，没敢改" else it.out }
            // 本来就是那样：不用改，也没什么可恢复的
            if (p.good != null && p.read.isNotEmpty() && p.good.invoke(old)) continue
            val back = p.back(old)
            // 先记账再动手：改完马上断电也恢复得了
            val q = if (p.once) 0 else AdbLog.add(s.dev, j.id, s.item, i.name, i.was, i.done.ifEmpty { "改过" }, p.key, back, if (back.isEmpty()) p.gone.ifEmpty { "恢复不了" } else "")
            val r = runCatching { sh(s.dev, p.cmd, 180) }.getOrElse { if (q > 0) AdbLog.drop(q); throw it }
            val say = r.out.lowercase()
            // 有的命令失败了退出码也是 0
            val bad = r.cut || r.code != 0 || say.contains("exception") || say.startsWith("error") || say.startsWith("failure") || say.contains("unknown command")
            var good = !bad
            if (good && p.good != null && p.read.isNotEmpty()) { var t = 0; do { good = p.good.invoke(sh(s.dev, p.read).out); if (!good) Thread.sleep(300) } while (!good && ++t < 4) }
            if (!good) {
                if (q > 0) AdbLog.drop(q)
                val undone = did.isEmpty() || restore(did.toSet()).isEmpty()
                return "!" + (if (r.cut) "太久没做完" else if (bad) Adb.why(r.out) else if (p.cmd.startsWith("cmd power")) "系统没收，充着电时开不了省电" else "系统没收") + if (did.isEmpty()) "，保持原样" else if (undone) "，前面改的也还回去了" else "，前面改的还在"
            }
            if (q > 0) did += q
        }
        return if (did.isEmpty() && AdbRules.changes(i.cmd).none { it.once }) "本来就是这样" else i.done.ifEmpty { "好了" }
    }

    /** 恢复这几笔。返回空的是都好了，不然是第一个没成的原因。 */
    fun restore(seqs: Set<Long>): String {
        var err = ""
        for ((m, gone) in AdbRules.restore(AdbLog.marks(), seqs)) {
            val e = try {
                if (m.back.startsWith("kit ")) when (val k = m.back.drop(4)) {
                    "mock" -> { AdbMock.stop(); "" }
                    "clip" -> { AdbLink.clip(false); runCatching { AdbLink.call(JSONObject().put("op", "clipon").put("on", false), 12_000) }; "" }
                    else -> kit(m.dev, k, false)
                } else sh(m.dev, m.back, 120).let { val t = it.out.lowercase(); if (it.cut) "太久没做完" else if (it.code != 0 || t.contains("exception") || t.startsWith("error") || t.startsWith("failure")) Adb.why(it.out) else "" }
            } catch (x: Exception) { DuoHost.raw(x) }
            if (e.isEmpty()) AdbLog.off(gone) else if (err.isEmpty()) err = "没恢复成，$e"
        }
        return err
    }

    // ---- 等着打开、等着允许 ----

    fun gate(j: AdbJob, s: AdbStep) {
        val r = runCatching { if (j.items[0].kit == "on") open(s) else ask(s) }.getOrElse { DuoHost.raw(it) }
        if (r.isEmpty()) { s.st = "ok"; s.say = j.items[0].done } else { s.st = "bad"; s.say = r }
        j.phase = "done"; j.save(); j.end.complete(if (r.isEmpty()) "ok" else "没等到：$r。照实告诉他。")
    }

    private fun open(s: AdbStep): String {
        s.say = "正在连接"
        if (!Adb.on) Adb.set(true) else Adb.connect()
        val end = System.currentTimeMillis() + 600_000; var shown = false
        while (System.currentTimeMillis() < end) {
            if (!Adb.on) return "开关又关上了"
            when (Adb.state) {
                "ok" -> return ""
                "bad" -> return Adb.note.ifEmpty { "没连上" }
                "need" -> { s.say = "等你授权"; if (!shown) { shown = true; Handler(Looper.getMainLooper()).post { AppSheet.open { AdbSheet() } } } }
                else -> s.say = "正在连接"
            }
            Thread.sleep(400)
        }
        return "等了十分钟，还没授权"
    }

    private fun ask(s: AdbStep): String {
        val who = AdbLink.peer
        s.say = "在${who}上点「允许」"
        AdbLink.call(JSONObject().put("op", "ask"))
        val end = System.currentTimeMillis() + 180_000; var miss = 0
        while (System.currentTimeMillis() < end) {
            Thread.sleep(1500)
            val (st, note) = AdbLink.peek()
            when (st) { "ok" -> return ""; "no" -> return "${who}上点了不允许"; "grant" -> return note.ifEmpty { "允许了，但${who}自己还没授权无线调试" }; "off" -> if (++miss > 3) return note; else -> miss = 0 }
        }
        return "三分钟没人点"
    }

    // ---- 几样现成的 ----

    private fun mock(j: AdbJob, i: AdbItem, s: AdbStep): String {
        val o = j.x; val pkg = Adb.ctx.packageName
        val r = Adb.sh("cmd appops set $pkg android:mock_location allow")
        if (r.out.isNotEmpty() || !r.ok) return "!" + Adb.why(r.out)
        // 扫 Wi-Fi 和蓝牙会把真位置带出来：开着「随时扫描」的先关，记着还回去
        for (k in listOf("wifi_scan_always_enabled", "ble_scan_always_enabled")) {
            val old = Adb.sh("settings get global $k").out.trim(); if (old != "1") continue
            val q = AdbLog.add(0, j.id, s.item, "Wi-Fi 和蓝牙扫描", "开着", "关了", "mock $k", "settings put global $k 1", "")
            if (Adb.sh("settings put global $k 0").out.isNotEmpty()) { AdbLog.drop(q); Adb.log("扫描没关掉：$k") }
        }
        val e = AdbMock.start(o.optString("n"), o.optDouble("a"), o.optDouble("o"), o.optInt("p"))
        if (e.isNotEmpty()) { AdbJob.mockOff(); return "!$e" }
        AdbLog.add(0, j.id, s.item, "虚拟定位", "关着", AdbMock.place, "kit mock", "kit mock", "")
        // 地图 App 记着刚才的真位置，重开一次才会重新问
        Adb.sh("am force-stop com.autonavi.minimap; am kill com.tencent.mm")
        return AdbMock.place + AdbMock.PACE[o.optInt("p")].let { if (it.second > 0) "，${it.first}中" else "" }
    }

    private fun clip(j: AdbJob, i: AdbItem, s: AdbStep): String {
        when (i.x.optString("w")) { "pic" -> AdbClip.pics = true; "key" -> AdbClip.secrets = true
            else -> {
                AdbClip.pics = false; AdbClip.secrets = false
                val a = AdbLink.call(JSONObject().put("op", "clipon").put("on", true), 30_000).optString("why")
                AdbLink.clip(true); val b = AdbClip.wait()
                if (a.isNotEmpty() && b.isNotEmpty()) { AdbLink.clip(false); runCatching { AdbLink.call(JSONObject().put("op", "clipon").put("on", false), 12_000) }; return "!两台都读不到剪贴板：$b" }
                AdbLog.add(0, j.id, s.item, "剪贴板互通", "不通", "互通", "kit clip", "kit clip", "")
                // 主机那边要传过来，得等这台把长连接挂好
                repeat(40) { if (!AdbLink.linked) Thread.sleep(200) }
                return if (a.isNotEmpty()) "${Adb.name}复制的能过去，${AdbLink.peer}那边读不到" else if (b.isNotEmpty()) "${AdbLink.peer}复制的能过来，这台读不到" else if (!AdbLink.linked) "通了，${if (Duo.role == "screen") AdbLink.peer else "那边"}的还在接" else "两边都通了"
            } }
        // 另一台也要知道传不传图、传不传标成敏感的
        AdbLink.call(JSONObject().put("op", "clipset").put("pic", AdbClip.pics).put("key", AdbClip.secrets), 12_000)
        return if (AdbLink.clipOn) (if (i.x.optString("w") == "key") "也会传" else "两边都通了") else "!剪贴板没通"
    }

    private fun file(j: AdbJob, i: AdbItem, s: AdbStep): String {
        val p = i.x.optString("p"); val dev = s.dev
        return when (j.act) {
            "keep" -> (if (dev == 0) AdbFiles.keep(p) else AdbLink.call(JSONObject().put("op", "keep").put("path", p), 600_000).optString("why")).let { if (it.isEmpty()) "已存到下载" else "!$it" }
            "rm" -> (if (dev == 0) AdbFiles.remove(p) else AdbLink.call(JSONObject().put("op", "rm").put("path", p)).optString("why")).let { if (it.isEmpty()) "已删除" else "!$it" }
            else -> {
                s.at = 0f
                val to = AdbJob.name(1 - dev)
                try { if (dev == 1) AdbSend.get(p) { s.at = it } else AdbSend.put(if (p.startsWith("content:")) AdbSend.picked(Adb.ctx, Uri.parse(p)) else AdbSend.local(p)) { s.at = it }; "已到$to，核对过" }
                catch (e: Exception) { if (e is IOException && s.at in 0.01f..0.99f) throw IOException("断在 ${(s.at * 100).toInt()}%，已传的留着，再传一次就接上") else throw e }
            }
        }
    }
}
