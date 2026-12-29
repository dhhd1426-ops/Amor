package com.fuguang.lueying

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * 界面卡住时停在哪一行。两头都记：自己盯着（人点了「等待」、后来又好了的，系统不留底），系统记下的「没有响应」也翻出来。
 * 只在 Amor 露着的时候盯，每秒问界面线程一声，[limit] 毫秒没应就把它的堆栈写进 files/stall.txt，留最近几次。
 */
internal object Stall {
    @Volatile var limit = 2500L
    private const val CUT = "\n\u2014\u2014\n"
    private lateinit var app: Context
    private lateinit var file: File
    private val main = Handler(Looper.getMainLooper())
    private val gate = Object()
    private var up = 0
    @Volatile private var where = ""

    fun init(c: Application) {
        if (::app.isInitialized) return
        app = c; file = File(c.filesDir, "stall.txt")
        c.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { synchronized(gate) { up++; gate.notifyAll() }; at(a) }
            override fun onActivityStopped(a: Activity) { synchronized(gate) { up-- } }
            override fun onActivityResumed(a: Activity) = at(a)
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        thread(name = "stall", isDaemon = true) { while (true) runCatching { look() } }
    }

    private fun at(a: Activity) { where = a.javaClass.simpleName + (if (a.isInMultiWindowMode) "，小窗或分屏" else "") + "，${a.resources.configuration.screenWidthDp}×${a.resources.configuration.screenHeightDp}" }

    private fun look() {
        synchronized(gate) { while (up <= 0) gate.wait() }
        val ok = CountDownLatch(1); val from = SystemClock.uptimeMillis()
        main.post { ok.countDown() }
        // 整个 App 被系统冻过再放开时，两边是一起醒的：再多给一点时间，别把冻住算成卡住
        if (!ok.await(limit, TimeUnit.MILLISECONDS) && !ok.await(300, TimeUnit.MILLISECONDS)) {
            val a = snap(); var b = ""
            if (!ok.await(3, TimeUnit.SECONDS)) b = snap()
            // 先写一份：再过一会儿可能就被关掉了
            val head = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date()) + "  $where"
            val body = a + if (b.isEmpty() || b == a) "" else "\n三秒后：\n$b"
            write("$head，还没好\n$body", false)
            ok.await()
            write("$head，卡了 ${"%.1f".format((SystemClock.uptimeMillis() - from) / 1000f)} 秒\n$body", true)
        }
        Thread.sleep(1000)
    }

    /** 界面线程停在哪；它在等锁时，占着锁的那条多半也在下面几条里。 */
    private fun snap(): String {
        val all = Thread.getAllStackTraces(); val me = main.looper.thread
        fun few(t: Thread, n: Int) = "[${t.name}] ${t.state}\n" + all[t].orEmpty().take(n).joinToString("\n") { "  " + short(it.toString()) }
        val rest = all.keys.filter { it !== me && it !== Thread.currentThread() && (it.state == Thread.State.BLOCKED || Regex("^(adb|duo|sand|bar|a11y)").containsMatchIn(it.name)) }.sortedByDescending { it.state == Thread.State.BLOCKED }.take(8)
        return few(me, 45) + rest.joinToString("") { "\n" + few(it, 7) }
    }
    private fun short(s: String) = s.replace("com.fuguang.lueying.", "").replace("androidx.compose.", "…").take(150)

    @Synchronized private fun write(s: String, again: Boolean) {
        val old = runCatching { file.readText() }.getOrDefault("").split(CUT).filter { it.isNotBlank() }.let { if (again) it.drop(1) else it }
        file.writeText((listOf(s.take(7000)) + old).take(4).joinToString(CUT))
    }
    fun wipe() { runCatching { file.delete() } }

    // ---- 系统记下的 ----

    private var read = 0L; private var said = ""

    /** 最近几次是怎么退的，最近一次「没有响应」停在哪。要读文件，别在界面线程上叫。 */
    @Synchronized private fun exits(c: Context): String {
        if (Build.VERSION.SDK_INT < 30) return ""
        val l = c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 16).filter { it.processName == c.packageName }
        val newest = l.firstOrNull()?.timestamp ?: return ""
        if (newest == read) return said
        val f = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        said = "最近几次退出：" + l.take(5).joinToString("；") { f.format(Date(it.timestamp)) + " " + WeExit.name(it.reason) }
        l.firstOrNull { it.reason == ApplicationExitInfo.REASON_ANR }?.let { x ->
            val t = runCatching { x.traceInputStream?.bufferedReader()?.use { r -> val b = CharArray(3_000_000); var n = 0; while (n < b.size) { val k = r.read(b, n, b.size - n); if (k < 0) break; n += k }; String(b, 0, n) } }.getOrNull()
            said += "\n${f.format(Date(x.timestamp))} 没有响应：${x.description.orEmpty().take(200)}\n" + (t?.let(::pick) ?: "系统没留堆栈")
        }
        read = newest
        return said
    }

    /** 从系统那一大份里挑：界面线程整段，占着它要的锁的那条，画面线程。 */
    fun pick(t: String): String {
        val parts = t.split("\n\n").filter { it.startsWith("\"") }
        val me = parts.firstOrNull { it.startsWith("\"main\"") } ?: return "堆栈里没找到界面线程"
        fun trim(s: String, n: Int) = s.lines().filterNot { it.startsWith("  | ") }.take(n).joinToString("\n") { short(it) }
        val held = Regex("held by thread (\\d+)").find(me)?.groupValues?.get(1)?.let { id -> parts.firstOrNull { it.lineSequence().first().contains(Regex(" tid=$id\\b")) } }
        val draw = parts.firstOrNull { it.startsWith("\"RenderThread\"") }
        return listOfNotNull(trim(me, 55), held?.let { trim(it, 25) }, draw?.let { trim(it, 14) }).joinToString("\n")
    }

    /** 诊断里的一段。没卡过、没不正常退过就很短。 */
    fun diag(c: Context): String = listOf(
        runCatching { exits(c.applicationContext) }.getOrDefault(""),
        runCatching { File(c.applicationContext.filesDir, "stall.txt").readText() }.getOrDefault("").let { if (it.isBlank()) "" else "界面卡住过：\n$it" },
    ).filter { it.isNotEmpty() }.joinToString("\n")
}
