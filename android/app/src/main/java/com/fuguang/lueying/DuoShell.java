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
        if (args[0].equals("eye")) {
            eye();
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
     * 读 input_focus 的 logcat。它不会跟着我们退（我们被杀、口子断了它都还在，越攒越多），
     * 所以旁边留一个 cat 守着我们递过去的管道：我们一没，管道就断，它把 logcat 带走。
     */
    private static Process focusLog(String tags) throws IOException {
        return new ProcessBuilder("sh", "-c", "exec 3<&0; (cat <&3; kill $$) >/dev/null 2>&1 & exec logcat -b events -v raw -T 1 -s " + tags + " 3<&-").redirectErrorStream(true).start();
    }

    /**
     * 焦点每换一次窗口，系统往 events 日志里记一行 input_focus。等着读，不轮询。
     * 控制中心单独一个窗口就只管它；没见过这个窗口的机器上，控制中心可能画在通知栏那个窗口里，就通知栏收起也重藏。
     */
    private static void watch(java.util.concurrent.ScheduledExecutorService hand, Runnable again) throws IOException {
        Process p = focusLog("input_focus");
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

    // ---- 桌面沙眼 ----

    private static volatile boolean atHome;
    private static volatile boolean awake = true;
    /** 别的应用里也听手指；被下拉、锁屏盖着，键盘开着时都不听。 */
    private static volatile boolean everywhere;
    private static volatile boolean covered;
    /** Amor 的浮窗说键盘开着。 */
    private static volatile boolean typing;
    /** 自己问系统，键盘开着。 */
    private static volatile boolean keys;

    /**
     * 桌面沙眼（DeskEye）看手指用。单独一个进程，Amor 那头一断就退。
     * 只有最前面是桌面、屏幕亮着时才打开触摸屏来读，离开桌面马上关掉：锁屏、打字、输密码时根本没开着。
     * 只往 Amor 送手指在屏幕哪儿（横竖各一万分之几），不写日志、不存。读是旁听，不拦手指。没人碰就睡着等，不轮询。
     * 往外说：「ok 几块屏 桌面」接上了；「h 1」「h 0」桌面在不在最前面；「d 横 竖」按下，「m 横 竖」挪动，「u」松开；「no 原因」。
     * 往里听：「1」亮屏，「0」熄屏。
     */
    private static void eye() throws Exception {
        String home = "";
        for (String l : tell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME").split("\n")) {
            if (l.indexOf('/') > 0 && l.indexOf(' ') < 0) {
                home = l.substring(0, l.indexOf('/')).trim();
            }
        }
        java.util.List<Pad> pads = pads(tell("timeout 5 getevent -p 2>/dev/null"));
        java.io.FileDescriptor[] bell = android.system.Os.pipe();
        say("ok " + pads.size() + " " + home);
        door = bell[1];
        front(home, bell[1]);
        Thread ear = new Thread(() -> {
            try {
                for (int c; (c = System.in.read()) >= 0;) {
                    if (c == '0' || c == '1') {
                        awake = c == '1';
                        if (awake) {
                            look(300, true);
                        }
                        ring(bell[1]);
                    } else if (c == 'a' || c == 'b') {
                        everywhere = c == 'a';
                        ring(bell[1]);
                    } else if (c == 'k' || c == 'K') {
                        typing = c == 'k';
                        ring(bell[1]);
                    }
                }
            } catch (IOException ignored) {
                // 那头断了
            }
            System.exit(0);
        });
        ear.setDaemon(true);
        ear.start();

        boolean on = false;
        byte[] buf = new byte[24 * 64];
        while (true) {
            boolean want = awake && !typing && !keys && (atHome || everywhere && said == 0 && !covered);
            if (want != on) {
                on = want;
                for (Pad p : pads) {
                    if (on) {
                        p.open();
                    } else {
                        p.close();
                    }
                }
            }
            java.util.List<Pad> live = new java.util.ArrayList<>();
            for (Pad p : pads) {
                if (p.fd != null) {
                    live.add(p);
                }
            }
            android.system.StructPollfd[] w = new android.system.StructPollfd[live.size() + 1];
            for (int i = 0; i < w.length; i++) {
                w[i] = new android.system.StructPollfd();
                w[i].fd = i == 0 ? bell[0] : live.get(i - 1).fd;
                w[i].events = (short) android.system.OsConstants.POLLIN;
            }
            try {
                android.system.Os.poll(w, -1);
                if (w[0].revents != 0) {
                    android.system.Os.read(bell[0], buf, 0, buf.length);
                    continue;
                }
                for (int i = 1; i < w.length; i++) {
                    if ((w[i].revents & android.system.OsConstants.POLLIN) != 0) {
                        live.get(i - 1).read(buf, android.system.Os.read(w[i].fd, buf, 0, buf.length));
                    } else if (w[i].revents != 0) {
                        live.get(i - 1).close();
                    }
                }
            } catch (android.system.ErrnoException e) {
                if (e.errno != android.system.OsConstants.EINTR) {
                    say("no 读着断了：" + e.getMessage());
                    Thread.sleep(1000);
                    for (Pad p : pads) {
                        p.close();
                    }
                    on = false;
                }
            }
        }
    }

    private static void ring(java.io.FileDescriptor to) {
        try {
            android.system.Os.write(to, new byte[] {1}, 0, 1);
        } catch (Exception ignored) {
            // 正在退
        }
    }

    /** 盯着最前面是不是桌面：同 [watch]，读 events 日志里的 input_focus，焦点换了才有一行。 */
    private static void front(String home, java.io.FileDescriptor bell) {
        Thread t = new Thread(() -> {
            boolean[] heard = {false};
            Thread first = new Thread(() -> {
                try {
                    Thread.sleep(400);
                    // 刚接上时还没有新的一行，自己问一次现在是谁
                    String s = tell("dumpsys window displays | grep -m 1 mCurrentFocus");
                    if (!heard[0]) {
                        at(s.contains(" " + home + "/"), false, bell);
                    }
                } catch (Exception ignored) {
                    // 等下一次焦点变化
                }
            });
            first.setDaemon(true);
            first.start();
            while (true) {
                try {
                    Process p = focusLog("input_focus notification_enqueue");
                    try (InputStream in = p.getInputStream()) {
                        for (String l; (l = line(in)) != null;) {
                            int i = l.indexOf("Focus entering ");
                            if (i < 0) {
                                if (awake && !covered && fresh(l, home)) {
                                    say("n");
                                }
                                continue;
                            }
                            heard[0] = true;
                            String who = l.substring(i + 15).replaceFirst("^\\S+ ", "");
                            at(who.startsWith(home + "/"), !who.contains("/"), bell);
                        }
                    } finally {
                        p.destroy();
                    }
                    Thread.sleep(5000);
                } catch (Exception e) {
                    say("no 看不到最前面是谁：" + e.getMessage());
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static int said = -1;

    /**
     * 是不是刚来的一条通知：「[uid,pid,包名,id,tag,用户,Notification(… flags=…),0,1]」，括号后面那个 0 是新来的，1 是改旧的（老系统没有最后一项）。
     * 常驻的、一组里当头的、桌面和系统自己的都不算。只回「来了」，包名、内容都不往外说。
     */
    private static boolean fresh(String l, String home) {
        if (!l.matches("^\\[?\\d+,\\d+,.*\\),0(,\\d+)?\\]?$")) {
            return false;
        }
        String who = l.split(",", 4)[2];
        if (who.equals("android") || who.equals("com.android.systemui") || who.equals("com.fuguang.lueying") || who.equals(home)) {
            return false;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("flags=(\\S+)").matcher(l);
        if (!m.find()) {
            return true;
        }
        String f = m.group(1);
        if (f.startsWith("0x")) {
            // 常驻 0x2、前台服务 0x40、一组的头 0x200
            return (Long.parseLong(f.substring(2).replaceAll("[^0-9a-fA-F].*$", ""), 16) & 0x242) == 0;
        }
        return !f.contains("ONGOING") && !f.contains("FOREGROUND") && !f.contains("GROUP_SUMMARY");
    }

    /** 1 在桌面，2 被下拉、锁屏这类系统窗口盖住，0 去了别的应用。 */
    private static synchronized void at(boolean home, boolean cover, java.io.FileDescriptor bell) {
        atHome = home;
        covered = cover;
        ring(bell);
        int now = home ? 1 : cover ? 2 : 0;
        if (said != now) {
            said = now;
            tint = -1;
            say("h " + said);
            ring(bell);
        }
        if (now != 2) {
            look(300, true);
        }
    }

    private static final java.util.concurrent.ScheduledExecutorService eyes = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "tint");
        t.setDaemon(true);
        return t;
    });
    private static java.util.concurrent.ScheduledFuture<?> next;
    private static long looked;
    private static int tint = -1;
    private static int turn;

    private static java.io.FileDescriptor door;

    private static java.lang.reflect.Method ask;
    private static Object wm;
    private static boolean mute;

    /**
     * 键盘在不在屏幕上：1 在，0 不在，-1 这台手机问不出来（安卓 13 以前没有这个问法）。
     * 直接问窗口管理器，和 WindowMetrics 走同一个口，不要权限，快到每次按下都能先问一遍。
     */
    private static synchronized int board() {
        if (mute) {
            return -1;
        }
        try {
            Class<?> state = Class.forName("android.view.InsetsState");
            if (ask == null) {
                wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null);
                ask = Class.forName("android.view.IWindowManager").getMethod("getWindowInsets", int.class, android.os.IBinder.class, state);
            }
            Object now = state.getConstructor().newInstance();
            ask.invoke(wm, 0, null, now);
            Object ime = state.getMethod("peekSource", int.class).invoke(now, Class.forName("android.view.InsetsSource").getField("ID_IME").getInt(null));
            return ime != null && (boolean) ime.getClass().getMethod("isVisible").invoke(ime) ? 1 : 0;
        } catch (Throwable e) {
            mute = true;
            Throwable w = e.getCause() != null ? e.getCause() : e;
            say("键盘改用慢的看法：" + w);
            return -1;
        }
    }

    private static void keys(boolean up) {
        if (keys != up) {
            keys = up;
            say("k " + (up ? 1 : 0));
            ring(door);
        }
    }

    /**
     * 看一眼：键盘开没开，状态栏的字是不是黑的（黑的就是浅色页面）。换应用、点了一下之后各看两次；滑动之后五秒里最多一次。
     * 键盘开着时触摸屏已经关了，没有手指可等，隔一秒看一次它收没收。
     */
    private static synchronized void look(long wait, boolean twice) {
        if (next != null && !next.isDone()) {
            if (!twice) {
                return;
            }
            next.cancel(false);
        }
        int mine = ++turn;
        next = eyes.schedule(() -> {
            if (said == 2 || !awake) {
                return;
            }
            try {
                int up = board();
                long t = android.os.SystemClock.uptimeMillis();
                // 颜色要跑一遍 dumpsys，慢，刚换应用或者隔了五秒才看
                if (up < 0 || said == 0 && (tint < 0 || t - looked > 5000)) {
                    looked = t;
                    String s = tell("dumpsys window displays | grep -E 'AppearanceRegion|mLastAppearance=|type=ime'");
                    if (up < 0) {
                        up = 0;
                        for (String l : s.split("\n")) {
                            up |= l.contains("type=ime") && l.contains("visible=true") ? 1 : 0;
                        }
                    }
                    int now = s.contains("LIGHT_STATUS_BARS") ? 1 : 0;
                    if (now != tint) {
                        tint = now;
                        say("c " + now);
                    }
                }
                keys(up == 1);
            } catch (Exception ignored) {
                // 下次再看
            }
            if (twice) {
                again(mine, 500);
            } else if (keys) {
                again(mine, mute ? 2000 : 1000);
            }
        }, wait, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private static synchronized void again(int mine, long wait) {
        // 这中间又有人叫过，那一次会接着看
        if (mine == turn) {
            next = null;
            look(wait, false);
        }
    }

    /** 手指抬起来了：点一下可能点进了输入框，滑动只可能换了页面。 */
    private static void settle(boolean tap) {
        if (said == 2) {
            return;
        }
        if (tap) {
            look(200, true);
        } else if (android.os.SystemClock.uptimeMillis() - looked > 5000) {
            look(900, false);
        }
    }

    private static String tell(String cmd) throws Exception {
        Process p = new ProcessBuilder("sh", "-c", cmd).start();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] x = new byte[8192];
        try (InputStream in = p.getInputStream()) {
            for (int n; (n = in.read(x)) >= 0;) {
                b.write(x, 0, n);
            }
        }
        p.waitFor();
        return b.toString("UTF-8");
    }

    /** 从 getevent -p 里挑出触摸屏：报多点坐标、又是直接贴在屏幕上的。折叠屏里外两块都要。 */
    private static java.util.List<Pad> pads(String all) {
        java.util.List<Pad> touch = new java.util.ArrayList<>();
        java.util.List<Pad> rest = new java.util.ArrayList<>();
        for (String s : all.split("add device ")) {
            java.util.regex.Matcher path = java.util.regex.Pattern.compile("(/dev/input/event\\d+)").matcher(s);
            int[] x = range(s, "0035");
            int[] y = range(s, "0036");
            if (path.find() && x != null && y != null) {
                (s.contains("INPUT_PROP_DIRECT") ? touch : rest).add(new Pad(path.group(1), x, y));
            }
        }
        return touch.isEmpty() ? rest : touch;
    }

    private static int[] range(String s, String code) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b" + code + "\\s*: value -?\\d+, min (-?\\d+), max (-?\\d+)").matcher(s);
        if (!m.find()) {
            return null;
        }
        int a = Integer.parseInt(m.group(1));
        int b = Integer.parseInt(m.group(2));
        return b > a ? new int[] {a, b} : null;
    }

    /** 一块触摸屏。多点按内核的「槽」报，跟着最先按下的那根。 */
    private static final class Pad {
        final String path;
        final int[] rx;
        final int[] ry;
        final int[] x = new int[32];
        final int[] y = new int[32];
        final boolean[] on = new boolean[32];
        java.io.FileDescriptor fd;
        int slot;
        int now = -1;
        int lastX = -1;
        int lastY = -1;
        long sent;
        int fromX;
        int fromY;
        boolean tap;
        boolean asked;
        boolean told;

        Pad(String path, int[] rx, int[] ry) {
            this.path = path;
            this.rx = rx;
            this.ry = ry;
        }

        void open() {
            java.util.Arrays.fill(x, Integer.MIN_VALUE);
            java.util.Arrays.fill(y, Integer.MIN_VALUE);
            java.util.Arrays.fill(on, false);
            slot = 0;
            now = -1;
            asked = false;
            try {
                fd = android.system.Os.open(path, android.system.OsConstants.O_RDONLY | android.system.OsConstants.O_CLOEXEC, 0);
            } catch (android.system.ErrnoException e) {
                fd = null;
                if (!told) {
                    told = true;
                    say("no 打不开触摸屏：" + e.getMessage());
                }
            }
        }

        void close() {
            if (fd != null) {
                try {
                    android.system.Os.close(fd);
                } catch (android.system.ErrnoException ignored) {
                    // 已经关了
                }
                fd = null;
            }
            if (now >= 0) {
                now = -1;
                say("u");
            }
        }

        /** 内核的 input_event：时间（64 位系统 16 字节，32 位 8 字节）、类型、编号、值。 */
        void read(byte[] b, int n) {
            int head = android.os.Process.is64Bit() ? 16 : 8;
            java.nio.ByteBuffer q = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.nativeOrder());
            for (int i = 0; i + head + 8 <= n; i += head + 8) {
                int type = q.getShort(i + head) & 0xffff;
                int code = q.getShort(i + head + 2) & 0xffff;
                int v = q.getInt(i + head + 4);
                if (type == 3 && code == 0x2f) {
                    slot = Math.max(0, Math.min(31, v));
                } else if (type == 3 && code == 0x39) {
                    on[slot] = v >= 0;
                } else if (type == 3 && code == 0x35) {
                    x[slot] = v;
                } else if (type == 3 && code == 0x36) {
                    y[slot] = v;
                } else if (type == 1 && code == 0x14a && v == 0 || type == 0 && code == 3) {
                    java.util.Arrays.fill(on, false);
                } else if (type == 0 && code == 0) {
                    report();
                }
            }
        }

        private void report() {
            boolean fresh = now < 0;
            if (fresh || !on[now]) {
                int k = -1;
                for (int i = 0; i < on.length && k < 0; i++) {
                    if (on[i]) {
                        k = i;
                    }
                }
                if (k < 0) {
                    if (!fresh || asked) {
                        if (!fresh) {
                            say("u");
                        }
                        asked = false;
                        settle(fresh || tap);
                    }
                    now = -1;
                    return;
                }
                // 按下先问键盘在不在，在就一个字都不往外说，马上关掉。要排在认坐标前面：和上次按在同一列时内核不重报那个数
                if (!asked) {
                    asked = true;
                    if (board() == 1) {
                        java.util.Arrays.fill(on, false);
                        now = -1;
                        keys(true);
                        look(1000, true);
                        return;
                    }
                }
                if (x[k] == Integer.MIN_VALUE || y[k] == Integer.MIN_VALUE) {
                    return;
                }
                now = k;
            }
            int px = (int) ((x[now] - rx[0]) * 10000L / (rx[1] - rx[0]));
            int py = (int) ((y[now] - ry[0]) * 10000L / (ry[1] - ry[0]));
            long t = android.os.SystemClock.uptimeMillis();
            // 触摸屏一秒能报三百次，屏幕一帧只画一次，够用就行
            if (fresh) {
                fromX = px;
                fromY = py;
                tap = true;
            } else if (Math.abs(px - fromX) > 300 || Math.abs(py - fromY) > 300) {
                tap = false;
            }
            if (fresh || (px != lastX || py != lastY) && t - sent >= 7) {
                lastX = px;
                lastY = py;
                sent = t;
                say((fresh ? "d " : "m ") + px + " " + py);
            }
        }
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
