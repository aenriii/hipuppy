#!/usr/bin/env bash
set -euo pipefail

# Builds the Rust UniFFI client core (`hipuppy-core`) for iOS device + simulators,
# regenerates the Swift bindings, and packages `ios/Frameworks/HipuppyCoreFFI.xcframework`.
# Must be run on macOS with Xcode and Rust iOS targets installed.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

GENERATED_DIR="$ROOT_DIR/ios/HiPuppy/Generated"
FRAMEWORKS_DIR="$ROOT_DIR/ios/Frameworks"
XCFRAMEWORK_OUT="$FRAMEWORKS_DIR/HipuppyCoreFFI.xcframework"
STAGE_DIR="$ROOT_DIR/target/ios-xcframework-stage"

echo "==> Building hipuppy-core for iOS targets..."
cargo build -p hipuppy-core --release --target aarch64-apple-ios
cargo build -p hipuppy-core --release --target aarch64-apple-ios-sim
cargo build -p hipuppy-core --release --target x86_64-apple-ios

echo "==> Building host dylib and regenerating Swift bindings..."
cargo build -p hipuppy-core
HOST_LIB="$ROOT_DIR/target/debug/libhipuppy_core.dylib"
if [[ ! -f "$HOST_LIB" ]]; then
  HOST_LIB="$ROOT_DIR/target/debug/libhipuppy_core.so"
fi

mkdir -p "$GENERATED_DIR"
cargo run -p hipuppy-core --features cli --bin uniffi-bindgen -- \
  generate \
  --library "$HOST_LIB" \
  --language swift \
  --out-dir "$GENERATED_DIR"

echo "==> Creating fat simulator static library..."
rm -rf "$STAGE_DIR"
mkdir -p "$STAGE_DIR/sim" "$STAGE_DIR/headers"

lipo -create \
  "$ROOT_DIR/target/aarch64-apple-ios-sim/release/libhipuppy_core.a" \
  "$ROOT_DIR/target/x86_64-apple-ios/release/libhipuppy_core.a" \
  -output "$STAGE_DIR/sim/libhipuppy_core.a"

# Xcode expects `module.modulemap` inside the `-headers` directory of an xcframework.
cp "$GENERATED_DIR/hipuppy_coreFFI.h" "$STAGE_DIR/headers/hipuppy_coreFFI.h"
cp "$GENERATED_DIR/hipuppy_coreFFI.modulemap" "$STAGE_DIR/headers/module.modulemap"

echo "==> Packaging $XCFRAMEWORK_OUT..."
mkdir -p "$FRAMEWORKS_DIR"
rm -rf "$XCFRAMEWORK_OUT"

xcodebuild -create-xcframework \
  -library "$ROOT_DIR/target/aarch64-apple-ios/release/libhipuppy_core.a" \
  -headers "$STAGE_DIR/headers" \
  -library "$STAGE_DIR/sim/libhipuppy_core.a" \
  -headers "$STAGE_DIR/headers" \
  -output "$XCFRAMEWORK_OUT"

rm -rf "$STAGE_DIR"
echo "==> Done: $XCFRAMEWORK_OUT"
