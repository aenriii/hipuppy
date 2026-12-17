# Status (2026-12-17, evening)

## Done
- **Backend** (Rust/axum/Postgres): OPAQUE+TOTP, passkeys+PoW, Google/Apple/Discord, recovery codes; contexts, actions/periods, rewards, ledger, blobs, GDPR export/delete, worker; admin API behind id.loveh.art OIDC; content-free push (UnifiedPush/FCM/APNs); CORS for the web origin. The e2e test does a plaintext-canary breach scan.
- **Client core**: UniFFI (Android/iOS) and wasm (web, incl. moderation key).
- **Android MVP app**: built with Gemini, reviewed (fixed plaintext reminder titles, lock-screen leak, camera temp files, R8 rules). 28 JVM tests incl. a live end-to-end test.
- **NixOS module** + VM test on 2 GB/4 vCPU (API ~7 MiB, Postgres ~126 MiB after load).
- **Docs**: README, API (incl. admin), entities, crypto, threat model, setup, deploy, privacy policy draft.
- **CI** (GitHub Actions): Rust + e2e, clippy, i18n/themes, audit, Android, NixOS VM.

## In progress
- Web app + admin panel (SvelteKit + wasm), delegated to Gemini; needs review before commit.

## Next
- Nix package for the web build; serve it from the module (Caddy, CSP with 'wasm-unsafe-eval').
- iOS SwiftUI app (Liquid Glass, iOS 26); compile in macOS CI.
- Android: restore `limit` paging on /completions (server fixed); OAuth link/unlink buttons in settings; device smoke test (passkeys/PRF, camera).
- Fill in the privacy policy placeholders; terms of service.
- Store prep: Play closed testing (personal accounts need 12 testers for 14 days), TestFlight.

## Notes
- `cargo audit` still reports `rsa` (Marvin) via openidconnect (admin login only, no fix upstream) and unmaintained `chrono`/`basic-toml`.
