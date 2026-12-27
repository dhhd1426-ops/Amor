package com.fuguang.lueying

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * 登上用户自己的服务器，把 EasyTier 装成开机自启的服务。只在「开始配置」时用一次，密码用完就丢：不存、不进记录、不传给另一台。
 * 服务用单独的低权限用户跑，只占 443 一个口：阿里云、腾讯云的轻量服务器默认就放行它，用户不用去开防火墙。
 * 不碰安卓的东西，电脑上能直接测。
 */
internal object DuoFarSsh {
    class BadPassword : IOException("密码不对")

    /** [bin] 是 x86_64 的 easytier-core。[step]：0 登上了，1 装好了。 */
    fun install(ip: String, port: Int, pw: String, name: String, secret: String, bin: () -> InputStream, step: (Int) -> Unit) {
        // 这两样要写进配置文件，只许是自己生成的那种字
        require((name + secret).all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }) { "名字不对" }
        val s = login(ip, port, pw)
        try {
            val what = run(s, "id -u; uname -m; command -v systemctl > /dev/null && echo yes || echo no").lines()
            if (what.getOrNull(0) != "0") throw IOException("要用 root 登录")
            if (what.getOrNull(1) != "x86_64") throw IOException("这台服务器的芯片用不了，要选普通的（x86）")
            if (what.getOrNull(2) != "yes") throw IOException("系统不合适，重装成 Ubuntu 再来")
            step(0)
            val md = MessageDigest.getInstance("SHA-256")
            bin().use { i -> i.copyTo(object : java.io.OutputStream() { override fun write(b: Int) = md.update(b.toByte()); override fun write(b: ByteArray, o: Int, n: Int) = md.update(b, o, n) }) }
            val sum = md.digest().joinToString("") { "%02x".format(it) }
            // 换一次密钥不用重传程序
            if (run(s, "sha256sum /opt/amor-far/easytier-core 2> /dev/null || true").take(64) != sum) {
                val got = bin().use { run(s, "mkdir -p /opt/amor-far && cat > /opt/amor-far/new && sha256sum /opt/amor-far/new", it, 180_000) }
                if (got.take(64) != sum) throw IOException("程序没传完整，再试一次")
                run(s, "chmod 755 /opt/amor-far/new && mv -f /opt/amor-far/new /opt/amor-far/easytier-core")
            }
            val r = run(s, "bash -s", script(name, secret).byteInputStream(), 60_000)
            when (r.lines().last { it.isNotBlank() }) {
                "OK" -> step(1)
                "BUSY" -> throw IOException("服务器的 443 口被别的程序占着")
                else -> throw IOException("服务没起来：" + r.takeLast(300))
            }
        } finally { s.disconnect() }
    }

    private fun login(ip: String, port: Int, pw: String): Session {
        val s = JSch().getSession("root", ip, port)
        s.setPassword(pw)
        s.setConfig("StrictHostKeyChecking", "no")   // 头一次见，没有可比的
        s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        s.setConfig("NumberOfPasswordPrompts", "1")
        s.userInfo = Asked(pw)
        s.serverAliveInterval = 10_000
        try { s.connect(12_000) } catch (e: JSchException) {
            val m = e.message.orEmpty()
            throw if (m.startsWith("Auth fail") || m.startsWith("Auth cancel") || m.startsWith("Too many auth")) BadPassword() else IOException("登不上这台服务器，看看地址对不对", e)
        }
        return s
    }

    /** 有的系统密码是一问一答着要的。 */
    private class Asked(private val pw: String) : UserInfo, UIKeyboardInteractive {
        private var n = 0
        override fun getPassphrase(): String? = null
        override fun getPassword(): String = pw
        override fun promptPassword(m: String?) = n++ == 0
        override fun promptPassphrase(m: String?) = false
        override fun promptYesNo(m: String?) = true
        override fun showMessage(m: String?) {}
        override fun promptKeyboardInteractive(d: String?, name: String?, i: String?, p: Array<String>?, echo: BooleanArray?): Array<String>? =
            if (p.isNullOrEmpty()) emptyArray() else if (n++ == 0) Array(p.size) { pw } else null
    }

    private fun run(s: Session, cmd: String, input: InputStream? = null, limit: Long = 20_000): String {
        val c = s.openChannel("exec") as ChannelExec
        c.setCommand(cmd)
        val err = ByteArrayOutputStream()
        c.setErrStream(err)
        val o = c.inputStream
        val w = c.outputStream
        c.connect(10_000)
        // 到点没完就关掉，下面的读跟着结束
        val end = System.currentTimeMillis() + limit
        var late = false
        val dog = Thread { try { while (!c.isClosed) { if (System.currentTimeMillis() > end) { late = true; c.disconnect(); break }; Thread.sleep(200) } } catch (e: InterruptedException) { } }.apply { isDaemon = true; start() }
        try {
            // 写的时候对面先退了会抛，原因在它的输出里
            runCatching { input?.copyTo(w, 32 * 1024); w.close() }
            val t = o.readBytes().toString(Charsets.UTF_8).trim()
            while (!c.isClosed && !late) Thread.sleep(20)
            if (late) throw IOException("服务器半天没回应")
            if (c.exitStatus > 0) throw IOException("服务器上没装成：" + (err.toString("UTF-8").trim().ifEmpty { t }).takeLast(300))
            return t
        } finally { dog.interrupt(); c.disconnect() }
    }

    internal fun toml(name: String, secret: String) = """
        |instance_name = "amor"
        |hostname = "amor-server"
        |listeners = ["tcp://0.0.0.0:443"]
        |tcp_whitelist = []
        |udp_whitelist = []
        |
        |[network_identity]
        |network_name = "$name"
        |network_secret = "$secret"
        |
        |[flags]
        |no_tun = true
        |private_mode = true
        |enable_ipv6 = false
        |""".trimMargin()

    // 密钥只走加密通道的正文，不写在命令里，别的用户用 ps 看不到
    private fun script(name: String, secret: String) = """
        |set -eu
        |umask 077
        |D=/opt/amor-far
        |id amor-far > /dev/null 2>&1 || useradd --system --no-create-home --shell /usr/sbin/nologin amor-far
        |systemctl stop amor-far > /dev/null 2>&1 || true
        |if command -v ss > /dev/null && ss -Hltn 'sport = :443' | grep -q .; then echo BUSY; exit 0; fi
        |cat > ${'$'}D/config.toml <<'AMOR_END'
        |${toml(name, secret).trimEnd().replace("\n", "\n|")}
        |AMOR_END
        |chown root:amor-far ${'$'}D ${'$'}D/config.toml; chmod 750 ${'$'}D; chmod 640 ${'$'}D/config.toml
        |cat > /etc/systemd/system/amor-far.service <<'AMOR_END'
        |[Unit]
        |Description=Amor relay (EasyTier)
        |After=network-online.target
        |Wants=network-online.target
        |
        |[Service]
        |User=amor-far
        |ExecStart=/opt/amor-far/easytier-core -c /opt/amor-far/config.toml --rpc-portal 127.0.0.1:0 --state-dir /var/lib/amor-far
        |StateDirectory=amor-far
        |WorkingDirectory=/var/lib/amor-far
        |Restart=always
        |RestartSec=3
        |AmbientCapabilities=CAP_NET_BIND_SERVICE
        |CapabilityBoundingSet=CAP_NET_BIND_SERVICE
        |NoNewPrivileges=yes
        |ProtectSystem=strict
        |ProtectHome=yes
        |PrivateTmp=yes
        |PrivateDevices=yes
        |ProtectKernelTunables=yes
        |ProtectControlGroups=yes
        |MemoryMax=600M
        |
        |[Install]
        |WantedBy=multi-user.target
        |AMOR_END
        |chmod 644 /etc/systemd/system/amor-far.service
        |if command -v ufw > /dev/null && ufw status | grep -q '^Status: active'; then ufw allow 443/tcp > /dev/null; fi
        |systemctl daemon-reload
        |systemctl enable amor-far > /dev/null 2>&1
        |systemctl restart amor-far
        |for i in 1 2 3 4 5 6 7 8; do sleep 1; if systemctl is-active -q amor-far && ss -Hltn 'sport = :443' | grep -q .; then echo OK; exit 0; fi; done
        |journalctl -u amor-far -n 12 --no-pager -o cat || true
        |echo FAIL
        |""".trimMargin()
}
