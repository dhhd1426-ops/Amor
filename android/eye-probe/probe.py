"""模拟器里把桌面沙眼走一遍。授权那段不走配对：口令先写进 App，再直接用 adb 拉起授权进程。安装包里把「是不是小米」改成了真。"""
import base64, io, re, subprocess, sys, time
from PIL import Image
P = "com.fuguang.lueying"; KEY = "a" * 64
def sh(c):
    try: return subprocess.run(["adb", "shell", c], capture_output=True, text=True, errors="replace", timeout=45).stdout.strip()
    except subprocess.TimeoutExpired: print("EYELOG 卡住了：", c[:160], flush=True); return ""
def say(*a): print("EYELOG", *a, flush=True)
def shot():
    try: return Image.open(io.BytesIO(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=45).stdout)).convert("RGB")
    except Exception as e: print("EYELOG 截不了图：", type(e).__name__, flush=True); return Image.new("RGB", (884, 1920))
def pic(n, box=None, w=420):
    i = shot(); i = i.crop(box) if box else i; i.thumbnail((w, 900)) if not box else None; b = io.BytesIO(); i.save(b, "JPEG", quality=80); t = base64.b64encode(b.getvalue()).decode()
    for k in range(0, len(t), 4000): print(f"PIC {n} {t[k:k + 4000]}", flush=True)
def mouse(x, y, on): subprocess.run(["adb", "emu", "event", "mouse", str(int(x * PS[0] / 884)), str(int(y * PS[1] / 1920)), "0", "1" if on else "0"], capture_output=True)
PS = [884, 1920]
def reading(): return sh("ls -l /proc/$(pidof amor_eye)/fd 2>/dev/null | grep -c /dev/input") or "0"
def front(): return sh("dumpsys window displays | grep -m1 mCurrentFocus")
def cpu(p): return sh(f"cat /proc/$(pidof {p})/stat | cut -d' ' -f14,15")
def anr(n):
    say("没反应", n, sh("logcat -d -b events -s am_anr am_kill | tail -4")[-600:] or "没有")
    t = sh("su 0 sh -c 'cat $(ls -t /data/anr/anr_* 2>/dev/null | head -1)' 2>/dev/null"); i = t.find('"main" prio'); print("EYELOG 主线程\n" + t[i:i + 3500] if i >= 0 else "EYELOG 没有卡住的记录", flush=True)
sh("settings put system screen_off_timeout 1800000; input keyevent 224; wm dismiss-keyguard; wm size 884x1920; wm density 354; settings put secure immersive_mode_confirmations confirmed")
PS[:] = [int(v) for v in re.findall(r"Physical size: (\d+)x(\d+)", sh("wm size"))[0]]; say("模拟器自己的屏", PS)
W, H, D = 884, 1920, 354 / 160   # 模拟器的屏最高约 1920 像素，按小米的 dp 等比缩
say(subprocess.run(["adb", "install", "-r", "-g", sys.argv[1]], capture_output=True, text=True).stdout.strip()[-60:])
sh(f"appops set {P} SYSTEM_ALERT_WINDOW allow")
open("/tmp/duo.xml", "w").write(f'<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><string name="gate-port">40123</string><string name="gate-key">{KEY}</string><string name="bar-ask">3</string></map>\n')
subprocess.run(["adb", "push", "/tmp/duo.xml", "/data/local/tmp/duo.xml"], capture_output=True)
sh(f"run-as {P} mkdir -p shared_prefs; cat /data/local/tmp/duo.xml | run-as {P} sh -c 'cat > shared_prefs/duo.xml'")
sh("logcat -c"); sh(f"am start -n {P}/.MainActivity"); time.sleep(12)
apk = sh(f"pm path {P}").split(":", 1)[1].strip()
sh(f"trap '' HUP; nohup setsid env CLASSPATH='{apk}' AMOR_K={KEY} app_process /system/bin --nice-name=amor_shell {P}.DuoShell 40123 </dev/null >/data/local/tmp/amor_shell.log 2>&1 & sleep 3")
time.sleep(8); say("进程", "amor_shell", sh("pidof amor_shell"), "amor_eye", sh("pidof amor_eye"), sh("cat /data/local/tmp/amor_shell.log")[-300:])
say("在 Amor 里", front(), "开着触摸屏", reading()); pic("0-amor")
def cold(k): sh(f"am force-stop {P}"); time.sleep(2); say("冷启动", k, sh(f"am start -W -n {P}/.MainActivity | grep -E 'TotalTime|WaitTime'"), "load", sh("cat /proc/loadavg")); time.sleep(8); say(front()[-90:])
anr("第一次打开")
sh("input keyevent 3"); time.sleep(5); say("回桌面", front(), "开着触摸屏", reading(), "eye", sh("pidof amor_eye")); pic("1-home")
say("窗口", re.findall(r"Window\{\S+ u0 Amor 沙眼\}", sh("dumpsys window windows"))[:1], sh("dumpsys window windows | grep -A12 '沙眼' | grep -E 'mAttrs|alpha|Frame' | head -5"))
E = (int(W - 140 * D), 0, W, int(50 * D))
pic("2-rest", E)
for n, x, y in (("left", 20, 60), ("down", W - 25 * D, H * .55), ("leftdown", 60, H * .5), ("right", W - 4, 70)):
    mouse(x, y, 1); time.sleep(.35); pic("3-" + n, E); mouse(x, y, 0); time.sleep(.55); pic("3-" + n + "-lift", E); time.sleep(2.2)
sh("input keyevent 3"); time.sleep(2)
x, y = W * .5, H * .42
for v in (1, 0, 1, 0): mouse(x, y, v); time.sleep(.06)
time.sleep(.75); pic("4-heart", E); time.sleep(3)
sh("dumpsys battery unplug; dumpsys battery set level 6"); time.sleep(1.5); pic("p-电量6", E); sh("dumpsys battery set level 60; dumpsys battery set ac 1"); time.sleep(1.5); pic("p-充电", E); sh("dumpsys battery reset; dumpsys battery unplug; dumpsys battery set level 80"); time.sleep(3)
sh("cmd notification post -S bigtext -t Hi tag1 hello"); time.sleep(.1); pic("p-消息", E); say("通知那一行", sh("logcat -d -b events -v raw -s notification_enqueue | tail -2")[-500:]); time.sleep(3)
subprocess.run(["adb", "emu", "sensor", "set", "light", "2"]); time.sleep(1.5); pic("p-暗", E); subprocess.run(["adb", "emu", "sensor", "set", "light", "20000"]); time.sleep(2.5); pic("p-亮", E); subprocess.run(["adb", "emu", "sensor", "set", "light", "300"])
for k in range(8): subprocess.run(["adb", "emu", "sensor", "set", "acceleration", "30:30:9" if k % 2 else "-30:-30:9"], capture_output=True); time.sleep(.08)
subprocess.run(["adb", "emu", "sensor", "set", "acceleration", "0:9.8:0"], capture_output=True); pic("p-摇", E); time.sleep(8)
for k in range(4): mouse(W - 25 * D, 22 * D, 1); time.sleep(.05); mouse(W - 25 * D, 22 * D, 0); time.sleep(.25)
time.sleep(.1); pic("p-摸四下", E); time.sleep(.3); pic("p-摸四下b", E); time.sleep(3)
def burst(c, n, k, t0=0.0):
    b = subprocess.Popen(["adb", "shell", f"screenrecord --time-limit 4 --bit-rate 12000000 /data/local/tmp/{n}.mp4"]); time.sleep(1.2); sh(c); b.wait(); time.sleep(.6)
    subprocess.run(["adb", "pull", f"/data/local/tmp/{n}.mp4", f"/tmp/{n}.mp4"], capture_output=True); subprocess.run(f"rm -rf /tmp/f; mkdir /tmp/f; ffmpeg -loglevel error -i /tmp/{n}.mp4 -vf 'fps=12,crop=iw*.55:ih*.09:iw*.45:0,scale=420:-1,tile=3x{k}' -frames:v 1 /tmp/f/a.jpg", shell=True)
    b = open("/tmp/f/a.jpg", "rb").read(); t = base64.b64encode(b).decode()
    for i in range(0, len(t), 4000): print(f"PIC {n} {t[i:i + 4000]}", flush=True)
try:
    burst("am start -a android.intent.action.SHOW_ALARMS", "s-散", 14); time.sleep(1); burst("input keyevent 3", "s-聚", 14)
except Exception as e: say("录屏没成", e)
time.sleep(10)
fr = lambda: re.findall(r"Total frames rendered: (\d+)", sh(f"dumpsys gfxinfo {P}")); f0 = fr(); time.sleep(20); say("20 秒里 Amor 画了几帧", f0, fr())
time.sleep(1); a = [cpu("amor_eye"), cpu(P)]; time.sleep(20); b = [cpu("amor_eye"), cpu(P)]; say("没人碰 20 秒，两个进程的 CPU 滴答", a, b)
sh("cmd statusbar expand-notifications"); time.sleep(3); say("下拉", front(), "开着触摸屏", reading()); pic("5-shade"); sh("cmd statusbar collapse"); time.sleep(3); say("收起", reading()); pic("5-back", E)
def idle20(n): f0 = fr(); a = cpu(P); time.sleep(20); say(n, "20 秒：帧", f0, fr(), "CPU 滴答", a, cpu(P))
fr = lambda: re.findall(r"Total frames rendered: (\d+)", sh(f"dumpsys gfxinfo {P}"))
sh("am start -a android.settings.SETTINGS"); time.sleep(5); say("系统设置里（系统不许浮窗）", front(), "开着触摸屏", reading()); idle20("系统设置")
sh("input keyevent 3; am start -a android.intent.action.SHOW_ALARMS"); time.sleep(6); say("时钟里", front(), "开着触摸屏", reading()); pic("a-时钟", None); idle20("时钟")
say("窗浓度", re.findall(r"(?s)u0 Amor 沙眼\}.{0,900}", sh("dumpsys window windows"))[:1]); say("状态栏深浅", sh("dumpsys window displays | grep -n 'Appearance'")[:600])
mouse(60, H * .5, 1); time.sleep(.35); pic("a-时钟看左下", E); mouse(60, H * .5, 0); time.sleep(3)
sh("cmd uimode night yes"); sh("input keyevent 3; am start -a android.intent.action.SHOW_ALARMS"); time.sleep(6); pic("a-时钟夜里", None); sh("cmd uimode night no")
W4 = "dumpsys window displays | grep -E 'AppearanceRegion|mLastAppearance=|type=ime' | cut -c1-200"
def kb(n): say(n, front()[-60:], "开着触摸屏", reading(), sh("dumpsys input_method | grep -m1 -o 'mInputShown=[a-z]*'"), "\n" + sh(W4))
def ime(): return "visible=true" in sh("dumpsys window displays | grep type=ime")
def tapd(x, y):
    mouse(x, y, 1); time.sleep(.06); mouse(x, y, 0); time.sleep(1.5)
    if not ime(): say("鼠标没点开键盘，改用注入，再碰一下空白处"); sh(f"input tap {int(x)} {int(y)}"); mouse(W * .5, H * .12, 1); time.sleep(.06); mouse(W * .5, H * .12, 0)
    for _ in range(12):
        if ime(): break
        time.sleep(.25)
    a = time.time(); n = 0
    while reading() != "0" and time.time() - a < 6: n += 1
    if reading() != "0": mouse(W * .5, H * .12, 1); time.sleep(.3); say("键盘晚出来，再按下去那一下", "开着", reading()); mouse(W * .5, H * .12, 0)
    say("键盘露面以后多久关掉触摸屏", round(time.time() - a, 2), "秒", "键盘", ime(), "开着", reading())
sh("settings put secure show_ime_with_hard_keyboard 1"); sh(f"am start -n {P}/.MainActivity"); time.sleep(4); kb("Amor 里"); tapd(W * .4, H * .85); time.sleep(.9); say("点了 0.9 秒", reading()); time.sleep(2)
kb("键盘出来"); pic("a-键盘", None); sh("input keyevent 4"); time.sleep(3.5); kb("键盘收了")
sh("am start -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact"); time.sleep(6); kb("浅色页面"); pic("b-浅色", None); pic("b-浅色眼", E); tapd(W * .5, H * .42); time.sleep(3); kb("浅色页面点输入框"); pic("b-浅色键盘", None); sh("input keyevent 4"); time.sleep(3.5); kb("浅色页面收键盘"); sh("am start -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact"); time.sleep(6); sh(f"input tap {int(W * .5)} {int(H * .42)}"); time.sleep(4); say("没碰屏幕键盘自己出来", ime(), "开着", reading()); mouse(W * .5, H * .12, 1); time.sleep(.4); say("再按下去那一下", ime(), "开着", reading()); mouse(W * .5, H * .12, 0); time.sleep(1.5); say("松开以后", ime(), "开着", reading()); sh("input keyevent 4"); time.sleep(3); say("收了键盘", ime(), "开着", reading()); sh("input keyevent 3"); time.sleep(2)
sh("am broadcast -a eye.demo --es n diag"); time.sleep(1); say("诊断", sh("logcat -d -s EYEDIAG | tail -30")); say("被挡的点击", sh("logcat -d | grep -i 'untrusted touch' | tail -3") or "没有")
sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1; am start -a android.intent.action.SHOW_ALARMS"); time.sleep(5); pic("a-横屏", None, 700); sh("settings put system user_rotation 0"); time.sleep(3)
sh("input keyevent 3"); time.sleep(3); sh("input keyevent 223"); time.sleep(3); say("熄屏", "开着触摸屏", reading()); sh("input keyevent 224"); time.sleep(3); say("亮屏", front(), "开着触摸屏", reading()); pic("7-lock"); sh("wm dismiss-keyguard"); time.sleep(3); say("解锁", front(), "开着触摸屏", reading()); pic("7-home", E)
sh("pkill -f '^amor_eye'"); time.sleep(8); say("杀掉以后又起来了", sh("pidof amor_eye"), reading())
sh(f"am force-stop {P}"); time.sleep(3); say("Amor 停掉后，读触摸屏的还在吗", sh("pidof amor_eye") or "没了", "logcat", sh("pgrep -fa input_focus ; ps -A -o PID,PPID,ARGS | grep -E 'amor_|logcat|[ ]cat' | grep -v grep") or "没了")
sh("input keyevent 3; am start -a android.settings.SETTINGS"); time.sleep(3); sh("input keyevent 3"); time.sleep(2); say("焦点再换过以后", sh("pgrep -fa input_focus ; ps -A -o PID,PPID,ARGS | grep -E 'amor_|logcat|[ ]cat' | grep -v grep") or "没了")
sh(f"am start -n {P}/.MainActivity"); time.sleep(9)
import xml.etree.ElementTree as X
say("闪退", sh("logcat -d -b crash | head -40") or "没有")
for n, w, h, d in (("open", 1866, 1408, 320), ("fold", 1080, 1707, 364)):
    sh(f"wm size {w}x{h}; wm density {d}"); time.sleep(5); sh("input keyevent 3"); time.sleep(5); pic("8-" + n, None, 700); say(n, front(), reading())

sh("wm size 884x1920; wm density 354"); time.sleep(5); sh("input keyevent 3"); time.sleep(4)
sh("am broadcast -a eye.demo --es n big"); time.sleep(1); B = (int(W - 345 * D), 0, W, int(115 * D))
for n in ("助理", "会困", "偷看", "双机", "进度", "天气", "到点", "听歌", "养熟", "节日"):
    sh(f"am broadcast -a eye.demo --es n {n}"); time.sleep({"会困": 1.6, "天气": .9, "双机": .1, "养熟": .3}.get(n, .8)); pic("d-" + n, B); time.sleep(4.5)
for n, l in (("对眼", (.9,)), ("媚眼", (.35,)), ("怀疑", (.8, 1.7)), ("硬撑", (2.2, 2.9, 4.3)), ("电量", (1.2,))):
    for k in l: sh(f"am broadcast -a eye.demo --es n {n}"); time.sleep(k); pic(f"e-{n}{k}", B); time.sleep(8 if n == "硬撑" else 5)
for n, x, y in (("中间", W - 95 * D, 70 * D), ("左边", 20, H * .5), ("右下", W - 6, H * .3)): mouse(x, y, 1); time.sleep(.4); pic("e-手指" + n, B); mouse(x, y, 0); time.sleep(3)
sh("am broadcast -a eye.demo --es n one"); time.sleep(2.5); pic("e-一只", B); sh("am broadcast -a eye.demo --es n two"); time.sleep(2.5); pic("e-换回一对", B)
sh("am broadcast -a eye.demo --es n small")
sh(f"am start -n {P}/.MainActivity"); time.sleep(4); sh("am broadcast -a eye.demo --es n sheet"); time.sleep(3); pic("9-设置", None, 700)
for n, w, h, d in (("9-展开", 1866, 1408, 320), ("9-合上", 1080, 1707, 364)): sh(f"wm size {w}x{h}; wm density {d}"); time.sleep(6); sh("am broadcast -a eye.demo --es n sheet"); time.sleep(2); pic(n, None, 700)
say("最后再看闪退", sh("logcat -d -b crash | head -40") or "没有")
