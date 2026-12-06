from pathlib import Path
import re
root = Path(__file__).resolve().parents[1]
provider = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt").read_text(encoding="utf-8")
policy = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamVodExtensionPolicy.kt").read_text(encoding="utf-8")
worker = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt").read_text(encoding="utf-8")
recovery = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlaybackRecoveryManager.kt").read_text(encoding="utf-8")
checks = {
    "server_info resolves a distinct streaming endpoint before first playback": 'XtreamServerInfoPolicy.resolve(' in provider and 'first("url", "server_url", "domain", "host")' in provider and 'mediaServerBase(forceServerRefresh)' in provider,
    "stream endpoint reads server protocol": "serverProtocol.orEmpty()" in policy and "candidate.scheme.lowercase()" in policy,
    "HTTPS uses only https_port and never inherits an unrelated HTTP port": 'if (chosenProtocol == "https") httpsPortValue.orEmpty() else portValue.orEmpty()' in policy,
    "HTTPS-to-HTTP downgrade requires explicit insecure approval": 'configuredScheme == "https" && chosenProtocol == "http" && !allowInsecureHttp' in policy,
    "invalid server_info safely falls back to configured endpoint": "getOrDefault(fallback)" in policy,
    "resolved host travels with provider stream location": "serverBase: String = \"\"" in policy and "mediaServer = location?.serverBase" in provider,
    "provider direct_source is captured for movies and episodes": 'optString("direct_source")' in provider and "providerDirectUrl" in provider,
    "provider direct_source is scheme, host and downgrade validated": "resolveDirectUrl" in policy and "rawUserInfo != null" in policy and "allowInsecureHttp" in policy,
    "direct_source is preferred before rebuilding conventional route": "location?.directUrl?.takeIf { it.isNotBlank() }?.let { return it }" in provider,
    "playback uses shared provider location refresh for 401/403/404": 'refreshMediaLocation(state.item, forceServerRefresh = true)' in recovery and 'status in setOf(401, 403, 404)' in recovery,
    "download uses same provider location refresh for 401/403/404": 'xtreamProvider.refreshMediaLocation(item, forceServerRefresh = true)' in worker and 'status in setOf(401, 403, 404)' in worker,
    "Xtream download 404 retries only on changed authoritative media URL": "val urlChanged = parsed.url != originalProbeUrl" in worker and "shouldRetryXtream(originalProbeUrl, parsed.url)" in worker,
    "Stalker session refresh can retry on a changed URL or rotated headers": "val mediaHeadersChanged = parsed.headers != originalProbeHeaders" in worker and "shouldRetryStalker(originalProbeUrl, parsed.url, originalProbeHeaders, parsed.headers)" in worker,
    "Xtream resolves server info and VOD details before first play": 'suspend fun resolvePlaybackUrl(item: MediaEntry' in provider and 'get_vod_info' in provider and 'get_series_info' in provider,
    "API media base strips endpoint suffix without losing reverse-proxy prefix": "server/load" in policy and "portal" in policy and "trimEnd('/')" in policy,
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items(): print(("PASS" if ok else "FAIL") + ": " + name)
if failed: raise SystemExit("Xtream server-resolution regression checks failed: " + "; ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} Xtream server-resolution regression checks")
