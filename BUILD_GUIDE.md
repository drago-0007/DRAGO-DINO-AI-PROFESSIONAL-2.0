# Build Guide — DRAGO DINO AI PROFESSIONAL 2.0

## 1. Verified Toolchain
- **JDK**: OpenJDK `21` (Temurin LTS)
- **Android SDK Root**: `ANDROID_SDK_ROOT` (container uses `/opt/android/sdk`)
- **Gradle Wrapper**: `9.3.1`
- **Android Gradle Plugin**: `9.1.1`
- **Kotlin / KSP**: `2.4.21` / `2.3.14`
- **SDK Levels**: `compileSdk = 37`, `targetSdk = 37`, `minSdk = 24`
- **Package / App ID**: `namespace = "com.example"`, `applicationId = "com.drago.dinoai"`, `versionName = "1.0"`, `versionCode = 1`

## 2. One-Command Automated Build & Verification
Run the project-specific pipeline script from the repository root:

```bash
bash tools/build_and_verify.sh
```

What it performs in order (failing fast on any real error):
1. Validates required project files and extracts `applicationId`, `versionName`, and `debugConfig` alias dynamically from `app/build.gradle.kts`.
2. Checks JDK and `ANDROID_SDK_ROOT` / `ANDROID_HOME` and selects installed `build-tools`.
3. Checks Gradle Wrapper (`./gradlew --version`).
4. Runs `python3 tools/project_analyzer.py --root .` (packages, layer graph, duplicate declarations, resources, manifest, offline-first permissions, DEMON CASTLE branding).
5. Verifies `debug.keystore` exists and matches `signingConfigs.debugConfig` (`alias=androiddebugkey`).
6. Runs `./gradlew :app:testDebugUnitTest :app:lintDebug --console=plain`.
7. Builds `./gradlew :app:assembleDebug --console=plain`.
8. Verifies APK existence, `unzip -t` integrity, `aapt2 dump badging`, `apksigner verify --verbose`, and prints SHA-256 + file size.

## 3. Standalone Static Analyzer
```bash
python3 tools/project_analyzer.py --root . --output PROJECT_ANALYSIS.md
```

## 4. Manual Gradle Commands
- **Unit & Robolectric tests**: `./gradlew :app:testDebugUnitTest --console=plain`
- **Android Lint**: `./gradlew :app:lintDebug --console=plain`
- **Debug APK**: `./gradlew :app:assembleDebug --console=plain`
  - Output: `app/build/outputs/apk/debug/app-debug.apk`
- **Signed Release APK** (only when owner-supplied keystore and secrets are present):
  ```bash
  KEYSTORE_PATH=/path/to/my-upload-key.jks \
  STORE_PASSWORD=... \
  KEY_PASSWORD=... \
  ./gradlew :app:assembleRelease --console=plain
  ```
  Never commit private release keystores or passwords.

## 5. GitHub Actions CI (`.github/workflows/android-build.yml`)
- Restores `$GITHUB_WORKSPACE/debug.keystore` from `debug.keystore.base64` (never overwriting a valid existing keystore; generates a standard debug keystore only if neither exists).
- Verifies `debug.keystore` matches `debugConfig` (`androiddebugkey`).
- Builds, verifies, and uploads `drago-dino-ai-debug-apk` (with SHA-256 summary).
- Runs unit tests and Lint and uploads `lint-results-debug.html`.
- Conditionally builds a signed release APK only when `RELEASE_KEYSTORE_BASE64`, `STORE_PASSWORD`, and `KEY_PASSWORD` GitHub Secrets are configured and valid; otherwise skips safely without failing the workflow.
- **Note**: Local container has no Git repo or remote access, so push updated files to `drago-0007/DRAGO-DINO-AI-PROFESSIONAL-2.0` (`main`) to execute GitHub Actions.
