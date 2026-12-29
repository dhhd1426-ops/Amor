"""侧栏和换助理长胶囊在三种屏上的样子，合包后看一眼。用法：side.py <安装包>。结果 /tmp/tr/report.txt。"""
import os, sys
src = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "stall.py")).read()
# 借 stall.py 的 op、dress
exec(compile(src.split("def end():")[0], "stall.py", "exec"))
from PIL import Image


def snap(n):
    shot(n); f = f"{OUT}/{TAG}{n}.png"
    try:
        # 拼图会压成 9:20，先垫成这个比例，不然展开的屏会变形
        m = Image.open(f).convert("RGB"); H = max(m.height, m.width * 20 // 9); p = Image.new("RGB", (H * 9 // 20, H), (90, 0, 90)); p.paste(m, ((p.width - m.width) // 2, 0)); p.save(f)
    except Exception as e: say("截图坏了", n, e)


for skin in ("light", "frost"):
    dress(skin)
    for name, w1, h1, d in (("open", 800, 880, 160), ("shut", 400, 940, 160)):
        sh(f"am force-stop {P}; wm size {w1}x{h1}; wm density {d}"); time.sleep(3)
        sh(f"am start -n {MAIN} --es conv {conv}"); time.sleep(14)
        if name == "open": snap(name + "0")
        sh("input tap 106 56" if name == "open" else "input tap 36 62"); time.sleep(3); snap(name + "1")
        sh(f"input tap {190 if name == 'open' else 90} 66"); time.sleep(3); snap(name + "2")
        sh("input keyevent 4"); time.sleep(2); sh("input keyevent 4"); time.sleep(2)
        say(skin, name, "活着" if sh("pidof " + P) else "没了")
sh("wm size reset; wm density reset")
say("闪退", sh("logcat -d -b crash | grep -E 'FATAL|Exception|fuguang' | cut -c1-300 | head -12") or "没有")
exec(compile(src2[src2.index("try:\n    from PIL"):] if (src2 := open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "probe.py")).read()) else "", "probe.py", "exec"))
