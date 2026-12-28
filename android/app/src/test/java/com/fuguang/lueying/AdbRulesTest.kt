package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/** 无线调试的规矩：哪些只看、哪些会改、哪些不跑，改了怎么恢复。 */
class AdbRulesTest {
    private fun kind(s: String) = AdbRules.check(s).kind
    private fun one(s: String) = AdbRules.changes(s).single()

    @Test fun readsRun() {
        for (s in listOf("dumpsys battery", "dumpsys batterystats --charged | grep -i capacity | head -20", "pm list packages -s", "settings get global window_animation_scale", "settings list global",
            "ls -lt /sdcard/Download", "df -h /data", "logcat -d -b crash | tail -40", "cmd appops get com.tencent.mm", "cat /proc/net/tcp6", "top -b -n 1 -m 5", "ping -c 4 192.168.1.1",
            "cmd deviceidle whitelist", "getprop ro.build.version.incremental", "dumpsys package com.tencent.mm | grep -m1 'granted=true' 2>/dev/null", "am get-standby-bucket com.tencent.mm", "cmd uimode night", "wm size", "cmd connectivity airplane-mode"))
            assertEquals(s + " " + AdbRules.check(s).why, AdbRules.READ, kind(s))
    }

    @Test fun changesAskFirst() {
        for (s in listOf("settings put global window_animation_scale 0.5\nsettings put global transition_animation_scale 0.5", "cmd appops set com.tencent.mm RUN_ANY_IN_BACKGROUND ignore", "cmd appops set com.tencent.mm 10008 allow",
            "pm suspend --user 0 com.miui.systemAdSolution", "pm uninstall -k --user 0 com.miui.video", "pm revoke com.sankuai.meituan android.permission.ACCESS_BACKGROUND_LOCATION", "pm trim-caches 999G",
            "am force-stop com.xiaomi.market", "cmd uimode night yes", "cmd notification set_dnd alarms", "cmd connectivity set-package-networking-enabled false com.example.a", "cmd deviceidle whitelist +com.tencent.mm", "wm density 420", "am start -W com.example.a/.MainActivity", "am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:com.example.a"))
            assertEquals(s + " " + AdbRules.check(s).why, AdbRules.CHANGE, kind(s))
    }

    @Test fun dangerousNeverRuns() {
        for (s in listOf("rm -rf /sdcard/DCIM", "pm clear com.tencent.mm", "pm clear --cache-only com.example.a", "reboot", "am broadcast -a android.intent.action.MASTER_CLEAR", "wipe data", "pm uninstall com.android.systemui", "pm disable-user com.miui.securitycenter",
            "settings put secure enabled_accessibility_services x", "settings put global adb_enabled 0", "echo hi > /sdcard/a", "echo $(id)", "echo `id`", "ls; rm /sdcard/a", "ls | sh", "sh -c ls", "find /sdcard -delete", "find /sdcard -exec rm {} +",
            "cat /proc/123/environ", "cat /proc/*/environ", "grep -r AMOR_K /proc", "input tap 1 1", "am start -a android.intent.action.CALL -d tel:10000", "dumpsys clipboard", "dumpsys account", "content query --uri content://sms", "pm uninstall --user 10 com.a.b",
            "pm uninstall com.fuguang.lueying", "logcat", "top", "ping 1.1.1.1", "dumpsys battery set level 1", "sed -i s/a/b/ /sdcard/a", "ls &", "ls & rm a", "mkdir -p /sdcard/../data", "settings put global a 1; rm a", ""))
            assertEquals(s, AdbRules.REFUSE, kind(s))
    }

    @Test fun oneBadLineStopsAll() = assertEquals(AdbRules.REFUSE, kind("settings put global a 1\nrm -rf /sdcard"))

    @Test fun quotesAreNotCommands() {
        assertEquals(listOf(listOf(listOf("grep", "a|b;c", "x"))), AdbRules.split("grep 'a|b;c' x"))
        assertEquals(listOf(listOf(listOf("echo", "a b"))), AdbRules.split("echo \"a b\""))
        assertNull(AdbRules.split("echo \"\$HOME\"")); assertNull(AdbRules.split("echo 'a"))
        assertEquals("'it'\\''s'", AdbRules.quote("it's"))
    }

    /** 改回去的命令要发给另一台跑，那边会再查一遍，过不了就恢复不了。读原来值的也一样。 */
    @Test fun undoAndReadPassTheSameGate() {
        val p = "com.example.a"
        val olds = listOf("", "null", "0", "1", "1.0", "10", "40", "Night mode: no", "$p", "package:$p", "package:/data/app/a.apk\npackage:$p", "suspended=true", "suspended=false", "$p: granted=true", "deny", "allow", "RUN_ANY_IN_BACKGROUND: ignore",
            "Physical size: 1080x2400\nOverride size: 720x1600", "[x] $p", "com.a/.B", "MIUIOP(10008): ignore")
        for (s in listOf("settings put global a 0.5", "settings delete secure b", "cmd appops set $p CAMERA ignore", "cmd appops set $p 10008 allow", "pm suspend $p", "pm unsuspend $p", "pm disable-user $p", "pm enable $p", "pm uninstall $p", "cmd package install-existing $p",
            "pm grant $p android.permission.CAMERA", "pm revoke $p android.permission.CAMERA", "cmd package compile -m speed -f $p", "am set-standby-bucket $p rare", "wm size 720x1600", "wm density 300", "svc wifi disable", "svc bluetooth enable", "svc data disable", "svc nfc disable",
            "ime set com.b/.C", "cmd uimode night yes", "cmd notification set_dnd none", "cmd deviceidle whitelist +$p", "cmd deviceidle whitelist -$p", "cmd connectivity set-package-networking-enabled false $p", "cmd connectivity airplane-mode enable", "cmd overlay enable $p",
            "cmd location set-location-enabled false", "cmd power set-mode 1", "setprop debug.a 1", "svc power stayon true")) {
            assertEquals(s, AdbRules.CHANGE, kind(s))
            for (c in AdbRules.changes(s)) {
                if (c.read.isNotEmpty()) assertEquals("读 ${c.read}：${AdbRules.check(c.read).why}", AdbRules.READ, kind(c.read))
                assertEquals("跑 ${c.cmd}", AdbRules.CHANGE, kind(c.cmd))
                for (o in olds) c.back(o).let { if (it.isNotEmpty()) assertEquals("$s 从「$o」恢复：$it ${AdbRules.check(it).why}", AdbRules.CHANGE, kind(it)) }
            }
        }
    }

    @Test fun undoPutsTheOldValueBack() {
        assertEquals("settings put global window_animation_scale '1.0'", one("settings put global window_animation_scale 0.5").back("1.0"))
        assertEquals("settings delete global x", one("settings put global x 1").back("null"))
        assertEquals("cmd appops set com.a.b CAMERA allow", one("cmd appops set com.a.b CAMERA ignore").back("CAMERA: allow; time=+1h"))
        assertEquals("cmd appops set com.a.b CAMERA default", one("cmd appops set com.a.b CAMERA ignore").back("No operations.\nDefault mode: allow"))
        assertEquals("pm unsuspend --user 0 com.a.b", one("pm suspend com.a.b").back("  suspended=false"))
        // 自己装的 App 卸了装不回来，系统自带的能
        assertEquals("", one("pm uninstall com.a.b").back("package:/data/app/x/base.apk"))
        assertEquals("cmd package install-existing --user 0 com.a.b", one("pm uninstall com.a.b").back("package:/product/app/x.apk\npackage:com.a.b"))
        assertEquals("wm density reset", one("wm density 300").back("Physical density: 420"))
        assertTrue(one("settings put global x 0.50").good!!.invoke("0.5")); assertFalse(one("settings put global x 0.5").good!!.invoke("1.0"))
    }

    @Test fun modes() {
        assertEquals("ignore", AdbRules.opMode("Uid mode: RUN_ANY_IN_BACKGROUND: allow\nRUN_ANY_IN_BACKGROUND: ignore"))
        assertEquals("foreground", AdbRules.opMode("Uid mode: COARSE_LOCATION: foreground"))
        assertEquals("default", AdbRules.opMode("No operations."))
        assertEquals("allow", AdbRules.opMode("MIUIOP(10008): allow; rejectTime=+3m"))
    }

    @Test fun restoreGoesToTheFirstOldValue() {
        val m = listOf(AdbRules.Mark(1, 0, "k", "to-1"), AdbRules.Mark(2, 0, "k", "to-2"), AdbRules.Mark(3, 1, "k", "other"), AdbRules.Mark(4, 0, "z", "z"))
        val r = AdbRules.restore(m, setOf(1, 2, 4))
        assertEquals(listOf("z", "to-1"), r.map { it.first.back }); assertEquals(setOf(1L, 2L), r[1].second)
        // 只恢复新那笔，旧的还留着
        assertEquals(setOf(2L), AdbRules.restore(m, setOf(2)).single().second)
    }

    @Test fun mapCoordinates() {
        // 外滩：高德上的点换成手机定位用的，差四五百米
        val (a, b) = AdbRules.toGps(31.2397, 121.4900)
        assertTrue(AdbRules.far(31.2397, 121.4900, a, b) in 350.0..650.0); assertTrue(a > 31.2397 && b < 121.4900)
        assertEquals(48.8584 to 2.2945, AdbRules.toGps(48.8584, 2.2945))
    }

    @Test fun codesAreHidden() = assertFalse(AdbRules.clean("您的验证码是 482913，五分钟内有效").contains("482913"))
}
