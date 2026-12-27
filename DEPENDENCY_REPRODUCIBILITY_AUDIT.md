# Dependency & Reproducibility Audit — Stage 6

## 1. Repository & Resolution Configuration
- **Centralized Mode**: `RepositoriesMode.FAIL_ON_PROJECT_REPOS` in `settings.gradle.kts` (prevents hidden per-module repositories).
- **Plugin Repositories**: `google()` (filtered to `com.android.*`, `com.google.*`, `androidx.*`), `mavenCentral()`, `gradlePluginPortal()`.
- **Dependency Repositories**: `google()`, `mavenCentral()`.
- **Plugin Resolution**: All plugins pinned in `gradle/libs.versions.toml` + `foojay-resolver-convention` `1.0.0`.

## 2. Version Pinning & Conflict Check
- **Version Catalog**: `gradle/libs.versions.toml` pins exact versions for every active dependency and plugin.
- **Dynamic Versions (`+`, `latest.*`)**: **0**
- **SNAPSHOT Versions**: **0**
- **Unresolved Dependencies (`debugRuntimeClasspath`)**: **0** (verified via `./gradlew :app:dependencies --configuration debugRuntimeClasspath`).
- **BOM Alignment**: Compose artifacts aligned via `platform(libs.androidx.compose.bom)` (`2026.06.01`).

## 3. Active vs Commented-Out Dependencies (`app/build.gradle.kts`)
- **Active & Verified Used**: `compose-bom`, `activity-compose`, `material-icons-core`, `material-icons-extended`, `material3`, `compose-ui`, `ui-graphics`, `ui-tooling-preview`, `core-ktx`, `datastore-preferences`, `lifecycle-runtime-compose`, `lifecycle-runtime-ktx`, `lifecycle-viewmodel-compose`, `navigation-compose`, `room-ktx`, `room-runtime`, `ksp(room-compiler)`, `coil-compose` (used in `OnboardingScreen.kt`, `HistoryScreen.kt`), `kotlinx-coroutines-android`, `kotlinx-coroutines-core`.
- **Commented Out (Offline-First Preservation)**: Firebase BOM/AI/Firestore/Auth/AppCheck, Retrofit/OkHttp/Moshi, CameraX, Play Services Location, Accompanist Permissions, Credentials/GoogleID. **None are packaged in the APK.**

## 4. Reproducibility & Cache Safety
- **Gradle Wrapper**: `gradle-9.3.1-bin.zip` with `validateDistributionUrl=true`.
- **Cache Poisoning Prevention**: New CI workflows set `cache-read-only: ${{ github.ref != 'refs/heads/main' }}` and `gradle-home-cache-cleanup: true` on `gradle/actions/setup-gradle@v4`.
- **Deterministic Build Flags**: `org.gradle.configuration-cache=true`, `kotlin.compiler.execution.strategy=in-process`, `nonTransitiveRClass=true`.
- **Offline Build Limitation**: First build in a fresh runner requires network access to Maven Central / Google Maven and Gradle distribution server. Subsequent builds use cached artifacts.
- **Locking Strategy**: Gradle dependency locking (`gradle.lockfile`) is not currently enabled; deferred because AGP/Compose BOM + strict version catalog already pin versions cleanly without breaking AI Studio container sync.
