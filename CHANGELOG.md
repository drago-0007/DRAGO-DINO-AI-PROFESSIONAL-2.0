# Changelog

## 1.0 (Initial Build)
- Configured application ID `com.drago.dinoai`, project name `DRAGO DINO AI`, custom adaptive launcher icon, and bundled OFL fonts (`Space Grotesk`, `Inter`, `JetBrains Mono`).
- Disabled unused cloud/network/Firebase/Retrofit dependencies and omitted `INTERNET` permission for strict offline-first operation.
- Added pure-Kotlin domain layer: `AppError` (15 stable codes + sanitized diagnostics), `EngineStateMachine`, `DecisionPolicy`, `SessionSettings` validation, and clean layer interfaces.
- Added pure-Kotlin computer-vision pipeline (`GrayscaleFrame`, `RgbaToGrayscaleConverter`, `ChromeDinoVisionDetector`) supporting flat-canvas screen rejection, light/dark Chrome theme adaptation, dynamic horizon detection, obstacle extraction, and temporal hysteresis.
- Added local Room session history (`SessionDatabase`, `RoomSessionRepository`) with corrupt-enum recovery and Preferences DataStore settings (`DataStoreSettingsRepository`).
- Added Android 14–16 compliant `DinoCaptureService` (`foregroundServiceType="mediaProjection"`) and minimal Chrome-scoped `DinoAccessibilityService` (`canRetrieveWindowContent="false"`).
- Added 5-step onboarding and adaptive 5-tab Jetpack Compose UI (`Home`, `Control`, `History`, `Settings`, `About`).
- Added unit tests and Robolectric API 36 tests covering state machine, decision safety gates, CV detector, settings validation, manifest privacy, and Room recovery.
