package com.fuguang.lueying

import org.json.JSONArray
import org.json.JSONObject

/**
 * 「列型号」接口回的内容怎么认。标准写法是 {"data":[{"id":…}]}，中转站还有几种：{"models":[{"slug" / "name"}]}、直接一个数组、数组里就是名字。
 * 纯逻辑，ModelListTest 直接测；去拉的是 AssistantApi.models。
 */
object ModelList {
    /** [window] 是对方写了的窗口大小，没写是 null。 */
    data class Item(val id: String, val window: Int?)

    private val names = listOf("id", "slug", "model", "name")
    private val windows = listOf("context_length", "context_window", "max_context_length", "max_input_tokens", "max_model_len")

    /** 不是接口的样子（多半是网页）回 null；是接口、但一个型号也没给，回空列表。对方在 200 里写了报错就抛出来。 */
    fun parse(body: String): List<Item>? {
        val t = body.trim()
        val arr = if (t.startsWith("[")) runCatching { JSONArray(t) }.getOrNull() ?: return null
        else {
            val o = runCatching { JSONObject(t) }.getOrNull() ?: return null
            o.optJSONArray("data") ?: o.optJSONArray("models") ?: run {
                val said = o.optJSONObject("error")?.optString("message").orEmpty()
                    .ifBlank { if (o.has("success") && !o.optBoolean("success")) o.optString("message") else "" }
                if (said.isNotBlank()) throw IllegalStateException("对方说：" + said.take(80))
                // 一个都没有时，有的家写 "data": null
                if (o.has("data") && o.isNull("data")) return emptyList()
                return null
            }
        }
        return List(arr.length()) { arr.opt(it) }.mapNotNull { item(it) }.distinctBy { it.id }
    }

    private fun item(v: Any?): Item? = when (v) {
        is String -> clean(v)?.let { Item(it, null) }
        is JSONObject -> names.firstNotNullOfOrNull { k -> (v.opt(k) as? String)?.let(::clean) }
            ?.let { id -> Item(id, windows.firstNotNullOfOrNull { k -> v.optInt(k, 0).takeIf { it > 0 } }) }
        else -> null
    }

    private fun clean(s: String) = s.trim().removePrefix("models/").takeIf { it.isNotEmpty() }
}
