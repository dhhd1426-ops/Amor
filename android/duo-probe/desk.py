"""双机互联：桌面、传视频（模拟器当三星，脚本当小米），再反过来看全屏、锁、信号电量、传视频的卡片（模拟器当小米，脚本当三星）。
用法：desk.py <安装包>。结果写到 /tmp/tr/report.txt，截图转成文字打在日志里。"""
import base64, hashlib, io, json, os, re, socket, ssl, struct, subprocess, sys, threading, time
from PIL import Image

P = "com.fuguang.lueying"; D = f"/data/data/{P}"; OUT = "/tmp/tr"
os.makedirs(OUT, exist_ok=True); rep = open(OUT + "/report.txt", "w")


def say(*a):
    s = time.strftime("%H:%M:%S ") + " ".join(str(x) for x in a); print(s, flush=True); rep.write(s + "\n"); rep.flush()


def sh(c, t=60):
    try: return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=t, errors="replace").stdout.strip()
    except subprocess.TimeoutExpired: return "(命令超时)"


def adb(*a): return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace").stdout.strip()


def pic(n, i):
    i = i.convert("RGB"); i.thumbnail((540, 1200)); b = io.BytesIO(); i.save(b, "JPEG", quality=66); t = base64.b64encode(b.getvalue()).decode()
    for k in range(0, len(t), 4000): print(f"PIC {n} {t[k:k + 4000]}", flush=True)


def shot(n):
    r = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    try: pic(n, Image.open(io.BytesIO(r)))
    except Exception as e: say("图没出来", n, e)


def read(s, n):
    b = b""
    while len(b) < n:
        d = s.recv(n - len(b))
        if not d: raise EOFError
        b += d
    return b


def line(s):
    b = b""
    while not b.endswith(b"\n"): b += read(s, 1)
    return b.decode().strip()


def prefs(x):
    open("/tmp/duo.xml", "w").write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>" + x + "</map>"); adb("push", "/tmp/duo.xml", "/data/local/tmp/duo.xml")
    sh(f"mkdir -p {D}/shared_prefs; cp /data/local/tmp/duo.xml {D}/shared_prefs/duo.xml; O=$(stat -c %u:%g {D}); chown $O {D}/shared_prefs {D}/shared_prefs/duo.xml; restorecon -R {D}/shared_prefs")


def root(v): adb("root" if v else "unroot"); time.sleep(4); adb("wait-for-device")
def crash(): return sh("logcat -d | grep -A14 'FATAL EXCEPTION' | tail -40")[-2500:]


W, H = 1080, 2256


class Mi:
    """当小米：连上三星，收画面，发手指。"""
    def __init__(self, port, tok):
        self.port, self.tok = port, tok; self.sam = ""; self.n = 0; self.got = []; self.keep = True; self.wide = open(OUT + "/wide.raw", "wb"); self.size = (W, H); self.raw = open(OUT + "/v.raw", "wb"); self.es = open(OUT + "/v.h264", "wb")
        self.cmd = self.dial({"k": "open", "w": W, "h": H, "dpi": 420, "hevc": False}); r = json.loads(line(self.cmd)); say("open", r); self.sid = r["sid"]
        self.ctl = self.dial({"k": "c", "sid": self.sid}); self.v = self.dial({"k": "v", "sid": self.sid})
        for f in (self.words, self.video, self.ask): threading.Thread(target=self.run, args=(f,), daemon=True).start()

    def run(self, f):
        try: f()
        except Exception as e: say("停了", f.__name__, repr(e))

    def dial(self, o):
        c = ssl.create_default_context(); c.check_hostname = False; c.verify_mode = ssl.CERT_NONE
        s = c.wrap_socket(socket.create_connection(("127.0.0.1", self.port), 20)); s.settimeout(60); s.sendall((json.dumps({**o, "t": self.tok}) + "\n").encode()); return s

    def ask(self):
        while True: self.cmd.sendall(b"ping\n"); time.sleep(1)

    def words(self):
        while True:
            t = line(self.cmd)
            if t.startswith("clock "): say("对表", t)
            if t.startswith("sam ") and t != self.sam: self.sam = t; say("状态", t)

    def video(self):
        self.raw.write(read(self.v, 4))
        while True:
            h = read(self.v, 12)
            if h[0] & 0x80:
                self.size = struct.unpack(">II", h[4:]); say("画面大小", self.size); self.es = open(OUT + "/v.h264", "wb")
                (self.raw if self.keep else self.wide).write(h)
                continue
            b = read(self.v, struct.unpack(">I", h[8:])[0])
            self.got.append((time.monotonic(), int.from_bytes(h[:8], "big") & ((1 << 61) - 1)))
            (self.raw if self.keep else self.wide).write(h + b)
            self.es.write(b); self.es.flush(); self.raw.flush(); self.n += 1

    def tell(self, s): self.cmd.sendall((s + "\n").encode())
    def at(self, act, x, y): self.ctl.sendall(struct.pack(">BBqiihhHii", 2, act, 1, int(x), int(y), W, H, 0 if act == 1 else 65535, 0, 0))
    def tap(self, x, y, hold=.08): self.at(0, x, y); time.sleep(hold); self.at(1, x, y)
    def drag(self, pts, hold=0.0, wait=0.0, step=.016):
        self.at(0, *pts[0]); time.sleep(hold)
        for (a, b), (c, d) in zip(pts, pts[1:]):
            for k in range(1, 13): self.at(2, a + (c - a) * k / 12, b + (d - b) * k / 12); time.sleep(step)
            time.sleep(wait)
        self.at(1, *pts[-1])

    def look(self, n):
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", OUT + "/v.h264", "-update", "1", "/tmp/last.png"], capture_output=True)
        try: pic(n, Image.open("/tmp/last.png"))
        except Exception as e: say("画面没解出来", n, e)

    def film(self, data, cut, vid, mime="video/mp4"):
        """传一个视频，传到 [cut] 处故意断一次，再接着传。"""
        for end in (cut, len(data)):
            s = self.dial({"k": "f", "sid": self.sid, "id": vid, "len": len(data), "mime": mime}); a = json.loads(line(s)); say("视频从哪接", a)
            if "at" not in a: return
            s.sendall(data[a["at"]:end])
            if end == len(data): say("视频传完", line(s))
            s.close(); time.sleep(2)


root(True)
for _ in range(60):
    if sh("getprop sys.boot_completed") == "1" and "package:" in sh("pm path android") and "Launcher" in sh("dumpsys activity activities | grep ResumedActivity"): break
    time.sleep(2)
time.sleep(20); say("安装", adb("install", "-r", "-g", sys.argv[1])[-60:])
subprocess.run("ffmpeg -v error -y -f lavfi -i testsrc2=s=720x1280:r=30 -f lavfi -i anoisesrc -t 12 -c:v libx264 -b:v 16M -minrate 16M -maxrate 16M -bufsize 8M -c:a aac -shortest /tmp/t.mp4", shell=True)
subprocess.run("ffmpeg -v error -y -f lavfi -i testsrc2=s=3000x4000 -frames:v 1 -q:v 2 /tmp/p.jpg", shell=True); photo = open("/tmp/p.jpg", "rb").read()
film = open("/tmp/t.mp4", "rb").read(); say("测试视频", len(film))

# ---- 模拟器当三星 ----
sh(f"am start -n {P}/.MainActivity"); time.sleep(20); sh(f"am force-stop {P}")
prefs('<string name="role">host</string><boolean name="awake" value="true"/><boolean name="granted" value="true"/><string name="desk-wx">' + json.dumps({"t": 3, "f": 1, "c": 2, "at": int(time.time() * 1000)}).replace('"', "&quot;") + '</string>')
root(False); sh(f"am start -n {P}/.MainActivity"); time.sleep(8); sh("input keyevent 3"); time.sleep(2)


def join():
    t = sh(f"content call --uri content://{P}.duo --method join --arg eA"); m = re.search(r"\bd=([\w-]+)", t)
    return json.loads(base64.urlsafe_b64decode(m[1] + "=" * (-len(m[1]) % 4))) if m else {}


r = {}
for _ in range(12):
    r = join()
    if r.get("boot") or "code" in r: break
    time.sleep(6)
if r.get("boot"): say("授权进程", sh(r["boot"])[-80:]); time.sleep(6); r = join()
if "code" not in r: say("没拿到码", r, crash()); sys.exit(0)
code = json.loads(r["code"]); adb("forward", f"tcp:{code['port']}", f"tcp:{code['port']}")
m = Mi(code["port"], code["t"]); time.sleep(12)
U = W * .1875; X = lambda c: W * .125 + U * c; ROWS = round((H - .675 * W) / U) + 1; ST = (H - W * .675) / (ROWS - 1); Y = lambda r: W * .242 + ST * r
m.look("a1-home")


def lag(n):
    """在设置页来回划十二下：每秒几帧、手指划开到收到下一帧隔多久、系统给应用的是不是假节拍。"""
    lags, gaps = [], []
    for k in range(12):
        a, b = (H * .7, H * .4) if k % 2 == 0 else (H * .4, H * .7); m.at(0, W * .5, a); time.sleep(.12); t0 = None; k0 = len(m.got)
        for i in range(1, 41):
            m.at(2, W * .5, a + (b - a) * i / 40)
            if i == 4: t0 = time.monotonic()
            time.sleep(.008)
        k1 = len(m.got); m.at(1, W * .5, b); g = m.got[k0:k1]; d = [x for x, _ in g if t0 and x > t0]
        if d: lags.append((d[0] - t0) * 1000)
        gaps += [(q[1] - p[1]) / 1000 for p, q in zip(g, g[1:])]; time.sleep(.9)
    fake = "synthetic" in sh("dumpsys SurfaceFlinger --events | grep -A1 'state='"); gaps.sort(); lags.sort()
    say("跟手", n, "假节拍" if fake else "真节拍", f"帧间隔中位 {gaps[len(gaps) // 2]:.1f} 毫秒，手指到收到画面中位 {lags[len(lags) // 2]:.0f} 毫秒，最长 {lags[-1]:.0f}，共 {len(gaps)} 帧" if gaps and lags else "没出帧")


vid = re.findall(r"id=(\d+)\)", sh(f"run-as {P} cat files/duo-log.txt"))[-1]
sh(f"am start --display {vid} -a android.settings.SETTINGS"); time.sleep(9)
m.ctl.sendall(b"\x0a\x01"); time.sleep(3); lag("主屏亮")
m.ctl.sendall(b"\x0a\x00"); time.sleep(3); lag("主屏关")
m.ctl.sendall(b"\x79\x01"); time.sleep(3); lag("主屏关，加空屏"); say("空屏", sh("dumpsys SurfaceFlinger --displays | grep -iE 'beat|powerMode=|optimizationPolicy=' | head -12")); m.ctl.sendall(b"\x79\x00"); time.sleep(2); say("空屏拆了", sh("dumpsys SurfaceFlinger --displays | grep -ic beat"))
sh("input keyevent 223"); time.sleep(4); lag("系统睡了"); m.ctl.sendall(b"\x79\x01"); time.sleep(3); lag("系统睡了，加空屏"); PW = "dumpsys SurfaceFlinger --displays | grep -oE '(powerMode|optimizationPolicy)=[^ ]+'"
m.ctl.sendall(b"\x79\x02"); time.sleep(3); say("第二招", sh(PW).split(), "主屏", sh("dumpsys power | grep mWakefulness=")); lag("系统睡了，第二招")
m.ctl.sendall(b"\x79\x00"); time.sleep(2); say("都还回去", sh(PW).split()); sh("input keyevent 224"); time.sleep(3); say("按亮以后", sh(PW).split())
sh(f"am start -n {P}/.MainActivity"); time.sleep(6); shot("a0-host"); sh("input keyevent 3")
m.tell("clock"); time.sleep(1); say("记录", sh(f"run-as {P} cat files/duo-log.txt")[-1500:]); m.tell("home"); time.sleep(3)
left = [(W * .85, H * .5), (W * .2, H * .5)]
m.drag(left); time.sleep(1.5); m.look("a2-page2")
m.tap(X(0), Y(0)); time.sleep(1.5); m.look("a3-folder")
m.tap(W * .5, H * .93); time.sleep(1.2); m.look("a4-shut")
m.drag([(W * .2, H * .5), (W * .85, H * .5)]); time.sleep(1.5)
R = ROWS - 2
# 长按弹「卸载」，收走，再从「已隐藏」里找回来
m.tap(X(1), Y(R), hold=.9); time.sleep(.8); m.look("a4-menu")
m.tap(X(1), Y(R) - W * .092 - W * .065); time.sleep(1.5); m.look("a4-hidden"); say("收走的", sh(f"run-as {P} cat shared_prefs/duo.xml | grep -o 'desk-hid.*'"))
m.tap(X(1), Y(ROWS - 1), hold=.9); time.sleep(.8); m.look("a4-offer"); time.sleep(4); m.tap(X(1), Y(ROWS - 1), hold=.9); time.sleep(.6); m.tap(W * .62, H - W * .36 - W * .065); time.sleep(1.5); m.look("a4-list")
m.tap(W * .29, H / 2 - W * .21); time.sleep(1.8); m.look("a4-shown"); say("找回以后", sh(f"run-as {P} cat shared_prefs/duo.xml | grep -o 'desk-hid.*'"))
m.drag([(X(1), Y(R)), (X(1), Y(R) - 40), (X(3), Y(R - 2))], hold=.8, wait=.4); time.sleep(1.5); m.look("a5-moved")
m.at(0, X(2), Y(R)); time.sleep(.8)
for k in range(12): m.at(2, X(2) + (X(3) - X(2)) * k / 11, Y(R) - ST * 2 * k / 11); time.sleep(.02)
time.sleep(.5); m.look("a6-ripe"); m.at(1, X(3), Y(R - 2)); time.sleep(1.5); m.look("a6-merged")
m.at(0, X(0), Y(R)); time.sleep(.8)
for k in range(12): m.at(2, X(0) + (W - 20 - X(0)) * k / 11, Y(R) - ST * 3 * k / 11); time.sleep(.02)
time.sleep(1.6); m.look("a7-edge"); m.at(2, X(3), Y(1)); time.sleep(.3); m.at(1, X(3), Y(1)); time.sleep(1.5); m.look("a8-dropped")
m.drag(left); time.sleep(1.5); m.tap(W * .78, W * .34); time.sleep(2.5); m.look("a9-mem")
m.tap(W * .5, H - W * .303); time.sleep(1); m.tap(X(0), Y(0)); time.sleep(1.2)
FX = lambda c: W * .14 + W * .15 + W * .21 * c; FY = lambda r: H / 2 - W * .36 + W * .15 + W * .21 * r
m.drag([(FX(1), FY(1)), (FX(1), FY(1) + 40), (X(2), Y(5))], hold=.8, wait=.5); time.sleep(1.5); m.look("b0-out")
m.at(0, X(1), Y(ROWS - 1)); time.sleep(.9); m.at(1, X(1), Y(ROWS - 1)); time.sleep(.8); m.look("b1-wall"); time.sleep(4); m.at(0, X(1), Y(ROWS - 1)); time.sleep(.9); m.at(1, X(1), Y(ROWS - 1)); time.sleep(.6)
m.tap(W * .5, H - W * .36 - W * .065); time.sleep(5); m.look("b2-picker"); m.tell("home"); time.sleep(3); m.look("b3-back")
m.film(film, len(film) // 3, "a" * 32)
say("相册里的视频", sh("content query --uri content://media/external/video/media --projection _display_name:_size:is_pending:relative_path"))
m.film(photo, len(photo) // 2, "b" * 32, "image/jpeg")
say("相册里的图", sh("content query --uri content://media/external/images/media --projection _display_name:_size:is_pending:relative_path"))
# 对面是折叠屏：展开、合上，虚拟屏当场改大小
m.tell("home"); time.sleep(2); m.keep = False
for n, w, h in (("e1-open", 2448, 1752), ("e2-shut", 1248, 1864)):
    if n[1] == "2": m.wide = open("/dev/null", "wb")
    m.tell(f"size {w} {h}"); time.sleep(6); W, H = m.size; say("要", w, h, "给", m.size); m.look(n)
    v = re.findall(r"id=(\d+)\)", sh(f"run-as {P} cat files/duo-log.txt"))
    m.drag([(W * .85, H * .5), (W * .2, H * .5)]); time.sleep(1.5); m.look(n + "-page2")
    g = min(W, H * .53); m.tap(W * .125, g * .242); time.sleep(1.5); m.look(n + "-folder"); m.tap(W * .5, H * .96); time.sleep(1)
    sh(f"am start --display {v[-1]} -a android.settings.SETTINGS"); time.sleep(9); m.look(n + "-app"); m.tell("home"); time.sleep(2)
m.keep = True; W, H = 1080, 2256; m.tell(f"size {W} {H}"); time.sleep(6); say("回到", m.size); m.look("e3-back")
say("摆法", sh(f"run-as {P} cat shared_prefs/duo.xml | grep -o 'name=\"desk\">.*' | head -c 700"))
say("---- 记录 ----\n" + sh(f"run-as {P} cat files/duo-log.txt")[-2500:]); say("崩溃", crash()); say("帧", m.n)
# 最后停在满屏是字的一页，等会儿给小米那头看上下空边
v = re.findall(r"id=(\d+)\)", sh(f"run-as {P} cat files/duo-log.txt")); say("打开设置", sh(f"am start --display {v[-1]} -a android.settings.SETTINGS")[-80:]); time.sleep(4)
m.drag([(W * .5, H * .7), (W * .5, H * .7 - 333)]); time.sleep(3); m.look("b4-words")
m.tell("end"); time.sleep(2)

# ---- 模拟器当小米 ----
root(True); sh(f"am force-stop {P}; logcat -c"); adb("push", "/tmp/p.jpg", "/sdcard/Pictures/p.jpg"); time.sleep(1.5); adb("push", "/tmp/t.mp4", "/sdcard/Movies/t.mp4")
sh("content call --uri content://media --method scan_volume --arg external_primary")
subprocess.run("openssl req -x509 -newkey rsa:2048 -nodes -keyout /tmp/k.pem -out /tmp/c.pem -days 2 -subj /CN=x 2>/dev/null; cat /tmp/k.pem /tmp/c.pem > /tmp/f.pem; openssl x509 -in /tmp/c.pem -outform der -out /tmp/c.der", shell=True)
fp = hashlib.sha256(open("/tmp/c.der", "rb").read()).hexdigest(); got = {}; cutonce = [True]; heard = []; swap = threading.Event()


def serve(k):
    try:
        hi = json.loads(line(k)); w = hi["k"]
        if w == "open":
            say("小米要的屏", hi["w"], hi["h"], hi["dpi"]); k.sendall(b'{"sid":"abcdef0123","pics":true}\n'); k.sendall(b"sam 71 4G 4\n")
            while True:
                t = line(k)
                if t == "ping": k.sendall(b"pong\n")
                elif t == "clock": k.sendall(f"clock {time.monotonic_ns() // 1000}\n".encode())
                else:
                    heard.append(t)
                    if t.startswith("size ") and int(t.split()[1]) > int(t.split()[2]): swap.set()
        elif w == "v":
            d = open(OUT + "/v.raw", "rb").read(); k.sendall(d[:4]); o = 4; n = 0
            while o + 12 <= len(d):
                if swap.is_set(): break
                size = 0 if d[o] & 0x80 else struct.unpack(">I", d[o + 8:o + 12])[0]
                k.sendall(d[o:o + 12 + size]); o += 12 + size; n += 1; time.sleep(.012)
            swap.wait(); k.sendall(open(OUT + "/wide.raw", "rb").read())   # 要了横的，就放展开时录的那段
            time.sleep(9999)
        elif w == "f":
            i = hi["id"]; b = got.setdefault(i, bytearray()); k.sendall((json.dumps({"at": len(b)}) + "\n").encode()); say("小米传视频，从", len(b), "共", hi["len"])
            while len(b) < hi["len"]:
                x = k.recv(65536)
                if not x: say("那头停了", len(b)); return
                b += x; time.sleep(.012)
                if cutonce[0] and len(b) > hi["len"] * .5: cutonce[0] = False; k.close(); return
            say("收全了，一样吗", hi["mime"], bytes(b) in (film, photo)); k.sendall(b'{"ok":true}\n')
        elif w == "x": say("说不传了", hi.get("id") in got)
        else: time.sleep(9999)
    except Exception as e: say("假三星", repr(e)[:120])


def fake():
    c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain("/tmp/f.pem"); s = socket.create_server(("0.0.0.0", 47555))
    while True:
        try: threading.Thread(target=serve, args=(c.wrap_socket(s.accept()[0], server_side=True),), daemon=True).start()
        except Exception as e: say("假三星", e)


threading.Thread(target=fake, daemon=True).start()
sh("cmd overlay enable com.android.internal.systemui.navbar.gestural; settings put system accelerometer_rotation 0; settings put secure immersive_mode_confirmations confirmed; svc wifi enable; input keyevent 224; wm dismiss-keyguard")
c = json.dumps({"amor": 1, "ip": "10.0.2.2", "port": 47555, "fp": fp, "t": "x", "n": "Galaxy Z Fold8"}).replace('"', "&quot;")
prefs(f'<string name="role">screen</string><string name="peer">Galaxy Z Fold8</string><boolean name="hold" value="true"/><string name="code">{c}</string><string name="asked-images">1</string>')
sh(f"am start -n {P}/.MainActivity"); time.sleep(14); sh(f"am start -n {P}/.DuoView"); time.sleep(9); shot("c1-embed")
A, B = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1]); dp = int(re.findall(r"(\d+)", sh("wm density"))[-1]) / 160; say("屏", A, B, dp)


def hit(t):
    for _ in range(4):
        sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml"); q = re.search(r'(?:text|content-desc)="' + t + r'[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if q: a = [int(v) for v in q.groups()]; sh(f"input tap {(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}"); return True
        time.sleep(1)
    say("没找到", t, sorted(set(re.findall(r'(?:text|content-desc)="([^"]+)"', x)))[:30]); return False


def emu(x, y, d): subprocess.run(["adb", "emu", "event", "mouse", str(int(x)), str(int(y)), "0", str(d)], capture_output=True)
def slide(x0, y0, x1, y1, n=9):
    emu(x0, y0, 1)
    for k in range(1, n + 1): emu(x0 + (x1 - x0) * k // n, y0 + (y1 - y0) * k // n, 1)
    emu(x1, y1, 0)
def press(x, y): emu(x, y, 1); time.sleep(.08); emu(x, y, 0)
def top(): return (re.search(r"topResumedActivity=.*? u0 (\S+)", sh("dumpsys activity activities")) or ["", "?"])[1]
for _ in range(6): slide(A // 2, B * .6, A // 2, B * .4); time.sleep(.5)
time.sleep(14); say("小米记的", sh(f"run-as {P} grep -a 跟手 files/duo-log.txt")[-400:])


hit("传图和视频"); time.sleep(4); shot("d1-picker"); hit("视频")
time.sleep(2); shot("d2-send"); time.sleep(4); shot("d3-half"); time.sleep(12); shot("d4-done")
hit("全屏"); time.sleep(3); shot("c2-full")
LX, LY, PY = A - 32 * dp, B / 2, B / 2 - 54 * dp      # 传图、锁、退出
HX, HY = A - 6 * dp, B / 2      # 侧边小竖线
def pull(): press(HX, HY); time.sleep(1)
pull(); shot("c3-open"); press(A * .4, B * .4); time.sleep(1); shot("c3-shut")
slide(HX, HY, HX, HY + 90 * dp); time.sleep(.6); shot("c3-moved"); slide(HX, HY + 90 * dp, HX, HY); time.sleep(.6)
pull(); press(LX, PY); time.sleep(.25); shot("p1-rise"); time.sleep(1.5); shot("p2-album"); hit("图片"); time.sleep(.3); shot("p3-send"); time.sleep(6); shot("p4-done")
pull(); press(LX, LY); time.sleep(1.5); shot("c3-ask"); hit("取消"); time.sleep(1)
sh(f"settings put secure enabled_accessibility_services {P}/{P}.PhoneA11y; settings put secure accessibility_enabled 1"); time.sleep(4)
pull(); press(LX, LY); time.sleep(.4); shot("c4-lock"); time.sleep(2.2); shot("c4-locked"); heard.clear()
for i in range(3):
    slide(A // 2, B - 4, A // 2, B // 2); time.sleep(.3); shot(f"c5-swipe{i}") if i == 0 else None; time.sleep(1.2)
say("锁着上滑三次", top(), "三星收到", heard); slide(3, B // 2, A // 2, B // 2); time.sleep(1); say("锁着侧滑", top())
pull(); shot("c6-open"); press(LX, LY); time.sleep(2); shot("c6-unlocked"); press(A * .4, B * .4); time.sleep(1); say("解锁", top(), sh("dumpsys accessibility | grep -i 'touchExplorationEnabled' | head -2"))
slide(A // 2, B - 4, A // 2, B // 2); time.sleep(.4); slide(A // 2, B - 4, A // 2, B // 2); time.sleep(2); say("没锁时连着上滑", top(), "三星收到", heard[-3:])
# 三种屏：相册开着时展开、合上
# 按 Fold8 的 dp 摆（475×751、932×704），密度一开始就定好，和真机一样只变大小
sh(f"am force-stop {P}; wm density 300; wm size 890x1408; logcat -c"); time.sleep(5); sh(f"am start -n {P}/.MainActivity"); time.sleep(12); sh(f"am start -n {P}/.DuoView"); time.sleep(8); shot("w0-embed"); hit("传图和视频"); time.sleep(3); shot("w0-album"); heard.clear()
for n, w, h in (("w1-open", 1748, 1320), ("w2-shut", 890, 1408), ("w2-open", 1748, 1320)):
    sh(f"wm size {w}x{h}"); time.sleep(5); shot(n + "-album"); say("换屏后问三星要", [x for x in heard if x.startswith("size")])
sh("input keyevent 4"); time.sleep(1.5); shot("w3-embed"); hit("全屏"); time.sleep(2.5); shot("w3-full")
sh("input tap 1739 660"); time.sleep(1.2); shot("w3-side"); sh("wm size 890x1408"); time.sleep(4); shot("w4-full"); say("展开", [x for x in heard if x.startswith("size")])
say("断过没有", sh("logcat -d | grep -iE 'Destroyed .*socket|wifi.*disconnect|onLost' | tail -8")); sh("wm size reset; wm density reset"); time.sleep(3)
say("---- 记录 ----\n" + sh(f"cat {D}/files/duo-log.txt")[-2500:]); say("崩溃", crash())
