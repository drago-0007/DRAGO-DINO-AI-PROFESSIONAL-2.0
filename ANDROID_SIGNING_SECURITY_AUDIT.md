# Android Signing & Security Audit — Stage 7

## 1. Debug Signing (`debugConfig`)
- **Config location**: `app/build.gradle.kts` (`signingConfigs.create("debugConfig")`)
- **Keystore path**: `${rootDir}/debug.keystore` (gitignored via `.gitignore` line 18)
- **Key alias**: `androiddebugkey` (public standard Android debug credentials)
- **Verified certificate fingerprint (SHA-256)**: `16:19:E3:7F:B7:2F:A2:48:E3:38:51:B6:75:BA:7D:36:87:C6:FE:B5:32:11:09:35:80:23:CD:C9:D9:D8:5E:F2`
- **CI Restoration**: `debug.keystore.base64` (`3,536` bytes) allows CI to restore the exact same debug signing certificate so debug APK upgrades preserve existing installs and app data on test devices.
- **No production secrets required** for Debug builds.

## 2. Release Signing (`release`)
- **Config location**: `app/build.gradle.kts` (`signingConfigs.create("release")`)
- **Keystore path**: `System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"`
- **Key alias**: `"upload"`
- **Passwords**: Read exclusively from `System.getenv("STORE_PASSWORD")` and `System.getenv("KEY_PASSWORD")` — **never hardcoded**.
- **Owner keystore status**: `my-upload-key.jks` and signing passwords are **not present** in `/app/applet`. **No fake release credentials were invented.**
- **Required GitHub Secrets** (for `.github/workflows/android-release.yml` only):
  - `RELEASE_KEYSTORE_BASE64`
  - `STORE_PASSWORD`
  - `KEY_PASSWORD`
- **Temporary cleanup**: Release workflow writes decoded keystore exclusively to `$RUNNER_TEMP/my-upload-key.jks` and deletes it unconditionally in an `if: always()` step.

## 3. Secrets, Exposure & Permissions Review
| Check | Result | Evidence |
| --- | --- | --- |
| Private `.jks` / `.p12` / `.env` / `local.properties` committed? | **NO (PASS)** | Repository inventory scan + CI Stage 1 hard-fail check. |
| Hardcoded release passwords or API keys? | **NO (PASS)** | `.env.example` contains commented placeholder only; `release` reads env vars. |
| `INTERNET` permission in Manifest/APK? | **NO (PASS)** | `aapt2 dump badging` & `ExampleRobolectricTest` & `project_analyzer.py`. |
| `SYSTEM_ALERT_WINDOW` permission? | **NO (PASS)** | Floating shortcut bar uses `TYPE_ACCESSIBILITY_OVERLAY`. |
| Least-privilege permissions | **PASS** | Only `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, `VIBRATE`. |
| Package identity | **PASS** | `com.drago.dinoai`, `versionCode=1`, `versionName=1.0`, `namespace=com.example`. |
| Artifact integrity | **PASS** | APK verified via `unzip -t`, `aapt2 dump badging`, `apksigner verify --verbose`, and SHA-256 checksum. |
| `metadata.json` capability preservation | **PASS** | Retains `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API` per platform policy; zero network/Gemini code exists in APK. |
| GitHub Actions `permissions` | **PASS** | Strictly scoped to `contents: read`. |
| Existing signingConfig integrity | **PASS** | `debugConfig` and `release` in `app/build.gradle.kts` left completely unmodified. |
