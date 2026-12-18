# Status (2026-12-18)

## Done
- **Backend** (Rust/axum/Postgres): OPAQUE+TOTP, passkeys+PoW, Google/Apple/Discord, recovery codes; contexts, actions/periods, rewards, ledger, blobs, GDPR export/delete, worker; admin API behind id.loveh.art OIDC; content-free push (UnifiedPush/FCM/APNs); CORS for the web origin. The e2e test does a plaintext-canary breach scan.
- **Client core**: UniFFI (Android/iOS) and wasm (web, incl. moderation key).
- **Android MVP app**: built with Gemini, reviewed (fixed plaintext reminder titles, lock-screen leak, camera temp files, R8 rules). 28 JVM tests incl. a live end-to-end test.
- **NixOS module** + VM test on 2 GB/4 vCPU (API ~7 MiB, Postgres ~126 MiB after load).
- **Docs**: README, API (incl. admin), entities, crypto, threat model, setup, deploy, privacy policy draft.
- **CI** (GitHub Actions): Rust + e2e, clippy, i18n/themes, audit, Android, NixOS VM.

- **Web app + admin panel** (SvelteKit + wasm): built with Gemini, reviewed; 25 vitest tests incl. live e2e. Packaged with Nix and served by the module (hash CSP, no access logs).
- **iOS app** (SwiftUI, Liquid Glass): written with Gemini, reviewed for security; builds and passes 27 unit tests in macOS CI (`.github/workflows/ios.yml`). Not yet run on a device or simulator by a human.
- **Copy**: every user-facing string is in `i18n/en.json` (see docs/dev/i18n.md); the admin panel is inline English.

## In progress
- Android CI job intermittently can't resolve the Kotlin Gradle plugin; stacktraces enabled to find out why.

## Next
- iOS: waiting on Apple Developer enrollment; then follow docs/dev/ios-release.md (Team ID, secrets, first TestFlight build). Icon, AASA serving and the TestFlight workflow are ready. No Notification Service Extension needed: pushes use `loc-key`, so iOS localizes them on-device.
- Android: release keystore + Play App Signing, then put both SHA-256 fingerprints in `web.androidCertFingerprints` (passkeys on Android need assetlinks.json too).
- Android: device smoke test (passkeys/PRF, camera, Google/Discord linking). Paging and the linked-accounts section in settings are done but only tested on the JVM.
- Web and iOS: no linked-accounts section in settings yet (Android has one).
- Legal: drafts in docs/legal (privacy, terms); fill in the blanks listed in docs/legal/TODO.md, then host them at /terms and /privacy and link from the apps.
- Store prep: see docs/store.md (listings, data safety / privacy labels, export compliance, review notes). Start the Play closed test early: personal accounts need 12 testers for 14 days.

## Notes
- `cargo audit` still reports `rsa` (Marvin) via openidconnect (admin login only, no fix upstream) and unmaintained `chrono`/`basic-toml`.
