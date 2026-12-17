# hi puppy! — Android

End-to-end encrypted Android client for **hi puppy!** (`app.hipuppy`), built with Kotlin, Jetpack Compose, Material 3 Expressive (`HiPuppyTheme`), OkHttp, kotlinx.serialization, Android Keystore, and the Rust `hipuppy-core` library exposed via UniFFI + JNA.

## Architecture

- **`api/`**: Typed OkHttp + kotlinx.serialization client covering every `/v1` endpoint in `docs/api.md`, single-flight automatic access-token refresh on `401`, and localized error mapping (`ErrorMapper`).
- **`secure/`**: Non-exportable Android Keystore AES-256-GCM key encrypting the account root key, cached context keys, session metadata, and auth tokens in DataStore Preferences (wiped on sign-out).
- **`session/`**: Holds the unlocked `Vault`, open `Context` keys, and a memory-only decrypted proof photo cache. Restores the vault via `Vault.fromRootKey` on launch.
- **`data/`**: Repositories (`AuthRepository`, `HomeRepository`, `ContextRepository`, `SettingsRepository`), rule/username validation (`RuleValidator`), EXIF-stripping + JPEG re-encoding (`ImageSanitizer`), QR code generation (`QrGenerator`), and Discord PKCE helper (`DiscordOAuthManager`).
- **`reminders/`**: Local-only daily task reminders via `AlarmManager` + `BroadcastReceiver` + `BOOT_COMPLETED` rescheduling.
- **`theme/`**: Cross-platform JSON themepack engine (`HiPuppyTheme`).
- **`ui/`**: Onboarding (welcome, 18+ gate, terms, passkey / email+password+TOTP / Google / Discord, recovery code confirmation), sign-in & unlock, home pack list & solo mode, requests inbox/send, 4-tab context screen (`tasks`, `treats`, `history`, `us`), and full settings (theme, encrypted profile, username, passkeys, password change, sessions, recovery rotation, blocks, decrypted JSON export via SAF, account deletion, about).

All cryptography (OPAQUE, PoW, key wrapping, sealed boxes, context records, blob encryption, safety numbers) runs inside Rust `hipuppy-core` (`uniffi.hipuppy_core`).

## Prerequisites

Use the repository's Nix Android devshell (provides JDK 21, Gradle, `cargo-ndk`, Android SDK platform 36, build-tools 36.0.0, NDK, and writes `android/local.properties`):

```bash
nix develop .#android
```

Start the local dev server (default debug API base URL is `http://10.0.2.2:8787/v1` for the Android emulator; release builds use `https://api.hipuppy.app/v1`):

```bash
nix develop -c scripts/dev-server.sh
```

## Build & Test

From the repository root:

```bash
nix develop .#android -c bash -c 'cd android && ./gradlew --no-daemon testDebugUnitTest assembleDebug'
```

- The Gradle `buildRustCore` task runs `scripts/build-android-core.sh` automatically before `preBuild`, building `android/app/src/main/jniLibs/*`, the host library `target/debug/libhipuppy_core.so`, and UniFFI Kotlin bindings in `android/app/build/generated/hipuppy-core/kotlin`.
- Pass `-PskipRustCore` to skip rebuilding the Rust core during rapid Kotlin iteration.
- Optional OAuth client IDs can be supplied via Gradle properties (`-Phipuppy.googleWebClientId=...`, `-Phipuppy.discordClientId=...`); empty values hide the corresponding OAuth buttons.

### Tests

`testDebugUnitTest` runs:
- `ApiModelsTest`: wire & payload JSON round-trip against `docs/api.md`
- `ErrorMapperTest`: server error code & `CoreException` string mapping
- `RuleValidatorTest`: action/reward rule and username validation matching `crates/model`
- `ImageSanitizerTest`: pure-JVM JPEG EXIF/GPS/comment stripping
- `ThemeEngineTest`: themepack loading & resolution
- `EndToEndServerTest`: live JVM integration test using the real `libhipuppy_core.so` and `http://localhost:8787/v1` (override with `-Phipuppy.test.server.url=...`; skipped if the server is unreachable)

Outputs:
- Debug APK: `android/app/build/outputs/apk/debug/app-debug.apk`
- Unit test report: `android/app/build/reports/tests/testDebugUnitTest/index.html`

## Localization & Themepacks

- Strings are generated from `../i18n/en.json` via `nix develop -c cargo xtask i18n`. Do not edit `android/app/src/main/res/values/strings.xml` by hand.
- Themepacks live in `../themes/packs/` and are copied into generated assets by `CopyThemePacksTask`.
