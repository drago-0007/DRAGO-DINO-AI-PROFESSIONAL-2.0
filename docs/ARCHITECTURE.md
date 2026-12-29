# Architecture — DRAGO DINO AI PROFESSIONAL 2.0

## Overview
- **Application Name**: `DRAGO DINO AI`
- **Brand**: `DEMON CASTLE`
- **Application ID**: `com.drago.dinoai` | **Namespace**: `com.example`
- **Target Device**: Infinix X6857B — Android 16 / API 36 (`minSdk = 24`, `compileSdk = 37`, `targetSdk = 37`)
- **Offline-First Posture**: Zero `INTERNET` permission, zero `SYSTEM_ALERT_WINDOW` permission, zero Firebase/cloud/analytics SDKs.

## Layer Responsibilities
1. **`com.example.domain`** — Pure Kotlin models, state machine, safety-gated decision policy, typed errors (`AppError` / `ErrorCode`), and repository contracts. Zero Android UI dependencies.
2. **`com.example.vision`** — Transient RAM-only computer vision:
   - `GrayscaleFrame : AutoCloseable` and `RgbaToGrayscaleConverter` backed by a `@Synchronized` **leased buffer pool** (`PoolSlot`, `poolGeneration` retired safely on `reset()`). Slow consumers trigger standalone overflow snapshots instead of corrupting live frame memory.
   - `ChromeDinoVisionDetector` — adaptive light/dark theme detection, landscape/portrait viewport clamping (ignores Chrome toolbar & system nav bar), ground horizon stabilization, multi-feature Cactus vs. Bird classification, horizontal obstacle velocity estimation, and multi-frame stagnant Game Over confirmation.
3. **`com.example.platform`** — Android runtime boundaries:
   - `DinoCaptureService` — `mediaProjection` foreground service with `resourceLock`, startup re-entrancy guard (`startingInProgress`), safe `startCapture(): Boolean`, `isCriticalMemoryPressure()`, and clean release semantics (`ACTION_RELEASE_ONLY`, `ACTION_STOP_NORMAL`, `ACTION_EMERGENCY_STOP`, legacy `ACTION_STOP`).
   - `DinoAccessibilityService` — minimal `TYPE_WINDOW_STATE_CHANGED` package detector + gesture dispatcher with `canRetrieveWindowContent = false`, `_isInterrupted` gating, and active/OEM IME filtering (including Infinix/Transsion keyboards).
   - `FloatingShortcutController` — 4-control `TYPE_ACCESSIBILITY_OVERLAY` bar (Play/Pause, Stop, Open Chrome, Open App) with 48dp minimum touch targets, drag clamping, 350ms debounce, and live status dot.
   - `DinoSessionCoordinator` — single source of truth linking the state machine, explicit single-slot `AtomicReference` conflated frame mailbox (accurate dropped-frame counting + immediate buffer release), calibration gate, single-fire `GAME_OVER` feedback, and single-owner stop/release (`onReleaseCaptureRequested`).
   - `ChromePermissionProvider` — real `PackageManager` service declaration check, `minSdk = 24` API compatibility flag, separated `accessibilityEnabled` (setting) vs `accessibilityConnected` (live binding), honest `ChromeLaunchResult`, and clipboard `copyChromeDinoUrl()` fallback.
   - `FeedbackManager` — main-looper confined `ToneGenerator` and haptic cues.
4. **`com.example.data`** — Strictly local persistence:
   - `DataStoreSettingsRepository` — atomic read-modify-write inside a single `dataStore.edit { ... }` transaction with `CancellationException` rethrow.
   - `SessionDatabase` (Room v2 with non-destructive `MIGRATION_1_2`) and `RoomSessionRepository` (defensive clamping on corrupt enum/NaN/inverted fields, `CancellationException` rethrow).
5. **`com.example.presentation` & `com.example.ui.theme`** — Material 3 Jetpack Compose UI (`HomeScreen`, `HistoryScreen`, `SettingsScreen`, `OnboardingScreen`), `MainViewModel` emitting verified `UiMessage` snackbars only after repository completion, and adaptive `NavigationBar` / `NavigationRail` layout.
