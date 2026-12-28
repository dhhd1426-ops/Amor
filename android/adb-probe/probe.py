"""无线调试在模拟器里真跑一遍。用法：probe.py <安装包>。结果 /tmp/tr/report.txt，截图 /tmp/tr/*.png。"""
import base64, json, os, re, subprocess, sys, time

P = "com.fuguang.lueying"; OUT = "/tmp/tr"; D = f"/data/data/{P}"
os.makedirs(OUT, exist_ok=True); rep = open(OUT + "/report.txt", "w")


def say(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); rep.write(s + "\n"); rep.flush()


def sh(c, t=60):
    try: return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=t, errors="replace").stdout.strip()
    except subprocess.TimeoutExpired: return "(超时)"


def adb(*a): return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace").stdout.strip()


def shot(n):
    open(f"{OUT}/{n}.png", "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)


def hit(t):
    """按屏幕上的字点一下。"""
    sh("uiautomator dump /sdcard/u.xml")
    x = sh("cat /sdcard/u.xml")
    for a in re.findall(r"<node[^>]*>", x):
        if f'text="{t}' in a or f'content-desc="{t}' in a:
            l, u, r, b = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', a).groups()); sh(f"input tap {(l + r) // 2} {(u + b) // 2}"); return True
    say("没找到字", t, re.findall(r'text="([^"]+)"', x)[:20]); return False


for _ in range(60):
    if sh("getprop sys.boot_completed") == "1" and "Launcher" in sh("dumpsys activity activities | grep ResumedActivity"): break
    time.sleep(2)
time.sleep(15); adb("root"); time.sleep(3); adb("wait-for-device")
say("系统", sh("getprop ro.build.version.release"), "安装", adb("install", "-r", "-g", sys.argv[1])[-30:])
sh(f"am start -n {P}/.MainActivity"); time.sleep(20); sh(f"am force-stop {P}")
open("/tmp/duo.xml", "w").write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"role\">host</string><boolean name=\"awake\" value=\"true\"/><boolean name=\"granted\" value=\"true\"/><string name=\"peer\">Pixel</string><string name=\"adb-on\">1</string><string name=\"bar-off\">1</string></map>")
adb("push", "/tmp/duo.xml", "/data/local/tmp/duo.xml")
sh(f"cp /data/local/tmp/duo.xml {D}/shared_prefs/duo.xml; chown $(stat -c %u:%g {D}) {D}/shared_prefs/duo.xml; restorecon -R {D}/shared_prefs")
adb("unroot"); time.sleep(4); adb("wait-for-device")
sh("logcat -c"); sh(f"am start -n {P}/.MainActivity"); time.sleep(8)
for _ in range(12):
    m = re.search(r"\bd=([\w-]+)", sh(f"content call --uri content://{P}.duo --method join --arg eA"))
    r = json.loads(base64.urlsafe_b64decode(m[1] + "=" * (-len(m[1]) % 4))) if m else {}
    if "boot" in r: subprocess.run(["adb", "shell", r["boot"]], capture_output=True, timeout=30); time.sleep(3)
    if "code" in r and "boot" not in r: break
    time.sleep(2)
say("授权", {k: v for k, v in r.items() if k == "err"} or "好")


def run(op, t):
    sh(f"am start -n {P}/.MainActivity"); time.sleep(2)
    sh(f"run-as {P} rm -f files/probe.txt; am broadcast -n {P}/.AdbProbe --es op {op}"); end = time.time() + t
    while time.time() < end:
        x = sh(f"run-as {P} cat files/probe.txt")
        if f"== {op} 完" in x: break
        time.sleep(3)
    say(f"---- {op}\n" + x)


for op, t in (("two", 240), ("mock", 90), ("cmd", 420)): run(op, t)
sh("cmd uimode night no")
for k in ("do", "map", "clip", "files", "send", "rec", "page"):
    sh(f"am start -S -n {P}/.AdbProbeCards --es k {k}" if k == "do" else f"am start -n {P}/.AdbProbeCards -f 0x10008000 --es k {k}"); time.sleep(12 if k in ("do", "map") else 4); shot(f"{k}-1")
    if k == "do": hit("限制后台"); time.sleep(.5); shot("do-2"); time.sleep(6); shot("do-3"); hit("全部恢复"); time.sleep(3); shot("do-4")
    if k == "map": hit("走路"); time.sleep(1); hit("换过去"); time.sleep(9); shot("map-2"); hit("回真实位置"); time.sleep(4); shot("map-3")
    if k == "rec": hit("回到这天"); time.sleep(1); shot("rec-2")
    if k == "files": hit("大的"); time.sleep(1); shot("files-2")
say("闪退", sh("logcat -d -b crash | grep -v '^-' | head -40") or "没有")
try:
    from PIL import Image
    import glob
    fs = sorted(glob.glob(OUT + "/*.png")); ims = [Image.open(f).convert("RGB").resize((270, 600)) for f in fs]; say("图", [os.path.basename(f)[:-4] for f in fs])
    w = Image.new("RGB", (270 * 6, 600 * ((len(ims) + 5) // 6)))
    for i, m in enumerate(ims): w.paste(m, (i % 6 * 270, i // 6 * 600))
    w.save(OUT + "/all.jpg", quality=60)
except Exception as e: say("拼图没成", e)
