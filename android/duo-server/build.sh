#!/usr/bin/env bash
# 双机互联的 scrcpy-server：取官方 v5.1 源码（核对提交号），加上 VirtualDevice.java、Beat.java 和 new-display.patch，照官方脚本编出来。
# 用法：build.sh <Android SDK 目录> <输出文件>。换版本要连 DuoLink.kt 的 SCRCPY 一起换。
set -euo pipefail
TAG=v5.1
COMMIT=3d624f8bab1295f3e8afc104296024128f62189a
HERE="$(cd "$(dirname "$0")" && pwd)"
export ANDROID_HOME="$1"
OUT="$2"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

git -c advice.detachedHead=false clone -q --depth 1 --branch "$TAG" https://github.com/Genymobile/scrcpy "$WORK/scrcpy"
[ "$(git -C "$WORK/scrcpy" rev-parse HEAD)" = "$COMMIT" ] || { echo "scrcpy 的提交号对不上"; exit 1; }
git -C "$WORK/scrcpy" apply "$HERE/new-display.patch"
cp "$HERE/VirtualDevice.java" "$HERE/Beat.java" "$WORK/scrcpy/server/src/main/java/com/genymobile/scrcpy/wrappers/"

# 用这台机器上装着的最新正式版平台和构建工具
newest() { ls "$ANDROID_HOME/$1" | grep -E "$2" | sort -V | tail -n 1; }
PLATFORM="$(newest platforms '^android-[0-9.]+$')"
export ANDROID_PLATFORM="${PLATFORM#android-}"
ANDROID_BUILD_TOOLS="$(newest build-tools '^[0-9.]+$')"
export ANDROID_BUILD_TOOLS
mkdir -p "$WORK/out" "$(dirname "$OUT")"
BUILD_DIR="$WORK/out" bash "$WORK/scrcpy/server/build_without_gradle.sh"
mv "$WORK/out/scrcpy-server" "$OUT"
