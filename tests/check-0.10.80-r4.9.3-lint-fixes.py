"""Regression guard for the 12 Android Lint errors reported by the R4.9.2 Windows build."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main"
KOTLIN = SRC / "java/com/techgorb/iptv/nativeapp/ui"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def read(path: Path) -> str:
    if not path.is_file():
        raise AssertionError(f"Missing required source: {path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")


checks: list[tuple[str, bool]] = []
def check(name: str, condition: bool) -> None:
    checks.append((name, bool(condition)))


manifest_path = SRC / "AndroidManifest.xml"
manifest_text = read(manifest_path)
manifest = ET.fromstring(manifest_text)
application = manifest.find("application")
service = None
if application is not None:
    service = next((item for item in application.findall("service")
                    if item.get(ANDROID_NS + "name") == ".ui.PlaybackKeepAliveService"), None)
service_actions = set()
if service is not None:
    for intent_filter in service.findall("intent-filter"):
        for action in intent_filter.findall("action"):
            name = action.get(ANDROID_NS + "name")
            if name:
                service_actions.add(name)
check("Android Auto media service advertises MEDIA_PLAY_FROM_SEARCH",
      "android.media.action.MEDIA_PLAY_FROM_SEARCH" in service_actions)

service_source = read(KOTLIN / "PlaybackKeepAliveService.kt")
check("Media3 invalid-item result uses the supported SessionError constant",
      "import androidx.media3.session.SessionError" in service_source
      and "LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)" in service_source
      and "LibraryResult.RESULT_ERROR_BAD_VALUE" not in service_source)

for relative, declaration in (
    ("MobileNavigation.kt", "object MobileNavigation"),
    ("MobileSettingsActivity.kt", "class MobileSettingsActivity"),
):
    content = read(KOTLIN / relative)
    check(f"{relative} imports AndroidX OptIn and Media3 UnstableApi",
          "import androidx.annotation.OptIn" in content
          and "import androidx.media3.common.util.UnstableApi" in content)
    check(f"{relative} scopes UnstableApi opt-in to its affected declaration",
          re.search(r"@OptIn\(UnstableApi::class\)\s*" + re.escape(declaration), content) is not None)

# Keep release policy intact: the fix must not silence Lint globally or suppress the issue.
app_gradle = read(ROOT / "app/build.gradle.kts")
check("Lint release gate remains enabled (no abortOnError=false)",
      "abortOnError = false" not in app_gradle and "abortOnError=false" not in app_gradle)
check("No project-wide UnsafeOptInUsageError suppression was added",
      not (ROOT / "lint.xml").exists()
      or "UnsafeOptInUsageError" not in (ROOT / "lint.xml").read_text(encoding="utf-8"))
build_batch = read(ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat")
check("Windows stage [7/12] runs this Lint regression guard before stage [8/12]",
      "check-0.10.80-r4.9.3-lint-fixes.ps1" in build_batch
      and build_batch.index("[7/12]") < build_batch.index("check-0.10.80-r4.9.3-lint-fixes.ps1") < build_batch.index("[8/12]"))
workflow = read(ROOT / ".github/workflows/android-phone-build.yml")
check("GitHub Actions runs this Lint regression guard",
      "python3 tests/check-0.10.80-r4.9.3-lint-fixes.py" in workflow)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(("PASS: " if ok else "FAIL: ") + name)
print(f"R4.9.3 Lint blocker regression contract: {len(checks) - len(failed)}/{len(checks)} passed")
if failed:
    sys.exit(1)
