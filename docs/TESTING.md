# Testing & Physical Device Checklist — DRAGO DINO AI

## Automated Test Suites
- **Unit Tests (JVM)**:
  - `ChromeDinoVisionDetectorTest`: layout/aspect/stale rejection, cluttered screen rejection, Cactus vs. Bird classification (light & dark themes), stagnant Game Over confirmation, orientation switch reset, Chrome toolbar/nav bar noise tolerance, low-confidence no-dino guard, leased buffer pool isolation/reuse/reset, latency budget (< 25 ms/frame on JVM).
  - `FrameBufferConcurrencyTest`: 60-frame slow-consumer multithreaded isolation (zero corrupted bytes, monotonic sequence/timestamp, overflow snapshots, zero leaks after release), thread-safe `reset()` during active lease.
- **Robolectric Tests (`@Config(sdk = [36])`)**:
  - `DinoSessionCoordinatorTest` (13 tests): pause rejection, projection denial/dismiss, gesture callback accounting, `MANUAL_ASSIST` fallback when unbound, `WAITING_FOR_CHROME` -> `RUNNING`, idempotent emergency stop, strict calibration gate (`GAME_ACTIVE` without dino stays `CALIBRATING`), detector exception resilience (pauses safely after 3 consecutive errors, consumer survives), conflated mailbox dropped-frame counting & buffer release, Normal Stop vs Emergency Stop distinct semantics & single `onReleaseCaptureRequested`, `recordSession` failure surfaced via `DD-E011`, rejected `onProjectionStarted()` from `ERROR` requesting capture release, and pending gesture cancellation when Chrome loses foreground.
  - `FloatingShortcutControllerTest`: portrait/landscape clamping, 350ms debounce, state-to-action mapping, disconnected service guard, real `attach()`, verified 48dp minimum touch targets on all 4 buttons, real `performClick()` & drag handle `MotionEvent` dispatch, `detach()`.
  - `DataStoreSettingsAndRoomMigrationTest`: 10 concurrent `updateSettings()` calls with zero lost updates, real SQLite v1 fixture migrated via `SessionDatabase.MIGRATION_1_2` preserving rows with `errorCode = null`, corrupted enum/NaN/inverted timestamp safety.
  - `SessionSettingsAndErrorTest`: settings clamping, safe diagnostic path sanitization, and `PermissionSnapshot.canRunAssistedGestures` requiring both `accessibilityEnabled` and live `accessibilityConnected`.
  - `CleanArchitectureRegressionTest` (4 tests): `AppHost` / `AppContainer` DI wiring, rejected `onProjectionStarted()` from `ERROR` preserving state & stale-frame timestamp guard, conflated mailbox releasing all displaced frame leases, and Room v2 exported schema JSON verification under `app/schemas/`.
- **Instrumented Tests (`app/src/androidTest/`)**:
  - `ExampleInstrumentedTest`: package identity (`BuildConfig.APPLICATION_ID`).
  - `AppLaunchAndNavigationTest`: package ID `com.drago.dinoai`, verifies `INTERNET` and `SYSTEM_ALERT_WINDOW` are absent, verifies `ACTION_MAIN` launcher resolves.

## Physical Device Checklist (Infinix X6857B — Android 16 / API 36)
*Not executed in this cloud environment (no ADB / physical device attached).*
1. Extract `app-debug.apk` (if downloaded as a GitHub Actions `.zip`), verify SHA-256, and install via `adb install -r app-debug.apk` (or record exact Play Protect / Package Installer message if sideloaded). Confirm launcher icon (`DEMON CASTLE`) and app name (`DRAGO DINO AI`).
2. Complete onboarding; verify offline operation with Airplane Mode ON and inspect **Settings → Privacy** Play Protect notice.
3. Verify Google Chrome launch button opens Chrome; test **Copy Dino URL** fallback and paste `chrome://dino` into Chrome's address bar.
4. Enable DRAGO DINO AI in Android Accessibility Settings; verify Home Setup Checker distinguishes "Enabled in Settings" vs "Connected" and floating 4-button bar appears over Chrome.
5. Test Infinix XOS keyboard opening in Chrome — verify typing `chrome://dino` does NOT falsely drop Chrome foreground state.
6. Test Start -> MediaProjection consent -> Calibration -> Live play (light & dark Chrome themes, portrait & landscape rotation).
7. Test Pause, Resume, Normal Stop, and Emergency Stop (from Home, Notification, and Floating Bar) — confirm Emergency Stop notice shows on Home and MediaProjection notification clears immediately.
8. Verify dragging floating shortcut bar stays within screen edges across rotation.
9. Test Accessibility revoke/interrupt recovery (toggle off in Settings during session -> safe pause + `DD-E009` banner).
10. Verify XOS battery optimization / background restriction behavior over a 10+ minute session.
11. Verify History persists across app force-stop & reinstall-update (same signing key), and Clear History / Reset Settings snackbars match real state.
12. Verify Copy Diagnostics output contains live metrics (frames, dropped frames, latency, gestures, recent error codes) with zero screenshots, file paths, or personal data.
