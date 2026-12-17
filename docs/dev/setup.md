# Development setup

Everything builds through the Nix flake. There's nothing to install globally.

```sh
nix develop            # Rust, Postgres, sqlx-cli, cargo-audit, …
nix develop .#android  # + Android SDK (platform 36, NDK), JDK 21, Gradle, cargo-ndk
nix develop .#web      # + Node, pnpm, wasm-bindgen
```

With direnv, `.envrc` already says `use flake`. The flake only sees files git knows about, so `git add` new files before building.

## Backend

```sh
scripts/dev-db.sh start            # Postgres in .dev/, socket at .dev/sock
cargo test --workspace             # includes the end-to-end test (needs the dev DB)
scripts/dev-server.sh              # API on http://localhost:8787 (emulator: 10.0.2.2:8787)
```

`dev-server.sh` generates dev secrets into `.dev/secrets`, turns rate limiting off and lowers the PoW difficulty. `scripts/dev-db.sh reset` wipes the database.

Configuration is environment variables plus secret files; see [deploy.md](../deploy.md).

## Client core

```sh
nix develop .#android -c scripts/build-android-core.sh   # .so files + Kotlin bindings
nix develop .#web -c cargo build -p hipuppy-wasm --target wasm32-unknown-unknown --release
```

## Chores

```sh
cargo xtask i18n         # regenerate platform string files from i18n/*.json
cargo xtask i18n-check   # CI: fail if they're stale or locales disagree
cargo xtask themes       # validate themes/packs/*.json
cargo audit
```

## Android

```sh
nix develop .#android -c bash -c 'cd android && ./gradlew assembleDebug testDebugUnitTest'
```

## iOS

iOS needs Xcode 26 on macOS; CI builds it on a macOS runner.
