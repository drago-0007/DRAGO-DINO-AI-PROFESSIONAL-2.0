# New CI/CD Architecture — Stage 10

## 1. Design Principles
- **Two clean, independent workflows** instead of one monolithic file:
  1. **`.github/workflows/android-debug.yml`** — Continuous verification & Debug APK pipeline (`push`/`pull_request` to `main` + `workflow_dispatch`). Requires **zero production secrets**.
  2. **`.github/workflows/android-release.yml`** — Production Signed Release APK pipeline (`workflow_dispatch` with optional approval confirmation + `v*` release tags). Fails safely / skips clearly when secrets are absent; **never** fabricates credentials or weakens Debug CI.
- **No swallowed failures**: Zero `|| true` or `2>/dev/null || true` on required validation steps. Explicit failure diagnostics, artifact retention on failure, and a strict final status gate.
- **Cache safety**: `gradle/actions/setup-gradle@v4` with `cache-read-only: ${{ github.ref != 'refs/heads/main' }}` prevents PR branches from poisoning `main`'s cache.
- **Zero fake success**: Every stage asserts real outputs (`TEST-*.xml`, `lint-results-debug.{html,txt,xml}`, `app-debug.apk`, `unzip -t`, `aapt2 dump badging`, `apksigner verify --verbose`, `sha256sum`, `build-metadata.json`).

## 2. Dependency & Module Architecture Diagram
```mermaid
flowchart TD
    Root[":app (com.drago.dinoai / namespace com.example)"]
    Root --> Presentation["presentation (Compose UI + ViewModel)"]
    Root --> Platform["platform (CaptureService, AccessibilityService, FloatingShortcutController, Coordinator)"]
    Root --> Data["data (Room v2 + DataStore)"]
    Root --> UITheme["ui/theme (M3 Color/Type/Shapes)"]
    Presentation --> Domain["domain (StateMachine, DecisionPolicy, Models, Contracts)"]
    Presentation --> Platform
    Platform --> Domain
    Platform --> Vision["vision (FrameBuffer, ChromeDinoVisionDetector)"]
    Data --> Domain
    Domain --> Vision
```

## 3. Workflow Execution Diagrams

### A. Debug CI Pipeline (`.github/workflows/android-debug.yml`)
```mermaid
flowchart LR
    A["1. Checkout"] --> B["2. Repo Validation"]
    B --> C["3. Wrapper & Toolchain<br/>(JDK 21 + SDK 36/37)"]
    C --> D["4. Dependency Audit<br/>(No +/-/SNAPSHOT + :app:dependencies)"]
    D --> E["5. Static Analysis<br/>(project_analyzer.py)"]
    E --> F["6. Clean + Unit & Robolectric Tests<br/>(:app:clean :app:testDebugUnitTest)"]
    F --> G["7. Android Lint<br/>(:app:lintDebug)"]
    G --> H["8. Restore debug.keystore<br/>+ Assemble Debug APK"]
    H --> I["9. Verify APK<br/>(ZIP, Package, Version, No-INTERNET, Signature, SHA-256)"]
    I --> J["10. Upload APK + Metadata + Reports"]
    J --> K["11. Mandatory Status Gate & Summary"]
```

### B. Release CD Pipeline (`.github/workflows/android-release.yml`)
```mermaid
flowchart LR
    R1["Trigger: workflow_dispatch or tag v*"] --> R2["Checkout & Repo Guard"]
    R2 --> R3{"Signing Secrets Present?"}
    R3 -- "No" --> R4["Controlled Skip + Summary<br/>(No fake signature)"]
    R3 -- "Yes" --> R5["JDK 21 + SDK 36/37 + Gradle Cache (read-only)"]
    R5 --> R6["Decode & keytool-Validate<br/>$RUNNER_TEMP/my-upload-key.jks"]
    R6 --> R7["Clean + :app:assembleRelease"]
    R7 --> R8["Verify APK (ZIP, Package, No-INTERNET, Signature, SHA-256)"]
    R8 --> R9["Upload Release APK + SHA-256 + Metadata"]
    R9 --> R10["Always Clean Temp Keystore"]
```

## 4. Artifact Naming & Retention
| Workflow | Artifact Name | Contents | Retention |
| --- | --- | --- | --- |
| `android-debug.yml` | `drago-dino-ai-debug-apk-<short_sha>-<run_id>` | `app-debug.apk`, `app-debug.apk.sha256`, `build-metadata.json` | 30 days |
| `android-debug.yml` | `drago-dino-ai-debug-reports-<short_sha>-<run_id>` | `PROJECT_ANALYSIS.md`, `dependencies-debug.txt`, `test-results/`, `test-report/`, `lint/`, `apksigner-debug.txt`, `build-metadata.json` | 14 days |
| `android-release.yml` | `drago-dino-ai-release-apk-<short_sha>-<run_id>` | `app-release.apk`, `app-release.apk.sha256`, `release-metadata.json` | 90 days |
