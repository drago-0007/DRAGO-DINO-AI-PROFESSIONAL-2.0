# Build Guide — DRAGO DINO AI PROFESSIONAL 2.0

## Prerequisites
- **JDK**: 17 (required by AGP 9.1.1 / Gradle 9.3.1)
- **Android SDK**: `platforms;android-37.0`, `build-tools;37.0.0`, `platform-tools`
- **Python**: 3.x (used by `tools/project_analyzer.py` and XML/report verification)
- **Debug Keystore**: `${rootDir}/debug.keystore` matching `debugConfig` (`alias=androiddebugkey`, `storepass=android`). Never commit private release keystores or passwords.

## Local Build & Verification

### Linux / macOS
```bash
# Full repeatable 9-stage verification pipeline (clean build + tests + lint + APK checks)
bash tools/build_and_verify.sh --clean

# Compile emulator/device instrumented test APK as well
./gradlew :app:assembleDebugAndroidTest --console=plain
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

## GitHub Actions Workflows
- `.github/workflows/android-debug.yml`: Upgrades to `android-actions/setup-android@v4` (avoiding the prior `yes | sdkmanager --licenses` Broken pipe failure), validates SDK 37 directly, enforces zero skipped tests, runs Lint + APK integrity/permission/signature checks, builds `:app:assembleDebugAndroidTest`, and runs `emulator-instrumented-tests` on API 36.
- `.github/workflows/android-release.yml`: Manual `workflow_dispatch` guarded by `confirm_release`, safely skips signing when release secrets are absent, uses `storepass:env`, and cleans up decoded keystores unconditionally.
