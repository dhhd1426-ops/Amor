"""把报告的第几段塞进注解，按字节切，一条不超过 4096。用法：report.py <0 或 1>。"""
import os, sys

F, K = "/tmp/tr/report.txt", int(sys.argv[1]) * 10
t = open(F, encoding="utf-8").read() if os.path.exists(F) else "模拟器没跑起来"
parts, now, n = [], "", 0
for c in t:
    b = len(c.encode()) + (2 if c in "\n%" else 0)
    if n + b > 3800: parts.append(now); now, n = "", 0
    now += c; n += b
parts.append(now)
for i, p in enumerate(parts[K:K + 10], K):
    print("::notice title=adb %02d::" % i + p.replace("%", "%25").replace("\r", "").replace("\n", "%0A"))
