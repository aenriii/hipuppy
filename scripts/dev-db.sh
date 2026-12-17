#!/usr/bin/env bash
# Starts a throwaway Postgres for development and tests in ./.dev/pg,
# listening only on a unix socket in ./.dev/sock. Run inside `nix develop`.
#   scripts/dev-db.sh start|stop|reset
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
export PGDATA="$root/.dev/pg"
sock="$root/.dev/sock"
mkdir -p "$sock"

start() {
  if [ ! -f "$PGDATA/PG_VERSION" ]; then
    initdb -D "$PGDATA" -U hipuppy --auth=trust --no-instructions >/dev/null
  fi
  if ! pg_ctl status >/dev/null 2>&1; then
    pg_ctl -l "$root/.dev/pg.log" -o "-k $sock -c listen_addresses='' -c fsync=off -c synchronous_commit=off -c full_page_writes=off" start >/dev/null
  fi
  for _ in $(seq 50); do pg_isready -h "$sock" -U hipuppy >/dev/null 2>&1 && break; sleep 0.1; done
  createdb -h "$sock" -U hipuppy hipuppy 2>/dev/null || true
  echo "postgres ready: DATABASE_URL=postgres://hipuppy@localhost/hipuppy?host=$sock"
}

case "${1:-start}" in
  start) start ;;
  stop) pg_ctl stop -m fast >/dev/null && echo stopped ;;
  reset) pg_ctl stop -m fast >/dev/null 2>&1 || true; rm -rf "$PGDATA"; start ;;
  *) echo "usage: $0 start|stop|reset" >&2; exit 1 ;;
esac
