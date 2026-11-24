#!/usr/bin/env bash
# Cross-compiles the Rust core for Android. Mirrors build-rust-android.ps1.
# Usage: scripts/build-rust-android.sh <output-dir> [profile]
set -euo pipefail

OUT_DIR="${1:?output directory required}"
PROFILE="${2:-release}"
API=26
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if [[ -z "${ANDROID_NDK_HOME:-}${ANDROID_NDK_ROOT:-}" ]]; then
  for sdk in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
    if [[ -n "$sdk" && -d "$sdk/ndk" ]]; then
      export ANDROID_NDK_HOME="$(ls -d "$sdk"/ndk/* | sort -V | tail -1)"
      break
    fi
  done
fi

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
[[ -n "$NDK" ]] || { echo "Android NDK not found" >&2; exit 1; }
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CLANG="$BIN/clang"
LLVM_AR="$BIN/llvm-ar"
[[ -x "$CLANG" ]] || { echo "NDK clang not found at $CLANG" >&2; exit 1; }

TARGET_DIR="${CARGO_TARGET_DIR:-$REPO_ROOT/target}"
PROFILE_FLAG=()
PROFILE_DIR="debug"
if [[ "$PROFILE" == "release" ]]; then
  PROFILE_FLAG=(--release)
  PROFILE_DIR="release"
fi

declare -A TARGETS=(
  [arm64-v8a]=aarch64-linux-android
  [x86_64]=x86_64-linux-android
  [armeabi-v7a]=armv7-linux-androideabi
)

for abi in arm64-v8a x86_64; do
  triple="${TARGETS[$abi]}"
  env_key="${triple//-/_}"
  target_upper="${triple^^}"
  target_upper="${target_upper//-/_}"

  export "CC_${env_key}=$CLANG"
  export "CFLAGS_${env_key}=--target=${triple}${API}"
  export "AR_${env_key}=$LLVM_AR"
  export "CARGO_TARGET_${target_upper}_LINKER=$CLANG"
  export RUSTFLAGS="-Clink-arg=--target=${triple}${API}"

  echo "==> cargo build $triple ($abi)"
  (cd "$REPO_ROOT" && cargo build -p ayu-ffi "${PROFILE_FLAG[@]}" --target "$triple")

  mkdir -p "$OUT_DIR/$abi"
  cp "$TARGET_DIR/$triple/$PROFILE_DIR/libayu_ffi.so" "$OUT_DIR/$abi/libayu_ffi.so"
  echo "    -> $OUT_DIR/$abi/libayu_ffi.so"
done
