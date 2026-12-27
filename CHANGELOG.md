# Changelog

## 2.0 (Complete Repair, Audit, UI Simplification & DEMON CASTLE Branding)
- **DEMON CASTLE branding & launcher icon**: Completely removed `ic_dino_ai_logo.png` and `img_lab_banner.jpg` dinosaur artwork. Added minimal dark gothic **DEMON CASTLE** emblem (`ic_demon_castle_logo.png`), matching `#0D1215` adaptive icon background, `66dp`-safe foreground, crisp monochrome vector (`ic_demon_castle_monochrome.xml`) for Android 13+ themed icons and notification small icon, circular-masked `ic_launcher_round.png` across all 5 densities (`mdpi`–`xxxhdpi`), `#0D1215` splash/window background, and `img_demon_castle_banner.jpg` onboarding hero banner. Updated `home_guide_step_3` to reference the Home tab and updated `home_hero_cd`.
- **GitHub Actions CI**: Added `.github/workflows/android-build.yml` to run unit/Robolectric tests, Lint, build/upload debug APK, and conditionally build/upload a signed release APK when owner-supplied repository secrets are configured.
- **Foreground service safety**: `DinoCaptureService.startForegroundSafe()` now returns explicit `Boolean`; capture starts only after verified foreground promotion, duplicate starts are guarded by `startingInProgress`/`isRunning`, `onConfigurationChanged()` recreates the virtual display surface, and conversion is skipped when `!coordinator.shouldAcceptFrames()`.
- **Accessibility foreground tracking fix**: Removed `android:packageNames` from `accessibility_service_config.xml` so Android delivers window-state events when switching away from Chrome (fixing stale `isChromeForeground = true`), while ignoring transient `com.android.systemui`/Gboard events and adding `gestureGeneration` cancellation guards.
- **Pipeline & memory improvements**: Replaced per-frame coroutine spawning in `DinoSessionCoordinator` with a single consumer over `Channel<GrayscaleFrame>(Channel.CONFLATED)` and upgraded `RgbaToGrayscaleConverter` to a double-buffered 2-slot ring buffer with stride/dimension checks and `reset()`.
- **Computer vision & decision safety upgrades**: Added `UNSUPPORTED_LAYOUT` aspect-ratio rejection, multi-feature `CACTUS`/`BIRD`/`UNKNOWN_OBSTACLE` classification with confidence scoring, cross-frame horizontal speed estimation, 3-frame symmetrical Game Over + restart-button coordinate detection, `emergencyStopped` override, and fixed `consecutiveGameOverFrames` reset when Auto Restart is OFF / Manual-Assist / missing coordinates.
- **Feedback audio fix**: Fixed premature `ToneGenerator.release()` in `FeedbackManager` via delayed `Handler` cleanup and added persisted `soundVolume` (0–100).
- **Database & settings**: Upgraded Room to **v2** with non-destructive `MIGRATION_1_2` adding `errorCode TEXT`; added `soundVolume`, `darkTheme`, and `showDiagnostics` to DataStore (removed unused `reducedMotion`).
- **UI cleanup**: Simplified navigation to 3 tabs (**Home**, **History**, **Settings**), deleted `ControlScreen.kt`, `AboutScreen.kt`, and template `ExampleUnitTest.kt`, streamlined onboarding to 3 steps, added Smart Setup Checker, Calibration mini-badges, live dark/light theme, optional Diagnostics panel, and Privacy/Help/About dialogs.
- **Full audit bug fixes**:
  - `DinoCaptureService`: fixed `onTrimMemory()` so `TRIM_MEMORY_UI_HIDDEN (20)` no longer terminates capture when switching to Chrome (changed threshold check to `level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE`), and posted `recreateSurface()` resize/surface-swap/close/`converter.reset()` onto `captureHandler`.
  - `FeedbackManager`: replaced with thread-safe version confining `ToneGenerator` creation, playback, and delayed release strictly to `mainHandler`.
  - `ChromeDinoVisionDetector`: fixed Kotlin operator-precedence bug in `CACTUS`/`BIRD` confidence bonuses and reset `lastObstacleHash`/`lastNearestObstacleTsMs` on orientation/resolution changes.
  - `MainViewModel`: tracked and cancelled prior `historyJob` in `observeHistory()` to prevent duplicate Room Flow collectors on Retry.
  - Cleaned unused imports (`HomeScreen.kt`, `DinoSessionCoordinatorTest.kt`), removed **69 unused strings** from `strings.xml`, and emptied unused entries in `colors.xml`.
- **Intelligent rebuild, concurrency hardening & tooling**:
  - `FrameBuffer`: upgraded `RgbaToGrayscaleConverter` to a `@Synchronized` **3-slot triple-buffered ring buffer** to prevent concurrent frame overwrite tearing and teardown races.
  - `DinoCaptureService`: protected `releaseCaptureResources()` with `resourceLock` against concurrent `projectionCallback.onStop()` / lifecycle teardown.
  - `DinoSessionCoordinator`: wired `onResult(Boolean)` callback for jump/duck/restart gestures so `gesturesSent` and `lastActionTimestampMs` track actually completed gestures; injected `isChromeForegroundProvider` for deterministic testing.
  - `HomeScreen` / `UiComponents` / `SettingsScreen` / `Theme`: fixed potential header/pill/dialog-button overlap under large font scales, gave inline diagnostics copy button a unique `diagnostics_panel_copy_button` testTag, and defined explicit `surfaceContainer*` tokens in `DragoLightColorScheme`.
  - Added `tools/project_analyzer.py`, `tools/build_and_verify.sh`, `PROJECT_ANALYSIS.md`, `ARCHITECTURE.md`, `BUILD_GUIDE.md`, `TEST_REPORT.md`, and `BUG_REPORT.md`.
- **Lint & test verification**: Static analyzer **0 errors, 0 warnings**; **25/25** unit + Robolectric API 36 tests; `lintDebug` (**0 errors, 42 warnings**).

## 1.0 (Initial Build)
- Configured application ID `com.drago.dinoai`, project name `DRAGO DINO AI`, custom adaptive launcher icon, and bundled OFL fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`).
- Disabled unused cloud/network/Firebase/Retrofit dependencies and omitted `INTERNET` permission for strict offline-first operation.
- Added pure-Kotlin domain layer, initial CV pipeline, Room v1 history, DataStore settings, `MediaProjection` foreground service, minimal `AccessibilityService`, 5-step onboarding, and 5-tab Compose UI.
