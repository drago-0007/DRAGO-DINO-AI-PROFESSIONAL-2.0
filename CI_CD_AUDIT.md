# CI/CD Audit — DRAGO DINO AI PROFESSIONAL 2.0

## 1. Existing Workflow Structure (Pre-Phase 16)
Only one workflow file existed in `.github/workflows/`:
- `.github/workflows/android-build.yml` — single `build` job running on `ubuntu-latest` (`timeout-minutes: 30`), triggered on `push` / `pull_request` to `main` and `workflow_dispatch`.
- Companion local tooling: `tools/project_analyzer.py`, `tools/build_and_verify.sh`, Gradle Wrapper `9.3.1`, AGP `9.1.1`, Kotlin `2.4.21` (bundled wrapper Kotlin `2.2.21`), KSP `2.3.14`, Compose BOM `2026.06.01`, `compileSdk`/`targetSdk = 37`, `minSdk = 24`.

## 2. Existing Workflow Problems
1. **Unverified APK uploaded before tests & Lint**: `assembleDebug` ran and uploaded `drago-dino-ai-debug-apk` *before* `:app:testDebugUnitTest` and `:app:lintDebug`, allowing failing commits to publish APKs.
2. **Static analyzer never ran in CI**: `tools/project_analyzer.py` was absent from GitHub Actions.
3. **No repository, environment, or dependency validation stages**: Missing checks for required files, XML well-formedness, accidental private keystores/secrets, dynamic versions, or `:app:dependencies` resolution.
4. **Silent SDK install fallbacks**: `sdkmanager ... || true` hid SDK installation failures.
5. **Incomplete APK verification**: `apksigner` missing only printed `::warning::`; `aapt2 dump badging` package/version/targetSdk/`INTERNET`-absence checks were missing.
6. **Unversioned artifact names**: Static names (`drago-dino-ai-debug-apk`, `lint-results-debug`, `drago-dino-ai-release-apk`) did not include commit SHA or run ID, risking confusion across reruns.
7. **Mixed Debug & Release responsibilities**: Optional release signing lived inside the same job as Debug verification with `continue-on-error: true`.
8. **Missing diagnostics on failure**: Unit test XML/HTML, analyzer report, dependency graph, SHA-256 checksum file, and build metadata JSON were not uploaded.
9. **No explicit clean-build guard or 10-stage status summary**: Reruns didn't clear old `app/build/outputs/apk/debug` or fail clearly on skipped mandatory stages.

## 3. Previous Recurring Errors
- **Confirmed CI failure**: `:app:validateSigningDebug` failed with `Keystore file not found for signing config 'debugConfig'` (`${rootDir}/debug.keystore`).
- **Confirmed Lint failure (resolved earlier)**: 5 `LocalContextGetResourceValueCall` errors in `MainActivity.kt`.
- **Confirmed unit test failures (resolved earlier)**: 3 test expectation/timing bugs (`ChromeDinoVisionDetectorTest`, `DecisionPolicyTest`, `DinoSessionCoordinatorTest`).

## 4. Root Causes
- `.gitignore` excludes `debug.keystore` (line 18), while `app/build.gradle.kts` `signingConfigs.debugConfig` requires `${rootDir}/debug.keystore`. Because `/app/applet` has no Git remote, updated workflows restoring `debug.keystore` from `debug.keystore.base64` had not yet been pushed to `main`.
- Lack of ordered quality gates allowed builds/uploads to proceed without passing analysis, tests, or manifest/APK verification.

## 5. Incorrect or Outdated Actions Review
- Actions pinned in workflow: `actions/checkout@v4`, `actions/setup-java@v4`, `android-actions/setup-android@v3`, `gradle/actions/setup-gradle@v4`, `actions/upload-artifact@v4`. No deprecated `v1`/`v2` actions remain.
- Permissions scoped strictly to `contents: read`; concurrency groups scoped per workflow & ref.

## 6. Environment Configuration Findings
- **JDK**: Temurin `21` (compatible with AGP `9.1.1` & Gradle `9.3.1`).
- **Gradle Wrapper**: `9.3.1` (`validateDistributionUrl=true`).
- **SDK**: `platform-tools`, `build-tools;36.0.0`, `platforms;android-37.0`, `build-tools;37.0.0`.
- **Project identity**: `namespace = "com.example"`, `applicationId = "com.drago.dinoai"`, `versionName = "1.0"`, `versionCode = 1`.
- **Note**: `google-services` plugin uses `MissingGoogleServicesStrategy.WARN` and `googleServices.missing.passthrough=true` so offline builds succeed without Firebase config.

## 7. Dependency & Version Conflicts
- Audited `gradle/libs.versions.toml` and ran `./gradlew :app:dependencies --configuration debugRuntimeClasspath --console=plain` (exit `0`, 1000 lines, **0 unresolved / 0 `FAILED`**).
- **0 dynamic (`+`, `latest.*`, `SNAPSHOT`) versions**.
- Transitive alignment handled by Gradle (e.g., `kotlin-stdlib -> 2.4.21`, `compose.foundation -> 1.11.4`, `okio -> 3.9.0`).

## 8. Cache-Related Problems
- `gradle.properties` enables `org.gradle.caching=true` and `org.gradle.configuration-cache=true`.
- Previous CI allowed cache writes from every ref (`gradle/actions/setup-gradle@v4` defaults).
- **Correction**: Added `cache-read-only: ${{ github.ref != 'refs/heads/main' }}` so PRs/branches cannot poison `main`'s Gradle cache, kept `gradle-home-cache-cleanup: true`, and deleted stale `app/build/outputs/apk/debug` before Stage 7 clean build.

## 9. Build & Test Ordering Problems
- Old order: `assembleDebug -> verify -> upload APK -> test -> lint -> release`.
- New order: `Repo validation -> Environment validation -> Dependency validation -> Static analysis -> Unit tests -> Android Lint -> Clean Debug build -> APK verification (package/ZIP/signature/no-INTERNET/SHA-256) -> Artifact upload -> Final 10-stage status gate -> Separate release-pipeline job`.

## 10. Required Corrections Implemented
- Rebuilt `.github/workflows/android-build.yml` with separate `debug-pipeline` (10 explicit stages + status summary gate) and `release-pipeline` (`needs: debug-pipeline`, never breaks Debug when secrets are absent, never hides release failure when secrets are provided, always deletes temp keystore).
- Added commit- and run-stamped artifact names (`drago-dino-ai-debug-apk-<short_sha>-<run_id>`, `drago-dino-ai-reports-<short_sha>-<run_id>`, `drago-dino-ai-release-apk-<sha>-<run_id>`).
- Verified workflow syntax (`0` tabs, all step IDs valid), Stage 3 dynamic-version check, Gradle dependency resolution, and controlled `/tmp` failure-path analyzer tests.
- **Limitation**: No Git repository / GitHub remote exists in this container, so remote workflow runs and branch-protection configuration must be completed on GitHub after pushing these files.
