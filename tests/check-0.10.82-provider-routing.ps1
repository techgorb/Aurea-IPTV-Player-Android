$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
function ReadApp([string]$relative) { [System.IO.File]::ReadAllText((Join-Path $src $relative), [System.Text.Encoding]::UTF8) }
function ReadProject([string]$relative) { [System.IO.File]::ReadAllText((Join-Path $root $relative), [System.Text.Encoding]::UTF8) }
$problems = [System.Collections.Generic.List[string]]::new()
function Require([string]$name, [bool]$ok) { if (-not $ok) { $problems.Add($name) } else { Write-Host "PASS: $name" } }

$models = ReadApp 'data\Models.kt'
$resolver = ReadApp 'provider\SourceMediaResolver.kt'
$refreshPolicy = ReadApp 'provider\ProviderRefreshRetryPolicy.kt'
$capability = ReadApp 'provider\XtreamM3uApiCapability.kt'
$companion = ReadApp 'provider\XtreamM3uCompanion.kt'
$xtream = ReadApp 'provider\XtreamProvider.kt'
$xtreamPolicy = ReadApp 'provider\XtreamVodExtensionPolicy.kt'
$playlist = ReadApp 'provider\PlaylistUrls.kt'
$stalker = ReadApp 'provider\StalkerProvider.kt'
$stalkerPolicy = ReadApp 'provider\StalkerMediaRequestPolicy.kt'
$worker = ReadApp 'data\OfflineDownloadWorker.kt'
$network = ReadApp 'provider\Network.kt'
$redirectPolicy = ReadApp 'provider\ProviderMediaRedirectPolicy.kt'
$redirectInterceptor = ReadApp 'provider\ProviderMediaRedirectInterceptor.kt'
$segmented = ReadApp 'data\SegmentedMediaDownloader.kt'
$backendPolicy = ReadApp 'provider\PlaybackBackendPolicy.kt'
$basicAuth = ReadApp 'provider\ProviderBasicAuthPolicy.kt'
$mobilePlayer = ReadApp 'ui\MobilePlayerActivity.kt'
$catalog = ReadApp 'data\CatalogRepository.kt'
$castReceiver = ReadProject 'cast-receiver\receiver.js'
$workflow = ReadProject '.github\workflows\android-phone-build.yml'

Require 'M3U, Xtream and Stalker remain distinct supported source types' ($models -match 'enum class SourceType\s*\{\s*M3U,\s*XTREAM,\s*STALKER')
Require 'One shared URL resolver has an independent branch for each source type' ($resolver -match 'SourceType\.M3U' -and $resolver -match 'SourceType\.XTREAM' -and $resolver -match 'SourceType\.STALKER')
Require 'A real M3U item URL stays authoritative before optional Xtream companion lookup' ($resolver.IndexOf('if (item.url.isNotBlank()) item.url') -ge 0 -and $resolver.IndexOf('if (item.url.isNotBlank()) item.url') -lt $resolver.IndexOf('XtreamM3uApiCapability.resolvePlaybackUrl'))
Require 'M3U companion authentication is verified before API-only rows use Xtream' ($capability -match 'setApiEnabled' -and $capability -match 'XtreamM3uCompanion\.asXtreamSource' -and $capability -match 'api_enabled_')
Require 'Xtream resolves server_info, VOD details, series details and direct_source' ($xtream -match 'mediaServerBase' -and $xtream -match 'get_vod_info' -and $xtream -match 'get_series_info' -and $xtream -match 'direct_source')
Require 'Xtream media URLs validate host/protocol/port and path segments' ($xtreamPolicy -match 'httpsPortValue' -and $xtreamPolicy -match 'https_port' -and $xtreamPolicy -match 'normalizeStreamId' -and $xtreamPolicy -match 'rawUserInfo')
Require 'M3U parser supports signed links and common header suffixes' ($playlist -match 'user-agent' -and $playlist -match 'x-user-agent' -and $playlist -match 'referer' -and $playlist -match 'cookie' -and $playlist -match 'authorization')
Require 'Stalker VOD/live media requests carry MAG-compatible User-Agent and X-User-Agent' ($stalker -match 'StalkerMediaRequestPolicy\.apply' -and $stalkerPolicy -match 'DEFAULT_X_USER_AGENT')
$stalkerPolicyCode = [regex]::Replace($stalkerPolicy, '(?s)/\*.*?\*/', '')
$stalkerPolicyCode = [regex]::Replace($stalkerPolicyCode, '(?m)//.*$', '')
Require 'Stalker portal cookies and bearer tokens are not copied into media headers' ($stalkerPolicyCode -notmatch '(?i)\b(cookie|authorization)\b' -and $stalkerPolicy -match 'fun apply\(rawUrl: String, userAgent: String')
Require 'Downloads share the catalogue resolver and preserve direct M3U URLs' ($worker -match 'CatalogRepository\(db\)\.resolve\(source, item\)' -and $worker -match 'source\.type == SourceType\.M3U && usesXtreamApi && item\.url\.isBlank\(\)')
Require 'Xtream VOD recovery refreshes authoritative location and retries only when its URL changes' ($worker -match 'refreshMediaLocation\(item, forceServerRefresh = true\)' -and $worker -match 'shouldRetryXtream\(originalProbeUrl, parsed\.url\)' -and $refreshPolicy -match 'shouldRetryXtream')
Require 'Stalker VOD recovery allows a changed link or rotated MAG request headers only' ($worker -match 'shouldRetryStalker\(originalProbeUrl, parsed\.url, originalProbeHeaders, parsed\.headers\)' -and $refreshPolicy -match 'shouldRetryStalker' -and $resolver -match 'StalkerProvider\.forget\(source\.id\)')
Require 'Stalker VOD download recovery clears session and requests a fresh portal-issued link' ($worker -match 'source\.type == SourceType\.STALKER' -and $worker -match 'forceProviderRefresh = true' -and $worker -match 'STALKER_DOWNLOAD_LINK_REFRESHED')
Require 'Progressive, HLS, DASH and SmoothStreaming downloads remain supported' ($worker -match 'SegmentedMediaDownloader\.plan' -and $worker -match 'SMOOTH_STREAMING' -and $worker -match 'HLS' -and $worker -match 'DASH')
Require 'Provider redirect helper converts URL user-info to Basic auth and removes it from URLs' ($network -match 'ProviderBasicAuthPolicy\.authorizationHeader' -and $network -match 'username\(""\)\.password\(""\)' -and $basicAuth -match 'Base64\.getEncoder\(\)')
Require 'Media playback redirects use explicit bounded OkHttp redirect policy' ($redirectInterceptor -match 'maxRedirects' -and $redirectInterceptor -match 'visited' -and $redirectInterceptor -match 'headersForRedirect' -and $redirectInterceptor -match 'isAllowedTransition')
Require 'Cross-origin redirects strip Authorization/Cookie/Origin/Referer' ($redirectPolicy -match 'headersForRedirect' -and $redirectPolicy -match 'crossOriginSafeHeaders' -and $redirectPolicy -match 'sameOrigin')
Require 'Adaptive download CDN hops preserve User-Agent, X-User-Agent and Range controls' ($segmented -match '"user-agent", "x-user-agent"' -and $segmented -match '"range"' -and $segmented -match '"if-range"' -and $segmented -notmatch 'it\.equals\("User-Agent", true\)')
Require 'URL Basic-auth streams stay on header-aware Media3 path' ($backendPolicy -match 'rawUserInfo' -and $backendPolicy -match 'return false')
Require 'Major player and catalogue paths use the shared source resolver' ($mobilePlayer -match 'SourceMediaResolver\.resolve' -and $catalog -match 'SourceMediaResolver\.resolve')
Require 'TV Cast receiver performs its own Xtream server and VOD detail lookup' ($castReceiver -match 'server_info' -and $castReceiver -match 'get_vod_info' -and $castReceiver -match 'direct_source')
Require 'Cross-source regression checks are wired into CI and the Windows build gate' ($workflow -match 'check-0\.10\.82-provider-routing\.py' -and (Test-Path -LiteralPath (Join-Path $PSScriptRoot 'check-0.10.82-provider-routing.py')))

$gradle = ReadProject 'app\build.gradle.kts'
Require 'Release identity matches 0.10.86 / version code 181' ($gradle -match 'versionName\s*=\s*"0\.10\.86"' -and $gradle -match 'versionCode\s*=\s*181')
if ($problems.Count -gt 0) {
    Write-Host 'MULTI-SOURCE PROVIDER PREFLIGHT FAILED:' -ForegroundColor Red
    $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'PASS: 22 multi-source routing, authentication, redirect, adaptive-download and release-identity guards.' -ForegroundColor Green
