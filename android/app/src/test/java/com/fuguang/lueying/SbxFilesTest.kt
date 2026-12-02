package com.fuguang.lueying

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

/**
 * 沙箱里不碰手机的那部分（SbxFiles.kt、SbxRootfs.kt、SbxProot.kt、SbxTools.kt 的 SbxStep）：
 * 路径出不了三块地方、edit_file 的三档匹配、读文件分页、解压拒掉想写到外面的条目、删目录不跟软链接、proot 的命令行。
 */
class SbxFilesTest {
    private fun dir(): File = Files.createTempDirectory("sbx").toFile()
    private fun paths(base: File) = SbxPaths(File(base, "ws"), File(base, "chats/c1"), File(base, "tmp")).also { it.ensure() }
    private fun fails(f: () -> Unit): Throwable? = try { f(); null } catch (e: Throwable) { e }

    @Test fun pathsStayInsideZones() {
        val base = dir(); val p = paths(base)
        assertEquals("/workspace/a/c", SbxPaths.normalize("a/./b/../c", "/workspace"))
        assertEquals(File(base, "ws/x/y.txt"), p.resolve("x/y.txt").host)
        assertEquals(File(base, "chats/c1/attachments/a.zip"), p.resolve("/chat/attachments/a.zip").host)
        assertEquals("/workspace/b", p.resolve("/workspace/a/../b").model)
        assertTrue(fails { p.resolve("/etc/passwd") } is SbxPathError)
        assertTrue(fails { p.resolve("/workspace/../etc") } is SbxPathError)
        assertTrue(fails { p.resolve("/workspacex/a") } is SbxPathError)
        assertTrue(fails { SbxPaths.normalize("../../..", "/workspace") } is SbxPathError)
        // 沙箱里做出来的软链接指到外面去：文件工具不跟
        val outside = File(base, "outside").apply { mkdirs() }
        Files.createSymbolicLink(File(base, "ws/out").toPath(), outside.toPath())
        assertTrue(fails { p.resolve("/workspace/out/secret.txt") } is SbxPathError)
        assertEquals("/workspace/a/b", p.toModel(File(base, "ws/a/b")))
        assertEquals("/chat/outputs", p.cwd("/chat/outputs"))
        assertEquals("/workspace", p.cwd(""))
        assertTrue(fails { p.cwd("/root") } is SbxPathError)
        assertEquals(listOf("/workspace", "/chat", "/tmp"), p.binds().map { it.guest })
    }

    @Test fun editMatchesExactThenTrimmedThenAnchors() {
        val src = "def f():\n    x = 1\n    return x\n\ndef g():\n    x = 1\n    return x\n"
        val e1 = SbxEdit.apply(src, "def f():\n    x = 1", "def f():\n    x = 2")
        assertEquals("exact", e1.strategy)
        assertTrue(e1.updated.startsWith("def f():\n    x = 2\n    return x"))
        val amb = fails { SbxEdit.apply(src, "    x = 1", "    x = 9") }
        assertTrue(amb is SbxEdit.Failed && amb.message!!.contains("matches 2 locations (strategy: exact)"))
        assertEquals(2, SbxEdit.apply(src, "    x = 1", "    x = 9", replaceAll = true).replacements)
        val tabs = "class A {\n\tfun a() {\n\t\tval k = 1\n\t\treturn k\n\t}\n}\n"
        val e3 = SbxEdit.apply(tabs, "fun a() {\n  val k = 1\n  return k\n}", "fun a() {\n  return 2\n}")
        assertEquals("line_trimmed", e3.strategy)
        assertEquals("class A {\n\tfun a() {\n\t  return 2\n\t}\n}\n", e3.updated)
        val e4 = SbxEdit.apply(tabs, "\tfun a() {\n\t\tval kk = 5\n\t\treturn kk\n\t}", "\tfun a() = 3")
        assertEquals("block_anchor", e4.strategy)
        assertEquals("class A {\n\tfun a() = 3\n}\n", e4.updated)
        assertTrue(fails { SbxEdit.apply(src, "nothing here", "x") } is SbxEdit.Failed)
        assertTrue(fails { SbxEdit.apply(src, "", "x") } is SbxEdit.Failed)
        assertEquals("a\r\nB\r\nc\r\n", SbxEdit.apply("a\r\nb\r\nc\r\n", "b\n", "B\n").updated)
    }

    @Test fun diffCountsAndFoldsUntouchedLines() {
        val d = SbxDiff.compute("a\nb\nc\nd\ne\nf\ng\n", "a\nb\nc\nD\ne\nf\ng\nh\n")
        assertEquals(2, d.added); assertEquals(1, d.removed)
        assertTrue(d.text.lines().containsAll(listOf("-d", "+D", "+h", " c")))
        assertEquals("", SbxDiff.compute("x\n", "x\n").text)
        val big = (1..300).joinToString("\n") { "line $it" }
        val d3 = SbxDiff.compute(big, big.replace("line 10\n", "LINE 10\n").replace("line 250\n", "LINE 250\n"))
        assertEquals(2, d3.added); assertEquals(2, d3.removed)
        assertTrue(d3.text.lines().contains("⋯") && d3.text.lines().size < 20)
    }

    @Test fun globPatterns() {
        fun g(pat: String, s: String) = SbxGlob.regex(pat).matches(s)
        assertTrue(g("*.md", "a.md") && !g("*.md", "d/a.md"))
        assertTrue(g("**/*.md", "a.md") && g("**/*.md", "d/e/a.md") && !g("**/*.md", "a.txt"))
        assertTrue(g("src/**/*.{kt,java}", "src/a/B.kt") && g("src/**/*.{kt,java}", "src/C.java") && !g("src/**/*.{kt,java}", "src/a/B.py"))
        assertTrue(g("?[ab]*.txt", "xa1.txt") && !g("?[ab]*.txt", "xc1.txt"))
        assertTrue(g("a.b", "a.b") && !g("a.b", "axb"))
    }

    @Test fun fileToolsReadWriteListSearch() {
        val base = dir(); val p = paths(base); val ft = SbxFileTools(p)
        val w = ft.write("vol3/01.md", "one\ntwo\r\nthree", "/workspace")
        assertTrue(w.created); assertEquals(3, w.lines); assertEquals("/workspace/vol3/01.md", w.model)
        assertEquals("     1|one\n     2|two\n     3|three\n", ft.read("/workspace/vol3/01.md", null, null, "/workspace").text)
        val page = ft.read("vol3/01.md", 2, 1, "/workspace")
        assertEquals("     2|two\n", page.text); assertEquals(3, page.nextOffset)
        ft.write("big.txt", (1..5000).joinToString("\n") { "row $it " + "x".repeat(20) }, "/workspace")
        val r3 = ft.read("big.txt", null, null, "/workspace")
        assertTrue(r3.text!!.toByteArray().size <= SbxFileTools.READ_CAP && r3.nextOffset!! > 100)
        assertTrue(ft.read("big.txt", r3.nextOffset, null, "/workspace").text!!.startsWith(r3.nextOffset.toString().padStart(6) + "|row " + r3.nextOffset))
        // 一行三万个汉字：截在整字上，后面还有一行
        ft.write("long.txt", "汉".repeat(30000) + "\nnext", "/workspace")
        val r5 = ft.read("long.txt", null, null, "/workspace")
        assertTrue(r5.text!!.contains("[line truncated]") && !r5.text!!.contains("�")); assertEquals(2, r5.nextOffset)
        File(base, "ws/bin.dat").writeBytes(byteArrayOf(1, 2, 0, 3))
        assertEquals("01 02 00 03", ft.read("bin.dat", null, null, "/workspace").hex)
        File(base, "ws/p.png").writeBytes(byteArrayOf(1, 2))
        assertEquals("image/png", ft.read("p.png", null, null, "/workspace").mime)
        assertTrue(fails { ft.read("nope.txt", null, null, "/workspace") } is SbxFileError)
        val ed = ft.edit("vol3/01.md", "two", "TWO", false, "/workspace")
        assertEquals(1, ed.diff.added); assertEquals("one\nTWO\r\nthree", File(base, "ws/vol3/01.md").readText())
        ft.write("vol3/02.md", "dock\nTODO fix\n", "/workspace")
        ft.write(".hidden/x.md", "TODO hide\n", "/workspace")
        val l = ft.list("/workspace", 2, "/workspace")
        assertTrue(l.entries.first().dir && l.entries.any { it.path == "/workspace/vol3/02.md" } && l.entries.none { it.path.contains(".hidden/") })
        assertEquals(listOf("/workspace/vol3/01.md", "/workspace/vol3/02.md"), ft.glob("**/*.md", null, "/workspace").paths)
        assertEquals(1, ft.glob(".hidden/*.md", null, "/workspace").paths.size)
        val gr = ft.grep("TODO", null, false, 100, "/workspace")
        assertEquals(1, gr.hits.size); assertEquals("/workspace/vol3/02.md", gr.hits[0].path); assertEquals(2, gr.hits[0].line)
        assertTrue(ft.grep("todo", null, false, 100, "/workspace").hits.isEmpty() && ft.grep("todo", null, true, 100, "/workspace").hits.size == 1)
        assertTrue(ft.grep("row", "big.txt", false, 5, "/workspace").let { it.hits.size == 5 && it.truncated })
        // 写错的正则当普通文字找，不报错
        assertTrue(ft.grep("row 1(", "big.txt", false, 3, "/workspace").hits.isEmpty())
    }

    @Test fun outputBufferKeepsHeadAndTail() {
        val b = SbxBuffer(100)
        b.append(ByteArray(100) { 'a'.code.toByte() }, 100)
        assertTrue(!b.truncated && b.text().length == 100)
        b.append(ByteArray(30) { 'c'.code.toByte() }, 30)
        assertTrue(b.truncated && b.text().startsWith("a".repeat(50) + "\n...[truncated]...\n") && b.text().endsWith("a".repeat(20) + "c".repeat(30)))
        b.append(ByteArray(500) { 'd'.code.toByte() }, 500)
        assertTrue(b.text().endsWith("d".repeat(50)) && b.text().startsWith("a".repeat(50)))
    }

    /** 手写一个 tar：名字、权限、大小、类型、链接目标，再算校验和。 */
    private fun tar(vararg entries: Triple<String, Char, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, type, data) in entries) {
            val h = ByteArray(512)
            fun put(s: String, at: Int) = s.toByteArray().copyInto(h, at)
            val body = if (type == '0') data else ByteArray(0)
            put(name, 0); put(if (type == '5' || name == "bin/sh") "0000755\u0000" else "0000644\u0000", 100)
            put("0000000\u0000", 108); put("0000000\u0000", 116)
            put(String.format("%011o\u0000", body.size), 124); put("00000000000\u0000", 136)
            put("        ", 148); h[156] = type.code.toByte()
            if (type != '0') put(String(data), 157)
            put("ustar\u000000", 257)
            put(String.format("%06o\u0000 ", h.sumOf { it.toInt() and 0xff }), 148)
            out.write(h); out.write(body)
            if (body.size % 512 != 0) out.write(ByteArray(512 - body.size % 512))
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }
    private fun gz(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    @Test fun extractorUnpacksAndRefusesEscapes() {
        val base = dir()
        val elf = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0, 0xb7.toByte(), 0)
        val good = File(base, "good.tar.gz").apply {
            writeBytes(gz(tar(
                Triple("bin/", '5', ByteArray(0)), Triple("bin/sh", '0', elf),
                Triple("etc/os-release", '0', "ID=ubuntu\nVERSION_ID=\"24.04\"\nVERSION_CODENAME=noble\n".toByteArray()),
                Triple("usr/bin/python3", '0', "py\n".toByteArray()), Triple("usr/bin/python", '2', "python3".toByteArray()),
                Triple("usr/bin/hard", '1', "usr/bin/python3".toByteArray()), Triple("etc/mtab", '2', "/proc/mounts".toByteArray()),
                Triple("bin2", '2', "bin".toByteArray()),
            )))
        }
        val root = File(base, "rootfs")
        SbxExtractor.extract(good, root, "tar.gz")
        assertEquals(20, File(root, "bin/sh").length().toInt())
        assertTrue(File(root, "bin/sh").canExecute())
        assertEquals("python3", Files.readSymbolicLink(File(root, "usr/bin/python").toPath()).toString())
        assertEquals("/proc/mounts", Files.readSymbolicLink(File(root, "etc/mtab").toPath()).toString())
        assertEquals("py\n", File(root, "usr/bin/hard").readText())
        val evil = File(base, "evil.tar").apply { writeBytes(tar(Triple("ok.txt", '0', "ok".toByteArray()), Triple("../pwned", '0', "no".toByteArray()))) }
        assertTrue(fails { SbxExtractor.extract(evil, File(base, "evil"), "tar") } != null)
        assertTrue(!File(base, "pwned").exists())
        // 沙箱里的绝对软链接按 rootfs 自己的根来解
        assertEquals(File(root, "bin/sh").canonicalPath, SbxRootfsInfo.guestFile(root, "/bin2/sh").canonicalPath)
        assertTrue(SbxRootfsInfo.guestFile(root, "/etc/mtab").path.startsWith(root.canonicalPath))
        val info = SbxRootfsInfo.inspect(root, "arm64")
        assertEquals("ubuntu", info["distro"]); assertEquals("24.04", info["version"]); assertEquals("noble", info["codename"])
        assertTrue(fails { SbxRootfsInfo.inspect(root, "amd64") } != null)

        SbxPatcher.patch(root, listOf("10.0.0.1", "223.5.5.5"), "localhost", listOf(3003L, 9997L, 0L))
        SbxPatcher.patch(root, listOf("10.0.0.1", "223.5.5.5"), "localhost", listOf(3003L))
        assertEquals("nameserver 10.0.0.1\nnameserver 223.5.5.5\noptions edns0 trust-ad\n", File(root, "etc/resolv.conf").readText())
        assertEquals(2, File(root, "etc/hosts").readText().split("127.0.0.1").size)
        assertEquals(2, File(root, "etc/group").readText().split("android_gid_3003").size)
        assertEquals("LANG=C.UTF-8\n", File(root, "etc/default/locale").readText())
        SbxPatcher.writeAptSources(root, "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/", "noble")
        assertTrue(File(root, "etc/apt/sources.list.d/ubuntu.sources").readText().contains("URIs: https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/\nSuites: noble noble-updates noble-security\nComponents: main universe"))
        assertEquals("[global]\nindex-url = https://pypi.tuna.tsinghua.edu.cn/simple/\ntrusted-host = pypi.tuna.tsinghua.edu.cn\n", SbxPatcher.pipConf("https://pypi.tuna.tsinghua.edu.cn/simple/"))
    }

    @Test fun cleanerNeverFollowsSymlinks() {
        val base = dir()
        val victim = File(base, "victim").apply { mkdirs() }; File(victim, "keep.txt").writeText("k")
        val junk = File(base, "junk").apply { mkdirs() }; File(junk, "a/b").mkdirs(); File(junk, "a/b/f").writeText("x")
        Files.createSymbolicLink(File(junk, "a/link").toPath(), victim.toPath())
        File(junk, "a/b").setWritable(false); File(junk, "a/b").setExecutable(false)
        SbxClean.delete(junk)
        assertTrue(!junk.exists())
        assertEquals("k", File(victim, "keep.txt").readText())
    }

    @Test fun prootCommandLine() {
        val base = dir(); val p = paths(base)
        val root = File(base, "rootfs").apply { mkdirs() }
        val nat = File(base, "nat").apply { mkdirs() }; File(nat, "libtalloc.so").writeText("t")
        val la = SbxProot.build(nat, root, File(base, "ptmp"), p.binds(), "/workspace", "echo hi", linkedMapOf("CI" to "true"))
        val av = la.argv
        assertEquals(File(nat, "libproot_exec.so").absolutePath, av[0])
        assertEquals(listOf("--root-id", "--link2symlink", "--kill-on-exit", "-r", root.absolutePath, "-w", "/workspace"), av.subList(1, 8))
        assertTrue(av.windowed(2).any { it == listOf("-b", File(base, "ws").absolutePath + ":/workspace") } && av.windowed(2).any { it == listOf("-b", "/proc") })
        assertEquals("-i", av[av.indexOf("/usr/bin/env") + 1])
        assertTrue(av.contains("CI=true") && av.contains("HOME=/root") && av.contains("LANG=C.UTF-8") && av.none { it.startsWith("TERM=") })
        assertEquals(listOf("/bin/sh", "-lc", "cd -- \"\$1\" && eval \"\$2\"", "amor", "/workspace", "echo hi"), av.takeLast(6))
        assertEquals(File(base, "ptmp").absolutePath + ":" + nat.absolutePath, la.processEnv["LD_LIBRARY_PATH"])
        assertTrue(fails { SbxProot.build(nat, root, File(base, "ptmp"), emptyList(), "/a/../b", "x", emptyMap()) } != null)
        SbxProot.stageTalloc(nat, File(base, "ptmp"))
        assertEquals("t", File(base, "ptmp/libtalloc.so.2").readText())
        assertEquals(listOf("/system/bin/sh", "-c", "exec \"\$@\"", "amor-sandbox", "a", "b"), SbxProot.execArgv(listOf("a", "b")))
    }

    @Test fun stepRoundTrip() {
        val s = SbxStep("shell", "exit 0 · 0.8s", cmd = "ls -la", out = "a\nb", files = listOf("x.py", "d/"), more = 3, diff = "+a\n-b")
        val d = SbxStep.decode(s.encode())!!
        assertEquals("shell", d.tool); assertEquals("exit 0 · 0.8s", d.meta); assertEquals("ls -la", d.cmd); assertEquals("a\nb", d.out)
        assertEquals(listOf("x.py", "d/"), d.files); assertEquals(3, d.more); assertEquals("+a\n-b", d.diff)
        assertTrue(!d.wait && !d.bad)
        assertTrue(SbxStep.decode("plain text") == null && SbxStep.decode("sbx:{not json") == null)
    }
}
