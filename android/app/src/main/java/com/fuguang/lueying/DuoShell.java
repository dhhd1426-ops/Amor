package com.fuguang.lueying;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 双机互联：主机上以 shell 身份常驻的小进程（做法同 Shizuku：由 adb 用 app_process 拉起来，脱离 adb 自己活着）。
 * 拉起来以后，拔线、断 Wi-Fi、无线调试被系统关掉都不影响它，直到手机重启。
 * <p>
 * 它只连本机的 Amor（DuoGate），两边用启动时交代的口令互相验过才干活：
 * Amor 说 open，它就开一个 shell 命令或本地口子，再单独连一条回去传数据。Amor 重启了它会接着连。
 * 这里跑在 App 进程外面，只能用系统自带的类。
 */
public final class DuoShell {
    static final String HELLO = "amor1";

    public static void main(String[] args) throws Exception {
        if (args[0].equals("bar")) {
            bar();
            return;
        }
        if (args[0].equals("clip")) {
            clip();
            return;
        }
        int port = Integer.parseInt(args[0]);
        byte[] key = System.getenv("AMOR_K").getBytes(StandardCharsets.UTF_8);
        long lost = System.currentTimeMillis();
        for (int miss = 1;; ++miss) {
            try (Socket s = join(port, key, "ctl")) {
                if (serve(s, port, key)) {
                    System.exit(0);
                }
                miss = 0;
                lost = System.currentTimeMillis();
            } catch (Exception e) {
                // Amor 没开着，等会儿再连
            }
            // 一个月都没人要，或者 Amor 被卸载了，就退。总开关关着时也留着，再打开不用重新授权
            if (System.currentTimeMillis() - lost > 30 * 24 * 3600_000L || (miss % 20 == 19 && !installed())) {
                System.exit(0);
            }
            try {
                Thread.sleep(miss < 30 ? 1000 : 5000);
            } catch (InterruptedException e) {
                System.exit(0);
            }
        }
    }

    /**
     * 隐藏状态栏（HideBar）常驻的那个，做两件事：
     * 一、第二个开关 DISABLE2_SYSTEM_ICONS，cmd statusbar 没有给它留名字，只能自己调系统服务。系统把它记在这个进程名下，进程一退就还原。
     * 二、澎湃收起控制中心时会把右边的信号、Wi-Fi、电量自己放出来，不看有没有禁用；这里盯着窗口焦点，它一收就重新藏一遍（[again]）。
     * 单独一个进程，不和上面那个混。
     */
    private static void bar() throws Exception {
        android.os.IBinder mine = new android.os.Binder();
        Object raw = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "statusbar");
        Object bar = Class.forName("com.android.internal.statusbar.IStatusBarService$Stub").getMethod("asInterface", android.os.IBinder.class).invoke(null, raw);
        java.lang.reflect.Method two = Class.forName("com.android.internal.statusbar.IStatusBarService").getMethod("disable2ForUser", int.class, android.os.IBinder.class, String.class, int.class);
        two.invoke(bar, 1 << 1, mine, "com.android.shell", 0);
        System.out.println("ok");
        java.util.concurrent.ScheduledExecutorService hand = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        Runnable again = () -> {
            try {
                two.invoke(bar, 0, mine, "com.android.shell", 0);
                run("cmd statusbar send-disable-flag clock notification-icons");
                Thread.sleep(60);
                run("cmd statusbar send-disable-flag system-icons clock notification-icons");
                two.invoke(bar, 1 << 1, mine, "com.android.shell", 0);
                note("重新藏了一遍");
            } catch (Exception e) {
                note("没能重新藏：" + e);
            }
        };
        hand.scheduleWithFixedDelay(() -> {
            if (!installed()) {
                System.exit(0);
            }
        }, 1, 1, java.util.concurrent.TimeUnit.HOURS);
        Thread door = new Thread(() -> knock(hand, again));
        door.setDaemon(true);
        door.start();
        while (true) {
            watch(hand, again);
            Thread.sleep(5000);
        }
    }

    /** Amor 的无障碍看到图标还在，就来敲一下。只认 shell 自己（经 DuoShell 转来的就是）。 */
    private static void knock(java.util.concurrent.ScheduledExecutorService hand, Runnable again) {
        try (android.net.LocalServerSocket s = new android.net.LocalServerSocket("amor_bar")) {
            while (true) {
                try (LocalSocket c = s.accept()) {
                    int uid = c.getPeerCredentials().getUid();
                    if (uid == 0 || uid == android.os.Process.SHELL_UID) {
                        hand.execute(again);
                    }
                }
            }
        } catch (IOException e) {
            note("口子没开成：" + e.getMessage());
        }
    }

    /**
     * 焦点每换一次窗口，系统往 events 日志里记一行 input_focus。等着读，不轮询。
     * 控制中心单独一个窗口就只管它；没见过这个窗口的机器上，控制中心可能画在通知栏那个窗口里，就通知栏收起也重藏。
     */
    private static void watch(java.util.concurrent.ScheduledExecutorService hand, Runnable again) throws IOException {
        Process p = new ProcessBuilder("logcat", "-b", "events", "-v", "raw", "-T", "1", "-s", "input_focus").redirectErrorStream(true).start();
        java.util.concurrent.ScheduledFuture<?> next = null;
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        boolean center = false;
        String was = "";
        try (InputStream in = p.getInputStream()) {
            for (String l; (l = line(in)) != null;) {
                int at = l.indexOf("Focus entering ");
                if (at < 0) {
                    continue;
                }
                // 「Focus entering 3f2a1 窗口名 (server),reason=…」
                String name = l.substring(at + 15).replaceFirst("^\\S+ ", "").replaceFirst("( \\(server\\))?,reason=.*$", "").trim();
                // 应用的窗口名带斜杠，不记
                if (!name.contains("/") && seen.size() < 20 && seen.add(name)) {
                    note("窗口：" + name);
                }
                boolean mid = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[ _-]", "").contains("controlcenter");
                boolean shade = name.contains("NotificationShade");
                center |= mid;
                if (mid || shade) {
                    // 又拉开了，或者从控制中心换到通知栏，等它真收起
                    if (next != null) {
                        next.cancel(false);
                    }
                } else if (was.equals("mid") || was.equals("shade") && !center) {
                    next = hand.schedule(again, 600, java.util.concurrent.TimeUnit.MILLISECONDS);
                } else if (was.equals("shade")) {
                    // 通知栏收起、解锁：标记要是被清了就补上，没变的话系统不往下传，不会闪
                    hand.execute(() -> {
                        try {
                            run("cmd statusbar send-disable-flag system-icons clock notification-icons");
                        } catch (Exception e) {
                            note("没能补标记：" + e);
                        }
                    });
                }
                was = mid ? "mid" : shade ? "shade" : "";
            }
        } finally {
            p.destroy();
        }
    }

    private static void run(String cmd) throws Exception {
        Process p = new ProcessBuilder("sh", "-c", cmd + " >/dev/null 2>&1").start();
        p.waitFor();
    }

    private static int notes;

    /** 写进 amor-bar.log，诊断里看得到。写够就不写了。 */
    private static synchronized void note(String s) {
        if (++notes <= 400) {
            System.out.println(new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + "  " + s);
        }
    }

    /**
     * 剪贴板互通（AdbClip）：以 shell 身份看着剪贴板，有新的就往外说一行。单独一个进程，Amor 那头一断就退。
     * 「ok」是接上了；「T 」后面是文字，「I 」后面是图片的类型（图先拷到 /data/local/tmp）；标成敏感的前面加「!」。
     * 没有界面的进程里怎么拿到系统服务，做法照 scrcpy 5.1 的 Workarounds、FakeContext（Apache-2.0）。
     */
    private static void clip() throws Exception {
        android.os.Looper.prepareMainLooper();
        try {
            android.content.ClipboardManager m = clipboard();
            android.content.ClipboardManager.OnPrimaryClipChangedListener l = () -> {
                try {
                    tell(m);
                } catch (Exception e) {
                    say("没读到：" + e);
                }
            };
            m.addPrimaryClipChangedListener(l);
            // 真读一次才知道系统让不让读；现在有的那句不往外传
            m.getPrimaryClip();
            say("ok");
        } catch (java.lang.reflect.InvocationTargetException e) {
            say("系统不让读剪贴板：" + e.getCause());
            return;
        } catch (Exception e) {
            say("系统不让读剪贴板：" + e);
            return;
        }
        android.os.Looper.loop();
    }

    private static void say(String s) {
        System.out.println(s.replace('\n', ' '));
        // 那头断了，没人听了
        if (System.out.checkError()) {
            System.exit(0);
        }
    }

    private static void tell(android.content.ClipboardManager m) throws Exception {
        android.content.ClipData c = m.getPrimaryClip();
        if (c == null || c.getItemCount() == 0) {
            return;
        }
        android.os.PersistableBundle x = c.getDescription().getExtras();
        String key = x != null && x.getBoolean("android.content.extra.IS_SENSITIVE") ? "!" : "";
        android.content.ClipData.Item i = c.getItemAt(0);
        if (i.getText() != null) {
            say(key + "T " + Base64.encodeToString(i.getText().toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
            return;
        }
        String type = c.getDescription().getMimeTypeCount() > 0 ? c.getDescription().getMimeType(0) : "";
        if (i.getUri() == null || !type.startsWith("image/")) {
            return;
        }
        // 复制的人只把这张图交给了 shell，所以由 shell 来读
        java.io.File f = new java.io.File("/data/local/tmp/amor_clip.img");
        Process p = new ProcessBuilder("content", "read", "--uri", i.getUri().toString()).redirectOutput(f).start();
        p.waitFor();
        if (f.length() > 0) {
            say(key + "I " + type);
        } else {
            say("图没读出来");
        }
    }

    private static android.content.ClipboardManager clipboard() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        java.lang.reflect.Constructor<?> make = at.getDeclaredConstructor();
        make.setAccessible(true);
        Object me = make.newInstance();
        put(at, "sCurrentActivityThread", me, me);
        put(at, "mSystemThread", me, true);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try {
                java.lang.reflect.Constructor<?> cc = Class.forName("android.app.ConfigurationController").getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal"));
                cc.setAccessible(true);
                put(at, "mConfigurationController", me, cc.newInstance(me));
            } catch (Exception ignored) {
                // 有的系统没有这个，不影响
            }
        }
        android.content.Context sys = (android.content.Context) at.getDeclaredMethod("getSystemContext").invoke(me);
        android.content.Context as = new android.content.ContextWrapper(sys) {
            @Override
            public String getPackageName() {
                return "com.android.shell";
            }

            @Override
            public String getOpPackageName() {
                return "com.android.shell";
            }

            @Override
            public android.content.AttributionSource getAttributionSource() {
                return new android.content.AttributionSource.Builder(android.os.Process.SHELL_UID).setPackageName("com.android.shell").build();
            }

            @Override
            public int getDeviceId() {
                return 0;
            }

            @Override
            public android.content.Context getApplicationContext() {
                return this;
            }
        };
        Object m = sys.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        put(m.getClass(), "mContext", m, as);
        return (android.content.ClipboardManager) m;
    }

    private static void put(Class<?> c, String name, Object on, Object v) throws Exception {
        java.lang.reflect.Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        f.set(on, v);
    }

    /** 听吩咐。返回 true 是叫它退出。 */
    private static boolean serve(Socket ctl, int port, byte[] key) throws IOException {
        InputStream in = ctl.getInputStream();
        OutputStream out = ctl.getOutputStream();
        for (String line; (line = line(in)) != null;) {
            String[] p = line.split(" ");
            if (p[0].equals("quit")) {
                return true;
            }
            if (p[0].equals("open") && p.length == 3) {
                String id = p[1];
                String what = new String(Base64.decode(p[2], Base64.NO_WRAP), StandardCharsets.UTF_8);
                new Thread(() -> {
                    try {
                        open(id, what, port, key);
                    } catch (Throwable e) {
                        String why = Base64.encodeToString(String.valueOf(e.getMessage()).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                        try {
                            synchronized (out) {
                                out.write(("fail " + id + " " + why + "\n").getBytes(StandardCharsets.UTF_8));
                                out.flush();
                            }
                        } catch (IOException ignored) {
                            // 控制口断了，外面会重连
                        }
                    }
                }).start();
            }
        }
        return false;
    }

    private static void open(String id, String what, int port, byte[] key) throws Exception {
        if (what.startsWith("shell:")) {
            Process p = new ProcessBuilder("sh", "-c", what.substring(6)).redirectErrorStream(true).start();
            try (Socket s = join(port, key, "data:" + id)) {
                link(p.getInputStream(), s.getOutputStream(), s.getInputStream(), p.getOutputStream(), p::destroy);
            } finally {
                p.destroy();
            }
        } else if (what.startsWith("localabstract:")) {
            try (LocalSocket l = new LocalSocket()) {
                l.connect(new LocalSocketAddress(what.substring(14), LocalSocketAddress.Namespace.ABSTRACT));
                try (Socket s = join(port, key, "data:" + id)) {
                    link(l.getInputStream(), s.getOutputStream(), s.getInputStream(), l.getOutputStream(), () -> {
                        try {
                            l.shutdownInput();
                            l.shutdownOutput();
                        } catch (IOException ignored) {
                            // 已经关了
                        }
                    });
                }
            }
        } else {
            throw new IOException("unknown: " + what);
        }
    }

    /** 两头对着倒：本地这头读完就结束；对面断了就 [stop] 掉本地这头。 */
    private static void link(InputStream from, OutputStream to, InputStream back, OutputStream into, Runnable stop) {
        Thread t = new Thread(() -> {
            pump(back, into);
            stop.run();
        });
        t.setDaemon(true);
        t.start();
        pump(from, to);
    }

    private static void pump(InputStream in, OutputStream out) {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        } catch (RuntimeException ignored) {
            // 不让提就照常跑
        }
        byte[] b = new byte[64 * 1024];
        try {
            for (int n; (n = in.read(b)) >= 0;) {
                out.write(b, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {
            // 一头断了
        }
    }

    /** 连本机的 Amor，互相验口令：端口可能被别的 App 占了，不能白给它 shell。 */
    private static Socket join(int port, byte[] key, String kind) throws Exception {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), port), 3000);
            s.setTcpNoDelay(true);
            s.setSoTimeout(5000);
            String mine = nonce();
            OutputStream out = s.getOutputStream();
            out.write((HELLO + " " + kind + " " + mine + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            String r = line(s.getInputStream());
            String[] p = r == null ? new String[0] : r.split(" ");
            if (p.length != 2 || !same(p[0], sign(key, "host" + kind + mine))) {
                throw new IOException("not Amor");
            }
            out.write((sign(key, "shell" + kind + p[1]) + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            s.setSoTimeout(0);
            return s;
        } catch (Exception e) {
            close(s);
            throw e;
        }
    }

    static String nonce() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return hex(b);
    }

    static String sign(byte[] key, String text) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        return hex(m.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    }

    static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) {
            s.append(String.format("%02x", x));
        }
        return s.toString();
    }

    static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) >= 0;) {
            if (c == '\n') {
                return b.toString("UTF-8");
            }
            if (b.size() > 64 * 1024) {
                return null;
            }
            b.write(c);
        }
        return null;
    }

    private static void close(Closeable c) {
        try {
            c.close();
        } catch (IOException ignored) {
            // 本来就要扔
        }
    }

    private static boolean installed() {
        try {
            Process p = new ProcessBuilder("pm", "path", "com.fuguang.lueying").redirectErrorStream(true).start();
            boolean yes = p.getInputStream().read() == 'p';
            p.destroy();
            return yes;
        } catch (IOException e) {
            return true;
        }
    }

    private DuoShell() {
    }
}
