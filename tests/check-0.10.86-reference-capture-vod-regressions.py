#!/usr/bin/env python3
"""Reference-capture-informed M3U/Xtream and large-VOD regression contracts.

Raw private captures are not part of AUREA. The capture is used only to understand
provider API flow, redirects, media metadata and byte-range semantics. Runtime
requests identify AUREA and never impersonate the reference player.
"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
def app(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")
def project(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")

catalog = app("data/CatalogRepository.kt")
companion = app("provider/XtreamM3uCompanion.kt")
capability = app("provider/XtreamM3uApiCapability.kt")
profiles = app("provider/IptvRequestProfiles.kt")
xtream = app("provider/XtreamProvider.kt")
media_policy = app("provider/XtreamVodExtensionPolicy.kt")
network = app("provider/Network.kt")
redirect_policy = app("provider/ProviderMediaRedirectPolicy.kt")
worker = app("data/OfflineDownloadWorker.kt")
ua_policy = app("data/DownloadUserAgentPolicy.kt")
resume_policy = app("provider/ProgressiveResumePolicy.kt")
source_resolver = app("provider/SourceMediaResolver.kt")

checks = {
    "get.php M3U source can use the matching player_api account without changing its saved source type":
        'equals("get.php", ignoreCase = true)' in companion and 'type = SourceType.XTREAM' in companion
        and 'selectedType == SourceType.M3U' in app("ui/MobileSourceActivity.kt"),
    "credentialed get.php sources require Xtream API authentication and fail closed without importing the full playlist":
        'val useM3uXtreamApi = m3uXtreamSource != null' in catalog
        and 'XtreamProvider(m3uXtreamSource).authenticate()' in catalog
        and 'The full M3U playlist was not imported' in catalog
        and 'importing the direct M3U playlist' not in catalog
        and 'M3uProvider.import(source, emitBatch)' in catalog,
    "failed or incomplete companion scans abort staging and preserve the committed library":
        'db.abortScan(session)' in catalog
        and 'The provider did not return a complete selected catalogue' in catalog
        and 'The previous library was retained.' in catalog
        and 'Xtream catalogue was incomplete; retrying with the direct M3U playlist' not in catalog,
    "M3U companion capability changes only after a successful API catalogue commit":
        catalog.index('db.commitScan(session,source.id,kinds)') < catalog.index('XtreamM3uApiCapability.setApiEnabled(db.applicationContext(), source, useM3uXtreamApi)')
        and 'XtreamM3uApiCapability.setApiEnabled(db.applicationContext(), source, false)' not in catalog,
    "direct signed M3U stream URLs remain authoritative even when a companion API is verified":
        'if (item.url.isNotBlank()) return item.url' in capability
        and source_resolver.index('if (item.url.isNotBlank()) item.url') < source_resolver.index('XtreamM3uApiCapability.resolvePlaybackUrl'),
    "reference capture is not impersonated: AUREA identity is used for API, M3U and media requests":
        'fun aureaUserAgent' in profiles and 'AUREA IPTV Player' in profiles
        and 'TiviMate/5.3.3' not in profiles and all(name in profiles for name in ('apiHeaders','m3uHeaders','mediaHeaders')),
    "media uses identity transfer encoding for byte-range integrity while API compression stays automatic":
        '"Accept-Encoding" to "identity"' in profiles and 'Accept-Encoding' not in profiles.split('fun apiHeaders',1)[1].split('fun mediaHeaders',1)[0],
    "Xtream catalogue action mapping includes Live, VOD, Series, and category calls":
        all(action in xtream for action in ('get_live_categories','get_vod_categories','get_series_categories',
                                             'get_live_streams','get_vod_streams','get_series')),
    "Xtream media base discovery, VOD/series details and direct_source fallback remain active":
        'server_info' in xtream and 'get_vod_info' in xtream and 'get_series_info' in xtream
        and 'direct_source' in xtream and 'XtreamMediaLocationPolicy.resolve' in xtream,
    "VOD extension and provider stream ID are selected from authoritative detail fields":
        'firstNonBlank' in media_policy and 'movie_data' in xtream and 'container_extension' in xtream
        and 'episodeInfo?.optString("container_extension")' in xtream,
    "redirect handler follows bounded cross-host media redirects and prevents loops/downgrades":
        'MAX_CONTENT_REDIRECTS = 8' in network and 'visited.add' in network
        and 'isAllowedSchemeTransition' in network and 'redirectHops > MAX_CONTENT_REDIRECTS' in network,
    "cross-origin redirect preserves UA, identity encoding, ICY metadata and Range but strips secrets":
        all(h in network for h in ('"user-agent"','"accept-encoding"','"icy-metadata"','"range"','"if-range"'))
        and all(h in redirect_policy for h in ('"user-agent"','"accept-encoding"','"icy-metadata"','"range"','"if-range"'))
        and 'Do not forward credentials, cookies, origin or referrer' in network,
    "offline downloader probes the provider URL and starts the actual transfer from that same URL":
        'Network.inspectDownloadStream(\n                        parsed.url' in worker
        and 'Network.downloadToFile(\n                            parsed.url, requestHeaders' in worker
        and 'Network.downloadToFile(\n                        probe.finalUrl' not in worker,
    "download worker routes verified M3U companion API rows without rewriting direct M3U URLs":
        'XtreamM3uApiCapability.providerSource(applicationContext, source)' in worker
        and 'item.url.isBlank()' in worker and 'CatalogRepository(db).resolve(source, item)' in worker,
    "progressive downloader recognizes the captured Matroska media type and emits MKV":
        '"video/x-matroska" -> "mkv"' in network,
    "206 resume validates byte start, end, total and returned body length":
        'Content-Range' in network and 'isUsableRangeWindow' in network
        and 'responseBodyLength == declaredRangeBytes' in resume_policy,
    "resume uses an overlap when the CDN has no stable entity validator":
        'DEFAULT_OVERLAP_BYTES = 64 * 1024L' in resume_policy
        and 'overlapMatches' in resume_policy and 'Range' in network and 'If-Range' in network,
    "large VOD file cap and full-length completion checks remain enforced":
        '20L * 1024L * 1024L * 1024L' in network
        and 'finalDeclaredTotal > 0L && finalBytes < finalDeclaredTotal' in network,
    "Xtream deterministic 404 refresh retries only after provider-issued URL changes":
        'refreshMediaLocation(item, forceServerRefresh = true)' in worker
        and 'shouldRetryXtream(originalProbeUrl, parsed.url)' in worker,
    "downloads use AUREA identity by default and preserve per-source or user-selected overrides":
        'DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)' in worker
        and 'requestHeaders["Accept-Encoding"] = "identity"' in worker
        and 'DEFAULT_AUREA_USER_AGENT = \"AUREA IPTV Player\"' in ua_policy
        and 'TiviMate/5.3.3' not in ua_policy and 'applyXtreamMediaCompatibilityHeaders' not in ua_policy,
    "Stalker provider implementation is retained and remains guarded by existing regression tests":
        'StalkerProvider' in app("provider/SourceMediaResolver.kt")
        and 'run-stalker-captured-wire-tests.sh' in project(".github/workflows/android-phone-build.yml")
        and 'StalkerProvider.forget(source.id)' in source_resolver,
    "Gradle wrapper, launcher and current release identity are complete":
        (ROOT / 'gradlew.bat').is_file() and (ROOT / 'gradle/wrapper/gradle-wrapper.jar').is_file()
        and 'versionName = "0.10.86"' in project('app/build.gradle.kts')
        and 'versionCode = 181' in project('app/build.gradle.kts'),
}

failed = []
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
    if not ok:
        failed.append(label)
if failed:
    raise SystemExit("Reference-capture / M3U-Xtream VOD regression failed:\n- " + "\n- ".join(failed))
print(f"PASS: {len(checks)}/{len(checks)} reference-capture-derived provider and VOD download contracts")
