#!/usr/bin/env bash
# Runs a local hi puppy! server on 0.0.0.0:8787 against the dev database,
# with generated dev secrets and rate limiting off. Run inside `nix develop`.
# The Android emulator reaches it at http://10.0.2.2:8787.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
"$root/scripts/dev-db.sh" start >/dev/null
secrets="$root/.dev/secrets"
if [ ! -f "$secrets/master_key" ]; then
  mkdir -p "$secrets" && chmod 700 "$secrets"
  cargo run -q -p hipuppy-server -- gen-secrets 2>/dev/null | while IFS='=' read -r k v; do printf '%s' "$v" > "$secrets/$k"; done
fi
export HIPUPPY_SECRETS_DIR="$secrets"
export DATABASE_URL="postgres://hipuppy@localhost/hipuppy?host=$root/.dev/sock"
export HIPUPPY_LISTEN="${HIPUPPY_LISTEN:-0.0.0.0:8787}"
export HIPUPPY_PUBLIC_URL="${HIPUPPY_PUBLIC_URL:-http://localhost:8787}"
export HIPUPPY_BLOB_DIR="$root/.dev/blobs"
export HIPUPPY_RATE_LIMIT=0
export HIPUPPY_POW_DIFFICULTY="${HIPUPPY_POW_DIFFICULTY:-12}"
export RUST_LOG="${RUST_LOG:-info,hipuppy_api=debug}"
exec cargo run -q -p hipuppy-server
