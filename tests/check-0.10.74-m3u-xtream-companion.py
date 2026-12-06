#!/usr/bin/env python3
"""Same-account get.php M3U -> verified Xtream API integration contracts.
All test credentials remain synthetic in the JVM parser suite; no real credentials
or PCAP data are stored in this repository.
"""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def read(path): return (SRC / path).read_text(encoding="utf-8")

companion = read("provider/XtreamM3uCompanion.kt")
capability = read("provider/XtreamM3uApiCapability.kt")
catalog = read("data/CatalogRepository.kt")
db = read("data/TvDatabase.kt")
source_health = read("data/SourceHealth.kt")
xtream = read("provider/XtreamProvider.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
download = read("data/OfflineDownloadWorker.kt")
download_agent_policy = read("data/DownloadUserAgentPolicy.kt")
player = read("ui/PlayerActivity.kt")
mobile_player = read("ui/MobilePlayerActivity.kt")
mobile_live = read("ui/MobileLiveActivity.kt")
mobile_library = read("ui/MobileLibraryActivity.kt")
mobile_home = read("ui/MobileHomeActivity.kt")
mobile_all = read("ui/MobileAllLibraryActivity.kt")
browser = read("ui/BrowserActivity.kt")
source_ui = read("ui/SourceActivity.kt")
mobile_source_ui = read("ui/MobileSourceActivity.kt")
policy = read("provider/XtreamVodExtensionPolicy.kt")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
windows_preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")

checks = {
    "get.php companion parses embedded username/password from query without persisting extracted values":
        'parameters["username"]' in companion and 'parameters["password"]' in companion and 'source.copy(' in companion and 'type = SourceType.XTREAM' in companion,
    "get.php is the only remote M3U auto-companion endpoint and local content URIs are excluded":
        'equals("get.php", ignoreCase = true)' in companion and 'startsWith("content://", true)' in companion,
    "M3U source remains saved as M3U and retains complete normalized get.php URL":
        'selectedType == SourceType.M3U -> PlaylistUrls.normalizeM3uEndpoint(endpoint)' in mobile_source_ui and 'SourceType.M3U -> com.techgorb.iptv.nativeapp.provider.PlaylistUrls.normalizeM3uEndpoint(endpoint)' in source_ui and 'type = selectedType' in mobile_source_ui,
    "Xtream API capability is per source and is only enabled for a verified get.php M3U source":
        'fun setApiEnabled' in capability and 'source.type != SourceType.M3U' in capability and 'getSharedPreferences' in capability and 'fun isApiEnabled' in capability,
    "Xtream companion capability is enabled only after its complete API catalogue commits":
        catalog.index('db.commitScan(session,source.id,kinds)') < catalog.index('XtreamM3uApiCapability.setApiEnabled(db.applicationContext(), source, useM3uXtreamApi)'),
    "source save, edit and removal clear cached API capability":
        db.count('XtreamM3uApiCapability.clearCapability') >= 3,
    "credentialed get.php M3U scan probes the same-account API before indexing":
        'XtreamM3uCompanion.asXtreamSource(source)' in catalog and 'withTimeout(15_000L)' in catalog and 'XtreamProvider(m3uXtreamSource).authenticate()' in catalog,
    "credentialed get.php sources require Xtream API authentication and fail closed on auth failure":
        'val useM3uXtreamApi = m3uXtreamSource != null' in catalog
        and 'withTimeout(15_000L)' in catalog
        and 'XtreamProvider(m3uXtreamSource).authenticate()' in catalog
        and 'The full M3U playlist was not imported' in catalog
        and 'importing the direct M3U playlist' not in catalog,
    "an incomplete selected Xtream catalogue aborts staging and retains the previous library":
        'db.abortScan(session)' in catalog
        and 'The provider did not return a complete selected catalogue' in catalog
        and 'The previous library was retained.' in catalog
        and 'Xtream catalogue was incomplete; retrying with the direct M3U playlist' not in catalog
        and 'db.commitScan(session,source.id,kinds)' in catalog,
    "catalogue uses Xtream Live/VOD/Series actions after API authentication":
        'Loading the Xtream catalogue linked to this M3U account' in catalog and 'p.streamItems(kind)' in catalog and 'get_live_streams' in xtream and 'get_vod_streams' in xtream and 'get_series' in xtream,
    "plain M3U playlists still use the direct importer, while get.php companion scans cannot downgrade":
        'M3uProvider.import(source, emitBatch)' in catalog
        and 'val scanSource = m3uXtreamSource ?: source' in catalog
        and 'Xtream catalogue was incomplete; retrying with the direct M3U playlist' not in catalog
        and 'The full M3U playlist was not imported' in catalog,
    "API capability is not enabled when API returns categories but no playable media":
        'importedLive==0 && importedVod==0 && (vodCategories==0 || useM3uXtreamApi)' in catalog,
    "source test checks the embedded account without falsely enabling capability":
        'XtreamM3uCompanion.asXtreamSource(source)' in source_health and 'Xtream-compatible M3U account authenticated' in source_health and 'setApiEnabled' not in source_health,
    "Xtream movie URL uses path-safe username/password/id and authoritative extension":
        'Network.encodePathSegment(source.username)' in xtream and 'Network.encodePathSegment(source.password)' in xtream and 'Network.encodePathSegment(streamId)' in xtream and 'location?.extension ?: item.extension.ifBlank' in xtream,
    "VOD detail lookup extracts provider stream ID, extension and direct URL from either response object":
        'movie?.optString("container_extension")' in xtream and 'providerDirectUrl' in xtream and 'XtreamM3uApiCapability.refreshMediaExtension' in read("ui/VodDetailsActivity.kt") and 'XtreamM3uApiCapability.refreshMediaExtension' in read("ui/MobileVodDetailsActivity.kt"),
    "TV and phone playback use the centralized source-aware resolver":
        'object SourceMediaResolver' in read("provider/SourceMediaResolver.kt") and 'suspend fun resolve(' in read("provider/SourceMediaResolver.kt") and 'SourceMediaResolver.resolve' in player and 'SourceMediaResolver.resolve' in mobile_player and 'SourceMediaResolver.resolve' in recovery,
    "M3U companion series episode lookup and live playback use verified API source":
        'XtreamM3uApiCapability.episodes' in catalog and 'SourceMediaResolver.resolve' in mobile_live,
    "verified Xtream companion never overrides a real signed M3U entry URL":
        'if (item.url.isNotBlank()) return item.url' in capability and 'item.url.isBlank()' in download,
    "M3U companion remote search is included after capability verification":
        'hasVerifiedXtreamApi' in mobile_library and 'XtreamM3uApiCapability.providerSource' in mobile_home and 'XtreamM3uApiCapability.providerSource' in mobile_all and 'XtreamM3uApiCapability.providerSource' in browser,
    "offline downloads resolve companion through API and use AUREA's own identity":
        'XtreamM3uApiCapability.providerSource(applicationContext, source)' in download and 'usesXtreamApi' in download and 'DownloadUserAgentPolicy.select' in download and 'DEFAULT_AUREA_USER_AGENT' in download_agent_policy and 'AUREA IPTV Player' in download_agent_policy and 'TiviMate/5.3.3' not in download_agent_policy and 'applyXtreamMediaCompatibilityHeaders' not in download,
    "provider API and playback profiles use AUREA identity rather than reference-app impersonation":
        'player_api.php?username=' in xtream and 'apiHeaders' in xtream and 'AUREA IPTV Player' in read("provider/IptvRequestProfiles.kt") and 'TiviMate/5.3.3' not in read("provider/IptvRequestProfiles.kt"),
    "release identity is 0.10.86 / code 181":
        'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
    "Windows PowerShell preflight gates embedded-credential parsing, verified API-only catalogue and offline API routing":
        "same-account get.php M3U -> verified Xtream API integration" in windows_preflight and "XtreamProvider\\(m3uXtreamSource\\)\\.authenticate" in windows_preflight and "full M3U playlist was not imported" in windows_preflight and "providerSource\\(applicationContext" in windows_preflight,
    "API capability JVM test verifies unenabled, enabled, invalidated and cleared states":
        (ROOT / "tests/run-xtream-m3u-api-capability-tests.sh").exists() and "XtreamM3uApiCapabilityTest: PASS" in (ROOT / "tests/XtreamM3uApiCapabilityTest.kt").read_text(encoding="utf-8"),
    "CI runs same-account M3U companion parser, capability-state test and structural regressions":
        'python3 tests/check-0.10.74-m3u-xtream-companion.py' in workflow and 'bash tests/run-xtream-m3u-companion-tests.sh' in workflow and 'bash tests/run-xtream-m3u-api-capability-tests.sh' in workflow,
}
failed=[]
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
    if not passed: failed.append(label)
if failed:
    raise SystemExit("M3U/Xtream companion contract failed: " + "; ".join(failed))
print(f"PASS: {len(checks)} M3U/Xtream companion regression contracts")
