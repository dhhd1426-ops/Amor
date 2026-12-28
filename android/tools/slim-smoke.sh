#!/bin/bash
# 瘦身试验：模拟器里把原版和瘦身版各走一遍同样的流程，结果写到 /tmp/sr/smoke.md
# 每个包：全新安装 → 冷启动 6 次量时间 → 截图 → 同一颗种子的随机点按 2500 下 → 记内存、抓崩溃
set -x
PKG=com.fuguang.lueying
OUT=/tmp/sr
mkdir -p $OUT
adb wait-for-device
BAD='FATAL EXCEPTION|ClassNotFoundException|NoClassDefFoundError|NoSuchMethodError|NoSuchFieldError|UnsatisfiedLinkError|AbstractMethodError|IncompatibleClassChangeError|VerifyError'
{ echo "# 模拟器对照"; echo; echo "模拟器：安卓 $(adb shell getprop ro.build.version.release)，$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"; } > $OUT/smoke.md

one() {
  tag=$1; apk=$2
  adb uninstall $PKG > /dev/null 2>&1
  inst=$(adb install -r -g "$apk" 2>&1 | tail -1)
  adb logcat -c
  times=""
  for i in 0 1 2 3 4 5; do
    adb shell am force-stop $PKG; sleep 2
    t=$(adb shell am start -W -n $PKG/.MainActivity | tr -d '\r' | awk -F': ' '/TotalTime/{print $2}')
    times="$times $t"; sleep 6
  done
  sleep 15
  adb exec-out screencap -p > $OUT/$tag-launch.png
  mem1=$(adb shell dumpsys meminfo $PKG | tr -d '\r' | awk '/TOTAL PSS|TOTAL:/{print $2; exit}')
  adb shell monkey -p $PKG -s 20261228 --throttle 150 --pct-syskeys 0 --pct-appswitch 0 --ignore-security-exceptions -v 2500 > $OUT/$tag-monkey.txt 2>&1
  sleep 3
  adb exec-out screencap -p > $OUT/$tag-after.png
  mem2=$(adb shell dumpsys meminfo $PKG | tr -d '\r' | awk '/TOTAL PSS|TOTAL:/{print $2; exit}')
  adb logcat -d > $OUT/$tag-logcat-full.txt
  grep -E "$BAD" $OUT/$tag-logcat-full.txt > $OUT/$tag-crash.txt
  grep -B2 -A25 "FATAL EXCEPTION" $OUT/$tag-logcat-full.txt | head -200 > $OUT/$tag-fatal.txt
  rm -f $OUT/$tag-logcat-full.txt
  {
    echo; echo "## $tag"; echo
    echo "- 安装：$inst"
    echo "- 冷启动（毫秒，第一次是装完头一回）：$times"
    echo "- 内存（KB）：启动后 $mem1，点按后 $mem2"
    echo "- 随机点按：$(grep -E 'Events injected' $OUT/$tag-monkey.txt | tail -1)；$(grep -cE '^// CRASH|^// NOT RESPONDING' $OUT/$tag-monkey.txt) 次崩溃或无响应"
    echo "- 崩溃类日志：$(wc -l < $OUT/$tag-crash.txt) 行"
    head -12 $OUT/$tag-crash.txt | cut -c1-220 | sed 's/^/    /'
  } >> $OUT/smoke.md
}
one original "$1"
one slim "$2"
cat $OUT/smoke.md
exit 0
