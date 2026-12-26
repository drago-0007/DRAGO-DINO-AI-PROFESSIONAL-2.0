# DRAGO DINO AI PROFESSIONAL 2.0 — Build & Verification Report

## Environment Discovery
- **Workspace root**: `/app/applet` (**not** a Git repository; GitHub remote `drago-0007/DRAGO-DINO-AI-PROFESSIONAL-2.0` is unreachable from this container)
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
**Artifact Verified (Debug Build + Unit/Robolectric Tests + Lint 0 Errors + DEMON CASTLE Branding Verified + APK Integrity/Signature/Manifest/SHA-256)**.
Emulator installation and **PHYSICAL DEVICE TESTING: NOT TESTED** (Infinix X6857B, Android 16 / API 36).

## Test & Check Results
| Check | Command / Tool | Result | Notes |
| --- | --- | --- | --- |
| Debug Build (`assembleDebug`) | `compile_applet` | **PASS** | Compiled cleanly with zero errors after replacing dinosaur logo with **DEMON CASTLE** branding. |
| Release Build (`assembleRelease`) | Keystore check | **BLOCKED** | Owner-supplied `my-upload-key.jks`, `STORE_PASSWORD`, and `KEY_PASSWORD` are not configured in this build environment; no fake signing credentials were invented. |
| Unit & Robolectric Tests (API 36) | `./gradlew :app:testDebugUnitTest --console=plain` | **PASS** | **22/22 passed**, 0 failed, 0 errors, 0 skipped (`ChromeDinoVisionDetectorTest`: 5, `DecisionPolicyTest`: 8, `DinoSessionCoordinatorTest`: 1, `EngineStateMachineTest`: 4, `ExampleRobolectricTest`: 2, `SessionSettingsAndErrorTest`: 2). |
| Android Lint (`lintDebug`) | `./gradlew :app:lintDebug --console=plain` | **PASS** | **0 errors, 114 warnings** (remaining warnings are dependency update notices, unused legacy string/color resources, and icon density/shape hints). |
| Old Branding Asset Audit | `grep` + `unzip -l app-debug.apk` | **PASS** | Zero references to `ic_dino_ai_logo` or `img_lab_banner` in source or packaged APK. |
| APK ZIP Integrity | `unzip -t app/build/outputs/apk/debug/app-debug.apk` | **PASS** | No errors detected in compressed data. |
| APK Signature Check | `apksigner verify --verbose` | **PASS** | Verified (APK Signature Scheme v2: true, 1 debug signer). |
| Manifest Permission Audit | `aapt2 dump badging` | **PASS** | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, `VIBRATE`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` only. **No `INTERNET` permission.** |
| Connected / Instrumented UI Tests | N/A | **NOT TESTED** | No emulator or ADB available in build container. |
| Physical Device Test (Infinix X6857B / Android 16) | N/A | **NOT TESTED** | Requires physical device installation and live `chrome://dino` validation. |

## Debug APK Artifact Details
- **Path**: `app/build/outputs/apk/debug/app-debug.apk`
- **Build Type**: Debug (debug keystore only; release keystore not supplied)
- **Size**: `22M`
- **Package / Version**: `com.drago.dinoai` — `versionName='1.0'`, `versionCode='1'`
- **SHA-256**: `d0e584aeaf7a1762818d6c3fd64c226bd48fbd8b0adda4ced8ed36a8913ffbdc`
- **Icon Resources Verified**: `ic_demon_castle_logo.png`, `ic_demon_castle_monochrome.xml`, `ic_launcher_background.xml` (`#0D1215`), `ic_launcher_foreground.xml` (`66dp` safe zone), `img_demon_castle_banner.jpg`, `mipmap-anydpi-v26/ic_launcher*.xml`, and all 5 density `ic_launcher.png` / circular `ic_launcher_round.png`.

## Known Caveats & Next Steps
- **No Git Repository**: `/app/applet` contains no `.git` directory or remote; `.github/workflows/android-build.yml` was added so GitHub Actions will test, lint, build debug APK, and conditionally build signed release APK once pushed with owner secrets.
- **Template Metadata & SDK**: `compileSdk/targetSdk` remain `37`, `namespace` remains `com.example`, and `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API` stays in `metadata.json` per AI Studio platform policy — zero Gemini or network code and zero `INTERNET` permission exist in the APK.
- **On-Device Calibration Required**: Verify `ChromeDinoVisionDetector` thresholds, notification icon rendering, and `DinoAccessibilityService` gesture placement on Infinix X6857B (Android 16) against live `chrome://dino` frames.
- **Release Signing**: No release keystore was provided; this artifact is a **debug** APK signed with the debug certificate only.
