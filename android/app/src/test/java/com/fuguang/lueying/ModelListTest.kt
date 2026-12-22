package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test

/** 列型号的几种回法（ModelList.kt）：都要认得出来，空列表和网页要分得开。 */
class ModelListTest {
    private fun ids(s: String) = ModelList.parse(s)?.map { it.id }

    @Test fun knownShapes() {
        assertEquals(listOf("a", "b"), ids("""{"object":"list","data":[{"id":"a"},{"id":"b"},{"id":"a"}]}"""))
        assertEquals(listOf("a"), ids("""{"models":[{"slug":"a","name":"A 号"}]}"""))
        assertEquals(listOf("gemini-x"), ids("""{"models":[{"name":"models/gemini-x"}]}"""))
        assertEquals(listOf("a", "b"), ids("""["a",{"id":"b"}]"""))
        assertEquals(listOf("a"), ids("""{"data":["a"," "]}"""))
    }

    @Test fun windowIsKept() = assertEquals(200000, ModelList.parse("""{"data":[{"id":"a","context_length":200000}]}""")!![0].window)

    @Test fun emptyIsNotAWebPage() {
        assertEquals(emptyList<String>(), ids("""{"object":"list","data":[]}"""))
        assertEquals(emptyList<String>(), ids("""{"object":"list","data":null}"""))
        assertNull(ids("<!doctype html><html></html>"))
        assertNull(ids("""{"hello":1}"""))
    }

    @Test fun errorInsideOkIsSaid() {
        listOf("""{"success":false,"message":"额度用完"}""", """{"error":{"message":"额度用完"}}""", """{"success":false,"message":"额度用完","data":null}""")
            .forEach { s -> assertEquals("对方说：额度用完", runCatching { ModelList.parse(s) }.exceptionOrNull()?.message) }
    }
}
