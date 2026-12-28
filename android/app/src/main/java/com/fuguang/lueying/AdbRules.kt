package com.fuguang.lueying

/**
 * 无线调试的规矩：她写的命令哪些只是看、哪些会改手机、哪些不跑，和改了以后怎么恢复。
 * 纯逻辑，不带安卓类型，`AdbRulesTest` 直接测。两台都用这一份：被调的那台收到命令，自己再过一遍。
 *
 * 只放行认得的命令，不认得的一律不跑。认得的才知道原来的值从哪读、怎么改回去、改完怎么核对。
 */
object AdbRules {
    const val READ = 0
    const val CHANGE = 1
    const val REFUSE = 2

    class Verdict(val kind: Int, val why: String = "")

    /**
     * 一条会改手机的命令。[key] 同一处改动的名字，改两次算同一处；[read] 读现在的值；[back] 给原来的值，得到改回去的命令，空的是恢复不了（原因在 [gone]）；
     * [good] 改完再读一遍，看成没成，空的就看命令自己有没有报错；[once] 做完就完的（强行停止、打开页面），不进改动记录。
     */
    class Plan(
        val key: String, val read: String = "", val back: (String) -> String = { "" }, val good: ((String) -> Boolean)? = null,
        val gone: String = "", val once: Boolean = false, val cmd: String = "",
    )

    /** 停了、卸了、限了会开不了机，或者手机不好用的。 */
    private val VITAL = setOf(
        "android", "com.android.systemui", "com.android.settings", "com.android.shell", "com.android.phone", "com.android.server.telecom", "com.android.providers.settings",
        "com.android.providers.telephony", "com.android.providers.media", "com.android.providers.media.module", "com.google.android.providers.media.module", "com.android.providers.downloads",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller", "com.android.packageinstaller", "com.google.android.packageinstaller", "com.miui.packageinstaller",
        "com.miui.securitycenter", "com.miui.securityadd", "com.miui.securitycore", "com.miui.home", "com.miui.miwallpaper", "com.xiaomi.xmsf", "com.lbe.security.miui",
        "com.samsung.android.lool", "com.samsung.android.sm", "com.sec.android.app.launcher", "com.samsung.android.providers.context", "com.samsung.android.dialer", "com.android.incallui",
        "com.google.android.gms", "com.google.android.gsf", "com.google.android.webview", "com.android.webview", "com.google.android.networkstack", "com.android.networkstack", "com.android.bluetooth", "com.android.nfc",
    )

    /** 改了会把自己锁在外面，或者绕开系统把关的设置。 */
    private val SEALED = setOf(
        "adb_enabled", "adb_wifi_enabled", "development_settings_enabled", "device_provisioned", "user_setup_complete", "lockscreen.disabled", "lock_screen_lock_after_timeout",
        "enabled_accessibility_services", "accessibility_enabled", "enabled_notification_listeners", "enabled_notification_policy_access_packages", "install_non_market_apps",
        "verifier_verify_adb_installs", "package_verifier_enable", "http_proxy", "global_http_proxy_host", "global_http_proxy_port", "android_id",
        // 隐藏状态栏那边在管，两边都写会互相盖掉
        "icon_blacklist", "policy_control",
    )

    private val PKG = Regex("[A-Za-z][\\w]*(?:\\.[\\w]+)+|android")
    fun isPkg(s: String) = PKG.matches(s)

    // ---- 拆命令 ----

    /** 一整句拆成一条条，每条是管道里的几段，每段是几个词。写法太花、认不准的返回 null。 */
    fun split(text: String): List<List<List<String>>>? {
        val all = ArrayList<List<List<String>>>(); var pipe = ArrayList<List<String>>(); var words = ArrayList<String>()
        val w = StringBuilder(); var has = false
        fun word() { if (has) words.add(w.toString()); w.setLength(0); has = false }
        fun stage(): Boolean { word(); if (words.isEmpty()) return false; pipe.add(words); words = ArrayList(); return true }
        val s = text.trim(); var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\'' -> { val e = s.indexOf('\'', i + 1); if (e < 0) return null; w.append(s, i + 1, e); has = true; i = e }
                c == '"' -> {
                    var j = i + 1
                    while (j < s.length && s[j] != '"') { if (s[j] == '$' || s[j] == '`') return null; if (s[j] == '\\' && j + 1 < s.length) j++; w.append(s[j]); j++ }
                    if (j >= s.length) return null
                    has = true; i = j
                }
                c == '\\' -> { if (i + 1 >= s.length || s[i + 1] == '\n') return null; w.append(s[i + 1]); has = true; i++ }
                c == '$' || c == '`' || c == '<' || c == '(' || c == ')' || c == '#' && !has -> return null
                c == '>' -> {
                    // 只认丢掉报错、并到一起
                    val rest = s.substring(i)
                    val hit = Regex("^>\\s*/dev/null|^>&[12]").find(rest) ?: return null
                    if (w.toString() == "2" || w.toString() == "1") { w.setLength(0); has = false }
                    word(); i += hit.value.length - 1
                }
                c == '|' && s.getOrNull(i + 1) == '|' || c == '&' && s.getOrNull(i + 1) == '&' -> { if (!stage()) return null; all.add(pipe); pipe = ArrayList(); i++ }
                c == '&' -> return null
                c == '|' -> if (!stage()) return null
                c == ';' || c == '\n' -> { if (stage()) { all.add(pipe); pipe = ArrayList() } else if (pipe.isNotEmpty() || c == ';') return null }
                c.isWhitespace() -> word()
                else -> { w.append(c); has = true }
            }
            i++
        }
        if (stage()) all.add(pipe) else if (pipe.isNotEmpty()) return null
        return all.takeIf { it.isNotEmpty() }
    }

    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
    private fun join(w: List<String>) = w.joinToString(" ") { if (it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() && c.code < 128 || c in "-_.,:/+=@%" }) it else quote(it) }

    /** 一整句算哪种：有一段不跑就都不跑，有一段会改就算会改。 */
    fun check(text: String): Verdict {
        if (text.length > 4000) return Verdict(REFUSE, "命令太长")
        val all = split(text) ?: return Verdict(REFUSE, "写法认不准，用一条条简单的命令，别用变量、反引号和写文件")
        var kind = READ
        for (p in all) {
            if (p.size == 1 && plan(p[0]) != null) { kind = CHANGE; continue }
            for (st in p) look(st)?.let { return Verdict(REFUSE, it) }
        }
        return Verdict(kind)
    }

    /** 会改的那几条，一条一个。读的不要。 */
    fun changes(text: String): List<Plan> = split(text).orEmpty().mapNotNull { p -> if (p.size == 1) plan(p[0]) else null }

    // ---- 只看 ----

    private val PLAIN = setOf("cat", "ls", "head", "tail", "grep", "wc", "sort", "uniq", "cut", "tr", "df", "du", "stat", "getprop", "uptime", "id", "uname", "free", "md5sum", "sha256sum", "echo", "ps", "pidof", "vmstat", "file", "nproc", "true")

    /** 一段是不是只看。是就返回 null，不是返回为什么不跑。 */
    private fun look(w: List<String>): String? {
        val h = w[0].substringAfterLast('/'); val a = w.drop(1)
        // 授权进程的口令在它的环境变量里，绕着写也不行
        if (w.any { it.startsWith("/proc") && (it.contains("env") || it.any { c -> c in "*?[" } || w.any { f -> f.startsWith("-") && f.any { c -> c in "rR" } }) } || w.any { it.contains("environ") || it.contains("amor_shell") || it.contains("AMOR_K") }) return "这里有 Amor 自己的钥匙，不看"
        fun no(s: String = "「${w.take(3).joinToString(" ")}」不在能跑的名单里") = s
        return when (h) {
            in PLAIN -> if (h == "sort" && a.any { it.startsWith("-o") || it.startsWith("--output") || it.startsWith("-T") } || h == "uniq" && a.count { !it.startsWith("-") } > 1) no() else null
            "sed" -> if (a.size == 2 && a[0] == "-n" && Regex("\\d+(,\\d+)?p").matches(a[1])) null else no("sed 只能用来取某几行")
            "date" -> if (a.all { it.startsWith("+") }) null else no()
            "find" -> if (a.any { it.startsWith("-exec") || it.startsWith("-ok") || it == "-delete" || it.startsWith("-fprint") || it.startsWith("-fls") }) no() else null
            "top" -> if (a.contains("-n") || a.any { it.startsWith("-bn") || it.startsWith("-n") }) null else no("top 要带 -n，不然停不下来")
            "ping" -> if (a.any { it.startsWith("-c") }) null else no("ping 要带 -c")
            "logcat" -> if (a.any { it == "-c" || it == "--clear" || it.startsWith("-f") || it.startsWith("-G") }) no() else if (a.any { it == "-d" || it.startsWith("-t") }) null else no("logcat 要带 -d")
            "ip" -> if (a.any { it in setOf("add", "del", "delete", "flush", "replace", "change", "set", "append", "netns", "exec") }) no() else null
            "netstat", "ss" -> null
            "settings" -> if (a.firstOrNull { !it.startsWith("-") && it != "0" && it != "current" } in setOf("get", "list")) null else no()
            "wm" -> if (a.size == 1 && a[0] in setOf("size", "density", "user-rotation", "folded-area") || a.firstOrNull()?.startsWith("get-") == true) null else no()
            "service" -> if (a.firstOrNull() in setOf("list", "check")) null else no()
            "dumpsys" -> {
                val name = a.firstOrNull { !it.startsWith("-") && it.toIntOrNull() == null }
                if (name in setOf("clipboard", "account", "lock_settings", "keystore")) no("「dumpsys $name」里有私密的东西，不看")
                else if (a.any { it in WRITES || it.startsWith("--reset") || it.startsWith("+") }) no() else null
            }
            "pm" -> pmLook(a)
            "am" -> if (a.firstOrNull()?.startsWith("get-") == true || a.take(2) == listOf("stack", "list") || a.firstOrNull() == "package-importance") null else no()
            "appops" -> if (a.firstOrNull() in setOf("get", "query-op")) null else no()
            "cmd" -> cmdLook(a)
            else -> no()
        }
    }

    private val WRITES = setOf("reset", "set", "unplug", "force-idle", "step", "enable", "disable", "write", "clear", "unforce", "tempwhitelist", "motion", "--enable", "--disable", "--write", "--clear", "suspend_battery_input", "force", "whitelist", "except-idle-whitelist")

    private fun pmLook(a: List<String>): String? = if (a.firstOrNull() in setOf("list", "path", "dump", "has-feature", "resolve-activity", "query-activities", "query-services", "query-receivers") || a.firstOrNull()?.startsWith("get-") == true || a.take(2) == listOf("art", "dump")) null
        else "「pm ${a.take(2).joinToString(" ")}」不在能跑的名单里"

    private fun cmdLook(a: List<String>): String? {
        val s = a.firstOrNull() ?: return "cmd 后面是空的"; val b = a.drop(1); val v = b.firstOrNull().orEmpty()
        val ok = when (s) {
            "package" -> return pmLook(b)
            "activity" -> v.startsWith("get-") || b.take(2) == listOf("stack", "list")
            "appops" -> v in setOf("get", "query-op")
            "settings" -> v in setOf("get", "list")
            "uimode" -> b.size == 1 && v == "night"
            "deviceidle" -> b.size == 1 && v in setOf("whitelist", "get") || v == "get"
            "notification" -> v in setOf("list", "get", "get_approved_assistant")
            "overlay" -> v in setOf("list", "dump", "lookup")
            "wifi" -> v in setOf("status", "list-networks", "list-scan-results", "get-country-code")
            "connectivity" -> v.startsWith("get-") || b.size == 1 && v == "airplane-mode"
            "netpolicy", "usagestats", "jobscheduler", "role" -> v in setOf("get", "list", "get-battery-seq", "get-role-holders", "get-active-role-holder") || v.startsWith("get-")
            "location" -> v.startsWith("is-")
            "power", "battery", "thermalservice", "display", "vibrator_manager", "sensorservice" -> v in setOf("get", "list", "get-displays", "get-brightness") || v.startsWith("get-")
            "netstats", "diskstats", "stats", "media_session" -> v.startsWith("list") || v.startsWith("get-")
            else -> false
        }
        return if (ok) null else "「cmd ${a.take(3).joinToString(" ")}」不在能跑的名单里"
    }

    // ---- 会改 ----

    private fun String.first() = lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    private fun num(s: String) = s.trim().toDoubleOrNull()
    private fun same(a: String, b: String) = a == b || num(a).let { it != null && it == num(b) }

    private val BUCKET = mapOf("5" to "active", "10" to "active", "20" to "working_set", "30" to "frequent", "40" to "rare", "45" to "restricted", "50" to "never")
    private val DND = mapOf("0" to "off", "1" to "priority", "2" to "none", "3" to "alarms")

    private fun setting(ns: String, key: String, back: ((String) -> String)? = null, good: (String) -> Boolean) = Plan(
        "settings $ns $key", "settings get $ns $key",
        back ?: { o -> val v = o.trim(); if (v.isEmpty() || v == "null") "settings delete $ns $key" else "settings put $ns $key ${quote(v)}" }, { good(it.trim()) },
    )

    /** 认得的改法。[w] 是一条命令的词。不认得、不让改返回 null（[check] 那边会当成不能跑）。 */
    fun plan(w: List<String>): Plan? {
        val p = make(w) ?: return null
        return if (p.cmd.isEmpty()) Plan(p.key, p.read, p.back, p.good, p.gone, p.once, join(w)) else p
    }

    private fun make(w: List<String>): Plan? {
        var a = w.toMutableList().apply { this[0] = this[0].substringAfterLast('/') }.toList()
        // cmd package、cmd appops 这些和短的写法是一回事
        if (a[0] == "cmd" && a.size > 1 && a[1] in setOf("package", "appops", "settings", "activity")) a = listOf(mapOf("package" to "pm", "activity" to "am")[a[1]] ?: a[1]) + a.drop(2)
        val v = a.getOrNull(1) ?: return null
        // 只调主人自己这个用户
        val u = a.indexOf("--user"); if (u >= 0) { if (a.getOrNull(u + 1) !in setOf("0", "current")) return null; a = a.take(u) + a.drop(u + 2) }
        return when (a[0]) {
            "settings" -> {
                val ns = a.getOrNull(2)?.takeIf { it in setOf("system", "secure", "global") } ?: return null
                val k = a.getOrNull(3)?.takeIf { Regex("[\\w.\\-:]+").matches(it) && it.lowercase() !in SEALED } ?: return null
                when {
                    v == "put" && a.size >= 5 -> { val to = a.drop(4).joinToString(" "); setting(ns, k) { same(it, to) } }
                    v == "delete" && a.size == 4 -> setting(ns, k) { it.isEmpty() || it == "null" }
                    else -> null
                }
            }
            "appops" -> {
                val r = a.drop(2).filter { it != "--uid" }
                if (v != "set" || r.size != 3 || !isPkg(r[0]) || !Regex("[\\w:]+").matches(r[1]) || r[2] !in setOf("allow", "ignore", "deny", "default", "foreground")) return null
                Plan("appops ${r[0]} ${r[1]}", "cmd appops get ${r[0]} ${r[1]}", { o -> "cmd appops set ${r[0]} ${r[1]} ${opMode(o)}" }, { opMode(it) == r[2] || r[2] == "default" && opMode(it) != "" })
            }
            "pm" -> pm(v, a.drop(2))
            "am" -> when (v) {
                "force-stop", "kill" -> a.getOrNull(2)?.takeIf { a.size == 3 && isPkg(it) && it !in VITAL && it != SELF }?.let { Plan("stop $it", once = true) }
                "set-standby-bucket" -> {
                    val pkg = a.getOrNull(2)?.takeIf(::isPkg) ?: return null; val to = a.getOrNull(3) ?: return null
                    if (to !in BUCKET.values && to !in BUCKET.keys) return null
                    Plan("bucket $pkg", "am get-standby-bucket $pkg", { o -> "am set-standby-bucket $pkg ${BUCKET[o.trim()] ?: "active"}" }, { (BUCKET[it.trim()] ?: it.trim()) == (BUCKET[to] ?: to) })
                }
                // 打开一个页面。打电话、别人的私密动作不行
                "start", "start-activity" -> if (a.any { it.contains("CALL") || it.contains("MASTER_CLEAR") || it.contains("FACTORY") || it.startsWith("tel:") || it.contains("INSTALL_PACKAGE") || it.contains("DELETE") }) null else Plan("open", once = true)
                else -> null
            }
            "wm" -> {
                val to = a.getOrNull(2) ?: return null
                if (a.size != 3 || v !in setOf("size", "density") || !Regex("reset|\\d+x\\d+|\\d+").matches(to)) return null
                fun over(s: String) = Regex("Override \\w+: (\\S+)").find(s)?.groupValues?.get(1)
                Plan("wm $v", "wm $v", { o -> "wm $v ${over(o) ?: "reset"}" }, { if (to == "reset") over(it) == null else over(it) == to || it.contains("Physical $v: $to") && over(it) == null })
            }
            "svc" -> {
                val to = a.getOrNull(2) ?: return null
                val key = when (v) { "wifi" -> "wifi_on"; "data" -> "mobile_data"; "bluetooth" -> "bluetooth_on"; else -> null }
                if (key != null && to in setOf("enable", "disable")) setting("global", key, { o -> "svc $v ${if (o.trim() in setOf("0", "null", "")) "disable" else "enable"}" }) { (it != "0") == (to == "enable") }
                else if (v == "nfc" && to in setOf("enable", "disable")) Plan("svc nfc", back = { "svc nfc ${if (to == "enable") "disable" else "enable"}" })
                else if (v == "power" && to == "stayon" && a.size == 4) setting("global", "stay_on_while_plugged_in") { (it != "0" && it != "null") == (a[3] != "false") } else null
            }
            "ime" -> a.getOrNull(2)?.takeIf { v == "set" && a.size == 3 && it.contains('/') }?.let { to -> setting("secure", "default_input_method", { o -> if (o.contains('/')) "ime set ${quote(o.trim())}" else "" }) { it == to } }
            "setprop" -> a.getOrNull(2)?.takeIf { v.startsWith("debug.") && a.size == 3 }?.let { to -> Plan("prop $v", "getprop $v", { o -> "setprop $v ${quote(o.trim())}" }, { it.trim() == to }) }
            "screenrecord" -> if (a.last().startsWith("/sdcard/") && !a.last().contains("..")) Plan("record", once = true) else null
            "mkdir" -> if (a.drop(1).all { it == "-p" || shared(it) }) Plan("mkdir", once = true) else null
            "cp" -> if (a.last().let(::shared) && a.drop(1).none { it.startsWith("-") && it !in setOf("-r", "-p", "-n") }) Plan("copy", once = true) else null
            "cmd" -> cmd(v, a.drop(2))
            else -> null
        }
    }

    private fun shared(s: String) = s.startsWith("/sdcard/") && !s.contains("..")

    /** 一个权限开关现在是什么。包自己那行没写就看整个应用的，都没有就是默认。 */
    fun opMode(out: String): String {
        val l = out.lines().map { it.trim() }
        fun of(s: String?) = s?.let { Regex(": (allow|ignore|deny|default|foreground)\\b").find(it)?.groupValues?.get(1) }
        return of(l.firstOrNull { !it.startsWith("Uid mode") && !it.startsWith("Default mode") && of(it) != null }) ?: of(l.firstOrNull { it.startsWith("Uid mode") }) ?: "default"
    }

    const val SELF = "com.fuguang.lueying"

    private fun pm(v: String, r: List<String>): Plan? {
        val flags = r.filter { it.startsWith("-") }; val x = r.filter { !it.startsWith("-") }
        val pkg = x.firstOrNull()?.substringBefore('/').orEmpty()
        fun own() = isPkg(pkg) && pkg !in VITAL && pkg != SELF
        fun inverse(key: String, read: String, now: Boolean, yes: (String) -> Boolean, on: String, off: String) =
            Plan(key, read, { o -> if (yes(o)) on else off }, { yes(it) == now })
        return when (v) {
            "suspend", "unsuspend" -> if (own() && x.size == 1 && flags.isEmpty()) inverse("suspend $pkg", "dumpsys package $pkg | grep -m1 suspended=", v == "suspend", { it.contains("suspended=true") }, "pm suspend --user 0 $pkg", "pm unsuspend --user 0 $pkg") else null
            "disable-user", "enable", "disable" -> if (own() && x.size == 1 && flags.isEmpty()) {
                if (x[0].contains('/')) Plan("enable ${x[0]}", back = { if (v == "enable") "pm disable-user --user 0 ${x[0]}" else "pm enable --user 0 ${x[0]}" })
                else inverse("enable $pkg", "pm list packages -d $pkg", v != "enable", { o -> o.lines().any { it.trim() == "package:$pkg" } }, "pm disable-user --user 0 $pkg", "pm enable --user 0 $pkg")
            } else null
            // 只从这个用户卸，留着数据：系统自带的随时能装回来
            "uninstall" -> if (own() && x.size == 1 && flags.all { it == "-k" }) Plan("install $pkg", "pm path --user 0 $pkg; pm list packages -s $pkg",
                { o -> if (o.contains("package:/") && o.lines().any { it.trim() == "package:$pkg" }) "cmd package install-existing --user 0 $pkg" else "" }, { !it.contains("package:/") }, gone = "要重新下载", cmd = "pm uninstall -k --user 0 $pkg") else null
            "install-existing" -> if (isPkg(pkg) && x.size == 1) Plan("install $pkg", "pm path --user 0 $pkg", { o -> if (o.contains("package:/")) "" else "pm uninstall -k --user 0 $pkg" }, { it.contains("package:/") }, gone = "本来就装着", cmd = "cmd package install-existing --user 0 $pkg") else null
            "grant", "revoke" -> {
                val perm = x.getOrNull(1)?.takeIf { x.size == 2 && Regex("[\\w.]+").matches(it) } ?: return null
                if (!isPkg(pkg) || v == "revoke" && !own()) return null
                inverse("perm $pkg $perm", "dumpsys package $pkg | grep -m1 '$perm: granted='", v == "grant", { it.contains("granted=true") }, "pm grant $pkg $perm", "pm revoke $pkg $perm")
            }
            "compile" -> if (x.isNotEmpty() && isPkg(x.last()) && !flags.contains("-a")) Plan("compile ${x.last()}", back = { "cmd package compile --reset ${x.last()}" }) else null
            "trim-caches" -> if (x.size in 1..2) Plan("cache", gone = "清掉的回不来") else null
            "clear" -> if (flags == listOf("--cache-only") && x.size == 1 && isPkg(pkg)) Plan("cache $pkg", gone = "清掉的回不来", cmd = "pm clear --user 0 --cache-only $pkg") else null
            else -> null
        }
    }

    private fun cmd(s: String, r: List<String>): Plan? {
        val v = r.firstOrNull() ?: return null; val x = r.getOrNull(1).orEmpty()
        return when (s) {
            "deviceidle" -> {
                val pkg = x.drop(1); if (v != "whitelist" || r.size != 2 || x.firstOrNull() !in setOf('+', '-') || !isPkg(pkg)) return null
                fun has(o: String) = o.trim().toIntOrNull()?.let { it > 0 } ?: false
                Plan("doze $pkg", "cmd deviceidle whitelist | grep -c ',$pkg,'", { o -> "cmd deviceidle whitelist ${if (has(o)) '+' else '-'}$pkg" }, { has(it) == (x[0] == '+') })
            }
            "uimode" -> if (v == "night" && x in setOf("yes", "no", "auto")) Plan("night", "cmd uimode night", { o -> "cmd uimode night ${o.trim().substringAfterLast(' ').takeIf { it in setOf("yes", "no", "auto") } ?: "auto"}" }, { it.trim().endsWith(" $x") }) else null
            "notification" -> when {
                v == "set_dnd" && x in setOf("off", "on", "priority", "none", "all", "alarms") -> setting("global", "zen_mode", { o -> "cmd notification set_dnd ${DND[o.trim()] ?: "off"}" }) { (it != "0" && it != "null") == (x != "off" && x != "all") }
                else -> null
            }
            "connectivity" -> when {
                v == "set-chain3-enabled" && x in setOf("true", "false") -> Plan("chain3", once = true)
                v == "set-package-networking-enabled" && x in setOf("true", "false") && isPkg(r.getOrNull(2).orEmpty()) && r[2] !in VITAL && r[2] != SELF ->
                    Plan("net ${r[2]}", "cmd connectivity get-package-networking-enabled ${r[2]}", { "cmd connectivity set-package-networking-enabled ${if (it.contains("deny")) "false" else "true"} ${r[2]}" }, { it.contains("deny") == (x == "false") })
                v == "airplane-mode" && x in setOf("enable", "disable") -> setting("global", "airplane_mode_on", { o -> "cmd connectivity airplane-mode ${if (o.trim() == "1") "enable" else "disable"}" }) { (it == "1") == (x == "enable") }
                else -> null
            }
            "overlay" -> if (v in setOf("enable", "disable") && r.size == 2 && Regex("[\\w.:]+").matches(x)) Plan("overlay $x", "cmd overlay list | grep ' $x\$'", { o -> "cmd overlay ${if (o.contains("[x]")) "enable" else "disable"} --user 0 $x" }, { it.contains("[x]") == (v == "enable") }) else null
            "location" -> if (v == "set-location-enabled" && x in setOf("true", "false")) setting("secure", "location_mode", { o -> "cmd location set-location-enabled ${o.trim() !in setOf("0", "null", "")}" }) { (it != "0") == (x == "true") } else null
            "power" -> if (v == "set-mode" && x in setOf("0", "1")) setting("global", "low_power", { o -> "cmd power set-mode ${if (o.trim() == "1") 1 else 0}" }) { it == x } else null
            else -> null
        }
    }

    // ---- 改动记录 ----

    /** 一笔改动。[seq] 越大越新，[dev] 哪台。 */
    class Mark(val seq: Long, val dev: Int, val key: String, val back: String)

    /**
     * 要恢复这几笔时真正跑哪几笔、划掉哪几笔。同一处改过几次的，恢复最早那笔就回到了最初，
     * 比它新的都跟着作废，不能再拿新那笔的「原来」盖回去。
     */
    fun restore(all: List<Mark>, pick: Set<Long>): List<Pair<Mark, Set<Long>>> =
        all.filter { it.seq in pick }.groupBy { it.dev to it.key }.map { (k, v) ->
            val first = v.minByOrNull { it.seq }!!
            first to all.filter { (it.dev to it.key) == k && it.seq >= first.seq }.map { it.seq }.toSet()
        }.sortedByDescending { it.first.seq }

    /** 输出发给模型前：长号码打码，验证码盖住。 */
    fun clean(s: String): String = PhoneGate.mask(s).replace(Regex("(?i)((?:验证码|校验码|动态码|code)[^\\d\\n]{0,12})\\d{4,8}(?!\\d)"), "$1****")

    // ---- 坐标 ----

    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323

    /** 两点相距多少米。 */
    fun far(a: Double, b: Double, c: Double, d: Double): Double {
        val x = Math.toRadians(c - a); val y = Math.toRadians(d - b)
        val h = Math.sin(x / 2).let { it * it } + Math.cos(Math.toRadians(a)) * Math.cos(Math.toRadians(c)) * Math.sin(y / 2).let { it * it }
        return 2 * 6371000.0 * Math.asin(Math.sqrt(h))
    }

    private fun shift(lat: Double, lng: Double): Pair<Double, Double> {
        val x = lng - 105; val y = lat - 35; val pi = Math.PI
        fun s(v: Double) = Math.sin(v * pi)
        var a = -100 + 2 * x + 3 * y + .2 * y * y + .1 * x * y + .2 * Math.sqrt(Math.abs(x)) + (20 * s(6 * x) + 20 * s(2 * x)) * 2 / 3 + (20 * s(y) + 40 * s(y / 3)) * 2 / 3 + (160 * s(y / 12) + 320 * s(y / 30)) * 2 / 3
        var b = 300 + x + 2 * y + .1 * x * x + .1 * x * y + .1 * Math.sqrt(Math.abs(x)) + (20 * s(6 * x) + 20 * s(2 * x)) * 2 / 3 + (20 * s(x) + 40 * s(x / 3)) * 2 / 3 + (150 * s(x / 12) + 300 * s(x / 30)) * 2 / 3
        val r = Math.toRadians(lat); val m = 1 - EE * Math.sin(r) * Math.sin(r); val q = Math.sqrt(m)
        a = a * 180 / (A * (1 - EE) / (m * q) * pi); b = b * 180 / (A / q * Math.cos(r) * pi)
        return a to b
    }

    /** 国内地图（高德、腾讯）上的坐标换成手机定位用的。国外两套一样，不动。 */
    fun toGps(lat: Double, lng: Double): Pair<Double, Double> {
        if (lng !in 72.004..137.8347 || lat !in .8293..55.8271) return lat to lng
        var x = lat; var y = lng
        repeat(4) { val (a, b) = shift(x, y); x = lat - a; y = lng - b }
        return x to y
    }
}
