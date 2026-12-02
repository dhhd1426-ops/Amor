package com.fuguang.lueying

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.security.KeyStore
import java.util.ArrayDeque
import java.util.Base64
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * 沙箱的系统盘（rootfs）怎么解开、怎么收拾，照 Kelivo 同目录下的
 * RootfsInfo.kt、RootfsCertificates.kt、RootfsPatcher.kt、RootfsExtractor.kt 原样搬过来。
 * Amor 只装 Ubuntu（tar.gz），所以解压只留 gzip 和裸 tar，Debian 用的 xz 没带。
 */
object SbxRootfsInfo {
    /** 沙箱里的绝对路径对应到手机上哪个文件。里面的软链接按 rootfs 自己的根来解，绝不跟到安卓的 / 上去。 */
    fun guestFile(root: File, path: String): File {
        require(path.startsWith('/') && !path.contains('\u0000')) { "invalid guest path" }
        val base = root.canonicalFile
        val pending = ArrayDeque(path.split('/'))
        var current = base
        var links = 0
        while (pending.isNotEmpty()) {
            when (val part = pending.removeFirst()) {
                "", "." -> continue
                ".." -> {
                    require(current != base) { "guest path escapes rootfs" }
                    current = current.parentFile!!
                }
                else -> {
                    val next = File(current, part)
                    if (Files.isSymbolicLink(next.toPath())) {
                        require(++links <= 40) { "too many rootfs symlinks" }
                        val target = Files.readSymbolicLink(next.toPath()).toString()
                        if (target.startsWith('/')) current = base
                        target.split('/').asReversed().forEach { pending.addFirst(it) }
                    } else {
                        current = next
                    }
                }
            }
        }
        return current
    }

    /** 解完看一眼：/bin/sh 得是对得上这台手机的 ELF；顺手读出发行版和版本。 */
    fun inspect(root: File, arch: String): Map<String, String> {
        val shell = guestFile(root, "/bin/sh")
        require(shell.isFile && shell.canExecute()) { "rootfs must contain an executable /bin/sh" }
        val header = ByteArray(20)
        shell.inputStream().use { require(it.read(header) == header.size) { "invalid rootfs shell" } }
        require(header[0] == 0x7f.toByte() && String(header, 1, 3) == "ELF" && header[5] == 1.toByte()) { "rootfs shell must be a little-endian ELF" }
        val machine = (header[18].toInt() and 255) or ((header[19].toInt() and 255) shl 8)
        val matches = when (arch) {
            "armhf" -> header[4] == 1.toByte() && machine == 40
            "arm64" -> header[4] == 2.toByte() && machine == 183
            "amd64" -> header[4] == 2.toByte() && machine == 62
            else -> false
        }
        require(matches) { "rootfs architecture does not match $arch" }
        val release = guestFile(root, "/etc/os-release")
        val fields = if (release.isFile) release.readLines().mapNotNull { line ->
            val at = line.indexOf('=')
            if (at <= 0) null else line.substring(0, at).trim() to line.substring(at + 1).trim().trim('"', '\'')
        }.toMap() else emptyMap()
        val distro = fields["ID"]?.takeIf { it.matches(Regex("[a-zA-Z0-9._-]+")) } ?: "custom"
        val version = fields["VERSION_ID"]?.takeIf { it.matches(Regex("[a-zA-Z0-9._-]+")) } ?: "local"
        val codename = fields["VERSION_CODENAME"].orEmpty()
        return mapOf("distro" to distro, "version" to version, "codename" to codename, "arch" to arch)
    }
}

/** Ubuntu Base 里没有 ca-certificates，装它之前 HTTPS 就连不上。先把手机自己信任的那批根证书写进去。 */
object SbxCertificates {
    @Synchronized
    fun ensureInstalled(rootfsDir: File) {
        val root = rootfsDir.canonicalFile.toPath()
        val bundle = File(rootfsDir, "etc/ssl/certs/ca-certificates.crt").canonicalFile
        require(bundle.toPath().startsWith(root)) { "certificate bundle escapes rootfs" }
        if (bundle.isFile && bundle.length() > 0L) return

        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val certificates = factory.trustManagers.filterIsInstance<X509TrustManager>().flatMap { it.acceptedIssuers.toList() }
        check(certificates.isNotEmpty()) { "system trust store has no CA certificates" }
        val encoder = Base64.getMimeEncoder(64, byteArrayOf(10))
        val pem = certificates.joinToString("") {
            "-----BEGIN CERTIFICATE-----\n" + encoder.encodeToString(it.encoded) + "\n-----END CERTIFICATE-----\n"
        }
        bundle.parentFile!!.mkdirs()
        val temporary = Files.createTempFile(bundle.parentFile!!.toPath(), ".amor-ca-", ".tmp")
        try {
            temporary.toFile().writeText(pem, Charsets.US_ASCII)
            check(temporary.toFile().setReadable(true, false)) { "cannot make CA bundle readable" }
            Files.move(temporary, bundle.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}

object SbxPatcher {
    private val WHITESPACE = Regex("\\s+")
    private val LOCAL_RESOLVERS = setOf("127.0.0.1", "127.0.0.53", "::1")

    /** 解完以后收拾一遍：DNS、hosts、主机名、语言、/tmp 这些目录的权限、把安卓的用户组补进 /etc/group。 */
    fun patch(rootfsDir: File, dnsServers: List<String>, hostname: String, groupIds: List<Long> = readSupplementaryGids()) {
        // 镜像里可能有指向绝对路径的软链接：宿主这边动手之前先确认每个要写的地方都还在 rootfs 里面。
        val root = rootfsDir.canonicalFile.toPath()
        for (path in listOf("etc", "etc/default", "etc/hostname", "etc/hosts", "etc/group", "etc/default/locale", "tmp", "var/tmp", "root", "etc/apt/sources.list.d")) {
            require(File(rootfsDir, path).canonicalFile.toPath().startsWith(root)) { "rootfs patch path escapes destination: $path" }
        }
        val etc = File(rootfsDir, "etc")
        etc.mkdirs()
        writeResolvConf(etc, dnsServers)
        writeHosts(etc, hostname)
        File(etc, "hostname").writeText("${hostname.ifBlank { "localhost" }}\n")
        writeLocale(etc)
        ensureDirs(rootfsDir)
        injectAndroidGids(File(etc, "group"), groupIds)
    }

    internal fun writeResolvConf(etc: File, dnsServers: List<String>) {
        val resolv = File(etc, "resolv.conf")
        val shouldWrite = when {
            Files.isSymbolicLink(resolv.toPath()) -> true
            !resolv.exists() -> true
            !resolv.isFile -> true
            else -> resolv.readText().lineSequence().filter { it.trimStart().startsWith("nameserver ") }.none { line ->
                val server = line.trim().removePrefix("nameserver").trim()
                server.isNotBlank() && server !in LOCAL_RESOLVERS
            }
        }
        if (!shouldWrite && dnsServers.isEmpty()) return
        val servers = dnsServers.map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        val text = buildString {
            servers.forEach { appendLine("nameserver $it") }
            appendLine("options edns0 trust-ad")
        }
        // 每次跑命令前都会走到这里（手机换了网络，DNS 也跟着换）：内容没变就不动文件。
        if (resolv.isFile && !Files.isSymbolicLink(resolv.toPath()) && runCatching { resolv.readText() }.getOrNull() == text) return
        if (resolv.exists() || Files.isSymbolicLink(resolv.toPath())) resolv.delete()
        resolv.writeText(text)
    }

    internal fun writeHosts(etc: File, hostname: String) {
        val hosts = File(etc, "hosts")
        val lines = if (hosts.isFile) hosts.readLines() else emptyList()
        val hasIpv4 = lines.any { line ->
            val parts = line.substringBefore('#').trim().split(WHITESPACE)
            parts.firstOrNull() == "127.0.0.1" && "localhost" in parts.drop(1)
        }
        val hasIpv6 = lines.any { line ->
            val parts = line.substringBefore('#').trim().split(WHITESPACE)
            parts.firstOrNull() == "::1" && "localhost" in parts.drop(1)
        }
        if (hasIpv4 && hasIpv6) return
        hosts.parentFile?.mkdirs()
        hosts.appendText(
            buildString {
                if (hosts.exists() && hosts.length() > 0 && !hosts.readText().endsWith('\n')) appendLine()
                if (!hasIpv4) {
                    append("127.0.0.1 localhost")
                    if (hostname.isNotBlank() && hostname != "localhost") { append(' '); append(hostname) }
                    appendLine()
                }
                if (!hasIpv6) appendLine("::1 localhost ip6-localhost ip6-loopback")
            },
        )
    }

    internal fun writeLocale(etc: File) {
        val target = File(File(etc, "default").apply { mkdirs() }, "locale")
        val lines = if (target.isFile) target.readLines().toMutableList() else mutableListOf()
        if (lines.any { it.trim().startsWith("LANG=") }) return
        lines += "LANG=C.UTF-8"
        target.writeText(lines.joinToString(separator = "\n", postfix = "\n"))
    }

    /** 安卓给 App 的那些附加用户组（联网、读存储）在 Ubuntu 的 /etc/group 里没有名字，id、ls 会一直抱怨；补上名字就安静了。 */
    internal fun injectAndroidGids(groupFile: File, groupIds: List<Long>) {
        if (!groupFile.exists()) groupFile.writeText("root:x:0:\n")
        val lines = groupFile.readLines()
        val existingIds = lines.mapNotNull { it.split(':').getOrNull(2)?.toLongOrNull() }.toSet()
        val existingNames = lines.mapNotNull { it.substringBefore(':').takeIf { name -> name.isNotBlank() } }.toSet()
        val additions = groupIds.filter { it > 0 && it !in existingIds }.distinct().map { id ->
            val base = "android_gid_$id"
            val name = if (base in existingNames) "${base}_workspace" else base
            "$name:x:$id:"
        }
        if (additions.isEmpty()) return
        groupFile.appendText(
            buildString {
                if (groupFile.length() > 0 && !groupFile.readText().endsWith('\n')) appendLine()
                additions.forEach { appendLine(it) }
            },
        )
    }

    internal fun readSupplementaryGids(): List<Long> {
        val status = File("/proc/self/status")
        if (!status.isFile) return emptyList()
        val groups = runCatching { status.readLines().firstOrNull { it.startsWith("Groups:") } }.getOrNull() ?: return emptyList()
        return groups.removePrefix("Groups:").trim().split(WHITESPACE).mapNotNull { it.toLongOrNull() }
    }

    /** APT 源（照 Kelivo guest_scripts.dart 的 applyAptMirror：deb822 格式，一段写完）。旧的 sources.list 挪开，免得两处一起生效。 */
    fun aptSources(url: String, codename: String): String =
        "Types: deb\nURIs: $url\nSuites: $codename $codename-updates $codename-security\nComponents: main universe\nSigned-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg\n"

    fun writeAptSources(rootfsDir: File, url: String, codename: String) {
        val legacy = SbxRootfsInfo.guestFile(rootfsDir, "/etc/apt/sources.list")
        if (legacy.isFile) legacy.renameTo(File(legacy.parentFile, "sources.list.amor-bak"))
        val sources = SbxRootfsInfo.guestFile(rootfsDir, "/etc/apt/sources.list.d/ubuntu.sources")
        sources.parentFile?.mkdirs()
        sources.writeText(aptSources(url, codename))
    }

    fun pipConf(url: String): String = "[global]\nindex-url = $url\ntrusted-host = ${java.net.URI(url).host}\n"

    fun writePip(rootfsDir: File, url: String) {
        val f = SbxRootfsInfo.guestFile(rootfsDir, "/etc/pip.conf")
        f.parentFile?.mkdirs()
        f.writeText(pipConf(url))
    }

    fun writeNpm(rootfsDir: File, url: String) {
        val f = SbxRootfsInfo.guestFile(rootfsDir, "/root/.npmrc")
        f.parentFile?.mkdirs()
        f.writeText("registry=$url\n")
    }

    private fun ensureDirs(rootfsDir: File) {
        val tmp = File(rootfsDir, "tmp").apply { mkdirs() }
        val varTmp = File(rootfsDir, "var/tmp").apply { mkdirs() }
        val root = File(rootfsDir, "root").apply { mkdirs() }
        chmod(tmp, 0b1_111_111_111) // 01777
        chmod(varTmp, 0b1_111_111_111)
        chmod(root, 0b111_000_000) // 0700
    }

    private fun chmod(file: File, mode: Int) {
        try {
            val os = Class.forName("android.system.Os")
            val method = os.getMethod("chmod", String::class.java, Int::class.javaPrimitiveType)
            method.invoke(null, file.absolutePath, mode)
            return
        } catch (_: Throwable) {
        }
        val ownerOnly = mode and 0b000_111_111 == 0
        file.setReadable(mode and 0b100_000_000 != 0, ownerOnly)
        file.setWritable(mode and 0b010_000_000 != 0, ownerOnly)
        file.setExecutable(mode and 0b001_000_000 != 0, ownerOnly)
    }
}

object SbxExtractor {
    private const val BLOCK = 512
    private const val BUFFER = 64 * 1024
    private const val PROGRESS_MS = 200L

    fun extract(archive: File, destDir: File, format: String, onProgress: (entries: Int, bytes: Long, currentEntry: String) -> Unit = { _, _, _ -> }) {
        require(archive.isFile && archive.length() > 0L) { "archive is missing or empty: ${archive.absolutePath}" }
        destDir.mkdirs()
        // 所有条目都锚在最开始那个目录上，哪怕中途有条目想把它换成软链接。
        val root = destDir.canonicalFile
        require(root.isDirectory) { "rootfs destination is not a directory" }
        val raw = BufferedInputStream(archive.inputStream(), BUFFER)
        val input = when (format.lowercase(Locale.US)) {
            "tar.gz", "tgz" -> GZIPInputStream(raw, BUFFER)
            "tar" -> raw
            else -> {
                raw.close()
                throw IllegalArgumentException("unsupported rootfs format: $format")
            }
        }
        input.use { stream -> unpack(stream, root, onProgress) }
    }

    internal fun sanitizeTarPath(path: String): String {
        val normalized = path.replace('\\', '/').trim()
        require(!normalized.startsWith("/")) { "absolute tar path rejected: $path" }
        require(!normalized.contains('\u0000')) { "tar path contains a NUL byte" }
        val parts = normalized.split('/')
        require(parts.none { it == ".." }) { "tar path escapes destination: $path" }
        return parts.filter { it.isNotEmpty() && it != "." }.joinToString("/")
    }

    internal fun resolveInside(root: File, path: String): File {
        val sanitized = sanitizeTarPath(path)
        require(sanitized.isNotEmpty()) { "tar path is blank" }
        val target = File(root, sanitized).canonicalFile
        require(target.path.startsWith(root.path + File.separator)) { "tar path escapes destination: $path" }
        return target
    }

    private fun unpack(input: InputStream, destDir: File, onProgress: (entries: Int, bytes: Long, currentEntry: String) -> Unit) {
        val reader = TarStream(input)
        var entries = 0
        var bytes = 0L
        var lastEmit = 0L
        fun emit(name: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastEmit < PROGRESS_MS) return
            lastEmit = now
            onProgress(entries, bytes, name)
        }
        while (true) {
            val entry = reader.nextEntry() ?: break
            val written = writeEntry(reader, destDir, entry)
            bytes += written
            entries++
            emit(entry.name)
        }
        emit("", force = true)
    }

    private fun writeEntry(reader: TarStream, root: File, entry: TarEntry): Long {
        if (entry.name.isEmpty()) {
            require(entry.kind == TarKind.DIRECTORY) { "non-directory tar entry targets extraction root" }
            reader.skipCount(entry.size)
            reader.align(entry.size)
            return 0L
        }
        val target = resolveInside(root, entry.name)
        target.parentFile?.mkdirs()
        var written = 0L
        when (entry.kind) {
            TarKind.DIRECTORY -> {
                target.mkdirs()
                applyMode(target, entry.mode)
            }
            TarKind.SYMLINK -> writeSymlink(root, target, entry.link)
            TarKind.HARDLINK -> writeHardlink(root, target, entry.link)
            TarKind.FILE -> {
                target.outputStream().use { out -> reader.drainInto(out, entry.size) }
                applyMode(target, entry.mode)
                written = entry.size
            }
            TarKind.OTHER -> reader.skipCount(entry.size)
        }
        if (entry.kind != TarKind.FILE && entry.kind != TarKind.OTHER) reader.skipCount(entry.size)
        reader.align(entry.size)
        if (entry.mtime > 0 && entry.kind != TarKind.SYMLINK) {
            try {
                target.setLastModified(entry.mtime * 1000)
            } catch (_: Exception) {
            }
        }
        return written
    }

    private fun writeSymlink(root: File, target: File, linkName: String) {
        if (linkName.isBlank()) return
        if (!File(linkName).isAbsolute) {
            val resolved = File(target.parentFile ?: root, linkName).canonicalFile
            require(resolved.path == root.path || resolved.path.startsWith(root.path + File.separator)) { "symlink escapes destination: ${target.name} -> $linkName" }
        }
        if (target.exists() || Files.isSymbolicLink(target.toPath())) target.delete()
        Files.createSymbolicLink(target.toPath(), File(linkName).toPath())
    }

    private fun writeHardlink(root: File, target: File, linkName: String) {
        if (linkName.isBlank()) return
        val source = resolveInside(root, linkName)
        require(source.exists()) { "hardlink source missing: $linkName" }
        if (target.exists()) target.delete()
        source.copyTo(target, overwrite = true)
        target.setReadable(source.canRead(), false)
        target.setWritable(source.canWrite(), true)
        target.setExecutable(source.canExecute(), false)
    }

    private fun applyMode(file: File, mode: Int) {
        try {
            val os = Class.forName("android.system.Os")
            val chmod = os.getMethod("chmod", String::class.java, Int::class.javaPrimitiveType)
            chmod.invoke(null, file.absolutePath, mode)
            return
        } catch (_: Throwable) {
        }
        try {
            file.setReadable(mode and 0b100_000_000 != 0, false)
            file.setWritable(mode and 0b010_000_000 != 0, true)
            file.setExecutable(mode and 0b001_000_000 != 0, false)
        } catch (_: Exception) {
        }
    }

    private enum class TarKind { FILE, DIRECTORY, SYMLINK, HARDLINK, OTHER }

    private class TarEntry(val name: String, val mode: Int, val size: Long, val mtime: Long, val kind: TarKind, val link: String)

    private class TarStream(private val source: InputStream) {
        private val block = ByteArray(BLOCK)
        private val payload = ByteArray(BUFFER)

        fun nextEntry(depth: Int = 0, nameOverride: String? = null, linkOverride: String? = null): TarEntry? {
            val header = readHeader() ?: return null
            if (header.name.isEmpty() && nameOverride == null && linkOverride == null && header.kind == TarKind.OTHER && header.size == 0L) {
                align(header.size)
                return nextEntry()
            }
            return when (header.typeFlag) {
                'L' -> {
                    require(depth < 8) { "tar long-name nesting too deep" }
                    val name = readPayloadText(header.size)
                    align(header.size)
                    nextEntry(depth + 1, name, linkOverride)
                }
                'K' -> {
                    require(depth < 8) { "tar long-link nesting too deep" }
                    val link = readPayloadText(header.size)
                    align(header.size)
                    nextEntry(depth + 1, nameOverride, link)
                }
                'x', 'g' -> {
                    require(depth < 8) { "tar pax nesting too deep" }
                    val fields = parsePax(readPayloadText(header.size))
                    align(header.size)
                    nextEntry(depth + 1, fields["path"] ?: nameOverride, fields["linkpath"] ?: linkOverride)
                }
                else -> {
                    val name = nameOverride ?: header.name
                    val link = linkOverride ?: header.link
                    if (name.isEmpty()) {
                        skipCount(header.size)
                        align(header.size)
                        return nextEntry()
                    }
                    TarEntry(if (name.startsWith("/")) name else sanitizeTarPath(name), header.mode, header.size, header.mtime, header.kind, link)
                }
            }
        }

        private class Header(val name: String, val mode: Int, val size: Long, val mtime: Long, val kind: TarKind, val link: String, val typeFlag: Char)

        private fun readHeader(): Header? {
            val got = readInto(block)
            if (got == 0) return null
            if (got < BLOCK) throw EOFException("tar ended mid-header")
            if (block.all { it == 0.toByte() }) return null
            val name = text(0, 100)
            val prefix = text(345, 155)
            val full = listOf(prefix, name).filter { it.isNotBlank() }.joinToString("/")
            val flag = block[156].toInt().toChar()
            val kind = when (flag) {
                '0', '\u0000' -> TarKind.FILE
                '5' -> TarKind.DIRECTORY
                '2' -> TarKind.SYMLINK
                '1' -> TarKind.HARDLINK
                else -> TarKind.OTHER
            }
            return Header(full, octal(100, 8).toInt(), octal(124, 12), octal(136, 12), kind, text(157, 100), flag)
        }

        fun drainInto(out: OutputStream, size: Long) {
            var remaining = size
            while (remaining > 0) {
                checkAlive()
                val want = minOf(payload.size.toLong(), remaining).toInt()
                val read = source.read(payload, 0, want)
                if (read < 0) throw EOFException("tar payload ended early")
                out.write(payload, 0, read)
                remaining -= read
            }
        }

        fun skipCount(size: Long) {
            var remaining = size
            while (remaining > 0) {
                checkAlive()
                val skipped = source.skip(remaining)
                if (skipped > 0) remaining -= skipped
                else if (source.read() >= 0) remaining--
                else throw EOFException("tar payload ended early")
            }
        }

        fun align(size: Long) {
            val pad = size % BLOCK
            if (pad != 0L) skipCount(BLOCK - pad)
        }

        private fun readPayloadText(size: Long): String {
            require(size <= Int.MAX_VALUE) { "tar record too large: $size" }
            val bytes = ByteArray(size.toInt())
            val read = readInto(bytes)
            if (read != bytes.size) throw EOFException("tar payload ended early")
            return String(bytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
        }

        private fun readInto(buffer: ByteArray): Int {
            var offset = 0
            while (offset < buffer.size) {
                val read = source.read(buffer, offset, buffer.size - offset)
                if (read < 0) break
                offset += read
            }
            return offset
        }

        private fun text(offset: Int, width: Int): String {
            var end = offset + width
            for (i in offset until offset + width) {
                if (block[i] == 0.toByte()) { end = i; break }
            }
            return String(block, offset, end - offset, Charsets.UTF_8).trim()
        }

        private fun octal(offset: Int, width: Int): Long {
            val first = block[offset].toInt() and 0xFF
            if (first and 0x80 != 0) {
                var value = 0L
                for (i in 1 until width) value = (value shl 8) or (block[offset + i].toLong() and 0xFF)
                return value
            }
            val digits = text(offset, width).filter { it in '0'..'7' }
            return digits.toLongOrNull(8) ?: 0L
        }

        private fun parsePax(text: String): Map<String, String> {
            val fields = mutableMapOf<String, String>()
            var cursor = 0
            while (cursor < text.length) {
                val space = text.indexOf(' ', cursor)
                if (space < 0) break
                val length = text.substring(cursor, space).toIntOrNull() ?: break
                val end = (cursor + length).coerceAtMost(text.length)
                val record = text.substring(space + 1, end).trimEnd('\n')
                val equals = record.indexOf('=')
                if (equals > 0) fields[record.substring(0, equals)] = record.substring(equals + 1)
                cursor += length
            }
            return fields
        }

        private fun checkAlive() {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("rootfs extract cancelled")
        }
    }
}

/** 删沙箱的目录：只删链接本身，绝不跟着软链接走出去（照 EnvironmentDirectoryCleaner.kt）。里面的程序能把目录权限改成 000，所以删之前先把目录改回可读写。 */
object SbxClean {
    fun delete(directory: File) = deleteEntry(directory.toPath())

    private fun deleteEntry(path: Path) {
        val attributes = try {
            Files.readAttributes(path, PosixFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return
        }
        if (attributes.isDirectory) {
            val permissions = attributes.permissions().toMutableSet()
            if (permissions.addAll(listOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE))) {
                Files.setPosixFilePermissions(path, permissions)
            }
            Files.newDirectoryStream(path).use { children -> for (child in children) deleteEntry(child) }
        }
        Files.deleteIfExists(path)
    }
}
