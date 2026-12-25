package com.fuguang.lueying

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Amor 自己的闹钟和倒计时：不再交给系统时钟，所以卡片上的开关、改时间、她的声音都是真的。
 * 定时用 AlarmManager.setAlarmClock（系统时钟同一条路，省电、熄屏都拦不住），到点 [RingAlarm] → [RingLive] 前台服务放声音、震动，
 * 通知带整屏页（RingPage.kt），锁屏上直接亮起来。开机、更新、改时间、换时区后 [RingAlarm] 重新定一遍。
 */
object Rings {
    const val CH = "ring"
    const val CH_LOST = "ring-lost"
    const val STOP = "stop"
    const val MORE = "more"
    /** 再睡一会儿是多久；倒计时是再加多久。 */
    const val NAP = 10 * 60_000L
    const val PLUS = 60_000L
    private const val KEY = "rings-v1"

    private var app: Context? = null
    val all = mutableStateListOf<Ring>()
    /** 正在响的是哪个。 */
    var ringing by mutableStateOf("")
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 进程是被闹钟拉起来的也走这里：只读自己这一份，不碰别的。 */
    fun init(ctx: Context) {
        if (app != null) return
        val c = ctx.applicationContext; app = c
        c.getSystemService(NotificationManager::class.java)?.apply {
            createNotificationChannel(NotificationChannel(CH, "闹钟和倒计时", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "到点响铃。关掉这一类，锁屏上就弹不出来了。"; setSound(null, null); enableVibration(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC; setBypassDnd(true)
            })
            createNotificationChannel(NotificationChannel(CH_LOST, "响过了", NotificationManager.IMPORTANCE_DEFAULT))
        }
        runCatching { val a = JSONArray(Prefs(c).string(KEY) ?: "[]"); val now = System.currentTimeMillis(); for (i in 0 until a.length()) runCatching { RingData.read(a.getJSONObject(i)) }.getOrNull()?.let { if (!RingData.stale(it, now)) all.add(it) } }
    }

    private fun save() { app?.let { Prefs(it).putString(KEY, JSONArray(all.map { r -> r.json() }).toString()) } }
    fun get(id: String): Ring? = all.firstOrNull { it.id == id }
    fun newId() = System.currentTimeMillis().toString(36) + (100..999).random()

    /** 加一件或改一件：存下来、重新定时、需要她说话的先把那句话合成好。 */
    fun put(r: Ring) {
        val i = all.indexOfFirst { it.id == r.id }; val old = all.getOrNull(i)
        if (i >= 0) all[i] = r else all.add(r)
        save(); schedule(r)
        if (r.mode == 1 && (old == null || old.say != r.say || old.label != r.label || old.mode != 1 || !voice(r.id).exists())) bake(r)
    }
    fun drop(id: String) { val r = get(id) ?: return; if (ringing == id) stop(id); all.remove(r); save(); app?.let { cancel(it, id) }; runCatching { voice(id).delete() } }

    /* ---------- 定时 ---------- */

    private fun pi(ctx: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, ("ring$id").hashCode(), Intent(ctx, RingAlarm::class.java).setAction("ring").putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(ctx, 4310, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
    private fun cancel(ctx: Context, id: String) { runCatching { ctx.getSystemService(AlarmManager::class.java)?.cancel(pi(ctx, id)) } }

    fun schedule(r: Ring) {
        val ctx = app ?: return; val t = RingData.next(r, System.currentTimeMillis())
        if (t <= 0) { cancel(ctx, r.id); return }
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        runCatching { if (exact) am.setAlarmClock(AlarmManager.AlarmClockInfo(t, openApp(ctx)), pi(ctx, r.id)) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi(ctx, r.id)) }
            .onFailure { Pacts.log("闹钟没定上：${it.javaClass.simpleName} ${it.message.orEmpty().take(80)}") }
    }

    /** 开机、更新、改了系统时间、打开 App：全部重新定一遍；关机时错过的倒计时收成「到点了」，错过的一次性闹钟关上，都说一声。 */
    fun resync(ctx: Context) {
        init(ctx); val now = System.currentTimeMillis(); val lost = ArrayList<Ring>()
        all.toList().forEach { r ->
            if (r.id == ringing) return@forEach
            if (r.timer) { if (!r.done && r.endAt in 1..(now - 5_000)) { set(r.copy(done = true, endAt = 0, left = 0)); lost.add(r) } else schedule(r) }
            else if (r.on && r.days.isEmpty() && RingData.next(r, now) == 0L) { set(r.copy(on = false, again = 0)); lost.add(r) }
            else schedule(r)
        }
        lost.take(3).forEach { missed(ctx, it, "手机那会儿没开着，没响成") }
    }
    /** 只改状态，不动合成好的声音。 */
    private fun set(r: Ring) { val i = all.indexOfFirst { it.id == r.id }; if (i >= 0) { all[i] = r; save(); schedule(r) } }

    /* ---------- 卡片上能做的 ---------- */

    fun turn(r0: Ring, on: Boolean) { val r = get(r0.id) ?: r0; put(if (on) RingData.settle(r.copy(on = true), System.currentTimeMillis()) else r.copy(on = false, again = 0)) }
    fun time(r0: Ring, h: Int, m: Int) { val r = get(r0.id) ?: r0; if (r.h != h || r.m != m) put(RingData.settle(r.copy(h = h, m = m, on = true), System.currentTimeMillis())) }
    fun days(r0: Ring, days: List<Int>) { val r = get(r0.id) ?: r0; put(RingData.settle(r.copy(days = days.distinct().sorted()), System.currentTimeMillis())) }
    fun mode(r0: Ring, mode: Int) { val r = get(r0.id) ?: r0; put(r.copy(mode = mode)) }

    fun pause(r0: Ring) { val r = get(r0.id) ?: r0; if (r.endAt > 0) put(r.copy(left = RingData.left(r, System.currentTimeMillis()), endAt = 0)) }
    /** 从还剩 [left] 毫秒接着走（run = false 就停在那儿）。 */
    fun go(r0: Ring, left: Long, run: Boolean = true, total: Long = 0) {
        val r = get(r0.id) ?: r0; if (ringing == r.id) stop(r.id); val now = System.currentTimeMillis(); val all = if (total > 0) total else r.total; val v = left.coerceIn(0, all)
        val n = r.copy(total = all, done = v <= 0, left = v, endAt = if (run && v > 0) now + v else 0)
        put(n); if (v <= 0) app?.let { fire(it, r.id) }
    }

    /* ---------- 她的声音 ---------- */

    fun voice(id: String) = File(File(app!!.filesDir, "rings").apply { mkdirs() }, "$id.snd")
    fun line(r: Ring): String = r.say.ifBlank { if (r.timer) (if (r.label.isBlank()) "时间到了。" else "时间到了，${r.label}。") else if (r.label.isBlank() || "起床" in r.label) "该起床啦，别再睡了。" else "到点了，该${r.label.removePrefix("该")}了。" }
    private val baking = HashMap<String, Job>()
    private fun bake(r: Ring) {
        val ctx = app ?: return
        synchronized(baking) {
            baking.remove(r.id)?.cancel()
            baking[r.id] = io.launch {
                val f = voice(r.id); f.delete(); val t = Speech.clean(line(r))
                val b = runCatching { Speech.synth(t) }.getOrNull() ?: runCatching { SysVoice.synth(ctx, t) }.getOrNull() ?: return@launch
                val p = File(f.path + ".part"); p.writeBytes(b); p.renameTo(f)
            }
        }
    }

    /* ---------- 响 ---------- */

    fun fire(ctx: Context, id: String) {
        init(ctx); val r = get(id) ?: return; val now = System.currentTimeMillis()
        if (r.timer) { if (r.done && r.left > 0) return; set(r.copy(done = true, endAt = 0, left = 0)) }
        else set(r.copy(again = 0, on = r.days.isNotEmpty() && r.on))
        runCatching { ctx.startForegroundService(Intent(ctx, RingLive::class.java).putExtra("id", id).putExtra("at", now)) }
            .onFailure { e -> Pacts.log("响铃服务没开起来：${e.javaClass.simpleName} ${e.message.orEmpty().take(80)}"); runCatching { NotificationManagerCompat.from(ctx).notify(id, ID, note(ctx, r, loud = true)) } }
    }
    fun stop(id: String) { val ctx = app ?: return; RingLive.tries.remove(id); if (ringing == id) { ringing = ""; runCatching { ctx.stopService(Intent(ctx, RingLive::class.java)) } }; runCatching { NotificationManagerCompat.from(ctx).cancel(id, ID) } }
    /** 闹钟：再睡 10 分；倒计时：再加 1 分。 */
    fun more(id: String) {
        stop(id); val r = get(id) ?: return; val now = System.currentTimeMillis()
        if (r.timer) set(r.copy(done = false, total = PLUS, left = PLUS, endAt = now + PLUS)) else set(r.copy(again = now + NAP))
    }

    internal const val ID = 4311
    fun title(r: Ring) = if (r.timer) (if (r.label.isBlank()) "时间到了" else r.label) else RingData.hm(r.h, r.m) + (if (r.label.isBlank()) "" else " ${r.label}")

    private fun act(ctx: Context, id: String, what: String) = PendingIntent.getBroadcast(ctx, (id + what).hashCode(), Intent(ctx, RingAlarm::class.java).setAction(what).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** 正在响的那条通知：能整屏弹就整屏弹。loud = 服务开不起来时的后备，让通知自己响。 */
    internal fun note(ctx: Context, r: Ring, loud: Boolean = false): Notification {
        val page = PendingIntent.getActivity(ctx, ("page" + r.id).hashCode(), Intent(ctx, RingPage::class.java).putExtra("id", r.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val ch = if (!loud) CH else "ring-loud".also {
            ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(it, "闹钟（后备）", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()); enableVibration(true)
            })
        }
        return NotificationCompat.Builder(ctx, ch).setSmallIcon(R.drawable.ic_notify).setContentTitle(title(r)).setContentText(line(r))
            .setCategory(NotificationCompat.CATEGORY_ALARM).setPriority(NotificationCompat.PRIORITY_MAX).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true).setAutoCancel(false).setShowWhen(true).setContentIntent(page).setFullScreenIntent(page, true)
            .addAction(0, if (r.timer) "再加 1 分" else "再睡 10 分", act(ctx, r.id, MORE)).addAction(0, if (r.timer) "知道了" else "起来了", act(ctx, r.id, STOP)).build()
    }
    internal fun missed(ctx: Context, r: Ring, why: String) {
        val n = NotificationCompat.Builder(ctx, CH_LOST).setSmallIcon(R.drawable.ic_notify).setContentTitle(title(r)).setContentText(why).setAutoCancel(true).setContentIntent(openApp(ctx)).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(r.id, ID + 1, n) }
    }

    /* ---------- 还差什么才响得了 ---------- */

    class Fix(val title: String, val go: (Context) -> Unit)
    private fun open(c: Context, vararg i: Intent) { for (x in i) if (runCatching { c.startActivity(x.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return }
    private fun pkg(c: Context) = Uri.parse("package:" + c.packageName)
    /** 只列真的会让它不响的，都好了就是空的。 */
    fun needs(ctx: Context): List<Fix> = buildList {
        val nm = ctx.getSystemService(NotificationManager::class.java); val am = ctx.getSystemService(AlarmManager::class.java); val au = ctx.getSystemService(AudioManager::class.java)
        val appNote = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        if (nm?.areNotificationsEnabled() == false || nm?.getNotificationChannel(CH)?.importance == NotificationManager.IMPORTANCE_NONE) add(Fix("打开通知，锁屏才弹得出来") { open(it, appNote) })
        if (Build.VERSION.SDK_INT >= 31 && am?.canScheduleExactAlarms() == false) add(Fix("允许「闹钟和提醒」") { open(it, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg(it)), Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg(it))) })
        if (Build.VERSION.SDK_INT >= 34 && nm?.canUseFullScreenIntent() == false) add(Fix("允许整屏弹出来") { open(it, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg(it)), appNote) })
        if (au != null && au.getStreamVolume(AudioManager.STREAM_ALARM) <= au.getStreamMinVolume(AudioManager.STREAM_ALARM)) add(Fix("闹钟音量是最小的") { open(it, Intent(Settings.ACTION_SOUND_SETTINGS)) })
        Keep.needs(ctx).filter { it.key != "exact" }.forEach { s -> add(Fix(s.title) { s.go(it) }) }
        // 小米另有两样自己的权限查不到开没开：点过一次就不再列
        val mi = listOf("xiaomi", "redmi", "poco").any { it in (Build.MANUFACTURER + " " + Build.BRAND).lowercase() }
        if (mi && Prefs(ctx).string("ring-mi") != "1") add(Fix("允许锁屏显示、后台弹出") { c ->
            Prefs(c).putString("ring-mi", "1")
            open(c, Intent("miui.intent.action.APP_PERM_EDITOR").setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")).putExtra("extra_pkgname", c.packageName), Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg(c)))
        })
    }
}

/** 到点、通知上的按钮、开机和改时间：都到这里。 */
class RingAlarm : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Rings.init(ctx); val id = intent.getStringExtra("id").orEmpty()
        when (intent.action) { "ring" -> Rings.fire(ctx, id); Rings.STOP -> Rings.stop(id); Rings.MORE -> Rings.more(id); else -> Rings.resync(ctx) }
    }
}

/** 开机、更新后那几个系统广播走这个（要对外开着，所以单独一个，不认 id）。 */
class RingBoot : BroadcastReceiver() { override fun onReceive(ctx: Context, intent: Intent) { Rings.resync(ctx) } }

/** 响着的时候开着的前台服务：放声音、震动、到时候自己停。 */
class RingLive : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var mp: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    private var wake: PowerManager.WakeLock? = null
    private var show: Job? = null
    private var id = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Rings.init(this); val r = Rings.get(intent?.getStringExtra("id").orEmpty())
        if (r == null) { stopSelf(); return START_NOT_STICKY }
        // 前一个还在响又来一个：前一个先记成「响过了」，换这个响
        if (id.isNotEmpty() && id != r.id) Rings.get(id)?.let { Rings.missed(this, it, "响过了") }
        id = r.id; val n = Rings.note(this, r)
        runCatching { if (Build.VERSION.SDK_INT >= 34) startForeground(Rings.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(Rings.ID, n) }
            .onFailure { Pacts.log("响铃前台服务：${it.javaClass.simpleName} ${it.message.orEmpty().take(80)}"); runCatching { NotificationManagerCompat.from(this).notify(r.id, Rings.ID, Rings.note(this, r, loud = true)) }; stopSelf(); return START_NOT_STICKY }
        Rings.ringing = r.id
        if (wake == null) wake = runCatching { getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "amor:ring")?.apply { acquire(7 * 60_000L) } }.getOrNull()
        show?.cancel(); quiet(); show = scope.launch { ring(r) }
        return START_NOT_STICKY
    }

    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    private suspend fun ring(r: Ring) {
        buzz(r)
        if (r.mode != 2) {
            focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).build().also { f -> runCatching { getSystemService(AudioManager::class.java)?.requestAudioFocus(f) } }
            val f = Rings.voice(r.id); var spoke = false
            // 她先叫三遍；没合成好、放不出来就直接上铃声，绝不能不响
            if (r.mode == 1 && f.length() > 200) for (i in 0 until 3) { if (!say(f)) break; spoke = true; delay(1_600) }
            tone(if (spoke) .5f else .25f)
        }
        val until = if (r.timer) 60_000L else 5 * 60_000L
        delay(until)
        // 没人理：倒计时留一条安静的；闹钟过 10 分钟自己再响，最多两回
        val n = tries.getOrDefault(r.id, 0)
        if (!r.timer && n < 2) { Rings.more(r.id); tries[r.id] = n + 1 } else { Rings.missed(this, r, if (r.timer) Rings.line(r) else "响过了，你没理"); Rings.stop(r.id) }
        stopSelf()
    }

    /** 放一遍她的话；放得出来返回真。 */
    private suspend fun say(f: File): Boolean = runCatching {
        val end = kotlinx.coroutines.CompletableDeferred<Boolean>()
        val p = MediaPlayer().apply { setAudioAttributes(attrs); setDataSource(f.path); setOnCompletionListener { end.complete(true) }; setOnErrorListener { _, _, _ -> end.complete(false); true } }
        mp = p; withContext(Dispatchers.IO) { p.prepare() }; p.start()
        val ok = kotlinx.coroutines.withTimeoutOrNull(20_000) { end.await() } ?: true
        runCatching { p.release() }; if (mp === p) mp = null; ok
    }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; false }

    /** 铃声：从小到大，二十秒到满。 */
    private suspend fun tone(from: Float) {
        val uris = listOfNotNull(RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
        for (u in uris) {
            val p = MediaPlayer(); val ok = runCatching { p.setAudioAttributes(attrs); p.setDataSource(this, u); p.isLooping = true; p.setVolume(from, from); withContext(Dispatchers.IO) { p.prepare() }; p.start() }.isSuccess
            if (!ok) { runCatching { p.release() }; continue }
            mp = p; scope.launch { for (i in 0..20) { val v = from + (1 - from) * i / 20f; if (mp !== p || runCatching { p.setVolume(v, v) }.isFailure) break; delay(1_000) } }
            return
        }
        Pacts.log("一个铃声都放不出来，只有震动")
    }

    private fun vibrator(): Vibrator? = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java)?.defaultVibrator else @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
    private fun buzz(r: Ring) {
        val w = if (r.timer) longArrayOf(0, 220, 160, 220, 900) else longArrayOf(0, 500, 400, 500, 1200)
        // 在后台震动要写明是闹钟，否则系统会拦
        runCatching { @Suppress("DEPRECATION") vibrator()?.vibrate(VibrationEffect.createWaveform(w, 0), attrs) }
    }
    private fun quiet() { runCatching { mp?.release() }; mp = null; runCatching { vibrator()?.cancel() }; focus?.let { f -> runCatching { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(f) } }; focus = null }

    override fun onDestroy() {
        scope.cancel(); quiet(); if (Rings.ringing == id) Rings.ringing = ""
        runCatching { wake?.let { if (it.isHeld) it.release() } }; wake = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object { /** 没人理的闹钟自己又响了几回。 */ internal val tries = HashMap<String, Int>() }
}
