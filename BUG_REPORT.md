# Bug Report — DRAGO DINO AI PROFESSIONAL 2.0

## 1. Bugs Discovered & Fixed

| Severity | File | Root Cause | Fix Applied |
| --- | --- | --- | --- |
| **CRITICAL** | `DinoCaptureService.kt` | `onTrimMemory()` checked `level >= TRIM_MEMORY_RUNNING_CRITICAL (15)`. Because `TRIM_MEMORY_UI_HIDDEN (20) > 15`, switching to Google Chrome killed active capture with `LOW_MEMORY`. | Changed check to `level == TRIM_MEMORY_RUNNING_CRITICAL \|\| level >= TRIM_MEMORY_COMPLETE`. |
| **HIGH** | `DinoCaptureService.kt` | `recreateSurface()` manipulated `VirtualDisplay`, `ImageReader`, and `converter.reset()` outside `DragoCaptureThread`. | Posted resize/surface-swap/close/`converter.reset()` onto `captureHandler`. |
| **HIGH** | `DinoCaptureService.kt` | `releaseCaptureResources()` could race between `projectionCallback.onStop()` (capture thread) and `onStartCommand(ACTION_STOP)`/`onTaskRemoved()`/`onDestroy()` (main thread). | Added `resourceLock` snapshot-and-clear section before releasing system resources. |
| **HIGH** | `FeedbackManager.kt` | `ToneGenerator` creation/playback on background coordinator thread raced with delayed release runnable on main thread. | Confined entire `ToneGenerator` lifecycle strictly to `Looper.getMainLooper()`. |
| **MEDIUM-HIGH** | `FrameBuffer.kt` | 2-slot unsynchronized ring buffer could let a slow consumer's frame buffer be overwritten by frame N+2 or race with `reset()`. | Upgraded to **3-slot triple buffer** and added `@Synchronized` on `reset()` and `convert()`. |
| **MEDIUM** | `DinoSessionCoordinator.kt` | `gesturesSent` incremented blindly on dispatch call even when `dispatchGesture` returned `false` or was cancelled. | Wired `onResult(Boolean)` completion callback guarded by `sessionGeneration` and `!emergencyStopped`. |
| **MEDIUM** | `ChromeDinoVisionDetector.kt` | Kotlin operator-precedence bug dropped the `+0.10f` confidence bonus for `CACTUS` density and `BIRD` clearance; orientation switch did not reset `lastObstacleHash`/`lastNearestObstacleTsMs`. | Added explicit parentheses around bonus expressions and reset tracking fields on dimension changes. |
| **MEDIUM** | `MainViewModel.kt` | `observeHistory()` started a new Room Flow collector without cancelling the previous one on Retry. | Tracked `historyJob: Job?` and cancelled prior collector before launching a new one. |
| **LOW** | `HomeScreen.kt`, `UiComponents.kt`, `SettingsScreen.kt` | Duplicate `copy_diagnostics_button` testTag when ErrorBanner + Diagnostics panel are both shown; potential header/pill/dialog-button wrap or overlap under large font scales. | Renamed diagnostics panel tag to `diagnostics_panel_copy_button`, added `Modifier.weight(1f)` and `maxLines = 1` where needed. |
| **LOW** | `Theme.kt` | `DragoLightColorScheme` omitted `surfaceContainer*` tokens, causing default M3 tinted containers in light theme. | Added matching neutral `surfaceContainerLowest..surfaceContainerHighest` colors. |
| **LOW** | `strings.xml`, `colors.xml`, `HomeScreen.kt`, `DinoSessionCoordinatorTest.kt` | 69 unused legacy strings, 3 unused colors, and unused imports. | Removed unused resources and imports; verified 0 unresolved refs. |
| **CI / BUILD** | `.github/workflows/android-build.yml` | `:app:validateSigningDebug` failed on GitHub because `.gitignore` excludes `debug.keystore` required by `debugConfig`. | Added safe restoration from `debug.keystore.base64` with explicit `keytool` verification step and optional non-blocking release build. |

*(Earlier v2.0 fixes also remain in place: `accessibility_service_config.xml` packageNames removal, `startForegroundSafe()` boolean gate, `Channel.CONFLATED` single consumer, 3-frame Game Over symmetry validation, and 5 `LocalContextGetResourceValueCall` Lint error fixes in `MainActivity.kt`.)*

## 2. Remaining Known Limitations & Risks
- **Physical device validation pending (Infinix X6857B, Android 16)**: CV contrast/lane thresholds, notification monochrome icon rendering, and `DinoAccessibilityService` tap/duck placement have **not** been tested on physical hardware against live `chrome://dino`.
- **OEM transient overlays**: `DinoAccessibilityService.IGNORED_TRANSIENT_PACKAGES` currently filters `com.android.systemui` and Gboard only; Infinix/XOS system overlays may need to be observed on-device if they steal window-state events.
- **Deprecated Kotlin warnings (`TRIM_MEMORY_RUNNING_CRITICAL`, `TRIM_MEMORY_COMPLETE`)**: Android 14+ deprecated these constants in favor of `TRIM_MEMORY_BACKGROUND`/`UI_HIDDEN`; retained cautiously to protect pre-API 34 devices while still ignoring `TRIM_MEMORY_UI_HIDDEN`.
- **Unused retained interface**: `ScreenFrameSource` in `Contracts.kt` is unused and retained safely.
- **Release keystore absent**: Release signing requires owner-supplied `my-upload-key.jks`, `STORE_PASSWORD`, and `KEY_PASSWORD` outside this environment.
- **No Git remote in container**: Changes have not been pushed to `drago-0007/DRAGO-DINO-AI-PROFESSIONAL-2.0` (`main`); push via your GitHub workflow / ZIP deliverables.
- **Template metadata preserved**: `compileSdk/targetSdk = 37`, `namespace = "com.example"`, and `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API` in `metadata.json` remain unchanged per platform policy; zero network/Gemini code or `INTERNET` permission exists in the APK.
