"""常驻进程（DuoShell bar）的「面板收起后重新藏一遍」：不用授权，直接用 adb 拉起来试。模拟器没有控制中心，走的是「通知栏收起也重藏」那条。"""
import io, re, socket, subprocess, sys, time
from PIL import Image
P = "com.fuguang.lueying"
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, errors="replace").stdout.strip()
def say(*a): print("BARLOG 再藏", *a, flush=True)
def flags(): return re.findall(r"mDisabled[12]=\S+", sh("dumpsys statusbar"))[:2]
def icons():
    i = Image.open(io.BytesIO(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)).convert("L")
    g = i.crop((0, 0, i.width, 24)); p = g.load(); return sum(abs(p[x, y] - p[x - 1, y]) > 40 for y in range(g.height) for x in range(1, g.width))
def log(): return sh("cat /data/local/tmp/amor-bar.log")
subprocess.run(["adb", "install", "-r", "-g", sys.argv[1]], capture_output=True)
sh("input keyevent 224; wm dismiss-keyguard; input keyevent 3; cmd statusbar send-disable-flag system-icons clock notification-icons"); time.sleep(3)
apk = sh(f"pm path {P}").split(":", 1)[1].strip()
sh(f"trap '' HUP; CLASSPATH='{apk}' nohup setsid app_process /system/bin --nice-name=amor_bar {P}.DuoShell bar </dev/null >/data/local/tmp/amor-bar.log 2>&1 & sleep 4")
say("起来了", log(), flags(), "进程", sh("pidof amor_bar"), "图标", icons())
for n in range(3):
    sh("cmd statusbar expand-notifications"); time.sleep(3); a = log().count("重新藏了一遍"); sh("cmd statusbar collapse")
    seen = []; t = time.time()
    while time.time() - t < 4: seen.append(icons())
    say(f"第 {n + 1} 回收起，藏了 {log().count('重新藏了一遍') - a} 遍", flags(), "图标", seen)
subprocess.run(["adb", "forward", "tcp:7788", "localabstract:amor_bar"], capture_output=True)
a = log().count("重新藏了一遍"); s = socket.create_connection(("127.0.0.1", 7788)); time.sleep(1.5); s.close(); say("敲一下，藏了", log().count("重新藏了一遍") - a, flags())
say("记录\n" + log()); say("占用", sh("top -b -n 1 -p $(pidof amor_bar) | tail -1"))
sh("pkill -f '^amor_bar'"); time.sleep(1); sh("cmd statusbar send-disable-flag none"); time.sleep(1); say("停掉后", flags(), "进程", sh("pidof amor_bar") or "没了", "logcat", sh("pgrep -fa input_focus") or "没了")
