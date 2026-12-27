# Global Floating Shortcut & Control Report — Phase 17

## 1. Architecture & Permission Strategy
- **Mechanism**: `WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY` hosted directly inside `DinoAccessibilityService`.
- **Zero Extra Manifest Permissions**: Does **not** request `SYSTEM_ALERT_WINDOW` (`Display over other apps`). Works over Chrome and other apps automatically once the user enables DRAGO DINO AI in Android Accessibility Settings.
- **User Toggle**: Persisted via DataStore (`floating_shortcuts_enabled`, default `true`) in **Settings → Automation & Safety → Global floating shortcuts**. Turning the toggle off detaches the overlay immediately.
- **Lifecycle Safety**: Automatically attached when `onServiceConnected()` fires (if toggle is enabled) and idempotently detached (`removeViewImmediate`) on toggle off, `onUnbind()`, or `onDestroy()`. Coroutine scope (`overlayObserverJob`) is cancelled in `clearState()`.

## 2. The 4 Global Shortcut Controls
Every control reserves a **48dp × 48dp minimum touch target**, exposes a descriptive `contentDescription` (`strings.xml`), enforces a **350ms tap debounce**, checks real `isServiceBound()` before acting, and displays immediate visible `Toast` feedback:

| # | Control | Icon | Behavior | Visible Feedback |
| --- | --- | --- | --- | --- |
| 1 | **Play / Pause / Resume** | `ic_shortcut_play` / `ic_shortcut_pause` | If `PAUSED` -> `coordinator.resumeSession()`. If active -> `coordinator.pauseSession()` (no duplicate service intent overwriting status). If idle/stopped/error -> opens `MainActivity` so user can authorize MediaProjection capture. | `"Assistant resumed"`, `"Assistant paused"`, `"Tap Start in app to authorize screen capture"`, or `"Could not open DRAGO DINO AI"`. |
| 2 | **Emergency Stop** | `ic_shortcut_stop` | If active or paused -> sends `ACTION_STOP` (only if `DinoCaptureService.isRunning`) + `coordinator.emergencyStop()`. If already idle -> safe no-op. | `"Emergency Stop triggered"` or `"Session is already stopped"`. |
| 3 | **Open Chrome (`chrome://dino`)** | `ic_shortcut_chrome` | Calls `permissionProvider.openChromeDino()` trying `chrome://dino` with safe fallback to Chrome launcher home. | Truthful toast matching `ChromeLaunchResult`. |
| 4 | **Open DRAGO App** | `ic_shortcut_app` | Launches `MainActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_SINGLE_TOP | FLAG_ACTIVITY_CLEAR_TOP`; returns `Boolean`. | `"Opening DRAGO DINO AI"` or `"Could not open DRAGO DINO AI"`. |

## 3. Touch, Drag, Rotation & Foreground Awareness
- **Drag Handle (`ic_shortcut_drag`)**: Uses `ViewConfiguration.scaledTouchSlop` to distinguish intentional drags from taps. Updates `WindowManager.LayoutParams` clamped to screen bounds via pure `FloatingShortcutController.clampPosition(...)`.
- **Rotation Safety**: `DinoAccessibilityService.onConfigurationChanged()` forwards rotation/resize events to `FloatingShortcutController.onConfigurationChanged()`, clamping coordinates back on-screen between portrait and landscape.
- **Live Status Dot**: Emerald (`RUNNING` / `READY`), Amber (`PAUSED` / `WAITING_FOR_CHROME` / `GAME_OVER`), Cyan (`CALIBRATING` / `CHECKING_PERMISSIONS`), Crimson (`ERROR`), Slate (`IDLE` / `STOPPING`).
- **Chrome vs Non-Chrome Foreground**: Bar border highlights emerald when Chrome is detected in foreground and subtle charcoal when another app is active.

## 4. Disconnected Service & Overlay Attach Failure Handling
- When `DinoAccessibilityService` is not bound, `attach()` reports `(false, "Accessibility service not bound")` and `handleControlClick()` displays `"Accessibility service disconnected — re-enable in Settings"` without faking success.
- If `WindowManager.addView()` throws or is blocked by OEM ROM policy, `onAttachStateChanged(false, reason)` populates `DinoAccessibilityService.overlayError` so **Home → Smart Setup Checker** shows `"Overlay blocked: <reason>"` instead of falsely showing green active status.
- `DinoAccessibilityService.lastDisconnectReason` records the actual disconnect trigger (`"System interrupted AccessibilityService"`, `"Service unbound by Android"`, or `"Service destroyed"`), displayed on **Home** with an **Enable** recovery button opening Android Accessibility Settings.
- `MainActivity` collects `DinoAccessibilityService.isConnected`, `overlayAttached`, and `overlayError` live via `collectAsStateWithLifecycle()`.

## 5. Verification Status
- **Automated Unit/Robolectric Tests (`FloatingShortcutControllerTest`)**: **5/5 PASS** (position clamping, portrait/landscape rotation, debounce suppression, state-to-action routing, disconnected service guard, honest `onAttachStateChanged` callback, toast/color mappings).
- **Physical Device Verification (Infinix X6857B, Android 16 / XOS)**: **NOT TESTED** (overlay rendering, drag responsiveness, Chrome foreground border highlight, and toast display require physical hardware).
