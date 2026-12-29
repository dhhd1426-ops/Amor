package com.fuguang.lueying

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/**
 * 插着线时谁给谁供电。C 口的供电方向和数据方向是分开的，默认谁当主控谁供电，所以小米掉得快。
 * 兜里这台有 shell 权限，用系统自带的调试命令只换供电方向，数据方向不动：电多的给电少的供。
 * 命令是安卓的（UsbService.dump 的 set-port-roles），成不成要看两台的充电芯片，不成就记下来不再试。
 */
internal object DuoPower {
    /** 主机这头现在的方向，诊断用。空的是没读到。 */
    @Volatile var way = ""
        private set
    private var no = false      // 这一场换不了，别再试
    private var last = 0L

    fun level(ctx: Context) = ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    fun reset() { no = false; last = 0; way = ""; synchronized(eaten) { eaten.clear(); was = null } }

    private class Port(val id: String, val source: Boolean, val can: Boolean)

    /** 连着线的那个口。 */
    private fun port(): Port? {
        val t = DuoSh.shell("dumpsys usb ports")
        // 每个口一段，从 id= 开始；段里头一个 power_role 是现在的，后面的是能换成的
        for (s in t.split(Regex("""(?m)^\s*(?=(?:port=\{\s*)?id=)"""))) {
            val id = Regex("""\bid=([\w.:-]+)""").find(s)?.groupValues?.get(1) ?: continue
            if (!s.contains("connected=true")) continue
            val role = Regex("""\bpower_role=(\w+)""").find(s)?.groupValues?.get(1) ?: continue
            if (role == "source" || role == "sink") return Port(id, role == "source", s.contains("can_change_power_role=true"))
        }
        return null
    }

    private fun read(p: Port?) { way = when { p == null -> ""; p.source -> "正给另一台供电"; else -> "从另一台取电" } }

    /** [far] 是对面的电量。差 10% 以上才换，十分钟最多换一次；自己不到 20% 不往外供。 */
    @Synchronized fun balance(ctx: Context, far: Int, alive: () -> Boolean) {
        val p = port(); read(p)
        if (p == null || no || System.currentTimeMillis() - last < 600_000) return
        val me = level(ctx)
        val give = when { me - far >= 10 && me >= 20 -> true; far - me >= 10 || me < 20 -> false; else -> return }
        if (give == p.source) return
        if (!p.can) { no = true; Duo.note("供电方向换不了：充电芯片不支持"); return }
        last = System.currentTimeMillis()
        val r = DuoSh.shell("dumpsys usb set-port-roles ${p.id} ${if (give) "source" else "sink"} device")
        Thread.sleep(4000)
        val q = runCatching { port() }.getOrNull(); read(q)
        val done = q != null && q.source == give
        Duo.note(if (done) "供电换了方向：$way（这台 $me%，对面 $far%）" else "供电方向换不了：" + (r.lines().firstOrNull { it.contains("rror") || it.contains("nsupported") || it.contains("ismatch") || it.contains("ailed") }?.trim()?.take(120) ?: "系统没换"))
        // 换完线反而断了，这一场就不再碰
        if (!done || !alive()) no = true
    }

    // ---- 掉电快慢 ----

    @Volatile private var from: Pair<Long, Int>? = null
    /** 从这会儿起算每小时掉多少。 */
    fun mark(ctx: Context) { from = System.currentTimeMillis() to level(ctx) }

    // 对面看着的时候，空屏在和不在各用了多少：小时数、掉的百分点（按电量计的毫安时算，比整数百分比细）
    private val eaten = LinkedHashMap<String, FloatArray>()
    private var was: Triple<String, Long, Int>? = null
    /** 主机每十秒来一次。[kind] 是 null、或者正在充电，就不算。 */
    fun taste(ctx: Context, kind: String?) = synchronized(eaten) {
        val b = ctx.getSystemService(BatteryManager::class.java); val c = b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER); val now = android.os.SystemClock.elapsedRealtime()
        val old = was; was = if (kind == null || b.isCharging || c <= 0) null else Triple(kind, now, c)
        if (old == null || was == null || old.first != kind) return@synchronized
        val e = eaten.getOrPut(old.first) { FloatArray(2) }
        e[0] += (now - old.second) / 3600_000f; e[1] += (old.third - c) * level(ctx) / c.toFloat()
    }
    /** 不到十分钟的不准，不报。 */
    fun split(): String = synchronized(eaten) { eaten.filter { it.value[0] > .16f }.map { (k, v) -> "$k 每小时掉 ${"%.1f".format(v[1] / v[0])}%（量了 ${(v[0] * 60).toInt()} 分钟）" }.joinToString("，") }

    fun line(ctx: Context): String {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!
        val now = level(ctx)
        val rate = from?.let { (t, l) ->
            val h = (System.currentTimeMillis() - t) / 3600_000f
            // 不到一刻钟的不准，不报
            if (h < .25f) null else ((l - now) / h).toInt().let { if (it > 0) "每小时掉 $it%" else if (it < 0) "每小时涨 ${-it}%" else "没怎么掉" }
        }
        return listOfNotNull("$now%", "${b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10} 度", if (b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) "在充电" else "没在充电", rate).joinToString("，")
    }
}
