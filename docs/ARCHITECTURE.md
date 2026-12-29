# Architecture — DRAGO DINO AI PROFESSIONAL 2.0

## Overview
- **Application Name**: `DRAGO DINO AI`
- **Brand**: `DEMON CASTLE`
- **Application ID**: `com.drago.dinoai` | **Namespace**: `com.example`
- **Target Device**: Infinix X6857B — Android 16 / API 36 (`minSdk = 24`, `compileSdk = 37`, `targetSdk = 37`)
- **Offline-First Posture**: Zero `INTERNET` permission, zero `SYSTEM_ALERT_WINDOW` permission, zero Firebase/cloud/analytics SDKs.

## Layer Responsibilities (Zero Circular Dependencies)
Dependency direction:
- `core` → *(none — pure Kotlin, zero Android imports)*
- `vision` → `core`
- `data` → `core`
- `platform` → `core`, `vision`
- `presentation` → `core`, `ui`
- `root` (`AppContainer`, `DragoDinoApplication`, `MainActivity`) → `core`, `data`, `platform`, `presentation`, `ui`

1. **`com.example.core`** — Pure Kotlin models (`GrayscaleFrame`, `SessionModels`), `EngineStateMachine`, safety-gated `DecisionPolicy`, typed errors (`AppError` / `ErrorCode`), and boundary contracts (`SessionController`, `AppHost`, `ChromeLauncher`, `CaptureFeedback`, `PermissionStatusProvider`, repositories). Zero `android.*` / `androidx.*` imports.
2. **`com.example.vision`** — Transient RAM-only computer vision:
   - `FrameBuffer` (`RgbaToGrayscaleConverter`) backed by a `@Synchronized` **leased buffer pool** (`PoolSlot`, `poolGeneration` retired safely on `reset()`). Slow consumers trigger standalone overflow snapshots instead of corrupting live frame memory.
   - `DinoSceneAnalyzer` — background stats, adaptive light/dark theme detection, viewport clamping, ground horizon stabilization, dino silhouette, and Game Over structure analysis.
   - `ObstacleClassifier` — obstacle clustering, multi-feature Cactus vs. Bird classification, and horizontal obstacle velocity estimation.
   - `ChromeDinoVisionDetector` — slim facade delegating to `DinoSceneAnalyzer` and `ObstacleClassifier`.
3. **`com.example.data`** — Strictly local persistence:
   - `DataStoreSettingsRepository` — atomic read-modify-write inside a single `dataStore.edit { ... }` transaction with `CancellationException` rethrow.
   - `SessionDatabase` (Room v2 with `exportSchema = true`, schema exported to `app/schemas/`, and non-destructive `MIGRATION_1_2`) and `RoomSessionRepository` (defensive clamping on corrupt enum/NaN/inverted fields, `CancellationException` rethrow).
4. **`com.example.platform`** — Android runtime boundaries (zero imports from `MainActivity` or `DragoDinoApplication`):
   - `DinoCaptureService` — `mediaProjection` foreground service with `resourceLock`, startup re-entrancy guard (`startingInProgress`), safe `startCapture(): Boolean`, `isCriticalMemoryPressure()`, and clean release semantics (`ACTION_RELEASE_ONLY`, `ACTION_STOP_NORMAL`, `ACTION_EMERGENCY_STOP`, legacy `ACTION_STOP`).
   - `CaptureNotificationFactory` — foreground notification channel and `FLAG_IMMUTABLE` `PendingIntent` builders.
   - `DinoAccessibilityService` — minimal `TYPE_WINDOW_STATE_CHANGED` package detector + gesture dispatcher with `canRetrieveWindowContent = false`, `_isInterrupted` gating, and active/OEM IME filtering (including Infinix/Transsion keyboards).
   - `FloatingShortcutController` & `FloatingShortcutBarView` — 4-control `TYPE_ACCESSIBILITY_OVERLAY` bar (Play/Pause, Stop, Open Chrome, Open App) with 48dp minimum touch targets, drag clamping, 350ms debounce, and live status dot.
   - `DinoSessionCoordinator`, `FrameMailboxProcessor` & `FrameEvaluationPipeline` — single source of truth linking the state machine, explicit single-slot `AtomicReference` conflated frame mailbox (accurate dropped-frame counting + immediate buffer release), calibration gate, lock-safe `onProjectionStarted` resets, single-fire `GAME_OVER` feedback, and single-owner stop/release (`onReleaseCaptureRequested`).
   - `ChromePermissionProvider` — real `PackageManager` service declaration check, `minSdk = 24` API compatibility flag, separated `accessibilityEnabled` (setting) vs `accessibilityConnected` (live binding), honest `ChromeLaunchResult`, and clipboard `copyChromeDinoUrl()` fallback.
   - `FeedbackManager` — main-looper confined `ToneGenerator` and haptic cues (`CaptureFeedback`).
5. **`com.example.presentation` & `com.example.ui.theme`** — Material 3 Jetpack Compose UI (`HomeScreen`, `HomeStatusCards`, `HistoryScreen`, `SettingsScreen`, `OnboardingScreen`, `UiComponents`), `MainViewModel` (depends strictly on `core` interfaces) emitting verified `UiMessage` snackbars only after repository completion, and adaptive `NavigationBar` / `NavigationRail` layout.
6. **`com.example` (App Root)** — Manual DI via `AppContainer` (implements `AppHost`), `DragoDinoApplication`, and `MainActivity`. Manifest FQCNs remain unchanged for seamless upgrade compatibility.
