#!/usr/bin/env bash
# Builds hipuppy-core for Android and generates its Kotlin bindings.
# Run inside `nix develop .#android`.
#   scripts/build-android-core.sh [--release]
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
profile=debug; flag=""
if [ "${1:-}" = "--release" ]; then profile=release; flag="--release"; fi

jni="$root/android/app/src/main/jniLibs"
gen="$root/android/app/build/generated/hipuppy-core/kotlin"
mkdir -p "$jni" "$gen"

cd "$root"
cargo ndk -o "$jni" -P 28 -t arm64-v8a -t armeabi-v7a -t x86_64 build -p hipuppy-core $flag
# Bindings come from the host build's metadata; they're target-independent.
cargo build -p hipuppy-core $flag
cargo run -q -p hipuppy-core --features cli --bin uniffi-bindgen -- \
  generate --library "target/$profile/libhipuppy_core.so" --language kotlin --out-dir "$gen" --no-format
echo "native libs: $jni"
echo "kotlin bindings: $gen"
