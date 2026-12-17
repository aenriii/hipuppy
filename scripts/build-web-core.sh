#!/usr/bin/env bash
# Builds hipuppy-core for the browser into web/src/lib/core/generated.
# Run inside `nix develop .#web`.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
cargo build -q -p hipuppy-wasm --target wasm32-unknown-unknown --release
out="$root/web/src/lib/core/generated"
rm -rf "$out" && mkdir -p "$out"
wasm-bindgen --target web --out-dir "$out" target/wasm32-unknown-unknown/release/hipuppy_wasm.wasm
if command -v wasm-opt >/dev/null; then
  wasm-opt -Oz --enable-bulk-memory --enable-nontrapping-float-to-int -o "$out/hipuppy_wasm_bg.wasm" "$out/hipuppy_wasm_bg.wasm"
fi
ls -la "$out"
