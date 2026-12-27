"""在模拟器里试：全屏时从底边上滑、上滑停住、连着滑，哪种办法拦得住。"""
import re, subprocess, time
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, errors="replace").stdout.strip()
def say(*a): print("PINLOG", *a, flush=True)
subprocess.run(["adb", "install", "-r", "/tmp/pin.apk"])
W, H = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
def top():
    a = sh("dumpsys activity activities"); r = re.search(r"topResumedActivity=.*? u0 (\S+)", a) or re.search(r"ResumedActivity.*? u0 (\S+)", a)
    k = re.search(r"mLockTaskModeState=(\w+)", a); return (r[1] if r else "?") + " " + (k[1] if k else "?")
def up(): sh(f"input swipe {W//2} {H-6} {W//2} {H//2} 160")
def hold():
    x = W // 2; sh(f"input motionevent DOWN {x} {H-6}; " + "; ".join(f"input motionevent MOVE {x} {H-6-i*110}" for i in range(1, 8)) + f"; sleep 1.6; input motionevent UP {x} {H-6-770}")
def texts():
    sh("uiautomator dump /sdcard/u.xml"); return re.findall(r'text="([^"]+)"', sh("cat /sdcard/u.xml"))
def tap(t):
    sh("uiautomator dump /sdcard/u.xml"); m = re.search(r'text="' + t + r'"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', sh("cat /sdcard/u.xml"), re.I)
    if m: a = list(map(int, m.groups())); sh(f"input tap {(a[0]+a[2])//2} {(a[1]+a[3])//2}")
    return bool(m)
say("导航", sh("settings get secure navigation_mode"), W, H)
sh("input keyevent 224; wm dismiss-keyguard; settings put secure immersive_mode_confirmations confirmed")
for pin in (0, 1):
    for m in ("none", "rehide", "toggle", "nav"):
        for name, acts in (("滑两次", (up, up)), ("快滑四次", (up, up, up, up)), ("停住两次", (hold, hold)), ("滑一次再停住", (up, hold))):
            sh("input keyevent 3"); time.sleep(1.5)
            sh(f"am start -n p.pin/p.Pin --es m {m} --ei pin {pin}"); time.sleep(2.5)
            if pin and "PINNED" not in top():
                say("固定的确认框", texts()[:8]); [tap(t) for t in ("Got it", "Start", "OK", "Pin")]; time.sleep(1.5)
            sh("logcat -c"); a = top()
            for f in acts: f(); time.sleep(.35)
            time.sleep(1.8); b = top(); g = re.findall(r"PIN *: (touch.*)", sh("logcat -d -s PIN"))
            say(f"pin={pin} {m} {name}: {a} -> {b} | {g[-1] if g else ''}", "拦住" if "p.pin" in b and (not pin or "PINNED" in b) else "漏了")
            if pin: sh("am task lock stop"); sh("am start -n p.pin/p.Pin --ei pin 2"); time.sleep(1)
