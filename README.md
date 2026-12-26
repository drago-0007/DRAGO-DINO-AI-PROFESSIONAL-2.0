# DRAGO DINO AI

Offline-first Android computer-vision assistant designed to observe and control the **original Chrome Dinosaur game** (`chrome://dino`) with explicit user consent.

## Important Honesty Notice
- This app **does not** contain a Dino clone, imitation game, prerecorded demo, or simulated gameplay.
- Google Chrome is a separate app and must be opened by the user at `chrome://dino`.
- No software can guarantee zero defects across every Android device or Chrome version. On low confidence, stale frames, or restricted gesture environments, DRAGO DINO AI **pauses safely** instead of guessing, and supports **Manual-Assist (observe-only)** mode.

## Key Features
- **Offline-first & private**: `INTERNET` permission is intentionally omitted. No accounts, ads, analytics, or cloud uploads.
- **Explicit user consent**: Uses Android `MediaProjection` per session and an optional, minimal `AccessibilityService` (`canRetrieveWindowContent="false"`) scoped strictly to Chrome window detection and gesture dispatch.
- **Genuine local CV pipeline**: Pure-Kotlin luminance detector (`ChromeDinoVisionDetector`) with flat-canvas screen rejection, automatic light/dark Chrome theme adaptation, dynamic horizon line detection, obstacle clustering, and temporal hysteresis.
- **Safe state machine**: `IDLE → CHECKING_PERMISSIONS → WAITING_FOR_CHROME → CALIBRATING → READY → RUNNING ↔ PAUSED → GAME_OVER → STOPPING → IDLE` (plus `ERROR`), with cooldowns, duplicate prevention, rolling action rate cap, and always-accessible **Emergency Stop** (in-app and persistent notification action).
- **Local storage only**: Preferences DataStore for validated settings and Room database for local session summaries (scores are explicitly shown as *Not verified* unless reliably detected).
- **Adaptive Clean Hacker Lab UI**: Jetpack Compose + Material 3, dark charcoal base, restrained emerald green primary accent, muted cyan info accent, bundled Google Fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), bottom `NavigationBar` on phones, and `NavigationRail` on wide screens.

## Architecture & State Machine
```text
presentation/  Compose screens (Onboarding, Home, Control, History, Settings, About), MainViewModel
domain/        Pure Kotlin models, EngineStateMachine, DecisionPolicy, AppError, Contracts
vision/        GrayscaleFrame, RgbaToGrayscaleConverter, ChromeDinoVisionDetector
data/          Room SessionDatabase, RoomSessionRepository, DataStoreSettingsRepository
platform/      DinoCaptureService (MediaProjection FGS), DinoAccessibilityService, ChromePermissionProvider, DinoSessionCoordinator, FeedbackManager
```

State transitions:
- `IDLE` → `CHECKING_PERMISSIONS`, `ERROR`
- `CHECKING_PERMISSIONS` → `WAITING_FOR_CHROME`, `CALIBRATING`, `PAUSED`, `STOPPING`, `ERROR`, `IDLE`
- `WAITING_FOR_CHROME` → `CALIBRATING`, `READY`, `PAUSED`, `STOPPING`, `ERROR`
- `CALIBRATING` → `READY`, `RUNNING`, `WAITING_FOR_CHROME`, `PAUSED`, `STOPPING`, `ERROR`
- `READY` → `RUNNING`, `CALIBRATING`, `WAITING_FOR_CHROME`, `PAUSED`, `STOPPING`, `ERROR`
- `RUNNING` → `PAUSED`, `GAME_OVER`, `WAITING_FOR_CHROME`, `CALIBRATING`, `STOPPING`, `ERROR`
- `PAUSED` → `CHECKING_PERMISSIONS`, `WAITING_FOR_CHROME`, `CALIBRATING`, `READY`, `RUNNING`, `STOPPING`, `ERROR`
- `GAME_OVER` → `CALIBRATING`, `RUNNING`, `PAUSED`, `WAITING_FOR_CHROME`, `STOPPING`, `ERROR`
- `STOPPING` → `IDLE`, `ERROR`
- `ERROR` → `IDLE`, `STOPPING`, `CHECKING_PERMISSIONS`
- `emergencyStop()` → `STOPPING` from any non-`IDLE` state.

## User Guide
1. **Install & first launch**: Review the 5-step onboarding guide. No permissions are requested during onboarding.
2. **Check readiness (Home)**: Confirm Google Chrome is installed. Optionally enable **Accessibility gesture service** in Android Settings for tap/swipe dispatch, and optionally allow **Notifications** for the persistent Emergency Stop button.
3. **Open Chrome Dino**: Launch Chrome separately and open `chrome://dino` (or turn off connectivity on a browser tab).
4. **Start session (Control)**: Tap **Start**, confirm the privacy explanation, and approve Android's screen capture prompt. Return to Chrome.
5. **Pause / Stop**: Use **Pause**, **EMERGENCY STOP** in the app, or the **Emergency Stop** action in the foreground notification at any time.

## Build Instructions
```bash
# Run unit & Robolectric tests
./gradlew :app:testDebugUnitTest

# Build debug APK
./gradlew :app:assembleDebug
```

## Release Signing (Owner-Supplied Only)
Never commit keystores, passwords, or secrets. Supply `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` securely via environment variables when building a signed release artifact.

## Known Limitations
- Physical-device verification on **Infinix X6857B (Android 16 / API 36)** has not been performed in this cloud container (no ADB/emulator attached).
- Chrome dark/light inversions, popups, display cutouts, or aggressive OEM battery optimization (e.g., XOS) can reduce vision confidence or interrupt foreground capture.
- Score OCR is intentionally not claimed until calibrated on real device captures (`verifiedScore = null`, displayed as *Score: Not verified*).
- Android 14–16 require fresh per-session `MediaProjection` consent.
