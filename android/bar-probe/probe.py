"""在模拟器里试：一条系统命令能不能把桌面、应用、锁屏的状态栏都藏掉，下拉、锁屏解锁后还在不在。"""
import base64, io, re, subprocess, time
from PIL import Image
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, errors="replace").stdout.strip()
def say(*a): print("BARLOG", *a, flush=True)
def shot(): return Image.open(io.BytesIO(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)).convert("RGB")
def pic(n):
    i = shot(); W, H = i.size; top = i.crop((0, 0, W, H // 5)); top.thumbnail((480, 480)); b = io.BytesIO(); top.save(b, "JPEG", quality=70); t = base64.b64encode(b.getvalue()).decode()
    for k in range(0, len(t), 4000): print(f"PIC {n} {t[k:k + 4000]}", flush=True)
    # 状态栏那一条里亮度跳得厉害的点数，图标没了就接近 0
    g = i.crop((0, 0, W, bar)).convert("L"); p = g.load(); return sum(abs(p[x, y] - p[x - 1, y]) > 40 for y in range(g.height) for x in range(1, W))
def flags(): return re.findall(r"mDisabled1=(\S+)", sh("dumpsys statusbar"))[:1]
def locked(): return "mDreamingLockscreen=true" in sh("dumpsys window") or "showing=true" in sh("dumpsys window policy | grep -i -A3 keyguard")
def lock(): sh("input keyevent 223"); time.sleep(3); sh("input keyevent 224"); time.sleep(3)
def unlock(): sh("wm dismiss-keyguard"); time.sleep(3)
def ready():
    """安卓 17 的镜像报了开好机，系统服务还要一阵才齐。"""
    for _ in range(60):
        ok = sh("getprop sys.boot_completed") == "1" and "not found" not in sh("service check input; service check statusbar; service check package; service check window")
        if ok and subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout[:4] == b"\x89PNG": time.sleep(10); return
        time.sleep(5)
    say("等了五分钟还截不了图")
ready()
bar = int((re.findall(r"statusBars.*?frame=\[0,0\]\[\d+,(\d+)\]", sh("dumpsys window")) or ["80"])[0])
sh("settings put system screen_off_timeout 600000; locksettings set-disabled false; input keyevent 224; wm dismiss-keyguard"); time.sleep(3)
say("安卓", sh("getprop ro.build.version.release"), "状态栏高", bar)
def tour(tag):
    sh("input keyevent 3"); time.sleep(3); say(tag, "桌面", pic(tag + "-home"), flags())
    sh("am start -a android.settings.SETTINGS"); time.sleep(4); say(tag, "设置", pic(tag + "-app"), flags())
    lock(); say(tag, "锁屏", pic(tag + "-lock"), "锁着" if locked() else "没锁", flags())
    unlock(); say(tag, "解锁后", pic(tag + "-after"), flags())
tour("before")
say("命令", sh("cmd statusbar send-disable-flag system-icons clock notification-icons") or "ok")
time.sleep(1); tour("hidden")
sh("input keyevent 3; cmd statusbar expand-notifications"); time.sleep(3); say("hidden 下拉", pic("hidden-shade")); sh("cmd statusbar collapse"); time.sleep(2)
say("收起后", pic("hidden-collapsed"), flags())
lock(); sh("cmd statusbar send-disable-flag none"); time.sleep(2); say("锁屏上恢复", pic("restore-lock"), flags())
