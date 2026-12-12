package com.fuguang.lueying

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/**
 * 书源引擎守的是这几件事（不出网，网页都是写死的）：
 * 1. 三种常见书源（网页 + 默认规则、POST GBK 的 JSON 接口 + JS、XPath）都能搜出书名作者、走到正文；
 * 2. 一章分几页、目录分几页的，能接全，到下一章就停；
 * 3. 书源里的脚本碰不到系统：拿不到 Class、没有 Packages。
 */
class BookSourceTest {

    private val sent = ArrayList<BsHttp.Req>()

    private fun site(pages: Map<String, String>) {
        sent.clear()
        BsHttp.fetcher = { r ->
            sent.add(r)
            val key = r.url.substringBefore('?')
            val body = pages[r.url] ?: pages[key] ?: throw IllegalStateException("没这页：${r.url}")
            BsResp(r.url, body)
        }
    }

    // ───── 1. 网页书源：Legado 默认规则写法 ─────
    private val html = BsSource(JSONObject("""
        {"bookSourceName":"甲站","bookSourceUrl":"https://a.test",
         "searchUrl":"/search?q={{key}}",
         "ruleSearch":{"bookList":"class.list@tag.li","name":"tag.h3@text","author":"class.author@text##作者[：:]","bookUrl":"tag.a.0@href","lastChapter":"class.last@text"},
         "ruleBookInfo":{"intro":"id.intro@text","tocUrl":"id.toc@href"},
         "ruleToc":{"chapterList":"id.chapters@tag.a","chapterName":"text","chapterUrl":"href","nextTocUrl":"text.下一页@href"},
         "ruleContent":{"content":"id.content@html","nextContentUrl":"text.下一页@href","replaceRegex":"##本站广告.*"}}
    """.trimIndent()))

    private val htmlPages = mapOf(
        "https://a.test/search" to """<ul class="list">
            <li><h3>雪中悍刀行</h3><span class="author">作者：烽火戏诸侯</span><a href="/book/1">看</a><span class="last">第三章</span></li>
            <li><h3>剑来</h3><span class="author">作者：烽火戏诸侯</span><a href="/book/2">看</a></li></ul>""",
        "https://a.test/book/1" to """<p id="intro">江湖。</p><a id="toc" href="/book/1/toc">目录</a>""",
        "https://a.test/book/1/toc" to """<div id="chapters"><a href="/c/1">第一章 小二上酒</a><a href="/c/2">第二章 白狐儿脸</a></div><a href="/book/1/toc2">下一页</a>""",
        "https://a.test/book/1/toc2" to """<div id="chapters"><a href="/c/3">第三章 老黄</a></div>""",
        "https://a.test/c/1" to """<div id="content"><p>北凉王府。</p><p>本站广告请收藏</p></div><a href="/c/1_2">下一页</a>""",
        "https://a.test/c/1_2" to """<div id="content"><p>世子回府。</p></div><a href="/c/2">下一页</a>""",
    )

    @Test
    fun htmlSourceSearchTocAndPagedContent() {
        site(htmlPages)
        val books = BsWeb.search(html, "雪中")
        assertEquals(2, books.size)
        val b = books[0]
        assertEquals("雪中悍刀行", b.name)
        assertEquals("烽火戏诸侯", b.author)
        assertEquals("https://a.test/book/1", b.bookUrl)
        assertEquals("第三章", b.latestChapterTitle)
        assertTrue("搜索词要进地址", sent[0].url.contains("q=%E9%9B%AA%E4%B8%AD"))

        BsWeb.info(html, b)
        assertEquals("江湖。", b.intro)
        assertEquals("https://a.test/book/1/toc", b.tocUrl)

        val toc = BsWeb.toc(html, b)
        assertEquals("目录翻页要接上", listOf("第一章 小二上酒", "第二章 白狐儿脸", "第三章 老黄"), toc.map { it.title })

        val text = BsWeb.content(html, b, toc[0], toc[1].url)
        assertTrue("同一章的第二页要接上：$text", text.contains("北凉王府") && text.contains("世子回府"))
        assertFalse("广告要被 replaceRegex 去掉：$text", text.contains("广告"))
        assertFalse("到下一章就停，不能把第二章拿进来", sent.any { it.url == "https://a.test/c/2" })
    }

    // ───── 2. 接口书源：POST + GBK、JSONPath、jsLib、@js、NativeObject 当列表 ─────
    private val api = BsSource(JSONObject("""
        {"bookSourceName":"乙站","bookSourceUrl":"https://b.test",
         "jsLib":"function dec(s){ return java.base64Decode(s); }",
         "searchUrl":"https://b.test/api/search,{\"method\":\"POST\",\"body\":\"kw={{key}}&p={{page}}\",\"charset\":\"gbk\"}",
         "ruleSearch":{"bookList":"$.data[*]","name":"$.title","author":"$.author","bookUrl":"https://b.test/api/book/{{$.id}}"},
         "ruleBookInfo":{"tocUrl":"@js:'https://b.test/api/toc/'+JSON.parse(result).id"},
         "ruleToc":{"chapterList":"@js:JSON.parse(result).list","chapterName":"name","chapterUrl":"url"},
         "ruleContent":{"content":"$.text@js:dec(result)"}}
    """.trimIndent()))

    @Test
    fun jsonSourceWithPostGbkAndJsLib() {
        val chapter = Base64.getEncoder().encodeToString("萧炎，斗之气三段。".toByteArray())
        site(mapOf(
            "https://b.test/api/search" to """{"data":[{"id":7,"title":"斗破苍穹","author":"天蚕土豆"}]}""",
            "https://b.test/api/book/7" to """{"id":7}""",
            "https://b.test/api/toc/7" to """{"list":[{"name":"第一章 陨落的天才","url":"https://b.test/api/c/1"}]}""",
            "https://b.test/api/c/1" to """{"text":"$chapter"}""",
        ))
        val books = BsWeb.search(api, "斗破")
        assertEquals(1, books.size)
        assertEquals("斗破苍穹", books[0].name)
        assertEquals("天蚕土豆", books[0].author)
        assertEquals("https://b.test/api/book/7", books[0].bookUrl)
        val post = sent[0]
        assertEquals("POST", post.method)
        assertEquals("GBK 编码的表单", "kw=%B6%B7%C6%C6&p=1", String(post.body!!))

        BsWeb.info(api, books[0])
        assertEquals("https://b.test/api/toc/7", books[0].tocUrl)
        val toc = BsWeb.toc(api, books[0])
        assertEquals("第一章 陨落的天才", toc.single().title)
        assertEquals("萧炎，斗之气三段。", BsWeb.content(api, books[0], toc[0], null).trim())
    }

    // ───── 3. XPath 书源，@put / @get 存取变量 ─────
    @Test
    fun xpathSourceAndPutGet() {
        val src = BsSource(JSONObject("""
            {"bookSourceName":"丙站","bookSourceUrl":"https://c.test","searchUrl":"https://c.test/s?k={{key}}",
             "ruleSearch":{"bookList":"//div[@class='item']","name":"//h3/text()@put:{\"sid\":\"//span/text()\"}","author":"//em/text()","bookUrl":"https://c.test/b/@get:{sid}"}}
        """.trimIndent()))
        site(mapOf("https://c.test/s" to """<div class="item"><h3>三体</h3><em>刘慈欣</em><span>42</span></div>"""))
        val b = BsWeb.search(src, "三体").single()
        assertEquals("三体", b.name)
        assertEquals("刘慈欣", b.author)
        assertEquals("https://c.test/b/42", b.bookUrl)
    }

    // ───── 番茄内置书源：搜书 → 官网目录（按卷分组） → 正文去掉听书标记 ─────
    @Test
    fun fanqieBuiltinSource() {
        val src = BsSource(BsFanqie.json())
        val dir = "https://fanqienovel.com/api/reader/directory/detail?bookId=7143038691944959011"
        site(mapOf(
            "http://101.35.133.34:5000/api/search" to """{"code":200,"data":{"search_tabs":[
                {"title":"综合","data":[]},
                {"title":"书籍","data":[{"book_data":[{"book_id":"7143038691944959011","book_name":"十日终焉","author":"杀虫队队员","abstract":"十日。","word_number":"3000000"}]}]}]}}""",
            dir to """{"code":0,"data":{"chapterListWithVolume":[
                [{"itemId":"101","title":"第1章 空屋"},{"itemId":"102","title":"第2章 规则"}],
                [{"itemId":"201","title":"第3章 终焉"}]]}}""",
            "http://101.35.133.34:5000/api/raw_full" to """{"code":200,"data":{"content":"<div class=\"novel-fm-asr\">听书</div><p>齐夏睁开了眼。</p>{!-- PGC_VOICE:{\"a\":1} --}<p>房间里有九个人。</p>"}}""",
        ))
        val b = BsWeb.search(src, "十日终焉").single()
        assertEquals("十日终焉", b.name)
        assertEquals("杀虫队队员", b.author)
        assertEquals(dir, b.bookUrl)
        BsWeb.info(src, b)
        val toc = BsWeb.toc(src, b)
        assertEquals("几卷的目录要接成一串", listOf("第1章 空屋", "第2章 规则", "第3章 终焉"), toc.map { it.title })
        assertEquals("http://101.35.133.34:5000/api/raw_full?item_id=101", toc[0].url)
        val text = BsWeb.content(src, b, toc[0], toc[1].url)
        assertTrue("正文要在：$text", text.contains("齐夏睁开了眼") && text.contains("房间里有九个人"))
        assertFalse("听书标记要去掉：$text", text.contains("听书") || text.contains("PGC_VOICE"))
    }

    // ───── 4. 脚本碰不到系统 ─────
    @Test
    fun scriptsCannotReachTheSystem() {
        val rule = BsRule(BsBook(), html).setContent("<p>x</p>")
        for (js in listOf(
            "java.getClass().forName('java.lang.Runtime')",
            "java.lang.Runtime.getRuntime()",
            "''.getClass()",
            "new Packages.java.io.File('/')",
            "Packages.java.lang.Runtime.getRuntime()",
            "new Packages.java.net.URL('https://a.test').openConnection()",
        )) {
            val r = runCatching { rule.evalJS(js) }
            if (r.isSuccess && r.getOrNull() != null) fail("脚本不该拿到：$js → ${r.getOrNull()}")
        }
        assertEquals("正常的脚本照常跑", "3", rule.evalJS("String(1+2)"))
        assertEquals("书源常写的 Java 字符串、编码照常能用", "%E9%9B%AA", rule.evalJS("String(Packages.java.net.URLEncoder.encode(new Packages.java.lang.String('雪'), 'UTF-8'))"))
    }

    // ───── 5. http:// 的站自己读回应：分块的要拼对 ─────
    @Test
    fun plainHttpResponseWithChunks() {
        val raw = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nTransfer-Encoding: chunked\r\nSet-Cookie: a=1; path=/\r\n\r\n" +
            "5\r\n<p>ab\r\n5;x=1\r\ncd</p\r\n1\r\n>\r\n0\r\n\r\n"
        val (code, headers, body) = BsHttp.parsePlainForTest(raw.toByteArray(Charsets.ISO_8859_1))
        assertEquals(200, code)
        assertEquals("<p>abcd</p>", String(body))
        assertEquals("a=1; path=/", headers.first { it.first == "Set-Cookie" }.second)
    }

    // ───── 6. java.get 的结果能接着取 cookie 和头（和图书那类书源：先拿 PHPSESSID，再拿 token 头）─────
    @Test
    fun javaGetResponseHasCookieAndHeader() {
        BsHttp.fetcher = { r ->
            if (r.url.endsWith("/page")) BsResp(r.url, "<html>页</html>", 200, mapOf("Set-Cookie" to "PHPSESSID=abc; path=/"), mapOf("PHPSESSID" to "abc"))
            else BsResp(r.url, "", 200, mapOf("token" to "T-" + r.headers["cookie"]))
        }
        val rule = BsRule(BsBook(), html).setContent("<p>x</p>")
        val js = "var c='PHPSESSID='+java.get('https://a.test/page',{}).cookie('PHPSESSID'); String(java.get('https://a.test/r1.json',{'X-Requested-With':'XMLHttpRequest','cookie':String(c)}).header('token'))"
        assertEquals("T-PHPSESSID=abc", rule.evalJS(js))
    }

    // ───── 他点名「只用番茄」：只搜名字对得上的书源 ─────
    private fun named(n: String, url: String, group: String = "") = BsSource(JSONObject().put("bookSourceName", n).put("bookSourceUrl", url).put("bookSourceGroup", group))

    @Test fun namingASourceSearchesOnlyThatOne() {
        val all = listOf(named("番茄小说", "https://fanqienovel.com#amor"), named("笔趣阁", "https://biquge.test"), named("起点中文网", "https://m.qidian.com"))
        assertEquals(listOf("番茄小说"), bsPick(all, listOf("番茄")).map { it.bookSourceName })
        // 写网址里的字也认，不分大小写；写了几个就是这几个
        assertEquals(listOf("笔趣阁", "起点中文网"), bsPick(all, listOf("BIQUGE", "起点")).map { it.bookSourceName })
        // 没点名：全部；点了名却一个都对不上：一个都不搜（不能悄悄退回全部）
        assertEquals(3, bsPick(all, emptyList()).size)
        assertEquals(3, bsPick(all, listOf(" ")).size)
        assertTrue(bsPick(all, listOf("晋江")).isEmpty())
    }

    // ───── 书源页按分组折叠 ─────
    @Test fun sourcesFoldByTheirFirstGroup() {
        assertEquals("男频", named("a", "https://a.test", "男频,精品").groupName)
        assertEquals("女频", named("a", "https://a.test", " ；女频").groupName)
        assertEquals("未分组", named("a", "https://a.test").groupName)
    }

    // ───── 点了停止：卡着的请求马上断，不等超时 ─────
    @Test fun stoppingCutsTheRequestInFlight() {
        val ab = BsAbort()
        var closed = 0
        ab.hold { closed++ }
        ab.kill()
        assertEquals(1, closed)
        // 已经停了，后面再发起的请求一上来就断
        ab.hold { closed++ }
        assertEquals(2, closed)
        BsAbort.now.set(ab)
        try { BsAbort.check(); fail("停了以后不该再发请求") } catch (e: java.io.InterruptedIOException) { } finally { BsAbort.now.set(null) }
        BsAbort.check()
    }
}
