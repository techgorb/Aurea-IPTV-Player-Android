#!/usr/bin/env python3
"""Regression guards for compiler errors reported by the R4.9.1 Windows build."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(relative: str) -> str:
    path = SRC / relative
    if not path.is_file():
        raise AssertionError(f"Missing Kotlin source: {relative}")
    return path.read_text(encoding="utf-8")

checks = []
def check(name: str, condition: bool):
    checks.append((name, bool(condition)))

factory = read("provider/IptvPlaybackFactory.kt")
check("10-second seek increments are configured on ExoPlayer.Builder before build",
      re.search(r"ExoPlayer\.Builder\([^\n]+\)[\s\S]*?\.setSeekBackIncrementMs\(10_000L\)[\s\S]*?\.setSeekForwardIncrementMs\(10_000L\)[\s\S]*?\.build\(\)", factory) is not None
      and "player.setSeekBackIncrementMs" not in factory
      and "player.setSeekForwardIncrementMs" not in factory)

resolver = read("ui/AutoNextEpisodeResolver.kt")
check("auto-next resolver imports its Xtream M3U capability dependency",
      "import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability" in resolver)

service = read("ui/PlaybackKeepAliveService.kt")
check("Media3 LibraryResult uses its top-level session package",
      "import androidx.media3.session.LibraryResult" in service
      and "import androidx.media3.session.MediaLibraryService.LibraryResult" not in service)
check("automotive forwarding player retains delegate as a property",
      re.search(r"class\s+AutomotiveCommandPlayer\(private val delegate:\s*Player\)\s*:\s*ForwardingPlayer\(delegate\)", service) is not None)
check("MediaLibraryService callback imports LibraryParams from the service",
      "import androidx.media3.session.MediaLibraryService.LibraryParams" in service)

metadata = read("ui/CarMediaMetadata.kt")
check("Media3 metadata uses setAlbumTitle and valid artwork URI setter",
      ".setAlbumTitle(" in metadata and "setArtworkUri(" in metadata and ".setAlbum(" not in metadata)

backup = read("ui/SettingsBackup.kt")
check("settings backup imports category preference and Kind types",
      "import com.techgorb.iptv.nativeapp.data.BackgroundPlaybackPreferences" in backup
      and "import com.techgorb.iptv.nativeapp.data.Kind" in backup)

all_library = read("ui/MobileAllLibraryActivity.kt")
check("all-library card uses Activity Context for poster badge layout",
      "MobileUi.dp(this@MobileAllLibraryActivity, 34)" in all_library
      and "FrameLayout.LayoutParams(MobileUi.dp(this, 34)" not in all_library)
library = read("ui/MobileLibraryActivity.kt")
check("library card uses Activity Context for poster badge layout",
      "MobileUi.dp(this@MobileLibraryActivity, 34)" in library
      and "FrameLayout.LayoutParams(MobileUi.dp(this, 34)" not in library)

for relative in ("ui/MobilePlayerActivity.kt", "ui/VlcFallbackActivity.kt"):
    content = read(relative)
    check(f"{relative} keeps FrameLayout.LayoutParams type before assigning gravity",
          re.search(r"val\s+videoLayoutParams\s*=\s*\(videoHost\.layoutParams\s+as\?\s+FrameLayout\.LayoutParams\)[\s\S]{0,220}videoLayoutParams\.gravity\s*=", content) is not None)

diagnostics = read("ui/PlaybackDiagnostics.kt")
check("playback diagnostics accept Throwable and retain PlaybackException error codes",
      re.search(r"error:\s*Throwable\?\s*=\s*null", diagnostics) is not None
      and re.search(r"if\s*\(error\s+is\s+PlaybackException\)[\s\S]{0,150}error\.errorCodeName", diagnostics) is not None
      and "fun httpStatus(error: Throwable)" in diagnostics)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(("PASS: " if ok else "FAIL: ") + name)
print(f"R4.9.2 Kotlin compiler regression contract: {len(checks) - len(failed)}/{len(checks)} passed")
if failed:
    sys.exit(1)
