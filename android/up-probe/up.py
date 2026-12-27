"""一键更新：模拟器先当三星（脚本当小米，传包过去），再当小米（脚本当 GitHub 和三星）。
用法：up.py <目录>，里面有 901.apk、902.apk、902x.apk（别的钥匙签的）、903.apk（系统不让装的）。结果写到 /tmp/tr/report.txt。"""
import base64, hashlib, http.server, io, json, os, re, socket, ssl, subprocess, sys, threading, time
from PIL import Image

P = "com.fuguang.lueying"; D = f"/data/data/{P}"; OUT = "/tmp/tr"; A = sys.argv[1] + "/"; PART = sys.argv[2]   # 小米那半边分三段，各开一台模拟器同时跑
os.makedirs(OUT, exist_ok=True); rep = open(OUT + "/report.txt", "w"); bad = []


def say(*a):
    s = time.strftime("%H:%M:%S ") + " ".join(str(x) for x in a); print(s, flush=True); rep.write(s + "\n"); rep.flush()


def ok(n, v, more=""):
    say("过" if v else "没过", n, more)
    if not v: bad.append(n)


def sh(c, t=60):
    try: return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=t, errors="replace").stdout.strip()
    except subprocess.TimeoutExpired: return "(命令超时)"


def adb(*a): return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace").stdout.strip()


def shot(n):
    r = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    try:
        i = Image.open(io.BytesIO(r)).convert("RGB"); i.thumbnail((400, 900)); b = io.BytesIO(); i.save(b, "JPEG", quality=62); t = base64.b64encode(b.getvalue()).decode()
        for k in range(0, len(t), 4000): print(f"PIC {n} {t[k:k + 4000]}", flush=True)
    except Exception as e: say("图没出来", n, e)


def line(s):
    b = b""
    while not b.endswith(b"\n"):
        d = s.recv(1)
        if not d: raise EOFError
        b += d
    return b.decode().strip()


def prefs(x):
    open("/tmp/duo.xml", "w").write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>" + x + "</map>"); adb("push", "/tmp/duo.xml", "/data/local/tmp/duo.xml"); sh("chmod 644 /data/local/tmp/duo.xml")
    sh(f"run-as {P} mkdir -p shared_prefs; run-as {P} cp /data/local/tmp/duo.xml shared_prefs/duo.xml")


def ver(): return int((re.search(r"versionCode:(\d+)", sh(f"cmd package list packages --show-versioncode {P}")) or [0, 0])[1])
def crash(): return sh("logcat -d | grep -A14 'FATAL EXCEPTION' | tail -40")[-2000:]
def uplog(): return sh(f"run-as {P} cat shared_prefs/up.xml | grep -A40 'name=\"log\"'")[-1800:]
def top(): return (re.search(r"topResumedActivity=.*? u0 (\S+)", sh("dumpsys activity activities")) or ["", "?"])[1]
def texts():
    sh("uiautomator dump /sdcard/u.xml"); return [t for t in re.findall(r'text="([^"]+)"', sh("cat /sdcard/u.xml"))]
def hit(t, n=6):
    for _ in range(n):
        sh("uiautomator dump /sdcard/u.xml"); q = re.search(r'(?:text|content-desc)="' + t + r'"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', sh("cat /sdcard/u.xml"))
        if q: a = [int(v) for v in q.groups()]; sh(f"input tap {(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}"); return True
        time.sleep(1.5)
    say("没找到", t, texts()[:20]); return False
def until(f, sec):
    end = time.time() + sec
    while time.time() < end:
        if f(): return True
        time.sleep(1)
    return False


sha = lambda n: hashlib.sha256(open(A + n, "rb").read()).hexdigest()
for _ in range(60):
    if sh("getprop sys.boot_completed") == "1" and "package:" in sh("pm path android"): break
    time.sleep(2)
sh("wm size 1080x2280; wm density 420"); time.sleep(12); say("安装 901", adb("install", "-r", "-g", A + "901.apk")[-40:], ver())

# ---- 模拟器当三星 ----
sh(f"am start -n {P}/.MainActivity"); time.sleep(12); sh(f"am force-stop {P}")
prefs('<string name="role">host</string><string name="peer">Mi</string><boolean name="awake" value="true"/>')
sh(f"am start -n {P}/.MainActivity"); time.sleep(8); sh("input keyevent 3")


def join():
    m = re.search(r"\bd=([\w-]+)", sh(f"content call --uri content://{P}.duo --method join --arg eA"))
    return json.loads(base64.urlsafe_b64decode(m[1] + "=" * (-len(m[1]) % 4))) if m else {}


r = {}
for _ in range(12):
    r = join()
    if "code" in r: break
    time.sleep(5)
if "code" not in r: say("没拿到码", r, crash()); sys.exit(0)
if r.get("boot"): sh(r["boot"]); time.sleep(5)
code = json.loads(r["code"]); adb("forward", f"tcp:{code['port']}", f"tcp:{code['port']}")


def dial(o):
    c = ssl.create_default_context(); c.check_hostname = False; c.verify_mode = ssl.CERT_NONE
    s = c.wrap_socket(socket.create_connection(("127.0.0.1", code["port"]), 10)); s.settimeout(100); s.sendall((json.dumps({**o, "t": code["t"]}) + "\n").encode()); return s
def ask():
    try: s = dial({"k": "uq"}); a = json.loads(line(s)); s.close(); return a
    except Exception as e: return {"x": repr(e)[:60]}
def send(name, v, h, cut=0):
    d = open(A + name, "rb").read(); s = dial({"k": "u", "ver": v, "len": len(d), "sha": h}); a = json.loads(line(s)); say("回", a)
    if "at" not in a: return a
    try:
        s.sendall(d[a["at"]:cut or len(d)])
        if cut: s.close(); return a
        return json.loads(line(s))
    finally: s.close()


say("问版本", ask())
a = send("902x.apk", 902, sha("902x.apk")); ok("别的钥匙签的不装", "签名" in a.get("err", ""), a)
a = send("902.apk", 902, "0" * 64); ok("校验值不对的不装", "对不上" in a.get("err", ""), a)
n = os.path.getsize(A + "902.apk"); send("902.apk", 902, sha("902.apk"), cut=n * 2 // 5); time.sleep(3)
say("断一次以后还是", ver()); d0 = time.time(); d = dial({"k": "u", "ver": 902, "len": n, "sha": sha("902.apk")}); a = json.loads(line(d)); d.close(); ok("断了能接着传", a.get("at", 0) > n // 4, a); time.sleep(1)
shell0 = sh("pidof amor_shell"); a = send("902.apk", 902, sha("902.apk")); ok("收全了开始装", a.get("ok"), a)
seen = []
def up():
    q = ask(); k = q.get("st", "") or q.get("ver") or q.get("x")
    if not seen or seen[-1] != k: seen.append(k); say("问", q)
    return q.get("ver") == 902
ok("三星自己装好、重新连得上", until(up, 100), f"现在 {ver()}，授权进程 {shell0} -> {sh('pidof amor_shell')}")
a = send("903.apk", 903, sha("903.apk")); say("装不上的那个", a); q = {}
def no(): q.update(ask()); return q.get("st") == "bad"
ok("装失败会说", until(no, 60) and ver() == 902, q); ok("装失败后还连着", ask().get("ver") == 902)
say("记录", uplog()); say("崩溃", crash())

# ---- 模拟器当小米 ----
GKEY = re.findall(r'<string name="(gate-key|gate-port)">([^<]+)', sh(f"run-as {P} cat shared_prefs/duo.xml")); drop = [True]; gets = []


class Hub(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        d = open(A + "902.apk", "rb").read()
        if self.path.startswith("/releases"):
            mk = lambda v, h: {"tag_name": f"app-build-{v}", "body": "沿用 check 分支通过编译的 APK。\n- 第一条\n- 第二条\n构建记录：x", "assets": [{"name": f"amor-{v}.apk", "size": len(d), "digest": "sha256:" + h, "browser_download_url": "http://10.0.2.2:8099/a.apk"}]}
            b = json.dumps([mk(607, "1" * 64), mk(902, HASH[0]), mk(901, "2" * 64)]).encode(); self.send_response(200); self.send_header("Content-Length", len(b)); self.end_headers(); self.wfile.write(b); return
        if self.path == "/speed": self.send_response(200); self.send_header("Content-Length", 40 << 20); self.end_headers(); self.wfile.write(d[:40 << 20]); return
        at = int((re.search(r"bytes=(\d+)-", self.headers.get("Range") or "") or [0, 0])[1]); gets.append(at)
        self.send_response(206 if at else 200); self.send_header("Content-Length", len(d) - at)
        if at: self.send_header("Content-Range", f"bytes {at}-{len(d) - 1}/{len(d)}")
        self.end_headers(); end = len(d) // 2 if drop[0] else len(d); drop[0] = False
        for k in range(at, end, 1 << 20): self.wfile.write(d[k:min(end, k + (1 << 20))]); time.sleep(.03)
        self.close_connection = True


HASH = [sha("902.apk")]; threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 8099), Hub).serve_forever, daemon=True).start()
subprocess.run("openssl req -x509 -newkey rsa:2048 -nodes -keyout /tmp/k.pem -out /tmp/c.pem -days 2 -subj /CN=x 2>/dev/null; cat /tmp/k.pem /tmp/c.pem > /tmp/f.pem; openssl x509 -in /tmp/c.pem -outform der -out /tmp/c.der", shell=True)
fp = hashlib.sha256(open("/tmp/c.der", "rb").read()).hexdigest(); S = {"ver": 901, "st": "", "why": "", "brand": "三星"}; got = bytearray(); cutonce = [True]; err = [""]


def serve(k):
    try:
        hi = json.loads(line(k))
        if hi["k"] == "uq": k.sendall((json.dumps(S) + "\n").encode())
        elif hi["k"] == "u":
            if err[0]: k.sendall((json.dumps({"err": err[0]}) + "\n").encode()); k.close(); return
            k.sendall((json.dumps({"at": len(got)}) + "\n").encode()); say("小米传包，从", len(got), "共", hi["len"])
            while len(got) < hi["len"]:
                x = k.recv(65536)
                if not x: return
                got.extend(x)
                if cutonce[0] and len(got) > hi["len"] * .4: cutonce[0] = False; k.close(); time.sleep(1); return
            say("三星收全了，一样吗", hashlib.sha256(got).hexdigest() == hi["sha"]); k.sendall(b'{"ok":true}\n'); S["st"] = "ing"
            threading.Timer(6, lambda: S.update(ver=902, st="")).start()
        k.close()
    except Exception as e: say("假三星", repr(e)[:100])


def fake():
    c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain("/tmp/f.pem"); s = socket.create_server(("0.0.0.0", 47555))
    while True:
        try: threading.Thread(target=serve, args=(c.wrap_socket(s.accept()[0], server_side=True),), daemon=True).start()
        except Exception as e: say("假三星", repr(e)[:80])


threading.Thread(target=fake, daemon=True).start(); sh("svc wifi enable; input keyevent 224; wm dismiss-keyguard")


def mi(gate=True):
    """装回 901，当小米，打开更新页。"""
    sh(f"am force-stop {P}"); say("装回", adb("install", "-r", "-d", "-g", A + "901.apk")[-30:], ver()); S.update(ver=901, st=""); got.clear()
    c = json.dumps({"amor": 1, "ip": "10.0.2.2", "port": 47555, "fp": fp, "t": "x", "n": "Galaxy Z Fold8"}).replace('"', "&quot;")
    prefs(f'<string name="role">screen</string><string name="peer">Galaxy Z Fold8</string><string name="code">{c}</string>' + ("".join(f'<string name="{k}">{v}</string>' for k, v in GKEY) if gate else ""))
    sh(f"run-as {P} rm -rf files/up shared_prefs/up.xml"); sh(f"am start -n {P}/.MainActivity"); time.sleep(12)



def speed(n): say("网速", n, sh("curl -s -o /dev/null -w '%{speed_download}' http://10.0.2.2:8099/speed", 200))


if PART == "1":
    speed("页面没开"); mi(); shot("m1-idle"); say(texts()[:16])
    err[0] = "空间不够"; hit("两台都更新"); time.sleep(6); speed("更新页开着时"); say(sh("top -b -n 1 -m 6 | tail -7")); ok("三星没装上会停下", until(lambda: any("没装上" in t for t in texts()), 240) and ver() == 901, texts()[:12]); shot("m2-bad"); ok("下到一半断开接着下", len(gets) >= 2 and gets[-1] > 0, gets)
    err[0] = ""; hit("再试一次"); time.sleep(3); shot("m3-send")
    ok("传到一半断开后接上，小米也换成新版", until(lambda: ver() == 902, 300)); ok("自己回到前面", until(lambda: P in top(), 25), top()); time.sleep(6); shot("m4-back"); t = texts(); ok("停在更新页说好了", any("两台都好了" in x for x in t), t[:12]); say("记录", uplog()); say("崩溃", crash())

if PART == "2":
    HASH[0] = "3" * 64; mi(); hit("先更新这台" if S["ver"] == 0 else "两台都更新"); ok("下载的包校验不对就不装", until(lambda: any("对不上" in t for t in texts()), 240) and ver() == 901, texts()[:8]); shot("m5-sha"); HASH[0] = sha("902.apk")

if PART == "3":
    # 没有授权进程、系统也要人点：走系统的确认框，装完靠通知
    sh("pkill -f amor_shell"); say("系统改成要人点", sh("pm set-silent-updates-policy --throttle-time 3600"), "授权进程", sh("pidof amor_shell")); S["ver"] = 902
    mi(False); S["ver"] = 902; sh(f"am force-stop {P}; am start -n {P}/.MainActivity"); time.sleep(10); hit("更新这台")
    def dlg(): return "Update" in texts()
    sil = until(lambda: ver() == 902 or dlg(), 240); shot("m6-ask"); say("最前面", top(), texts()[:10])
    if ver() == 901:
        hit("Cancel"); time.sleep(3); shot("m7-no"); ok("取消了会说还没更新", any("还没更新" in t for t in texts()), texts()[:8]); hit("更新这台"); until(dlg, 60); hit("Update")
    ok("点了更新就装上", until(lambda: ver() == 902, 60)); time.sleep(9); shot("m8-after"); n = sh("dumpsys notification --noredact | grep -A25 'pkg=" + P + "' | grep -iE 'android.title|android.text' | head -4"); ok("回来了或者有通知", P in top() or "更新好了" in n, (top(), n))
    say("记录", uplog()); say("崩溃", crash())

say("没过的", bad or "没有")
