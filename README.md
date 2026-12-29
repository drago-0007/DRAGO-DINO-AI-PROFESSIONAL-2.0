# DRAGO DINO AI PROFESSIONAL 2.0

**Brand:** DEMON CASTLE · **Package:** `com.drago.dinoai` · **Offline-First Android Assistant**

An offline-first Kotlin / Jetpack Compose Android assistant for the **original Google Chrome Dinosaur game (`chrome://dino`)** using MediaProjection capture, pure-Kotlin computer vision, and a user-enabled AccessibilityService (`canRetrieveWindowContent="false"`).

- **No game clone** — controls only the real Chrome Dino game.
- **No `INTERNET` permission** — zero network, Firebase, analytics, or ads.
- **No `SYSTEM_ALERT_WINDOW` permission** — uses `TYPE_ACCESSIBILITY_OVERLAY` for the optional 4-control floating bar.
- **Target Device:** Infinix X6857B — Android 16 / API 36 (`minSdk = 24`, `compileSdk = 37`, `targetSdk = 37`).

## Quick Start

### Linux / macOS
```bash
bash tools/build_and_verify.sh --clean
./gradlew :app:assembleDebugAndroidTest --console=plain
```

### Windows
```bat
gradlew.bat :app:testDebugUnitTest --console=plain
gradlew.bat :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
```

## Documentation
- [Project Status](docs/PROJECT_STATUS.md) — Current verified build, test, Lint, APK, and honest CI status.
- [Architecture](docs/ARCHITECTURE.md) — Layer layout, leased buffer pool, coordinator, and persistence.
- [Build Guide](docs/BUILD_GUIDE.md) — Linux, Windows, and GitHub Actions workflow usage.
- [Testing & Device Checklist](docs/TESTING.md) — Automated suites and Infinix X6857B manual checklist.
- [Security & Privacy](docs/SECURITY_AND_PRIVACY.md) — Offline posture, signing hygiene, Play Protect root cause, and `metadata.json` note.
- [Historical Archive Index](docs/archive/README.md) — 17 preserved phase/stage audit records (not current status).
