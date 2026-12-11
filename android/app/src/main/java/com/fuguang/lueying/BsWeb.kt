package com.fuguang.lueying

/**
 * 用一个书源走完一本书：搜索 → 详情 → 目录 → 正文（照 Legado 的 WebBook、BookList、BookInfo、BookChapterList、BookContent）。
 * 都是阻塞调用，放在 IO 线程里跑；出错直接抛，调用的那头决定怎么说。
 */
object BsWeb {

    fun search(src: BsSource, key: String): List<BsBook> {
        val searchUrl = src.searchUrl ?: throw IllegalStateException("这个书源不能搜索")
        val data = BsBook()
        val u = BsUrl(searchUrl, key = key, page = 1, baseUrl = src.bookSourceUrl, source = src, book = data)
        val res = u.fetch()
        val body = res.body() ?: throw IllegalStateException("没拿到网页：${u.ruleUrl}")
        return bookList(src, data, u, res.url(), body)
    }

    private fun bookList(src: BsSource, data: BsBook, u: BsUrl, baseUrl: String, body: String): List<BsBook> {
        val rule = BsRule(data, src)
        rule.setContent(body).setBaseUrl(baseUrl)
        rule.setRedirectUrl(baseUrl)
        src.bookUrlPattern?.let { p ->
            if (runCatching { baseUrl.matches(p.toRegex()) }.getOrDefault(false)) return listOfNotNull(infoItem(src, rule, u, body, baseUrl, data))
        }
        var listRule = src.rule("ruleSearch", "bookList").orEmpty()
        var reverse = false
        if (listRule.startsWith("-")) { reverse = true; listRule = listRule.substring(1) }
        if (listRule.startsWith("+")) listRule = listRule.substring(1)
        val items = rule.getElements(listRule)
        if (items.isEmpty() && src.bookUrlPattern.isNullOrEmpty()) return listOfNotNull(infoItem(src, rule, u, body, baseUrl, data))
        val rName = rule.splitSourceRule(src.rule("ruleSearch", "name"))
        val rUrl = rule.splitSourceRule(src.rule("ruleSearch", "bookUrl"))
        val rAuthor = rule.splitSourceRule(src.rule("ruleSearch", "author"))
        val rCover = rule.splitSourceRule(src.rule("ruleSearch", "coverUrl"))
        val rIntro = rule.splitSourceRule(src.rule("ruleSearch", "intro"))
        val rKind = rule.splitSourceRule(src.rule("ruleSearch", "kind"))
        val rLast = rule.splitSourceRule(src.rule("ruleSearch", "lastChapter"))
        val rWords = rule.splitSourceRule(src.rule("ruleSearch", "wordCount"))
        val out = ArrayList<BsBook>()
        for (item in items) {
            val b = BsBook()
            data.getVariableMap().forEach { (k, v) -> b.putVariable(k, v) }
            b.origin = src.bookSourceUrl; b.originName = src.bookSourceName; b.type = src.bookSourceType
            rule.setRuleData(b)
            rule.setContent(item)
            b.name = BsText.bookName(rule.getString(rName))
            if (b.name.isEmpty()) continue
            b.author = BsText.bookAuthor(rule.getString(rAuthor))
            runCatching { b.kind = rule.getStringList(rKind, null, false)?.joinToString(",") }
            runCatching { b.wordCount = rule.getString(rWords) }
            runCatching { b.latestChapterTitle = rule.getString(rLast) }
            runCatching { b.intro = BsText.format(rule.getString(rIntro)) }
            runCatching { rule.getString(rCover).takeIf { it.isNotEmpty() }?.let { b.coverUrl = BsHttp.absolute(baseUrl, it) } }
            b.bookUrl = rule.getString(rUrl, null, true).ifEmpty { baseUrl }
            if (b.bookUrl == baseUrl) b.infoHtml = body
            if (out.none { it.bookUrl == b.bookUrl && it.name == b.name }) out.add(b)
        }
        if (reverse) out.reverse()
        return out
    }

    private fun infoItem(src: BsSource, rule: BsRule, u: BsUrl, body: String, baseUrl: String, data: BsBook): BsBook? {
        val b = BsBook()
        data.getVariableMap().forEach { (k, v) -> b.putVariable(k, v) }
        b.bookUrl = baseUrl
        b.origin = src.bookSourceUrl; b.originName = src.bookSourceName; b.type = src.bookSourceType
        rule.setRuleData(b)
        analyzeInfo(src, b, body, rule, baseUrl, baseUrl)
        if (b.name.isBlank()) return null
        b.infoHtml = body
        return b
    }

    /** 详情页：补全书名作者简介，拿到目录地址。 */
    fun info(src: BsSource, b: BsBook) {
        val html = b.infoHtml
        if (!html.isNullOrEmpty()) {
            val rule = BsRule(b, src).setContent(html).setBaseUrl(b.bookUrl)
            rule.setRedirectUrl(b.bookUrl)
            analyzeInfo(src, b, html, rule, b.bookUrl, b.bookUrl)
            return
        }
        val u = BsUrl(b.bookUrl, baseUrl = src.bookSourceUrl, source = src, book = b)
        val res = u.fetch()
        val body = res.body() ?: throw IllegalStateException("详情页没打开：${b.bookUrl}")
        val rule = BsRule(b, src).setContent(body).setBaseUrl(b.bookUrl)
        rule.setRedirectUrl(res.url())
        analyzeInfo(src, b, body, rule, b.bookUrl, res.url())
    }

    private fun analyzeInfo(src: BsSource, b: BsBook, body: String, rule: BsRule, baseUrl: String, redirectUrl: String) {
        fun r(k: String) = src.rule("ruleBookInfo", k)
        r("init")?.let { rule.getElement(it)?.let { e -> rule.setContent(e) } }
        BsText.bookName(rule.getString(r("name"))).let { if (it.isNotEmpty() && b.name.isEmpty()) b.name = it }
        BsText.bookAuthor(rule.getString(r("author"))).let { if (it.isNotEmpty() && b.author.isEmpty()) b.author = it }
        runCatching { rule.getStringList(r("kind"))?.joinToString(",")?.let { if (it.isNotEmpty()) b.kind = it } }
        runCatching { rule.getString(r("wordCount")).let { if (it.isNotEmpty()) b.wordCount = it } }
        runCatching { rule.getString(r("lastChapter")).let { if (it.isNotEmpty()) b.latestChapterTitle = it } }
        runCatching { BsText.format(rule.getString(r("intro"))).let { if (it.isNotEmpty()) b.intro = it } }
        runCatching { rule.getString(r("coverUrl")).let { if (it.isNotEmpty()) b.coverUrl = BsHttp.absolute(redirectUrl, it) } }
        b.tocUrl = rule.getString(r("tocUrl"), true).ifEmpty { baseUrl }
        if (b.tocUrl == baseUrl) b.tocHtml = body
    }

    /** 目录：翻页的跟着下一页走，最多 200 页。 */
    fun toc(src: BsSource, b: BsBook): List<BsChapter> {
        val (body, redirect) = b.tocHtml?.takeIf { b.tocUrl == b.bookUrl }?.let { it to b.tocUrl }
            ?: BsUrl(b.tocUrl, baseUrl = b.bookUrl, source = src, book = b).fetch().let { (it.body() ?: throw IllegalStateException("目录页没打开")) to it.url() }
        var listRule = src.rule("ruleToc", "chapterList").orEmpty()
        var reverse = false
        if (listRule.startsWith("-")) { reverse = true; listRule = listRule.substring(1) }
        if (listRule.startsWith("+")) listRule = listRule.substring(1)
        val all = ArrayList<BsChapter>()
        val seen = arrayListOf(redirect)
        var page = chapters(src, b, b.tocUrl, redirect, body, listRule, true)
        all.addAll(page.first)
        if (page.second.size == 1) {
            var next = page.second[0]
            while (next.isNotEmpty() && next !in seen && seen.size < 200) {
                seen.add(next)
                val res = BsUrl(next, source = src, book = b).fetch()
                val nb = res.body() ?: break
                page = chapters(src, b, next, res.url(), nb, listRule, true)
                all.addAll(page.first)
                next = page.second.firstOrNull().orEmpty()
            }
        } else if (page.second.size > 1) {
            for (u in page.second.take(200)) {
                val res = runCatching { BsUrl(u, source = src, book = b).fetch() }.getOrNull() ?: continue
                all.addAll(chapters(src, b, u, res.url(), res.body() ?: continue, listRule, false).first)
            }
        }
        if (all.isEmpty()) throw IllegalStateException("目录是空的")
        if (reverse) all.reverse()
        val list = all.distinctBy { it.url + "\u0000" + it.title }
        list.forEachIndexed { i, c -> c.index = i }
        src.rule("ruleToc", "formatJs")?.let { js ->
            list.forEachIndexed { i, c -> runCatching { BsJs.eval(js, mapOf("index" to i + 1, "chapter" to c, "title" to c.title, "gInt" to 0), src)?.toString()?.let { c.title = it } } }
        }
        return list
    }

    private fun chapters(src: BsSource, b: BsBook, baseUrl: String, redirect: String, body: String, listRule: String, next: Boolean): Pair<List<BsChapter>, List<String>> {
        val rule = BsRule(b, src).setContent(body).setBaseUrl(baseUrl)
        rule.setRedirectUrl(redirect)
        val items = rule.getElements(listRule)
        val nexts = ArrayList<String>()
        if (next) src.rule("ruleToc", "nextTocUrl")?.let { r -> rule.getStringList(r, true)?.forEach { if (it != redirect) nexts.add(it) } }
        val out = ArrayList<BsChapter>()
        if (items.isNotEmpty()) {
            val rName = rule.splitSourceRule(src.rule("ruleToc", "chapterName"))
            val rUrl = rule.splitSourceRule(src.rule("ruleToc", "chapterUrl"))
            val rVol = rule.splitSourceRule(src.rule("ruleToc", "isVolume"))
            val rVip = rule.splitSourceRule(src.rule("ruleToc", "isVip"))
            items.forEachIndexed { i, item ->
                rule.setContent(item)
                val c = BsChapter()
                c.baseUrl = redirect
                rule.setChapter(c)
                c.title = rule.getString(rName)
                c.url = rule.getString(rUrl)
                c.isVolume = truthy(rule.getString(rVol))
                if (c.url.isEmpty()) c.url = if (c.isVolume) c.title + i else baseUrl
                if (c.title.isNotEmpty()) { c.isVip = truthy(rule.getString(rVip)); out.add(c) }
            }
        }
        return out to nexts
    }

    private fun truthy(s: String) = s.isNotBlank() && !s.equals("false", true) && s != "0" && !s.equals("null", true)

    /** 一章正文：同一章分了几页的接着拿，碰到下一章的地址就停。 */
    fun content(src: BsSource, b: BsBook, c: BsChapter, nextChapterUrl: String?): String {
        if (c.isVolume && c.url.startsWith(c.title)) return ""
        val u = BsUrl(c.getAbsoluteURL(), baseUrl = b.tocUrl, source = src, book = b, chapter = c)
        val res = u.fetch()
        val body = res.body() ?: throw IllegalStateException("正文页没打开")
        val parts = ArrayList<String>()
        val seen = arrayListOf(res.url())
        var page = onePage(src, b, c, res.url(), res.url(), body, nextChapterUrl, true)
        parts.add(page.first)
        if (page.second.size == 1) {
            var next = page.second[0]
            while (next.isNotEmpty() && next !in seen && seen.size < 50) {
                if (!nextChapterUrl.isNullOrEmpty() && BsHttp.absolute(res.url(), next) == BsHttp.absolute(res.url(), nextChapterUrl)) break
                seen.add(next)
                val r2 = BsUrl(next, source = src, book = b, chapter = c).fetch()
                page = onePage(src, b, c, next, r2.url(), r2.body() ?: break, nextChapterUrl, true)
                parts.add(page.first)
                next = page.second.firstOrNull().orEmpty()
            }
        } else if (page.second.size > 1) {
            for (pu in page.second.take(50)) {
                val r2 = runCatching { BsUrl(pu, source = src, book = b, chapter = c).fetch() }.getOrNull() ?: continue
                parts.add(onePage(src, b, c, pu, r2.url(), r2.body() ?: continue, nextChapterUrl, false).first)
            }
        }
        var text = parts.joinToString("\n")
        src.rule("ruleContent", "replaceRegex")?.let { rr ->
            text = text.split(Regex("\n")).joinToString("\n") { it.trim() }
            text = BsRule(b, src).setContent(text).getString(rr, text)
            text = text.split(Regex("\n")).joinToString("\n") { "　　$it" }
        }
        if (!c.isVolume && text.isBlank()) throw IllegalStateException("正文是空的")
        return text
    }

    private fun onePage(src: BsSource, b: BsBook, c: BsChapter, baseUrl: String, redirect: String, body: String, nextChapterUrl: String?, next: Boolean): Pair<String, List<String>> {
        val rule = BsRule(b, src).setContent(body, baseUrl)
        rule.setRedirectUrl(redirect)
        rule.setNextChapterUrl(nextChapterUrl)
        rule.setChapter(c)
        val text = BsText.unescape(BsText.format(rule.getStringNoUnescape(src.rule("ruleContent", "content"))))
        val nexts = ArrayList<String>()
        if (next) src.rule("ruleContent", "nextContentUrl")?.let { r -> rule.getStringList(r, true)?.let { nexts.addAll(it) } }
        return text to nexts
    }
}
