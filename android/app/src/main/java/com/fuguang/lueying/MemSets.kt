package com.fuguang.lueying

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * 换整套记忆时怎么分、怎么合。纯逻辑，MemSetsTest 直接测：换过去再换回来，一条不多、一条不少。
 *
 * 一位助理的「整套」= 她那本里她自己的四小类（聊过的、答应的、了解的、自我认知；人和规矩那几类、做事经验不算，原地不动）
 * + MemK 里记在她名下的（全局的、别人名下的不动）。全局的那些和用户画像是大家共用的，换的时候不碰：
 * 她用着别人写的那一套时只是看不见它们（KMem.seenBy、MemK.system）。
 */
object MemSwap {
    fun herOut(items: List<Mem>): List<Mem> = items.filter { !it.rule }

    /** 留下人和规矩那几类，放进 [set]；整本照记下的时间新的在前（记忆本一向是新的插在最前面）。 */
    fun herIn(items: List<Mem>, set: List<Mem>): List<Mem> = (items.filter { it.rule } + set).sortedByDescending { it.at }

    fun kOut(items: List<KMem>, aid: String): List<KMem> = items.filter { !it.global && it.aid == aid }

    /** 放进去的要是和留下的撞了编号（或者还没有编号），换一个新的（[fresh]）再放，不丢。 */
    fun kIn(items: List<KMem>, aid: String, set: List<KMem>, fresh: () -> String): List<KMem> {
        val keep = items.filter { it.global || it.aid != aid }
        val used = keep.mapTo(HashSet()) { it.id }
        val out = ArrayList<KMem>(keep)
        for (e in set) {
            var id = e.id
            while (id.isEmpty() || !used.add(id)) id = fresh()
            out += if (id == e.id) e else e.copy(id = id)
        }
        return out
    }
}

/**
 * 别的助理给她换上的一整套记忆（PeerMem 的 peer_memory_replace，原型 3cDu77pbDsHpHSB648z2fN）。
 *
 * 原来那套不删：换上别人写的那一套时，原来的原样收在这里（[kept]），记忆页顶上一行「换回原来的」（Mem3Ui）或者 peer_memory_restore 换回来。
 * 换回来以后，别人写的那一套（连同她那段时间新记的）留在手里给「撤销」用，下次启动就清掉。
 * 她用着别人写的那一套时：全局记忆和用户画像她看不见，新记的只记在她自己名下（MemK 里几处 MemSets.on）。
 *
 * 存储的先后是有讲究的（三样存在同一个 SharedPreferences 里，落盘顺序就是这里写的顺序）：
 * 原来那套任何时候都至少有一份落了盘——它要进「收着的」，先存这里再动现用的；它要回到现用的，先让现用的落盘再改这里。
 * 中途断了，最坏是多出一份，不会少。
 */
object MemSets {
    private const val KEY = "memsets-v1"

    /** 一位助理另收着的那一套。[fake] = 收着的是别人写的那套（刚换回原来的，留给撤销）；否则收着的是她原来的。[by] 是写那一套的助理。 */
    class Kept(val by: String, val at: Long, val fake: Boolean, val her: List<Mem>, val k: List<KMem>)

    /** 正用着别人写的那一套的助理：她的 id → 谁写的（Persona.id）。界面读这个。 */
    val live = mutableStateMapOf<String, String>()
    private val kept = HashMap<String, Kept>()
    private var prefs: Prefs? = null
    private var loaded = false

    /** 最近一次没做成是卡在哪（记忆页的诊断框）；做成一次就清。 */
    var diag by mutableStateOf("")

    fun on(aid: String): Boolean = aid.isNotEmpty() && live.containsKey(aid)

    /** 她现在用的那一套是谁写的；用着自己原来的就是空的。 */
    fun by(aid: String): String = live[aid].orEmpty()

    fun init(p: Prefs) {
        prefs = p
        if (loaded) return
        loaded = true
        val raw = p.string(KEY) ?: return
        try {
            val a = JSONObject(raw).optJSONArray("sets") ?: return
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                val aid = e.optString("aid")
                // 收着的是别人写的那套：上次换回原来以后留给撤销的，撤销的机会过去了，不再留
                if (aid.isEmpty() || e.optBoolean("fake")) continue
                kept[aid] = unpack(e)
                live[aid] = e.optString("by")
            }
        } catch (e: Exception) {
            // 读不出来：里面可能收着谁原来的那套记忆，原样另存一份再说，免得下一次保存把它盖掉
            p.putString("$KEY-broken", raw)
            diag = "收着的那套记忆读不出来，原样另存在 $KEY-broken 里。\n" + e.javaClass.simpleName + "：" + e.message.orEmpty().take(300) + "\n" + MemK.env()
        }
    }

    private fun pack(aid: String, s: Kept) =
        JSONObject().put("aid", aid).put("by", s.by).put("at", s.at).put("fake", s.fake)
            .put("her", JSONArray().apply { s.her.forEach { put(Memory.memJson(it)) } })
            .put("k", JSONArray().apply { s.k.forEach { put(MemK.entryJson(it)) } })

    private fun unpack(e: JSONObject): Kept {
        val her = e.optJSONArray("her")?.let { h -> (0 until h.length()).mapNotNull { h.optJSONObject(it) }.map { Memory.memOf(it) } }.orEmpty()
        val k = e.optJSONArray("k")?.let { h -> (0 until h.length()).mapNotNull { h.optJSONObject(it) }.mapNotNull { MemK.entryOf(it) } }.orEmpty()
        return Kept(e.optString("by"), e.optLong("at"), false, her, k)
    }

    /** 单独导出 / 导入一位（OnePack）：她正用着别人写的那套时，收着的原来那套也跟着走；null = 没有收着的。 */
    internal fun json(aid: String): JSONObject? = kept[aid]?.takeIf { !it.fake && on(aid) }?.let { pack(aid, it) }
    internal fun put(aid: String, o: JSONObject?) {
        if (o == null) { if (kept.remove(aid) == null && !live.containsKey(aid)) return; live.remove(aid) }
        else { kept[aid] = unpack(o); live[aid] = o.optString("by") }
        save()
    }

    private fun save() {
        val a = JSONArray()
        kept.forEach { (aid, s) ->
            a.put(pack(aid, s))
        }
        prefs?.putString(KEY, JSONObject().put("sets", a).toString())
    }

    /** 把 [her]、[k] 放成 [p] 现用的那一套；人和规矩那几类、全局的、别人名下的不动。 */
    private fun place(p: Persona, her: List<Mem>, k: List<KMem>) {
        val next = MemSwap.herIn(p.items, her)
        p.items.clear()
        p.items.addAll(next)
        Memory.save()
        MemK.swapOwn(p.id, k)
    }

    /**
     * 给 [p] 换上 [by] 写的一整套。她原来那套原样收着；已经用着别人写的一套时，收着的还是最早那份原来的，只把现用的换掉。
     */
    fun install(p: Persona, by: String, her: List<Mem>, k: List<KMem>) {
        val old = kept[p.id]
        val now = System.currentTimeMillis()
        kept[p.id] = if (old != null && !old.fake && on(p.id)) Kept(by, now, false, old.her, old.k)
        else Kept(by, now, false, MemSwap.herOut(p.items), MemSwap.kOut(MemK.items, p.id))
        save()
        live[p.id] = by
        place(p, her, k)
        diag = ""
    }

    /**
     * 现用的和收着的对调：用着别人写的那套 → 换回原来的；刚换回来 → 撤销，再换上别人写的那套。没有收着的就什么都不做。
     */
    fun exchange(p: Persona): Boolean {
        val s = kept[p.id] ?: return false
        val mine = Kept(s.by, s.at, !s.fake, MemSwap.herOut(p.items), MemSwap.kOut(MemK.items, p.id))
        if (s.fake) {
            // 现用的是原来那套，要进「收着的」：先存好，再换上别人写的
            kept[p.id] = mine
            save()
            live[p.id] = s.by
            place(p, s.her, s.k)
        } else {
            // 收着的是原来那套，要回到现用的：先让它在现用的里落盘，再把别人写的那套收起
            live.remove(p.id)
            place(p, s.her, s.k)
            kept[p.id] = mine
            save()
        }
        diag = ""
        return true
    }

    /** 她原来那套有几条（换回来的时候报个数）。 */
    fun keptCount(aid: String): Int = kept[aid]?.takeIf { !it.fake }?.let { it.her.size + it.k.size } ?: 0
}
