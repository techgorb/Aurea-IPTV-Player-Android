#!/usr/bin/env python3
"""Cross-source regression contract for M3U, Xtream and Stalker playback/downloads."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

models = read("data/Models.kt")
resolver = read("provider/SourceMediaResolver.kt")
capability = read("provider/XtreamM3uApiCapability.kt")
companion = read("provider/XtreamM3uCompanion.kt")
xtream = read("provider/XtreamProvider.kt")
xtream_policy = read("provider/XtreamVodExtensionPolicy.kt")
stalker = read("provider/StalkerProvider.kt")
stalker_policy = read("provider/StalkerMediaRequestPolicy.kt")
stalker_policy_code = re.sub(r"/\*.*?\*/|//[^\r\n]*", "", stalker_policy, flags=re.S)
playlist = read("provider/PlaylistUrls.kt")
network = read("provider/Network.kt")
redirect_policy = read("provider/ProviderMediaRedirectPolicy.kt")
segmented_downloader = read("data/SegmentedMediaDownloader.kt")
redirect_interceptor = read("provider/ProviderMediaRedirectInterceptor.kt")
basic_auth = read("provider/ProviderBasicAuthPolicy.kt")
backend_policy = read("provider/PlaybackBackendPolicy.kt")
factory = read("provider/IptvPlaybackFactory.kt")
worker = read("data/OfflineDownloadWorker.kt")
mobile_player = read("ui/MobilePlayerActivity.kt")
vlc = read("ui/VlcFallbackActivity.kt")
catalog = read("data/CatalogRepository.kt")
cast_receiver = (ROOT / "cast-receiver/receiver.js").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
preflight = (ROOT / "scripts/check-phone-regressions.ps1").read_text(encoding="utf-8")

checks = {
    "all supported provider source types remain represented": all(x in models for x in ("M3U", "XTREAM", "STALKER")),
    "single resolver has independent M3U, Xtream and Stalker branches": all(x in resolver for x in ("SourceType.M3U", "SourceType.XTREAM", "SourceType.STALKER")),
    "direct M3U URLs remain authoritative before companion API resolution": resolver.index("if (item.url.isNotBlank()) item.url") < resolver.index("XtreamM3uApiCapability.resolvePlaybackUrl"),
    "verified M3U companion API is used only for API-only items": "if (item.url.isNotBlank()) return item.url" in capability and "return providerSource(context, source)?.let { XtreamProvider(it).resolvePlaybackUrl(item) }" in capability,
    "M3U companion capability requires successful verification": "setApiEnabled" in capability and "XtreamM3uCompanion.asXtreamSource(source)" in capability and "api_enabled_$sourceId" in capability,
    "Xtream resolves server_info before first playback": "mediaServerBase(forceServerRefresh)" in xtream and "XtreamServerInfoPolicy.resolve" in xtream,
    "Xtream movie and series provider detail APIs are both used": "get_vod_info" in xtream and "get_series_info" in xtream,
    "Xtream direct_source is considered before a conventional path": "optString(\"direct_source\")" in xtream and "location?.directUrl?.takeIf { it.isNotBlank() }?.let { return it }" in xtream,
    "Xtream URL resolver validates API/media host, HTTPS port and reverse-proxy prefixes": all(x in xtream_policy for x in ("httpsPortValue", "https_port", "rawUserInfo", "trimEnd('/')")),
    "Xtream stream ID and extension are provider-derived and allowlisted": "normalizeStreamId" in xtream_policy and "Regex(\"[a-z0-9]{1,12}\")" in xtream_policy,
    "M3U URL parser supports signed links plus common request-header suffixes": all(x in playlist for x in ("user-agent", "x-user-agent", "referer", "origin", "cookie", "authorization")),
    "M3U parser retains exact URL when pipe suffix contains no supported header": "if(pairs.isEmpty())Request(normalized,emptyMap())" in playlist,
    "Stalker VOD/live requests carry MAG-compatible media identity": "StalkerMediaRequestPolicy.apply" in stalker and "DEFAULT_X_USER_AGENT" in stalker_policy,
    "Stalker portal auth is not injected into provider-issued media URL helper": re.search(r"(?i)\b(cookie|authorization)\b", stalker_policy_code) is None and "fun apply(rawUrl: String, userAgent: String" in stalker_policy,
    "download worker preserves direct M3U and gates Xtream recovery to API media routes": "usesXtreamMediaRoute" in worker and "source.type == SourceType.M3U && usesXtreamApi && item.url.isBlank()" in worker,
    "downloads reuse the common catalog resolver and source/item headers": "CatalogRepository(db).resolve(source, item)" in worker and "sourceDefaults + parsed.headers" in worker,
    "Xtream downloads refresh server/media location after relevant HTTP failures": "xtreamProvider.refreshMediaLocation(item, forceServerRefresh = true)" in worker and "status in setOf(401, 403, 404)" in worker,
    "Stalker downloads refresh the MAG portal link once after a rejected VOD URL": "source.type == SourceType.STALKER" in worker and "SourceMediaResolver.resolve(applicationContext, source, item, forceProviderRefresh = true)" in worker and "STALKER_DOWNLOAD_LINK_REFRESHED" in worker,
    "Xtream download recovery retries only when authoritative refresh changes the media URL":
        "ProviderRefreshRetryPolicy" in worker and "shouldRetryXtream(originalProbeUrl, parsed.url)" in worker
        and "refreshMediaLocation(item, forceServerRefresh = true)" in worker,
    "Stalker download recovery accepts a refreshed link or rotated MAG request headers":
        "shouldRetryStalker(originalProbeUrl, parsed.url, originalProbeHeaders, parsed.headers)" in worker
        and "SourceMediaResolver.resolve(applicationContext, source, item, forceProviderRefresh = true)" in worker,
    "download formats support progressive, HLS, DASH and SmoothStreaming": all(x in worker for x in ("SegmentedMediaDownloader.plan", "PROGRESSIVE", "HLS", "DASH", "SMOOTH_STREAMING")),
    "Media3 path uses OkHttp custom redirect policy instead of unsafe default redirects": "OkHttpDataSource.Factory(mediaHttpClient)" in factory and "ProviderMediaRedirectInterceptor" in factory and "DefaultHttpDataSource.Factory" not in factory,
    "media HTTP client follows no automatic redirects and uses bounded timeouts": all(x in factory for x in (".followRedirects(false)", ".followSslRedirects(false)", ".connectTimeout(15, TimeUnit.SECONDS)", ".readTimeout(35, TimeUnit.SECONDS)")),
    "redirect policy strips cookies/auth/origin/referrer on cross-origin hops": all(x in redirect_policy for x in ("headersForRedirect", "crossOriginSafeHeaders", "sameOrigin")),
    "redirect interceptor enforces hop limit, loop detection and HTTPS downgrade protection": all(x in redirect_interceptor for x in ("visited", "maxRedirects", "isAllowedTransition", "response.close()")),
    "adaptive download CDN hops retain both User-Agent headers and range controls": all(x in segmented_downloader for x in ('"user-agent"', '"x-user-agent"', '"range"', '"if-range"')) and 'it.equals("User-Agent", true)' not in segmented_downloader,
    "M3U URL user-info becomes initial-origin Basic auth and is removed from URL": "ProviderBasicAuthPolicy.authorizationHeader" in redirect_interceptor and 'username("").password("")' in redirect_interceptor and "Base64.getEncoder()" in basic_auth,
    "provider request helper converts user-info to Basic auth before dispatch": "ProviderBasicAuthPolicy.authorizationHeader" in network and 'username("").password("")' in network,
    "same-origin redirect keeps source headers but cross-origin keeps safe UA/range headers": all(x in redirect_policy for x in ("if (sameOrigin) headers.toMap()", "x-user-agent", "range", "if-range")),
    "per-source HTTP scheme approval still guards every HLS/DASH child resource": "PlaybackNetworkPolicy.isAllowedScheme" in factory and "ResolvingDataSource.Resolver" in factory,
    "LibVLC selected only when request headers it can apply safely are used": "PlaybackBackendPolicy.canUseLibVlc" in mobile_player and "libVlcHttpHeaders = setOf(\"user-agent\")" in backend_policy,
    "source User-Agent is merged for LibVLC and item header takes priority": "PlaybackBackendPolicy.withSourceHeaders(url, source.server)" in mobile_player and "val merged = (source.headers + media.headers).filterKeys { it.lowercase() in libVlcHttpHeaders }" in backend_policy,
    "Referer/cookie/auth/X-User-Agent requests stay on the header-aware path": all(x in backend_policy for x in ("user-agent", "canUseLibVlc", "withSourceHeaders")) and "http-referrer" not in vlc,
    "LibVLC fallback declines streams it cannot faithfully carry": "VLC_FALLBACK_SKIPPED_HEADERS" in mobile_player and "unsupported_custom_http_headers" in mobile_player,
    "all major player, browse and background entry points use shared resolution": all(x in read(path) for path in (
        "ui/MobilePlayerActivity.kt", "ui/PlayerActivity.kt", "ui/MobileLiveActivity.kt",
        "ui/VlcFallbackActivity.kt", "ui/PlaybackKeepAliveService.kt", "ui/PlaybackRecoveryManager.kt",
        "ui/BrowserActivity.kt", "data/CatalogRepository.kt"
    ) for x in ("SourceMediaResolver.resolve",)),
    "Cast receiver performs TV-side Xtream server and media detail resolution": "server_info" in cast_receiver and "get_vod_info" in cast_receiver and "direct_source" in cast_receiver,
    "R4.16 provider routing regression runs in CI and Windows stage 7": "check-0.10.82-provider-routing.py" in workflow and "check-0.10.82-provider-routing.py" in preflight,
}

failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + name)
if failed:
    raise SystemExit("Multi-source provider routing checks failed:\n- " + "\n- ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} cross-source routing checks")
