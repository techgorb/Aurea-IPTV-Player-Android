#!/usr/bin/env python3
"""Static contract checks grounded in the user's redacted reference capture analysis."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def read(path): return (SRC / path).read_text(encoding="utf-8")
profiles = read("provider/IptvRequestProfiles.kt")
network = read("provider/Network.kt")
factory = read("provider/IptvPlaybackFactory.kt")
m3u = read("provider/M3uProvider.kt")
xtream = read("provider/XtreamProvider.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
worker = read("data/OfflineDownloadWorker.kt")
download_agent = read("data/DownloadUserAgentPolicy.kt")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
ps_gate = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")
checks = {
    "AUREA sends its own sanitized client identity and never impersonates the reference app": 'fun aureaUserAgent' in profiles and 'AUREA IPTV Player' in profiles and 'TiviMate/5.3.3' not in profiles,
    "API requests use the AUREA identity while leaving gzip negotiation to OkHttp": 'fun apiHeaders' in profiles and 'apiHeaders' in xtream and 'Accept-Encoding' not in profiles.split('fun apiHeaders',1)[1].split('fun mediaHeaders',1)[0],
    "media playback uses identity encoding for stable transfer/range semantics without copying optional app-specific metadata": '"Accept-Encoding" to "identity"' in profiles and '"Icy-MetaData"' not in profiles and 'IptvRequestProfiles.mediaHeaders' in factory,
    "user-selected player UA is not overwritten by initial default properties": '.setDefaultRequestProperties(IptvRequestProfiles.mediaHeaders(android.os.Build.VERSION.RELEASE) + mapOf("User-Agent" to agent))' in factory and 'defaults + stream.headers' in factory,
    "cross-origin 302 hops retain safe UA/identity/ICY headers": '"accept-encoding", "icy-metadata", "range", "if-range"' in network and 'ProviderMediaRedirectInterceptor' in factory and 'headersForRedirect' in read('provider/ProviderMediaRedirectPolicy.kt'),
    "M3U fetch/probe match GPTv50 plain-fetch headers first": 'val baseHeaders = mapOf("Accept" to "*/*") + request.headers' in m3u and 'suspend fun import' in m3u and 'suspend fun probe' in m3u,
    "AUREA identity is a bounded M3U fallback after plain export fails": 'IptvRequestProfiles.m3uHeaders(Build.VERSION.RELEASE)' in m3u and 'listOf(baseHeaders, aureaHeaders, vlcHeaders' in m3u,
    "Xtream API auth/categories/VOD/series calls use captured API profile": 'apiHeaders' in xtream and 'Network.stream(' in xtream,
    "Xtream stream URLs retain catalogue container extension": '"container_extension" -> if(kind == Kind.MOVIE)ext' in xtream and 'val ext = e.optString("container_extension","mp4")' in xtream,
    "one-shot movie and series detail lookup reads authoritative extensions": 'get_vod_info' in xtream and 'movie?.optString("container_extension")' in xtream and 'get_series_info' in xtream and 'episode.optString("container_extension")' in xtream and 'episode.opt("id")?.toString() == episodeId' in xtream,
    "movie list entries retain the known extension or use a documented playback fallback": 'container_extension' in xtream and 'item.extension.ifBlank' in xtream,
    "playback 404 fetches detail once and retries only a changed URL": 'recoverXtreamNotFound(state, error)' in recovery and 'refreshMediaLocation(state.item, forceServerRefresh = true)' in recovery and 'XtreamM3uApiCapability.providerSource(state.context, state.source)' in recovery and 'freshUrl == state.url' in recovery and 'xtreamExtensionRefreshAttempted' in recovery,
    "download 404 performs same one-shot extension refresh and persists updated record": 'xtreamProvider.refreshMediaLocation(item, forceServerRefresh = true)' in worker and 'db.putMedia(listOf(refreshed))' in worker and 'XTREAM_DOWNLOAD_LOCATION_REFRESHED' in worker,
    "download reapplies selected UA, identity encoding and provider URL for transfer": 'DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)' in worker and worker.count('DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)') == 2 and 'requestHeaders["Accept-Encoding"] = "identity"' in worker and 'Network.downloadToFile(\n                            parsed.url, requestHeaders' in worker,
    "Xtream 404 no longer repeats same media URL and no artificial delay is added": 'if (status in setOf(401, 403, 404) && usesXtreamMediaRoute)' in recovery and 'refreshMediaLocation(state.item, forceServerRefresh = true)' in recovery and 'if (freshUrl.isBlank() || freshUrl == state.url)' in recovery,
    "new pure Kotlin request-profile test is part of CI": 'bash tests/run-iptv-request-profile-tests.sh' in workflow and 'python3 tests/check-0.10.72-pcap-wire-compatibility.py' in workflow,
    "Windows PowerShell gate covers the request profile and extension repair": 'IptvRequestProfiles' in ps_gate and 'refreshMediaLocation' in ps_gate,
    "Windows PowerShell Xtream 404 guard matches verified M3U-companion capability flow": r'XtreamM3uApiCapability\.providerSource' in ps_gate and r'refreshMediaLocation' in ps_gate and r'freshUrl == state\.url' in ps_gate and r'XtreamProvider\(state\.source\)' not in ps_gate,
    "Windows PowerShell download guard resolves the derived Xtream source and refreshed item": r'xtreamProvider\.refreshMediaLocation' in ps_gate and r'xtreamProvider\.playbackUrl\(item, location\)' in ps_gate and 'XTREAM_DOWNLOAD_LOCATION_REFRESHED' in ps_gate,
    "Windows PowerShell gate requires changed extension to affect the actual URL": r'XtreamMediaLocationPolicy\.resolve' in ps_gate and r'\$idSegment\.\$ext' in ps_gate,
    "Windows PowerShell gate prevents retrying deterministic HTTP 404 and checks diagnostics redaction": r'message\.contains\("HTTP 404", true\)' in ps_gate and r'redact\(event\)' in ps_gate and r'redact\(details\)' in ps_gate and 'PlaybackDiagnostics' in ps_gate,
    "Windows PowerShell guard requires the app's own identity and blocks reference-app impersonation": r'AUREA IPTV Player' in ps_gate and r'TiviMate/5\.3\.3' not in profiles and r'fun aureaUserAgent' in profiles,
    "Windows PowerShell redirect guard verifies safe UA/identity/ICY propagation": 'ProviderMediaRedirectInterceptor' in ps_gate and '"accept-encoding"' in ps_gate and '"icy-metadata"' in ps_gate,
    "release identity bumped": 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
}
failed=[]
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL")+": "+label)
    if not passed: failed.append(label)
if failed: raise SystemExit("PCAP compatibility regression checks failed: "+"; ".join(failed))
print(f"PASS: {len(checks)} reference-capture-derived request-flow regression checks")
