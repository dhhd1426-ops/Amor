package com.fuguang.lueying

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 她手边的找书下书（原型 UszjP239qkLVSxij68q4ni）：
 * book_search 用所有开着的书源搜 → book_download 挑目录最全、第一章正文像样的书源开始下，聊天里落一张下载卡（bk:）；
 * book_sources_find 拿书源合集挨个试，能用的才装上，落一张「书源 +N」卡（bs:）。
 * 搜书、挑书源、试书源的进度写在思考过程那一行上（onDetail）。
 */
object BookTools {
    const val SEARCH = "book_search"
    const val DOWNLOAD = "book_download"
    const val FIND = "book_sources_find"
    const val GROUP = "book"
    val names = setOf(SEARCH, DOWNLOAD, FIND)

    const val P_BOOK = "bk:"
    const val P_SRC = "bs:"
    const val P_FIND = "bf:"

    private fun str(d: String) = JSONObject().put("type", "string").put("description", d)

    val specs = listOf(
        ToolSpec(
            SEARCH,
            "用他开着的书源搜一本小说（默认全部一起搜，sources 写了就只搜点名的那几个）（网文、出版书都行），按书名 + 作者合并，给出每本有几个书源、最新章节、简介。下之前先搜。",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("name", str("书名，可以只写一部分"))
                .put("author", str("作者，知道就写，用来排除同名的书"))
                .put("sources", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "只搜这几个书源：写书源名字里的字，比如「番茄」「起点」。他点名只用哪个书源、别用哪些以外的，就写上；不写就搜所有开着的"))
                .put("threads", JSONObject().put("type", "integer").put("description", "同时搜几个书源，1 到 64，默认 8。他说到并发、线程、搜快一点 / 慢一点、别太猛，或者你自己看书源很多（几百个以上）8 个搜不过来、网站老是拒绝要放慢，就写上；写了会记住，之后都用这个数"))).put("required", JSONArray().put("name")),
        ),
        ToolSpec(
            DOWNLOAD,
            "把 $SEARCH 搜到的一本书下到他手机上：自动挑目录最全、第一章正文完整的书源，在后台一章章下。聊天里会落一张下载卡，下完卡上能导出 txt 或 epub。",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("n", JSONObject().put("type", "integer").put("description", "$SEARCH 结果里的编号"))).put("required", JSONArray().put("n")),
        ),
        ToolSpec(
            FIND,
            "书源不够用、搜不到、都打不开的时候，找新的书源：拿书源合集（Legado 格式），每个用一本常见的书试搜、试读第一章，能用的才装上。聊天里会落一张「书源 +N」卡。最多要三分钟。",
            JSONObject().put("type", "object").put("properties", JSONObject()
                .put("urls", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))
                    .put("description", "书源合集的链接（返回 Legado 书源 JSON 的那种，legado://import 链接也行），比如你上网查到的；不写就用 App 自带的几份公开合集"))
                .put("probe", str("拿来试的书名，选一本到处都有的，比如他想看的那本；不写用「斗破苍穹」"))),
        ),
    )

    fun system(call: String): String =
        "你能替${call}找小说、下到他手机上（用的是 Legado「阅读」格式的书源，他装了 ${BookStore.count()} 个，开着 ${BookStore.onCount()} 个）。" +
            "搜书是并发的：现在同时搜 ${BookStore.threads} 个书源（默认 8），每个书源最多等 15 秒、整体 40 秒，有 5 个书源搜到就提前收。他提到并发、线程、快慢，你听懂了就在 $SEARCH 里写 threads 改，不用他说具体数字；他没说，你也可以自己看情况调（书源很多搜不完就调高，网站老拒绝就调低），调了跟他说一句。" +
            "他点名只用某个书源（「只用番茄搜」）：在 $SEARCH 的 sources 里写上那个名字，这次就只搜它，之后 $DOWNLOAD 也只从它下；没有对得上的书源会告诉你开着的有哪些，照实跟他说。" +
            "他要找哪本书：先 $SEARCH，搜到的书会一本本显示在聊天里，他可以自己点开看、下载。他明说了要下下来、书名和作者又对得上，你就直接 $DOWNLOAD；他只是找找看、或者同名不同作者分不清，就说一句搜到了哪几本让他挑，不要替他下，也不要把书名再列一遍。" +
            "下载会自己挑书源、在后台接着下，聊天里有张卡，你不用念章节，说一句从哪个书源下、多少章就行。" +
            "一个书源都没有、搜不到、或者挑不出能用的，用 $FIND 找新书源（可以先上网查书源合集的链接传给它），找好了再搜一次。" +
            "书源里的书是网站上的，版权归作者；他问起来照实说。"

    /** 最近一次搜书的结果：book_download 的 n 指它。 */
    @Volatile private var last: List<BookStore.Found> = emptyList()

    suspend fun run(n: String, a: JSONObject, onCard: (String) -> Unit, onDetail: (String) -> Unit): ToolOut = when (n) {
        SEARCH -> search(a, onCard, onDetail)
        DOWNLOAD -> download(a, onCard, onDetail)
        else -> find(a, onCard, onDetail)
    }

    private suspend fun search(a: JSONObject, onCard: (String) -> Unit, say: (String) -> Unit): ToolOut {
        val name = a.optString("name").trim().trim('《', '》')
        if (name.isEmpty()) return ToolOut("没写书名", failed = true)
        BookStore.load()
        // sources：模型有时直接写成一个字符串，也认
        val only = a.optJSONArray("sources")?.let { arr -> (0 until arr.length()).map { arr.optString(it).trim() } }.orEmpty().ifEmpty { listOfNotNull((a.opt("sources") as? String)?.trim()) }.filter { it.isNotEmpty() }
        val pool = BookStore.pick(only)
        val on = pool.size
        if (on == 0 && only.isNotEmpty()) return ToolOut(JSONObject().put("result", "开着的书源里没有名字带「${only.joinToString("、")}」的").put("open", JSONArray(BookStore.pick(emptyList()).take(40).map { it.bookSourceName })).put("next", "照 open 里的名字再写一次 sources；要的那个不在里面，就是没装或者关着，让他在「我的 › 书源」里打开").toString())
        if (on == 0) return ToolOut(JSONObject().put("result", "一个能搜书的书源都没开").put("next", "用 $FIND 找书源").toString())
        if (a.has("threads")) withContext(Dispatchers.Main) { BookStore.useThreads(a.optInt("threads", 0)) }
        say("$name · $on 个书源")
        // 聊天里先落下这次搜索的位置：书卡边搜边出（BookFinder.FindCard），前三本显示，其余折叠
        val live = withContext(Dispatchers.Main) { BookFinder.liveBegin(name) }
        onCard(P_FIND + name)
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val res = BookStore.search(name, a.optString("author").trim().ifEmpty { null }, { list -> main.post { if (live.searching) BookFinder.liveUpdate(live, list) } }, only) { done, total, hit -> say("$name · $total 个书源，搜完 $done 个，$hit 个有结果") }
        val found = res.found
        val how = "同时 ${res.threads} 个" + "，${res.total} 个书源搜了 ${res.done} 个" + (if (res.early) "，够 5 个书源有这本就收了" else "") + if (only.isNotEmpty()) "；只搜了：" + pool.take(8).joinToString("、") { it.bookSourceName } else ""
        last = found
        synchronized(said) { said[SEARCH + name] = "搜了《${name.take(14)}》· ${found.sumOf { it.hits.size }} 个结果" }
        withContext(Dispatchers.Main) { BookFinder.liveEnd(live, found, res.total) }
        if (found.isEmpty()) return ToolOut(JSONObject().put("result", "$on 个书源都没搜到「$name」").put("next", "换个写法再搜，或者用 $FIND 找新书源").put("how", how).toString())
        return ToolOut(JSONObject().put("how", how).put("ui", "搜到的书已经一本本显示在聊天里了（前三本，其余折叠在「还有 N 本」里）：他点哪本就打开详情，能看简介、目录、在线看、下载全本").put("books", JSONArray(found.mapIndexed { i, f ->
            JSONObject().put("n", i + 1).put("name", f.name).put("author", f.author).put("sources", f.hits.size)
                .apply { f.latest?.let { put("latest", it.take(40)) }; f.kind?.let { put("kind", it.take(30)) }; f.intro?.let { put("intro", it.take(120)) } }
        })).toString())
    }

    private suspend fun download(a: JSONObject, onCard: (String) -> Unit, say: (String) -> Unit): ToolOut {
        val i = a.optInt("n", 0) - 1
        val f = last.getOrNull(i) ?: return ToolOut("没有第 ${i + 1} 本：先用 $SEARCH 搜", failed = true)
        val p = BookStore.choose(f, say)
        if (p == null) {
            synchronized(said) { said[DOWNLOAD + f.name] = "《${f.name.take(14)}》没找到能用的书源" }
            return ToolOut(JSONObject().put("result", "${f.hits.size} 个书源都没拿到能看的正文（目录打不开、正文是空的或乱码）").put("why", BookStore.chooseWhy.take(900)).put("next", "用 $FIND 找新书源再试").toString())
        }
        val d = withContext(Dispatchers.Main) { BookStore.start(p) }
        say("开始下载 · ${p.src.bookSourceName}")
        onCard(P_BOOK + d.id)
        synchronized(said) { said[DOWNLOAD + f.name] = "开始下《${f.name.take(14)}》" }
        return ToolOut(JSONObject().put("result", "开始下了：${d.total} 章，从「${p.src.bookSourceName}」下，后台接着下").put("ui", "聊天里有张下载卡，走着进度，下完卡上有「导出 txt」「导出 epub」").toString())
    }

    private suspend fun find(a: JSONObject, onCard: (String) -> Unit, say: (String) -> Unit): ToolOut {
        val urls = a.optJSONArray("urls")?.let { arr -> (0 until arr.length()).map { arr.optString(it).trim() }.filter { it.startsWith("http") || it.startsWith("legado://") } }.orEmpty()
        val probe = a.optString("probe").trim().trim('《', '》').ifEmpty { "斗破苍穹" }
        val r = BookStore.find(urls, probe, say)
        synchronized(said) { said[FIND] = if (r.added.isEmpty()) "没找到能用的书源" else "装了 ${r.added.size} 个书源" }
        if (r.added.isNotEmpty()) onCard(P_SRC + r.added.size)
        return ToolOut(JSONObject().put("result", when {
            r.candidates == 0 -> "合集里没有新的书源（都装过了，或者链接打不开）"
            r.added.isEmpty() -> "${r.candidates} 个候选拿「$probe」试了 ${r.tested} 个，一个都不能用"
            else -> "${r.candidates} 个候选拿「$probe」试了 ${r.tested} 个，${r.added.size} 个能用，已经装上，其余的没装"
        }).put("installed", BookStore.count()).apply { if (r.added.isEmpty()) put("why", r.why).put("ui", "我的 › 书源 顶上有一个诊断框，写着每个书源卡在哪一步") }.apply { if (r.added.isNotEmpty()) put("ui", "聊天里有张「书源 +${r.added.size}」卡，点开是全部书源，每个有开关") }.toString())
    }

    private val said = HashMap<String, String>()

    fun liveTitle(n: String) = when (n) { SEARCH -> "正在搜书"; DOWNLOAD -> "正在挑书源"; else -> "正在找书源" }
    fun doneTitle(n: String, a: JSONObject): String = synchronized(said) {
        when (n) {
            SEARCH -> said[SEARCH + a.optString("name").trim().trim('《', '》')]
            DOWNLOAD -> last.getOrNull(a.optInt("n", 0) - 1)?.let { said[DOWNLOAD + it.name] }
            else -> said[FIND]
        }
    } ?: when (n) { SEARCH -> "搜了书"; DOWNLOAD -> "下了书"; else -> "找了书源" }
    fun failTitle(n: String) = when (n) { SEARCH -> "书没搜成"; DOWNLOAD -> "书没下成"; else -> "书源没找成" }
    fun detail(n: String, a: JSONObject) = when (n) { SEARCH -> a.optString("name"); DOWNLOAD -> last.getOrNull(a.optInt("n", 0) - 1)?.name.orEmpty(); else -> a.optString("probe") }
}
