# DRAGO DINO AI — Build & Verification Report

## Environment Discovery
- **Workspace root**: `/app/applet`
- **JDK**: OpenJDK `21.0.13.1` (Temurin LTS)
- **ANDROID_SDK_ROOT**: `/opt/android/sdk`
- **Installed SDK Platforms**: `android-36`, `android-36.1`, `android-37.0`
- **Installed Build Tools**: `36.0.0`, `37.0.0`
- **Gradle Wrapper**: `9.3.1`
- **Android Gradle Plugin**: `9.1.1`
- **Kotlin**: `2.4.21` (KSP `2.3.14`)
- **Compose BOM**: `2026.06.01`
- **SDK Configuration (preserved from project template)**: `compileSdk = 37`, `targetSdk = 37`, `minSdk = 24`
- **Namespace / Application ID**: `namespace = "com.example"` (template source root preserved), `applicationId = "com.drago.dinoai"`
- **ADB / Emulator / Physical Device**: Not available inside the cloud build container

## Verification Level
**Artifact Verified** (build compiled, unit & Robolectric tests passed, APK ZIP/signature/manifest/SHA-256 verified).
Emulator installation and physical **Infinix X6857B (Android 16 / API 36)** installation are **NOT RUN**.

## Test & Check Results
| Check | Command / Tool | Result | Notes |
| --- | --- | --- | --- |
| Debug Build (`assembleDebug`) | `compile_applet` | **PASS** | Compiled cleanly after fixing missing `dp` import in `AboutScreen.kt`. |
| Unit & Robolectric Tests (API 36) | `./gradlew :app:testDebugUnitTest --console=plain` | **PASS** | All 19 tests passed (state machine, 25x cycle regression, decision safety gates, CV screen rejection, light/dark theme detection, settings clamping, diagnostic sanitization, offline manifest check, Room persistence + corrupt-enum recovery + NaN write sanitization). |
| APK ZIP Integrity | `unzip -t app/build/outputs/apk/debug/app-debug.apk` | **PASS** | No errors detected in compressed data. |
| APK Signature Check | `apksigner verify --verbose` | **PASS** | Verified (APK Signature Scheme v2: true, 1 debug signer). |
| Manifest Permission Audit | `aapt2 dump badging` | **PASS** | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, `VIBRATE` only. **No `INTERNET` permission.** |
| Android Lint | Not executed | **NOT RUN** | Skipped in favor of faster compile + JVM/Robolectric verification in this turn; run `./gradlew :app:lintDebug` locally before store release. |
| Connected / Instrumented UI Tests | N/A | **NOT RUN** | No emulator or ADB available in build container. |
| Real-Device Test (Infinix X6857B / Android 16) | N/A | **NOT RUN** | Requires physical device installation and Chrome `chrome://dino` manual validation. |

## Debug APK Artifact Details
- **Path**: `app/build/outputs/apk/debug/app-debug.apk`
- **Size**: `22M`
- **Package / Version**: `com.drago.dinoai` — `versionName='1.0'`, `versionCode='1'`
- **SHA-256**: `547453db925dc623c1f9ec993e464b68034e62a1578d6b8ce46b00b92c7fe1e9`
- **DEX files**: `classes.dex` .. `classes11.dex` present
- **Native Libraries**: AndroidX only (`libandroidx.graphics.path.so`, `libdatastore_shared_counter.so`) for `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`

## Known Caveats & Next Steps
- **Template SDK & Namespace**: `compileSdk/targetSdk` remain at `37` and `namespace` remains `com.example` to keep the AI Studio build template compatible while installing under `applicationId = "com.drago.dinoai"`.
- **Transitive Coil Resource**: `coil-compose` (used only for local `R.drawable.*` images) transitively includes `okhttp3/internal/publicsuffix/publicsuffixes.gz`, though `INTERNET` permission is omitted and zero network requests are made.
- **Google Services Plugin Warning**: `googleServices.missing.passthrough=true` logs a benign warning because Firebase / `google-services.json` is intentionally unused in this offline-first app.
- **On-Device Calibration Required**: Verify `ChromeDinoVisionDetector` thresholds and `DinoAccessibilityService` gesture placement on your Infinix X6857B against live `chrome://dino` frames in both portrait and landscape and light/dark themes.
- **Release Signing**: No release keystore was provided; this artifact is a **debug** APK signed with the debug certificate only.
