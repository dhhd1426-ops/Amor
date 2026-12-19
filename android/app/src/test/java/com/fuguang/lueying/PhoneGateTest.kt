package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/** 手机操控的安全闸：规矩改了，这里就该跟着红。 */
class PhoneGateTest {
    private val me = "com.fuguang.lueying"
    private val shop = "com.example.shop"
    private fun check(pkg: String, mode: String, label: String? = null, write: Boolean = true, secret: Boolean = false, submit: Boolean = false,
                      granted: Set<String> = emptySet(), turnOk: Boolean = false, own: Map<String, String> = emptyMap()) =
        PhoneGate.check(pkg, me, own, mode, write, label, null, secret, submit, granted, turnOk).kind

    @Test fun banksAreNeverTouchedEvenForReading() {
        assertEquals(PhoneGate.REFUSE, check("com.icbc", PhoneGate.NEVER, write = false))
        assertEquals(PhoneGate.REFUSE, check("com.eg.android.AlipayGphone", PhoneGate.NEVER, "搜索"))
        assertEquals(29, PhoneGate.DENY.size)
    }

    @Test fun userCanLoosenOrTightenOneApp() {
        assertEquals(PhoneGate.GO, check("com.icbc", PhoneGate.NEVER, "搜索", own = mapOf("com.icbc" to PhoneGate.NORMAL)))
        assertEquals(PhoneGate.REFUSE, check(shop, PhoneGate.NEVER, "搜索", own = mapOf(shop to PhoneGate.OFF)))
    }

    @Test fun noAskModeStillHandsBackSecretsPaymentAndSettings() {
        assertEquals(PhoneGate.GO, check(shop, PhoneGate.NEVER, "发送"))
        assertEquals(PhoneGate.HAND, check(shop, PhoneGate.NEVER, secret = true))
        assertEquals(PhoneGate.HAND, check(shop, PhoneGate.NEVER, "确认支付 ¥23.50"))
        assertEquals(PhoneGate.HAND, check("com.android.settings", PhoneGate.NEVER, "蓝牙"))
        assertEquals(PhoneGate.GO, check("com.android.settings", PhoneGate.NEVER, write = false))
    }

    @Test fun wechatAsksEveryStepInAnyMode() {
        assertEquals(PhoneGate.CONFIRM, check("com.tencent.mm", PhoneGate.NEVER, "通讯录", granted = setOf("com.tencent.mm")))
        assertEquals(PhoneGate.GO, check("com.tencent.mm", PhoneGate.NEVER, write = false))
    }

    @Test fun askModeAsksOnEnteringAnAppAndBeforeSending() {
        assertEquals(PhoneGate.CONFIRM, check(shop, PhoneGate.ASK, "搜索"))
        assertEquals(PhoneGate.GO, check(shop, PhoneGate.ASK, "搜索", granted = setOf(shop)))
        assertEquals(PhoneGate.CONFIRM, check(shop, PhoneGate.ASK, "发送", granted = setOf(shop)))
        assertEquals(PhoneGate.CONFIRM, check(shop, PhoneGate.ASK, submit = true, granted = setOf(shop)))
        assertEquals(PhoneGate.GO, check(shop, PhoneGate.ASK, "发送", granted = setOf(shop, "$shop|发送")))
    }

    @Test fun turnModeAsksOnlyOnce() {
        assertEquals(PhoneGate.CONFIRM, check(shop, PhoneGate.TURN, "搜索"))
        assertEquals(PhoneGate.GO, check(shop, PhoneGate.TURN, "发送", turnOk = true))
    }

    @Test fun ownScreensAreNotOperated() {
        assertEquals(PhoneGate.REFUSE, check(me, PhoneGate.NEVER, "发送"))
    }

    @Test fun actionWordsCountOnlyAtTheEdgesOfALabel() {
        assertEquals("发送", PhoneGate.askWord("发送(3)"))
        assertEquals("删除", PhoneGate.askWord("确认删除"))
        assertNull(PhoneGate.askWord("发送验证码"))
        assertNull(PhoneGate.askWord("我的订单"))
        assertEquals("send", PhoneGate.askWord("Send"))
        assertNull(PhoneGate.askWord("Sender name"))
        assertEquals("付款", PhoneGate.payWord("去付款 >"))
        assertNull(PhoneGate.payWord("支付宝"))
    }

    @Test fun secretFieldsAreRecognised() {
        assertTrue(PhoneGate.secret("请输入验证码", null, false))
        assertTrue(PhoneGate.secret("", "com.x:id/et_pwd", false))
        assertTrue(PhoneGate.secret("", null, true))
        assertFalse(PhoneGate.secret("搜索", "com.x:id/search_box", false))
    }

    @Test fun cardAndIdNumbersAreMasked() {
        assertEquals("卡号 6222****90", PhoneGate.mask("卡号 6222021234567890"))
        assertEquals("1101****1X", PhoneGate.mask("11010119900307001X"))
        assertEquals("订单 20261219 共 3 件", PhoneGate.mask("订单 20261219 共 3 件"))
    }
}
