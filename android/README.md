# hi puppy! — Android

Android client for **hi puppy!** (`app.hipuppy`), built with Jetpack Compose, Material 3 Expressive, and the cross-platform JSON themepack engine.

## Prerequisites

Use the repository's Nix Android devshell (provides JDK 21, Gradle, Android SDK platform 36, build-tools 36.0.0, NDK, and writes `android/local.properties`):

```bash
nix develop .#android
```

Or run one-off commands directly from the repository root with `nix develop .#android -c ...`.

## Build & Test

Run unit tests and assemble the debug APK from the repository root:

```bash
nix develop .#android -c bash -c 'cd android && ./gradlew --no-daemon testDebugUnitTest assembleDebug'
```

Outputs:
- Debug APK: `android/app/build/outputs/apk/debug/app-debug.apk`
- Unit test report: `android/app/build/reports/tests/testDebugUnitTest/index.html`

## Themepacks

The bundled themepack JSON files live at the repository root in `../themes/packs/` and are **not** duplicated under `android/`. The Gradle build registers a variant-aware `CopyThemePacksTask` (`copyDebugThemePacks` / `copyReleaseThemePacks`) that copies `../themes/packs/*.json` into generated assets under `themes/` before asset merging.
