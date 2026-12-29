"""把截图拼图的第几段塞进注解。用法：pic.py <0 到 3>。"""
import base64, os, sys

F, N, K = "/tmp/tr/all.webp", 4000, int(sys.argv[1]) * 10
b = base64.b64encode(open(F, "rb").read()).decode() if os.path.exists(F) else ""
for i in range(K, min(K + 10, (len(b) + N - 1) // N)):
    print("::notice title=pic %02d::" % i + b[i * N:(i + 1) * N])
