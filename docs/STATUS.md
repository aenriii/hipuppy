# Status (2026-12-17, evening)

## Done
- Rust backend: auth (OPAQUE+TOTP, passkeys+PoW, Google/Apple/Discord, recovery), contexts, actions/periods, rewards, ledger, blobs, GDPR export/delete, worker, admin API (id.loveh.art OIDC). Full e2e test with a plaintext canary breach scan passes.
- Client core (`crates/core`, UniFFI) for Android/iOS; `crates/wasm` for web. Both smoke-tested.
- Hand-written English copy (`i18n/en.json`, 350 keys) and `cargo xtask i18n|i18n-check|themes`.
- Catppuccin themepacks (4) and `docs/api.md`.
- Dev loop: `nix develop -c scripts/dev-server.sh` (port 8787, emulator uses 10.0.2.2:8787).

## In progress
- Android MVP app (delegated to Gemini via agy; under review before commit).

## Next
- Docs: threat model, crypto, entities, setup, deploy, legal drafts.
- Web app (SvelteKit + wasm core) and admin panel UI.
- NixOS module and nixosTest (2 GB RAM budget check).
- iOS SwiftUI app (macOS CI).
- Push notifications (content-free).
