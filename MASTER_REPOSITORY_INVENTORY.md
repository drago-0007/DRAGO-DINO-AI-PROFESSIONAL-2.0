# Master Repository Inventory — Stage 1

## 1. Repository Identity
- **Workspace root**: `/app/applet` (**not** a Git repository — `.git/` absent, `gh` CLI absent)
- **Target GitHub Repository**: `drago-0007/DRAGO-DINO-AI-PROFESSIONAL-2.0` (`main`)
- **Project Name**: `DRAGO DINO AI` (`settings.gradle.kts`, `res/values/strings.xml`, `metadata.json`)
- **Namespace**: `com.example` | **Application ID**: `com.drago.dinoai` | **Version**: `1.0` (`versionCode = 1`)

## 2. Recursive Directory & File Inventory
| Category | Path / Count | Notes |
| --- | --- | --- |
| Root Build & Gradle | `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `gradlew` | `gradlew.bat` is **missing** (Windows launcher gap). |
| App Module Config | `app/build.gradle.kts`, `app/.gitignore`, `app/proguard-rules.pro` | Single module `:app`. `isMinifyEnabled = false`. |
| Manifest & XML Config | `app/src/main/AndroidManifest.xml`, `res/xml/accessibility_service_config.xml`, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`, `res/values/{colors,strings,themes}.xml` | 4 permissions (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, `VIBRATE`). No `INTERNET` or `SYSTEM_ALERT_WINDOW`. |
| Main Kotlin (`27` files) | `app/src/main/java/com/example/` (`DragoDinoApplication.kt`, `MainActivity.kt`), `data/` (3), `domain/` (5), `platform/` (6), `presentation/` (6), `ui/theme/` (3), `vision/` (2) | Clean layered packages matching directory paths; 0 duplicate top-level declarations. |
| Resources & Assets | `res/drawable/` (12), `res/font/` (3 OFL `.ttf`: `inter.ttf`, `jetbrains_mono.ttf`, `space_grotesk.ttf`), `res/mipmap-anydpi-v26/` (2 XML), `res/mipmap-{mdpi..xxxhdpi}/` (10 PNG) | DEMON CASTLE branding present; 0 legacy dino logo assets. |
| Test Source Sets | `app/src/test/java/com/example/` (8 `.kt`), `app/src/test/resources/robolectric.properties`, `app/src/androidTest/java/com/example/ExampleInstrumentedTest.kt` | 8 unit/Robolectric suites + 1 template instrumentation test. |
| CI/CD & Scripts | `.github/workflows/android-build.yml`, `tools/project_analyzer.py`, `tools/build_and_verify.sh` | Single combined workflow prior to Stage 12 split. |
| Signing & Config | `debug.keystore` (gitignored, present locally), `debug.keystore.base64` (3,536 bytes), `.env.example`, `.gitignore`, `metadata.json` | No private release keystore (`.jks`) or `.env` committed. |
| Documentation | `README.md`, `ARCHITECTURE.md`, `BUILD_GUIDE.md`, `BUILD_REPORT.md`, `BUG_REPORT.md`, `CHANGELOG.md`, `CI_CD_AUDIT.md`, `PROJECT_ANALYSIS.md`, `REGRESSION_PREVENTION.md`, `TEST_REPORT.md`, `PHASE_17_AUDIT.md`, `SHORTCUT_CONTROL_REPORT.md`, `CHROME_INTEGRATION_REPORT.md` | All earlier reports retained. |
| Generated / Non-Source Artifacts | `.build-outputs/app-debug.apk`, `DRAGO-DINO-AI-PROFESSIONAL-2.0-updated-source.zip`, `app/build/` | Generated/cached outputs — must never be committed to Git. |

## 3. Structural Issues Found
- **Missing**: `gradlew.bat` (Windows users cannot invoke `./gradlew.bat`), `.git/` directory in container.
- **Unexpected in root**: `.build-outputs/app-debug.apk` (AI Studio platform preview artifact) and `DRAGO-DINO-AI-PROFESSIONAL-2.0-updated-source.zip` (packaged deliverable). Both must stay excluded from source archives and Git commits.
- **Conflicting CI structure**: Single `.github/workflows/android-build.yml` combines Debug verification and Release signing instead of independent `android-debug.yml` and `android-release.yml` workflows.
- **Obsolete/legacy references**: `android-build.yml` Stage 1 self-references `.github/workflows/android-build.yml` and Stage 6 looks for `app/build/intermediates/lint_intermediate_text_report/.../lint-results-debug.txt` instead of AGP 9.1.1's `app/build/reports/lint-results-debug.txt`.
- **Duplicate/Broken references**: 0 duplicate top-level Kotlin declarations, 0 unresolved resource references.
