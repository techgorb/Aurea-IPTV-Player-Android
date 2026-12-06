$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
function ReadApp([string]$relative) { [System.IO.File]::ReadAllText((Join-Path $src $relative), [System.Text.Encoding]::UTF8) }
function ReadProject([string]$relative) { [System.IO.File]::ReadAllText((Join-Path $root $relative), [System.Text.Encoding]::UTF8) }
$recovery = ReadApp 'ui\PlaybackRecoveryManager.kt'
$resolver = ReadApp 'provider\SourceMediaResolver.kt'
$worker = ReadApp 'data\OfflineDownloadWorker.kt'
$xtream = ReadApp 'provider\XtreamProvider.kt'
$capability = ReadApp 'provider\XtreamM3uApiCapability.kt'
$retryPolicy = ReadApp 'provider\ProviderRefreshRetryPolicy.kt'
$downloadLog = ReadApp 'data\DownloadDebugLog.kt'
$diagnostics = ReadApp 'ui\PlaybackDiagnostics.kt'
$gradle = ReadProject 'app\build.gradle.kts'
$workflow = ReadProject '.github\workflows\android-phone-build.yml'
$batch = ReadProject 'BUILD-IPTV-PLAYER-WINDOWS.bat'
$problems = [System.Collections.Generic.List[string]]::new()
function Require([string]$name, [bool]$ok) { if ($ok) { Write-Host "PASS: $name" } else { $problems.Add($name) } }

Require 'Xtream playback only recovers native or verified API-companion rows' ($recovery -match 'usesXtreamMediaRoute' -and $recovery -match 'state.item.url.isBlank\(\)' -and $recovery -match 'XtreamM3uApiCapability.providerSource')
Require 'Xtream 404 playback fetches authoritative VOD/episode detail once per recovery window' ($recovery -match 'state.xtreamExtensionRefreshAttempted' -and $recovery -match 'refreshMediaLocation\(state.item, forceServerRefresh = true\)' -and $recovery -match 'playbackUrl\(state.item, location\)')
Require 'Xtream playback refuses same-URL retry' ($recovery -match 'freshUrl.isBlank\(\) \|\| freshUrl == state.url')
Require 'Xtream movie and series use authoritative detail endpoints and IDs/extensions' ($xtream -match 'get_vod_info' -and $xtream -match 'get_series_info' -and $xtream -match 'movie\?\.opt\("stream_id"\)' -and $xtream -match 'movie\?\.optString\("container_extension"\)' -and $xtream -match 'episodeInfo\?\.optString\("container_extension"\)')
Require 'Xtream download retries only when authoritative provider location changes URL' ($worker -match 'refreshMediaLocation\(item, forceServerRefresh = true\)' -and $worker -match 'shouldRetryXtream\(originalProbeUrl, parsed\.url\)' -and $retryPolicy -match 'shouldRetryXtream' -and $worker -match 'if \(!retryAllowed\)')
Require 'Stalker 401/403 invalidates the shared session before obtaining a new link' ($recovery -match 'forcePortalHandshake = rejected' -and $resolver -match 'if \(forceProviderRefresh\) StalkerProvider\.forget\(source.id\)' -and $resolver -match 'StalkerProvider\.shared\(source\)')
Require 'Stalker fresh link resolution covers Live and VOD/Series' ($resolver -match 'provider\.playUrl\(item\)' -and $resolver -match 'provider\.vodPlayUrl\(item\)')
Require 'Stalker download retries only after a new link or rotated MAG request headers' ($worker -match 'shouldRetryStalker\(originalProbeUrl, parsed\.url, originalProbeHeaders, parsed\.headers\)' -and $retryPolicy -match 'shouldRetryStalker')
Require 'Deterministic HTTP 404 is excluded from WorkManager retry' ($worker -match 'message\.contains\("HTTP 404", true\)' -and $worker -match 'status in setOf\(408, 416, 425, 429, 500, 502, 503, 504, 509\)')
Require 'Playback/download diagnostics do not expose URLs or credentials' ($downloadLog -match 'redact\(event\)' -and $downloadLog -match 'redact\(details\)' -and $downloadLog -match 'username\|password\|token' -and $diagnostics -match 'Never records URLs, headers or provider credentials' -and $diagnostics -notmatch 'state\.url|source\.username|source\.password|source\.server')
Require 'New recovery contract runs in CI and the 12-stage Windows build' ($workflow -match 'check-0\.10\.84-provider-refresh-recovery\.py' -and $batch -match 'check-0\.10\.84-provider-refresh-recovery\.ps1')
Require 'Release identity is 0.10.86 / code 181' ($gradle -match 'versionName\s*=\s*"0\.10\.86"' -and $gradle -match 'versionCode\s*=\s*181')

if ($problems.Count -gt 0) { Write-Host 'PROVIDER REFRESH RECOVERY PREFLIGHT FAILED:' -ForegroundColor Red; $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }; exit 1 }
Write-Host 'PASS: 12 provider-specific recovery and release-identity guards.' -ForegroundColor Green
