#!/usr/bin/env bash
# DRAGO DINO AI PROFESSIONAL 2.0 — Repeatable Local Verification Pipeline
# Mirrors .github/workflows/android-debug.yml with strict failure handling.
# Usage: bash tools/build_and_verify.sh [--clean]

set -euo pipefail

RUN_CLEAN=0
if [ "${1:-}" = "--clean" ]; then
  RUN_CLEAN=1
fi

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

echo "=== [1/9] Validate Project Structure & XML ==="
REQUIRED_FILES=(
  "settings.gradle.kts"
  "build.gradle.kts"
  "app/build.gradle.kts"
  "gradle.properties"
  "gradle/libs.versions.toml"
  "gradle/wrapper/gradle-wrapper.properties"
  "gradle/wrapper/gradle-wrapper.jar"
  "gradlew"
  "gradlew.bat"
  "app/src/main/AndroidManifest.xml"
  "tools/project_analyzer.py"
  "tools/build_and_verify.sh"
  ".github/workflows/android-debug.yml"
  ".github/workflows/android-release.yml"
)
for required in "${REQUIRED_FILES[@]}"; do
  if [ ! -s "$required" ]; then
    echo "ERROR: Required file missing or empty: $required" >&2
    exit 1
  fi
done
python3 - <<'PY'
import xml.etree.ElementTree as ET
from pathlib import Path
xml_files = sorted(Path("app/src/main").rglob("*.xml"))
if not xml_files:
    raise SystemExit("ERROR: No XML files found under app/src/main")
for f in xml_files:
    ET.parse(f)
print(f"XML validation passed ({len(xml_files)} files).")
PY

APP_ID="$(grep -oE 'applicationId\s*=\s*"[^"]+"' app/build.gradle.kts | head -n1 | cut -d'"' -f2)"
VERSION_NAME="$(grep -oE 'versionName\s*=\s*"[^"]+"' app/build.gradle.kts | head -n1 | cut -d'"' -f2)"
DEBUG_ALIAS="$(awk '/create\("debugConfig"\)/{flag=1} flag && /keyAlias/{print; exit}' app/build.gradle.kts | cut -d'"' -f2)"
echo "Detected: applicationId=${APP_ID}, versionName=${VERSION_NAME}, debugAlias=${DEBUG_ALIAS}"

echo "=== [2/9] Validate JDK & Android SDK ==="
java -version 2>&1 | head -n 1
if [ -z "${ANDROID_SDK_ROOT:-}" ] && [ -z "${ANDROID_HOME:-}" ]; then
  echo "ERROR: Neither ANDROID_SDK_ROOT nor ANDROID_HOME is set." >&2
  exit 1
fi
SDK_DIR="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
BUILD_TOOLS_DIR="$(find "$SDK_DIR/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n1)"
echo "Using SDK: $SDK_DIR | Build Tools: $BUILD_TOOLS_DIR"

echo "=== [3/9] Validate Gradle Wrapper ==="
chmod +x ./gradlew
./gradlew --version | grep -E "Gradle|JVM"

echo "=== [4/9] Audit Dependency Version Pinning ==="
python3 - <<'PY'
import re
from pathlib import Path

violations = []
targets = [Path("gradle/libs.versions.toml")] + sorted(Path(".").rglob("*.gradle.kts"))
toml_pat = re.compile(r'=\s*"([^"]*)"')
gradle_dep_pat = re.compile(r'["\'][^"\'\s:]+:[^"\'\s:]+:([^"\'\s:]+)["\']')

for path in targets:
    p = path.as_posix()
    if "build/" in p or ".gradle/" in p:
        continue
    text = path.read_text(encoding="utf-8")
    for lineno, line in enumerate(text.splitlines(), 1):
        stripped = line.strip()
        if stripped.startswith("//") or stripped.startswith("#"):
            continue
        if path.name == "libs.versions.toml":
            for m in toml_pat.finditer(line):
                val = m.group(1)
                if val == "+" or val.endswith(".+") or "latest." in val.lower() or "SNAPSHOT" in val.upper():
                    violations.append(f"{path}:{lineno}: dynamic version '{val}'")
        else:
            for m in gradle_dep_pat.finditer(line):
                ver = m.group(1)
                if ver == "+" or ver.endswith(".+") or "latest." in ver.lower() or "SNAPSHOT" in ver.upper():
                    violations.append(f"{path}:{lineno}: dynamic dependency '{m.group(0)}'")

if violations:
    raise SystemExit("ERROR: Dynamic/SNAPSHOT versions detected:\n" + "\n".join(violations))
print(f"Dependency version pinning clean ({len(targets)} files checked).")
PY

echo "=== [5/9] Run Static Project Analyzer ==="
python3 tools/project_analyzer.py --root "$ROOT_DIR"

echo "=== [6/9] Verify Debug Keystore Matches debugConfig ==="
if [ ! -s "$ROOT_DIR/debug.keystore" ]; then
  echo "ERROR: Missing debug.keystore at $ROOT_DIR/debug.keystore" >&2
  exit 1
fi
keytool -list -keystore "$ROOT_DIR/debug.keystore" -storepass android -alias "$DEBUG_ALIAS" > /dev/null
echo "Verified debug.keystore alias=$DEBUG_ALIAS"

echo "=== [7/9] Run Unit & Robolectric Tests (clean=$RUN_CLEAN) ==="
if [ "$RUN_CLEAN" -eq 1 ]; then
  ./gradlew :app:clean :app:testDebugUnitTest --console=plain
else
  ./gradlew :app:testDebugUnitTest --console=plain
fi
python3 - <<'PY'
import xml.etree.ElementTree as ET
from pathlib import Path
xml_files = sorted(Path("app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"))
if not xml_files:
    raise SystemExit("ERROR: No TEST-*.xml reports found.")
tests = failures = errors = skipped = 0
for f in xml_files:
    r = ET.parse(f).getroot()
    tests += int(r.attrib.get("tests", 0))
    failures += int(r.attrib.get("failures", 0))
    errors += int(r.attrib.get("errors", 0))
    skipped += int(r.attrib.get("skipped", 0))
print(f"Test Summary: {tests} total, {failures} failures, {errors} errors, {skipped} skipped ({len(xml_files)} suites)")
if tests == 0 or failures > 0 or errors > 0 or skipped > 0:
    raise SystemExit("ERROR: Test verification failed (zero tests, failures, errors, or skipped tests).")
PY

echo "=== [8/9] Run Android Lint & Assemble Debug APK ==="
./gradlew :app:lintDebug :app:assembleDebug --console=plain
for report in app/build/reports/lint-results-debug.html app/build/reports/lint-results-debug.txt app/build/reports/lint-results-debug.xml; do
  if [ ! -s "$report" ]; then
    echo "ERROR: Missing Lint report: $report" >&2
    exit 1
  fi
done
python3 - <<'PY'
import xml.etree.ElementTree as ET
root = ET.parse("app/build/reports/lint-results-debug.xml").getroot()
issues = root.findall("issue")
errors = sum(1 for i in issues if i.attrib.get("severity") in ("Error", "Fatal"))
warnings = sum(1 for i in issues if i.attrib.get("severity") == "Warning")
print(f"Lint Summary: {errors} errors, {warnings} warnings")
if errors > 0:
    raise SystemExit("ERROR: Android Lint reported errors.")
PY

echo "=== [9/9] Verify APK Integrity, Manifest, Permissions & Signature ==="
APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
if [ ! -s "$APK_PATH" ]; then
  echo "ERROR: Debug APK not produced at $APK_PATH" >&2
  exit 1
fi
unzip -t "$APK_PATH" > /dev/null
echo "ZIP Integrity: OK"
BADGING="$("$BUILD_TOOLS_DIR/aapt2" dump badging "$APK_PATH")"
printf '%s\n' "$BADGING" | grep -E "^package:|sdkVersion:|targetSdkVersion:|uses-permission:|application-label:"
ACTUAL_PKG="$(printf '%s\n' "$BADGING" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")"
if [ "$ACTUAL_PKG" != "$APP_ID" ]; then
  echo "ERROR: Package mismatch! Expected=$APP_ID, Actual=$ACTUAL_PKG" >&2
  exit 1
fi
if printf '%s\n' "$BADGING" | grep -q "android.permission.INTERNET"; then
  echo "ERROR: Offline-first violation: android.permission.INTERNET present!" >&2
  exit 1
fi
if printf '%s\n' "$BADGING" | grep -q "android.permission.SYSTEM_ALERT_WINDOW"; then
  echo "ERROR: Policy violation: android.permission.SYSTEM_ALERT_WINDOW present!" >&2
  exit 1
fi
"$BUILD_TOOLS_DIR/apksigner" verify --verbose "$APK_PATH" | head -n 12
sha256sum "$APK_PATH"
ls -lh "$APK_PATH"
echo "BUILD AND VERIFICATION COMPLETE: $APP_ID ($VERSION_NAME)"
