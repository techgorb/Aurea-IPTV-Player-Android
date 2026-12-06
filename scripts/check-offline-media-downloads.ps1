$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
$problems = [System.Collections.Generic.List[string]]::new()
function ReadApp([string]$relative) { Get-Content -LiteralPath (Join-Path $src $relative) -Raw }
$gradle = Get-Content -LiteralPath (Join-Path $root 'app\build.gradle.kts') -Raw
$coreMedia3 = [regex]::Match($gradle, 'implementation\s*\(\s*"androidx\.media3:media3-exoplayer:([^" ]+)"\s*\)')
if (-not $coreMedia3.Success) {
    $problems.Add('Required Media3 core dependency is missing: androidx.media3:media3-exoplayer')
    $media3Version = ''
} else {
    $media3Version = $coreMedia3.Groups[1].Value
}
foreach ($module in @('media3-exoplayer-hls', 'media3-exoplayer-dash', 'media3-exoplayer-smoothstreaming', 'media3-exoplayer-rtsp', 'media3-datasource-okhttp', 'media3-database', 'media3-common', 'media3-datasource', 'media3-extractor', 'media3-ui')) {
    if ($media3Version) {
        # Format the coordinate instead of interpolating a variable immediately before a colon.
        # This avoids PowerShell's scoped-variable parsing around `$module:`.
        $coordinate = 'androidx.media3:{0}:{1}' -f $module, $media3Version
        $dependencyPattern = 'implementation\s*\(\s*"' + [regex]::Escape($coordinate) + '"\s*\)'
        if ($gradle -notmatch $dependencyPattern) {
            $problems.Add("Required, aligned Media3 module is missing or version-mismatched: $coordinate")
        }
    }
}
$worker = ReadApp 'data\OfflineDownloadWorker.kt'
$downloadAgentPolicy = ReadApp 'data\DownloadUserAgentPolicy.kt'
$segmented = ReadApp 'data\SegmentedMediaDownloader.kt'
$download = ReadApp 'data\SegmentedMediaDownloader.kt'
$cache = ReadApp 'data\OfflineMediaCache.kt'
$store = ReadApp 'data\OfflineContentStore.kt'
$manager = ReadApp 'data\OfflineDownloadManager.kt'
$player = ReadApp 'provider\IptvPlaybackFactory.kt'
$mobilePlayer = ReadApp 'ui\MobilePlayerActivity.kt'
$log = ReadApp 'data\DownloadDebugLog.kt'
$network = ReadApp 'provider\Network.kt'
$sourceResolver = ReadApp 'provider\SourceMediaResolver.kt'
$refreshPolicy = ReadApp 'provider\ProviderRefreshRetryPolicy.kt'

# Provider-specific resolution ends before one common format-aware download pipeline.
if ($worker -notmatch 'CatalogRepository\(db\)\.resolve\(source, item\)' -or $worker -notmatch 'Network\.inspectDownloadStream' -or $worker -notmatch 'SegmentedMediaDownloader\.plan') { $problems.Add('All source types must resolve through the shared provider resolver and inspect the real media response before selecting a downloader.') }
if ($worker -notmatch 'SegmentedMediaDownloader\.download' -or $worker -notmatch 'canFallbackToMedia3') { $problems.Add('Media3 segmented download and progressive transport fallback are not both wired into the worker.') }
if ($worker -match 'when\s*\(source\.type\).*?download') { $problems.Add('Download formats must not be split into incompatible per-provider implementations.') }
# A verified get.php companion is an Xtream API download even though its saved
# SourceType remains M3U. Assert the capability flag, not SourceType.XTREAM.
if ($worker -notmatch 'download_user_agent_\$\{source\.id\}' -or
    $worker -notmatch 'val usesXtreamApi = xtreamSource != null' -or
    $worker -notmatch 'DownloadUserAgentPolicy\.select' -or
    $worker -notmatch 'DownloadUserAgentPolicy\.apply\(requestHeaders, downloadProfile\)' -or
    $worker -notmatch 'IptvRequestProfiles\.aureaUserAgent' -or
    $downloadAgentPolicy -notmatch 'DEFAULT_AUREA_USER_AGENT = "AUREA IPTV Player"' -or
    $downloadAgentPolicy -notmatch 'else -> Selection\(safeDefault, "app_default"\)' -or
    $downloadAgentPolicy -match 'TiviMate/5\.3\.3|VLC/3\.0\.20 LibVLC') {
    $problems.Add('Downloads must use AUREA identity for all provider families by default, while preserving explicit source/playlist, Match Player and Custom User-Agent overrides; they must not impersonate reference apps.')
}
if ($worker -notmatch 'requestHeaders\["Accept-Encoding"\] = "identity"') { $problems.Add('Progressive downloads must request identity encoding for stable byte totals and Range offsets.') }
if ($worker -notmatch 'Network\.downloadToFile\(\s*parsed\.url, requestHeaders') { $problems.Add('Progressive downloads must request the original provider media URL so AUREA follows the provider-to-CDN redirect itself.') }
if ($worker -match 'Network\.downloadToFile\(\s*probe\.finalUrl, probe\.effectiveHeaders') { $problems.Add('Progressive downloads must not bypass the provider redirect by downloading the probed CDN URL directly.') }
# Validate the actual allowlists used by the manual redirect handler and Media3 segment resolver.
# Keep the assertions in sync with the real ordered header sets; substring adjacency is not policy.
$networkRedirectSafe = $network -match '"user-agent", "accept", "accept-language", "x-user-agent",\s+"accept-encoding", "icy-metadata", "range", "if-range"' -and
    $network -match 'return headers\.filterKeys \{ it\.lowercase\(\) in safe \}' -and
    $network -match 'Do not forward credentials, cookies, origin or referrer'
$segmentRedirectSafe = $segmented -match 'safeCrossOriginHeaders = setOf\(' -and
    $segmented -match '"user-agent", "x-user-agent", "accept", "accept-language",\s+"if-range", "accept-encoding", "range", "icy-metadata"' -and
    $segmented -match 'request\.headers\.names\(\)\.filterNot \{ it\.lowercase\(\) in safeCrossOriginHeaders \}'
if (-not $networkRedirectSafe -or -not $segmentRedirectSafe) { $problems.Add('Cross-origin redirects must use explicit safe transport-header allowlists and strip authorization, cookies, origin, referrer and other credentials.') }

$download404Refresh = $worker -match 'xtreamProvider\.refreshMediaLocation\(item, forceServerRefresh = true\)' -and
    $worker -match 'XTREAM_DOWNLOAD_LOCATION_REFRESHED' -and
    $worker -match 'xtreamProvider\.playbackUrl\(item, location\)' -and
    $worker -match 'immediateRetry=true' -and
    $worker -match 'val originalProbeUrl = parsed\.url' -and
    $worker -match 'shouldRetryXtream\(originalProbeUrl, parsed\.url\)' -and
    $worker -match 'if \(!retryAllowed\)' -and
    $refreshPolicy -match 'shouldRetryXtream' -and
    $worker -match 'db\.putMedia\(listOf\(refreshed\)\)' -and
    $worker -match 'db\.mediaById\(sourceId, kind, itemUid\)' -and
    $worker -match 'DownloadUserAgentPolicy\.apply\(requestHeaders, downloadProfile\)' -and
    $worker -notmatch 'runCatching \{\s*db\.putMedia\(listOf\(refreshed\)\)' -and
    ([regex]::Matches($worker, 'refreshMediaLocation\(item(?:,\s*forceServerRefresh\s*=\s*true)?\)')).Count -eq 1
if (-not $download404Refresh) {
    $problems.Add('An Xtream VOD/episode 404 must perform exactly one detail lookup, persist and verify changed media metadata, retry only after the authoritative media URL changes, and reapply the selected download User-Agent.')
}

$stalker404Refresh = $worker -match 'source\.type == SourceType\.STALKER' -and
    $worker -match 'SourceMediaResolver\.resolve\(applicationContext, source, item, forceProviderRefresh = true\)' -and
    $worker -match 'STALKER_DOWNLOAD_LINK_REFRESHED' -and
    $worker -match 'val originalProbeUrl = parsed\.url' -and
    $worker -match 'shouldRetryStalker\(originalProbeUrl, parsed\.url, originalProbeHeaders, parsed\.headers\)' -and
    $refreshPolicy -match 'shouldRetryStalker' -and
    $worker -match 'DownloadUserAgentPolicy\.apply\(requestHeaders, downloadProfile\)' -and
    $sourceResolver -match 'if \(forceProviderRefresh\) StalkerProvider\.forget\(source\.id\)'
if (-not $stalker404Refresh) {
    $problems.Add('A Stalker VOD 401/403/404 must discard the stale portal session, request a new MAG media link, retry only when the link or authorization headers change, and retain the selected download User-Agent.')
}
foreach ($format in @('HLS', 'DASH', 'SMOOTH_STREAMING', 'PROGRESSIVE')) {
    if ($download -notmatch "OfflineStreamFormat\.$format") { $problems.Add("Media format classification is missing $format") }
}
foreach ($token in @('DefaultDownloaderFactory', 'DownloadRequest.Builder', 'Downloader.ProgressListener', 'CacheDataSource.Factory', 'setCacheKeyFactory', 'setHttpRequestHeaders', 'OkHttpDataSource.Factory')) {
    if ($download -notmatch [regex]::Escape($token)) { $problems.Add("Media3 offline downloader is missing required operation: $token") }
}
if ($download -notmatch 'rejectUnsupportedHlsProtection' -or $download -notmatch 'CONTENTPROTECTION' -or $download -notmatch 'live/dynamic presentation') { $problems.Add('Adaptive downloader must refuse detected DRM and non-finite live/DASH presentations rather than bypass protection.') }
if ($download -notmatch 'validateFiniteHlsVod' -or $download -notmatch 'HlsPlaylistParser' -or $download -notmatch 'mediaPlaylistUrls' -or $download -notmatch 'hasEndTag' -or $download -notmatch 'sessionKeyDrmInitData\.isNotEmpty') { $problems.Add('HLS master playlists must validate all child playlists and refuse session-key DRM before downloading.') }
if ($download -notmatch 'mimeSaysHls = mime\.contains' -or $download -notmatch 'validateFiniteDashVod' -or $download -notmatch 'validateFiniteSmoothVod' -or $download -notmatch 'loadManifestText') { $problems.Add('HLS MIME classification and full bounded DASH/SmoothStreaming manifest validation are required.') }
if ($download -notmatch 'isAllowedScheme\(requestUrl\.scheme, allowInsecureHttp\)' -or $download -notmatch 'isAllowedScheme\(uri\.scheme, allowInsecureHttp\)' -or $download -notmatch 'safeCrossOriginHeaders' -or $segmented -notmatch 'safeCrossOriginHeaders' -or $segmented -notmatch 'request\.headers\.names\(\)\.filterNot') { $problems.Add('Every manifest/segment URL must obey the source scheme policy and cross-origin credential/header filter.') }
if ($download -notmatch 'followRedirects && allowInsecureHttp') { $problems.Add('HTTPS-to-HTTP redirects must require both redirect permission and explicit insecure-HTTP approval.') }
if ($download -notmatch 'MAX_DOWNLOAD_BYTES' -or $download -notmatch 'sizeExceeded') { $problems.Add('Adaptive downloads must enforce the 20 GB limit, including previously cached bytes.') }
if ($download -notmatch 'invokeOnCompletion' -or $download -notmatch 'downloaderRef\.get\(\)\?\.cancel\(\)') { $problems.Add('Cancelling a worker must stop the active Media3 downloader while preserving cache data for resume.') }
if ($download -notmatch 'cache\.keys' -or $download -notmatch 'cache\.getCachedSpans') { $problems.Add('Adaptive downloads must measure and retain persistent cached segments.') }

if ($cache -notmatch 'SimpleCache' -or $cache -notmatch 'NoOpCacheEvictor' -or $cache -notmatch 'StandaloneDatabaseProvider') { $problems.Add('Offline media must use a persistent non-evicting cache with a Media3 database provider.') }
if ($cache -notmatch 'sha256\(identity\)' -or $cache -match 'return\s+dataSpec\.uri\.toString\(\)') { $problems.Add('Media cache keys must be namespaced and hashed; signed URLs must not be indexed in clear text.') }
if ($store -notmatch 'storageKind == "CACHE"' -or $store -notmatch 'encryptedPlaybackInfo') { $problems.Add('Offline cache records and encrypted manifest playback metadata must be persisted.') }
if ($download -notmatch 'CredentialVault\.encrypt' -or $download -notmatch 'CredentialVault\.decrypt') { $problems.Add('Adaptive playback manifest URLs/headers must be encrypted at rest and decrypted only for local playback.') }
if ($store -notmatch 'OfflineMediaCache\.remove') { $problems.Add('Removing an offline item must remove its cached resources.') }
if ($player -notmatch 'PlaceholderDataSource\.FACTORY' -or $player -notmatch 'setUpstreamDataSourceFactory\(PlaceholderDataSource\.FACTORY\)') { $problems.Add('Offline playback must be cache-only and must fail closed on cache misses.') }
if ($mobilePlayer -notmatch 'SegmentedMediaDownloader\.decryptPlaybackInfo' -or $mobilePlayer -notmatch 'offlineCacheId') { $problems.Add('Mobile playback must decrypt saved adaptive stream metadata and route through the offline cache.') }
if ($manager -notmatch 'stableCacheId' -or $manager -notmatch 'fun pause' -or $manager -notmatch 'fun resume' -or $manager -notmatch 'fun cancel') { $problems.Add('Pause/resume/cancel must preserve or remove the stable cache identity appropriately.') }
if ($worker -notmatch 'PROGRESSIVE_FALLBACK' -or $worker -notmatch 'progressive_media3_fallback') { $problems.Add('Progressive streams must automatically fall back from direct Range file transfer to Media3 cache download on recoverable errors.') }
if ($worker -notmatch 'HTTP 401' -or $worker -notmatch 'HTTP 403' -or $worker -notmatch '20 GB') { $problems.Add('Fallback must not override authentication, forbidden, not-found or size-limit failures.') }
if ($worker -notmatch 'DOWNLOAD_FORMAT_DETECTED' -or $worker -notmatch 'DOWNLOAD_SUCCEEDED' -or $log -notmatch 'URL REDACTED') { $problems.Add('Download diagnostics must report format/result while redacting signed URLs and credentials.') }
if ($network -notmatch 'val path = response\.request\.url\.encodedPath\.lowercase\(\)') { $problems.Add('Progressive file extension detection must use the post-redirect response path.') }
if ($gradle -notmatch 'versionCode\s*=\s*181' -or $gradle -notmatch 'versionName\s*=\s*"0\.10\.86"') { $problems.Add('Offline-media candidate must be version 0.10.86 / code 181.') }

if ($problems.Count) {
    Write-Host 'OFFLINE MEDIA DOWNLOAD PREFLIGHT FAILED:' -ForegroundColor Red
    $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'PASS: shared all-source format detection, Media3 progressive/HLS/DASH/SmoothStreaming download, direct-to-Media3 progressive fallback, encrypted cache playback, resume/pause/cancel, source headers/User-Agent, redirect policy, DRM refusal and diagnostics contracts.' -ForegroundColor Green
