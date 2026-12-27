# Build System Cleanup Report — Stage 9

Every build element is classified strictly after verifying direct and indirect references. Nothing required by the Android toolchain or AI Studio platform is removed.

| Item | Location | Classification | Rationale / Action |
| --- | --- | --- | --- |
| `com.android.application` (`9.1.1`) | `build.gradle.kts`, `app/build.gradle.kts` | **REQUIRED** | Core AGP plugin building `:app`. |
| `org.jetbrains.kotlin.plugin.compose` (`2.4.21`) | `build.gradle.kts`, `app/build.gradle.kts` | **REQUIRED** | Compose compiler plugin. |
| `com.google.devtools.ksp` (`2.3.14`) | `build.gradle.kts`, `app/build.gradle.kts` | **REQUIRED** | Room annotation processor (`ksp(libs.androidx.room.compiler)`). |
| `com.google.gms.google-services` (`4.5.0`) | `build.gradle.kts`, `app/build.gradle.kts`, `gradle.properties` | **OBSOLETE_BUT_REFERENCED** | Unused offline (Firebase disabled), but preserved with `MissingGoogleServicesStrategy.WARN` for AI Studio platform template compatibility. |
| `com.google.android.libraries.mapsplatform.secrets-gradle-plugin` (`2.0.1`) | `build.gradle.kts`, `app/build.gradle.kts` | **REQUIRES_VERIFICATION** | Template-provided `.env` / `.env.example` loader; preserved so platform secret injection continues working if ever needed. |
| `io.coil-kt:coil-compose:2.7.0` | `app/build.gradle.kts` | **REQUIRED** | Actively imported & used in `OnboardingScreen.kt` and `HistoryScreen.kt`. |
| `androidx.compose.material:material-icons-extended` | `app/build.gradle.kts` | **REQUIRED** | Used for outlined Material icons across Home/UiComponents/Settings. |
| Commented-out Firebase/Retrofit/CameraX/Location deps | `app/build.gradle.kts:88–125` | **REQUIRES_VERIFICATION** | Zero runtime/APK impact; retained commented per template convention. |
| Legacy combined `.github/workflows/android-build.yml` | `.github/workflows/` | **SAFE_TO_REMOVE** (replaced) | Replaced cleanly by independent `.github/workflows/android-debug.yml` and `.github/workflows/android-release.yml`. No other workflow references it; docs updated. |
| `tools/project_analyzer.py` | `tools/` | **REQUIRED** | Invoked by both local verification and `android-debug.yml`. |
| `tools/build_and_verify.sh` | `tools/` | **REQUIRED** | Repeatable local CLI mirror of the Debug CI pipeline. |
| `debug.keystore.base64` | Root | **REQUIRED** | Restores `debug.keystore` matching `debugConfig` on clean CI runners. |
| `app/proguard-rules.pro` | `app/` | **REQUIRED** | Referenced by `buildTypes.release.proguardFiles`. |
| `app/src/androidTest/.../ExampleInstrumentedTest.kt` | `app/src/androidTest/` | **REQUIRES_VERIFICATION** | Default template test; harmless, compiles cleanly if emulator is used later. |
| `ScreenFrameSource` interface | `domain/Contracts.kt:7` | **REQUIRES_VERIFICATION** | Unused interface; harmless, kept to avoid unnecessary code churn. |
| `.build-outputs/app-debug.apk` | Root (hidden dir) | **OBSOLETE_BUT_REFERENCED** | Managed by AI Studio streaming preview — **do not delete**, exclude from ZIP/Git. |
| `DRAGO-DINO-AI-PROFESSIONAL-2.0-updated-source.zip` | Root | **SAFE_TO_REMOVE** (before re-zipping) | Replaced on every packaging step; never include inside itself or commit to Git. |
| `RoomSessionRepository.kt:42` unused `Unit` | `data/` | **SAFE_TO_REMOVE** | Harmless compiler warning; deferred to avoid unrelated app-code edits during CI rebuild. |
