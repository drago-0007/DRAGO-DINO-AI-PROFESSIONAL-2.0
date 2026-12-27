# Test Report — DRAGO DINO AI PROFESSIONAL 2.0

All results below reflect commands actually executed in the cloud build container (`/app/applet`). Unexecuted checks are explicitly labeled **NOT TESTED**.

## 1. Automated Verification Summary
| Check | Command | Result | Details |
| --- | --- | --- | --- |
| Static Project Analyzer | `python3 tools/project_analyzer.py --root .` | **PASS** | 84 files scanned; **0 errors, 0 warnings**; 0 duplicate declarations; 0 layer violations; 0 unresolved resources; 0 legacy dino logo references; `INTERNET` permission absent. |
| Full Build & Verify Pipeline | `bash tools/build_and_verify.sh` | **PASS** | All 8 stages completed with exit code `0`. |
| Unit & Robolectric Tests (SDK 36) | `./gradlew :app:testDebugUnitTest --console=plain` | **PASS** | **25/25 passed**, 0 failed, 0 errors, 0 skipped. |
| Android Lint (`lintDebug`) | `./gradlew :app:lintDebug --console=plain` | **PASS** | **0 errors, 42 warnings** (reviewed below). |
| Debug APK Packaging | `./gradlew :app:assembleDebug --console=plain` | **PASS** | `app/build/outputs/apk/debug/app-debug.apk` (`22M`). |
| APK ZIP Integrity | `unzip -t app/build/outputs/apk/debug/app-debug.apk` | **PASS** | No errors detected in compressed data. |
| APK Manifest Audit | `aapt2 dump badging` | **PASS** | `com.drago.dinoai` v1.0 (`versionCode=1`), `targetSdk=37`, label `DRAGO DINO AI`, **no `INTERNET` permission**. |
| APK Signature Check | `apksigner verify --verbose` | **PASS** | Verified (APK Signature Scheme v2: `true`, 1 debug signer). |
| Signed Release APK | Owner keystore check | **BLOCKED** | Owner release keystore (`my-upload-key.jks`), `STORE_PASSWORD`, and `KEY_PASSWORD` are not available in this container. |
| GitHub Actions Remote Run | N/A | **NOT RUN** | `/app/applet` is not a Git repository; no remote push access from container. |
| Connected / Instrumented UI Tests | N/A | **NOT TESTED** | No Android emulator or ADB available in container. |
| Physical Device Test (**Infinix X6857B, Android 16**) | N/A | **NOT TESTED** | Requires installing the APK on physical hardware and testing against live `chrome://dino`. |

## 2. Unit & Robolectric Test Suites (Exact XML Results)
| Suite | Tests | Passed | Failed | Errors | Skipped | Time |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `ChromeDinoVisionDetectorTest` | 6 | 6 | 0 | 0 | 0 | 0.212s |
| `DecisionPolicyTest` | 8 | 8 | 0 | 0 | 0 | 0.021s |
| `DinoSessionCoordinatorTest` | 3 | 3 | 0 | 0 | 0 | 17.338s |
| `EngineStateMachineTest` | 4 | 4 | 0 | 0 | 0 | 0.005s |
| `ExampleRobolectricTest` | 2 | 2 | 0 | 0 | 0 | 1.121s |
| `SessionSettingsAndErrorTest` | 2 | 2 | 0 | 0 | 0 | 0.005s |
| **Total** | **25** | **25** | **0** | **0** | **0** | **18.702s** |

### New Tests Added in This Rebuild
- `ChromeDinoVisionDetectorTest`:
  - `triple buffered converter rotates three ring slots safely, resets cleanly, and rejects bad stride`
  - `orientation switch resets stagnant game over counter safely`
- `DinoSessionCoordinatorTest`:
  - `projection denial sets error and dismiss returns cleanly to idle`
  - `gesturesSent increments only when gesture callback succeeds`

## 3. Android Lint Warning Breakdown (`0 errors, 42 warnings`)
| Lint Issue ID | Count | Review |
| --- | ---: | --- |
| `GradleDependency` | 23 | Newer AndroidX/library versions exist; pinned for template compatibility with AGP 9.1.1 / Kotlin 2.4.21. |
| `NewerVersionAvailable` | 9 | Newer non-AndroidX library versions available; intentionally deferred to avoid churn. |
| `IconLauncherShape` | 5 | Non-adaptive legacy `mipmap-*/ic_launcher.png` square icons (adaptive XML icons handle modern round/squircle masks). |
| `IconLocation` | 3 | Static branding rasters stored in `res/drawable/` (`ic_demon_castle_logo.png`, `img_demon_castle_banner.jpg`, `img_empty_sessions.jpg`). |
| `AndroidGradlePluginVersion` | 2 | AGP update notice; pinned per container toolchain compatibility. |

## 4. Final Debug APK Artifact
- **Path**: `app/build/outputs/apk/debug/app-debug.apk`
- **Size**: `22M`
- **SHA-256**: `ce078547714c0f8737887d4411c88a41da9739c895e7f38cc8d83560cf0974c4`

## 5. Manual Physical-Device Checklist (Pending — Infinix X6857B, Android 16)
1. Install `app-debug.apk` and confirm **DEMON CASTLE** launcher icon + themed monochrome icon + notification small icon render cleanly.
2. Complete 3-step onboarding and verify dark/light theme readability and accessibility scaling.
3. Grant Accessibility permission + MediaProjection consent and open real `chrome://dino`.
4. Confirm switching to Chrome does **not** trigger `LOW_MEMORY` stop.
5. Verify cactus jump, bird duck, orientation rotation, pause/resume, emergency stop, and session history persistence.
6. Confirm leaving Chrome pauses gesture dispatch reliably on XOS / Android 16.
