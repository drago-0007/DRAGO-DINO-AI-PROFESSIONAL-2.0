# Security & Privacy — DRAGO DINO AI PROFESSIONAL 2.0

## Strict Offline-First Architecture
- **No `android.permission.INTERNET`** in `AndroidManifest.xml` or the merged APK (verified via `tools/project_analyzer.py`, `aapt2 dump permissions`, and `AppLaunchAndNavigationTest`).
- **No `android.permission.SYSTEM_ALERT_WINDOW`** — the floating shortcut bar uses `TYPE_ACCESSIBILITY_OVERLAY`, automatically torn down whenever Accessibility disconnects.
- **Zero network/tracking/ad libraries** — `coil-compose` was replaced with native Compose `Image(painterResource(...))`, removing transitive `com.squareup.okhttp3:okhttp:4.12.0` from `debugRuntimeClasspath`. Verified zero runtime matches for `okhttp`, `retrofit`, `firebase`, `gms`, `play-services`, `ads`, `analytics`, `crashlytics`, or `coil`.
- **No window content reading** — `accessibility_service_config.xml` inside the compiled APK sets `canRetrieveWindowContent=false`, `accessibilityEventTypes=0x20` (`TYPE_WINDOW_STATE_CHANGED` only), and `canPerformGestures=true`.
- **Transient RAM-only frames** — MediaProjection RGBA frames are downsampled to grayscale in a leased in-memory buffer pool (`RgbaToGrayscaleConverter`), processed in RAM, and immediately released. Zero images are saved to disk or transmitted.
- **Local-only storage & backups disabled** — Preferences (`DataStore`) and session summaries (`Room`) remain strictly in app-private storage; `android:allowBackup="false"`, and both `backup_rules.xml` and `data_extraction_rules.xml` exclude databases, shared preferences, and `file/datastore/`.
- **Safe diagnostics** — `AppError.toSafeDiagnosticReport(...)` sanitizes file paths (`[path]`) and emits only error codes, version, API level, state/mode, counters, latency, and recent error codes.

## Google Play Protect Warning — Root Cause & Policy Verdict
**Reported Warning:**
> *"App blocked to protect your device. This app can request access to sensitive data. This can increase the risk of identity theft or financial fraud."*

- **Confirmed Root Cause:** Google Play Protect **Enhanced Fraud Protection** automatically blocks APKs installed from **internet-sideloading sources** (browsers, messaging apps, file managers — including GitHub Actions artifacts downloaded in a browser) when the APK declares a high-risk sensitive permission/API. Here, the verified trigger is **`android.permission.BIND_ACCESSIBILITY_SERVICE`** on `.platform.DinoAccessibilityService` (`canPerformGestures="true"`).
- **Absent High-Risk Triggers:** The merged APK does **NOT** declare `RECEIVE_SMS`, `READ_SMS`, `NOTIFICATION_LISTENER`, `INTERNET`, `SYSTEM_ALERT_WINDOW`, contacts, storage, location, camera, or microphone permissions.
- **Additional Sideloading / Reputation Factors:** Debug-signed APKs (`CN=Android Debug`, APK Signature Scheme v2 only, no v3 rotation key, no Play Store provenance) receive additional unknown-app scrutiny.
- **Why `android:isAccessibilityTool="true"` Is NOT Set:** Per Google Play policy, `isAccessibilityTool=true` is strictly reserved for services designed specifically to assist users with disabilities. Setting it on a game-control assistant would violate policy and risk rejection or account action.
- **Never Disable Play Protect:** This project does not hide Accessibility, disguise permissions, bypass Android security, or advise disabling Play Protect as standard practice.
- **Official Developer Appeal & Verification Path:**
  - Review Google Play Protect App Verification guidance: <https://support.google.com/googleplay/android-developer/answer/2992053>
  - Before submitting an appeal for a final **release-signed** APK (not an ephemeral debug build), host a direct download link to the exact signed APK, document the package name (`com.drago.dinoai`), explain clearly why Accessibility gesture dispatch is used strictly during user-started Chrome Dino sessions with `canRetrieveWindowContent="false"` and zero network access, and ensure compliance with Google's Unwanted Software Policy.
  - For public distribution without Enhanced Fraud Protection sideload blocks, distributing via **Google Play Store** (with full Accessibility policy declaration) avoids internet-sideloading triggers, though Play policy approval for game automation apps is not guaranteed.

## Signing & Secrets Hygiene
- Debug builds use `debugConfig` pointing to `${rootDir}/debug.keystore` (`androiddebugkey` / `android` — standard non-secret debug credentials):
  - **DN:** `CN=Android Debug, O=Android, C=US`
  - **Algorithm:** RSA 2048 (`SHA256withRSA`), **APK Signature Scheme v2** (`v1=false, v3=false, v4=false`)
  - **Cert SHA-256:** `16:19:E3:7F:B7:2F:A2:48:E3:38:51:B6:75:BA:7D:36:87:C6:FE:B5:32:11:09:35:80:23:CD:C9:D9:D8:5E:F2`
- Release signing requires CI/environment secrets (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) and skips safely if absent.
- No private keystores, API keys, or release passwords are committed.

## Honest Platform Metadata Disclosure (`metadata.json`)
- Root `metadata.json` is an **AI Studio platform configuration file** (ignored by Android OS & Gradle). It retains `"MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API"` solely because AI Studio's platform rule prohibits removing that entry.
- The actual Android application (`com.drago.dinoai`) contains **zero** Gemini/Firebase/cloud/network SDK dependencies in `app/build.gradle.kts`, **zero** `INTERNET` permission, and performs **100% on-device** processing.
