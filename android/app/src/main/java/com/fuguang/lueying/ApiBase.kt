package com.fuguang.lueying

/**
 * 用户填的接口地址怎么认：网站给什么就粘什么，不用管有没有 /v1、是不是连接口路径一起复制了。
 * 纯逻辑，ApiBaseTest 直接测；逐个去试的是 AssistantApi.models。
 */
object ApiBase {
    /** 连着接口路径一起粘进来的：把这一截去掉，只留前面的地址。 */
    private val tail = Regex("/(chat/completions|completions|responses|messages|models|embeddings)/*$", RegexOption.IGNORE_CASE)
    /** 地址里已经写了版本（/v1、/v4、/v1beta/openai、/compatible-mode/v1）：不再补。 */
    private val versioned = Regex("/v\\d+[a-z0-9]*(/|$)", RegexOption.IGNORE_CASE)

    fun clean(raw: String): String {
        val s = raw.trim().substringBefore('#').substringBefore('?').trimEnd('/')
        return s.replace(tail, "").trimEnd('/')
    }

    /** 依次试哪几个：先是他填的，没写版本的再试补上 /v1 的。 */
    fun candidates(raw: String): List<String> {
        val b = clean(raw)
        val path = b.substringAfter("://", b).substringAfter('/', "").let { if (it.isEmpty()) "" else "/$it" }
        return if (b.isEmpty() || versioned.containsMatchIn(path)) listOf(b) else listOf(b, "$b/v1")
    }
}
