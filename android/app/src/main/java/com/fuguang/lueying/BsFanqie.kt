package com.fuguang.lueying

import org.json.JSONObject

/**
 * 内置的番茄书源（Legado 格式，[BookStore] 第一次加载时装一次，删了不再装回来）。
 * 接口照两个开源下载器：
 * - 搜书、正文：ying-ck/fanqienovel-downloader 用的 /api/search、/api/raw_full（个人搭的服务器，随时可能停）；
 * - 目录：zhongbai2333/Tomato-Novel-Downloader 用的番茄官网 /api/reader/directory/detail。
 * 正文里 novel-fm-asr 那几段和 {!--PGC_VOICE--} 是听书用的标记，和 fanqienovel-downloader 一样去掉。
 */
object BsFanqie {
    const val URL = "https://fanqienovel.com#amor"
    private const val API = "http://101.35.133.34:5000"

    fun json(): JSONObject = JSONObject()
        .put("bookSourceName", "番茄小说")
        .put("bookSourceUrl", URL)
        .put("bookSourceType", 0)
        .put("header", """{"User-Agent":"Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36","Referer":"https://fanqienovel.com/"}""")
        .put("searchUrl", "$API/api/search?key={{key}}&offset=0")
        .put("ruleSearch", JSONObject()
            .put("bookList", "$.data.search_tabs[*].data[*].book_data[0]")
            .put("name", "$.book_name")
            .put("author", "$.author")
            .put("intro", "$.abstract")
            .put("kind", "$.category")
            .put("wordCount", "$.word_number")
            .put("coverUrl", "$.thumb_url")
            .put("bookUrl", "https://fanqienovel.com/api/reader/directory/detail?bookId={{$.book_id}}"))
        .put("ruleBookInfo", JSONObject())
        .put("ruleToc", JSONObject()
            .put("chapterList", "$.data.chapterListWithVolume[*][*]")
            .put("chapterName", "$.title")
            .put("chapterUrl", "$API/api/raw_full?item_id={{$.itemId}}"))
        .put("ruleContent", JSONObject()
            .put("content", "$.data.content##<(div|span|section)[^>]*novel-fm-asr[^>]*>[\\s\\S]*?</\\1>|\\{!--[\\s\\S]*?--\\}"))
}
