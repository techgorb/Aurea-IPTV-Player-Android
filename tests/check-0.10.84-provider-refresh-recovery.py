#!/usr/bin/env python3
"""Stage-7 recovery gates: Xtream URL-change-only and Stalker fresh-MAG-session."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

recovery = read("ui/PlaybackRecoveryManager.kt")
resolver = read("provider/SourceMediaResolver.kt")
worker = read("data/OfflineDownloadWorker.kt")
xtream = read("provider/XtreamProvider.kt")
m3u = read("provider/M3uProvider.kt")
capability = read("provider/XtreamM3uApiCapability.kt")
policy = read("provider/ProviderRefreshRetryPolicy.kt")
download_log = read("data/DownloadDebugLog.kt")
diagnostics = read("ui/PlaybackDiagnostics.kt")
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")
batch = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="ascii")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")

checks = {
    "Xtream recovery is restricted to native or verified companion media routes":
        "usesXtreamMediaRoute" in recovery and "state.item.url.isBlank()" in recovery
        and "XtreamM3uApiCapability.providerSource(state.context, state.source)" in recovery,
    "Xtream 404 playback refresh calls authoritative VOD/episode detail once per recovery window":
        "state.xtreamExtensionRefreshAttempted" in recovery
        and "refreshMediaLocation(state.item, forceServerRefresh = true)" in recovery
        and "playbackUrl(state.item, location)" in recovery,
    "Xtream playback refuses same-URL retry":
        "freshUrl.isBlank() || freshUrl == state.url" in recovery,
    "Xtream movie and series identifiers/extensions come from their detail APIs":
        "get_vod_info" in xtream and "get_series_info" in xtream
        and 'movie?.opt("stream_id")' in xtream
        and 'movie?.optString("container_extension")' in xtream
        and 'episode.optString("container_extension")' in xtream,
    "Xtream detail fallback uses first nonblank movie_data/info fields":
        "XtreamMediaDetailsPolicy.firstNonBlank" in xtream and 'info?.optString("container_extension")' in xtream,
    "verified M3U companion API never rewrites an existing direct playlist URL":
        "if (item.url.isNotBlank()) return item.url" in capability,
    "explicit M3U /live route wins over extension and positive duration classification":
        m3u.index('if (Regex("(?i)(?:^|/)(?:live|tv|channels?)(?:/|$)").containsMatchIn(path)) return Kind.LIVE')
        < m3u.index('if (extension in videoFiles)') and m3u.index('if (extension in videoFiles)') < m3u.index('if (duration > 0)'),
    "Xtream download obtains authoritative detail data and constructs provider URL":
        "usesXtreamApi" in worker and "refreshMediaLocation(item, forceServerRefresh = true)" in worker
        and "playbackUrl(item, location)" in worker,
    "Xtream download retries only if refreshed URL changes, not on header-only change":
        "shouldRetryXtream(originalProbeUrl, parsed.url)" in worker
        and "shouldRetryXtream" in policy,
    "Stalker playback 401/403 requests forced fresh portal session":
        "forcePortalHandshake = rejected" in recovery
        and "if (forceProviderRefresh) StalkerProvider.forget(source.id)" in resolver
        and "StalkerProvider.shared(source)" in resolver,
    "Stalker playback uses fresh provider link resolution for Live and VOD":
        "provider.playUrl(item)" in resolver and "provider.vodPlayUrl(item)" in resolver,
    "Stalker download discards stale session then obtains a new link":
        "SourceMediaResolver.resolve(applicationContext, source, item, forceProviderRefresh = true)" in worker
        and "shouldRetryStalker(originalProbeUrl, parsed.url, originalProbeHeaders, parsed.headers)" in worker
        and "shouldRetryStalker" in policy,
    "deterministic HTTP 404 is excluded from WorkManager backoff":
        'message.contains("HTTP 404", true)' in worker
        and "status in setOf(408, 416, 425, 429, 500, 502, 503, 504, 509)" in worker,
    "download diagnostics redact URLs and credentials":
        "redact(event)" in download_log and "redact(details)" in download_log
        and "username|password|token" in download_log and "https?://" in download_log,
    "playback diagnostics do not record provider URLs or credentials":
        "Never records URLs, headers or provider credentials" in diagnostics
        and "state.url" not in diagnostics and "source.username" not in diagnostics
        and "source.password" not in diagnostics and "source.server" not in diagnostics,
    "Stage-7 gate checks the resolver-owned Stalker invalidation and this policy test":
        "StalkerProvider\\.forget\\(source.id\\)" in preflight and "ProviderRefreshRetryPolicy" in preflight,
    "Stage-7 and CI run the new source recovery contract":
        "check-0.10.84-provider-refresh-recovery.py" in preflight
        and "check-0.10.84-provider-refresh-recovery.ps1" in batch
        and "check-0.10.84-provider-refresh-recovery.py" in workflow,
}

for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("Provider refresh recovery contract failed:\n- " + "\n- ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} provider refresh recovery checks")
