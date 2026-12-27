# Test Report — DRAGO DINO AI PROFESSIONAL 2.0

All results below reflect commands actually executed in the cloud build container (`/app/applet`). Unexecuted checks are explicitly labeled **NOT TESTED**.

## 1. Automated Verification Summary
| Check | Command | Result | Details |
| --- | --- | --- | --- |
| Static Project Analyzer | `python3 tools/project_analyzer.py --root .` | **PASS** | 114 files scanned (`27` main kt, `8` test kt, `18` main xml); **0 errors, 0 warnings**; 0 duplicate declarations; 0 layer violations; 0 unresolved resources; 0 legacy dino logo references; `INTERNET` permission absent. |
| Analyzer Failure-Path Tests (`/tmp`) | Python temporary-copy tests (4 cases) | **PASS** | Valid copy -> exit `0`; injected `INTERNET` -> exit `1`; injected legacy logo -> exit `1`; deleted branding asset -> exit `1`. |
| Workflow Structural Check | Python check (0 tabs, no `\|\| true`, step IDs, `bash -n`) | **PARTIAL** | `android-debug.yml` (13 bash blocks, 12 step IDs) and `android-release.yml` (6 bash blocks, 5 step IDs) passed all structural checks; **PyYAML not installed locally**. |
| Dependency Validation (Stage 3) | `./gradlew :app:dependencies --configuration debugRuntimeClasspath --console=plain` | **PASS** | Exit `0` (1000 lines, 0 unresolved, 0 dynamic/`SNAPSHOT` versions across 4 build/catalog files). |
| Full Clean Build & Verify Pipeline | `bash tools/build_and_verify.sh --clean` | **PASS** | All 9 stages completed with exit code `0`. |
| Unit & Robolectric Tests (SDK 36) | `./gradlew :app:testDebugUnitTest --console=plain` | **PASS** | **36/36 passed**, 0 failed, 0 errors, 0 skipped. |
| Android Lint (`lintDebug`) | `./gradlew :app:lintDebug --console=plain` | **PASS** | **0 errors, 53 warnings** (reviewed below; reports at `app/build/reports/lint-results-debug.{html,txt,xml}`). |
| Debug APK Packaging | `./gradlew :app:assembleDebug --console=plain` | **PASS** | `app/build/outputs/apk/debug/app-debug.apk` (`22M`, `22140491` bytes). |
| APK ZIP Integrity | `unzip -t app/build/outputs/apk/debug/app-debug.apk` | **PASS** | No errors detected in compressed data. |
| APK Manifest Audit | `aapt2 dump badging` | **PASS** | `com.drago.dinoai` v1.0 (`versionCode=1`), `targetSdk=37`, label `DRAGO DINO AI`, **no `INTERNET` permission**, **no `SYSTEM_ALERT_WINDOW` permission**. |
| APK Signature Check | `apksigner verify --verbose` | **PASS** | Verified (APK Signature Scheme v2: `true`, 1 debug signer). |
| Signed Release APK | Owner keystore check | **BLOCKED** | Owner release keystore (`my-upload-key.jks`), `STORE_PASSWORD`, and `KEY_PASSWORD` are not available in this container. |
| GitHub Actions Remote Run & Branch Protection | N/A | **NOT TESTED** | `/app/applet` is not a Git repository; no remote push/admin access from container. |
| Connected / Instrumented UI Tests | N/A | **NOT TESTED** | No Android emulator or ADB available in container. |
| Physical Device Test (**Infinix X6857B, Android 16**) | N/A | **NOT TESTED** | Requires installing the APK on physical hardware and testing against live `chrome://dino`. |

## 2. Unit & Robolectric Test Suites (Exact XML Results)
| Suite | Tests | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| `ChromeDinoVisionDetectorTest` | 6 | 6 | 0 | 0 | 0 |
| `ChromePermissionProviderTest` | 3 | 3 | 0 | 0 | 0 |
| `DecisionPolicyTest` | 8 | 8 | 0 | 0 | 0 |
| `DinoSessionCoordinatorTest` | 6 | 6 | 0 | 0 | 0 |
| `EngineStateMachineTest` | 4 | 4 | 0 | 0 | 0 |
| `ExampleRobolectricTest` | 2 | 2 | 0 | 0 | 0 |
| `FloatingShortcutControllerTest` | 5 | 5 | 0 | 0 | 0 |
| `SessionSettingsAndErrorTest` | 2 | 2 | 0 | 0 | 0 |
| **Total** | **36** | **36** | **0** | **0** | **0** |

### New Tests Added in Phase 17
- `FloatingShortcutControllerTest`:
  - `clampPosition prevents offscreen coordinates across portrait and landscape`
  - `debounce suppresses rapid double taps and allows taps after interval`
  - `play pause and stop action resolution matches session states`
  - `all 4 controls respect disconnected service state and debounce repeated taps` (also verifies honest `onAttachStateChanged` failure/detach callbacks)
  - `status dot colors and chrome launch toast mappings cover every branch`
- `ChromePermissionProviderTest`:
  - `openChromeDino returns CHROME_NOT_INSTALLED honestly when Chrome is absent`
  - `snapshot distinguishes accessibility setting enabled from live service bound`
  - `chrome dino url constant matches official Chrome Dino route`
- `DinoSessionCoordinatorTest`:
  - `effectiveControlMode stays MANUAL_ASSIST when setting is enabled but service is unbound`
  - `WAITING_FOR_CHROME transitions cleanly to RUNNING when Chrome enters foreground`
  - `stop sets lastSessionStopped, duplicate emergencyStop is idempotent, and start resets flag`

## 3. Android Lint Warning Breakdown (`0 errors, 53 warnings`)
| Lint Issue ID | Count | Review |
| --- | ---: | --- |
| `GradleDependency` | 23 | Newer AndroidX/library versions exist; pinned for template compatibility with AGP 9.1.1 / Kotlin 2.4.21. |
| `UseKtx` | 11 | Optional KTX extension style suggestions (e.g., `Uri.parse`, `Color.parseColor`). |
| `NewerVersionAvailable` | 9 | Newer non-AndroidX library versions available; intentionally deferred to avoid churn. |
| `IconLauncherShape` | 5 | Non-adaptive legacy `mipmap-*/ic_launcher.png` square icons (adaptive XML icons handle modern round/squircle masks). |
| `IconLocation` | 3 | Static branding rasters stored in `res/drawable/`. |
| `AndroidGradlePluginVersion` | 2 | AGP update notice; pinned per container toolchain compatibility. |

## 4. Final Debug APK Artifact
- **Path**: `app/build/outputs/apk/debug/app-debug.apk`
- **Size**: `22M`
- **SHA-256**: `cfdc97c2e9b16e5d835f588b9dde7915f61069e4d7410163cf366fa9386e8092`

## 5. Manual Physical-Device Checklist (Pending — Infinix X6857B, Android 16)
1. Install `app-debug.apk` and confirm **DEMON CASTLE** launcher icon + themed monochrome icon + notification small icon render cleanly.
2. Enable Accessibility Service and confirm the **4-control floating shortcut bar** appears over Chrome and other apps (no `Display over other apps` prompt needed).
3. Tap **Open Chrome** from Home and from the floating bar; verify whether Chrome opens `chrome://dino` directly or displays the honest manual-navigation fallback.
4. Drag the floating bar, rotate portrait ↔ landscape, verify clamping, repeated-tap debounce, and Chrome vs non-Chrome border highlight.
5. Verify **Play/Pause/Resume**, **Emergency Stop** (status shows `"Stopped"`, no duplicate sound/haptic), **Open Chrome**, **Open App**, and disconnected-service recovery action on Home.
6. Confirm switching to Chrome does **not** trigger `LOW_MEMORY` stop, and test cactus jump / bird duck / session history persistence against live `chrome://dino`.
