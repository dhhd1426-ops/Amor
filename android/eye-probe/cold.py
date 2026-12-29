"""冷启动对比：第 660 版和现在这版，各在沙眼开、关时冷启动几次，看有没有「没反应」。先等机器闲下来再开。"""
import re, subprocess, sys, time
P = "com.fuguang.lueying"
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, errors="replace").stdout.strip()
def say(*a): print("EYELOG", *a, flush=True)
def calm(top=3.0, most=90):
    t = time.time()
    while time.time() - t < most and float(sh("cat /proc/loadavg").split()[0]) > top: time.sleep(4)
    return sh("cat /proc/loadavg").split()[0]
sh("settings put system screen_off_timeout 1800000; input keyevent 224; wm dismiss-keyguard; wm size 884x1920; wm density 354; settings put secure immersive_mode_confirmations confirmed")
for name, apk in (("660", sys.argv[1]), ("新版", sys.argv[2])):
    sh(f"am force-stop {P}"); subprocess.run(["adb", "uninstall", P], capture_output=True)
    say(name, subprocess.run(["adb", "install", "-g", apk], capture_output=True, text=True).stdout.strip()[-40:])
    sh(f"appops set {P} SYSTEM_ALERT_WINDOW allow"); sh(f"am start -W -n {P}/.MainActivity"); time.sleep(25)
    for eye in ("false", "true"):
        sh(f"am force-stop {P}"); own = sh(f"su 0 stat -c %u:%g /data/data/{P}")
        open("/tmp/e.xml", "w").write(f'<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><boolean name="on" value="{eye}" /></map>\n')
        subprocess.run(["adb", "push", "/tmp/e.xml", "/data/local/tmp/e.xml"], capture_output=True)
        D = f"/data/data/{P}/shared_prefs"; sh(f"su 0 sh -c 'mkdir -p {D}; cp /data/local/tmp/e.xml {D}/eye.xml; chown {own} {D} {D}/eye.xml; restorecon -R {D}'")
        for k in range(4):
            sh(f"am force-stop {P}; input keyevent 3; logcat -b events -c"); l = calm()
            t = re.findall(r"TotalTime: (\d+)", sh(f"am start -W -n {P}/.MainActivity")); time.sleep(16)
            say(name, "沙眼", "开" if eye == "true" else "关", k, "开始前忙", l, "用了", t, "毫秒，之后忙", sh("cat /proc/loadavg").split()[0], "没反应", sh("logcat -d -b events -s am_anr | grep fuguang | cut -c1-160") or "没有", "窗", len(re.findall("u0 Amor 沙眼}", sh("dumpsys window windows | grep 'Window #'"))))
