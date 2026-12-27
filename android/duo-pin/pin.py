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
def pic(n):
    import base64, io
    from PIL import Image
    r = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    try: i = Image.open(io.BytesIO(r)).convert("RGB")
    except Exception as e: return say("图", n, e)
    i.thumbnail((540, 1200)); b = io.BytesIO(); i.save(b, "JPEG", quality=60); t = base64.b64encode(b.getvalue()).decode()
    for k in range(0, len(t), 4000): print(f"PIC {n} {t[k:k + 4000]}", flush=True)
SEQ = (("滑一次", (up,)), ("滑两次", (up, up)), ("停住一次", (hold,)), ("停住两次", (hold, hold)), ("滑一次再停住", (up, hold)), ("快滑四次", (up,) * 4))
seen = False
# 0 什么都不加；1 系统的固定应用；3 shell 关掉主屏和最近任务手势
# 4 无障碍服务接管触摸；5 再放开，确认能恢复
def side(): sh(f"input swipe 2 {H//2} {W//2} {H//2} 160")
def down(): sh(f"input swipe {W//2} 2 {W//2} {H//2} 160")
for pin, SQ in ((4, SEQ + (("左边侧滑", (side,)), ("下拉通知", (down,)), ("点一下", (lambda: sh(f"input tap {W//2} {H//2}"),)))), (5, SEQ[:1])):
    for name, acts in SQ:
        sh("input keyevent 3"); time.sleep(1); sh("am force-stop p.pin; settings put secure enabled_accessibility_services none; logcat -c"); time.sleep(1)
        sh("settings put secure enabled_accessibility_services p.pin/p.Hold; settings put secure accessibility_enabled 1"); time.sleep(2)
        sh("am start -n p.pin/p.Pin --ei pin 4"); time.sleep(4)
        if pin == 5: sh("am start -n p.pin/p.Pin --ei pin 5"); time.sleep(2)
        a = top()
        for f in acts: f(); time.sleep(.35)
        time.sleep(1.8); b = top(); g = re.findall(r"PIN *: (.*)", sh("logcat -d -s PIN AndroidRuntime:E"))
        w = sh("dumpsys window | grep mCurrentFocus")[-80:]
        say(f"pin={pin} {name}: {a} -> {b} {w} | {' ; '.join(g[-9:])}", "拦住" if "p.pin" in b else "漏了")
        if name == "滑一次": pic(f"p{pin}")
say(sh("logcat -d | grep -A8 FATAL | head -20"))
