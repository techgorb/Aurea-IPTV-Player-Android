#!/usr/bin/env python3
"""R4.17 source-retention, browse-selection and Xtream detail fallback regressions."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
mobile_source = (SRC / "ui/MobileSourceActivity.kt").read_text(encoding="utf-8")
xtream = (SRC / "provider/XtreamProvider.kt").read_text(encoding="utf-8")
xtream_policy = (SRC / "provider/XtreamVodExtensionPolicy.kt").read_text(encoding="utf-8")
resolver = (SRC / "provider/SourceMediaResolver.kt").read_text(encoding="utf-8")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
batch = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="ascii")
powershell = (ROOT / "tests/check-0.10.83-source-import-and-xtream-fallback.ps1").read_text(encoding="utf-8")

checks = {
    "newly saved sources are explicitly enabled and added to browser selection":
        "private suspend fun activateNewSource(sourceId: Long)" in mobile_source
        and "SourceSelection.setEnabled(this@MobileSourceActivity, savedSources, sourceId, true)" in mobile_source
        and "if (isNewSource) activateNewSource(id)" in mobile_source,
    "new sources are selected even when import is skipped by a data-limit guard":
        'if (newlyCreatedSourceId > 0L) activateNewSource(id)' in mobile_source,
    "failed first import retains the saved source for retry instead of deleting it":
        "editing = source.copy(id = newlyCreatedSourceId)" in mobile_source
        and "Retry catalogue import" in mobile_source
        and "db.removeSource(newlyCreatedSourceId)" not in mobile_source,
    "new-source error text distinguishes source save from catalogue import":
        "Source saved, but catalogue import failed during" in mobile_source
        and "The source remains in Connections" in mobile_source,
    "edited-source failure still restores original connection settings":
        "db.updateSource(originalSource)" in mobile_source and "editing = originalSource" in mobile_source,
    "catalogue start, completion and failure phases are recorded for diagnostics":
        all(tag in mobile_source for tag in (
            "SOURCE_CATALOG_SCAN_STARTED", "SOURCE_CATALOG_SCAN_COMPLETED", "SOURCE_CATALOG_SCAN_FAILED"
        )) and "phase=$importPhase" in mobile_source,
    "diagnostic notes pass through the credential and URL sanitizer":
        "private fun sanitizeNote(value: String)" in (SRC / "ui/PlaybackDiagnostics.kt").read_text(encoding="utf-8"),
    "Xtream detail policy chooses the first nonblank value rather than first non-null":
        "object XtreamMediaDetailsPolicy" in xtream_policy and "firstNonBlank(vararg values: String?)" in xtream_policy,
    "Xtream movie detail fields fall back from movie_data to info when the first is blank":
        all(f"{field} = XtreamMediaDetailsPolicy.firstNonBlank" in xtream for field in (
            "providerStreamId", "providerExtension", "providerDirectUrl"
        )) and "info?.optString(\"container_extension\")" in xtream,
    "Xtream series episode fields also inspect nested info objects":
        "val episodeInfo = episode.optJSONObject(\"info\")" in xtream
        and "episodeInfo?.optString(\"container_extension\")" in xtream
        and "episodeInfo?.optString(\"direct_source\")" in xtream,
    "common resolver keeps real M3U URLs and source-specific Stalker and Xtream routes":
        all(token in resolver for token in ("SourceType.M3U", "SourceType.XTREAM", "SourceType.STALKER"))
        and "if (item.url.isNotBlank()) item.url" in resolver,
    "new source-import regression runs consistently in CI and Windows stage 7":
        "check-0.10.83-source-import-and-xtream-fallback.py" in workflow
        and 'check-0.10.83-source-import-and-xtream-fallback.ps1' in batch
        and r"check-0\.10\.83-source-import-and-xtream-fallback\.py" in powershell
        and r"check-0\.10\.84-source-import-and-xtream-fallback\.py" not in powershell,
    "candidate identity increments to 0.10.86 / versionCode 181":
        'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
}

for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("R4.17 source-import/Xtream regression checks failed:\n- " + "\n- ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} source-import and Xtream detail fallback checks")
