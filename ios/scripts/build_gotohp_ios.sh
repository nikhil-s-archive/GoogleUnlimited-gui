#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles xob0t/gotohp (CLI mode) as an in-process C static library
# and wraps it in ios/Frameworks/GotohpBridge.xcframework for iOS arm64.
#
# iOS apps cannot spawn child executables via fork/exec, so embedding Go via
# -buildmode=c-archive lets Swift call gotohp's cli.Run() directly inside the
# app process (100% sandbox-compliant and works on non-jailbroken sideloads).
#
# Usage:
#   ./ios/scripts/build_gotohp_ios.sh [path-to-gotohp-source]

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IOS_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
FW_DIR="${IOS_DIR}/Frameworks"
OUT_XCF="${FW_DIR}/GotohpBridge.xcframework"
BUILD_TMP="$(mktemp -d)"

cleanup() {
    rm -rf "${BUILD_TMP}"
}
trap cleanup EXIT

SRC_DIR="${1:-}"
if [[ -z "${SRC_DIR}" ]]; then
    echo "Cloning https://github.com/xob0t/gotohp ..."
    git clone --depth 1 https://github.com/xob0t/gotohp.git "${BUILD_TMP}/gotohp"
    SRC_DIR="${BUILD_TMP}/gotohp"
fi

if [[ ! -f "${SRC_DIR}/go.mod" ]]; then
    echo "Error: ${SRC_DIR} does not contain go.mod" >&2
    exit 1
fi

MOD_PATH="$(awk '/^module[[:space:]]+/{print $2; exit}' "${SRC_DIR}/go.mod")"
if [[ -z "${MOD_PATH}" ]]; then
    echo "Error: could not determine module path from go.mod" >&2
    exit 1
fi
echo "Detected gotohp module path: ${MOD_PATH}"

# Inject CGo bridge invoking cli.Run() directly without ever calling os.Exit().
cat << EOF > "${SRC_DIR}/ios_bridge.go"
//go:build ios_bridge

package main

/*
#include <stdlib.h>
*/
import "C"
import (
	"bytes"
	"encoding/json"
	"io"
	"os"
	"sync"
	"unsafe"

	"${MOD_PATH}/internal/cli"
)

var guBridgeMu sync.Mutex

type guResult struct {
	ExitCode int    \`json:"exitCode"\`
	Output   string \`json:"output"\`
}

func guMarshalResult(code int, output string) *C.char {
	raw, err := json.Marshal(guResult{ExitCode: code, Output: output})
	if err != nil {
		return C.CString(\`{"exitCode":-1,"output":"json marshal failed"}\`)
	}
	return C.CString(string(raw))
}

//export gu_run_cli
func gu_run_cli(argvJSON *C.char, envJSON *C.char) *C.char {
	guBridgeMu.Lock()
	defer guBridgeMu.Unlock()

	var args []string
	if argvJSON != nil {
		if err := json.Unmarshal([]byte(C.GoString(argvJSON)), &args); err != nil {
			return guMarshalResult(-1, "invalid argv JSON: "+err.Error())
		}
	}

	if envJSON != nil {
		var envMap map[string]string
		if err := json.Unmarshal([]byte(C.GoString(envJSON)), &envMap); err == nil {
			for k, v := range envMap {
				_ = os.Setenv(k, v)
			}
		}
	}

	// Capture stdout + stderr safely across a pipe without risking buffer deadlock.
	origStdout := os.Stdout
	origStderr := os.Stderr
	r, w, err := os.Pipe()
	var buf bytes.Buffer
	done := make(chan struct{})

	if err == nil {
		os.Stdout = w
		os.Stderr = w
		go func() {
			_, _ = io.Copy(&buf, r)
			close(done)
		}()
	}

	exitCode := -1
	func() {
		defer func() {
			if rec := recover(); rec != nil {
				exitCode = -2
				_, _ = io.WriteString(os.Stderr, "panic in gotohp engine\n")
			}
		}()
		exitCode = cli.Run(args, cli.Info{
			ExecutableName: "gotohp-cli",
			HasGUI:         false,
			Version:        "ios",
		})
	}()

	if err == nil {
		_ = w.Close()
		<-done
		_ = r.Close()
		os.Stdout = origStdout
		os.Stderr = origStderr
	}

	return guMarshalResult(exitCode, buf.String())
}

//export gu_free
func gu_free(ptr *C.char) {
	if ptr != nil {
		C.free(unsafe.Pointer(ptr))
	}
}
EOF

IOS_SDK="$(xcrun --sdk iphoneos --show-sdk-path)"
IOS_CLANG="$(xcrun --sdk iphoneos -f clang)"
ARCHIVE_DIR="${BUILD_TMP}/ios-arm64"
HEADERS_DIR="${ARCHIVE_DIR}/headers"
mkdir -p "${ARCHIVE_DIR}" "${HEADERS_DIR}" "${FW_DIR}"

echo "Building gotohp C static archive for ios/arm64..."
(
    cd "${SRC_DIR}"
    CGO_ENABLED=1 \
    GOOS=ios \
    GOARCH=arm64 \
    CC="${IOS_CLANG}" \
    CGO_CFLAGS="-isysroot ${IOS_SDK} -arch arm64 -mios-version-min=16.0" \
    CGO_LDFLAGS="-isysroot ${IOS_SDK} -arch arm64 -mios-version-min=16.0" \
    go build -tags="cli,ios_bridge" -buildmode=c-archive -trimpath -ldflags="-s -w" \
        -o "${ARCHIVE_DIR}/libgotohpbridge.a" .
)

# Copy generated header into dedicated headers dir for XCFramework.
cp "${ARCHIVE_DIR}/libgotohpbridge.h" "${HEADERS_DIR}/GotohpBridge.h"
cat << 'EOF' > "${HEADERS_DIR}/module.modulemap"
module GotohpBridge {
    header "GotohpBridge.h"
    export *
}
EOF

rm -rf "${OUT_XCF}"
xcodebuild -create-xcframework \
    -library "${ARCHIVE_DIR}/libgotohpbridge.a" \
    -headers "${HEADERS_DIR}" \
    -output "${OUT_XCF}"

echo "Built ${OUT_XCF}"
