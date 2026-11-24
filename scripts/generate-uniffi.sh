#!/usr/bin/env bash
# Regenerates Kotlin UniFFI bindings from the host cdylib. Mirrors the PowerShell
# script. Requires cargo and a host toolchain.
set -euo pipefail

OUT_DIR="${1:-android/core/data/src/main/java}"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

cargo build -p ayu-ffi
TARGET_DIR="${CARGO_TARGET_DIR:-$REPO_ROOT/target}"

LIB="$TARGET_DIR/debug/libayu_ffi.so"
if [[ "$(uname -s)" == "Darwin" ]]; then
  LIB="$TARGET_DIR/debug/libayu_ffi.dylib"
fi

"$TARGET_DIR/debug/uniffi-bindgen" generate \
  --library "$LIB" \
  --language kotlin \
  --out-dir "$OUT_DIR"

echo "Bindings written to $OUT_DIR"
