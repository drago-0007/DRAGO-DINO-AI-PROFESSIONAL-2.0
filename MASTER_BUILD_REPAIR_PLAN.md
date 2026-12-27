# Master Build Repair Plan (Review Gate) — Stage 11

## 1. Confirmed Root Causes Addressed
- **BLD-001 (P1)**: `debug.keystore` gitignored while `debugConfig` requires `${rootDir}/debug.keystore` → restore & verify from `debug.keystore.base64`.
- **BLD-002 (P2)**: Monolithic `android-build.yml` mixed Debug & Release and triggered Release on every push → split into `android-debug.yml` and `android-release.yml`.
- **BLD-003 (P2)**: `|| true` / `2>/dev/null || true` masked failures → replace with strict existence checks & fail-fast steps.
- **BLD-004 (P2)**: Wrong Lint text report path → read directly from `app/build/reports/lint-results-debug.{html,txt,xml}`.
- **BLD-005 (P3)**: Stale intermediates kept before Debug build → run `:app:clean` once before test/lint/build for genuine clean reproducibility.
- **BLD-006 (P3)**: Fragile dynamic-version regex → Python validator checking `gradle/libs.versions.toml` and `*.gradle.kts`.
- **BLD-009 (P3)**: Obsolete self-check for `android-build.yml` → delete `android-build.yml` and validate both new workflows.

## 2. Files to Create / Modify / Remove
- **Create**: `.github/workflows/android-debug.yml`, `.github/workflows/android-release.yml`
- **Remove**: `.github/workflows/android-build.yml` (superseded cleanly by the two independent workflows)
- **Update**: `tools/build_and_verify.sh` (align strict checks with `android-debug.yml`, zero `|| true`, parse test XML counts, emit SHA-256), `BUILD_REPORT.md`, `TEST_REPORT.md`, `BUG_REPORT.md`, `CHANGELOG.md`, `REGRESSION_PREVENTION.md`

## 3. Files That MUST Remain Unchanged
- `app/build.gradle.kts` (`signingConfigs`, `buildTypes.*.signingConfig`, `compileSdk`/`targetSdk`/`minSdk`, `namespace`, `applicationId`, `versionCode`/`versionName`)
- `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradle/wrapper/*`
- `debug.keystore`, `debug.keystore.base64`, `metadata.json`
- All working application Kotlin/Compose/XML source code & DEMON CASTLE branding assets (`app/src/main/...`)

## 4. Required Toolchain & Secrets
- **Toolchain**: Temurin JDK `21`, Gradle Wrapper `9.3.1`, AGP `9.1.1`, Kotlin `2.4.21`, KSP `2.3.14`, Android SDK `platform-tools`, `build-tools;36.0.0`, `platforms;android-37.0`, `build-tools;37.0.0`.
- **Debug Secrets**: **None required.**
- **Release Secrets**: `RELEASE_KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD` (alias `upload`).

## 5. Build & Test Commands
- `./gradlew --version`
- `./gradlew :app:dependencies --configuration debugRuntimeClasspath --console=plain`
- `python3 tools/project_analyzer.py --root .`
- `./gradlew :app:clean :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain --stacktrace`
- `unzip -t`, `aapt2 dump badging`, `apksigner verify --verbose`, `sha256sum`
- Release (when secrets present): `./gradlew :app:clean :app:assembleRelease --console=plain --stacktrace`

## 6. Expected Deliverables & Artifacts
- `app/build/outputs/apk/debug/app-debug.apk` + SHA-256
- `app-release.apk` (only when legitimate owner secrets are supplied; currently **BLOCKED**)
- `DRAGO-DINO-AI-PROFESSIONAL-2.0-updated-source.zip` + SHA-256
- Full Stages 1–11 audit & architecture docs + `.github/workflows/android-debug.yml` & `.github/workflows/android-release.yml`

## 7. Rollback Plan & Regression Prevention
- Every change is confined to `.github/workflows/` and documentation/verification scripts — zero app runtime code risk.
- Re-running `bash tools/build_and_verify.sh` locally or `android-debug.yml` on GitHub immediately catches regressions via static analyzer, 36 unit/Robolectric tests, Lint, clean build, and APK signature/permission audits.
