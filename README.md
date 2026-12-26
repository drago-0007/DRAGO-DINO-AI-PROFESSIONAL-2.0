# DRAGO DINO AI PROFESSIONAL 2.0

Offline-first Android computer-vision assistant designed to observe and control the **original Chrome Dinosaur game** (`chrome://dino`) with explicit user consent.

## Important Honesty Notice
- This app **does not** contain a Dino clone, imitation game, prerecorded demo, or simulated gameplay.
- Google Chrome is a separate app and must be opened by the user at `chrome://dino`.
- No software can guarantee zero defects across every Android device or Chrome version. On low confidence, unsupported layouts, or stale frames, DRAGO DINO AI **pauses safely** instead of guessing, and supports **Manual-Assist (observe-only)** mode.
- **Physical device testing on Infinix X6857B (Android 16 / API 36) is NOT TESTED** in this cloud environment.

## Key Features
- **Offline-first & private**: `INTERNET` permission is intentionally omitted. No accounts, ads, analytics, or cloud uploads.
- **Explicit user consent**: Uses Android `MediaProjection` per session (starting capture only after verified foreground promotion) and an optional, minimal `AccessibilityService` (`canRetrieveWindowContent="false"`) that tracks Chrome foreground transitions accurately and dispatches normalized tap/swipe gestures.
- **Double-buffered local CV pipeline**: Single-consumer `Channel(CONFLATED)` pipeline fed by a 2-slot ring buffer (`RgbaToGrayscaleConverter`). Pure-Kotlin `ChromeDinoVisionDetector` performs aspect-ratio layout validation (`UNSUPPORTED_LAYOUT`), light/dark Chrome theme adaptation, horizon detection, multi-feature `CACTUS`/`BIRD`/`UNKNOWN_OBSTACLE` classification with confidence scoring, cross-frame speed estimation, and 3-frame symmetrical Game Over + restart-button coordinate detection.
- **Safe state machine & decision policy**: `IDLE → CHECKING_PERMISSIONS → WAITING_FOR_CHROME → CALIBRATING → READY → RUNNING ↔ PAUSED → GAME_OVER → STOPPING → IDLE` (plus `ERROR`), with Emergency Stop priority, obstacle/Game Over confidence gates, cooldowns, Auto Restart **OFF by default**, and `consecutiveGameOverFrames` reset when Auto Restart is disabled or coordinates are missing.
- **Local storage only**: Preferences DataStore for validated settings (`soundVolume`, `darkTheme`, `showDiagnostics`) and Room **v2** (`MIGRATION_1_2` preserving history while adding `errorCode`) for session summaries (scores are shown as *Not verified* unless reliably detected).
- **Simplified 3-tab UI**: Jetpack Compose + Material 3 with **Home**, **History**, and **Settings** tabs, live Dark/Light theme toggle, Smart Setup Checker, Calibration mini-badges, optional Diagnostics panel, and Privacy/Help/About dialogs.

## Architecture
```text
presentation/  Compose screens (Onboarding, Home, History, Settings), MainViewModel
domain/        Pure Kotlin models, EngineStateMachine, DecisionPolicy, AppError, Contracts
vision/        FrameBuffer (double-buffered ring), ChromeDinoVisionDetector
data/          Room SessionDatabase v2 (MIGRATION_1_2), RoomSessionRepository, DataStoreSettingsRepository
platform/      DinoCaptureService, DinoAccessibilityService, ChromePermissionProvider, DinoSessionCoordinator, FeedbackManager
```

## User Guide
1. **First launch**: Review the 3-step onboarding guide. No permissions are requested during onboarding.
2. **Smart Setup Checker (Home)**: Confirm Chrome is installed and screen layout is supported. Optionally enable **Accessibility gesture service** for tap/swipe dispatch and **Notifications** for the persistent Emergency Stop button.
3. **Open Chrome Dino**: Launch Chrome separately and open `chrome://dino`.
4. **Start session (Home)**: Tap **Start**, confirm the privacy explanation, and approve Android's screen capture prompt. Return to Chrome.
5. **Pause / Stop**: Use **Pause**, **Resume**, **Stop**, **Emergency Stop** in-app, or the **Emergency Stop** notification action at any time.
6. **Optional Diagnostics**: Enable **Show Diagnostics** in **Settings** to inspect live latency, dropped frames, calibration state, and obstacle confidence.

## Build & Verify Commands
```bash
# Run unit & Robolectric tests (API 36)
./gradlew :app:testDebugUnitTest --console=plain

# Run Android Lint
./gradlew :app:lintDebug --console=plain

# Build debug APK
./gradlew :app:assembleDebug
```

## Release Signing (Owner-Supplied Only)
Never commit keystores, passwords, or secrets. Supply `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` securely via environment variables when building a signed release artifact.

## Known Limitations
- **PHYSICAL DEVICE TESTING: NOT TESTED** — Infinix X6857B (Android 16 / API 36) live Chrome Dino gameplay testing requires physical hardware.
- Chrome dark/light inversions, popups, display cutouts, or aggressive OEM battery optimization (e.g., XOS) can reduce vision confidence or interrupt foreground capture.
- Score OCR is intentionally omitted until calibrated on real device captures (`verifiedScore = null`).
- Android 14–16 require fresh per-session `MediaProjection` consent.
