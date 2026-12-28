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

pss() { adb shell dumpsys meminfo $PKG | tr -d '\r' | grep -oE "TOTAL PSS: +[0-9,]+|TOTAL: +[0-9,]+" | head -1 | grep -oE "[0-9,]+$"; }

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
  mem1=$(pss)
  # 三颗种子各 1500 下；不按系统键和导航键（模拟器自己的系统界面会被它们点崩，和 Amor 无关），别的进程崩了不停
  : > $OUT/$tag-monkey.txt
  for seed in 20261228 7 4242; do
    adb shell monkey -p $PKG -s $seed --throttle 120 --pct-syskeys 0 --pct-nav 0 --pct-majornav 0 --pct-appswitch 0 --ignore-crashes --ignore-timeouts --ignore-security-exceptions -v 1500 2>&1 | grep -E "Events injected|^// CRASH|^// NOT RESPONDING|aborted" >> $OUT/$tag-monkey.txt
    adb shell am start -n $PKG/.MainActivity > /dev/null; sleep 4
  done
  adb exec-out screencap -p > $OUT/$tag-after.png
  mem2=$(pss)
  alive=$(adb shell pidof $PKG | tr -d '\r')
  adb logcat -d > $OUT/$tag-logcat-full.txt
  grep -E "$BAD" $OUT/$tag-logcat-full.txt > $OUT/$tag-crash.txt
  grep -B2 -A25 "FATAL EXCEPTION" $OUT/$tag-logcat-full.txt | head -200 > $OUT/$tag-fatal.txt
  rm -f $OUT/$tag-logcat-full.txt
  {
    echo; echo "## $tag"; echo
    echo "- 安装：$inst"
    echo "- 冷启动（毫秒，第一次是装完头一回）：$times"
    echo "- 内存（KB）：启动后 $mem1，点按后 $mem2"
    echo "- 随机点按（三轮）：$(grep -E 'Events injected' $OUT/$tag-monkey.txt | tr '\n' ' ')"
    echo "- Amor 自己崩溃或无响应：$(grep -cE "^// (CRASH|NOT RESPONDING): $PKG" $OUT/$tag-monkey.txt) 次；别的进程：$(grep -E '^// (CRASH|NOT RESPONDING)' $OUT/$tag-monkey.txt | grep -vc "$PKG") 次"
    echo "- 点完后 Amor 进程还在：$([ -n "$alive" ] && echo 是 || echo 否)"
    echo "- 崩溃类日志：$(wc -l < $OUT/$tag-crash.txt) 行，其中 Amor 进程的 $(grep -c "Process: $PKG" $OUT/$tag-fatal.txt) 处"
    head -12 $OUT/$tag-crash.txt | cut -c1-220 | sed 's/^/    /'
  } >> $OUT/smoke.md
}
one original "$1"
one slim "$2"
cat $OUT/smoke.md
exit 0
