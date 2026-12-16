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

# Even with cgo, Go answers SRV and TXT lookups (edge discovery, feature flags) with its own DNS client, which reads
# /etc/resolv.conf. Phones have none, so it asked [::1]:53 and failed ("Failed to fetch features", "Failed to refresh
# DNS local resolver"). This gives that client real servers: the phone's own, which Agent Bridge passes in BRIDGE_DNS,
# then Cloudflare's and Google's. Host lookups still go through Android's resolver (and its Private DNS setting).
cat > cmd/cloudflared/android_dns.go <<'GO'
//go:build android

package main

import (
	"context"
	"net"
	"os"
	"strings"
	"sync/atomic"
	"time"
)

func init() {
	var servers []string
	for _, s := range strings.Split(os.Getenv("BRIDGE_DNS"), ",") {
		s = strings.TrimSpace(s)
		if s == "" {
			continue
		}
		if _, _, err := net.SplitHostPort(s); err != nil {
			s = net.JoinHostPort(s, "53")
		}
		servers = append(servers, s)
	}
	servers = append(servers, "1.1.1.1:53", "8.8.8.8:53")
	dialer := &net.Dialer{Timeout: 3 * time.Second}
	var next uint32
	net.DefaultResolver = &net.Resolver{
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			// Each retry goes to the next server, so one that doesn't answer is skipped.
			i := atomic.AddUint32(&next, 1)
			var last error
			for k := 0; k < len(servers); k++ {
				c, err := dialer.DialContext(ctx, network, servers[(int(i)+k)%len(servers)])
				if err == nil {
					return c, nil
				}
				last = err
			}
			return nil, last
		},
	}
}
GO

MODFLAG=""
[ -d vendor ] && MODFLAG="-mod=vendor"
CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$CC" \
  go build $MODFLAG -trimpath \
  -ldflags "-s -w -X main.Version=$VERSION -X main.BuildTime=release" \
  -o "$OUT" ./cmd/cloudflared
file "$OUT" || true
ls -l "$OUT"
