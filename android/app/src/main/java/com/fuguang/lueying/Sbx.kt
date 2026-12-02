package com.fuguang.lueying

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.StatFs
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 沙箱：手机里装一个 Ubuntu（PRoot，不用 root 权限），助理在里面跑命令、读写文件。
 * 照 Kelivo lib/core/services/sandbox/（environment_installer、environment_dependencies、mirror_service、rootfs_catalog）
 * 和它安卓那边 workspace 目录下的几个 kt 文件。这个文件管「环境」：装、删、修、预设、镜像、跑一条命令。八个工具在 SbxTools.kt。
 *
 * 东西都在 files/sandbox/ 下面（不进备份，恢复备份时也不动它）：
 *   env/rootfs      系统盘            env/downloads  下到一半的镜像（断了接着下）
 *   env/staging     解压到一半的      env/tmp        proot 自己的临时目录
 *   workspace       → /workspace     chats/<对话>   → /chat      tmp → /tmp
 */
object Sbx {
    class Image(val id: String, val version: String, val codename: String, val file: String, val sha: String)

    /** 新的排前面；装的时候用第一个。校验值是 Canonical 在 cdimage 上公布的 SHA-256（Kelivo rootfs_catalog.dart 里同一份）。 */
    val IMAGES = listOf(
        Image("ubuntu-24.04.4", "24.04.4", "noble", "ubuntu-base-24.04.4-base-arm64.tar.gz", "04207713ece899c3740823d33690441ad3a7f0ded1101aca744e2b0f37ac7ff2"),
    )
    private const val RELEASE = "/ubuntu-base/releases/24.04/release/"
    /** 镜像从哪下：官方、清华、华为云，先各探一下，谁先应答用谁，下不动换下一个。 */
    private val SOURCES = listOf("https://cdimage.ubuntu.com", "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage", "https://repo.huaweicloud.com/ubuntu-cdimage")
    const val ARCH = "arm64"
    const val MIN_FREE = 600L * 1024 * 1024
    private const val VERSION_FILE = ".amor-version"

    /** phase：none 没装、downloading、verifying、extracting、patching、ready。error 不空时页面上出诊断框。 */
    class State(val phase: String = "none", val fraction: Float = 0f, val note: String = "", val error: String = "", val diag: String = "")
    var state by mutableStateOf(State())
        private set
    val ready: Boolean get() = state.phase == "ready"
    val busy: Boolean get() = state.phase != "none" && state.phase != "ready"
    var version by mutableStateOf("")
        private set
    var installedAt by mutableLongStateOf(0L)
        private set
    /** 系统盘占了多少：-1 还没算。 */
    var sizeBytes by mutableLongStateOf(-1L)
        private set
    /** 运行命令前先问我（Kelivo 的 shellNeedsApproval，它默认关；Amor 默认开）。 */
    var askFirst by mutableStateOf(true)
        private set
    /** 刚重置、还能撤销的那几秒。 */
    var undoable by mutableStateOf(false)
        private set
    /** 从聊天里直接打开沙箱页（App.kt 接上）。 */
    var show: () -> Unit = {}
    /** 这一轮正在发的对话（Chat.kt 发之前设上）：send_image / send_file 里写沙箱路径时按它找 /chat。 */
    @Volatile var turn: String? = null

    private var app: Context? = null
    private var prefs: Prefs? = null
    private var ver = "?"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var purge: Job? = null
    private val running = ConcurrentHashMap.newKeySet<Process>()
    private val apt = Mutex()

    private val base: File get() = File(app!!.filesDir, "sandbox")
    private val env: File get() = File(base, "env")
    val rootfs: File get() = File(env, "rootfs")
    private val staging: File get() = File(env, "staging/rootfs")
    private val downloads: File get() = File(env, "downloads")
    private val prootTmp: File get() = File(env, "tmp")
    private val deleting: File get() = File(env, "deleting-rootfs")
    private val previous: File get() = File(env, "previous-rootfs")
    private val nativeDir: File get() = File(app!!.applicationInfo.nativeLibraryDir)

    fun paths(conv: String?): SbxPaths {
        val id = conv?.trim().orEmpty().ifEmpty { "none" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return SbxPaths(File(base, "workspace"), File(base, "chats/$id"), File(base, "tmp")).also { it.ensure() }
    }

    fun init(ctx: Context, p: Prefs) {
        if (app != null) return
        app = ctx.applicationContext
        prefs = p
        ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        askFirst = p.string("sbx.ask") != "0"
        installedAt = p.string("sbx.at")?.toLongOrNull() ?: 0L
        runCatching { JSONObject(p.string("sbx.mirror") ?: "{}") }.getOrNull()?.let { o -> o.keys().forEach { k -> picked[k] = o.optString(k) } }
        runCatching { JSONArray(p.string("sbx.allow") ?: "[]") }.getOrNull()?.let { a -> for (i in 0 until a.length()) allowed += a.optString(i) }
        adopt()
        // 上次没收拾完的：重置到一半被杀、解压到一半被杀
        scope.launch {
            runCatching { SbxClean.delete(deleting); SbxClean.delete(File(env, "staging")); SbxClean.delete(previous) }
            // /tmp 是草稿地方：三天没动过的清掉
            val old = System.currentTimeMillis() - 3L * 24 * 3600 * 1000
            runCatching { File(base, "tmp").listFiles()?.filter { it.lastModified() < old }?.forEach { runCatching { SbxClean.delete(it) } } }
        }
    }

    /** 盘上有装好的系统就认下来（设置没了、系统还在的情况）。 */
    private fun adopt() {
        val parts = runCatching { File(rootfs, VERSION_FILE).takeIf { it.isFile }?.readText()?.trim()?.split(Regex("\\s+")) }.getOrNull()
        if (parts != null && parts.isNotEmpty() && parts[0].isNotEmpty()) {
            version = parts.getOrElse(1) { "" }
            state = State("ready")
        }
    }

    fun setAsk(v: Boolean) { askFirst = v; prefs?.putString("sbx.ask", if (v) "1" else "0") }

    /* ---------- 这段对话都不用问 ---------- */

    private val allowed = LinkedHashSet<String>()
    fun allows(conv: String?): Boolean = conv != null && synchronized(allowed) { conv in allowed }
    fun allow(conv: String?) {
        if (conv == null) return
        synchronized(allowed) {
            allowed += conv
            while (allowed.size > 200) allowed.remove(allowed.first())
            prefs?.putString("sbx.allow", JSONArray(allowed.toList()).toString())
        }
    }

    /* ---------- 装 ---------- */

    fun install() {
        if (busy || app == null) return
        finishReset()
        state = State("downloading", 0f, "正在检测最快镜像…")
        job = scope.launch { runInstall(IMAGES.first()) }
    }

    @Volatile private var conn: HttpURLConnection? = null
    /** 只有下载那一段能取消；下了一半的留着，下次接着下。 */
    fun cancel() {
        if (state.phase != "downloading") return
        job?.cancel()
        runCatching { conn?.disconnect() }
    }

    private fun go(phase: String, fraction: Float, note: String) { state = State(phase, fraction, note) }

    private fun mb(b: Long) = String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)

    private suspend fun runInstall(image: Image) {
        val before = if (File(rootfs, VERSION_FILE).isFile) "ready" else "none"
        var step = "准备"
        val me = coroutineContext
        try {
            runCatching { SbxClean.delete(deleting) }
            if (!File(nativeDir, SbxProot.EXEC_LIB).canExecute() || !File(nativeDir, SbxProot.LOADER_LIB).isFile) error("安装包里的 proot 没解出来（${nativeDir.path}）")
            env.mkdirs()
            if (free() < MIN_FREE) error("手机剩余空间不到 600 MB（还剩 ${mb(free())}）")

            step = "下载"
            go("downloading", 0f, "正在检测最快镜像…")
            val part = File(downloads, "${image.id}-$ARCH.tar.gz.part")
            download(image, part)

            step = "校验"
            go("verifying", .65f, "校验中")
            val digest = sha256(part)
            if (!digest.equals(image.sha, true)) {
                part.delete()
                error("镜像校验不对，已删掉重下。应为 ${image.sha}，实际 $digest")
            }

            step = "解压"
            SbxClean.delete(File(env, "staging"))
            staging.mkdirs(); prootTmp.mkdirs()
            go("extracting", .65f, "解压中")
            // 解开后大约是压缩包的 3.3 倍；进度按写出的字节算个大概
            val expect = (part.length() * 3.3).toLong().coerceAtLeast(1)
            SbxExtractor.extract(part, staging, "tar.gz") { _, bytes, _ ->
                me.ensureActive()
                go("extracting", .65f + .25f * (bytes.toFloat() / expect).coerceIn(0f, 1f), "解压中 · " + mb(bytes))
            }
            val info = SbxRootfsInfo.inspect(staging, ARCH)
            if (info["distro"] != "ubuntu") error("解出来的不是 Ubuntu：${info["distro"]}")

            step = "配置"
            go("patching", .9f, "配置中")
            SbxPatcher.patch(staging, dns(), "localhost")
            val marker = File(staging, VERSION_FILE)
            if (Files.isSymbolicLink(marker.toPath())) marker.delete()
            marker.writeText("ubuntu ${image.version} $ARCH ${image.codename}\n")
            // 新的整个备好了才换上去；旧的留到换完再删
            SbxClean.delete(previous)
            val had = rootfs.exists()
            if (had && !rootfs.renameTo(previous)) error("旧系统挪不开")
            if (!staging.renameTo(rootfs)) { if (had) previous.renameTo(rootfs); error("新系统换不上去") }
            version = image.version
            installedAt = System.currentTimeMillis()
            prefs?.putString("sbx.at", installedAt.toString())
            sizeBytes = -1
            deps.clear()
            runCatching { SbxClean.delete(previous); SbxClean.delete(downloads); SbxClean.delete(File(env, "staging")) }

            // 系统已经能用了。下面两步做不成也算装好：页面上「环境预设」「镜像」里各自还能再点。
            step = "镜像源"
            go("patching", .92f, "配置中 · 写入镜像源")
            runCatching { detectMirrors() }.onFailure { if (it is CancellationException) throw it; runCatching { applyMirrors() } }
            step = "预设"
            go("patching", .95f, "配置中 · 安装 Python、压缩工具、网络工具")
            val first = DEPS.filter { it.key in FIRST }
            first.forEach { deps[it.key] = 3 }
            val r = runCatching { aptInstall(first.joinToString(" ") { it.packages }, 8 * 60_000L) }.getOrNull()
            if (r == null || r.exit != 0) depError = diag("装预设（python3、zip、curl）", null, r?.let { "exit ${it.exit}\n" + (it.stderr.ifBlank { it.stdout }).takeLast(1500) } ?: "命令没跑起来")
            first.forEach { deps[it.key] = 0 }
            runCatching { probeDeps() }.onFailure { first.forEach { d -> deps[d.key] = 1 } }
            state = State("ready")
        } catch (e: CancellationException) {
            withContext(NonCancellable) { runCatching { SbxClean.delete(File(env, "staging")) } }
            state = State(before)
            throw e
        } catch (e: Throwable) {
            runCatching { SbxClean.delete(File(env, "staging")) }
            adopt()
            state = State(if (File(rootfs, VERSION_FILE).isFile) "ready" else "none", error = "没装成：$step 这一步出了问题", diag = diag("安装 · $step", e))
        }
    }

    private fun free(): Long = runCatching { env.mkdirs(); StatFs(env.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun open(url: String, range: Long = -1, head: Boolean = false, timeout: Int = 30_000): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = minOf(timeout, 15_000); c.readTimeout = timeout
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Amor/$ver (Android)")
        c.setRequestProperty("Accept-Encoding", "identity")
        if (head) c.requestMethod = "HEAD"
        if (range >= 0) c.setRequestProperty("Range", "bytes=$range-")
        return c
    }

    /** 探一下这个地址多久应答（毫秒）；连不上、不是 2xx 返回 null。 */
    private fun ping(url: String, timeout: Int = 6000): Int? = runCatching {
        val t = System.nanoTime()
        val c = open(url, range = 0, timeout = timeout)
        try {
            val code = c.responseCode
            if (code !in 200..299) return@runCatching null
            c.inputStream.use { it.read() }
            ((System.nanoTime() - t) / 1_000_000).toInt().coerceAtLeast(1)
        } finally { c.disconnect() }
    }.getOrNull()

    /** 下镜像：断了接着下（Range），一个源下不动换下一个。part 里已经有完整的一份时直接去校验。 */
    private suspend fun download(image: Image, part: File) {
        part.parentFile?.mkdirs()
        val urls = SOURCES.map { it + RELEASE + image.file }
        val speed = coroutineScope { urls.map { u -> async(Dispatchers.IO) { u to ping(u) } }.awaitAll() }
        val order = speed.filter { it.second != null }.sortedBy { it.second }.map { it.first } + speed.filter { it.second == null }.map { it.first }
        var last: Throwable? = null
        for (u in order) {
            try { downloadFrom(u, part); return } catch (e: CancellationException) { throw e } catch (e: Throwable) { last = e }
        }
        throw last ?: IllegalStateException("没有可用的下载地址")
    }

    private suspend fun downloadFrom(url: String, part: File) {
        var existing = if (part.exists()) part.length() else 0L
        val c = open(url, range = if (existing > 0) existing else -1)
        conn = c
        try {
            val code = c.responseCode
            val total: Long
            when {
                existing > 0 && code == 416 -> return   // 已经下完了，校验那步会说对不对
                existing > 0 && code == 200 -> { part.writeBytes(ByteArray(0)); existing = 0; total = c.contentLengthLong }
                code == 206 -> total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: (existing + c.contentLengthLong)
                code == 200 -> total = c.contentLengthLong
                else -> throw java.io.IOException("HTTP $code · " + URL(url).host)
            }
            if (total > 0 && free() < maxOf(total * 4, MIN_FREE)) error("手机剩余空间不够（还剩 ${mb(free())}）")
            var got = existing
            var shown = 0L
            c.inputStream.use { input ->
                java.io.FileOutputStream(part, true).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        val now = System.currentTimeMillis()
                        if (now - shown > 120) {
                            shown = now
                            go("downloading", if (total > 0) .6f * got / total else 0f, mb(got) + (if (total > 0) " / " + mb(total) else "") + " · 下载中")
                        }
                    }
                }
            }
            if (total > 0 && got < total) throw java.io.IOException("下到一半断了（${mb(got)} / ${mb(total)}）")
        } catch (e: java.io.IOException) {
            // 点了取消：连接是我们自己掐断的，按取消算，不按出错算
            coroutineContext.ensureActive()
            throw e
        } finally { conn = null; c.disconnect() }
    }

    /** 手机现在用的 DNS 排第一，后面垫两个公共的（glibc 最多认三个）。 */
    private fun dns(): List<String> {
        val sys = runCatching {
            val cm = app!!.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.getLinkProperties(cm.activeNetwork)?.dnsServers?.mapNotNull { it.hostAddress }
                ?.filter { !it.startsWith("127.") && it != "::1" && !it.startsWith("fe80") && !it.contains('%') }.orEmpty()
        }.getOrDefault(emptyList())
        return (sys.take(1) + listOf("223.5.5.5", "8.8.8.8")).distinct()
    }

    /* ---------- 跑一条命令（照 ExecRunner.kt） ---------- */

    class Exec(val stdout: String, val stderr: String, val exit: Int, val timedOut: Boolean, val ms: Long, val truncated: Boolean)

    private fun drain(stream: InputStream, into: SbxBuffer) {
        val buf = ByteArray(8192)
        try { stream.use { while (true) { val n = it.read(buf); if (n < 0) break; into.append(buf, n) } } } catch (_: Exception) { }
    }

    private fun kill(p: Process) {
        runCatching { SbxProot.stop(p) }
        if (!runCatching { p.waitFor(5, TimeUnit.SECONDS) }.getOrDefault(false)) runCatching { p.destroyForcibly() }
    }

    /**
     * 在沙箱里跑一条命令，跑完才返回。每次都是新的 bash -lc，目录和环境变量不留到下一次。
     * 这一轮被你停掉（协程取消）或者超时：请 proot 把它管着的进程一起收掉。
     */
    suspend fun exec(command: String, cwd: String = "/", binds: List<SbxBind> = emptyList(), env: Map<String, String> = emptyMap(), timeoutMs: Long = 900_000L): Exec = withContext(Dispatchers.IO) {
        check(File(rootfs, VERSION_FILE).isFile) { "environment_not_installed" }
        prootTmp.mkdirs()
        SbxProot.stageTalloc(nativeDir, prootTmp)
        SbxCertificates.ensureInstalled(rootfs)
        runCatching { SbxPatcher.writeResolvConf(SbxRootfsInfo.guestFile(rootfs, "/etc"), dns()) }
        val launch = SbxProot.build(nativeDir, rootfs, prootTmp, binds, cwd, command, env)
        val pb = ProcessBuilder(SbxProot.execArgv(launch.argv)).directory(launch.workingDirectory).redirectErrorStream(false)
        pb.environment().putAll(launch.processEnv)
        val p = pb.start()
        runCatching { p.outputStream.close() }
        running += p
        val out = SbxBuffer(); val err = SbxBuffer()
        val t1 = Thread({ drain(p.inputStream, out) }, "sbx-out").apply { isDaemon = true; start() }
        val t2 = Thread({ drain(p.errorStream, err) }, "sbx-err").apply { isDaemon = true; start() }
        val started = System.nanoTime()
        var timedOut = false
        try {
            while (p.isAlive) {
                if ((System.nanoTime() - started) / 1_000_000 > timeoutMs) { timedOut = true; break }
                delay(40)
            }
            if (timedOut) kill(p)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { kill(p) }
            throw e
        } finally {
            running -= p
        }
        t1.join(1500); t2.join(1500)
        val ms = (System.nanoTime() - started) / 1_000_000
        Exec(out.text(), err.text(), if (timedOut) -1 else runCatching { p.exitValue() }.getOrDefault(-1), timedOut, ms, out.truncated || err.truncated)
    }

    /* ---------- 环境预设（照 environment_dependencies.dart，包名、探测命令原样） ---------- */

    class Dep(val key: String, val title: String, val packages: String, val probe: String)
    val DEPS = listOf(
        Dep("python", "Python", "python3 python3-pip python3-venv", "python3 --version && python3 -m pip --version && python3 -m venv --help"),
        Dep("node", "Node.js", "nodejs npm", "node --version && npm --version"),
        Dep("git", "Git", "git", "git --version"),
        Dep("ssh", "SSH", "openssh-client", "ssh -V && command -v scp && command -v sftp && command -v ssh-keygen"),
        Dep("network", "网络工具", "curl wget", "curl --version && wget --version"),
        Dep("archive", "压缩工具", "zip unzip", "zip -v && unzip -v"),
    )
    /** 装系统时顺手装上的三样。 */
    private val FIRST = setOf("python", "archive", "network")
    /** 0 还没看、1 没装、2 装好了、3 正在装。 */
    val deps = mutableStateMapOf<String, Int>()
    var depError by mutableStateOf("")

    private fun installScript(packages: String) = "set -e\nexport DEBIAN_FRONTEND=noninteractive\n" +
        "dpkg --configure -a\n" +
        "apt-get -o DPkg::Lock::Timeout=60 -o Acquire::Retries=2 -o APT::Update::Error-Mode=any update\n" +
        "apt-get -o DPkg::Lock::Timeout=60 -f install -y\n" +
        "apt-get -o DPkg::Lock::Timeout=60 -o Acquire::Retries=2 install -y --no-install-recommends ca-certificates $packages\n"

    private suspend fun aptInstall(packages: String, timeoutMs: Long): Exec = apt.withLock { exec(installScript(packages), "/", timeoutMs = timeoutMs) }

    suspend fun probeDeps() {
        val script = DEPS.joinToString("\n") { d -> "if ( ${d.probe} ) >/dev/null 2>&1; then echo '__amor_dep_${d.key}=1'; else echo '__amor_dep_${d.key}=0'; fi" }
        val lines = exec(script, "/", timeoutMs = 90_000L).stdout.lines().map { it.trim() }.toSet()
        DEPS.forEach { d ->
            val yes = "__amor_dep_${d.key}=1" in lines; val no = "__amor_dep_${d.key}=0" in lines
            if (yes != no && deps[d.key] != 3) deps[d.key] = if (yes) 2 else 1
        }
    }

    /** 页面打开时看一眼哪些装了。 */
    fun refreshDeps() { if (ready && DEPS.any { (deps[it.key] ?: 0) == 0 }) scope.launch { runCatching { probeDeps() } } }

    fun installDep(key: String) {
        val d = DEPS.firstOrNull { it.key == key } ?: return
        if (!ready || deps[key] == 2 || deps[key] == 3) return
        deps[key] = 3
        depError = ""
        scope.launch {
            val r = runCatching { aptInstall(d.packages, 30 * 60_000L) }
            deps[key] = 0
            runCatching { probeDeps() }
            if (deps[key] != 2) {
                deps[key] = 1
                val x = r.getOrNull()
                depError = diag("装 ${d.title}（${d.packages}）", r.exceptionOrNull(), x?.let { "exit ${it.exit}" + (if (it.timedOut) "（超时）" else "") + "\n" + it.stderr.ifBlank { it.stdout }.takeLast(1500) })
            } else sizeBytes = -1
        }
    }

    /* ---------- 镜像（照 mirror_service.dart 的清单；写法照 guest_scripts.dart） ---------- */

    class Mirror(val id: String, val name: String, val url: String, val probe: String)
    val MIRRORS: Map<String, List<Mirror>> = mapOf(
        "apt" to listOf(
            Mirror("official", "官方", "http://ports.ubuntu.com/ubuntu-ports/", "https://ports.ubuntu.com/ubuntu-ports/dists/noble/Release"),
            Mirror("tuna", "清华", "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/", "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/dists/noble/Release"),
            Mirror("aliyun", "阿里云", "https://mirrors.aliyun.com/ubuntu-ports/", "https://mirrors.aliyun.com/ubuntu-ports/dists/noble/Release"),
            Mirror("ustc", "中科大", "https://mirrors.ustc.edu.cn/ubuntu-ports/", "https://mirrors.ustc.edu.cn/ubuntu-ports/dists/noble/Release"),
            Mirror("huawei", "华为云", "https://repo.huaweicloud.com/ubuntu-ports/", "https://repo.huaweicloud.com/ubuntu-ports/dists/noble/Release"),
            Mirror("tencent", "腾讯云", "https://mirrors.cloud.tencent.com/ubuntu-ports/", "https://mirrors.cloud.tencent.com/ubuntu-ports/dists/noble/Release"),
        ),
        "pip" to listOf(
            Mirror("official", "官方", "https://pypi.org/simple/", "https://pypi.org/simple/pip/"),
            Mirror("tuna", "清华", "https://pypi.tuna.tsinghua.edu.cn/simple/", "https://pypi.tuna.tsinghua.edu.cn/simple/pip/"),
            Mirror("aliyun", "阿里云", "https://mirrors.aliyun.com/pypi/simple/", "https://mirrors.aliyun.com/pypi/simple/pip/"),
            Mirror("ustc", "中科大", "https://mirrors.ustc.edu.cn/pypi/web/simple/", "https://mirrors.ustc.edu.cn/pypi/web/simple/pip/"),
            Mirror("huawei", "华为云", "https://repo.huaweicloud.com/repository/pypi/simple/", "https://repo.huaweicloud.com/repository/pypi/simple/pip/"),
            Mirror("tencent", "腾讯云", "https://mirrors.cloud.tencent.com/pypi/simple/", "https://mirrors.cloud.tencent.com/pypi/simple/pip/"),
        ),
        "npm" to listOf(
            Mirror("official", "官方", "https://registry.npmjs.org/", "https://registry.npmjs.org/-/ping"),
            Mirror("npmmirror", "npmmirror", "https://registry.npmmirror.com/", "https://registry.npmmirror.com/-/ping"),
            Mirror("huawei", "华为云", "https://repo.huaweicloud.com/repository/npm/", "https://repo.huaweicloud.com/repository/npm/-/ping"),
            Mirror("tencent", "腾讯云", "https://mirrors.cloud.tencent.com/npm/", "https://mirrors.cloud.tencent.com/npm/-/ping"),
        ),
    )
    private val DEFAULT = mapOf("apt" to "tuna", "pip" to "tuna", "npm" to "npmmirror")
    /** 每一类现在用哪家；没测过用默认的。 */
    val picked = mutableStateMapOf<String, String>()
    /** 上一次测到的应答时间（毫秒）。 */
    val latency = mutableStateMapOf<String, Int>()
    var mirrorBusy by mutableStateOf(false)
        private set

    fun mirror(cat: String): Mirror = MIRRORS.getValue(cat).let { l -> l.firstOrNull { it.id == (picked[cat] ?: DEFAULT[cat]) } ?: l.first() }

    private fun applyMirrors() {
        if (!File(rootfs, VERSION_FILE).isFile) return
        val codename = IMAGES.firstOrNull { it.version == version }?.codename ?: "noble"
        SbxPatcher.writeAptSources(rootfs, mirror("apt").url, codename)
        SbxPatcher.writePip(rootfs, mirror("pip").url)
        SbxPatcher.writeNpm(rootfs, mirror("npm").url)
    }

    /** 每家探一下，每一类挑应答最快的写进系统。一家都探不通就不动。 */
    private suspend fun detectMirrors() {
        val all = MIRRORS.flatMap { (cat, list) -> list.map { cat to it } }
        val got = coroutineScope { all.map { (cat, m) -> async(Dispatchers.IO) { Triple(cat, m, ping(m.probe, 5000)) } }.awaitAll() }
        var any = false
        for (cat in MIRRORS.keys) {
            val best = got.filter { it.first == cat && it.third != null }.minByOrNull { it.third!! } ?: continue
            picked[cat] = best.second.id; latency[cat] = best.third!!
            any = true
        }
        if (any) prefs?.putString("sbx.mirror", JSONObject(picked.toMap()).toString())
        applyMirrors()
    }

    fun detect() {
        if (mirrorBusy || !ready) return
        mirrorBusy = true
        scope.launch { try { runCatching { detectMirrors() } } finally { mirrorBusy = false } }
    }

    /* ---------- 操作：修复、检查更新、重置 ---------- */

    /** 0 没动、1 正在、2 好了、3 没成。 */
    var repairState by mutableStateOf(0)
        private set
    var updateState by mutableStateOf(0)
        private set
    /** 检查更新查到的新版本；空 = 已是最新。 */
    var newer by mutableStateOf("")
        private set

    /** 修复（照 Kelivo repair()）：把 DNS、hosts、目录权限、用户组、证书、镜像源重新收拾一遍，不动你装的东西。 */
    fun repair() {
        if (!ready || repairState == 1) return
        repairState = 1
        scope.launch {
            val r = runCatching {
                SbxPatcher.patch(rootfs, dns(), "localhost")
                SbxCertificates.ensureInstalled(rootfs)
                applyMirrors()
                val x = apt.withLock { exec("export DEBIAN_FRONTEND=noninteractive\ndpkg --configure -a", "/", timeoutMs = 5 * 60_000L) }
                if (x.exit != 0) error("dpkg --configure -a 退出 ${x.exit}\n" + x.stderr.takeLast(800))
            }
            repairState = if (r.isSuccess) 2 else 3
            if (r.isFailure) depError = diag("修复", r.exceptionOrNull())
        }
    }

    private fun newerThan(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    /** 检查更新（照 Kelivo checkForUpdate()）：装着的版本和清单里最新的比。查到新的，再点一次就换上（系统盘重装，/workspace 不动）。 */
    fun checkUpdate() {
        if (!ready || updateState == 1) return
        if (newer.isNotEmpty()) { newer = ""; updateState = 0; install(); return }
        updateState = 1
        scope.launch {
            delay(400)
            val latest = IMAGES.first().version
            newer = if (version.isNotEmpty() && newerThan(latest, version)) latest else ""
            updateState = 2
        }
    }

    /** 重置：系统盘先挪到一边（4 秒内能撤销），到点才真的删。/workspace 里你的文件不动。 */
    fun reset() {
        if (!ready || restore != null) return
        val kept = Triple(version, installedAt, deps.toMap())
        if (deleting.exists() || !rootfs.renameTo(deleting)) { depError = diag("重置", null, "系统盘挪不开：${rootfs.path}"); return }
        val live = running.toList()
        scope.launch { live.forEach { runCatching { kill(it) } } }
        state = State(); sizeBytes = -1; deps.clear(); repairState = 0; updateState = 0; newer = ""; depError = ""
        undoable = true
        restore = {
            if (deleting.renameTo(rootfs)) {
                version = kept.first; installedAt = kept.second; deps.putAll(kept.third)
                state = State("ready")
            }
        }
        purge = scope.launch {
            delay(4200)
            undoable = false; restore = null
            runCatching { SbxClean.delete(deleting); SbxClean.delete(downloads); SbxClean.delete(prootTmp) }
        }
    }

    private var restore: (() -> Unit)? = null

    fun undoReset() {
        val back = restore ?: return
        purge?.cancel(); purge = null
        restore = null; undoable = false
        back()
    }

    /** 撤销的那几秒里就点了「安装环境」：旧的那份不等了（安装一开头就删掉它）。 */
    private fun finishReset() {
        if (restore == null) return
        purge?.cancel(); purge = null; restore = null; undoable = false
    }

    /** 算系统盘占了多少（不跟软链接）。 */
    fun measure() {
        if (!ready || sizeBytes >= 0) return
        scope.launch {
            var sum = 0L
            runCatching {
                Files.walkFileTree(rootfs.toPath(), object : java.nio.file.SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                        if (attrs.isRegularFile) sum += attrs.size()
                        return java.nio.file.FileVisitResult.CONTINUE
                    }
                    override fun visitFileFailed(file: Path, exc: java.io.IOException): java.nio.file.FileVisitResult = java.nio.file.FileVisitResult.CONTINUE
                })
            }
            if (ready) sizeBytes = sum
        }
    }

    /** 诊断框里的字：哪一步、完整报错、机型、系统、App 版本、剩余空间、proot 在不在。 */
    fun diag(step: String, e: Throwable?, extra: String? = null): String = buildString {
        append("沙箱 · ").append(step).append('\n')
        if (e != null) {
            append(e.javaClass.name).append("：").append(e.message ?: "").append('\n')
            e.stackTrace.take(6).forEach { append("  at ").append(it.toString()).append('\n') }
            e.cause?.let { append("原因：").append(it.javaClass.name).append("：").append(it.message ?: "").append('\n') }
        }
        if (!extra.isNullOrBlank()) append(extra.trim()).append('\n')
        append("机型 ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" · Android ").append(Build.VERSION.RELEASE).append("（API ").append(Build.VERSION.SDK_INT).append("）\n")
        append("ABI ").append(Build.SUPPORTED_ABIS.joinToString("、")).append(" · 页大小 ").append(runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(-1)).append('\n')
        append("内核 ").append(runCatching { Os.uname().release }.getOrDefault("?")).append('\n')
        append("App ").append(ver).append(" · 系统 ").append(version.ifEmpty { "未装" }).append(" · 剩余空间 ").append(runCatching { mb(free()) }.getOrDefault("?")).append('\n')
        val exe = runCatching { File(nativeDir, SbxProot.EXEC_LIB) }.getOrNull()
        append("proot ").append(if (exe?.isFile == true) (if (exe.canExecute()) "在，可执行" else "在，不可执行") else "不在").append("（").append(exe?.parent ?: "?").append("）")
    }
}
