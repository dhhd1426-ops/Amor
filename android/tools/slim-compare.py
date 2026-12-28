#!/usr/bin/env python3
"""瘦身试验：把原版安装包和瘦身版逐项对照，写成一份报告（.github/workflows/slim.yml 用）。

用法：slim-compare.py 原版.apk 瘦身版.apk 报告.md [上限版.apk]
有一项「必须一样」对不上就以 1 退出。
"""
import collections
import hashlib
import struct
import sys
import zipfile

# 保留规则里说了整包留着的：这些包里的类，瘦身前后必须一个不少
KEPT = ("com/fuguang/lueying/", "com/xunlei/", "com/easytier/", "io/github/muntashirakon/", "com/kyant/",
        "com/k2fsa/", "ai/onnxruntime/", "org/libtorrent4j/", "com/yausername/", "com/fasterxml/jackson/",
        "org/bouncycastle/", "org/conscrypt/", "com/jcraft/jsch/", "org/apache/commons/", "org/slf4j/",
        "org/mozilla/", "org/jsoup/", "org/seimicrawler/", "cn/wanghaomiao/", "org/antlr/", "com/jayway/jsonpath/",
        "net/minidev/", "org/objectweb/asm/", "okhttp3/", "okio/")
# 每次打包本来就会不同的：代码、签名、给系统预编译用的启动清单
EXPECTED_DIFF = ("classes", "META-INF/", "assets/dexopt/", "stamp-cert-sha256")


def uleb(b, o):
    r = s = 0
    while True:
        c = b[o]
        o += 1
        r |= (c & 0x7F) << s
        s += 7
        if c < 0x80:
            return r, o


def dex_classes(apk):
    """{类名: {本机方法名}}，外加代码总字节数。"""
    out, total = {}, 0
    z = zipfile.ZipFile(apk)
    for n in z.namelist():
        if not (n.startswith("classes") and n.endswith(".dex")):
            continue
        b = z.read(n)
        total += len(b)
        so = struct.unpack_from("<I", b, 0x3C)[0]
        to = struct.unpack_from("<I", b, 0x44)[0]
        mo = struct.unpack_from("<I", b, 0x5C)[0]
        cs, co = struct.unpack_from("<II", b, 0x60)

        def s(i):
            off = struct.unpack_from("<I", b, so + 4 * i)[0]
            _, o = uleb(b, off)
            return b[o:b.index(b"\0", o)].decode("utf8", "replace")

        for i in range(cs):
            ci, _, _, _, _, _, cdo, _ = struct.unpack_from("<8I", b, co + 32 * i)
            name = s(struct.unpack_from("<I", b, to + 4 * ci)[0])[1:-1]
            natives = set()
            if cdo:
                o = cdo
                sf, o = uleb(b, o)
                inf, o = uleb(b, o)
                dm, o = uleb(b, o)
                vm, o = uleb(b, o)
                for _ in range(sf + inf):
                    _, o = uleb(b, o)
                    _, o = uleb(b, o)
                for count in (dm, vm):
                    idx = 0
                    for _ in range(count):
                        d, o = uleb(b, o)
                        idx += d
                        flags, o = uleb(b, o)
                        _, o = uleb(b, o)
                        if flags & 0x100:
                            natives.add(s(struct.unpack_from("<I", b, mo + 8 * idx + 4)[0]))
            out[name] = natives
    return out, total


def entries(apk):
    z = zipfile.ZipFile(apk)
    return {i.filename: (i.file_size, i.compress_size, hashlib.sha256(z.read(i)).hexdigest()) for i in z.infolist()}


def group(name):
    p = name.split("/")
    if name.startswith("classes") and name.endswith(".dex"):
        return "程序代码（dex）"
    if p[0] == "lib":
        return "本机库（lib）"
    if p[0] == "assets":
        return "素材（assets/" + (p[1] if len(p) > 2 else "") + "）"
    if p[0] == "res" or name == "resources.arsc":
        return "界面资源（res）"
    return "其他"


def mb(n):
    return f"{n / 1e6:.1f}"


def main():
    base_apk, slim_apk, report = sys.argv[1:4]
    max_apk = sys.argv[4] if len(sys.argv) > 4 else None
    import os

    L, bad = [], []
    bsz, ssz = os.path.getsize(base_apk), os.path.getsize(slim_apk)
    L += ["# 瘦身对照报告", "", "## 一、体积", "", "| | 原版 | 瘦身版 | 差 |", "|---|---|---|---|",
          f"| 安装包 | {mb(bsz)} MB | {mb(ssz)} MB | −{mb(bsz - ssz)} MB（{(bsz - ssz) * 100 / bsz:.1f}%） |"]
    be, se = entries(base_apk), entries(slim_apk)
    gb, gs = collections.Counter(), collections.Counter()
    ub, us = collections.Counter(), collections.Counter()
    for k, v in be.items():
        gb[group(k)] += v[1]
        ub[group(k)] += v[0]
    for k, v in se.items():
        gs[group(k)] += v[1]
        us[group(k)] += v[0]
    for g in sorted(set(gb) | set(gs), key=lambda g: -gb[g]):
        if gb[g] > 3e5 or gb[g] != gs[g]:
            L.append(f"| {g} | {mb(gb[g])} MB | {mb(gs[g])} MB | {'一样' if gb[g] == gs[g] else f'{(gs[g] - gb[g]) / 1e6:+.1f} MB'} |")
    L.append(f"| 装到手机后大约占用（解压后合计） | {mb(sum(ub.values()))} MB | {mb(sum(us.values()))} MB | −{mb(sum(ub.values()) - sum(us.values()))} MB |")
    if max_apk and os.path.exists(max_apk):
        msz = os.path.getsize(max_apk)
        L += ["", f"上限参考（再加优化和改名，没有发给你，只量大小）：{mb(msz)} MB，比原版小 {mb(bsz - msz)} MB。"]

    # 素材、本机库、界面资源、清单：逐个文件算指纹
    L += ["", "## 二、素材、本机库、界面资源、清单：逐个文件比指纹", ""]
    same = diff = 0
    odd = []
    for k in sorted(set(be) | set(se)):
        if k.startswith(EXPECTED_DIFF) and not k.startswith("META-INF/services/"):
            continue
        if k not in be or k not in se:
            odd.append(f"- `{k}`：只在{'原版' if k in be else '瘦身版'}里有")
        elif be[k][2] != se[k][2]:
            diff += 1
            odd.append(f"- `{k}`：内容不同（{be[k][0]} → {se[k][0]} 字节）")
        else:
            same += 1
    L.append(f"共 {same + len(odd)} 个文件，{same} 个逐字节相同。")
    if odd:
        L += ["", "对不上的："] + odd[:60]
        bad.append(f"{len(odd)} 个非代码文件和原版不同")
    for must in ("AndroidManifest.xml", "resources.arsc"):
        if must in be and must in se:
            L.append(f"- `{must}`：{'相同' if be[must][2] == se[must][2] else '不同'}")

    # 代码：哪些类被裁了
    bc, bcode = dex_classes(base_apk)
    sc, scode = dex_classes(slim_apk)
    # 编译器替 lambda 和新语法垫的合成类（名字带 $$ExternalSynthetic / $$Lambda）不是源码里的类：
    # 原版由 D8 生成，瘦身版由 R8 重新生成，编号和合并方式不同，所以单独数，不按名字一一对
    syn = lambda c: "$$ExternalSynthetic" in c or "$$Lambda" in c
    syn_b, syn_s = sum(map(syn, bc)), sum(map(syn, sc))
    removed = {c for c in set(bc) - set(sc) if not syn(c)}
    added = {c for c in set(sc) - set(bc) if not syn(c)}
    L += ["", "## 三、代码：裁掉了什么", "",
          f"原版 {len(bc)} 个类，瘦身版 {len(sc)} 个，裁掉源码里的类 {len(removed)} 个（dex 从 {mb(bcode)} MB 到 {mb(scode)} MB）。", ""]
    by = collections.Counter()
    for c in removed:
        p = c.split("/")
        by["/".join(p[:2])] += 1
    L += ["| 被裁的包 | 类数 |", "|---|---|"] + [f"| {k.replace('/', '.')} | {v} |" for k, v in by.most_common(25)]
    L += ["", f"编译器合成的类（不是源码里的类，两边生成方式不同，不逐个对）：原版 {syn_b} 个，瘦身版 {syn_s} 个。"]
    # R8 给「比最低支持的安卓 10 更新的系统类」垫的空占位（android/…）：系统里有这个类时用系统的，占位不会被加载；
    # 只在旧系统上让用到新接口的代码能通过校验。别的包里多出类才算问题
    stubs = sorted(c for c in added if c.startswith("android/"))
    extra = sorted(c for c in added if not c.startswith("android/"))
    if stubs:
        L += ["", f"R8 垫的系统类占位 {len(stubs)} 个（手机系统里有同名类时不会用到）：" + "、".join(c.replace("/", ".") for c in stubs)]
    if extra:
        L += ["", f"瘦身版里多出 {len(extra)} 个原版没有的类：" + "、".join(extra[:40])]
        bad.append(f"瘦身版多出 {len(extra)} 个原版没有的类")

    # 整包保留的：一个类都不能少
    L += ["", "## 四、说好整包留着的：一个类都不能少", "", "| 包 | 原版 | 瘦身版 | |", "|---|---|---|---|"]
    for pre in KEPT:
        nb = sum(1 for c in bc if c.startswith(pre) and not syn(c))
        gone = [c for c in removed if c.startswith(pre)]
        if nb == 0:
            continue
        L.append(f"| {pre.rstrip('/').replace('/', '.')} | {nb} | {nb - len(gone)} | {'一样' if not gone else '少了 ' + str(len(gone))} |")
        if gone:
            bad.append(f"{pre} 少了 {len(gone)} 个类，如 {gone[0]}")

    # 本机方法：C 那边按名字找的入口
    nb = {(c, m) for c, ms in bc.items() for m in ms}
    ns = {(c, m) for c, ms in sc.items() for m in ms}
    lost = sorted(nb - ns)
    L += ["", "## 五、本机库的入口（native 方法）", "", f"原版 {len(nb)} 个，瘦身版 {len(ns)} 个，少了 {len(lost)} 个。"]
    if lost:
        by = collections.Counter("/".join(c.split("/")[:3]) for c, _ in lost)
        L += ["", "少掉的都在这些包里（没被任何代码用到才会被裁）："] + [f"- {k.replace('/', '.')}：{v} 个" for k, v in by.most_common(12)]
        kept_lost = [x for x in lost if x[0].startswith(KEPT)]
        if kept_lost:
            bad.append(f"整包保留的本机入口少了 {len(kept_lost)} 个，如 {kept_lost[0]}")

    L += ["", "## 结论", ""]
    L += ["「必须一样」的项目全部对上。"] if not bad else ["**有对不上的：**"] + [f"- {x}" for x in bad]
    open(report, "w", encoding="utf8").write("\n".join(L) + "\n")
    print("\n".join(L))
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
