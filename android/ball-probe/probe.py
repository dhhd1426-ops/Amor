"""语音页的沙球在模拟器里摆三种屏看一遍。用法：probe.py <安装包>。结果 /tmp/tr/report.txt，拼图 /tmp/tr/all.webp。"""
import os, re, subprocess, sys, time
from PIL import Image

P = "com.fuguang.lueying"; OUT = "/tmp/tr"; os.makedirs(OUT, exist_ok=True); rep = open(OUT + "/report.txt", "w"); pics = []


def say(*a):
    s = " ".join(str(x) for x in a); print(s, flush=True); rep.write(s + "\n"); rep.flush()


def sh(c, t=60):
    try: return subprocess.run(["adb", "shell", c], capture_output=True, text=True, timeout=t, errors="replace").stdout.strip()
    except subprocess.TimeoutExpired: return "(超时)"


def shot(n):
    f = f"{OUT}/{n}.png"; open(f, "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)
    pics.append(f); sheet()


def sheet():
    x = y = 0; H = 420; o = Image.new("RGB", (1900, 420 * 4), (90, 0, 90))
    for f in pics:
        try: m = Image.open(f).convert("RGB")
        except Exception: continue
        m = m.resize((round(m.width * H / m.height), H))
        if x + m.width > o.width: x = 0; y += H
        o.paste(m, (x, y)); x += m.width + 6
    o = o.crop((0, 0, o.width, y + H)); q = 72
    while True:
        o.save(OUT + "/all.webp", quality=q, method=6)
        if os.path.getsize(OUT + "/all.webp") < 118_000 or q < 12: break
        q -= 8


def op(n, v=""):
    sh(f"am broadcast --receiver-foreground -n {P}/.BallProbe --es op {n}" + (f" --es v '{v}'" if v else "")); time.sleep(.3); return sh(f"run-as {P} cat files/ball.txt")


def anr(): return sh("logcat -d -b events | grep am_anr | grep fuguang | cut -c1-200") or "没有"


def screen(w, h, d): sh(f"wm size {w}x{h}; wm density {d}")


for _ in range(60):
    if sh("getprop sys.boot_completed") == "1": break
    time.sleep(2)
time.sleep(12)
say("安装", subprocess.run(["adb", "install", "-r", "-g", sys.argv[1]], capture_output=True, text=True).stdout.strip()[-30:])
sh("settings put system accelerometer_rotation 0")
# 模拟器的屏最多放大到原来两倍，像素照真机给会被截短；dp 对得上就行
MI, HE, KAI, HENG = (800, 1738, 320), (831, 1314, 280), (1632, 1232, 280), (1738, 800, 320)
screen(*MI)
sh(f"am start -n {P}/.MainActivity"); time.sleep(20); sh("logcat -c"); sh("logcat -c -b events")
say(op("open")); time.sleep(.9); shot("a-刚点开"); time.sleep(22); say("小米", op("x"), sh("wm size")); shot("b-小米")
op("say", "今天海边风不大，我们沿着堤走到灯塔"); time.sleep(1)
sh("input swipe 400 900 400 600 400"); time.sleep(5); shot("c-往上转")
sh("input swipe 250 850 550 850 400"); time.sleep(5); shot("c2-往右转")
sh("input tap 152 112"); time.sleep(1.5); shot("d-色板")
op("bg", "#212342"); time.sleep(4); shot("e-深色")
sh("input keyevent 4"); time.sleep(1.5); shot("f-返回只收色板"); say("返回后", op("x"))
op("bg", "#EBE7DF"); screen(*HE); time.sleep(8); shot("g-合上"); say("合上", op("x"))
screen(*KAI); time.sleep(10); shot("h-展开"); say("展开", op("x"))
sh("input tap 133 98"); time.sleep(2); shot("i-展开色板"); sh("input keyevent 4"); time.sleep(1)
op("mute"); time.sleep(3); shot("j-静音"); op("mute")
screen(*HENG); time.sleep(8); shot("k-横屏"); say("横屏", op("x"))
screen(*MI); time.sleep(3); sh("input keyevent 3"); time.sleep(3); sh(f"am start -n {P}/.MainActivity"); time.sleep(10); shot("l-切出去再回来"); say("回来", op("x"))
say(op("close")); time.sleep(2); shot("m-收起"); say(op("open")); time.sleep(14); shot("n-再开"); say(op("x")); op("close")
screen(*KAI); time.sleep(5); shot("o-展开平时"); op("open"); time.sleep(.9); shot("p-展开点开"); op("close")
say("无响应", anr()); say("崩溃", sh("logcat -d -b crash | grep -E 'FATAL|Exception|Error|fuguang' | cut -c1-260 | head -12") or "没有")
