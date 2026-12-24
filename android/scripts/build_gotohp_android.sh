#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles gotohp-cli (pure Go, CGO_ENABLED=0, -tags=cli) and places it
# in app/src/main/jniLibs/<abi>/libgotohp.so so Android extracts it executable.
#
# Usage:
#   ./android/scripts/build_gotohp_android.sh [path-to-gotohp-source]
#
# If no source path is given, clones https://github.com/xob0t/gotohp into a temp dir.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
JNILIBS_DIR="${ANDROID_DIR}/app/src/main/jniLibs"

TMP_DIR=""
cleanup() {
    if [[ -n "${TMP_DIR}" && -d "${TMP_DIR}" ]]; then
        rm -rf "${TMP_DIR}"
    fi
}
trap cleanup EXIT

SRC_DIR="${1:-}"
if [[ -z "${SRC_DIR}" ]]; then
    TMP_DIR="$(mktemp -d)"
    echo "Cloning https://github.com/xob0t/gotohp ..."
    git clone --depth 1 https://github.com/xob0t/gotohp.git "${TMP_DIR}/gotohp"
    SRC_DIR="${TMP_DIR}/gotohp"
fi

if [[ ! -f "${SRC_DIR}/go.mod" ]]; then
    echo "Error: ${SRC_DIR} does not contain go.mod" >&2
    exit 1
fi

# Inject Android DNS resolver patch:
# On Android, /etc/resolv.conf does not exist, so pure-Go (CGO_ENABLED=0) binaries
# fall back to [::1]:53 and fail with "connection refused".
# This init() overrides net.DefaultResolver to use DNS servers passed via GU_DNS_SERVERS
# (supplied by GotohpEngine.kt from Android's ConnectivityManager), with public fallbacks.
cat << 'EOF' > "${SRC_DIR}/android_dns_fix.go"
//go:build android_dns

package main

import (
	"context"
	"net"
	"os"
	"strings"
	"time"
)

func init() {
	raw := strings.TrimSpace(os.Getenv("GU_DNS_SERVERS"))
	var servers []string
	seen := make(map[string]bool)
	addServer := func(addr string) {
		addr = strings.TrimSpace(addr)
		if addr == "" {
			return
		}
		if strings.HasPrefix(addr, "[") {
			if !strings.Contains(addr, "]:") {
				addr += ":53"
			}
		} else if strings.Count(addr, ":") > 1 {
			// Bare IPv6 address
			addr = "[" + addr + "]:53"
		} else if !strings.Contains(addr, ":") {
			addr += ":53"
		}
		if !seen[addr] {
			seen[addr] = true
			servers = append(servers, addr)
		}
	}

	if raw != "" {
		for _, part := range strings.Split(raw, ",") {
			addServer(part)
		}
	}
	// Always append reliable IPv4/IPv6 public DNS fallbacks
	addServer("8.8.8.8:53")
	addServer("1.1.1.1:53")
	addServer("8.8.4.4:53")
	addServer("2001:4860:4860::8888:53")

	dialer := &net.Dialer{Timeout: 5 * time.Second}
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			var lastErr error
			for _, srv := range servers {
				conn, err := dialer.DialContext(ctx, network, srv)
				if err == nil {
					return conn, nil
				}
				lastErr = err
			}
			return nil, lastErr
		},
	}
}
EOF

build_abi() {
    local abi="$1"
    local goarch="$2"
    local goarm="${3:-}"
    local out_dir="${JNILIBS_DIR}/${abi}"
    mkdir -p "${out_dir}"
    echo "Building gotohp-cli for ${abi} (linux/${goarch}, with android_dns)..."
    (
        cd "${SRC_DIR}"
        if [[ -n "${goarm}" ]]; then
            CGO_ENABLED=0 GOOS=linux GOARCH="${goarch}" GOARM="${goarm}" \
                go build -tags="cli,android_dns" -trimpath -ldflags="-s -w" -o "${out_dir}/libgotohp.so" .
        else
            CGO_ENABLED=0 GOOS=linux GOARCH="${goarch}" \
                go build -tags="cli,android_dns" -trimpath -ldflags="-s -w" -o "${out_dir}/libgotohp.so" .
        fi
    )
    chmod 755 "${out_dir}/libgotohp.so"
    echo " -> Wrote ${out_dir}/libgotohp.so"
}

build_abi "arm64-v8a" "arm64" || echo "Warning: arm64-v8a build failed"
build_abi "armeabi-v7a" "arm" "7" || echo "Warning: armeabi-v7a build failed"
build_abi "x86_64" "amd64" || echo "Warning: x86_64 build failed"
build_abi "x86" "386" || echo "Warning: x86 build failed"

echo "Done! Rebuild the Android APK to bundle libgotohp.so."
