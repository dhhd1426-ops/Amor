"""模拟器里把「隐藏状态栏」的授权整条走一遍：点去授权 → 自己点进无线调试 → 自己读码配对 → 状态栏藏掉。安装包里把「是不是小米」改成了真。"""
import base64, io, re, subprocess, sys, time
from PIL import Image
P = "com.fuguang.lueying"
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, errors="replace").stdout.strip()
def say(*a): print("BARLOG", *a, flush=True)
def pic(n):
    i = Image.open(io.BytesIO(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)).convert("RGB"); i.thumbnail((360, 800)); b = io.BytesIO(); i.save(b, "JPEG", quality=60); t = base64.b64encode(b.getvalue()).decode()
    for k in range(0, len(t), 4000): print(f"PIC {n} {t[k:k + 4000]}", flush=True)
def tap(*names):
    sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml")
    for n in names:
        m = re.search(r'text="' + n + r'"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if m: a = list(map(int, m.groups())); sh(f"input tap {(a[0]+a[2])//2} {(a[1]+a[3])//2}"); return n
    say("没找到", names, re.findall(r'text="([^"]+)"', x)[:14]); return None
def tree():
    sh("uiautomator dump --windows /sdcard/w.xml"); return sh("cat /sdcard/w.xml")
def prefs(): return sh(f"run-as {P} cat shared_prefs/duo.xml")
def flags(): return re.findall(r"mDisabled[12]=\S+", sh("dumpsys statusbar"))[:2]
# 换成中文：自动点按认的是字，安卓 17 改过这几个字
subprocess.run(["adb", "root"], capture_output=True); time.sleep(4); subprocess.run(["adb", "wait-for-device"])
sh("setprop persist.sys.locale zh-CN; setprop sys.boot_completed 0; stop; sleep 2; start")
for _ in range(60):
    time.sleep(3)
    if sh("getprop sys.boot_completed") == "1": break
time.sleep(15); subprocess.run(["adb", "unroot"], capture_output=True); time.sleep(4); subprocess.run(["adb", "wait-for-device"])
say("安卓", sh("getprop ro.build.version.release"), sh("getprop persist.sys.locale"))
say(subprocess.run(["adb", "install", "-r", "-g", sys.argv[1]], capture_output=True, text=True).stdout.strip()[-60:])
sh("settings put system screen_off_timeout 1800000; settings put global development_settings_enabled 1; svc wifi enable; input keyevent 224; wm dismiss-keyguard; settings put secure immersive_mode_confirmations confirmed")
sh(f"settings put secure enabled_accessibility_services {P}/{P}.PhoneA11y; settings put secure accessibility_enabled 1"); time.sleep(8)
say("wifi", sh("dumpsys wifi | grep -m1 'mWifiInfo' | cut -c1-120"))
# 双机互联开过一次口子的样子：记着端口，但没授权。以前这样就不弹「去授权」
open("/tmp/duo.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><string name="gate-port">40123</string></map>\n')
subprocess.run(["adb", "push", "/tmp/duo.xml", "/data/local/tmp/duo.xml"], capture_output=True)
sh(f"run-as {P} mkdir -p shared_prefs; cat /data/local/tmp/duo.xml | run-as {P} sh -c 'cat > shared_prefs/duo.xml'")
say("先放的", prefs())
sh("logcat -c"); sh(f"am start -n {P}/.MainActivity"); time.sleep(14)
def calm():
    for _ in range(12):
        x = tree()
        if "去授权" in x: return
        m = re.search(r'text="(?:Wait|等待)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if m: a = list(map(int, m.groups())); sh(f"input tap {(a[0]+a[2])//2} {(a[1]+a[3])//2}")
        time.sleep(5)
calm(); pic("1-open")
say("点", tap("去授权")); time.sleep(8); pic("2-settings"); say(prefs()[-500:])
# 开关和确认框是人点的
sh("settings put global adb_wifi_enabled 1"); time.sleep(3); pic("3-confirm"); say("点", tap("Allow", "ALLOW", "允许"))
for i in range(12):
    time.sleep(4)
    if i in (0, 2): pic(f"4-wait{i}")
    if "bar-boot" in prefs(): break
time.sleep(3); pic("5-after"); say("系统记着", flags())
m = re.search(r'name="bar-log">([^<]*)', prefs()); say("App 记录：\n" + (m[1] if m else "没有"))
sh("input keyevent 3"); time.sleep(3); pic("6-home")
sh("input keyevent 223"); time.sleep(3); sh("input keyevent 224"); time.sleep(4); pic("6-lock"); say("锁屏后", flags()); sh("wm dismiss-keyguard"); time.sleep(2)
sh(f"am start -n {P}/.MainActivity"); time.sleep(5); pic("7-again"); say("锁屏记录", re.findall(r"锁屏.*", prefs())[-3:])
say("Duo 记录\n" + sh(f"run-as {P} cat files/duo-log.txt")[-900:])
say(sh("logcat -d -b crash | head -30"))

# 第二回：没开无障碍，人自己在小窗里填
def hit(pat):
    for _ in range(4):
        m = re.search(r'text="(' + pat + r')"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tree())
        if m: a = list(map(int, m.groups()[1:])); sh(f"input tap {(a[0]+a[2])//2} {(a[1]+a[3])//2}"); return m[1]
        time.sleep(2)
    say("没找到", pat); return None
sh("cmd statusbar send-disable-flag none; settings put secure enabled_accessibility_services ''; settings put secure accessibility_enabled 0; settings put global adb_wifi_enabled 0")
sh("pkill -f amor_shell"); sh(f"pm clear {P}; appops set {P} SYSTEM_ALERT_WINDOW allow; pm grant {P} android.permission.POST_NOTIFICATIONS"); time.sleep(3)
sh("logcat -c"); sh(f"am start -n {P}/.MainActivity"); time.sleep(12); calm()
say("二 点", hit("去授权")); time.sleep(6); pic("b1-pill")
sh("settings put global adb_wifi_enabled 1"); time.sleep(3); hit("允许|Allow"); time.sleep(2)
say("二 点", hit("无线调试")); time.sleep(4); say("二 点", hit("[^\"]*配对码[^\"]*设备")); time.sleep(4)
m = re.search(r'text="(\d{6})"', tree()); say("二 弹窗上的码", m and "有"); say("二 点", hit("填配对码")); time.sleep(2); pic("b2-pad")
for d in (m[1] if m else ""): hit(d); time.sleep(.3)
time.sleep(2); pic("b3-filled")
for i in range(12):
    time.sleep(4)
    if "bar-boot" in prefs(): break
pic("b4-after"); say("二 系统记着", flags()); m = re.search(r'name="bar-log">([^<]*)', prefs()); say("二 App 记录：\n" + (m[1] if m else "没有"))
say(sh("logcat -d -b crash | head -30"))
