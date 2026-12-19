package com.fuguang.lueying

import java.io.File
import java.net.URI
import java.util.zip.ZipFile

/**
 * 下载的文件叫什么、是什么类型（思路照 Chrome）：先看网站给的文件名（Content-Disposition），再看网址，再看 MIME；
 * 都说不清时，下完读文件开头的字节认。不碰界面和安卓接口，FileNameTest 直接跑。
 */
object FileName {
    private val VIDEO = setOf("mp4", "m4v", "mov", "3gp", "mkv", "webm", "flv", "avi", "wmv", "ts", "m2ts", "mpg", "mpeg", "rmvb")
    private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "ape")
    private val APP = setOf("apk", "xapk", "apks")
    private val ZIP = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso")
    private val DOC = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub", "mobi", "azw3", "txt", "csv", "srt")
    private val PIC = setOf("jpg", "jpeg", "png", "gif", "webp", "svg", "heic", "avif", "bmp")
    private val OTHER = setOf("exe", "msi", "dmg", "deb", "ttf", "otf", "torrent")
    private val KNOWN = VIDEO + AUDIO + APP + ZIP + DOC + PIC + OTHER
    /** 网页里的链接，后缀是这些就算能下的资源（种子走磁力那条路，图片太多不列）。 */
    val LINK = KNOWN - PIC - "torrent"
    /** 网址里常见、但说明不了文件类型的后缀。 */
    private val VAGUE = setOf("php", "asp", "aspx", "jsp", "do", "action", "cgi", "html", "htm", "bin", "dat", "tmp", "download", "file")
    private val MIMES = mapOf(
        "application/vnd.android.package-archive" to "apk", "application/pdf" to "pdf", "application/zip" to "zip", "application/x-zip-compressed" to "zip",
        "application/x-rar-compressed" to "rar", "application/vnd.rar" to "rar", "application/x-7z-compressed" to "7z", "application/gzip" to "gz", "application/epub+zip" to "epub",
        "application/msword" to "doc", "application/vnd.ms-excel" to "xls", "application/vnd.ms-powerpoint" to "ppt",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "video/mp4" to "mp4", "video/webm" to "webm", "video/quicktime" to "mov", "video/x-matroska" to "mkv", "video/x-flv" to "flv", "video/mp2t" to "ts", "video/mov" to "mov", "video/mkv" to "mkv", "video/flv" to "flv", "video/m4v" to "m4v",
        "audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/mp4" to "m4a", "audio/x-m4a" to "m4a", "audio/aac" to "aac", "audio/flac" to "flac", "audio/x-flac" to "flac", "audio/wav" to "wav", "audio/x-wav" to "wav", "audio/ogg" to "ogg",
        "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp", "text/plain" to "txt", "text/csv" to "csv",
    )

    /** 类型：app 安装包 · zip 压缩包 · doc 文档 · mus 声音 · vid 视频 · pic 图片 · file 别的。 */
    fun kind(ext: String): String = when (ext.lowercase()) { in APP -> "app"; in ZIP -> "zip"; in DOC -> "doc"; in AUDIO -> "mus"; in VIDEO -> "vid"; in PIC -> "pic"; else -> "file" }

    /** 后缀：1–8 位字母数字、至少有一个字母才算（「报告 v1.2」的 2 不是后缀）。没有就是空串。 */
    fun ext(name: String): String {
        val e = name.substringAfterLast('.', "").lowercase()
        return if (e.length in 1..8 && e.all { it in 'a'..'z' || it in '0'..'9' } && (e.any { it in 'a'..'z' } || e in KNOWN)) e else ""
    }

    /** 文件名里不能有的字符换掉；太长时截前面，后缀留着（以前连后缀一起截没了）。 */
    fun safe(name: String): String {
        val n = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').ifBlank { "下载" }
        val e = ext(n)
        return if (e.isEmpty()) n.take(80) else n.substring(0, n.length - e.length - 1).take(80).ifBlank { "下载" } + "." + n.takeLast(e.length)
    }

    /** %E4%BD%A0 这种解开；加号原样留着（网址路径里它就是加号）。解不开就原样。 */
    private fun unescape(s: String): String = if ('%' !in s) s else runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    /** 网站给的文件名。filename*=UTF-8''… 优先；老服务器把 UTF-8 当 Latin-1 发过来的乱码救回来。 */
    fun fromHeader(cd: String?): String {
        if (cd.isNullOrBlank()) return ""
        Regex("filename\\*\\s*=\\s*\"?[^'\";]*'[^']*'([^\";]+)", RegexOption.IGNORE_CASE).find(cd)?.let { return unescape(it.groupValues[1].trim()) }
        val m = Regex("filename\\s*=\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^;]+))", RegexOption.IGNORE_CASE).find(cd) ?: return ""
        var v = m.groupValues[1].ifEmpty { m.groupValues[2] }.trim().replace("\\\"", "\"")
        if (v.any { it.code in 0x80..0xff } && v.all { it.code <= 0xff }) {
            val t = String(v.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
            if ('\uFFFD' !in t) v = t
        }
        return unescape(v).substringAfterLast('/').substringAfterLast('\\')
    }

    /** 网址里的文件名：先看最后一段，没有像样的后缀再看参数里带的。 */
    fun fromUrl(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        val last = unescape(path.substringAfter("://", path).substringAfter('/', "").substringAfterLast('/'))
        if (ext(last) in KNOWN) return last
        url.substringBefore('#').substringAfter('?', "").split('&').forEach { p ->
            val v = unescape(p.substringAfter('=', "")).let { if ("filename" in it.lowercase() && '=' in it) fromHeader(it) else it }.substringBefore('?').substringAfterLast('/')
            if (v.length < 200 && ext(v) in KNOWN) return v
        }
        return last
    }

    private fun byMime(mime: String?): String = MIMES[mime.orEmpty().substringBefore(';').trim().lowercase()].orEmpty()

    /** 点下载那一刻先定个名字（弹层里显示的就是它）。 */
    fun pick(cd: String?, url: String, mime: String?): String {
        val n = fromHeader(cd).ifBlank { fromUrl(url) }
        return safe(withExt(n, byMime(mime)))
    }

    /** 没有后缀、或者后缀说明不了类型时，换成 [e]。认得的、看着就是正经后缀的都不动。 */
    private fun withExt(n: String, e: String): String {
        val now = ext(n)
        return when {
            e.isEmpty() || (now.isNotEmpty() && now !in VAGUE) -> n
            n.isBlank() -> "下载.$e"
            now in VAGUE -> n.dropLast(now.length) + e
            else -> "$n.$e"
        }
    }

    /** 同一种容器的几个后缀算一家，不互相改。 */
    private fun family(e: String) = when (e) { "mp4", "m4v", "mov", "m4a", "3gp" -> "mp4"; "mkv", "webm" -> "mkv"; "mp3", "aac" -> "mp3"; "ogg", "opus" -> "ogg"; "ts", "m2ts" -> "ts"; "avi", "wav" -> e; else -> e }

    /** 下完以后定下来的名字：后缀还不清楚就看内容；音视频的后缀和内容对不上时以内容为准。 */
    fun settle(name: String, mime: String?, f: File): String {
        val real = sniff(f)
        val n = withExt(withExt(name, byMime(mime)), real.takeIf { it != "html" }.orEmpty())
        val e = ext(n)
        val av = { x: String -> x in VIDEO || x in AUDIO }
        return safe(if (av(e) && av(real) && family(e) != family(real)) n.dropLast(e.length) + real else n)
    }

    /** 要的是文件，网站给的却是一张网页（多半是没登录、链接过期）。 */
    fun isPage(name: String, f: File) = ext(name).let { it in KNOWN && it != "txt" && it != "svg" } && sniff(f) == "html"

    /** 看开头的字节认类型；认不出是空串。 */
    fun sniff(f: File): String = runCatching {
        val b = ByteArray(512)
        val len = f.inputStream().use { i -> var n = 0; while (n < b.size) { val k = i.read(b, n, b.size - n); if (k < 0) break; n += k }; n }
        val s = String(b, 0, len, Charsets.ISO_8859_1)
        fun at(i: Int, t: String) = s.startsWith(t, i)
        val head = s.removePrefix("\u00EF\u00BB\u00BF").trimStart().lowercase()
        when {
            at(0, "PK\u0003\u0004") -> inZip(f)
            at(0, "%PDF") -> "pdf"
            at(4, "ftyp") -> when { at(8, "M4A") -> "m4a"; at(8, "qt") -> "mov"; at(8, "heic") || at(8, "mif1") -> "heic"; at(8, "avif") -> "avif"; else -> "mp4" }
            at(0, "\u001A\u0045\u00DF\u00A3") -> if ("webm" in s.take(80)) "webm" else "mkv"
            at(0, "FLV") -> "flv"
            at(0, "ID3") -> "mp3"
            at(0, "fLaC") -> "flac"
            at(0, "OggS") -> "ogg"
            at(0, "RIFF") -> when { at(8, "WAVE") -> "wav"; at(8, "AVI ") -> "avi"; at(8, "WEBP") -> "webp"; else -> "" }
            at(0, "Rar!") -> "rar"
            at(0, "7z\u00BC\u00AF") -> "7z"
            at(0, "\u001F\u008B") -> "gz"
            at(0, "\u0089PNG") -> "png"
            at(0, "\u00FF\u00D8\u00FF") -> "jpg"
            at(0, "GIF8") -> "gif"
            head.startsWith("<!doctype html") || head.startsWith("<html") -> "html"
            len > 376 && b[0] == 0x47.toByte() && b[188] == 0x47.toByte() && b[376] == 0x47.toByte() -> "ts"
            len > 2 && b[0] == 0xFF.toByte() && (b[1].toInt() and 0xE6) == 0xE2 -> "mp3"
            else -> ""
        }
    }.getOrDefault("")

    /** 安装包、Word、Excel、PPT、电子书其实都是压缩包：看里面有什么。 */
    private fun inZip(f: File): String = runCatching {
        ZipFile(f).use { z ->
            fun has(n: String) = z.getEntry(n) != null
            when {
                has("AndroidManifest.xml") -> "apk"
                has("word/document.xml") -> "docx"
                has("xl/workbook.xml") -> "xlsx"
                has("ppt/presentation.xml") -> "pptx"
                has("META-INF/container.xml") && has("mimetype") -> "epub"
                else -> "zip"
            }
        }
    }.getOrDefault("zip")

    /** 网站主机名，给报错和预连接用。 */
    fun host(url: String): String = runCatching { URI(url).host.orEmpty() }.getOrDefault("")
}
