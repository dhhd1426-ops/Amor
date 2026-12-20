package com.fuguang.lueying

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 单独导出 / 导入一位助理（OnePack），和她先开口的对话怎么发给模型（Greet.opened）。 */
class OnePackTest {
    @Test fun `两个都留：编号全换新的，说过的话一个字不动`() {
        val root = JSONObject("""{"meta":{"persona":{"id":"1-p","m":[{"c":"100"}]},"seen":{"100":7}},"convs":[{"id":"100","a":"1-p","u":100,"m":[{"x":"编号是 100","by":"1-p","t":100}]}]}""")
        val out = OnePack.remap(root, mapOf("1-p" to "9-p", "100" to "900")) as JSONObject
        val meta = out.getJSONObject("meta")
        assertEquals("9-p", meta.getJSONObject("persona").getString("id"))
        assertEquals("900", meta.getJSONObject("persona").getJSONArray("m").getJSONObject(0).getString("c"))
        assertEquals(7, meta.getJSONObject("seen").getInt("900"))
        assertFalse(meta.getJSONObject("seen").has("100"))
        val c = out.getJSONArray("convs").getJSONObject(0)
        assertEquals("900", c.getString("id"))
        assertEquals(100, c.getInt("u"))
        val m = c.getJSONArray("m").getJSONObject(0)
        assertEquals("编号是 100", m.getString("x"))
        assertEquals("9-p", m.getString("by"))
        // 原来那份不动
        assertEquals("1-p", root.getJSONObject("meta").getJSONObject("persona").getString("id"))
    }

    @Test fun `一起导出两位同名的，文件不会互相盖掉`() {
        val used = HashSet<String>()
        assertEquals("Amor-助理-新的助理-1220-1430.fgly", OnePack.fileName("新的助理", "1220-1430", used))
        assertEquals("Amor-助理-新的助理 2-1220-1430.fgly", OnePack.fileName("新的助理", "1220-1430", used))
        assertEquals("Amor-助理-ab-1220-1430.fgly", OnePack.fileName("a/b:*", "1220-1430", used))
        assertEquals("Amor-助理-未命名-1220-1430.fgly", OnePack.fileName("///", "1220-1430", used))
        assertEquals("陆嘉静 3", OnePack.freeName("陆嘉静", setOf("陆嘉静", "陆嘉静 2")))
    }

    @Test fun `对话里的照片和文件都带上，跑出文件夹的引用不认`() {
        val msgs = listOf(
            ChatMsg("user", "看", files = listOf("abc/照片.jpg", "../x/y.jpg", "没有文件夹")),
            ChatMsg("assistant", "好", imgs = listOf("pic:b1/0", "note:1"), works = listOf("file:s1/合同.docx", "pact:1|早报", "w-1")),
        )
        assertEquals(setOf("attach/abc", "pics/b1", "sent/s1"), OnePack.folders(msgs))
    }

    @Test fun `她先开口的对话：发出去第一条是用户的，问候仍是她说的`() {
        val h = listOf(ChatMsg("assistant", "醒了没，饺子该煮上了。", at = 5), ChatMsg("user", "刚醒", at = 9))
        val out = Greet.opened(h, true, "他")
        assertEquals(listOf("user", "assistant", "user"), out.map { it.role })
        assertEquals("醒了没，饺子该煮上了。", out[1].text)
        assertTrue(out[0].text.contains("你自己说的"))
        // 每轮一样，缓存才认得
        assertEquals(out[0], Greet.opened(h, true, "他")[0])
        // 你先开口的、前面清空过的：原样
        assertEquals(h.drop(1), Greet.opened(h.drop(1), true, "他"))
        assertEquals(h, Greet.opened(h, false, "他"))
    }
}
