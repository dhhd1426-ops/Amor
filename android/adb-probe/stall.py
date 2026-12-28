"""没响应的那次在模拟器里重走：流沙主题、小窗、开着无线调试、拉开思考过程。用法：stall.py <安装包>。结果 /tmp/tr/report.txt。"""
import os, re, sys, time, types
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "probe.py")).read()
# 借 probe.py 装包、授权那一段
exec(compile(src.split('for op, t in (("two"')[0], "probe.py", "exec"))

MAIN = f"{P}/.MainActivity"
TAG = ""; _shot = shot


def shot(n): _shot(TAG + n)


def adb(*a):
    try: return subprocess.run(["timeout", "60", "adb", *a], capture_output=True, text=True, errors="replace").stdout.strip()
    except Exception as e: return str(e)


def op(name, t=40, **k):
    ex = " ".join(f"--el {a} {b}" for a, b in k.items())
    sh(f"run-as {P} rm -f files/probe.txt; am broadcast --receiver-foreground -n {P}/.AdbProbe --es op {name} {ex}"); end = time.time() + t
    while time.time() < end:
        x = sh(f"run-as {P} cat files/probe.txt")
        if f"== {name} 完" in x: return x.replace(f"== {name} 完", "").strip()
        time.sleep(1)
    return "(没回话)"


def anr(): return sh("logcat -d -b events | grep am_anr | grep fuguang | cut -c1-300") or "没有"


def tell(n):
    say(f"==== {n}\n无响应：{anr()}\n" + op("stall")[:2600] + "\n崩溃 " + (sh("logcat -d -b crash | grep -E 'FATAL|Exception|Error|fuguang' | cut -c1-260 | head -8") or "没有")); sh("logcat -c -b crash"); sh("logcat -c -b events"); op("limit")


def task(): 
    m = re.search(r"taskId=(\d+)[^\n]*fuguang", sh("am stack list")) or re.search(r"#(\d+)[^\n]*fuguang", sh("dumpsys activity activities | grep 'Task{'")); return m[1] if m else ""


def size(l, t, r, b): return sh(f"cmd activity task resize {task()} {l} {t} {r} {b}")


sh("settings put global enable_freeform_support 1; settings put global force_resizable_activities 1; settings put global development_settings_enabled 1")
w, h = map(int, re.search(r"(\d+)x(\d+)", sh("wm size"))[0].split("x")); say("屏", w, h)
sh(f"am start -n {MAIN}"); time.sleep(5)
s = op("seed"); say(s); conv = s.split("对话 ")[-1].strip()
say("无障碍", op("eye")); sh(f"am force-stop {P}")
def alive(n):
    t = time.time(); x = sh("uptime; pidof system_server fuguang com.fuguang.lueying; dumpsys activity activities | grep -m3 -E 'topResumed|mBounds' | cut -c1-160; top -b -n 1 -m 6 -o PID,%CPU,ARGS | tail -7 | cut -c1-90", 20); say(f"-- {n}（{time.time() - t:.1f} 秒）\n{x}")


def stacks():
    q = sh("pidof " + P, 15); adb("root"); time.sleep(2); sh(f"kill -3 {q}", 15); time.sleep(6)
    x = sh("ls -t /data/anr | head -1", 15); y = sh(f"cat /data/anr/{x}", 20); m = re.search(r'"main".*?(?=\n\n)', y, re.S); r = re.search(r'"RenderThread".*?(?=\n\n)', y, re.S)
    say("主线程", (m[0] if m else y[-600:])[:2500]); say("画面线程", (r[0] if r else "")[:900])


def shake(tid):
    for i in range(8): sh(f"cmd activity task resize {tid} {20 + i * 6} {80 + i * 10} {w - 20 - i * 8} {int(h * (.72 - .04 * (i % 4)))}", 15); time.sleep(.7)


def dress(id):
    global TAG; TAG = id + "-"
    sh(f"am force-stop {P}"); adb("root"); time.sleep(3); adb("wait-for-device")
    x = sh(f"cat {D}/shared_prefs/fuguang.xml"); x = re.sub(r'\s*<string name="skin">[^<]*</string>', "", x).replace("<map>", f'<map><string name="skin">{id}</string>')
    open("/tmp/f.xml", "w").write(x); adb("push", "/tmp/f.xml", "/data/local/tmp/f.xml"); sh(f"cat /data/local/tmp/f.xml > {D}/shared_prefs/fuguang.xml"); say(f"######## 主题 {id}，设备 {adb('devices')[-20:]}")


def end():
    say("闪退", sh("logcat -d -b crash | grep -E 'FATAL|Exception|fuguang' | cut -c1-300 | head -12", 15) or "没有")
    exec(compile(src[src.index("try:\n    from PIL"):], "probe.py", "exec"), globals()); sys.exit()


def live():
    if "emulator" not in adb("devices"): say("!! 模拟器自己断了，后面不跑"); end()


def walk():
    """整屏上拉开思考过程、来回改屏幕大小、收起再打开、等授权时底下的应用停着。"""
    hit("查看思考过程") or hit("思考了"); time.sleep(3); shot("think"); time.sleep(5); tell("拉开思考过程"); live()
    for i in range(8): sh(f"wm size {w - 8 * (i % 4)}x{h - 40 * (i % 4)}", 15); time.sleep(.9)
    sh("wm size reset"); time.sleep(3); shot("size"); alive("改大小后"); tell("来回改大小"); live()
    for _ in range(4): sh("input keyevent 3", 15); time.sleep(1.2); sh(f"am start -n {MAIN}", 15); time.sleep(2)
    shot("again"); tell("收起再打开四次"); live()


def ask():
    # 上下分屏的办法模拟器也不稳：让系统设置在前面停住不动，Amor 的无障碍照样要看它
    sh("am start -a android.settings.SETTINGS"); time.sleep(4); say(op("ask")); time.sleep(3); shot("ask")
    sp = sh("pidof com.android.settings").split(); adb("root"); time.sleep(2); adb("wait-for-device")
    [sh(f"kill -STOP {q}", 15) for q in sp]; sh(f"am start -n {MAIN}", 15); time.sleep(12); [sh(f"kill -CONT {q}", 15) for q in sp]; time.sleep(4); tell(f"等授权，系统设置停着 {sp}"); live()


dress("light"); sh(f"am start -n {MAIN} --es conv {conv}"); time.sleep(12); op("limit"); walk(); ask()
dress("grad"); sh('logcat -c -b events'); sh(f'am start -n {MAIN} --es conv {conv}'); time.sleep(3); op('limit'); time.sleep(3); shot("first"); time.sleep(22); shot("full"); tell("流沙刚打开"); live(); walk()
sh("input keyevent 3"); time.sleep(2); say(sh(f"am start --windowingMode 5 -n {MAIN} --es conv {conv}")[-200:]); time.sleep(8); shot("small"); tell("小窗")
end()
