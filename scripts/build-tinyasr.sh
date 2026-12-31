#!/usr/bin/env bash
# Builds TinyASR (on-device speech to text) and the agent app's bridge to it for 64-bit ARM phones, into
# agent/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so. Needs git, rustup and the Android NDK.
#
# The source comes from GitHub, where it is Apache-2.0. Don't switch to the crates.io package "tinyasr":
# that one is published as GPL-3.0-or-later.
set -euo pipefail

REV=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
TARGET=aarch64-linux-android
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
[ -n "$NDK" ] || { echo "Set ANDROID_NDK_HOME to an installed Android NDK" >&2; exit 1; }
TOOLS="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# The repository also holds 1.3 GB of models, so take only the source.
git -C "$WORK" init -q
git -C "$WORK" remote add origin https://github.com/dkaraush/tinyasr
git -C "$WORK" sparse-checkout set src include
git -C "$WORK" fetch -q --depth 1 --filter=blob:none origin "$REV"
git -C "$WORK" checkout -q FETCH_HEAD

rustup target add "$TARGET"
cargo build --release --features c-api --target "$TARGET" \
  --manifest-path "$WORK/Cargo.toml" --target-dir "$WORK/target"

OUT="$ROOT/agent/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT"
# 16 KB pages: needed by newer phones.
"$TOOLS/aarch64-linux-android29-clang" -shared -fPIC -O2 -Wall -I "$WORK/include" \
  "$ROOT/agent/src/main/c/tinyasr_jni.c" "$WORK/target/$TARGET/release/libtinyasr.a" \
  -ldl -lm -llog -Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL \
  -o "$OUT/libtinyasr_jni.so"
"$TOOLS/llvm-strip" "$OUT/libtinyasr_jni.so"
ls -l "$OUT/libtinyasr_jni.so"
