package com.fuguang.lueying

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 桌面沙眼的玩法从哪儿知道事情：电量、她在不在说话、光线、晃动、双机、下载、天气、铃、音乐、日子。
 * 眼睛露着才听，熄屏、藏起来全停（[on]、[off]）。在别的应用上头时（[move]）晃动、听歌、天气、过节都歇着：刷视频一直有声音，不能跟着跳个没完，也省电。
 * 离开那会儿发生的事（双机连上、下完了），回来补演一次。
 */
internal object EyeSense {
    val NAMES = listOf("电量", "消息", "助理", "会困", "看光", "摸它", "摇晕", "偷看", "双机", "进度", "天气", "到点", "听歌", "图标", "养熟", "沙化", "节日")

    /** 一对眼才有的。 */
    val PAIR = listOf("对眼", "媚眼", "怀疑", "硬撑")

    val mood = EyeMood()
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var app: Context? = null
    private var live = false
    private var watch: Job? = null
    private fun eye() = DeskEye.eye()
    private fun has(n: String) = DeskEye.plays(n)

    private var desk = false
    fun on(ctx: Context, home: Boolean) {
        if (live) return
        live = true; app = ctx.applicationContext; val c = app!!
        touched = SystemClock.uptimeMillis(); acted = touched
        tire()
        if (has("电量")) c.registerReceiver(power, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { cell(it, true) } else { mood.bat = 100; mood.plug = false }
        val sm = c.getSystemService(SensorManager::class.java)
        if (has("看光")) sm?.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sm.registerListener(light, it, SensorManager.SENSOR_DELAY_NORMAL, main) }
        desk = false; mood.lite = true; if (home) move(true)
        // 界面没起来过的时候没人替 Compose 发改动通知，自己发
        poke = Snapshot.registerGlobalWriteObserver { if (told.compareAndSet(false, true)) main.post { told.set(false); Snapshot.sendApplyNotifications() } }
        watch = scope.launch {
            launch { var was = -1; snapshotFlow { mind() }.collect { val m = if (has("助理")) it else 0; mood.mind = m; if (was > 0 && m == 0) eye()?.done() else eye()?.stir(); was = m } }
            launch { snapshotFlow { load() }.collect { v -> val p = if (has("进度")) v else -1f; mood.prog = p; if (p < 0 && loading && Downloads.list.count { it.state == 3 } > had) eye()?.blink(2); loading = p >= 0; had = Downloads.list.count { it.state == 3 }; eye()?.stir() } }
            launch { snapshotFlow { DuoStay.phase }.collect { p -> val now = p == "on"; if (has("双机") && p != "go" && now != duo) main.postDelayed({ if (now) eye()?.linked() else eye()?.cut() }, 500); if (p != "go") duo = now } }
        }
        if (has("到点")) due()
        eye()?.stir()
    }

    /** 到了桌面，或者去了别的应用。 */
    fun move(home: Boolean) {
        val c = app ?: return; if (!live || home == desk) return
        desk = home; mood.lite = !home; val sm = c.getSystemService(SensorManager::class.java); val am = c.getSystemService(AudioManager::class.java)
        if (home) {
            main.postDelayed(late, 1500)
            if (has("摇晕")) sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(shake, it, SensorManager.SENSOR_DELAY_UI, main) }
            if (has("听歌")) { am.registerAudioPlaybackCallback(tune, main); hear() }
        } else {
            main.removeCallbacks(late); main.removeCallbacks(clear); main.removeCallbacks(verse); sm?.unregisterListener(shake); runCatching { am.unregisterAudioPlaybackCallback(tune) }
            mood.sky = ""; mood.song = 0
        }
        eye()?.stir()
    }

    fun off() {
        if (!live) return
        move(false); live = false; val c = app ?: return
        main.removeCallbacks(bell)
        runCatching { c.unregisterReceiver(power) }
        c.getSystemService(SensorManager::class.java)?.let { it.unregisterListener(light) }
        watch?.cancel(); watch = null; poke?.dispose(); poke = null
        mood.lux = -1f; mood.mind = 0
    }

    private var poke: ObserverHandle? = null
    private val told = java.util.concurrent.atomic.AtomicBoolean()

    // —— 电量 ——
    private val power = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = cell(i, false) }
    private fun cell(i: Intent, first: Boolean) {
        val was = mood.plug; val b = mood.bat
        mood.bat = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / max(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)); mood.plug = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        if (!first && mood.plug && !was) eye()?.plugged() else if (!first && mood.plug && mood.bat == 100 && b < 100) eye()?.blink(2)
        eye()?.stir()
    }

    // —— 光：按人眼的感觉取对数，三百勒克斯（屋里开着灯）算平常 ——
    private val light = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            val v = (50 + 25 * log10(max(1f, e.values[0]) / 300)).coerceIn(0f, 100f); if (mood.lux < 0 || abs(v - mood.lux) > 3) { mood.lux = v; eye()?.stir() }
        }
    }

    // —— 晃：一秒里猛甩三下 ——
    private var hits = 0; private var hitAt = 0L; private var spunAt = 0L
    private val shake = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]); if (abs(g - SensorManager.GRAVITY_EARTH) < 9) return
            val now = SystemClock.uptimeMillis(); hits = if (now - hitAt < 500) hits + 1 else 1; hitAt = now
            if (hits >= 3 && now - spunAt > 4000) { hits = 0; spunAt = now; eye()?.dizzy() }
        }
    }

    // —— 音乐：只知道在放没放，节奏是眼睛自带的；隔一段当副歌，放开一点 ——
    private val tune = object : AudioManager.AudioPlaybackCallback() { override fun onPlaybackConfigChanged(l: MutableList<AudioPlaybackConfiguration>?) = hear() }
    private fun hear() {
        val on = Speech.playing.isEmpty() && app?.getSystemService(AudioManager::class.java)?.isMusicActive == true
        if (on == mood.song > 0) return
        mood.song = if (on) 1 else 0; main.removeCallbacks(verse); if (on) main.postDelayed(verse, 24_000); eye()?.stir()
    }
    private val verse = object : Runnable { override fun run() { mood.song = 3 - mood.song; main.postDelayed(this, if (mood.song == 2) 10_000 else 24_000) } }

    // —— 她 ——
    private fun mind(): Int {
        if (Speech.playing.isNotEmpty()) return 2
        val l = (listOfNotNull(Chats.current) + Chats.running.values).filter { it.busy }
        return if (l.isEmpty()) 0 else if (l.any { !it.thinking && it.partial.isNotEmpty() }) 2 else 1
    }

    private var loading = false; private var had = 0; private var duo = false
    /** 正在下的平均到哪了，按整数报，免得一直惊动。 */
    private fun load(): Float { val l = Downloads.list.filter { it.state == 1 || it.state == 2 }; return if (l.isEmpty()) -1f else (l.sumOf { it.frac.toDouble() } / l.size * 100).toInt().coerceIn(1, 99).toFloat() }

    // —— 到点：闹钟、倒计时、日历，前一分钟盯着你眨 ——
    private val bell = Runnable { eye()?.ring(); main.postDelayed({ if (live) due() }, 65_000) }
    private fun due() {
        val c = app ?: return; val now = System.currentTimeMillis(); main.removeCallbacks(bell)
        runCatching { Rings.init(c) }
        val l = Rings.all.map { RingData.next(it, now) }.filter { it > now }.toMutableList()
        thread(name = "eye-cal") {
            if (c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) runCatching { PhoneCalendar.list(c, now, now + 3 * 3600_000L).filter { !it.all && it.begin > now }.mapTo(l) { it.begin } }
            val at = l.minOrNull() ?: return@thread
            main.post { if (live && at - now < 3 * 3600_000L) { main.removeCallbacks(bell); main.postDelayed(bell, max(2500L, at - 60_000 - System.currentTimeMillis())) } }
        }
    }

    // —— 回到桌面稍等一下再演的：过节，不过节就看天气 ——
    private var skyAt = 0L; private var partyAt = 0L
    private val late = Runnable {
        val f = if (has("节日")) party() else -1; eye()?.charm = if (f < 0) EyeView.HEART else f
        val now = System.currentTimeMillis()
        if (f >= 0 && now - partyAt > 3600_000L) { partyAt = now; eye()?.show(f) } else if (has("天气") && now - skyAt > 600_000L) sky()
    }
    private val clear = Runnable { mood.sky = ""; eye()?.stir() }
    private fun sky() {
        val c = app ?: return
        fun put(o: JSONObject?) {
            if (!live || !desk || o == null || System.currentTimeMillis() - o.optLong("at") > 2 * 3600_000L) return
            val h = LocalTime.now().hour; val k = when (Wx.kind(o.optInt("c"))) { "rain" -> "rain"; "snow" -> "snow"; "sun" -> if (h in 9..16) "sun" else ""; else -> "" }
            skyAt = System.currentTimeMillis(); if (k.isEmpty()) return
            mood.sky = k; eye()?.stir(); main.removeCallbacks(clear); main.postDelayed(clear, if (k == "sun") 3500 else 9000)
        }
        val o = runCatching { JSONObject(Duo.get("desk-wx")) }.getOrNull()
        if (o != null && System.currentTimeMillis() - o.optLong("at") < 1800_000L) { put(o); return }
        thread(name = "eye-wx") { val n = runCatching { runBlocking { LocalTools.now(c) } }.getOrNull(); if (n != null) Duo.put("desk-wx", n.toString()); main.post { put(n ?: o) } }
    }
    /** 今天过不过节，眼珠里换什么；-1 不过。 */
    private fun party(): Int {
        val d = LocalDate.now(); val md = "${d.monthValue}-${d.dayOfMonth}"
        if (DeskEye.birthday.isNotEmpty() && md == DeskEye.birthday) return EyeView.CAKE
        val l = android.icu.util.ChineseCalendar(); val m = l.get(android.icu.util.Calendar.MONTH) + 1; val day = l.get(android.icu.util.Calendar.DAY_OF_MONTH); val leap = l.get(android.icu.util.Calendar.IS_LEAP_MONTH) == 1
        if (md == "2-14" || m == 7 && day == 7 && !leap) return EyeView.HEART
        val next = android.icu.util.ChineseCalendar().apply { add(android.icu.util.Calendar.DATE, 1) }
        if (md == "1-1" || m == 1 && day <= 3 && !leap || next.get(android.icu.util.Calendar.MONTH) == 0 && next.get(android.icu.util.Calendar.DAY_OF_MONTH) == 1) return EyeView.FIRE
        return -1
    }

    // —— 闲着的时候：夜里打瞌睡、偷看你、养熟了的眼神 ——
    private var touched = 0L; private var acted = 0L; private var gap = 25_000L
    fun touch() { touched = SystemClock.uptimeMillis() }
    /** 过了二十二点一点点困下来，凌晨四点最困，早上七点醒透。 */
    private fun tire() {
        fun e(x: Float): Float { val k = x.coerceIn(0f, 1f); return k * k * (3 - 2 * k) }
        val h = LocalTime.now().let { it.hour + it.minute / 60f }; val v = if (h < 7) h + 24 else h
        mood.night = if (!has("会困") || v < 22) 0f else if (v <= 28) e((v - 22) / 6) else 1 - e((v - 28) / 3)
    }
    fun idle() {
        if (!live) return
        tire(); val now = SystemClock.uptimeMillis()
        if (now - touched < 12_000 || now - acted < gap || mood.mind > 0 || mood.song > 0 || mood.sky.isNotEmpty()) return
        val days = ChronoUnit.DAYS.between(LocalDate.ofEpochDay(DeskEye.since), LocalDate.now()); val v = eye() ?: return; val l = ArrayList<() -> Unit>()
        if (has("会困") && mood.night > .1f) { l += { v.doze() }; l += { v.doze() } }
        if (has("偷看")) l += { v.sneak() }
        if (has("养熟")) { if (days >= 3) l += { v.wink() }; if (days >= 7) l += { v.arch() }; if (days >= 15) l += { v.show(EyeView.STAR) } }
        if (DeskEye.look.pair) {
            if (has("对眼")) l += { v.play(EyeView.CROSS) }; if (has("媚眼")) l += { v.play(EyeView.WINK) }; if (has("怀疑")) l += { v.play(EyeView.DOUBT) }
            if (has("硬撑") && mood.night > .1f) l += { v.play(EyeView.NOD) }
        }
        if (l.isEmpty()) return
        acted = now; gap = (20_000L + Random.nextLong(25_000L)) * if (desk) 1 else 4; l.random()()
    }
}
