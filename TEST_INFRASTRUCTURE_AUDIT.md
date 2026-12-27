# Test Infrastructure Audit — Stage 5

## 1. Test Inventory & Executability
| Test Suite | Framework | Tests | Status | What It Actually Verifies |
| --- | --- | ---: | --- | --- |
| `ChromeDinoVisionDetectorTest` | JUnit + JVM | 6 | Executable & **PASS** | Frame analysis, cactus/bird distinction, 3-slot triple-buffer rotation & bad stride rejection, orientation switch reset. |
| `DecisionPolicyTest` | JUnit + JVM | 8 | Executable & **PASS** | Jump/duck timing, cooldowns, confidence gating, Manual-Assist override, Game Over restart policy. |
| `EngineStateMachineTest` | JUnit + JVM | 4 | Executable & **PASS** | Valid/invalid transitions, emergency stop override, pause/resume guards. |
| `SessionSettingsAndErrorTest` | JUnit + JVM | 2 | Executable & **PASS** | Safe settings clamping, typed `AppError` diagnostic report formatting. |
| `ExampleRobolectricTest` | Robolectric (SDK 36) | 2 | Executable & **PASS** | Package ID, `app_name`, absence of `INTERNET`, Room v2 migration/corruption recovery/clear. |
| `ChromePermissionProviderTest` | Robolectric (SDK 36) | 3 | Executable & **PASS** | Honest `CHROME_NOT_INSTALLED` result, `accessibilityEnabled` vs `accessibilityConnected` split, `chrome://dino` constant. |
| `DinoSessionCoordinatorTest` | Robolectric (SDK 36) | 6 | Executable & **PASS** | Frame rejection on pause, projection denial recovery, `gesturesSent` callback gating, live-service `effectiveControlMode()`, `WAITING_FOR_CHROME -> RUNNING` transition, `lastSessionStopped` + idempotent `emergencyStop()`. |
| `FloatingShortcutControllerTest` | Robolectric (SDK 36) | 5 | Executable & **PASS** | Portrait/landscape drag clamping, 350ms debounce, action resolution, disconnected service guard, honest `onAttachStateChanged` failure/detach callbacks, status colors & Chrome toast mappings. |
| `ExampleInstrumentedTest` | `AndroidJUnit4` (`androidTest/`) | 1 | **NOT EXECUTABLE in container** | Default package-name check only; requires physical device or emulator (`ADB` unavailable). |

- **Unit & Robolectric Total**: **36/36 executable, 0 obsolete, 0 skipped**.
- **XML & HTML Reports**: Generated reliably at `app/build/test-results/testDebugUnitTest/TEST-*.xml` and `app/build/reports/tests/testDebugUnitTest/`.

## 2. Configuration Verification
- `app/build.gradle.kts`: `testOptions { unitTests { isIncludeAndroidResources = true } }` enabled.
- `app/src/test/resources/robolectric.properties`: `sdk=36` pinned (Robolectric `4.16.1` max supported API).
- `testImplementation` includes `junit`, `kotlinx-coroutines-test`, `robolectric`, `androidx.core`, `androidx.junit`, `androidx.compose.ui.test.junit4`.

## 3. Gaps Identified (Honest Assessment)
- No Compose UI automated screenshot/instrumentation tests run in CI (would require Android emulator on KVM-enabled runner).
- No live hardware tests run in CI (Chrome Mobile `chrome://dino` rendering, XOS overlay rendering, real gesture latency on Infinix X6857B / Android 16).
- All 36 unit/Robolectric tests validate **real business logic, state transitions, resource/manifest rules, and error paths** — zero fake/always-true assertions.
