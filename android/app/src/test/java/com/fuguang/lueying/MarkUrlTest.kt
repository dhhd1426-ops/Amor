package com.fuguang.lueying

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MarkUrlTest {
    @Test fun samePage() {
        assertEquals(MarkUrl.key("https://a.com"), MarkUrl.key("https://a.com/"))
        assertEquals(MarkUrl.key("https://a.com/p?id=1"), MarkUrl.key("https://a.com/p?id=1#comments"))
    }
    @Test fun differentPage() {
        assertNotEquals(MarkUrl.key("https://a.com/p?id=1"), MarkUrl.key("https://a.com/p?id=2"))
        assertNotEquals(MarkUrl.key("https://a.com/#/one"), MarkUrl.key("https://a.com/#/two"))
        assertNotEquals(MarkUrl.key("https://a.com/#!one"), MarkUrl.key("https://a.com/"))
    }
    @Test fun host() {
        assertEquals("a.com", MarkUrl.host("https://www.A.com/x"))
        assertEquals("a.com:8080", MarkUrl.host("http://me@a.com:8080?q=1"))
        assertEquals("", MarkUrl.host("about:blank"))
    }
    private val marks = listOf("https://a.com/", "https://b.com/one", "https://b.com/two", "https://m.c.com/")
    private fun now(u: String, mark: String = "", landed: String = "") = MarkUrl.current(u, marks, mark, landed)
    @Test fun currentMark() {
        // 这一页自己收藏过
        assertEquals("https://b.com/two", now("https://b.com/two#x", "https://b.com/one"))
        // 从收藏进来，在网站里点进别的页
        assertEquals("https://b.com/one", now("https://b.com/other", "https://b.com/one"))
        assertEquals("https://a.com", now("https://www.a.com/deep"))
        assertEquals("https://m.c.com", now("https://www.c.com/x"))
        // 收藏的网址跳到了别的域名
        assertEquals("https://a.com", now("https://a-new.com/p", "https://a.com", "a-new.com"))
        // 分不清是哪一个、去了没收藏的网站、收藏已经取消、空白页
        assertEquals(null, now("https://b.com/other"))
        assertEquals(null, now("https://z.com/", "https://a.com", "a.com"))
        assertEquals(null, now("https://z.com/", "https://z.com", "z.com"))
        assertEquals(null, now(""))
    }
}
