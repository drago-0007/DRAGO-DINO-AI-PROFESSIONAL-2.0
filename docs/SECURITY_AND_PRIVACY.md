# Security & Privacy — DRAGO DINO AI PROFESSIONAL 2.0

## Strict Offline-First Architecture
- **No `android.permission.INTERNET`** in `AndroidManifest.xml` (verified by `tools/project_analyzer.py`, `tools/build_and_verify.sh`, `.github/workflows/android-debug.yml`, and `AppLaunchAndNavigationTest`).
- **No `android.permission.SYSTEM_ALERT_WINDOW`** — the floating shortcut bar uses `TYPE_ACCESSIBILITY_OVERLAY`, automatically torn down whenever Accessibility disconnects.
- **No window content reading** — `accessibility_service_config.xml` keeps `canRetrieveWindowContent="false"`. Only `TYPE_WINDOW_STATE_CHANGED` package names are inspected to know whether Google Chrome is foregrounded.
- **Transient RAM-only frames** — MediaProjection RGBA frames are downsampled to grayscale in a leased in-memory buffer pool (`RgbaToGrayscaleConverter`), processed in RAM, and immediately released. Zero images are saved to disk or transmitted.
- **Local-only storage** — Preferences (`DataStore`) and session summaries (`Room`) remain strictly in app-private storage.
- **Safe diagnostics** — `AppError.toSafeDiagnosticReport(...)` sanitizes file paths (`[path]`) and emits only error codes, version, API level, state/mode, counters, latency, and recent error codes.

## Signing & Secrets Hygiene
- Debug builds use `debugConfig` pointing to `${rootDir}/debug.keystore` (`androiddebugkey` / `android` — standard non-secret debug credentials).
- Release signing requires CI/environment secrets (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) and skips safely if absent.
- No private keystores, API keys, or release passwords are committed.

## Honest Platform Metadata Disclosure (`metadata.json`)
- Root `metadata.json` is an **AI Studio platform configuration file** (ignored by Android OS & Gradle). It retains `"MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API"` solely because AI Studio's platform rule prohibits removing that entry.
- The actual Android application (`com.drago.dinoai`) contains **zero** Gemini/Firebase/cloud/network SDK dependencies in `app/build.gradle.kts`, **zero** `INTERNET` permission, and performs **100% on-device** processing.
