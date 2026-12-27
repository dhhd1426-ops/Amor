#!/usr/bin/env bash
# 出门也能连（DuoFar.kt）：EasyTier（LGPL-3.0）的安卓库，取官方 v2.7.2 源码（核对提交号），一行不改，编出 libeasytier_android_jni.so。
# 用法：build.sh <Android SDK 目录> <arm64-v8a 或 x86_64> <输出文件>。要 rustup 和 NDK，头一次十几分钟，CI 里有缓存。
set -euo pipefail
TAG=v2.7.2
COMMIT=2d5d1c9ee8538dbed4e3111f4f19e73a279a7d3c
SDK="$1"; ABI="$2"; OUT="$3"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
case "$ABI" in arm64-v8a) T=aarch64-linux-android ;; x86_64) T=x86_64-linux-android ;; *) echo "不认识 $ABI"; exit 1 ;; esac
# 只用 27、28：30 起不收不带系统版本的目标名，kcp-sys 过不去
NDK="$(ls -d "$SDK"/ndk/2[78].* | sort -V | head -n 1)"
export ANDROID_NDK_HOME="$NDK" ANDROID_NDK_ROOT="$NDK"

git -c advice.detachedHead=false clone -q --depth 1 --branch "$TAG" https://github.com/EasyTier/EasyTier "$WORK/et"
[ "$(git -C "$WORK/et" rev-parse HEAD)" = "$COMMIT" ] || { echo "EasyTier 的提交号对不上"; exit 1; }
cd "$WORK/et/easytier-contrib/easytier-android-jni"
rustup target add "$T"
# 编协议要 protoc，用官方那版
curl -fsSL --retry 5 --retry-all-errors -o "$WORK/pc.zip" https://github.com/protocolbuffers/protobuf/releases/download/v35.1/protoc-35.1-linux-x86_64.zip
unzip -q "$WORK/pc.zip" -d "$WORK/pc"
export PROTOC="$WORK/pc/bin/protoc" PATH="$WORK/pc/bin:$PATH"
command -v cargo-ndk > /dev/null || (cd / && cargo install cargo-ndk --version 4.1.2 --locked)
# 安卓 15 起有的手机一页 16 KB，本机库要按 16 KB 对齐
export BINDGEN_EXTRA_CLANG_ARGS="--target=${T}29"
export RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
cargo ndk -t "$ABI" -P 29 build --release --locked
mkdir -p "$(dirname "$OUT")"
cp "$WORK/et/target/$T/release/libeasytier_android_jni.so" "$OUT"
ls -la "$OUT"
