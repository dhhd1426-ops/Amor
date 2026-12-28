"""没响应的那次在模拟器里重走：流沙主题、小窗、开着无线调试、拉开思考过程。用法：stall.py <安装包>。结果 /tmp/tr/report.txt。"""
import os, re, sys, time, types
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "probe.py")).read()
# 借 probe.py 装包、授权那一段
exec(compile(src.split('for op, t in (("two"')[0], "probe.py", "exec"))

MAIN = f"{P}/.MainActivity"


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
adb("root"); time.sleep(3); adb("wait-for-device")
x = sh(f"cat {D}/shared_prefs/fuguang.xml"); x = re.sub(r'\s*<string name="skin">[^<]*</string>', "", x).replace("<map>", '<map><string name="skin">grad</string>')
open("/tmp/f.xml", "w").write(x); adb("push", "/tmp/f.xml", "/data/local/tmp/f.xml"); sh(f"cat /data/local/tmp/f.xml > {D}/shared_prefs/fuguang.xml")

sh('logcat -c -b events'); sh(f'am start -n {MAIN} --es conv {conv}'); time.sleep(3); op('limit'); time.sleep(25); hit('Allow'); time.sleep(2); shot("full"); tell("整屏流沙")
hit("查看思考过程") or hit("思考了"); time.sleep(3); shot("full-think"); time.sleep(5); tell("整屏，拉开思考过程")
sh("input keyevent 3"); time.sleep(2); sh("am start -a android.settings.SETTINGS"); time.sleep(3)
say(sh(f"am start --windowingMode 5 -n {MAIN} --es conv {conv}")[-200:]); time.sleep(4); say("小窗", task(), size(20, 80, w - 20, int(h * .72))); time.sleep(6); shot("small"); tell("小窗")
hit("查看思考过程") or hit("思考了"); time.sleep(3); shot("small-think"); time.sleep(5); tell("小窗，拉开思考过程")
for i in range(8): size(20 + i * 6, 80 + i * 10, w - 20 - i * 8, int(h * (.72 - .04 * (i % 4)))); time.sleep(.7)
shot("small-size"); tell("小窗来回改大小")
for _ in range(3): sh("input keyevent 3"); time.sleep(1.5); sh(f"am start -n {MAIN}"); time.sleep(2.5)
tell("小窗收起再打开")
say(op("ask")); time.sleep(2)
# 底下那个应用停住不动（后台被冻住时就是这样），上面 Amor 照常点
sp = sh("pidof com.android.settings").split(); adb("root"); time.sleep(2); adb("wait-for-device"); [sh(f"kill -STOP {q}") for q in sp]
for i in range(6): sh(f"input tap {w // 2} {int(h * (.3 + .03 * i))}"); time.sleep(1.5)
shot("ask"); [sh(f"kill -CONT {q}") for q in sp]; time.sleep(6); tell(f"等授权，底下的应用停着 {sp}")
say("闪退", sh("logcat -d -b crash | grep -E 'FATAL|Exception|fuguang' | cut -c1-300 | head -12") or "没有")
exec(compile(src[src.index("try:\n    from PIL"):], "probe.py", "exec"))
