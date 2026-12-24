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
}
