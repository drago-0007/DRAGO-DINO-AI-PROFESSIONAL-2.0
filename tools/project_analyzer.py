#!/usr/bin/env python3
"""DRAGO DINO AI PROFESSIONAL 2.0 — Project Analysis & Pre-Build Validator.

Read-only static analyzer using the Python standard library. It inspects actual
project files on disk and never modifies or deletes source code.
"""

from __future__ import annotations

import argparse
import os
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
EXCLUDED_DIRS = {".git", ".gradle", ".kotlin", "build", ".aistudio", ".build-outputs", "__pycache__"}
FORBIDDEN_PERMISSIONS = {
    "android.permission.INTERNET",
    "android.permission.SYSTEM_ALERT_WINDOW",
}
LEGACY_BRANDING_TOKENS = ("ic_dino_ai_logo", "img_lab_banner")
EXPECTED_LAYER_RULES = {
    "core": {"core"},
    "vision": {"core", "vision"},
    "data": {"core", "data"},
    "platform": {"core", "vision", "platform"},
    "presentation": {"core", "presentation", "ui"},
    "ui": {"ui"},
}


def find_cycles(graph: dict[str, set[str]]) -> list[list[str]]:
    cycles: list[list[str]] = []
    visiting: set[str] = set()
    visited: set[str] = set()
    stack: list[str] = []

    def dfs(node: str) -> None:
        visiting.add(node)
        stack.append(node)
        for nxt in sorted(graph.get(node, ())):
            if nxt == node:
                continue
            if nxt in visiting:
                idx = stack.index(nxt)
                cycle = stack[idx:] + [nxt]
                if cycle not in cycles:
                    cycles.append(cycle)
            elif nxt not in visited:
                dfs(nxt)
        stack.pop()
        visiting.remove(node)
        visited.add(node)

    for n in sorted(graph):
        if n not in visited:
            dfs(n)
    return cycles


def iter_project_files(root: Path) -> list[Path]:
    files: list[Path] = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if d not in EXCLUDED_DIRS)
        for name in sorted(filenames):
            if name.endswith(".zip"):
                continue
            files.append(Path(dirpath) / name)
    return files


def extract_gradle_value(text: str, pattern: str) -> str | None:
    match = re.search(pattern, text)
    return match.group(1) if match else None


def analyze_project(root: Path) -> tuple[str, int]:
    files = iter_project_files(root)
    rel_files = [f.relative_to(root).as_posix() for f in files]
    kt_files = [f for f in files if f.suffix == ".kt" and "app/src/" in f.relative_to(root).as_posix()]
    main_kt = [f for f in kt_files if "app/src/main/" in f.relative_to(root).as_posix()]
    test_kt = [f for f in kt_files if "app/src/test/" in f.relative_to(root).as_posix()]
    xml_files = [f for f in files if f.suffix == ".xml" and "app/src/main/" in f.relative_to(root).as_posix()]

    errors: list[str] = []
    warnings: list[str] = []
    lines: list[str] = []

    lines.append("# Project Analyzer Report — DRAGO DINO AI PROFESSIONAL 2.0")
    lines.append("")
    lines.append(f"- **Workspace root**: `{root}`")
    lines.append(f"- **Project files scanned** (excluding build/cache dirs): **{len(files)}**")
    lines.append(f"- **Main Kotlin files**: **{len(main_kt)}** | **Test Kotlin files**: **{len(test_kt)}** | **Main XML files**: **{len(xml_files)}**")
    lines.append("")

    # 1. Gradle configuration inspection
    lines.append("## 1. Gradle & Build Configuration")
    app_gradle = root / "app" / "build.gradle.kts"
    settings_gradle = root / "settings.gradle.kts"
    wrapper_props = root / "gradle" / "wrapper" / "gradle-wrapper.properties"
    libs_toml = root / "gradle" / "libs.versions.toml"

    for required in (app_gradle, settings_gradle, wrapper_props, libs_toml):
        if not required.is_file():
            errors.append(f"Missing required Gradle file: {required.relative_to(root)}")

    app_id = version_name = version_code = min_sdk = target_sdk = namespace = "UNKNOWN"
    debug_store = debug_alias = "UNKNOWN"
    if app_gradle.is_file():
        gtext = app_gradle.read_text(encoding="utf-8")
        namespace = extract_gradle_value(gtext, r'namespace\s*=\s*"([^"]+)"') or "UNKNOWN"
        app_id = extract_gradle_value(gtext, r'applicationId\s*=\s*"([^"]+)"') or "UNKNOWN"
        version_name = extract_gradle_value(gtext, r'versionName\s*=\s*"([^"]+)"') or "UNKNOWN"
        version_code = extract_gradle_value(gtext, r"versionCode\s*=\s*(\d+)") or "UNKNOWN"
        min_sdk = extract_gradle_value(gtext, r"minSdk\s*=\s*(\d+)") or "UNKNOWN"
        target_sdk = extract_gradle_value(gtext, r"targetSdk\s*=\s*(\d+)") or "UNKNOWN"
        dbg_block = re.search(r'create\("debugConfig"\)\s*\{((?:[^{}]|\{[^}]*\})*)\}', gtext, re.DOTALL)
        if dbg_block:
            debug_store = extract_gradle_value(dbg_block.group(1), r'storeFile\s*=\s*file\("([^"]+)"\)') or "UNKNOWN"
            debug_alias = extract_gradle_value(dbg_block.group(1), r'keyAlias\s*=\s*"([^"]+)"') or "UNKNOWN"
        else:
            warnings.append("No explicit debugConfig signing block found in app/build.gradle.kts")

    gradle_ver = "UNKNOWN"
    if wrapper_props.is_file():
        wtext = wrapper_props.read_text(encoding="utf-8")
        gradle_ver = extract_gradle_value(wtext, r"gradle-([\d.]+)-") or "UNKNOWN"

    lines.append(f"- `namespace`: `{namespace}` | `applicationId`: `{app_id}`")
    lines.append(f"- `versionName`: `{version_name}` | `versionCode`: `{version_code}`")
    lines.append(f"- `minSdk`: `{min_sdk}` | `targetSdk`: `{target_sdk}` | Gradle Wrapper: `{gradle_ver}`")
    lines.append(f"- `debugConfig`: `storeFile={debug_store}`, `keyAlias={debug_alias}`")
    lines.append("")

    # 2. Kotlin packages, imports, dependency graph, and duplicate declarations
    lines.append("## 2. Kotlin Package, Dependency & Declaration Checks")
    declarations: dict[str, list[str]] = defaultdict(list)
    layer_edges: dict[str, set[str]] = defaultdict(set)
    layer_violations: list[str] = []
    package_issues: list[str] = []

    for kf in main_kt:
        rel = kf.relative_to(root).as_posix()
        text = kf.read_text(encoding="utf-8")
        pkg_match = re.search(r"^\s*package\s+([\w.]+)", text, re.MULTILINE)
        if not pkg_match:
            package_issues.append(f"{rel}: missing package declaration")
            continue
        pkg = pkg_match.group(1)
        expected_dir = "app/src/main/java/" + pkg.replace(".", "/")
        if not rel.startswith(expected_dir + "/"):
            warnings.append(f"{rel}: package '{pkg}' does not match directory path")

        layer = pkg.split(".")[2] if pkg.startswith("com.example.") and len(pkg.split(".")) >= 3 else "root"
        if len(text.splitlines()) > 500:
            warnings.append(f"{rel}: exceeds 500 lines ({len(text.splitlines())}L)")
        for imp in re.findall(r"^\s*import\s+([\w.]+)", text, re.MULTILINE):
            if layer == "core" and (imp.startswith("android.") or imp.startswith("androidx.")):
                errors.append(f"{rel}: core layer must remain pure Kotlin (forbidden import {imp})")
            if imp.startswith("com.example."):
                if imp == "com.example.R" or imp == "com.example.BuildConfig":
                    continue
                parts = imp.split(".")
                target_layer = parts[2] if len(parts) >= 4 else "root"
                layer_edges[layer].add(target_layer)
                if layer in EXPECTED_LAYER_RULES and target_layer not in EXPECTED_LAYER_RULES[layer]:
                    layer_violations.append(f"{rel}: layer '{layer}' imports '{target_layer}' ({imp})")

        # Top-level declarations (start of line, avoiding nested classes/objects)
        for m in re.finditer(
            r"^(?:(?:data|sealed|abstract|enum|open|internal|private|public)\s+)*(class|interface|object)\s+([A-Za-z_]\w*)",
            text,
            re.MULTILINE,
        ):
            name = f"{pkg}.{m.group(2)}"
            declarations[name].append(rel)

    dup_decls = {k: v for k, v in declarations.items() if len(v) > 1}
    if dup_decls:
        for name, locs in sorted(dup_decls.items()):
            errors.append(f"Duplicate top-level declaration '{name}' in {locs}")
    if package_issues:
        errors.extend(package_issues)
    if layer_violations:
        errors.extend(layer_violations)

    cycles = find_cycles(layer_edges)
    if cycles:
        for c in cycles:
            errors.append(f"Circular layer dependency detected: {' -> '.join(c)}")

    for src_layer in sorted(layer_edges):
        targets = ", ".join(sorted(layer_edges[src_layer]))
        lines.append(f"- `{src_layer}` -> `{targets}`")
    lines.append(f"- Circular layer dependencies: **{len(cycles)}**")
    lines.append(f"- Duplicate top-level declarations: **{len(dup_decls)}**")
    lines.append(f"- Architectural layer violations: **{len(layer_violations)}**")
    lines.append("")

    # 3. Resource validation (strings, drawables, mipmaps, xml)
    lines.append("## 3. Resource Reference Validation")
    res_dir = root / "app" / "src" / "main" / "res"
    defined_strings: set[str] = set()
    defined_colors: set[str] = set()
    defined_styles: set[str] = set()
    defined_drawables: set[str] = set()
    defined_mipmaps: set[str] = set()
    defined_xmls: set[str] = set()

    strings_xml = res_dir / "values" / "strings.xml"
    if strings_xml.is_file():
        sroot = ET.parse(strings_xml).getroot()
        for elem in sroot.findall("string"):
            name = elem.get("name")
            if name:
                defined_strings.add(name)
    colors_xml = res_dir / "values" / "colors.xml"
    if colors_xml.is_file():
        croot = ET.parse(colors_xml).getroot()
        for elem in croot.findall("color"):
            name = elem.get("name")
            if name:
                defined_colors.add(name)
    themes_xml = res_dir / "values" / "themes.xml"
    if themes_xml.is_file():
        troot = ET.parse(themes_xml).getroot()
        for elem in troot.findall("style"):
            name = elem.get("name")
            if name:
                defined_styles.add(name)

    for child in res_dir.iterdir() if res_dir.is_dir() else []:
        if child.is_dir() and child.name.startswith("drawable"):
            for f in child.iterdir():
                if f.is_file():
                    defined_drawables.add(f.stem)
        elif child.is_dir() and child.name.startswith("mipmap"):
            for f in child.iterdir():
                if f.is_file():
                    defined_mipmaps.add(f.stem)
        elif child.is_dir() and child.name == "xml":
            for f in child.iterdir():
                if f.is_file():
                    defined_xmls.add(f.stem)

    missing_refs: list[str] = []
    for kf in main_kt:
        rel = kf.relative_to(root).as_posix()
        text = kf.read_text(encoding="utf-8")
        for kind, name in re.findall(r"\bR\.(string|drawable|mipmap|xml|color)\.(\w+)", text):
            pool = {
                "string": defined_strings,
                "drawable": defined_drawables,
                "mipmap": defined_mipmaps,
                "xml": defined_xmls,
                "color": defined_colors,
            }[kind]
            if name not in pool:
                missing_refs.append(f"{rel}: unresolved R.{kind}.{name}")

    for xf in xml_files:
        rel = xf.relative_to(root).as_posix()
        text = xf.read_text(encoding="utf-8")
        for kind, name in re.findall(r"@(string|drawable|mipmap|xml|color|style)/([\w.]+)", text):
            pool = {
                "string": defined_strings,
                "drawable": defined_drawables,
                "mipmap": defined_mipmaps,
                "xml": defined_xmls,
                "color": defined_colors,
                "style": defined_styles,
            }[kind]
            if name not in pool:
                missing_refs.append(f"{rel}: unresolved @{kind}/{name}")

    if missing_refs:
        errors.extend(missing_refs)

    lines.append(f"- Defined strings: **{len(defined_strings)}** | drawables: **{len(defined_drawables)}** | mipmaps: **{len(defined_mipmaps)}** | xml configs: **{len(defined_xmls)}**")
    lines.append(f"- Unresolved resource references: **{len(missing_refs)}**")
    lines.append("")

    # 4. AndroidManifest.xml validation
    lines.append("## 4. AndroidManifest.xml Audit")
    manifest = root / "app" / "src" / "main" / "AndroidManifest.xml"
    perms: list[str] = []
    services: list[str] = []
    if not manifest.is_file():
        errors.append("Missing app/src/main/AndroidManifest.xml")
    else:
        mroot = ET.parse(manifest).getroot()
        for p in mroot.findall("uses-permission"):
            pname = p.get(f"{ANDROID_NS}name", "")
            perms.append(pname)
            if pname in FORBIDDEN_PERMISSIONS:
                errors.append(f"Offline-first violation: forbidden permission {pname}")
        app_elem = mroot.find("application")
        if app_elem is not None:
            for act in app_elem.findall("activity"):
                aname = act.get(f"{ANDROID_NS}name", "")
                fqcn = (namespace + aname if aname.startswith(".") else aname).replace(".", "/") + ".kt"
                if namespace != "UNKNOWN" and not (root / "app" / "src" / "main" / "java" / fqcn).is_file():
                    errors.append(f"Manifest activity missing source file: {aname}")
            for svc in app_elem.findall("service"):
                sname = svc.get(f"{ANDROID_NS}name", "")
                services.append(sname)
                exported = svc.get(f"{ANDROID_NS}exported", "")
                perm = svc.get(f"{ANDROID_NS}permission", "")
                fgs = svc.get(f"{ANDROID_NS}foregroundServiceType", "")
                fqcn = (namespace + sname if sname.startswith(".") else sname).replace(".", "/") + ".kt"
                if namespace != "UNKNOWN" and not (root / "app" / "src" / "main" / "java" / fqcn).is_file():
                    errors.append(f"Manifest service missing source file: {sname}")
                if "AccessibilityService" in sname:
                    if exported != "true":
                        errors.append(f"{sname} must declare android:exported='true' for Android 12-16 discovery")
                    if perm != "android.permission.BIND_ACCESSIBILITY_SERVICE":
                        errors.append(f"{sname} must declare android:permission='android.permission.BIND_ACCESSIBILITY_SERVICE'")
                elif exported == "true":
                    warnings.append(f"Service {sname} is exported=true")
                if "CaptureService" in sname and fgs != "mediaProjection":
                    errors.append(f"{sname} must declare foregroundServiceType='mediaProjection'")
        lines.append(f"- Permissions ({len(perms)}): {', '.join(f'`{p}`' for p in perms)}")
        lines.append(f"- Services ({len(services)}): {', '.join(f'`{s}`' for s in services)}")
        lines.append(f"- `INTERNET` permission present: **{'YES (ERROR)' if 'android.permission.INTERNET' in perms else 'NO (offline-first preserved)'}**")
    lines.append("")

    # 5. Branding audit
    lines.append("## 5. DEMON CASTLE Branding Audit")
    legacy_hits: list[str] = []
    for f in files:
        rel = f.relative_to(root).as_posix()
        if rel.startswith(("tools/", "docs/archive/", "BUILD_REPORT", "CHANGELOG", "PROJECT_ANALYSIS", "BUG_REPORT", "TEST_REPORT")):
            continue
        if any(tok in rel for tok in LEGACY_BRANDING_TOKENS):
            legacy_hits.append(f"Legacy asset path: {rel}")
        if f.suffix in {".kt", ".xml"}:
            txt = f.read_text(encoding="utf-8", errors="ignore")
            for tok in LEGACY_BRANDING_TOKENS:
                if tok in txt:
                    legacy_hits.append(f"Legacy reference '{tok}' in {rel}")
    if legacy_hits:
        errors.extend(legacy_hits)
    required_brand_assets = [
        "app/src/main/res/drawable/ic_demon_castle_logo.png",
        "app/src/main/res/drawable/ic_demon_castle_monochrome.xml",
        "app/src/main/res/drawable/img_demon_castle_banner.jpg",
        "app/src/main/res/drawable/ic_launcher_background.xml",
        "app/src/main/res/drawable/ic_launcher_foreground.xml",
        "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml",
        "app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml",
    ]
    missing_brand = [a for a in required_brand_assets if not (root / a).is_file()]
    if missing_brand:
        errors.extend(f"Missing branding asset: {a}" for a in missing_brand)
    lines.append(f"- Legacy dinosaur logo references/assets found: **{len(legacy_hits)}**")
    lines.append(f"- Required DEMON CASTLE assets missing: **{len(missing_brand)}**")
    lines.append("")

    # Summary
    lines.append("## Summary")
    lines.append(f"- **Errors**: **{len(errors)}**")
    lines.append(f"- **Warnings**: **{len(warnings)}**")
    if errors:
        lines.append("")
        lines.append("### Errors")
        for e in errors:
            lines.append(f"- {e}")
    if warnings:
        lines.append("")
        lines.append("### Warnings")
        for w in warnings:
            lines.append(f"- {w}")
    lines.append("")
    return "\n".join(lines), (1 if errors else 0)


def main() -> int:
    parser = argparse.ArgumentParser(description="Analyze and validate DRAGO DINO AI project.")
    parser.add_argument("--root", default=".", help="Project root directory")
    parser.add_argument("--output", default=None, help="Optional Markdown report output path")
    args = parser.parse_args()

    root = Path(args.root).resolve()
    report, code = analyze_project(root)
    if args.output:
        out_path = Path(args.output)
        out_path.write_text(report, encoding="utf-8")
    print(report)
    return code


if __name__ == "__main__":
    sys.exit(main())
