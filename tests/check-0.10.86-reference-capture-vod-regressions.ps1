$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
function ReadApp([string]$relative) { [System.IO.File]::ReadAllText((Join-Path $src $relative), [System.Text.Encoding]::UTF8) }
function ReadProject([string]$relative) { [System.IO.File]::ReadAllText((Join-Path $root $relative), [System.Text.Encoding]::UTF8) }
$catalog = ReadApp 'data\CatalogRepository.kt'
$companion = ReadApp 'provider\XtreamM3uCompanion.kt'
$capability = ReadApp 'provider\XtreamM3uApiCapability.kt'
$profiles = ReadApp 'provider\IptvRequestProfiles.kt'
$xtream = ReadApp 'provider\XtreamProvider.kt'
$network = ReadApp 'provider\Network.kt'
$redirectPolicy = ReadApp 'provider\ProviderMediaRedirectPolicy.kt'
$worker = ReadApp 'data\OfflineDownloadWorker.kt'
$resume = ReadApp 'provider\ProgressiveResumePolicy.kt'
$resumeTests = ReadProject 'tests\ProgressiveResumePolicyTest.kt'
$gradle = ReadProject 'app\build.gradle.kts'
$workflow = ReadProject '.github\workflows\android-phone-build.yml'
$problems = [System.Collections.Generic.List[string]]::new()
function Require([string]$name, [bool]$ok) { if ($ok) { Write-Host "PASS: $name" } else { $problems.Add($name) } }

Require 'get.php M3U account optionally uses player_api but preserves M3U source identity' ($companion -match 'equals\("get.php", ignoreCase = true\)' -and $companion -match 'type = SourceType.XTREAM')
Require 'Credentialed get.php sources require Xtream API auth and do not silently import the full playlist' ($catalog -match 'val useM3uXtreamApi = m3uXtreamSource != null' -and $catalog -match 'XtreamProvider\(m3uXtreamSource\)\.authenticate' -and $catalog -match 'The full M3U playlist was not imported' -and $catalog -notmatch 'importing the direct M3U playlist' -and $catalog -match 'M3uProvider\.import\(source, emitBatch\)')
Require 'Incomplete selected Xtream scan aborts staging, retains the previous library and does not fall back' ($catalog -match 'provider did not return a complete selected catalogue' -and $catalog -match 'db\.abortScan\(session\)' -and $catalog -match 'db\.commitScan\(session,source\.id,kinds\)' -and $catalog -notmatch 'retrying with the direct M3U playlist')
Require 'Plain M3U import remains available only for sources without a credentialed get.php companion' ($catalog -match 'val scanSource = m3uXtreamSource \?: source' -and $catalog -match 'when\(scanSource\.type\)' -and $catalog -match 'SourceType\.M3U -> importM3uPlaylist\(\)')
Require 'AUREA identifies itself and uses identity encoding for media byte ranges' ($profiles -match 'AUREA IPTV Player' -and $profiles -match 'aureaUserAgent' -and $profiles -match 'Accept-Encoding' -and $profiles -notmatch 'TiviMate/5\.3\.3' -and $profiles -notmatch 'Icy-MetaData')
Require 'all provider types use AUREA identity unless source or user settings override it' ((ReadApp 'data\DownloadUserAgentPolicy.kt') -match 'DEFAULT_AUREA_USER_AGENT = "AUREA IPTV Player"' -and $worker -match 'DownloadUserAgentPolicy.select' -and $worker -match 'IptvRequestProfiles.aureaUserAgent')
Require 'Xtream server_info, VOD details, series details and direct_source remain supported' ($xtream -match 'server_info' -and $xtream -match 'get_vod_info' -and $xtream -match 'get_series_info' -and $xtream -match 'direct_source')
Require 'Media redirects preserve safe range/identity headers and enforce loop/hop policy' ($network -match 'MAX_CONTENT_REDIRECTS = 8' -and $network -match 'visited\.add' -and $network -match '"icy-metadata", "range", "if-range"' -and $redirectPolicy -match 'headersForRedirect')
Require 'Offline VOD transfer starts from provider URL and follows redirect itself' ($worker -match 'Network\.downloadToFile\(\s*parsed\.url, requestHeaders' -and $worker -notmatch 'Network\.downloadToFile\(\s*probe\.finalUrl')
Require 'Large VOD Matroska response is stored with MKV extension' ($network -match '"video/x-matroska"\s*->\s*"mkv"')
Require 'Range response validates Content-Range, requested offset, end, total and body length' ($network -match 'isUsableRangeWindow' -and $network -match 'isExpectedRangeStart\(resumePlan, rangeStart\)' -and $resume -match 'responseBodyLength < 0L \|\| responseBodyLength == declaredRangeBytes' -and $resumeTests -match 'isUsableRangeWindow' -and $resumeTests -match '64 \* 1024')
Require 'Xtream VOD refresh never retries same URL' ($worker -match 'refreshMediaLocation\(item, forceServerRefresh = true\)' -and $worker -match 'shouldRetryXtream\(originalProbeUrl, parsed\.url\)')
Require 'Stalker remains separately routed and its captured-wire regression remains in CI' ((ReadApp 'provider\SourceMediaResolver.kt') -match 'SourceType\.STALKER' -and $workflow -match 'run-stalker-captured-wire-tests\.sh')
Require 'Gradle wrapper JAR and version 0.10.86 / 181 are present' ((Test-Path (Join-Path $root 'gradle\wrapper\gradle-wrapper.jar')) -and $gradle -match 'versionName\s*=\s*"0\.10\.86"' -and $gradle -match 'versionCode\s*=\s*181')
if ($problems.Count -gt 0) { Write-Host 'REFERENCE-CAPTURE / VOD PREFLIGHT FAILED:' -ForegroundColor Red; $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }; exit 1 }
Write-Host 'PASS: 14 reference-capture, M3U/Xtream compatibility and VOD download guards.' -ForegroundColor Green
