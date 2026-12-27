"""出门也能连：编译机当用户买的服务器（真的 sshd 和 systemd），模拟器先当小米再当三星，脚本当另一台。
假三星关在单独的网络空间里，只有「在旁边」时开一条直通的路，关掉就等于出门。
用法：far.py <安装包>。要能 sudo。结果写到 /tmp/tr/report.txt。"""
import atexit, os, sys
CORE = "/tmp/far/easytier-core"; NS = "172.30.0."; PORT = 47510; ROOTPW = "Amor-probe-77"
kit = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "desk.py")).read().split("\nroot(True)\n")[0]
if sys.argv[1] == "sam": kit = kit.replace("from PIL import Image\n", "").replace('rep = open(OUT + "/report.txt", "w")', "rep = None")   # 假三星用 root 跑，没装 PIL，也别清掉报告
exec(kit)


def host(c): return subprocess.run(["sudo", "bash", "-c", c], capture_output=True, text=True, errors="replace").stdout.strip()


def toml(o, me, ip, tail): return f'''instance_name = "amor"
hostname = "{me}"
ipv4 = "{ip}/24"
listeners = []
tcp_whitelist = ["{PORT}"]
udp_whitelist = []
stun_servers = []
[network_identity]
network_name = "{o['n']}"
network_secret = "{o['s']}"
[[peer]]
uri = "tcp://{NS}1:443"
{tail}
[flags]
no_tun = true
private_mode = true
'''


# ---- 假三星：在自己的网络空间里跑 ----
if sys.argv[1] == "sam":
    film = b""; got = {}

    def log(*a): open("/tmp/tr/sam.txt", "a").write(time.strftime("%H:%M:%S ") + " ".join(str(x) for x in a) + "\n")

    def serve(k):
        hi = json.loads(line(k)); w = hi["k"]; log("来了", w, "far", hi.get("far", 0))
        if w == "auth": k.sendall(b'{"ok":true}\n'); k.close()
        elif w == "far":
            open("/tmp/far/conf.json", "w").write(json.dumps(hi["far"])); open("/tmp/far/sam.toml", "w").write(toml(hi["far"], "amor-host", "10.144.0.2", ""))
            subprocess.run(["pkill", "-f", "far/sam.toml"]); subprocess.Popen([CORE, "-c", "/tmp/far/sam.toml", "--rpc-portal", "127.0.0.1:0", "--state-dir", "/tmp/far/s1"], stdout=open("/tmp/tr/sam-et.txt", "w"), stderr=subprocess.STDOUT)
            k.sendall(b'{"ok":true}\n'); k.close()
        elif w == "open":
            k.sendall(b'{"sid":"abcdef0123"}\n'); k.sendall(b"sam 71 5G 4\n")
            while True:
                t = line(k)
                if t == "ping": k.sendall(b"pong\n")
                elif not t.startswith("note"): log("说", t)
        elif w == "v":
            d = open("/tmp/far/v.h264", "rb").read(); au = [b"\0\0\0\1\x09" + x for x in d.split(b"\0\0\0\1\x09")[1:]]
            i = au[0].index(b"\0\0\0\1\x67"); j = min(x for x in (au[0].find(b"\0\0\1\x65"), au[0].find(b"\0\0\0\1\x65"), au[0].find(b"\0\0\1\x06"), au[0].find(b"\0\0\0\1\x06")) if x > 0)
            k.sendall(b"h264" + struct.pack(">III", 0x80000000, 1080, 2256) + struct.pack(">QI", 1 << 62, j - i) + au[0][i:j]); n = 0
            while True:
                b = au[n % len(au)]; k.sendall(struct.pack(">QI", n * 33333 | (1 << 61 if n % len(au) == 0 else 0), len(b)) + b); n += 1; time.sleep(.033)
        else: time.sleep(9999)

    def safe(k):
        try: serve(k)
        except Exception as e: log("断了", repr(e)[:90])

    c = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain("/tmp/f.pem"); s = socket.create_server(("0.0.0.0", PORT)); log("起来了")
    while True:
        k = s.accept()[0]; k.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        try: k = c.wrap_socket(k, server_side=True)
        except Exception as e: log("握手没成", repr(e)[:90]); continue
        threading.Thread(target=safe, args=(k,), daemon=True).start()


class Near:
    """小米和三星在一个网里：把 10.0.2.2 直通到假三星。"""
    def __init__(self): self.s = socket.create_server(("127.0.0.1", PORT)); self.c = []; threading.Thread(target=self.run, daemon=True).start()
    def run(self):
        while True:
            try: a = self.s.accept()[0]
            except OSError: return
            try: b = socket.create_connection((NS + "2", PORT), 5)
            except OSError: a.close(); continue
            self.c += [a, b]
            for x, y in ((a, b), (b, a)): threading.Thread(target=self.pump, args=(x, y), daemon=True).start()
    def pump(self, x, y):
        try:
            while d := x.recv(65536): y.sendall(d)
        except OSError: pass
        for z in (x, y):
            try: z.shutdown(2)
            except OSError: pass
    def leave(self):
        for z in [self.s, *self.c]:
            try: z.shutdown(2)
            except OSError: pass
            z.close()


def log(): return sh(f"cat {D}/files/duo-log.txt")
def until(what, f, t):
    a = time.time()
    while time.time() - a < t:
        if f(): say("✓", what, "%.1f 秒" % (time.time() - a)); return True
        time.sleep(.3)
    say("✗", what, "等了", t, "秒"); return False
def anr():
    """弹过「没有响应」：当时多忙、主线程停在哪。"""
    a = sh("logcat -d -b all | grep -A6 -E 'ANR in ' | cut -c1-200 | tail -30")
    if a: say("没有响应\n" + a + "\n" + sh(r"f=$(ls -t /data/anr/* | head -1); echo $f; sed -n '/\"main\" prio/,/^$/p' $f | head -45")[:3500])
def ui():
    for _ in range(3):
        sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml"); a = spot(x, "Wait") if "responding" in x else None
        if not a: break
        anr(); sh(f"input tap {(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}"); time.sleep(6)
    return x
def spot(x, t):
    q = re.search(r'(?:text|content-desc)="' + t + r'[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
    return [int(v) for v in q.groups()] if q else None
def hit(t):
    for _ in range(5):
        x = ui(); a = spot(x, t)
        if a: sh(f"input tap {(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}"); return True
        time.sleep(1)
    say("没找到", t, sorted(set(re.findall(r'(?:text|content-desc)="([^"]+)"', x)))[:30]); return False


# ---- 备场 ----
host(f"mkdir -p /tmp/far /run/sshd; chmod 777 /tmp/far; echo 'root:{ROOTPW}' | chpasswd; mkdir -p /etc/ssh/sshd_config.d; printf 'PermitRootLogin yes\\nPasswordAuthentication yes\\n' > /etc/ssh/sshd_config.d/00-probe.conf; systemctl restart ssh || systemctl restart sshd")
say("服务器", host("systemctl is-active ssh; ss -Hltn 'sport = :22 or sport = :443'"))
host(f"ip netns add sam; ip link add vs type veth peer name eth0 netns sam; ip addr add {NS}1/24 dev vs; ip link set vs up; ip -n sam addr add {NS}2/24 dev eth0; ip -n sam link set eth0 up; ip -n sam link set lo up; ip -n sam route add default via {NS}1; iptables -I INPUT -i vs -j ACCEPT")
subprocess.run("openssl req -x509 -newkey rsa:2048 -nodes -keyout /tmp/k.pem -out /tmp/c.pem -days 2 -subj /CN=x 2>/dev/null; cat /tmp/k.pem /tmp/c.pem > /tmp/f.pem; openssl x509 -in /tmp/c.pem -outform der -out /tmp/c.der; ffmpeg -v error -y -f lavfi -i testsrc2=s=1080x2256:r=30 -t 4 -c:v libx264 -preset veryfast -profile:v baseline -g 120 -b:v 3M -bsf:v h264_metadata=aud=insert -f h264 /tmp/far/v.h264", shell=True)
fp = hashlib.sha256(open("/tmp/c.der", "rb").read()).hexdigest()
subprocess.Popen(["sudo", "ip", "netns", "exec", "sam", "python3", os.path.abspath(__file__), "sam"], stdin=subprocess.DEVNULL, stdout=open("/tmp/tr/sam-out.txt", "w"), stderr=subprocess.STDOUT)   # 不能连着这边的输出，不然脚本完了模拟器那步也不结束
atexit.register(host, "pkill -f far/sam.toml; pkill -f far/mi.toml; pkill -f '[f]ar.py sam'"); near = Near()

root(True)
for _ in range(60):
    if sh("getprop sys.boot_completed") == "1" and "package:" in sh("pm path android") and "Launcher" in sh("dumpsys activity activities | grep ResumedActivity"): break
    time.sleep(2)
time.sleep(12); say("安装", adb("install", "-r", "-g", sys.argv[1])[-60:])

# ---- 模拟器当小米 ----
sh("wm size 720x1600; wm density 280; settings put secure immersive_mode_confirmations confirmed; svc wifi enable; input keyevent 224; wm dismiss-keyguard; settings put secure show_ime_with_hard_keyboard 1")
sh(f"am start -n {P}/.MainActivity"); time.sleep(15); sh(f"am force-stop {P}; rm -f {D}/files/duo-log.txt")
c = json.dumps({"amor": 1, "ip": "10.0.2.2", "port": PORT, "fp": fp, "t": "x", "n": "Galaxy Z Fold8"}).replace('"', "&quot;")
prefs(f'<string name="role">screen</string><string name="peer">Galaxy Z Fold8</string><boolean name="hold" value="true"/><string name="code">{c}</string><string name="asked-images">1</string>')
sh(f"am start -n {P}/.MainActivity"); time.sleep(12); sh(f"am start -n {P}/.DuoView"); until("在家连上", lambda: "走同一个网" in log(), 25); time.sleep(4); ui(); shot("a1-home")
hit("同一个网") ; time.sleep(3); shot("a2-form"); x = ui(); say("设置页", re.findall(r'text="([^"]+)"', x))


def fill(pw):
    for t, v in (("公网 IP", "10.0.2.2"), ("root 的密码", pw)):
        a = spot(ui(), t)
        if not a: say("没找到框", t); continue
        sh(f"input tap {(a[0] + a[2]) // 2} {(a[1] + a[3]) // 2}"); time.sleep(1.2); sh("input keycombination 113 29; input keyevent 67"); sh(f"input text '{v}'"); time.sleep(.6)


fill("wrong-one"); shot("a3-typing"); sh("input keyevent 66"); until("密码错认得出", lambda: "密码不对" in ui(), 25); shot("a4-wrong")
fill(ROOTPW); sh("input keyevent 66"); time.sleep(.6)
for i in range(5): shot(f"a5-run{i}"); time.sleep(1)
until("两台一起配好", lambda: "出门也能连了" in ui(), 60); time.sleep(1); shot("a6-done")
if "没配成" in (x := ui()): say(re.findall(r'text="([^"]+)"', x))
say("服务器上", host("systemctl status amor-far --no-pager | head -12; ls -la /opt/amor-far; ps -o user,args -C easytier-core; systemctl is-enabled amor-far"))
say("密码留没留", sh(f"grep -rl '{ROOTPW}' {D} | head"), "记录里有没有密钥", json.load(open("/tmp/far/conf.json"))["s"] in log() if os.path.exists("/tmp/far/conf.json") else "?")
sh("input keyevent 4"); time.sleep(2)
near.leave(); say("—— 出门 ——"); until("改走外网", lambda: "走服务器" in log() or "走外网直连" in log(), 40); time.sleep(5); shot("b1-away")
sh(f"am start -n {P}/.DuoFarView"); time.sleep(2); shot("b2-map"); sh("input keyevent 4")
host("systemctl restart amor-far"); say("—— 服务器重启 ——"); time.sleep(3); n = log().count("连上了"); until("自己接回来", lambda: log().count("连上了") > n or not re.search("断了", log().splitlines()[-1]), 40)
near = Near(); n = log().count("走同一个网"); say("—— 回家 ——"); until("换回同一个网", lambda: log().count("走同一个网") > n, 80); time.sleep(3); shot("b3-back")
say("---- 小米记录 ----\n" + log()[-1800:]); say("崩溃", crash()); anr(); say("---- 假三星 ----\n" + open("/tmp/tr/sam.txt").read()[-1500:])

# ---- 模拟器当三星 ----
host("pkill -f far/sam.toml"); near.leave()
if not os.path.exists("/tmp/far/conf.json"): sys.exit(0)
o = json.load(open("/tmp/far/conf.json")); q = json.dumps({"ip": "10.0.2.2", "n": o["n"], "s": o["s"]}).replace('"', "&quot;")
sh(f"am force-stop {P}; rm -f {D}/files/duo-log.txt"); prefs(f'<string name="role">host</string><boolean name="awake" value="true"/><boolean name="granted" value="true"/><string name="peer">Xiaomi 17</string><string name="far">{q}</string>')
root(False); sh(f"am start -n {P}/.MainActivity"); time.sleep(10); shot("c1-host")
r = {}
for _ in range(12):
    t = sh(f"content call --uri content://{P}.duo --method join --arg eA"); g = re.search(r"\bd=([\w-]+)", t); r = json.loads(base64.urlsafe_b64decode(g[1] + "=" * (-len(g[1]) % 4))) if g else {}
    if r.get("boot") or "code" in r: break
    time.sleep(5)
if r.get("boot"): say("授权进程", sh(r["boot"])[-80:]); time.sleep(6); t = sh(f"content call --uri content://{P}.duo --method join --arg eA"); g = re.search(r"\bd=([\w-]+)", t); r = json.loads(base64.urlsafe_b64decode(g[1] + "=" * (-len(g[1]) % 4)))
code = json.loads(r["code"]); sh("input keyevent 3; input keyevent 223")
open("/tmp/far/mi.toml", "w").write(toml(o, "amor-screen", "10.144.0.3", f'[[port_forward]]\nbind_addr = "127.0.0.1:47600"\ndst_addr = "10.144.0.2:{code["port"]}"\nproto = "tcp"\n'))
subprocess.Popen([CORE, "-c", "/tmp/far/mi.toml", "--rpc-portal", "127.0.0.1:15999", "--state-dir", "/tmp/far/s2"], stdout=open("/tmp/tr/mi-et.txt", "w"), stderr=subprocess.STDOUT); time.sleep(8)


class Far(Mi):
    def dial(self, o): return super().dial({**o, "far": 3})
    def words(self):
        while True:
            t = line(self.cmd)
            if t == "pong": self.trip.append(time.time() - self.rung)
    trip = []; rung = 0
    def ask(self):
        while True: self.rung = time.time(); self.cmd.sendall(b"ping\n"); time.sleep(1)


m = Far(47600, code["t"]); time.sleep(8); m.look("c2-desk")
a = os.path.getsize(OUT + "/v.raw"); t = time.time()
for _ in range(8): m.drag([(W * .85, H * .5), (W * .2, H * .5)]); time.sleep(.25); m.drag([(W * .2, H * .5), (W * .85, H * .5)]); time.sleep(.25)
say("一直划着时每秒 %.2f 兆，来回中位 %d 毫秒，收到 %d 帧" % ((os.path.getsize(OUT + "/v.raw") - a) * 8e-6 / (time.time() - t), sorted(m.trip)[len(m.trip) // 2] * 1000, m.n)); m.look("c3-desk")
s = m.dial({"k": "a", "sid": m.sid}); read(s, 4); z = [struct.unpack(">I", read(s, 12)[8:])[0] for _ in [0]]; say("一包声音", z, "字节")
say("---- 三星记录 ----\n" + sh(f"run-as {P} cat files/duo-log.txt")[-1500:]); say("锁", sh("dumpsys power | grep -i 'amor:duo'")); say("崩溃", crash()); m.tell("end"); time.sleep(1)
