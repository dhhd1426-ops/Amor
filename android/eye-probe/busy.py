"""刚开机、最忙的时候第一次打开 Amor：沙眼开和关各在几台新模拟器上试，看「没反应」跟着谁走。"""
import re, subprocess, sys, time
P = "com.fuguang.lueying"; eye = sys.argv[2]
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, errors="replace").stdout.strip()
sh("input keyevent 224; wm dismiss-keyguard; wm size 884x1920; wm density 354; settings put secure immersive_mode_confirmations confirmed")
subprocess.run(["adb", "install", "-r", "-g", sys.argv[1]], capture_output=True); sh(f"appops set {P} SYSTEM_ALERT_WINDOW allow")
open("/tmp/eye.xml", "w").write(f'<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="on" value="{eye}" /></map>\n')
subprocess.run(["adb", "push", "/tmp/eye.xml", "/data/local/tmp/eye.xml"], capture_output=True)
sh(f"run-as {P} mkdir -p shared_prefs; cat /data/local/tmp/eye.xml | run-as {P} sh -c 'cat > shared_prefs/eye.xml'")
for k in range(4):
    sh(f"am force-stop {P}; logcat -b events -c"); l = sh("cat /proc/loadavg")[:5]
    t = re.findall(r"TotalTime: (\d+)", sh(f"am start -W -n {P}/.MainActivity")); time.sleep(14)
    print("EYELOG 忙时", "开" if eye == "true" else "关", k, "忙", l, "用了", t, "没反应", sh("logcat -d -b events -s am_anr | grep fuguang | cut -c1-150") or "没有", "窗", len(re.findall("u0 Amor 沙眼}", sh("dumpsys window windows | grep 'Window #'"))), flush=True)
