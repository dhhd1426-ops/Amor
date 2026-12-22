package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/**
 * 三层记忆（Mem3.kt）：她的记忆只带目录、答应过的带正文；人和规矩那几类不进她这一本；
 * 你的偏好、关于你的基本情况各认 MemK 的哪几类。改这几条规矩，先改这里。
 */
class Mem3Test {
    private var seq = 0
    private fun mem(kind: String, title: String, body: String = "", at: Long = 1_000L * (++seq), under: String = "", pin: Boolean = false, by: String = "her") =
        Mem("id-$kind-$seq", title, "", at, "", "", kind, by, diary = body, pin = pin, under = under)

    private fun catalog(items: List<Mem>) = Mem3.catalog(items, "阿远", { "某日" }, { it.diary.ifBlank { it.text } }, { it })

    /** 她这一本只有四小类；关于你、你喜欢的、我学会的、关于我、自己起的标签都不算她这一层（MemK 在记）。 */
    @Test fun ownLayerLeavesOutPeopleAndRules() {
        val items = listOf(mem("talk", "聊了壁纸"), mem("promise", "八点报天气"), mem("know", "他怕吵"), mem("me", "我二十六岁"), mem("about", "住在杭州"), mem("pref", "说话直接"), mem("self", "我爱笑"), mem("lesson", "先看再改"), mem("t:我禁止的", "不许说教"))
        assertEquals(listOf("聊了壁纸", "八点报天气", "他怕吵", "我二十六岁"), Mem3.own(items).map { it.text })
    }

    /** 小类：答应的、了解的、自我认知各一类；聊过的、周月年那几份、认不出的类别都算聊过的事。 */
    @Test fun everyEntryFallsIntoOneOfFourSubs() {
        assertEquals(Mem3.PROMISE, Mem3.sub(mem("promise", "x")))
        assertEquals(Mem3.KNOW, Mem3.sub(mem("know", "x")))
        assertEquals(Mem3.ME, Mem3.sub(mem("me", "x")))
        listOf("talk", "week", "month", "year", "whatever").forEach { assertEquals(it, Mem3.TALK, Mem3.sub(mem(it, "x"))) }
    }

    /** MemK 四类归两层：身份是基本情况，语气、指令、工作流是偏好；在哪层添就写成哪一类。 */
    @Test fun memKTypesMapToTwoLayers() {
        assertEquals(Mem3.ABOUT, Mem3.layer("identity"))
        listOf("voice", "instruction", "workflow").forEach { assertEquals(it, Mem3.PREF, Mem3.layer(it)) }
        assertEquals("identity", Mem3.typeFor(Mem3.ABOUT))
        assertEquals("instruction", Mem3.typeFor(Mem3.PREF))
        assertEquals(Mem3.ABOUT, Mem3.layer(Mem3.typeFor(Mem3.ABOUT)))
        assertEquals(Mem3.PREF, Mem3.layer(Mem3.typeFor(Mem3.PREF)))
    }

    /** 目录：聊过的、了解的只有标题，正文不带；答应过的连正文一起带。 */
    @Test fun catalogCarriesTitlesOnlyExceptPromises() {
        val talk = mem("talk", "聊到把记忆分成三层", "这是聊天的正文，不该出现在目录里")
        val know = mem("know", "他讲事情从大处讲到小处", "这是了解的正文，不该出现在目录里")
        val promise = mem("promise", "每天早上八点报天气", "他说早上想先知道天气，我答应每天八点说")
        val c = catalog(listOf(talk, know, promise))
        assertTrue(c, c.contains("[${talk.code}] 某日 · 聊到把记忆分成三层"))
        assertTrue(c, c.contains("[${know.code}] 某日 · 他讲事情从大处讲到小处"))
        assertFalse(c, c.contains("这是聊天的正文"))
        assertFalse(c, c.contains("这是了解的正文"))
        assertTrue(c, c.contains("[${promise.code}] 某日 · 每天早上八点报天气\n  他说早上想先知道天气，我答应每天八点说"))
        assertTrue(c, c.contains("【答应过阿远的】（正文都在，照着做）"))
        // 答应过的排最前，她先看到要照着做的
        assertTrue(c, c.indexOf("【答应过阿远的】") < c.indexOf("【对阿远的了解】") && c.indexOf("【对阿远的了解】") < c.indexOf("【最近聊过的】"))
    }

    /** 自我认知：排在最前，正文每次都带着，她随时知道自己是谁；只写了标题的不重复；页面上在第四格。 */
    @Test fun identityIsCarriedWhole() {
        val me = mem("me", "我二十六岁，开花店", "最烦别人催我；心里常想：又来了")
        val bare = mem("me", "讨厌香菜")
        val c = catalog(listOf(mem("promise", "八点报天气", "每天八点说"), me, bare))
        assertTrue(c, c.contains("[${me.code}] 某日 · 我二十六岁，开花店\n  最烦别人催我；心里常想：又来了"))
        assertEquals(1, Regex("讨厌香菜").findAll(c).count())
        assertTrue(c, c.indexOf("【你自己】") in 0 until c.indexOf("【答应过阿远的】"))
        assertEquals("自我认知", Mem3.subZh(Mem3.SUBS.last()))
        assertEquals(listOf(bare.id, me.id), Mem3.list(listOf(me, bare), Mem3.ME).map { it.id })
    }

    /** 吐槽越攒越多：他写的自我认知再早也带正文，她自己写的只带最近 24 条的正文，再早的留标题。 */
    @Test fun oldGrumblesKeepOnlyTitles() {
        val set = mem("me", "我二十六岁", "他定的年龄", by = "you")
        val c = catalog(listOf(set) + (1..30).map { mem("me", "吐槽$it", "心里话第${it}句") })
        assertTrue(c, c.contains("他定的年龄"))
        assertTrue(c, c.contains("心里话第30句") && c.contains("心里话第7句"))
        assertFalse(c, c.contains("心里话第6句"))
        assertTrue(c, c.contains("吐槽6"))
    }

    /** 事实不许编、感受要有由头；整理时不能把感受改成干巴巴的事实。 */
    @Test fun feelingsAreWrittenButFactsAreNot() {
        val s = Mem3.scope("他")
        assertTrue(s, s.contains("不许编") && s.contains("真发生的事") && s.contains("最多写一条"))
        assertTrue(Mem3.tidy("他").contains("原话都留着"))
    }

    /** 人和规矩那几类不进目录：它们由 MemK 整句带着，这里再带一遍就重了。 */
    @Test fun catalogHasNoPeopleAndRules() {
        val c = catalog(listOf(mem("about", "住在杭州", "住在杭州西湖边"), mem("pref", "说话直接", pin = true), mem("talk", "聊了壁纸")))
        assertFalse(c, c.contains("杭州"))
        assertFalse(c, c.contains("说话直接"))
        assertFalse(c, c.contains("常驻"))
        assertTrue(c, c.contains("聊了壁纸"))
    }

    /** 她那本还空着（或者只有人和规矩）：没有目录，提示词里不加这一段，也不给翻的工具。 */
    @Test fun emptyNotebookGivesNoCatalog() {
        assertEquals("", catalog(emptyList()))
        assertEquals("", catalog(listOf(mem("about", "住在杭州"), mem("lesson", "先看再改"))))
        assertTrue(Mem3.top(listOf(mem("pref", "说话直接"))).isEmpty())
    }

    /** 收进「这一周」的不再单列，只看得见那一周（旧版收进去的答应、了解也不翻出来）；那一周被删了，里面的回到最上层。 */
    @Test fun filedUnderAWeekShowsOnlyTheWeek() {
        val week = mem("week", "这一周主要在改记忆页")
        val talk = mem("talk", "周二聊了壁纸", under = week.id)
        val promise = mem("promise", "改页面前先给原型", "页面改动先做网页原型", under = week.id)
        val fresh = mem("promise", "周五前把原型发他", "他周五要看")
        val items = listOf(week, talk, promise, fresh)
        assertEquals(setOf(week.id, fresh.id), Mem3.top(items).map { it.id }.toSet())
        val c = catalog(items)
        assertFalse(c, c.contains("周二聊了壁纸"))
        assertFalse(c, c.contains("改页面前先给原型"))
        assertTrue(c, c.contains("这一周主要在改记忆页（下面 2 份）"))
        assertTrue(c, c.contains("周五前把原型发他\n  他周五要看"))
        assertEquals(setOf(talk.id, promise.id, fresh.id), Mem3.top(listOf(talk, promise, fresh)).map { it.id }.toSet())
    }

    /** 页面上每个小类列的就是目录里的那些，新的在前。 */
    @Test fun pageListsWhatTheCatalogCarries() {
        val week = mem("week", "上一周", at = 10)
        val old = mem("talk", "旧的", at = 20, under = week.id)
        val a = mem("talk", "早一点", at = 30)
        val b = mem("talk", "晚一点", at = 40)
        val p = mem("promise", "答应的", at = 50)
        val items = listOf(week, old, a, b, p, mem("about", "不算", at = 60))
        assertEquals(listOf("晚一点", "早一点", "上一周"), Mem3.list(items, Mem3.TALK).map { it.text })
        assertEquals(listOf("答应的"), Mem3.list(items, Mem3.PROMISE).map { it.text })
        assertTrue(Mem3.list(items, Mem3.KNOW).isEmpty())
    }

    /** 只有聊过的事按周月年收拢。 */
    @Test fun onlyTalkRollsUp() {
        assertTrue(Mem3.rolls(mem("talk", "x")))
        listOf("promise", "know", "me", "week", "month", "year", "about", "pref").forEach { assertFalse(it, Mem3.rolls(mem(it, "x"))) }
    }

    /** 记忆模型回的类别：四小类原样收；人和规矩那几类不收（null）；没写、认不出的用兜底的。 */
    @Test fun recorderOnlyKeepsHerFourKinds() {
        assertEquals("talk", Mem3.kind(" Talk ", "talk"))
        assertEquals("promise", Mem3.kind("promise", "talk"))
        assertEquals("know", Mem3.kind("know", "talk"))
        assertEquals("me", Mem3.kind("me", "talk"))
        listOf("about", "pref", "self", "lesson").forEach { assertNull(it, Mem3.kind(it, "talk")) }
        assertEquals("talk", Mem3.kind("", "talk"))
        assertEquals("promise", Mem3.kind("别的", "promise"))
    }

    /** 答应过的正文太长就截到 300 字；常驻的不在条目下面重复，另列一段。 */
    @Test fun longPromiseIsCutAndPinsListedOnce() {
        val long = mem("promise", "长的", "啊".repeat(400))
        val pinned = mem("promise", "常驻的", "每句话都叫他阿远", pin = true)
        val c = catalog(listOf(long, pinned))
        assertTrue(c, c.contains("啊".repeat(300) + "…"))
        assertFalse(c, c.contains("啊".repeat(301)))
        assertEquals(1, Regex("每句话都叫他阿远").findAll(c).count())
        assertTrue(c, c.contains("【常驻：每句话都照着做】\n每句话都叫他阿远"))
    }

    /** 页面上展开的正文：有正文用正文，没有用原话；和标题一样就不重复。 */
    @Test fun shownBodyDoesNotRepeatTheTitle() {
        assertEquals("正文", Mem3.body(Mem("1", "标题", "原话", 1, "", "", diary = " 正文 ")))
        assertEquals("原话", Mem3.body(Mem("1", "标题", "原话", 1, "", "")))
        assertEquals("", Mem3.body(Mem("1", "标题", "标题", 1, "", "")))
    }

    /** 接在目录后面的那句要说清两套工具各管什么，免得她拿这边的编号去查那边。 */
    @Test fun ruleTellsTheTwoToolSetsApart() {
        val r = Mem3.rule("阿远", "read_memory")
        assertTrue(r, r.contains("read_memory") && r.contains("memory_read") && r.contains("编号不通用"))
        assertTrue(Mem3.scope("他").contains("一条都不要记"))
    }

    /** 她自己的事不许进「关于你的基本情况」；他的事、两个人都沾的照收。 */
    @Test fun herOwnFactsDoNotGoUnderTheUser() {
        for (s in listOf("我今年二十六岁", "我喜欢他叫我姐姐", "陆嘉静二十六岁，是编剧", "助手的生日是三月八日")) assertTrue(s, Mem3.aboutHer(s, "陆嘉静", "阿远"))
        for (s in listOf("用户住在杭州", "阿远是设计师", "我们在一起三年了", "陆嘉静是用户的伴侣", "陆嘉静比阿远大两岁", "用户的助理叫陆嘉静")) assertFalse(s, Mem3.aboutHer(s, "陆嘉静", "阿远"))
        assertFalse(Mem3.aboutHer("住在杭州", "", "阿远"))
    }
}
