"""模拟器里把「隐藏状态栏」的授权整条走一遍：点去授权 → 自己点进无线调试 → 自己读码配对 → 状态栏藏掉。安装包里把「是不是小米」改成了真。"""
import base64, io, re, subprocess, sys, time
from PIL import Image
P = "com.fuguang.lueying"
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, errors="replace").stdout.strip()
def say(*a): print("BARLOG", *a, flush=True)
def pic(n):
    i = Image.open(io.BytesIO(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)).convert("RGB"); i.thumbnail((360, 800)); b = io.BytesIO(); i.save(b, "JPEG", quality=60); t = base64.b64encode(b.getvalue()).decode()
    for k in range(0, len(t), 4000): print(f"PIC {n} {t[k:k + 4000]}", flush=True)
def tree():
    sh("uiautomator dump --windows /sdcard/w.xml"); return sh("cat /sdcard/w.xml")
def prefs(): return sh(f"run-as {P} cat shared_prefs/duo.xml")
def flags(): return re.findall(r"mDisabled[12]=\S+", sh("dumpsys statusbar"))[:2]
def ready():
    """安卓 17 的镜像报了开好机，系统服务还要一阵才齐。"""
    for _ in range(60):
        ok = sh("getprop sys.boot_completed") == "1" and "not found" not in sh("service check input; service check statusbar; service check package; service check window")
        if ok and subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout[:4] == b"\x89PNG": time.sleep(10); return
        time.sleep(5)
    say("等了五分钟还截不了图")
ready()
# 换成中文：自动点按认的是字，安卓 17 改过这几个字
subprocess.run(["adb", "root"], capture_output=True); time.sleep(4); subprocess.run(["adb", "wait-for-device"])
sh("setprop persist.sys.locale zh-CN; setprop sys.boot_completed 0; stop; sleep 2; start")
for _ in range(60):
    time.sleep(3)
    if sh("getprop sys.boot_completed") == "1": break
time.sleep(5); ready(); subprocess.run(["adb", "unroot"], capture_output=True); time.sleep(4); subprocess.run(["adb", "wait-for-device"])
say("安卓", sh("getprop ro.build.version.release"), sh("getprop persist.sys.locale"))
say(subprocess.run(["adb", "install", "-r", "-g", sys.argv[1]], capture_output=True, text=True).stdout.strip()[-60:])
sh("settings put system screen_off_timeout 1800000; settings put global development_settings_enabled 1; svc wifi enable; input keyevent 224; wm dismiss-keyguard; settings put secure immersive_mode_confirmations confirmed")
say("wifi", sh("dumpsys wifi | grep -m1 'mWifiInfo' | cut -c1-120"))
# 双机互联开过一次口子的样子：记着端口，但没授权。以前这样就不弹「去授权」
open("/tmp/duo.xml", "w").write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><string name="gate-port">40123</string></map>\n')
subprocess.run(["adb", "push", "/tmp/duo.xml", "/data/local/tmp/duo.xml"], capture_output=True)
sh(f"run-as {P} mkdir -p shared_prefs; cat /data/local/tmp/duo.xml | run-as {P} sh -c 'cat > shared_prefs/duo.xml'")
say("先放的", prefs())
def find(pat, x=None):
    m = re.search(r'text="(' + pat + r')"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x or tree())
    if m: a = list(map(int, m.groups()[1:])); return m[1], (a[0] + a[2]) // 2, (a[1] + a[3]) // 2
def hit(pat):
    for _ in range(4):
        m = find(pat)
        if m: sh(f"input tap {m[1]} {m[2]}"); return m[0]
        time.sleep(2)
    say("没找到", pat); return None
def calm():
    """头一次打开慢，会弹「没有响应」。给回「去授权」在哪儿。"""
    for _ in range(12):
        x = tree(); m = find("去授权", x)
        if m: return m[1:]
        w = find("Wait|等待", x)
        if w: sh(f"input tap {w[1]} {w[2]}")
        time.sleep(5)
def result(tag):
    for i in range(12):
        time.sleep(4)
        if "bar-lock" in prefs(): break
    time.sleep(3); pic(tag + "-after"); say(tag, "系统记着", flags())
    m = re.search(r'name="bar-log">([^<]*)', prefs()); say(tag, "App 记录：\n" + (m[1] if m else "没有"))
    say(tag, "Duo 记录\n" + sh(f"run-as {P} cat files/duo-log.txt")[-900:]); say(tag, "闪退", sh("logcat -d -b crash | head -30"))
sh("logcat -c"); sh(f"am start -n {P}/.MainActivity"); time.sleep(14)
at = calm(); say("去授权在", at); pic("1-open"); sh("input keyevent 3")
# 这个 Wi-Fi 先点过「始终允许」，后面开无线调试就不再问
sh("settings put global adb_wifi_enabled 1"); time.sleep(4); say("点", hit("始终允许[^\"]*"), hit("允许")); time.sleep(2); sh("settings put global adb_wifi_enabled 0")

# 第一回：没开无障碍，在通知里填。uiautomator 会把别的无障碍服务挤下线，所以只能在这一回用
sh("logcat -c"); sh(f"am start -n {P}/.MainActivity"); time.sleep(5)
say("一 点", hit("去授权")); time.sleep(6); sh("settings put global adb_wifi_enabled 1"); time.sleep(3)
say("一 点", hit("无线调试")); time.sleep(4); say("一 点", hit("[^\"]*配对码[^\"]*设备")); time.sleep(6)
m = find("\\d{6}"); pic("a1-code"); sh("cmd statusbar expand-notifications"); time.sleep(3); pic("a2-shade")
say("一 点", hit("填配对码")); time.sleep(2)
if m: sh(f"input text {m[0]}"); time.sleep(1); pic("a3-typed"); sh("input keyevent 66")
time.sleep(3); sh("cmd statusbar collapse"); result("一")

# 第二回：清干净，开着无障碍，只点「去授权」和开关，别的它自己来
sh("cmd statusbar send-disable-flag none; pkill -f amor_shell; pkill -f amor_bar; settings put global adb_wifi_enabled 0")
sh(f"pm clear {P}; pm grant {P} android.permission.POST_NOTIFICATIONS"); time.sleep(2)
sh(f"settings put secure enabled_accessibility_services {P}/{P}.PhoneA11y; settings put secure accessibility_enabled 1"); time.sleep(6)
sh("logcat -c"); sh(f"am start -n {P}/.MainActivity"); time.sleep(20); pic("b1-open")
sh(f"input tap {at[0]} {at[1]}"); time.sleep(6); pic("b2-pill")
W = int(re.search(r"(\d+)x\d+", sh("wm size"))[1]); D = int(re.findall(r"\d+", sh("wm density"))[-1]) / 160
sh(f"input tap {W // 2} {int((24 + 6 + 24) * D)}"); time.sleep(1.5); pic("b3-pad")
sh("settings put global adb_wifi_enabled 1"); time.sleep(5); pic("b4-wait"); result("二")
sh("input keyevent 3"); time.sleep(3); pic("b5-home")
# 图标没冒出来时，无障碍那边不该误报；停掉再放出图标，它该看得见
for _ in range(2): sh("cmd statusbar expand-notifications"); time.sleep(3); sh("cmd statusbar collapse"); time.sleep(4)
say("收起后的记录", re.findall(r"又冒出来[^&]*", prefs()), "\n" + sh("cat /data/local/tmp/amor-bar.log")[-700:], flags())
sh("cmd statusbar send-disable-flag none; cmd statusbar expand-notifications"); time.sleep(3); sh("cmd statusbar collapse"); time.sleep(6)
say("放出图标后", re.findall(r"又冒出来[^&]*", prefs()), flags()); pic("b5-shown")
sh("input keyevent 223"); time.sleep(3); sh("input keyevent 224"); time.sleep(4); pic("b6-lock"); say("锁屏后", flags()); sh("wm dismiss-keyguard"); time.sleep(2)
sh(f"am start -n {P}/.MainActivity"); time.sleep(5); pic("b7-again"); say("锁屏记录", re.findall(r"锁屏.*", prefs())[-3:])
