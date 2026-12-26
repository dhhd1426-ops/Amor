package com.fuguang.lueying

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 步骤卡（CookData.kt）：她填的东西怎么收成卡、填坏了怎么说、存了再读还是那张、换份数以后的用量。 */
class CookDataTest {
    private fun step(n: String, sec: Long = 0, done: String = "", say: String = "") = JSONObject().put("name", n).put("seconds", sec).put("hint", "看着点").put("detail", "$n，做到差不多就好。").put("done", done).put("say", say)
    private fun args(vararg s: JSONObject) = JSONObject().put("title", "肉松蛋糕").put("steps", JSONArray(s.toList())).put("items", JSONArray(listOf(
        JSONObject().put("name", "鸡蛋").put("amount", 4).put("unit", "个"), JSONObject().put("name", "低筋面粉").put("amount", 60).put("unit", "克"), JSONObject().put("name", "沙拉酱").put("unit", "适量"),
    ))).put("servings", 2).put("serving_unit", "份").put("end", "开吃")
    private fun make(a: JSONObject) = CookData.build(a, "ck1", "p", 5L)

    @Test fun roundTrip() {
        val (c, why) = make(args(step("打发蛋白"), step("进烤箱", 1080, "出炉", "可以拿出来了。"), step("抹酱")))
        assertEquals("", why); assertNotNull(c)
        val r = CookData.ref(c!!); assertTrue(CookData.isRef(r)); assertEquals(c, CookData.parse(r))
        assertEquals("", c.steps[0].big); assertEquals("出炉", c.steps[1].big)
        assertNull(CookData.parse("ring:{}")); assertNull(CookData.parse("cook:{坏的"))
    }

    @Test fun bad() {
        assertNull(make(args(step("一步"))).first)
        assertNull(make(args(*Array(13) { step("第$it") })).first)
        assertTrue("第 2 步" in make(args(step("和面"), step("醒面", 99_999))).second)
        assertTrue("title" in make(args(step("a"), step("b")).put("title", " ")).second)
        // 数组写成了字符串也认；到点的字没写就补上；没单位就不分份数
        val a = args(step("和面"), step("醒面", 60)); a.put("steps", a.getJSONArray("steps").toString()); a.remove("serving_unit")
        val c = make(a).first!!; assertEquals("时间到了", c.steps[1].big); assertEquals(1, c.count); assertEquals("", c.unit)
    }

    @Test fun amounts() {
        val c = make(args(step("a"), step("b"))).first!!
        assertEquals("4 个", CookData.amount(c.items[0], 2, c.count)); assertEquals("2 个", CookData.amount(c.items[0], 1, c.count)); assertEquals("6 个", CookData.amount(c.items[0], 3, c.count))
        assertEquals("适量", CookData.amount(c.items[2], 5, c.count))
        assertEquals("2.5 克", CookData.amount(CookItem("盐", 5.0, "克"), 1, 2)); assertEquals("33 克", CookData.amount(CookItem("糖", 100.0, "克"), 1, 3)); assertEquals("0.5 勺", CookData.amount(CookItem("油", 1.0, "勺"), 1, 2))
    }

    @Test fun words() {
        assertEquals("", CookData.time(0)); assertEquals("40 秒", CookData.time(40)); assertEquals("18 分", CookData.time(1080)); assertEquals("1 小时 30 分", CookData.time(5400)); assertEquals("1 分 30 秒", CookData.time(90)); assertEquals("1 小时 1 分", CookData.time(3661))
        assertEquals(0f, CookData.part(180, 180_000), .001f); assertEquals(.667f, CookData.part(180, 60_000), .001f); assertEquals(0f, CookData.part(0, 0), 0f)
        assertEquals(2 to .5f, CookData.split(2.5f, 4)); assertEquals(3, CookData.split(9f, 4).first)
        val c = make(args(step("和面"), step("醒面", 1800))).first!!
        assertTrue("做到第 2 步，还剩" in CookData.brief(c, CookAt(1, 2), "，还剩 3 分")); assertTrue("做完了" in CookData.brief(c, CookAt(2, 2), ""))
    }
}
