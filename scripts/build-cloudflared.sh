#!/usr/bin/env bash
# Builds cloudflared for Android (arm64) from Cloudflare's source and puts it where Gradle packs it into the APK:
#   bridge/src/main/jniLibs/arm64-v8a/libcloudflared.so
# Built with GOOS=android and cgo so it uses Android's own DNS resolver. (Cloudflare's linux-arm64 download looks
# for /etc/resolv.conf, which phones don't have, so it can't resolve names there.)
# Needs: git, Go (the version in cloudflared's go.mod), and the Android NDK ($ANDROID_NDK_LATEST_HOME on GitHub runners).
set -euo pipefail

VERSION="${1:?usage: build-cloudflared.sh <cloudflared tag> <source dir>}"
SRC="${2:?usage: build-cloudflared.sh <cloudflared tag> <source dir>}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/bridge/src/main/jniLibs/arm64-v8a/libcloudflared.so"
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
[ -n "$NDK" ] || { echo "Set ANDROID_NDK_HOME" >&2; exit 1; }
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang"
[ -x "$CC" ] || { echo "No NDK clang at $CC" >&2; exit 1; }

mkdir -p "$(dirname "$OUT")"
cd "$SRC"
MODFLAG=""
[ -d vendor ] && MODFLAG="-mod=vendor"
CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$CC" \
  go build $MODFLAG -trimpath \
  -ldflags "-s -w -X main.Version=$VERSION -X main.BuildTime=release" \
  -o "$OUT" ./cmd/cloudflared
file "$OUT" || true
ls -l "$OUT"
