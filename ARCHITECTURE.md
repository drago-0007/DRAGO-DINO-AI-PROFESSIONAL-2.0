# Architecture — DRAGO DINO AI PROFESSIONAL 2.0

## 1. Product Boundary
DRAGO DINO AI is a strictly **offline-first** Android assistant for the **real original Google Chrome Dinosaur game** (`chrome://dino`). It contains **no Dino clone**, **no simulated gameplay**, **no `INTERNET` permission**, and **no cloud/AI network code**.

## 2. Layered Package Structure (`namespace = "com.example"`, `applicationId = "com.drago.dinoai"`)
Verified by `tools/project_analyzer.py` (0 duplicate declarations, 0 layer violations):

```
root (MainActivity, DragoDinoApplication)
 ├── presentation (HomeScreen, HistoryScreen, SettingsScreen, OnboardingScreen, UiComponents, MainViewModel)
 ├── platform (DinoCaptureService, DinoAccessibilityService, DinoSessionCoordinator, ChromePermissionProvider, FeedbackManager)
 ├── data (SessionDatabase [Room v2], RoomSessionRepository, DataStoreSettingsRepository)
 ├── vision (FrameBuffer [GrayscaleFrame + RgbaToGrayscaleConverter], ChromeDinoVisionDetector)
 ├── domain (EngineStateMachine, DecisionPolicy, SessionModels, AppError, Contracts)
 └── ui.theme (Color, Theme, Type)
```

### Dependency Flow (Verified)
- `data` -> `domain`
- `vision` -> `domain`
- `domain` -> `vision` (`Contracts.kt` references `GrayscaleFrame`)
- `platform` -> `domain`, `vision`, `root`
- `presentation` -> `domain`, `platform`, `ui`
- `root` -> `data`, `domain`, `platform`, `presentation`, `ui`

## 3. End-to-End Runtime Pipeline
1. **Consent & Setup (`MainActivity` / `HomeScreen` / `ChromePermissionProvider`)**
   - Detects installed Chrome packages (`com.android.chrome`, `beta`, `dev`, `canary`, `org.chromium.chrome`).
   - Checks optional Accessibility service enablement (`Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` / `DinoAccessibilityService.isConnected`) and notification permission.
   - Launches Android's system `MediaProjectionManager.createScreenCaptureIntent()` consent dialog.
2. **Screen Capture (`DinoCaptureService`)**
   - Foreground service (`foregroundServiceType="mediaProjection"`).
   - Starts capture strictly **after** `startForegroundSafe()` succeeds.
   - Creates `VirtualDisplay` + `ImageReader(RGBA_8888, maxImages=2)` on dedicated `DragoCaptureThread` (`HandlerThread`).
   - Downscales to max edge `640px`, enforces `MIN_FRAME_INTERVAL_MS = 80ms`, and immediately skips RGBA conversion when `!coordinator.shouldAcceptFrames()`.
   - Recreates `VirtualDisplay` / `ImageReader` on `captureHandler` when `onConfigurationChanged()` detects orientation/size changes.
   - Ignores `TRIM_MEMORY_UI_HIDDEN (20)` so switching to Chrome does not kill capture; releases safely on critical memory, revocation, task removal, or Stop.
3. **Frame Conversion (`RgbaToGrayscaleConverter`)**
   - `@Synchronized` **3-slot triple-buffered ring buffer** producing `GrayscaleFrame` luminance arrays without per-frame allocation and eliminating concurrent overwrite tearing between producer and consumer.
4. **Orchestration (`DinoSessionCoordinator`)**
   - Single consumer coroutine over `Channel<GrayscaleFrame>(Channel.CONFLATED)` backed by `SupervisorJob() + Dispatchers.Default`.
   - Serializes state changes through `Mutex`, enforces `sessionGeneration` cancellation guards, rejects stale frames via `minValidFrameTimestampMs`, and manages `EngineStateMachine`.
   - Tracks `gesturesSent` and `lastActionTimestampMs` strictly inside the asynchronous `onResult(Boolean)` gesture completion callback (not blindly on dispatch).
5. **Vision (`ChromeDinoVisionDetector`)**
   - Pure-Kotlin computer vision: aspect-ratio guard, light/dark background adaptation, ground-line median stabilization, dino silhouette matching, multi-feature `CACTUS`/`BIRD`/`UNKNOWN_OBSTACLE` classification with confidence scoring, cross-frame horizontal speed estimation, and 3-frame stagnant Game Over + restart button coordinate detection.
6. **Decision Safety (`DecisionPolicy`)**
   - Blocks actions on Emergency Stop, non-RUNNING state (except confirmed Game Over with Auto-Restart ON), Chrome not foreground, stale frames (`>450ms`), sustained low confidence (auto-pauses after 6 frames), `UNKNOWN_OBSTACLE`, cooldown window, duplicate obstacle signature, and rolling 3-actions/sec cap.
7. **Gesture Automation (`DinoAccessibilityService`)**
   - Minimal user-enabled `AccessibilityService` with `canRetrieveWindowContent="false"`.
   - Observes `TYPE_WINDOW_STATE_CHANGED` across apps (ignoring `com.android.systemui` and Gboard) so leaving Chrome reliably clears `isChromeForeground`.
   - Dispatches single jump tap, duck swipe, or restart tap strictly when connected and Chrome is foreground, with `gestureGeneration` invalidation on Pause/Stop/Interrupt.
8. **Feedback (`FeedbackManager`)**
   - Optional haptics + `ToneGenerator` audio cues confined strictly to `Looper.getMainLooper()` to prevent cross-thread races.
9. **Persistence (`Room` + `DataStore`)**
   - `SessionDatabase` (Room v2, non-destructive `MIGRATION_1_2` adding `errorCode TEXT`) stores up to 200 latest session records locally.
   - `DataStoreSettingsRepository` persists validated user settings (`detectionSensitivity`, `autoRestartEnabled`, `forceManualAssist`, `minActionCooldownMs`, `soundEnabled`, `soundVolume`, `hapticsEnabled`, `darkTheme`, `showDiagnostics`, `onboardingCompleted`).

## 4. Threading & Concurrency Model
| Component | Thread / Dispatcher | Synchronization |
| --- | --- | --- |
| Compose UI & `MainViewModel` | Main thread (`viewModelScope`) | `StateFlow` / `collectAsStateWithLifecycle`; `historyJob` cancelled before retry |
| `DinoCaptureService` capture | `DragoCaptureThread` (`HandlerThread`) | `AtomicBoolean` (`startingInProgress`, `isConverting`), `resourceLock` on teardown, `captureHandler.post` on resize |
| `RgbaToGrayscaleConverter` | Called on `DragoCaptureThread` / teardown | `@Synchronized` + 3-slot ring buffer |
| `DinoSessionCoordinator` | `Dispatchers.Default` (`SupervisorJob`) | `Mutex`, `Channel.CONFLATED`, `AtomicBoolean`/`AtomicInteger`/`AtomicLong` |
| `DinoAccessibilityService` | System main/binder thread | `AtomicBoolean` (`gestureInFlight`), `AtomicInteger` (`gestureGeneration`), `WeakReference` |
| `FeedbackManager` | Main looper (`Handler`) | Single-thread confinement for `ToneGenerator` |

## 5. Branding & UI System
- **DEMON CASTLE identity**: `ic_demon_castle_logo.png`, `ic_demon_castle_monochrome.xml` (adaptive themed icon + notification small icon), `img_demon_castle_banner.jpg` (onboarding hero), `#0D1215` adaptive icon background & splash window background, and 5-density `ic_launcher.png` / circular `ic_launcher_round.png`.
- **Material 3 Theme**: Dark charcoal primary theme and matching light theme (including explicit `surfaceContainerLowest..surfaceContainerHighest` tokens), bundled OFL fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`), adaptive `NavigationBar` (`<600dp`) / `NavigationRail` (`>=600dp`), and 3-tab navigation (`Home`, `History`, `Settings`).
