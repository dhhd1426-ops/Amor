package com.fuguang.lueying

import org.json.JSONObject
import org.jsoup.nodes.Node
import org.mozilla.javascript.NativeObject
import java.net.URL
import java.util.Locale
import java.util.regex.Pattern

/**
 * 按规则从网页 / JSON 里取东西（照 Legado AnalyzeRule 搬）：
 * 默认 JSoup，`@XPath:` 或 `/` 开头 XPath，`@Json:` 或 `$.` 开头 JSONPath，`:` 开头正则，
 * `@js:` / `<js></js>` 跑 JS，`{{}}` 内嵌，`@put:{}` / `@get:{}` 存取变量，`##正则##替换` 收尾。
 * 和原版不同：没有调试日志；变量只记在书、章节、书源上。
 */
class BsRule(
    private var ruleData: BsVars? = null,
    source: BsSource? = null,
) : BsJava(source) {

    private val book get() = ruleData as? BsBook
    private var chapter: BsChapter? = null
    private var nextChapterUrl: String? = null
    private var content: Any? = null
    private var baseUrl: String? = null
    private var redirectUrl: URL? = null
    private var isJSON = false
    private var isRegex = false

    private var byXPath: AnalyzeByXPath? = null
    private var byJSoup: AnalyzeByJSoup? = null
    private var byJson: AnalyzeByJSonPath? = null

    private val stringRuleCache = hashMapOf<String, List<SourceRule>>()
    private val regexCache = hashMapOf<String, Regex?>()

    override fun ruleBook(): BsBook? = book

    fun setContent(content: Any?): BsRule = setContent(content, null)
    fun setContent(content: Any?, baseUrl: String?): BsRule {
        if (content == null) throw IllegalArgumentException("内容为空")
        this.content = content
        isJSON = content !is Node && content.toString().trim().let { (it.startsWith("{") && it.endsWith("}")) || (it.startsWith("[") && it.endsWith("]")) }
        baseUrl?.let { this.baseUrl = it }
        byXPath = null; byJSoup = null; byJson = null
        return this
    }
    fun setBaseUrl(url: String?): BsRule { url?.let { baseUrl = it }; return this }
    fun setRedirectUrl(url: String): URL? { if (!url.startsWith("data:")) runCatching { redirectUrl = URL(url) }; return redirectUrl }
    fun setRuleData(d: BsVars?): BsRule { ruleData = d; return this }
    fun setChapter(c: BsChapter?): BsRule { chapter = c; return this }
    fun setNextChapterUrl(u: String?): BsRule { nextChapterUrl = u; return this }

    private fun xpath(o: Any) = if (o != content) AnalyzeByXPath(o) else byXPath ?: AnalyzeByXPath(content!!).also { byXPath = it }
    private fun jsoup(o: Any) = if (o != content) AnalyzeByJSoup(o) else byJSoup ?: AnalyzeByJSoup(content!!).also { byJSoup = it }
    private fun json(o: Any) = if (o != content) AnalyzeByJSonPath(o) else byJson ?: AnalyzeByJSonPath(content!!).also { byJson = it }

    // ───── 给 JS 和流程用的取值 ─────

    fun getStringList(rule: String?): List<String>? = getStringList(rule, null, false)
    fun getStringList(rule: String?, isUrl: Boolean): List<String>? = getStringList(rule, null, isUrl)
    fun getStringList(rule: String?, mContent: Any?, isUrl: Boolean): List<String>? {
        if (rule.isNullOrEmpty()) return null
        return getStringList(cached(rule), mContent, isUrl)
    }

    fun getStringList(ruleList: List<SourceRule>, mContent: Any?, isUrl: Boolean): List<String>? {
        var result: Any? = null
        val content = mContent ?: this.content
        if (content != null && ruleList.isNotEmpty()) {
            result = content
            if (result is NativeObject) {
                val r = ruleList.first()
                putRule(r.putMap)
                r.makeUpRule(result)
                result = if (r.getParamSize() > 1) r.rule else result[r.rule]
                result?.let { v ->
                    if (r.replaceRegex.isNotEmpty() && v is List<*>) result = v.map { o -> replaceRegex(o.toString(), r) }
                    else if (r.replaceRegex.isNotEmpty()) result = replaceRegex(v.toString(), r)
                }
            } else {
                for (r in ruleList) {
                    putRule(r.putMap)
                    r.makeUpRule(result)
                    result ?: continue
                    val rule = r.rule
                    if (rule.isNotEmpty()) {
                        result = when (r.mode) {
                            Mode.Js -> evalJS(rule, result)
                            Mode.Json -> json(result).getStringList(rule)
                            Mode.XPath -> xpath(result).getStringList(rule)
                            Mode.Default -> jsoup(result).getStringList(rule)
                            else -> rule
                        }
                    }
                    if (r.replaceRegex.isNotEmpty() && result is List<*>) result = result.map { replaceRegex(it.toString(), r) }
                    else if (r.replaceRegex.isNotEmpty()) result = replaceRegex(result.toString(), r)
                }
            }
        }
        if (result == null) return null
        if (result is String) result = result.split("\n")
        if (isUrl) {
            val out = ArrayList<String>()
            (result as? List<*>)?.forEach { u -> val abs = BsHttp.absolute(redirectUrl?.toString() ?: baseUrl, u.toString()); if (abs.isNotEmpty() && abs !in out) out.add(abs) }
            return out
        }
        return (result as? List<*>)?.map { it?.toString().orEmpty() }
    }

    fun getString(rule: String?): String = getString(rule, null, false)
    fun getString(rule: String?, isUrl: Boolean): String = getString(rule, null, isUrl)
    fun getString(rule: String?, mContent: Any?): String = getString(rule, mContent, false)
    fun getString(rule: String?, mContent: Any?, isUrl: Boolean): String {
        if (rule.isNullOrEmpty()) return ""
        return getString(cached(rule), mContent, isUrl, true)
    }
    fun getStringNoUnescape(rule: String?): String = if (rule.isNullOrEmpty()) "" else getString(cached(rule), null, false, false)

    fun getString(ruleList: List<SourceRule>, mContent: Any? = null, isUrl: Boolean = false, unescape: Boolean = true): String {
        var result: Any? = null
        val content = mContent ?: this.content
        if (content != null && ruleList.isNotEmpty()) {
            result = content
            if (result is NativeObject) {
                val r = ruleList.first()
                putRule(r.putMap)
                r.makeUpRule(result)
                result = (if (r.getParamSize() > 1) r.rule else result[r.rule]?.toString())?.let { replaceRegex(it, r) }
            } else {
                for (r in ruleList) {
                    putRule(r.putMap)
                    r.makeUpRule(result)
                    result ?: continue
                    val rule = r.rule
                    if (rule.isNotBlank() || r.replaceRegex.isEmpty()) {
                        result = when (r.mode) {
                            Mode.Js -> evalJS(rule, result)
                            Mode.Json -> json(result).getString(rule)
                            Mode.XPath -> xpath(result).getString(rule)
                            Mode.Default -> if (isUrl) jsoup(result).getString0(rule) else jsoup(result).getString(rule)
                            else -> rule
                        }
                    }
                    if (result != null && r.replaceRegex.isNotEmpty()) result = replaceRegex(result.toString(), r)
                }
            }
        }
        val str = (result ?: "").toString().let { if (unescape) BsText.unescape(it) else it }
        if (isUrl) return if (str.isBlank()) baseUrl.orEmpty() else BsHttp.absolute(redirectUrl?.toString() ?: baseUrl, str)
        return str
    }

    fun getElement(ruleStr: String): Any? {
        if (ruleStr.isEmpty()) return null
        var result: Any? = null
        val content = this.content
        val ruleList = splitSourceRule(ruleStr, true)
        if (content != null && ruleList.isNotEmpty()) {
            result = content
            for (r in ruleList) {
                putRule(r.putMap)
                r.makeUpRule(result)
                result ?: continue
                result = when (r.mode) {
                    Mode.Regex -> AnalyzeByRegex.getElement(result.toString(), r.rule.split("&&").filter { it.isNotBlank() }.toTypedArray())
                    Mode.Js -> evalJS(r.rule, result)
                    Mode.Json -> json(result).getObject(r.rule)
                    Mode.XPath -> xpath(result).getElements(r.rule)
                    else -> jsoup(result).getElements(r.rule)
                }
                if (r.replaceRegex.isNotEmpty()) result = replaceRegex(result.toString(), r)
            }
        }
        return result
    }

    fun getElements(ruleStr: String): List<Any> {
        var result: Any? = null
        val content = this.content
        val ruleList = splitSourceRule(ruleStr, true)
        if (content != null && ruleList.isNotEmpty()) {
            result = content
            for (r in ruleList) {
                putRule(r.putMap)
                result ?: continue
                result = when (r.mode) {
                    Mode.Regex -> AnalyzeByRegex.getElements(result.toString(), r.rule.split("&&").filter { it.isNotBlank() }.toTypedArray())
                    Mode.Js -> evalJS(r.rule, result)
                    Mode.Json -> json(result).getList(r.rule)
                    Mode.XPath -> xpath(result).getElements(r.rule)
                    else -> jsoup(result).getElements(r.rule)
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        return when (val r = result) {
            null -> emptyList()
            is List<*> -> r.filterNotNull()
            is Array<*> -> r.filterNotNull()
            else -> listOf(r)
        }
    }

    private fun putRule(map: Map<String, String>) { for ((k, v) in map) put(k, getString(v)) }

    private fun splitPutRule(ruleStr: String, putMap: HashMap<String, String>): String {
        var v = ruleStr
        val m = putPattern.matcher(v)
        while (m.find()) {
            v = v.replace(m.group(), "")
            runCatching { JSONObject(m.group(1)!!) }.getOrNull()?.let { putMap.putAll(jsonToMap(it)) }
        }
        return v
    }

    private fun replaceRegex(result: String, rule: SourceRule): String {
        if (rule.replaceRegex.isEmpty()) return result
        val regex = regexCache.getOrPut(rule.replaceRegex) { runCatching { rule.replaceRegex.toRegex() }.getOrNull() }
        if (rule.replaceFirst) {
            if (regex != null) runCatching {
                val m = regex.toPattern().matcher(result)
                return if (m.find()) m.group(0)!!.replaceFirst(regex, rule.replacement) else ""
            }
            return rule.replacement
        }
        if (regex != null) runCatching { return result.replace(regex, rule.replacement) }
        return result.replace(rule.replaceRegex, rule.replacement)
    }

    private fun cached(rule: String) = stringRuleCache.getOrPut(rule) { splitSourceRule(rule) }

    fun splitSourceRule(ruleStr: String?, allInOne: Boolean = false): List<SourceRule> {
        if (ruleStr.isNullOrEmpty()) return emptyList()
        val out = ArrayList<SourceRule>()
        var mode = Mode.Default
        var start = 0
        if (allInOne && ruleStr.startsWith(":")) { mode = Mode.Regex; isRegex = true; start = 1 }
        else if (isRegex) mode = Mode.Regex
        val jm = JS_PATTERN.matcher(ruleStr)
        while (jm.find()) {
            if (jm.start() > start) ruleStr.substring(start, jm.start()).trim().let { if (it.isNotEmpty()) out.add(SourceRule(it, mode)) }
            out.add(SourceRule(jm.group(2) ?: jm.group(1), Mode.Js))
            start = jm.end()
        }
        if (ruleStr.length > start) ruleStr.substring(start).trim().let { if (it.isNotEmpty()) out.add(SourceRule(it, mode)) }
        return out
    }

    inner class SourceRule internal constructor(ruleStr: String, internal var mode: Mode = Mode.Default) {
        internal var rule: String
        internal var replaceRegex = ""
        internal var replacement = ""
        internal var replaceFirst = false
        internal val putMap = HashMap<String, String>()
        private val ruleParam = ArrayList<String>()
        private val ruleType = ArrayList<Int>()

        init {
            rule = when {
                mode == Mode.Js || mode == Mode.Regex -> ruleStr
                ruleStr.startsWith("@CSS:", true) -> { mode = Mode.Default; ruleStr }
                ruleStr.startsWith("@@") -> { mode = Mode.Default; ruleStr.substring(2) }
                ruleStr.startsWith("@XPath:", true) -> { mode = Mode.XPath; ruleStr.substring(7) }
                ruleStr.startsWith("@Json:", true) -> { mode = Mode.Json; ruleStr.substring(6) }
                isJSON || ruleStr.startsWith("$.") || ruleStr.startsWith("$[") -> { mode = Mode.Json; ruleStr }
                ruleStr.startsWith("/") -> { mode = Mode.XPath; ruleStr }
                else -> ruleStr
            }
            rule = splitPutRule(rule, putMap)
            var start = 0
            val em = evalPattern.matcher(rule)
            if (em.find()) {
                var tmp = rule.substring(start, em.start())
                if (mode != Mode.Js && mode != Mode.Regex && (em.start() == 0 || !tmp.contains("##"))) mode = Mode.Regex
                do {
                    if (em.start() > start) splitRegex(rule.substring(start, em.start()))
                    tmp = em.group()
                    when {
                        tmp.startsWith("@get:", true) -> { ruleType.add(GET); ruleParam.add(tmp.substring(6, tmp.lastIndex)) }
                        tmp.startsWith("{{") -> { ruleType.add(JS); ruleParam.add(tmp.substring(2, tmp.length - 2)) }
                        else -> splitRegex(tmp)
                    }
                    start = em.end()
                } while (em.find())
            }
            if (rule.length > start) splitRegex(rule.substring(start))
        }

        private fun splitRegex(ruleStr: String) {
            var start = 0
            val parts = ruleStr.split("##")
            val rm = regexPattern.matcher(parts[0])
            if (rm.find()) {
                if (mode != Mode.Js && mode != Mode.Regex) mode = Mode.Regex
                do {
                    if (rm.start() > start) { ruleType.add(DEFAULT); ruleParam.add(ruleStr.substring(start, rm.start())) }
                    val t = rm.group()
                    ruleType.add(t.substring(1).toInt()); ruleParam.add(t)
                    start = rm.end()
                } while (rm.find())
            }
            if (ruleStr.length > start) { ruleType.add(DEFAULT); ruleParam.add(ruleStr.substring(start)) }
        }

        fun makeUpRule(result: Any?) {
            val info = StringBuilder()
            if (ruleParam.isNotEmpty()) {
                var i = ruleParam.size
                while (i-- > 0) {
                    val t = ruleType[i]
                    when {
                        t > DEFAULT -> (result as? List<*>)?.let { l -> if (l.size > t) l[t]?.let { info.insert(0, it.toString()) } } ?: info.insert(0, ruleParam[i])
                        t == JS -> {
                            if (isRule(ruleParam[i])) info.insert(0, getString(listOf(SourceRule(ruleParam[i]))))
                            else when (val v = evalJS(ruleParam[i], result)) {
                                null -> Unit
                                is String -> info.insert(0, v)
                                is Double -> info.insert(0, if (v % 1.0 == 0.0) String.format(Locale.ROOT, "%.0f", v) else v.toString())
                                else -> info.insert(0, v.toString())
                            }
                        }
                        t == GET -> info.insert(0, get(ruleParam[i]))
                        else -> info.insert(0, ruleParam[i])
                    }
                }
                rule = info.toString()
            }
            val s = rule.split("##")
            rule = s[0].trim()
            if (s.size > 1) replaceRegex = s[1]
            if (s.size > 2) replacement = s[2]
            if (s.size > 3) replaceFirst = true
        }

        private fun isRule(s: String) = s.startsWith('@') || s.startsWith("$.") || s.startsWith("$[") || s.startsWith("//")
        fun getParamSize() = ruleParam.size
    }

    enum class Mode { XPath, Json, Default, Js, Regex }

    override fun put(key: String, value: String): String {
        chapter?.putVariable(key, value) ?: book?.putVariable(key, value) ?: ruleData?.putVariable(key, value) ?: src?.put(key, value)
        return value
    }

    override fun get(key: String): String {
        when (key) {
            "bookName" -> book?.let { return it.name }
            "title" -> chapter?.let { return it.title }
        }
        return chapter?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: book?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: ruleData?.getVariable(key)?.takeIf { it.isNotEmpty() }
            ?: src?.get(key)?.takeIf { it.isNotEmpty() }
            ?: ""
    }

    fun evalJS(js: String, result: Any? = null): Any? = BsJs.eval(js, mapOf(
        "java" to this, "cookie" to BsCookie, "cache" to BsCache, "source" to src, "book" to book, "result" to result,
        "baseUrl" to baseUrl, "chapter" to chapter, "title" to chapter?.title, "src" to content, "nextChapterUrl" to nextChapterUrl,
    ), src)

    companion object {
        val JS_PATTERN: Pattern = Pattern.compile("<js>([\\w\\W]*?)</js>|@js:([\\w\\W]*)", Pattern.CASE_INSENSITIVE)
        private val putPattern = Pattern.compile("@put:(\\{[^}]+?\\})", Pattern.CASE_INSENSITIVE)
        private val evalPattern = Pattern.compile("@get:\\{[^}]+?\\}|\\{\\{[\\w\\W]*?\\}\\}", Pattern.CASE_INSENSITIVE)
        private val regexPattern = Pattern.compile("\\$\\d{1,2}")
        private const val GET = -2
        private const val JS = -1
        private const val DEFAULT = 0
    }
}
