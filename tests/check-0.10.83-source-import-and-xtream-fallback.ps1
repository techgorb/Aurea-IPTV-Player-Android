$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
$mobileSource = [System.IO.File]::ReadAllText((Join-Path $src 'ui\MobileSourceActivity.kt'), [System.Text.Encoding]::UTF8)
$xtream = [System.IO.File]::ReadAllText((Join-Path $src 'provider\XtreamProvider.kt'), [System.Text.Encoding]::UTF8)
$policy = [System.IO.File]::ReadAllText((Join-Path $src 'provider\XtreamVodExtensionPolicy.kt'), [System.Text.Encoding]::UTF8)
$resolver = [System.IO.File]::ReadAllText((Join-Path $src 'provider\SourceMediaResolver.kt'), [System.Text.Encoding]::UTF8)
$catalog = [System.IO.File]::ReadAllText((Join-Path $src 'data\CatalogRepository.kt'), [System.Text.Encoding]::UTF8)
$gradle = [System.IO.File]::ReadAllText((Join-Path $root 'app\build.gradle.kts'), [System.Text.Encoding]::UTF8)
$workflow = [System.IO.File]::ReadAllText((Join-Path $root '.github\workflows\android-phone-build.yml'), [System.Text.Encoding]::UTF8)
$problems = [System.Collections.Generic.List[string]]::new()
function Require([string]$name, [bool]$ok) { if ($ok) { Write-Host "PASS: $name" } else { $problems.Add($name) } }

Require 'New sources are enabled and added to browser selection' ($mobileSource -match 'private suspend fun activateNewSource\(sourceId: Long\)' -and $mobileSource -match 'SourceSelection\.setEnabled\(this@MobileSourceActivity, savedSources, sourceId, true\)' -and $mobileSource -match 'if \(isNewSource\) activateNewSource\(id\)')
Require 'A failed first import keeps the saved source and exposes retry' ($mobileSource -match 'editing = source\.copy\(id = newlyCreatedSourceId\)' -and $mobileSource -match 'Retry catalogue import' -and $mobileSource -notmatch 'db\.removeSource\(newlyCreatedSourceId\)')
Require 'Import errors are phase-labelled and credential-safe diagnostics are recorded' ($mobileSource -match 'SOURCE_CATALOG_SCAN_FAILED' -and $mobileSource -match 'phase=\$importPhase' -and $mobileSource -match 'PlaybackDiagnostics\.record')
Require 'Edited-source failure still rolls back its prior saved settings' ($mobileSource -match 'db\.updateSource\(originalSource\)' -and $mobileSource -match 'editing = originalSource')
Require 'Xtream detail lookup uses first-nonblank fallback values' ($policy -match 'object XtreamMediaDetailsPolicy' -and $xtream -match 'XtreamMediaDetailsPolicy\.firstNonBlank')
Require 'Series fallback checks nested episode info as well as episode fields' ($xtream -match 'episode\.optJSONObject\("info"\)' -and $xtream -match 'episodeInfo\?\.optString\("container_extension"\)')
Require 'Credentialed get.php sources require Xtream authentication and keep the previous library on failure' ($catalog -match 'val useM3uXtreamApi = m3uXtreamSource != null' -and $catalog -match 'XtreamProvider\(m3uXtreamSource\)\.authenticate' -and $catalog -match 'The full M3U playlist was not imported' -and $catalog -notmatch 'importing the direct M3U playlist')
Require 'Incomplete Xtream companion scans abort staging and retain the previous library' ($catalog -match 'provider did not return a complete selected catalogue' -and $catalog -match 'db\.abortScan\(session\)' -and $catalog -match 'db\.commitScan\(session,source\.id,kinds\)' -and $catalog -notmatch 'retrying with the direct M3U playlist')
Require 'All three source routes and direct M3U URLs remain distinct' ($resolver -match 'SourceType\.M3U' -and $resolver -match 'SourceType\.XTREAM' -and $resolver -match 'SourceType\.STALKER' -and $resolver -match 'if \(item\.url\.isNotBlank\(\)\) item\.url')
Require 'CI includes the source import regression contract' ($workflow -match 'check-0\.10\.83-source-import-and-xtream-fallback\.py')
Require 'Release identity is 0.10.86 / versionCode 181' ($gradle -match 'versionName\s*=\s*"0\.10\.86"' -and $gradle -match 'versionCode\s*=\s*181')

if ($problems.Count -gt 0) { Write-Host 'SOURCE IMPORT / XTREAM PREFLIGHT FAILED:' -ForegroundColor Red; $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }; exit 1 }
Write-Host 'PASS: 11 source-import, selected Xtream catalogue and retention guards.' -ForegroundColor Green
