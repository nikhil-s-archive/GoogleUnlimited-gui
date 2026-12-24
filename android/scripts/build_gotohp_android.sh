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

build_abi() {
    local abi="$1"
    local goarch="$2"
    local goarm="${3:-}"
    local out_dir="${JNILIBS_DIR}/${abi}"
    mkdir -p "${out_dir}"
    echo "Building gotohp-cli for ${abi} (linux/${goarch})..."
    (
        cd "${SRC_DIR}"
        if [[ -n "${goarm}" ]]; then
            CGO_ENABLED=0 GOOS=linux GOARCH="${goarch}" GOARM="${goarm}" \
                go build -tags=cli -trimpath -ldflags="-s -w" -o "${out_dir}/libgotohp.so" .
        else
            CGO_ENABLED=0 GOOS=linux GOARCH="${goarch}" \
                go build -tags=cli -trimpath -ldflags="-s -w" -o "${out_dir}/libgotohp.so" .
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
