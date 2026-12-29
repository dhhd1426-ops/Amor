package com.fuguang.lueying

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** 只在模拟器测试的包里有：从外面叫一声，把无线调试的每一样真跑一遍，结果写进 files/probe.txt。 */
class AdbProbe : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext; val op = i.getStringExtra("op").orEmpty(); val f = File(app.filesDir, "probe.txt")
        fun say(s: String) = synchronized(AdbProbe) { f.appendText(s + "\n") }
        fun test(n: String, g: () -> String) { val t0 = System.currentTimeMillis(); val r = runCatching(g).getOrElse { "!崩了 ${it.stackTraceToString().take(700)}" }; say((if (r.startsWith("!")) "✗ " else "✓ ") + n + "（${(System.currentTimeMillis() - t0) / 1000} 秒）：" + r.removePrefix("!")) }
        thread {
            Adb.sync(app)
            when (op) {
                // 没响应的那次：流沙主题、思考过程里看了手机两处、后面一张等着打开的卡
                "seed" -> {
                    Stall.limit = i.getLongExtra("limit", 700); Stall.wipe()
                    val st = ConvStore(Prefs(app)); val at = System.currentTimeMillis()
                    val j = AdbJob.make("do", "好", "恢复", listOf(0), listOf(AdbItem("系统动画", "调快一倍", "1×", "0.5×", "1×", "settings put global window_animation_scale 0.5", "", true)))
                    val think = "啊，他问的是安卓手机的无线调试（adb）——能不能用，先看看这台现在是什么样。".repeat(3)
                    val a = ChatMsg("assistant", "无线调试在这台是开着的。".repeat(12), think + "\n\n无线调试在这台（他正拿着的手机）是开着的（adb_wifi_enabled=1），可以直接用。", at = at, works = listOf(AdbJob.PREFIX + j.id), workAt = listOf(12), thinkMs = 14400,
                        steps = listOf(ToolStep(think.length, AdbTools.LOOK, "看了手机 2 处", "settings get global adb_wifi_enabled ; getprop ro.product.model")))
                    say("对话 " + st.save(null, listOf(ChatMsg("user", "可以无限调试吗", at = at - 60000), ChatMsg("assistant", "你说的是哪种？", at = at - 50000), ChatMsg("user", "是无线调试", at = at - 20000), a)))
                }
                "limit" -> { Stall.limit = i.getLongExtra("limit", 700); say("好") }
                "wipe" -> { Stall.wipe(); say("好") }
                "ask" -> { Adb.begin(); BarPad.show(); Thread.sleep(500); say("无障碍 ${PhoneA11y.live != null}，在等授权 ${Adb.asking}") }
                "eye" -> say(Adb.eye(true) + "|" + Adb.seeing)
                "stall" -> { say("流沙 " + SandLook.bad.replace('\n', ' ').take(200)); say(Stall.diag(app)) }
                "cmd" -> {
                    test("连上") { if (Adb.ensure()) Adb.word() else "!" + Adb.note + Adb.diag() }
                    test("退出码") { Adb.sh("ls /nope").let { "${it.code} ${it.out}" } + " / " + Adb.sh("true").code + " / 超时 " + Adb.sh("sleep 5", 1).cut }
                    for (s in listOf("settings put global window_animation_scale 0.5\nsettings put global transition_animation_scale 0.5", "settings put global amor_none 7", "cmd appops set com.android.camera2 RUN_ANY_IN_BACKGROUND ignore", "cmd appops set com.android.camera2 CAMERA ignore",
                        "pm suspend com.android.camera2", "pm disable-user com.android.camera2", "pm uninstall com.android.camera2", "pm revoke com.android.camera2 android.permission.CAMERA", "cmd deviceidle whitelist +com.android.camera2", "am set-standby-bucket com.android.camera2 rare",
                        "cmd uimode night yes", "wm density 380", "cmd notification set_dnd alarms", "cmd connectivity set-chain3-enabled true\ncmd connectivity set-package-networking-enabled false com.android.camera2", "cmd package compile -m speed -f com.android.camera2",
                        "pm trim-caches 1G", "svc wifi disable", "cmd power set-mode 1", "cmd location set-location-enabled false", "settings put system screen_brightness 5", "cmd appops set com.android.camera2 10008 allow", "pm suspend com.not.there")) {
                        fun now() = AdbRules.changes(s).joinToString("｜") { p -> if (p.read.isEmpty()) "-" else runCatching { Adb.sh(p.read).out.replace('\n', ' ').take(70) }.getOrElse { it.toString() } }
                        test(s.lines().last().take(60)) {
                            val a = now(); val j = AdbJob.make("do", "好", "恢复", listOf(0), listOf(AdbItem("样", "", "", "改好", "原样", s, "", true)))
                            j.go(); var n = 0; while (j.phase != "done" && n++ < 1200) Thread.sleep(100)
                            val b = now(); val st = j.steps[0]; val can = j.left().isNotEmpty()
                            if (can) { j.undo(); n = 0; Thread.sleep(200); while (j.undoing && n++ < 600) Thread.sleep(100) }
                            val z = now(); val o = "${st.st} ${st.say}〔$a → $b → $z〕"
                            if (st.st == "bad" || can && z.replace(Regex("\\S+: default"), "") != a.replace(Regex("No operations.*"), "")) "!$o" else o
                        }
                    }
                    test("没恢复的") { AdbLog.live().joinToString { it.name + it.key + "=" + it.gone } }
                    test("无障碍") { Adb.eye(true).ifEmpty { "连上：${Adb.seeing}" }.let { if (Adb.seeing) it else "!$it" } }
                    test("被关掉自动开") { Adb.keep = true; Thread.sleep(6500); Adb.sh("settings delete secure enabled_accessibility_services"); Thread.sleep(1000); val gone = !Adb.seeing; Thread.sleep(9000); (if (Adb.seeing) "" else "!") + "关掉过 $gone，现在 ${Adb.seeing}" }
                    test("关无障碍") { Adb.keep = false; Adb.eye(false).ifEmpty { Thread.sleep(1500); if (Adb.seeing) "!还连着" else "关了" } }
                    test("恢复无障碍前的状态") { Adb.sh("settings get secure enabled_accessibility_services").out }
                }
                "mock" -> {
                    test("地名") { AdbMock.find("上海外滩")?.let { "${it.lat},${it.lng}" } ?: "!没搜到" }
                    test("换到外滩") {
                        Adb.sh("settings put global wifi_scan_always_enabled 1")
                        val j = AdbJob.make("map", "换过去", "回真实位置", listOf(0), listOf(AdbItem("换到", "", "", "", "真实位置", "", "mock", true)), JSONObject().put("n", "外滩").put("a", 31.2397).put("o", 121.49).put("p", 1))
                        j.go(); while (j.phase != "done") Thread.sleep(100); Thread.sleep(3000)
                        val lm = app.getSystemService(LocationManager::class.java)
                        (if (j.steps[0].st == "ok") "" else "!") + j.steps[0].say + "；" + listOf("gps", "network", "fused").joinToString { p -> p + "=" + runCatching { lm.getLastKnownLocation(p)?.let { l -> "%.4f,%.4f 模拟 %s".format(l.latitude, l.longitude, l.isMock) } }.getOrElse { it.toString().take(60) } } + "；扫描 " + Adb.sh("settings get global wifi_scan_always_enabled").out
                    }
                    test("被顶掉补回来") { val lm = app.getSystemService(LocationManager::class.java); lm.removeTestProvider("gps"); val n = AdbMock.fixes; Thread.sleep(4000); (if (AdbMock.fixes > n + 1) "" else "!") + "又报了 ${AdbMock.fixes - n} 次" }
                    test("停下") { AdbMock.stop(); Thread.sleep(4000); val s = Adb.sh("settings get global wifi_scan_always_enabled").out; val d = Adb.sh("dumpsys location | grep -c 'mock provider'").out; (if (s == "1") "" else "!") + "扫描 $s，还挂着的模拟 $d，没划掉 ${AdbLog.live().count { it.key.startsWith("mock") || it.key == "kit mock" }}" }
                }
                "two" -> {
                    // 自己连自己：同一台又当主机又当屏幕，两条路都走一遍
                    var n = 0; while (Duo.port == 0 && n++ < 100) Thread.sleep(100)
                    val code = Duo.code(); Duo.put("code", code); val was = Duo.role
                    Handler(Looper.getMainLooper()).post { Duo.pick("screen") }; Thread.sleep(500)
                    test("没让调时") { AdbLink.allow(false); AdbLink.peek().toString() + " / " + runCatching { AdbLink.sh("id").out }.getOrElse { it.message.orEmpty() } }
                    AdbLink.allow(true, true)
                    test("去：问好") { AdbLink.peek().let { (if (it.first == "ok") "" else "!") + it } }
                    test("去：看") { AdbLink.sh("id").let { "${it.code} ${it.out}" } }
                    test("去：不该跑的") { runCatching { AdbLink.sh("rm -rf /sdcard/x").out }.fold({ "!跑了 $it" }, { it.message.orEmpty() }) }
                    test("去：长输出") { AdbLink.sh("dumpsys package").let { "${it.code} ${it.out.length} 字" } }
                    test("长连接") { var k = 0; while (!AdbLink.linked && k++ < 60) Thread.sleep(200); if (AdbLink.linked) "挂上了" else "!没挂上 " + AdbLink.diag() }
                    Adb.sh("mkdir -p /sdcard/Download; head -c 30000000 /dev/urandom > '/sdcard/Download/合同 a.bin'; cp '/sdcard/Download/合同 a.bin' /sdcard/Download/b.bin; echo hi > '/sdcard/Download/it'\\''s.txt'")
                    for (back in listOf(false, true)) {
                        val w = if (back) "回" else "去"
                        if (back) { Handler(Looper.getMainLooper()).post { Duo.pick("host") }; Thread.sleep(500) }
                        test("$w：看") { AdbLink.sh("echo 好").out }
                        test("$w：翻文件") { val (l, m) = AdbTools.scan(1, ""); "${l.size} 个，没看到 $m，重复 ${l.filter { it.twin }.map { it.name }}：" + l.take(3).joinToString { it.name + " " + AdbFiles.size(it.size) } }
                        test("$w：传过去") { val t = System.currentTimeMillis(); AdbSend.put(AdbSend.local("/sdcard/Download/合同 a.bin")) {}; val ms = System.currentTimeMillis() - t; Adb.sh("cd /sdcard/Download; ls -l 双机互联; md5sum b.bin 双机互联/* | cut -c1-32 | sort -u | wc -l").out.replace('\n', ' ') + " 用了 $ms 毫秒" }
                        test("$w：断了接着传") {
                            // 在报进度的回调里抛，发的一头当场断
                            fun cut(f: AdbSend.Src): String { val e = runCatching { AdbSend.put(f) { if (it > .3f) throw java.io.IOException("故意断") } }.exceptionOrNull()?.message; Thread.sleep(800); var first = -1f; AdbSend.put(f) { if (first < 0) first = it }; return "$e，第二次从 ${"%.2f".format(first)} 往后" }
                            val s = AdbSend.local("/sdcard/Download/b.bin"); cut(s) + "；" + cut(AdbSend.Src("独一份$back.bin", s.len, s.at, s.from))
                        }
                        test("$w：拿过来") { AdbSend.get("/sdcard/Download/it's.txt") {}; Adb.sh("cat /sdcard/Download/双机互联/it*").out }
                        test("$w：开关别的") { AdbLink.call(JSONObject().put("op", "kit").put("name", "keep").put("on", false)).toString() }
                    }
                    test("存、删") { AdbFiles.keep("/sdcard/Download/it's.txt") + "|" + Adb.sh("ls /sdcard/Download").out.replace('\n', ' ') + "|" + AdbFiles.remove("/sdcard/Download/it's.txt") + "|" + Adb.sh("ls /sdcard/Download").out.replace('\n', ' ') }
                    test("剪贴板") {
                        AdbLink.clip(true); val r = AdbClip.wait(); if (r.isNotEmpty()) return@test "!$r"
                        val cm = app.getSystemService(ClipboardManager::class.java); val h = Handler(Looper.getMainLooper())
                        val log = Duo.get("adb-log").length
                        h.post { cm.setPrimaryClip(ClipData.newPlainText("", "从这儿复制")) }; Thread.sleep(2500)
                        val back = AdbClip.state; "$back；" + Duo.get("adb-log").drop(log).trim()
                    }
                    test("剪贴板收到") { AdbClip.last }
                    AdbLink.clip(false); test("诊断") { Adb.diag() }
                    Handler(Looper.getMainLooper()).post { Duo.pick(was) }
                }
            }
            say("== $op 完")
        }
    }
    companion object
}

/** 单独摆一张卡，截图用。 */
class AdbProbeCards : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); Adb.sync(this)
        val k = intent.getStringExtra("k").orEmpty()
        val at = System.currentTimeMillis()
        val j = when (k) {
            "do" -> AdbJob.make("do", "限制后台", "全部恢复", listOf(0), listOf(AdbItem("相机", "后台跑了 3 小时", "18%", "已限制", "不限制", "cmd appops set com.android.camera2 RUN_ANY_IN_BACKGROUND ignore", "", true), AdbItem("没有的 App", "夜里叫醒 214 次", "11%", "已停用", "开着", "pm suspend com.not.there", "", true), AdbItem("微信", "限了会晚收到消息", "9%", "已限制", "", "cmd appops set com.tencent.mm RUN_ANY_IN_BACKGROUND ignore", "", false)))
            "map" -> AdbJob.make("map", "换过去", "回真实位置", listOf(0), listOf(AdbItem("换到", "会重开高德和微信", "", "", "真实位置", "", "mock", true)), JSONObject().put("n", "外滩").put("a", 31.2397).put("o", 121.49).put("p", 0))
            "clip" -> AdbJob.make("clip", "互通", "不互通了", listOf(0), listOf(AdbItem("文字和链接", "", "", "", "", "", "clip", true), AdbItem("图片", "", "", "", "", "", "clip", true, JSONObject().put("w", "pic")), AdbItem("密码、验证码", "标成敏感的，默认不传", "", "", "", "", "clip", false, JSONObject().put("w", "key"))))
            "files", "send" -> AdbJob.make("files", "", "", listOf(0), AdbTools.items(listOf(AdbFiles.F("/sdcard/Download/报价单.xlsx", "微信", 86_000, at / 1000, false), AdbFiles.F("/sdcard/Download/b.bin", "下载", 30_000_000, at / 1000 - 90000, true), AdbFiles.F("/sdcard/Download/演示视频.mp4", "下载", 1_200_000_000, at / 1000 - 400000, false)), emptySet()), JSONObject().put("send", k == "send").put("miss", JSONArray(listOf("微信", "QQ"))))
            else -> AdbJob.make("rec", "恢复", "", listOf(0), listOf(Triple("系统动画", 0L, ""), Triple("无障碍", 0L, ""), Triple("小米视频", 2L, ""), Triple("App 缓存", 2L, "清掉的回不来")).map { (n, d, no) -> AdbItem(n, "0.5×", "", "", "1×", "", "rec", false, JSONObject().put("d", 0).put("at", at - d * 86400_000).put("q", JSONArray()).put("no", no)) })
        }
        setContent { Column(Modifier.fillMaxSize().background(if (Skin.light) Color(0xFFF4F2ED) else Color(0xFF1C1E23)).then(if (k == "page") Modifier else Modifier.verticalScroll(rememberScrollState())).padding(horizontal = 16.dp, vertical = 48.dp)) { if (k == "page") AdbPage { } else AdbCard(AdbJob.PREFIX + j.id) } }
    }
}
