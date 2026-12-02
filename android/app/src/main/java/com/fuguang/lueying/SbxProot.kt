package com.fuguang.lueying

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.util.concurrent.TimeUnit

/**
 * 沙箱的 PRoot 这一层，照 Kelivo android/app/src/main/kotlin/com/psyche/kelivo/workspace/
 * ProotCommand.kt、ExecRunner.kt、ProotShutdown.kt 原样搬过来（Kelivo 是 AGPL-3，PRoot 是 GPL-2，见 jniLibs/NOTICE）。
 *
 * PRoot 不用 root 权限：它用 ptrace 拦住沙箱里每个程序的系统调用，把路径换到 rootfs 里去。
 * 安卓 10 以后 App 自己目录里的文件不能直接执行，所以 proot 本体放在 jniLibs（装上以后在 nativeLibraryDir，能执行），
 * 沙箱里的程序由 proot 的 loader 映射进内存再跑。
 */
class SbxBind(val host: String, val guest: String, val readOnly: Boolean = false)

class SbxLaunch(val argv: List<String>, val processEnv: Map<String, String>, val workingDirectory: File)

object SbxProot {
    const val EXEC_LIB = "libproot_exec.so"
    const val LOADER_LIB = "libproot_loader.so"
    const val TALLOC_LIB = "libtalloc.so"
    const val TALLOC_SONAME = "libtalloc.so.2"
    const val BASH_EVAL = "cd -- \"\$1\" && eval \"\$2\""

    fun validateGuestCwd(cwd: String): String {
        val trimmed = cwd.trim()
        require(trimmed.startsWith("/")) { "guest cwd must be an absolute path" }
        require(!trimmed.contains('\u0000')) { "guest cwd contains a NUL byte" }
        require(trimmed.split('/').none { it == ".." }) { "guest cwd must not contain .. segments" }
        return trimmed
    }

    /**
     * 拼出启动 proot 的整条命令。command 为 null 是开一个交互式 shell（这一包用不到，留着和 Kelivo 对齐）。
     * kernelRelease：只有 32 位进程才传（Kelivo #1231，某些厂商内核的 32 位 time64 vDSO 是坏的）；Amor 只出 arm64，一直是 null。
     */
    fun build(
        nativeLibDir: File,
        rootfsDir: File,
        tmpDir: File,
        binds: List<SbxBind>,
        cwd: String,
        command: String?,
        env: Map<String, String>,
        extraArgs: List<String> = emptyList(),
        shell: String? = null,
        includeLibraryPath: Boolean = File(nativeLibDir, TALLOC_LIB).isFile,
        kernelRelease: String? = null,
    ): SbxLaunch {
        val guestCwd = validateGuestCwd(cwd)
        require(extraArgs.none { it.contains('\u0000') }) { "PRoot argument contains a NUL byte" }
        val guestShell = shell?.takeIf { it.isNotBlank() } ?: if (
            SbxRootfsInfo.guestFile(rootfsDir, "/bin/bash").let { it.isFile && it.canExecute() }
        ) "/bin/bash" else "/bin/sh"
        validateGuestCwd(guestShell)
        val argv = mutableListOf(
            File(nativeLibDir, EXEC_LIB).absolutePath,
            "--root-id",
            "--link2symlink",
            "--kill-on-exit",
        )
        val hasKernelOverride = extraArgs.any { it == "-k" || it.startsWith("-k ") || it.startsWith("--kernel-release=") }
        if (kernelRelease != null && !hasKernelOverride) argv += "--kernel-release=$kernelRelease"
        argv += extraArgs
        argv += listOf("-r", rootfsDir.absolutePath, "-w", guestCwd)
        for (bind in binds) {
            if (bind.host.isBlank() || bind.guest.isBlank()) continue
            argv += "-b"
            argv += "${bind.host}:${bind.guest}"
        }
        // PRoot 的绑定都是可写的；「只读」由文件工具自己拦，shell 里的程序拦不住。
        argv += listOf("-b", "/dev", "-b", "/proc", "-b", "/sys")
        argv += listOf("/usr/bin/env", "-i")

        val guestEnv = LinkedHashMap(env)
        // env -i 把宿主的环境清掉了：把沙箱里该有的默认值补上，dpkg 这些子进程才拿得到 PATH。
        guestEnv.putIfAbsent("HOME", "/root")
        guestEnv.putIfAbsent("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
        guestEnv.putIfAbsent("LANG", "C.UTF-8")
        if (command == null) guestEnv.putIfAbsent("TERM", "xterm-256color")
        for ((key, value) in guestEnv) argv += "$key=$value"

        if (command == null) argv += listOf(guestShell, "-l")
        else argv += listOf(guestShell, "-lc", BASH_EVAL, "amor", guestCwd, command)

        val processEnv = linkedMapOf(
            "PROOT_LOADER" to File(nativeLibDir, LOADER_LIB).absolutePath,
            "PROOT_TMP_DIR" to tmpDir.absolutePath,
            "TMPDIR" to tmpDir.absolutePath,
        )
        if (includeLibraryPath) processEnv["LD_LIBRARY_PATH"] = tmpDir.absolutePath + File.pathSeparator + nativeLibDir.absolutePath
        return SbxLaunch(argv, processEnv, rootfsDir.parentFile ?: rootfsDir)
    }

    /** proot 要的是 libtalloc.so.2 这个名字；安卓只肯打包 lib*.so，所以包里叫 libtalloc.so，跑之前抄一份成它要的名字。 */
    fun stageTalloc(nativeLibDir: File, tmpDir: File) {
        val source = File(nativeLibDir, TALLOC_LIB)
        if (!source.isFile) return
        tmpDir.mkdirs()
        val staged = File(tmpDir, TALLOC_SONAME)
        if (staged.isFile && staged.length() == source.length()) return
        source.copyTo(staged, overwrite = true)
    }

    /**
     * 安卓的 mksh 启动时会把继承来的信号屏蔽清掉。直接 ProcessBuilder 起 proot 会带着 ART 屏蔽掉的 SIGQUIT，
     * 之后叫它停它听不见。先过一道 sh 再 exec：进程号不变、管道不变，参数按位置传，不会被 shell 再解释一遍。
     */
    fun execArgv(argv: List<String>, shell: String = "/system/bin/sh"): List<String> =
        listOf(shell, "-c", "exec \"\$@\"", "amor-sandbox") + argv

    fun pid(process: Process): Long? {
        try {
            val method = process.javaClass.methods.firstOrNull { it.name == "pid" && it.parameterCount == 0 }
            val value = method?.invoke(process) as? Number
            if (value != null && value.toLong() > 0L) return value.toLong()
        } catch (_: Exception) {
        }
        try {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            val value = (field.get(process) as? Number)?.toLong()
            if (value != null && value > 0L) return value
        } catch (_: Exception) {
        }
        return Regex("pid[= ](\\d+)").find(process.toString())?.groupValues?.get(1)?.toLongOrNull()
    }

    /**
     * 叫 proot 停下。直接 SIGKILL 会只杀掉 proot 自己，沙箱里的程序变成没人管的孤儿；
     * SIGQUIT 是请 proot 把它管着的整串进程一起收掉。
     */
    fun stop(process: Process) {
        if (!process.isAlive) return
        val pid = pid(process)
        check(pid != null) { "cannot determine sandbox process ID" }
        if (!awaitSignalHandler(File("/proc/$pid"))) return
        try {
            Os.kill(pid.toInt(), OsConstants.SIGQUIT)
        } catch (error: ErrnoException) {
            if (error.errno != OsConstants.ESRCH) throw error
        }
    }

    /**
     * proot 先 fork 出第一个子进程，才装上自己的 SIGQUIT 处理。在那之前发 SIGQUIT 只会杀掉它自己。
     * 所以等到 /proc/<pid>/exe 确实是 proot、SigCgt 里有 SIGQUIT（第 3 位）才算准备好。
     */
    fun awaitSignalHandler(procDir: File, timeoutMillis: Long = 5_000): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            try {
                val executable = Files.readSymbolicLink(File(procDir, "exe").toPath())
                if (executable.fileName.toString().removeSuffix(" (deleted)") == EXEC_LIB) {
                    val caught = File(procDir, "status").readLines()
                        .firstOrNull { it.startsWith("SigCgt:") }
                        ?.substringAfter(':')?.trim()?.toULongOrNull(16)
                    if (caught != null && caught and 4uL != 0uL) return true
                }
            } catch (_: NoSuchFileException) {
                return false
            } catch (error: java.io.IOException) {
                if (Files.notExists(procDir.toPath())) return false
                throw error
            }
            check(System.nanoTime() < deadline) { "sandbox process did not become ready to stop" }
            Thread.sleep(10)
        }
    }
}
