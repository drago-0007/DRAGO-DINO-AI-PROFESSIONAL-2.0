#!/usr/bin/env bash
# DRAGO DINO AI PROFESSIONAL 2.0 — Repeatable Build & Verification Pipeline
# Reads package, version, SDK, and debugConfig dynamically from app/build.gradle.kts.
# Never hides errors, skips tests, or fabricates release signing credentials.

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

echo "=== [1/8] Validate Project Structure ==="
for required in settings.gradle.kts build.gradle.kts app/build.gradle.kts gradle/libs.versions.toml gradle/wrapper/gradle-wrapper.properties gradlew app/src/main/AndroidManifest.xml; do
  if [ ! -f "$required" ]; then
    echo "ERROR: Required file missing: $required" >&2
    exit 1
  fi
done
APP_ID="$(grep -oE 'applicationId\s*=\s*"[^"]+"' app/build.gradle.kts | head -n1 | cut -d'"' -f2)"
VERSION_NAME="$(grep -oE 'versionName\s*=\s*"[^"]+"' app/build.gradle.kts | head -n1 | cut -d'"' -f2)"
DEBUG_ALIAS="$(awk '/create\("debugConfig"\)/{flag=1} flag && /keyAlias/{print; exit}' app/build.gradle.kts | cut -d'"' -f2)"
echo "Detected: applicationId=${APP_ID:-UNKNOWN}, versionName=${VERSION_NAME:-UNKNOWN}, debugAlias=${DEBUG_ALIAS:-UNKNOWN}"

echo "=== [2/8] Validate JDK & Android SDK ==="
java -version 2>&1 | head -n 1
if [ -z "${ANDROID_SDK_ROOT:-}" ] && [ -z "${ANDROID_HOME:-}" ]; then
  echo "ERROR: Neither ANDROID_SDK_ROOT nor ANDROID_HOME is set." >&2
  exit 1
fi
SDK_DIR="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
BUILD_TOOLS_DIR="$(find "$SDK_DIR/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n1)"
echo "Using SDK: $SDK_DIR | Build Tools: $BUILD_TOOLS_DIR"

echo "=== [3/8] Validate Gradle Wrapper ==="
chmod +x ./gradlew
./gradlew --version | grep -E "Gradle|JVM"

echo "=== [4/8] Run Static Project Analyzer ==="
python3 tools/project_analyzer.py --root "$ROOT_DIR"

echo "=== [5/8] Verify Debug Keystore Matches debugConfig ==="
if [ ! -s "$ROOT_DIR/debug.keystore" ]; then
  echo "ERROR: Missing debug.keystore at $ROOT_DIR/debug.keystore (restore from debug.keystore.base64 or generate standard debug keystore)." >&2
  exit 1
fi
keytool -list -keystore "$ROOT_DIR/debug.keystore" -storepass android -alias "${DEBUG_ALIAS:-androiddebugkey}" > /dev/null
echo "Verified debug.keystore alias=${DEBUG_ALIAS:-androiddebugkey}"

echo "=== [6/8] Run Unit Tests & Android Lint ==="
./gradlew :app:testDebugUnitTest :app:lintDebug --console=plain

echo "=== [7/8] Build Debug APK ==="
./gradlew :app:assembleDebug --console=plain

echo "=== [8/8] Verify APK Integrity, Manifest & Signature ==="
APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
if [ ! -s "$APK_PATH" ]; then
  echo "ERROR: Debug APK not produced at $APK_PATH" >&2
  exit 1
fi
unzip -t "$APK_PATH" > /dev/null
echo "ZIP Integrity: OK"
"$BUILD_TOOLS_DIR/aapt2" dump badging "$APK_PATH" | grep -E "^package:|sdkVersion:|targetSdkVersion:|uses-permission:|application-label:"
"$BUILD_TOOLS_DIR/apksigner" verify --verbose "$APK_PATH" | head -n 10
sha256sum "$APK_PATH"
ls -lh "$APK_PATH"
echo "BUILD AND VERIFICATION COMPLETE: $APP_ID ($VERSION_NAME)"
