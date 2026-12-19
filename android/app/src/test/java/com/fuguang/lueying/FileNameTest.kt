package com.fuguang.lueying

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 浏览器下载的东西以前都成了 mp4：点的是什么，存下来就得是什么。 */
class FileNameTest {
    private fun bytes(b: ByteArray): File = File.createTempFile("name", ".bin").apply { deleteOnExit(); writeBytes(b) }
    private fun latin(s: String, pad: Int = 600) = bytes(s.toByteArray(Charsets.ISO_8859_1) + ByteArray(pad))
    private fun zip(vararg names: String): File = File.createTempFile("name", ".bin").apply {
        deleteOnExit()
        ZipOutputStream(outputStream()).use { z -> names.forEach { z.putNextEntry(ZipEntry(it)); z.write(1); z.closeEntry() } }
    }

    @Test fun clickedFileKeepsItsOwnType() {
        assertEquals("阅读器_3.2.1.apk", FileName.pick("attachment; filename*=UTF-8''%E9%98%85%E8%AF%BB%E5%99%A8_3.2.1.apk", "https://a.com/d?id=1", "application/octet-stream"))
        assertEquals("a b.zip", FileName.pick("attachment; filename=\"a b.zip\"", "https://a.com/get.php", null))
        assertEquals("手册.pdf", FileName.pick("attachment; filename=\"" + String("手册.pdf".toByteArray(), Charsets.ISO_8859_1) + "\"", "https://a.com/x", null))
        assertEquals("c++.pdf", FileName.pick(null, "https://a.com/f/c++.pdf?x=1#p", null))
        assertEquals("real.apk", FileName.pick(null, "https://cdn.com/9f8e7d?response-content-disposition=attachment%3B%20filename%3D%22real.apk%22", null))
        assertEquals("get.apk", FileName.pick(null, "https://a.com/get.php?id=3", "application/vnd.android.package-archive"))
        assertEquals("下载.pdf", FileName.pick(null, "https://a.com/", "application/pdf"))
        assertEquals("a.com 不能当文件名", "下载", FileName.pick(null, "https://a.com", null))
    }

    @Test fun starBeatsPlainName() =
        assertEquals("对.pdf", FileName.fromHeader("attachment; filename=\"wrong.pdf\"; filename*=UTF-8''%E5%AF%B9.pdf"))

    @Test fun contentDecidesWhenNameIsVague() {
        assertEquals("9f8e.apk", FileName.settle("9f8e", "application/octet-stream", zip("AndroidManifest.xml", "classes.dex")))
        assertEquals("x.docx", FileName.settle("x", null, zip("word/document.xml")))
        assertEquals("x.zip", FileName.settle("x.bin", null, zip("a.txt")))
        assertEquals("x.webm", FileName.settle("x.mp4", "video/mp4", latin("\u001A\u0045\u00DF\u00A3....webm")))
        assertEquals("x.mp3", FileName.settle("x.mp4", null, latin("ID3")))
        assertEquals("第1.5集.mp4", FileName.settle("第1.5集", null, latin("\u0000\u0000\u0000\u0018ftypisom")))
    }

    @Test fun goodNamesAreLeftAlone() {
        assertEquals("x.mov", FileName.settle("x.mov", null, latin("\u0000\u0000\u0000\u0018ftypisom")))
        assertEquals("皮肤.mrpack", FileName.settle("皮肤.mrpack", "application/octet-stream", zip("a.json")))
        assertEquals("x.mkv", FileName.settle("x.mkv", null, latin("\u001A\u0045\u00DF\u00A3....matroska")))
    }

    @Test fun longNameKeepsExtension() {
        val n = FileName.safe("长".repeat(200) + ".apk")
        assertTrue(n.endsWith(".apk")); assertEquals(84, n.length)
        assertFalse('/' in FileName.safe("a/b:c.zip"))
    }

    @Test fun webPageInsteadOfFile() {
        assertTrue(FileName.isPage("a.apk", latin("\n<!DOCTYPE html><html>")))
        assertFalse(FileName.isPage("a.apk", zip("AndroidManifest.xml")))
        assertFalse(FileName.isPage("说明", latin("<html>")))
    }

    @Test fun kinds() = assertEquals(listOf("app", "zip", "doc", "mus", "vid", "file"), listOf("APK", "7z", "pdf", "mp3", "webm", "xyz").map { FileName.kind(it) })
}
