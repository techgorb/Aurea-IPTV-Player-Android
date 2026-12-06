#!/usr/bin/env python3
"""Static guard for Gradle/Kotlin/JDK/Media3 configuration alignment."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
root_build = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")
app_build = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
wrapper = (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text(encoding="utf-8")
builder = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="utf-8")
offline_gate = (ROOT / "scripts/check-offline-media-downloads.ps1").read_text(encoding="utf-8")
config_gate = (ROOT / "scripts/check-gradle-build-config.ps1").read_text(encoding="utf-8")

errors: list[str] = []

def require(condition: bool, message: str) -> None:
    if not condition:
        errors.append(message)

agp = re.search(r'id\("com\.android\.application"\)\s+version\s+"([^"]+)"', root_build)
kotlin = re.search(r'id\("org\.jetbrains\.kotlin\.android"\)\s+version\s+"([^"]+)"', root_build)
gradle = re.search(r'distributionUrl=.*gradle-([0-9]+(?:\.[0-9]+){1,2})-bin\.zip', wrapper)
require(bool(agp) and agp.group(1) == "8.10.1", "AGP must be pinned to 8.10.1 for Android API 36.")
require(bool(kotlin) and kotlin.group(1) == "2.2.21", "Kotlin Gradle Plugin must be 2.2.21 (compatible with the selected AGP/Gradle range).")
require(bool(gradle) and gradle.group(1) == "8.11.1", "Gradle wrapper must be 8.11.1 for AGP 8.10.x.")
require("compileSdk = 36" in app_build, "compileSdk 36 declaration missing for LibVLC 3.7.7.")
require("minSdk = 29" in app_build, "minSdk 29 declaration missing.")
require("targetSdk = 34" in app_build, "targetSdk must stay 34; compileSdk upgrade must not opt into new runtime behaviour.")
require("JavaVersion.VERSION_17" in app_build and 'jvmTarget.set(JvmTarget.JVM_17)' in app_build and 'kotlinOptions' not in app_build, "Java and typed Kotlin compiler bytecode targets must both be 17 using the non-deprecated compilerOptions DSL.")
require(all(term in settings for term in ("google()", "mavenCentral()", "gradlePluginPortal()")), "Required plugin/dependency repositories are not all configured.")
require((ROOT / "gradlew.bat").is_file() and (ROOT / "gradlew").is_file() and (ROOT / "gradle/wrapper/gradle-wrapper.jar").is_file(), "Gradle wrapper launcher/JAR is incomplete.")

coordinates = re.findall(r'implementation\("([^"]+)"\)', app_build)
test_coordinates = re.findall(r'testImplementation\("([^"]+)"\)', app_build)
require("androidx.annotation:annotation:1.9.1" in coordinates, "Direct androidx.annotation dependency is missing.")
require("org.videolan.android:libvlc-all:3.7.7" in coordinates, "LibVLC first-choice player must use the pinned stable 3.7.7 Android AAR.")
require((ROOT / "licenses/LGPL-2.1.txt").is_file(), "LibVLC LGPL-2.1 notice is missing from the source distribution.")
require((ROOT / "app/src/main/assets/licenses/LGPL-2.1.txt").is_file(), "LibVLC LGPL-2.1 notice is missing from application assets.")
require((ROOT / "THIRD-PARTY-NOTICES.md").is_file(), "Third-party notice for LibVLC is missing.")
require("junit:junit:4.13.2" in test_coordinates, "JUnit 4 test dependency is missing or not pinned.")
require(len(coordinates) == len(set(coordinates)), "Duplicate implementation dependency coordinates found.")
require(len(test_coordinates) == len(set(test_coordinates)), "Duplicate testImplementation dependency coordinates found.")
require(not any("+" in c or "latest.release" in c for c in coordinates + test_coordinates), "Dynamic dependency versions are not allowed in the release build.")

# Verify every non-platform package used by the app has an explicit direct dependency.
# org.json and org.xmlpull are supplied by Android; all other imported libraries below
# must remain visible in the app module rather than working only via incidental transitives.
external_prefix_dependencies = {
    "androidx.activity.": "androidx.activity:activity-ktx:1.9.3",
    "androidx.annotation.": "androidx.annotation:annotation:1.9.1",
    "androidx.appcompat.": "androidx.appcompat:appcompat:1.7.0",
    "androidx.biometric.": "androidx.biometric:biometric:1.1.0",
    "androidx.core.": "androidx.core:core-ktx:1.15.0",
    "androidx.documentfile.": "androidx.documentfile:documentfile:1.0.1",
    "androidx.lifecycle.": "androidx.lifecycle:lifecycle-runtime-ktx:2.8.7",
    "androidx.recyclerview.": "androidx.recyclerview:recyclerview:1.4.0",
    "androidx.work.": "androidx.work:work-runtime-ktx:2.10.1",
    "coil.": "io.coil-kt:coil:2.7.0",
    "kotlinx.coroutines.": "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0",
    "okhttp3.": "com.squareup.okhttp3:okhttp:4.12.0",
    "org.videolan.libvlc.": "org.videolan.android:libvlc-all:3.7.7",
}
imported_prefixes: set[str] = set()
for source in (ROOT / "app/src/main/java").rglob("*.kt"):
    body = source.read_text(encoding="utf-8", errors="replace")
    for imported in re.findall(r"^\s*import\s+([\w.]+)", body, re.M):
        for prefix in external_prefix_dependencies:
            if imported.startswith(prefix):
                imported_prefixes.add(prefix)
for prefix in sorted(imported_prefixes):
    required_coordinate = external_prefix_dependencies[prefix]
    require(required_coordinate in coordinates, f"Imported package {prefix[:-1]} has no explicit pinned dependency {required_coordinate}.")
require(not any(imported.startswith("org.junit.") for source in (ROOT / "app/src/test").rglob("*.kt") for imported in re.findall(r"^\s*import\s+([\w.]+)", source.read_text(encoding="utf-8", errors="replace"), re.M)) or "junit:junit:4.13.2" in test_coordinates, "JUnit test imports exist without the pinned test dependency.")
media3 = {c.split(":")[1]: c.split(":")[2] for c in coordinates if c.startswith("androidx.media3:")}
required_media3 = {
    "media3-common",
    "media3-datasource",
    "media3-extractor",
    "media3-exoplayer",
    "media3-exoplayer-hls",
    "media3-exoplayer-dash",
    "media3-exoplayer-smoothstreaming",
    "media3-exoplayer-rtsp",
    "media3-datasource-okhttp",
    "media3-database",
    "media3-ui",
}
require(required_media3.issubset(media3), f"Missing direct Media3 modules: {sorted(required_media3 - set(media3))}")
require(len({media3[x] for x in required_media3 if x in media3}) == 1, "All direct Media3 dependencies must use one aligned version.")
require(media3.get("media3-exoplayer") == "1.5.1", "Core Media3 version changed unexpectedly; review all module APIs together.")
require('android:name=".ui.VlcFallbackActivity"' in (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8"), "The non-exported internal LibVLC player Activity must be declared in the manifest.")
mobile_player_source = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt").read_text(encoding="utf-8")
require("launchPrimaryVlc(" in mobile_player_source and "primaryAttempt = true" in mobile_player_source, "LibVLC must be selected internally as the first-choice player for regular streams.")
require("IptvPlaybackFactory.create(" in mobile_player_source and "forceMedia3ForCurrentItem" in mobile_player_source, "Media3/ExoPlayer must remain available as the automatic fallback.")

require('"androidx.media3:$module:1.5.1"' not in offline_gate, "PowerShell Media3 check still has ambiguous variable-before-colon interpolation.")
require("-f $module, $media3Version" in offline_gate, "Offline-media preflight must format dependency coordinates safely.")
require("check-gradle-build-config.ps1" in builder, "Windows builder does not run the Gradle/toolchain/dependency preflight.")
require("platforms\\android-36\\android.jar" in builder, "Windows builder must preflight Android SDK Platform 36.")
require("build-tools\\35.0.0\\aapt.exe" in builder, "Windows builder must preflight Android Build Tools 35.0.0.")
require("platforms\\android-36\\android.jar" in config_gate, "PowerShell toolchain gate must independently verify SDK Platform 36.")
require("$javaMajor -lt 17 -or $javaMajor -gt 22" in config_gate, "Gradle 8.11.1 / AGP 8.10.1 JDK runtime check must reject versions outside the pinned 17–22 range.")
require(builder.index("check-gradle-build-config.ps1") < builder.index("build-phone-release.ps1"), "Build configuration preflight must run before Gradle release tasks.")
require('id("org.jetbrains.kotlin.android") version "2.0.21"' not in root_build, "Out-of-range Kotlin 2.0.21 plugin pin remains.")
require('versionCode = 181' in app_build and 'versionName = "0.10.86"' in app_build, "Expected source candidate is 0.10.86 / code 181.")


# Catch simple internal package/import failures before the slower Android compiler runs.
source_files = sorted((ROOT / "app/src/main/java").rglob("*.kt"))
package_files: dict[str, list[Path]] = {}
for source in source_files:
    body = source.read_text(encoding="utf-8", errors="replace")
    package_match = re.search(r"^\s*package\s+([\w.]+)", body, re.M)
    if package_match:
        package_files.setdefault(package_match.group(1), []).append(source)
for source in source_files:
    body = source.read_text(encoding="utf-8", errors="replace")
    imports = re.findall(r"^\s*import\s+(com\.techgorb\.iptv\.nativeapp(?:\.[\w.*]+)+)", body, re.M)
    for imported in imports:
        if imported in {"com.techgorb.iptv.nativeapp.R", "com.techgorb.iptv.nativeapp.BuildConfig"}:
            continue  # Generated by the Android Gradle Plugin.
        target = imported.removesuffix(".*")
        package = target.rpartition(".")[0] if not imported.endswith(".*") else target
        if imported.endswith(".*"):
            require(package in package_files, f"{source}: unresolved internal wildcard import {imported}.")
        else:
            symbol = target.rpartition(".")[2]
            found = package in package_files and any(
                re.search(r"\b(?:class|object|interface|enum\s+class|typealias)\s+" + re.escape(symbol) + r"\b",
                          candidate.read_text(encoding="utf-8", errors="replace"))
                for candidate in package_files[package]
            )
            require(found, f"{source}: unresolved internal import {imported}.")

top_level_types: dict[tuple[str, str], list[Path]] = {}
for source in source_files:
    body = source.read_text(encoding="utf-8", errors="replace")
    package_match = re.search(r"^\s*package\s+([\w.]+)", body, re.M)
    if not package_match:
        continue
    for symbol in re.findall(r"^(?:class|object|interface|enum\s+class|data\s+class|sealed\s+class)\s+(\w+)", body, re.M):
        top_level_types.setdefault((package_match.group(1), symbol), []).append(source)
for identity, declarations in top_level_types.items():
    require(len(declarations) == 1, f"Duplicate top-level Kotlin type {identity}: {declarations}.")

if errors:
    print("FAIL: Gradle build configuration audit")
    for item in errors:
        print(" -", item)
    sys.exit(1)
print("PASS: Gradle 8.11.1 + AGP 8.10.1 + Kotlin Gradle Plugin 2.2.21; API 36 compileSdk / targetSdk 34 / JDK 17–22 runtime gate and Java 17 bytecode targets; pinned dependency coordinates including LibVLC 3.7.7; aligned Media3 modules; LGPL notices; internal imports and duplicate top-level types; Windows gate wiring; version 0.10.86 / code 181.")
