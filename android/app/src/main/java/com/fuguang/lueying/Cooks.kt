package com.fuguang.lueying

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject

/**
 * 步骤卡做到哪了。要等的那一步就是一个倒计时（[Rings]）：同一套响铃、锁屏整屏、她的声音，App 关了也照样响。
 * 等完了往下走一步，那个倒计时就收掉（正在响的也停）。
 */
object Cooks {
    private const val KEY = "cooks-v1"
    private const val KEEP = 80
    internal const val ID = "ck"
    private var app: Context? = null
    private val all = mutableStateMapOf<String, CookAt>()

    fun init(ctx: Context) {
        if (app != null) return
        val c = ctx.applicationContext; app = c; Rings.init(c); CookTools.init(c)
        runCatching {
            val o = JSONObject(Prefs(c).string(KEY) ?: "{}")
            o.keys().forEach { k -> o.optJSONObject(k)?.let { q -> val g = q.optJSONArray("g"); all[k] = CookAt(q.optInt("i").coerceAtLeast(0), q.optInt("n", 1).coerceAtLeast(1), if (g == null) emptySet() else (0 until g.length()).map { g.optInt(it) }.toSet(), q.optLong("t")) } }
        }
        // 做到一半就搁下的：停着的倒计时过两天就不留了
        val now = System.currentTimeMillis(); Rings.all.filter { it.id.startsWith(ID) && it.endAt == 0L && now - it.made > 2 * 86_400_000L }.forEach { Rings.drop(it.id) }
    }
    private fun set(c: Cook, s: CookAt) {
        all[c.id] = s.copy(t = System.currentTimeMillis())
        if (all.size > KEEP) all.entries.sortedBy { it.value.t }.take(all.size - KEEP).map { it.key }.forEach { all.remove(it) }
        val o = JSONObject(); all.forEach { (k, v) -> o.put(k, JSONObject().put("i", v.i).put("n", v.n).put("g", JSONArray(v.got.toList())).put("t", v.t)) }
        app?.let { Prefs(it).putString(KEY, o.toString()) }
    }

    fun at(c: Cook): CookAt = (all[c.id] ?: CookAt(0, c.count)).let { if (it.i > c.steps.size) it.copy(i = c.steps.size) else it }
    private fun rid(c: Cook, i: Int) = "${c.id}-$i"
    /** 现在这一步的倒计时；没开始过、不用等的是空。 */
    fun ring(c: Cook): Ring? = Rings.get(rid(c, at(c).i))
    fun left(c: Cook, now: Long): Long { val q = c.steps.getOrNull(at(c).i) ?: return 0; return ring(c)?.let { RingData.left(it, now) } ?: (q.sec * 1000) }
    fun running(c: Cook, now: Long) = ring(c)?.let { !it.done && it.endAt > now } == true
    /** 这一步等完了，还没点下一步。 */
    fun fin(c: Cook, now: Long) = ring(c)?.let { it.done || it.endAt in 1..now } == true

    /** 到第 i 步去。等完的那步收掉；没等完就跳开的先停在那儿，点错了还能回来接着等。全做完了就都收掉。 */
    fun go(c: Cook, i: Int) {
        val s = at(c); val to = i.coerceIn(0, c.steps.size); val r = ring(c)
        if (r != null) { if (fin(c, System.currentTimeMillis())) Rings.drop(r.id) else if (r.endAt > 0) Rings.pause(r) }
        if (to == c.steps.size) c.steps.indices.forEach { Rings.drop(rid(c, it)) }
        set(c, s.copy(i = to))
    }
    fun portions(c: Cook, n: Int) = set(c, at(c).copy(n = n.coerceIn(1, 12)))
    fun tick(c: Cook, k: Int) { val s = at(c); set(c, s.copy(got = if (k in s.got) s.got - k else s.got + k)) }

    /** 开始等，或者停一下、接着等。 */
    fun toggle(c: Cook) {
        val i = at(c).i; val q = c.steps.getOrNull(i) ?: return; if (q.sec <= 0) return
        val r = ring(c); val now = System.currentTimeMillis()
        if (r == null) { val v = q.sec * 1000; Rings.put(Ring(rid(c, i), true, "${c.name} ${q.big}", q.big, q.say, total = v, left = v, endAt = now + v, who = c.who, made = now)); set(c, at(c)) }
        else if (r.done) return
        else if (r.endAt > 0) Rings.pause(r) else Rings.go(r, r.left)
    }

    /** 这张卡现在怎样，说给她听。 */
    internal fun brief(c: Cook): String {
        val s = at(c); val q = c.steps.getOrNull(s.i); val now = System.currentTimeMillis()
        val st = if (q == null || q.sec <= 0) "" else if (fin(c, now)) "，这步时间已经到了" else if (ring(c) == null) "，这步还没开始计时" else "，这步还剩 ${CookData.time((left(c, now) + 999) / 1000)}" + (if (running(c, now)) "" else "（停着）")
        return CookData.brief(c, s, st)
    }
}

/** 她出步骤卡用的工具。 */
object CookTools {
    const val GROUP = "cook"
    const val TOOL = "show_steps_card"
    private var app: Context? = null
    fun init(ctx: Context) { app = ctx.applicationContext }

    private fun str(d: String) = JSONObject().put("type", "string").put("description", d)
    private fun typed(t: String, d: String) = JSONObject().put("type", t).put("description", d)
    private fun list(d: String, req: List<String>, vararg p: Pair<String, JSONObject>) = JSONObject().put("type", "array").put("description", d)
        .put("items", JSONObject().put("type", "object").put("properties", JSONObject().apply { p.forEach { put(it.first, it.second) } }).put("required", JSONArray(req)))

    val spec = ToolSpec(
        TOOL, "出一张步骤卡，跟在你这条回复下面：一步一步带他动手做，要等的那步能在卡上计时，到点手机响。做菜、烘焙、冲咖啡、装家具、做手工、收拾东西都用它。",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("title", str("做的是什么，不超过 8 个字，如「肉松蛋糕」，不要带「制作步骤」"))
            .put("steps", list("按先后排好，通常 4 到 9 步，最多 ${CookData.MAX_STEPS} 步；一口气能做完的并成一步，要等的单独成一步", listOf("name", "seconds", "hint", "detail"),
                "name" to str("这步叫什么，2 到 5 个字，如「打发蛋白」"),
                "seconds" to typed("integer", "这步要干等多少秒，如烤 18 分钟写 1080；一直在动手、不用等的写 0。给的是一段时间就取短的那头"),
                "hint" to str("小卡上的一句，不超过 12 个字，如「提起来有小弯钩」"),
                "detail" to str("展开后看的：用量、火候、做到什么样算好，一到两句，不超过 60 个字"),
                "done" to str("等完那一下的大字，不超过 5 个字，如「该翻面了」；不用等的不写"),
                "say" to str("等完时你开口对他说的一句，如「底下已经黄了，翻过来。」；不用等的不写")))
            .put("items", list("用料或零件，把要用到的都列上", listOf("name"),
                "name" to str("名字，如「低筋面粉」"), "amount" to typed("number", "数量，按 servings 那么多份算的总量；「适量」「少许」就不写"), "unit" to str("单位，如「克」「个」；没有数量时写「适量」「少许」")))
            .put("items_title", str("用料那一页叫什么：食材、用料、零件、工具"))
            .put("servings", typed("integer", "items 是按几份算的，如 2；不分份数的不写"))
            .put("serving_unit", str("份数的单位，一个字，如「份」「张」「杯」「盘」；装家具这类不分份数的不写"))
            .put("end", str("全做完时的大字，不超过 5 个字，如「开吃」"))
            .put("end_line", str("全做完时小字的一句，不超过 12 个字，如「趁热，烫嘴才香」")))
            .put("required", JSONArray(listOf("title", "steps", "items"))),
    )

    fun system(call: String) = "$call 要动手做一样东西，问怎么做、制作步骤、做法、教程、怎么装、带着他做（「肉松蛋糕制作步骤」「教我做葱花饼」「书架怎么装」），就用 $TOOL 出一张步骤卡，不要把步骤和用料写成长段的字。" +
        "只是问那是什么、好不好吃、为什么会塌、某一步的细节，或者手机电脑里怎么设置，照常用话答，不出卡。" +
        "时间、用量写准，没把握的先查。卡会自动跟在你这条回复下面，步骤、用料、时间都在卡上，回复里只用平常的口气说一两句最要紧的，不重复步骤，不列清单。他要改口味、换份量以外的做法，改好了再出一张。"

    /** 最近那张卡写了什么、做到哪：他接着问「下一步」「面粉多少」时她答得上。隔得远了就不带。 */
    fun note(refs: List<String>): String = refs.lastOrNull { CookData.isRef(it) }?.let { CookData.parse(it) }?.let { "\n" + Cooks.brief(it) + " 他问到就照这个答；卡上的计时由他自己点，你开不了。" }.orEmpty()

    const val LIVE = "正在理步骤"
    fun doneTitle(a: JSONObject) = "理好了步骤「${a.optString("title").trim().take(12)}」"

    suspend fun run(a: JSONObject, pid: String, onCard: (String) -> Unit): ToolOut {
        val now = System.currentTimeMillis(); val (c, why) = CookData.build(a, Cooks.ID + Rings.newId(), pid, now)
        if (c == null) return ToolOut("卡没出成：$why。改好再调一次。", failed = true)
        onCard(CookData.ref(c))
        return ToolOut("步骤卡「${c.name}」已经放好，${c.steps.size} 步，会跟在你这条回复下面。现在用一两句话收尾，别把步骤再写一遍。" + (if (c.steps.any { it.sec > 0 }) app?.let { ClockTools.gaps(it) }.orEmpty() else ""))
    }
}
