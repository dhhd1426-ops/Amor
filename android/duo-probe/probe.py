"""双机互联：在模拟器里当一回「小米」，反复走「上滑看最近任务，点卡片回应用」，看画面和回话停没停。
用法：probe.py <安装包>。结果写到 /tmp/tr/report.txt，画面写到 /tmp/tr/v.h264。"""
import base64, json, os, re, socket, ssl, struct, subprocess, sys, threading, time

P = "com.fuguang.lueying"
OUT = "/tmp/tr"
os.makedirs(OUT, exist_ok=True)
rep = open(OUT + "/report.txt", "w")


def say(*a):
    s = time.strftime("%H:%M:%S ") + " ".join(str(x) for x in a)
    print(s, flush=True); rep.write(s + "\n"); rep.flush()


def sh(c, t=40):
    try:
        return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=t, errors="replace").stdout.strip()
    except subprocess.TimeoutExpired:
        return "(命令超时)"


def adb(*a): return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace").stdout.strip()


def read(s, n):
    b = b""
    while len(b) < n:
        d = s.recv(n - len(b))
        if not d: raise EOFError
        b += d
    return b


class Phone:
    def __init__(self, port, tok):
        self.port, self.tok = port, tok
        self.pong = self.frame = self.last = 0.0; self.rtt = []; self.n = 0; self.dead = ""; self.gap = 0.0; self.drop = 0.0
        self.cmd = self.dial({"k": "open", "w": 1080, "h": 2400, "dpi": 480, "hevc": False})
        r = json.loads(self.line(self.cmd)); say("open:", r)
        self.sid = r["sid"]
        self.ctl = self.dial({"k": "c", "sid": self.sid}); self.v = self.dial({"k": "v", "sid": self.sid}); self.a = self.dial({"k": "a", "sid": self.sid})
        for f in (self.words, self.video, self.audio, self.ask): threading.Thread(target=self.run, args=(f,), daemon=True).start()

    def dial(self, o):
        c = ssl.create_default_context(); c.check_hostname = False; c.verify_mode = ssl.CERT_NONE
        s = c.wrap_socket(socket.create_connection(("127.0.0.1", self.port), 20)); s.settimeout(60)
        s.sendall((json.dumps({**o, "t": self.tok}) + "\n").encode()); return s

    def line(self, s):
        b = b""
        while not b.endswith(b"\n"): b += read(s, 1)
        return b.decode()

    def run(self, f):
        try: f()
        except Exception as e:
            if not self.dead: self.dead = f"{f.__name__}: {e!r}"; say("断了", self.dead)

    def ask(self):
        while not self.dead: self.last = time.time(); self.cmd.sendall(b"ping\n"); time.sleep(.5)

    def words(self):
        while True:
            t = self.line(self.cmd).strip()
            if t == "pong":
                now = time.time()
                if self.pong: self.gap = max(self.gap, now - self.pong)
                self.pong = now

    def video(self):
        read(self.v, 4); f = open(OUT + "/v.h264", "wb")
        while True:
            h = read(self.v, 12)
            if h[0] & 0x80: say("尺寸", struct.unpack(">II", h[4:])); continue
            f.write(read(self.v, struct.unpack(">I", h[8:])[0])); f.flush(); self.n += 1
            now = time.time()
            if self.frame: self.drop = max(self.drop, now - self.frame)
            self.frame = now

    def audio(self):
        self.a.settimeout(None)   # 没声的时候本来就不发
        while True: read(self.a, 1024)

    def tell(self, s): self.cmd.sendall((s + "\n").encode())

    def tap(self, x, y, up=.08):
        for act in (0, 1):
            self.ctl.sendall(struct.pack(">BBqiihhHii", 2, act, 1, x, y, 1080, 2400, 0 if act else 65535, 0, 0)); time.sleep(up)


def adj():
    pid = sh(f"pidof {P}").split(" ")[0]
    t = sh(f"cat /proc/{pid}/oom_score_adj; dumpsys activity processes {P} | grep -oE 'curProcState=[0-9]+|setProcState=[0-9]+|isFrozen=[a-z]+|frozen=[a-z]+' | sort -u | head -5")
    return pid + " adj " + t.replace("\n", " ")


def top(vd):
    return " | ".join(re.findall(r"ResumedActivity[:=].*?u0 (\S+)", sh("dumpsys activity activities | grep -E 'ResumedActivity'")))


adb("root"); time.sleep(3); adb("wait-for-device")
def ready():
    """刚开机的模拟器很忙：等桌面出来、装得上包，再歇一会儿。"""
    for _ in range(60):
        if sh("getprop sys.boot_completed") == "1" and "package:" in sh("pm path android") and "Launcher" in sh("dumpsys activity activities | grep ResumedActivity"): break
        time.sleep(2)
    time.sleep(20)


ready()
say("系统", sh("getprop ro.build.version.release"), sh("getprop ro.build.version.sdk"))
say("安装", adb("install", "-r", "-g", sys.argv[1])[-60:])
D = f"/data/data/{P}"
PAGES = True   # 只看配对页；改成 False 连着走一遍最近任务
pics = []
if not PAGES:
    sh(f"am start -n {P}/.MainActivity"); time.sleep(20)
    sh(f"am force-stop {P}")
    xml = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"role\">host</string><boolean name=\"awake\" value=\"true\"/><boolean name=\"granted\" value=\"true\"/></map>"
    open("/tmp/duo.xml", "w").write(xml); adb("push", "/tmp/duo.xml", "/data/local/tmp/duo.xml")
    say(sh(f"mkdir -p {D}/shared_prefs; cp /data/local/tmp/duo.xml {D}/shared_prefs/duo.xml; O=$(stat -c %u:%g {D}); chown $O {D}/shared_prefs {D}/shared_prefs/duo.xml; restorecon -R {D}/shared_prefs; ls -lZ {D}/shared_prefs/duo.xml"))
    adb("unroot"); time.sleep(4); adb("wait-for-device")   # 授权进程要以 shell 身份跑
    sh(f"am start -n {P}/.MainActivity"); time.sleep(8); sh("input keyevent 3"); time.sleep(2)


    def join():
        t = sh(f"content call --uri content://{P}.duo --method join --arg eA")
        m = re.search(r"\bd=([\w-]+)", t)
        if not m: say("问不到", t[:300]); return {}
        return json.loads(base64.urlsafe_b64decode(m[1] + "=" * (-len(m[1]) % 4)))


    r = {}
    for _ in range(12):
        r = join()
        if r.get("boot") or "code" in r: break
        time.sleep(6)
    if r.get("boot"): say("拉起授权进程", sh(r["boot"])); time.sleep(6); r = join()
    if "code" not in r: say("没拿到码", r); say(sh("logcat -d | grep -iE 'lueying|AndroidRuntime' | tail -30")); sys.exit(0)
    code = json.loads(r["code"]); port = code["port"]
    adb("forward", f"tcp:{port}", f"tcp:{port}")
    f = Phone(port, code["t"]); time.sleep(5)
    vd = re.findall(r"virtual:|mDisplayId=(\d+)", sh("dumpsys display | grep -E 'mDisplayId='")); vd = max(int(x) for x in vd if x)
    say("虚拟屏", vd, "连上后", adj())
    apps = []
    for p in ("com.android.settings", "com.google.android.deskclock", "com.android.chrome", "com.google.android.apps.messaging", "com.google.android.contacts", "com.google.android.apps.photos"):
        c = sh(f"cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {p}").splitlines()[-1:]
        if c and "/" in c[0]: apps.append(c[0])
    say("应用", apps)
    for c in apps[:4]: sh(f"am start --display {vd} -n {c}"); time.sleep(4)
    say("开完应用", top(vd), adj())
    def turn(i, x):
        """走一遍：最近任务，点第 x 处的卡片，看后面 12 秒。"""
        f.tell("recents"); time.sleep(3)
        a = top(vd); b = adj(); f.gap = f.drop = 0.0; n = f.n
        f.tap(x, 1110); seen = []
        for _ in range(6): time.sleep(.4); seen.append(adj().split("adj ")[-1])
        time.sleep(8)
        say(f"第{i}遍 最近任务时[{a}] {b} -> 点后[{top(vd)}] {adj()} 期间最高{max(int(x.split()[0]) for x in seen if x.split() and x.split()[0].lstrip('-').isdigit())} 新帧{f.n - n} 画面最长停{f.drop:.1f}s 回话最长隔{f.gap:.1f}s 离上次回话{time.time() - f.pong:.1f}s {f.dead}")


    for i in range(1, 4):
        if f.dead: break
        turn(i, 950 if i % 2 else 450)
    sh("input keyevent 223"); time.sleep(3); say("主屏关了", sh("dumpsys power | grep mWakefulness="))
    for i in range(4, 6):
        if f.dead: break
        turn(i, 950 if i % 2 else 450)
    say("---- 记录 ----\n" + sh(f"run-as {P} cat files/duo-log.txt")[-3500:])
    say("---- 退出 ----\n" + sh(f"dumpsys activity exit-info {P} | grep -E 'timestamp|reason|description' | head -20"))
    say("---- 日志 ----\n" + sh("logcat -d | grep -E 'FATAL|ANR in|AndroidRuntime|scrcpy|am_kill|am_anr|am_proc_died|reez.*lueying' | tail -40")[-3500:])


# ---- 配对页长什么样：拿一个假主机在网关上答话 ----
def shot(n): sh(f"screencap -p /sdcard/{n}.png"); adb("pull", f"/sdcard/{n}.png", f"{OUT}/{n}.png"); pics.append(n)


def hit(t, tries=6):
    for _ in range(tries):
        sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml")
        m = re.search(r'(?:text|content-desc)="' + t + r'[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if m:
            a = [int(v) for v in m.groups()]; sh(f"input tap {(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}"); time.sleep(1.5); return True
        time.sleep(1)
    say("没找到", t, sorted(set(re.findall(r'(?:text|content-desc)="([^"]+)"', x)))[:40]); shot(f"x{len(pics)}-{len(t)}"); return False


def page():
    # 工作流编的包一打开就停在双机互联页；主机、遥控两种都看标题
    for _ in range(8):
        sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml")
        if re.search('当主机|主机|遥控', x): return True
        time.sleep(2)
    shot(f"x{len(pics)}"); return False


def fake():
    c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain("/tmp/f.pem")
    s = socket.create_server(("0.0.0.0", 47510))
    while True:
        try:
            k = c.wrap_socket(s.accept()[0], server_side=True); k.settimeout(5); r = json.loads(k.recv(4096))
            if r["k"] == "who": k.sendall((json.dumps({"n": "Galaxy Z Fold8", "b": "三星"}) + "\n").encode())
            k.close()
        except Exception as e: say("假主机", e)


sh(f"am force-stop {P}; am force-stop com.google.android.apps.messaging"); adb("forward", "--remove-all")
sh("wm size 1080x2340; wm density 432")
adb("root"); time.sleep(3); adb("wait-for-device"); sh(f"rm -f {D}/shared_prefs/duo.xml")
sh("input keyevent 224; wm dismiss-keyguard; svc wifi enable; settings put system accelerometer_rotation 0"); sh(f"am start -n {P}/.MainActivity"); time.sleep(14)
shot("0-start")
if page():
    time.sleep(1); shot("2-pick"); hit("当主机"); time.sleep(6); shot("3-code"); sh(f"am force-stop {P}; rm -f {D}/shared_prefs/duo.xml; am start -n {P}/.MainActivity"); time.sleep(8); page()
    hit("当遥控"); time.sleep(2); shot("4-find")
    subprocess.run("openssl req -x509 -newkey rsa:2048 -nodes -keyout /tmp/k.pem -out /tmp/c.pem -days 2 -subj /CN=x 2>/dev/null; cat /tmp/k.pem /tmp/c.pem > /tmp/f.pem", shell=True)
    threading.Thread(target=fake, daemon=True).start(); time.sleep(14); shot("5-pin")
    sh("input text 482"); time.sleep(.7); shot("6-half"); sh("input text 913"); time.sleep(3); shot("7-bad")
    sh(f"am force-stop {P}")
    for n, role, extra in (("8-host-wire", "host", '<boolean name="awake" value="true"/>'), ("9-screen-wire", "screen", '<boolean name="need" value="true"/><string name="code">{}</string>')):
        open("/tmp/duo.xml", "w").write(f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"role\">{role}</string><string name=\"peer\">Xiaomi 17 Ultra</string>{extra}</map>"); adb("push", "/tmp/duo.xml", "/data/local/tmp/duo.xml")
        sh(f"am force-stop {P}; pkill -f [D]uoShell; pkill amor_shell; cp /data/local/tmp/duo.xml {D}/shared_prefs/duo.xml; chown $(stat -c %u:%g {D}) {D}/shared_prefs/duo.xml; restorecon -R {D}/shared_prefs; am start -n {P}/.MainActivity"); time.sleep(7)
        if page(): time.sleep(10); shot(n)
        if role == "host" and hit("没有线", 2): time.sleep(1); shot("8b-nowire")
say("界面日志", sh("logcat -d | grep -A12 'FATAL EXCEPTION' | tail -30")[-1500:])

# 图放进日志里带出来：缩小，转成文字
from PIL import Image
import io
for n in pics:
    try:
        i = Image.open(f"{OUT}/{n}.png").convert("RGB"); i.thumbnail((540, 1200)); b = io.BytesIO(); i.save(b, "JPEG", quality=62); t = base64.b64encode(b.getvalue()).decode()
        for k in range(0, len(t), 4000): print(f"PIC {n} {t[k:k + 4000]}", flush=True)
    except Exception as e: say("图没出来", n, e)
