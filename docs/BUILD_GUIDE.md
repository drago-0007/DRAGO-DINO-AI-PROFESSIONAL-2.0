# Build & Install Guide — DRAGO DINO AI PROFESSIONAL 2.0

## Prerequisites
- **JDK**: 17 locally / 21 in GitHub Actions (compatible with AGP 9.1.1 / Gradle 9.3.1)
- **Android SDK**: `platforms;android-37.0`, `build-tools;37.0.0`, `platform-tools`
- **Python**: 3.x (used by `tools/project_analyzer.py` and XML/report verification)
- **Debug Keystore**: `${rootDir}/debug.keystore` matching `debugConfig` (`alias=androiddebugkey`, `storepass=android`). Never commit private release keystores or passwords.

## Local Build & Verification

### Linux / macOS
```bash
# Static analyzer (zero errors/warnings expected)
python3 tools/project_analyzer.py

# Unit + Robolectric tests, Lint, Debug APK, and AndroidTest APK
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
```

### Windows (PowerShell / cmd)
```bat
gradlew.bat :app:testDebugUnitTest --console=plain
gradlew.bat :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
```

## Outputs
- **Debug APK**: `app/build/outputs/apk/debug/app-debug.apk`
- **AndroidTest APK**: `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`
- **Unit/Robolectric XML Reports**: `app/build/test-results/testDebugUnitTest/`
- **Android Lint Reports**: `app/build/reports/lint-results-debug.{html,txt,xml}`

## Installing & Verifying the APK (Infinix X6857B — Android 16 / API 36)
1. **If downloaded from GitHub Actions:** GitHub wraps every uploaded artifact in a **`.zip`** file. **Extract the `.zip` first** and locate `app-debug.apk` inside — do not tap the `.zip` expecting Android to install it.
2. **Optional SHA-256 verification** (compare against the build summary / release notes):
   - Linux/macOS: `sha256sum app-debug.apk`
   - Windows PowerShell: `Get-FileHash app-debug.apk -Algorithm SHA256`
3. **Install from a trusted local connection (developer recommended):**
   ```bash
   adb install -r app-debug.apk
   ```
   Direct sideloading via browser/file manager on Android 16 can trigger Google Play Protect Enhanced Fraud Protection because the app declares `BIND_ACCESSIBILITY_SERVICE`. Do **not** disable Play Protect for unknown sources.
4. **Required runtime setup inside the app:**
   - **Google Chrome** installed separately (open `chrome://dino`, or use the in-app **Copy Dino URL** button).
   - **Screen Capture (`MediaProjection`)** consent requested per session on Android 14–16 (cannot be silently reused).
   - **Accessibility Service (`DRAGO DINO AI Control`)** — optional; enables gesture dispatch and the floating 4-button shortcut bar. Without it, the app safely falls back to **Manual-Assist (Observe Only)**.
   - **Notifications (`POST_NOTIFICATIONS`)** — optional; shows the persistent Emergency Stop notification.

## Install & Download Troubleshooting Table (A–E)
| Category | Symptom | Likely Cause | Safe Resolution |
| --- | --- | --- | --- |
| **A. Download failure** | File won't open, tiny file size, or ends in `.zip` | Interrupted download, HTML login page saved instead of binary, or GitHub Actions artifact `.zip` not extracted | Re-download while signed into GitHub, extract the `.zip`, and verify `app-debug.apk` SHA-256 |
| **B. APK parsing failure** | *"There was a problem parsing the package"* | Corrupted/truncated APK, incomplete zip extraction, or device below `minSdk 24` | Verify SHA-256, re-extract APK cleanly, confirm Android 7.0+ (API 24+) |
| **C. Signature mismatch** | *"App not installed as package conflicts with an existing package"* | Existing install signed with a different key (e.g., CI ran `ephemeral_new_install_only` without `DEBUG_KEYSTORE_BASE64`, or switching between debug and release builds) | Configure persistent `DEBUG_KEYSTORE_BASE64` in GitHub Secrets for upgrades; otherwise back up notes and uninstall the old build before installing |
| **D. Play Protect blocking** | *"App blocked to protect your device. This app can request access to sensitive data…"* | Android 16 Play Protect Enhanced Fraud Protection triggered by internet-sideloaded APK declaring `BIND_ACCESSIBILITY_SERVICE` | Do **not** disable Play Protect globally; use `adb install` for local testing or follow official Play Protect review guidance in `docs/SECURITY_AND_PRIVACY.md` |
| **E. Post-install runtime crash** | App closes immediately after launch or during capture | OEM battery-kill (Infinix XOS), revoked MediaProjection token, or Accessibility disconnect | Check **Settings → Diagnostics** / **Copy diagnostics** code (`DD-E001`–`DD-E015`), exempt from aggressive battery kill only if needed, and re-run capture consent |

## GitHub Actions Workflows & APK Download Path
- **Why Actions artifacts fail direct download:** Although this repository is public, GitHub Actions artifact URLs (`archive_download_url`) return **HTTP 401 Unauthorized** for unauthenticated users and wrap `app-debug.apk` inside a `.zip` archive with temporary retention (30 days for debug APKs). Public permanent direct `.apk` downloads require a **GitHub Release** asset.
- `.github/workflows/android-debug.yml`: Uses `actions/checkout@v7`, `actions/setup-java@v6`, `android-actions/setup-android@v4`, `gradle/actions/setup-gradle@v6`, `actions/upload-artifact@v7`, and `reactivecircus/android-emulator-runner@v2`; validates SDK 37 directly, enforces zero skipped tests, runs Lint + APK integrity/`aapt2 dump permissions`/`accessibility_service_config.xml`/signature checks, builds `:app:assembleDebugAndroidTest`, and runs `emulator-instrumented-tests` on API 36.
- `.github/workflows/android-release.yml`: Manual `workflow_dispatch` (guarded by `confirm_release`) or `v*` tag push; safely skips signing when release secrets are absent, validates merged APK permissions and accessibility XML, uses `storepass:env`, and cleans up decoded keystores unconditionally. An opt-in downstream job (`create-draft-release`, gated by `create_draft_release=true` on manual runs or `v*` tags) re-verifies SHA-256 and creates a **DRAFT** GitHub Release with direct `app-release.apk` and `.sha256` assets — never auto-publishing publicly without owner approval.
