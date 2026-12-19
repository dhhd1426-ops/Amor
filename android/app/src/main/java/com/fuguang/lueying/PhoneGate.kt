package com.fuguang.lueying

/**
 * 手机操控的安全闸：哪些应用不碰、哪些步骤要先问、哪些要交还给人。纯逻辑，不带安卓类型，`PhoneGateTest` 直接测。
 *
 * 名单和敏感词照 DSH Go（ccch1mneyyy/dsh-Go，AGPL-3.0）的 `phone/SafetyGate.kt`、`phone/SensitiveWords.kt`：
 * 系统页只读不动、支付银行券商默认不碰、微信每一步都确认；动作词要落在按钮文字的开头或结尾才算。
 * 谁来指挥（哪家模型、走控件树还是截图）都过这一道闸，所以放在「手和眼」这一层。
 */
object PhoneGate {
    /** 确认方式（「我的 › 功能 › 手机操控 › 确认方式」）。 */
    const val ASK = "ask"
    const val TURN = "turn"
    const val NEVER = "never"

    /** 应用名单里一个应用的三种规矩。 */
    const val NORMAL = "normal"
    const val EVERY = "every"
    const val OFF = "off"

    /** 系统设置、权限、安装器、各家安全中心：能读，不替人动。 */
    val SYSTEM = setOf(
        "com.android.settings", "com.android.systemui",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller", "com.miui.packageinstaller",
        "com.android.settings.intelligence",
        "com.miui.securitycenter", "com.miui.securityadd", "com.miui.securitycore",
        "com.coloros.safecenter", "com.oplus.safecenter", "com.coloros.securitypermission", "com.oplus.securitypermission",
        "com.vivo.permissionmanager", "com.iqoo.secure",
        "com.huawei.systemmanager", "com.hihonor.systemmanager", "com.huawei.security", "com.hihonor.security",
        "com.samsung.android.lool", "com.samsung.android.sm", "com.samsung.accessibility",
        "com.google.android.marvin.talkback",
        "com.android.keychain", "com.android.vpndialogs", "com.android.certinstaller",
    )

    /** 支付、银行、券商：默认不碰（不读也不动）。一共 29 个。 */
    val DENY = listOf(
        "com.eg.android.AlipayGphone", "com.unionpay", "com.chinatelecom.bestpayclient", "com.jd.jrapp",
        "cn.gov.pbc.dcep", "com.paypal.android.p2pmobile", "com.mybank.android.phone", "com.webank.wemoney",
        "com.icbc", "com.chinamworld.main", "com.android.bankabc", "com.chinamworld.bocmbci", "com.bankcomm.Bankcomm",
        "cmb.pb", "com.cmbchina.ccd.pluto.cmbActivity", "com.yitong.mbank.psbc", "cn.com.spdb.mobilebank.per",
        "cn.com.cmbc.newmbank", "com.ecitic.bank.mobile", "com.cebbank.mobile.cemb", "com.pingan.paces.ccms",
        "com.cgbchina.xpt", "com.bankofbeijing.mobilebanking",
        "com.hexin.plat.android", "com.eastmoney.android.berlin", "com.lphtsccft", "com.xueqiu.android",
        "cn.futu.trader", "com.tigerbrokers.stock",
    )

    /** 微信：能读，每一步动作都问。 */
    val EVERY_STEP = listOf("com.tencent.mm")

    /** 这个应用现在按哪种规矩来：[own] 是用户自己改过的，没改过的按默认名单。 */
    fun rule(pkg: String, own: Map<String, String>): String =
        own[pkg] ?: if (pkg in DENY) OFF else if (pkg in EVERY_STEP) EVERY else NORMAL

    private val askWords = listOf("发送", "发布", "提交", "购买", "下单", "删除", "清空", "卸载", "注销", "退出登录", "授权", "拨打")
    private val payWords = listOf("支付", "付款", "转账", "发红包", "塞钱进红包")
    /** 带着动作词、其实只是去看看或者收东西的按钮。 */
    private val harmless = setOf("支付宝", "购买记录", "订单记录", "发送验证码", "获取验证码", "清空搜索历史", "搜索历史", "删除搜索记录", "领红包", "拆红包", "支付方式", "支付设置", "付款码")
    private val askEnglish = listOf("send", "post", "publish", "submit", "buy", "purchase", "checkout", "place order", "delete", "uninstall", "log out", "sign out", "authorize", "call")
    private val payEnglish = listOf("pay", "payment", "transfer")
    private val secretWords = listOf("密码", "验证码", "校验码", "动态码", "安全码", "cvv", "cvc", "password", "passcode", "verification code")
    private val secretIds = setOf("password", "passwd", "pwd", "passcode", "otp", "cvv", "cvc", "smscode", "verifycode", "authcode")

    /** 按钮文字两头的价钱、数量、箭头不算数：「确认支付 ¥23.50」「发送(3)」「去付款 >」。 */
    private val edge = Regex("^(?:[¥￥$€£]\\s*)?\\d[\\d,.]*\\s*(?:元|块)?\\s+|[\\s:：]*[(（\\[【]?\\s*(?:[¥￥$€£]\\s*)?\\d[\\d,.]*\\s*(?:元|块|件|个)?\\s*[)）\\]】]?$|[\\s>›»→·•…!！。,，:：]+$")

    private fun core(label: String): String {
        var t = label.trim()
        while (true) {
            val n = edge.replace(t, "").trim()
            if (n == t || n.isEmpty()) return t
            t = n
        }
    }

    private fun word(text: String, words: List<String>, english: List<String>): String? {
        if (text.isEmpty() || text in harmless) return null
        words.firstOrNull { text.startsWith(it) || text.endsWith(it) }?.let { return it }
        val low = text.lowercase()
        return english.firstOrNull { w ->
            (low.startsWith(w) && (low.length == w.length || !low[w.length].isLetterOrDigit())) ||
                (low.endsWith(w) && (low.length == w.length || !low[low.length - w.length - 1].isLetterOrDigit()))
        }
    }

    /** 点这个按钮算不算「发出去、删掉、下单」这类回不了头的事：算就给出那个词。 */
    fun askWord(label: String?): String? = word(core(label.orEmpty()), askWords, askEnglish)

    /** 点这个按钮是不是在付钱。 */
    fun payWord(label: String?): String? = word(core(label.orEmpty()), payWords, payEnglish)

    /** 这个输入框是不是密码、验证码。[password] 是系统自己标的密码框。 */
    fun secret(label: String?, viewId: String?, password: Boolean): Boolean {
        if (password) return true
        val t = label.orEmpty().lowercase()
        if (secretWords.any { t.contains(it) }) return true
        val id = viewId.orEmpty().substringAfterLast('/').lowercase()
        return id.split('_', '-').any { it in secretIds } || secretIds.any { id.endsWith(it) }
    }

    /** 银行卡号、身份证号发给模型前先打码：留前 4 后 2。 */
    private val longDigits = Regex("(?<![\\d.])(?:\\d{17}[\\dXx]|\\d{13,19})(?![\\d.])")
    fun mask(text: String): String = longDigits.replace(text) { m -> m.value.take(4) + "****" + m.value.takeLast(2) }

    const val GO = 0
    const val CONFIRM = 1
    const val HAND = 2
    const val REFUSE = 3

    /** 闸的结论：放行、先问（[word] 是命中的动作词，没有就是「第一次进这个应用」）、交还给人、不做。 */
    class Verdict(val kind: Int, val why: String = "", val word: String = "")

    /**
     * 这一步让不让做。
     * [write] 读屏是 false，点、输入、滚动、按键是 true；[label] 是要点的那个东西上的字；[submit] 输入后要不要按发送；
     * [granted] 这一轮已经点过头的：应用包名，和「包名|动作词」；[turnOk] 「本轮问一次」里那一次问过了没有。
     */
    fun check(
        pkg: String, self: String, own: Map<String, String>, mode: String, write: Boolean,
        label: String? = null, viewId: String? = null, secretField: Boolean = false, submit: Boolean = false,
        granted: Set<String> = emptySet(), turnOk: Boolean = false,
    ): Verdict {
        if (pkg == self) return Verdict(REFUSE, "Amor 自己的界面不操作")
        val r = rule(pkg, own)
        if (r == OFF) return Verdict(REFUSE, "这个应用在「不碰」名单里")
        if (!write) return Verdict(GO)
        if (pkg in SYSTEM) return Verdict(HAND, "系统设置需要你来操作")
        if (secretField) return Verdict(HAND, "密码和验证码需要你来输入")
        payWord(label)?.let { return Verdict(HAND, "付款需要你来操作", it) }
        val hit = askWord(label) ?: if (submit) "发送" else null
        if (r == EVERY) return Verdict(CONFIRM, "这个应用每一步都确认", hit.orEmpty())
        if (mode == NEVER) return Verdict(GO)
        if (mode == TURN) return if (turnOk) Verdict(GO) else Verdict(CONFIRM, if (pkg in granted) "" else "第一次进这个应用", hit.orEmpty())
        if (pkg !in granted) return Verdict(CONFIRM, "第一次进这个应用", hit.orEmpty())
        if (hit != null && "$pkg|$hit" !in granted) return Verdict(CONFIRM, "", hit)
        return Verdict(GO)
    }
}
