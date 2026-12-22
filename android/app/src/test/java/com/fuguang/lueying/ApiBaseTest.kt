package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/** 接口地址怎么认（ApiBase.kt）：没写 /v1 的多试一个，连接口路径一起粘的拆开，写了版本的不动。 */
class ApiBaseTest {
    @Test fun bareSiteAlsoTriesV1() {
        assertEquals(listOf("https://api.zhatgpt.com", "https://api.zhatgpt.com/v1"), ApiBase.candidates("https://api.zhatgpt.com"))
        assertEquals(listOf("https://a.com/api", "https://a.com/api/v1"), ApiBase.candidates(" https://a.com/api/ "))
        // 域名里带 v1 的不算写了版本
        assertEquals(listOf("https://v1.a.com", "https://v1.a.com/v1"), ApiBase.candidates("https://v1.a.com"))
    }

    @Test fun versionedAddressIsLeftAlone() {
        listOf("https://api.openai.com/v1", "https://open.bigmodel.cn/api/paas/v4", "https://generativelanguage.googleapis.com/v1beta/openai", "https://dashscope.aliyuncs.com/compatible-mode/v1")
            .forEach { assertEquals(listOf(it), ApiBase.candidates(it)) }
    }

    @Test fun pastedEndpointIsCutOff() {
        assertEquals("https://a.com/v1", ApiBase.clean("https://a.com/v1/chat/completions"))
        assertEquals("https://a.com/v1", ApiBase.clean("https://a.com/v1/messages/"))
        assertEquals("https://a.com", ApiBase.clean("https://a.com/chat/completions?x=1"))
        assertEquals(listOf(""), ApiBase.candidates("  "))
    }
}
