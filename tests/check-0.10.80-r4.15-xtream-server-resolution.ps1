$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
function Read-Text([string]$path) { return [System.IO.File]::ReadAllText((Join-Path $root $path), [System.Text.Encoding]::UTF8) }
$provider = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt'
$policy = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamVodExtensionPolicy.kt'
$worker = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt'
$retryPolicy = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/provider/ProviderRefreshRetryPolicy.kt'
$recovery = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlaybackRecoveryManager.kt'
$errors = New-Object System.Collections.Generic.List[string]
$count = 0
function Check([string]$name, [bool]$ok) {
    $script:count++
    if ($ok) { Write-Host "PASS: $name" }
    else { Write-Host "FAIL: $name"; $script:errors.Add($name) }
}
Check 'Xtream server_info is requested and parsed separately from the API base' ($provider.Contains('operation = "Xtream server information"') -and $provider.Contains('serverInfo?.optString("url")'))
Check 'Provider endpoint uses protocol and both advertised port fields' ($policy.Contains('serverProtocol.orEmpty()') -and $policy.Contains('httpsPortValue.orEmpty()') -and $policy.Contains('portValue.orEmpty()'))
Check 'HTTPS-to-HTTP downgrade requires source approval' ($policy.Contains('!allowInsecureHttp'))
Check 'Resolved media host is carried in XtreamMediaLocation' ($policy.Contains('serverBase: String = ""') -and $provider.Contains('location?.serverBase'))
Check 'Playback and downloads share the same 404 resolver' ($recovery.Contains('refreshMediaLocation(state.item, forceServerRefresh = true)') -and $worker.Contains('refreshMediaLocation(item, forceServerRefresh = true)'))
Check 'Xtream download recovery retries only when the authoritative media URL changes' ($worker.Contains('shouldRetryXtream(originalProbeUrl, parsed.url)') -and $retryPolicy.Contains('shouldRetryXtream') -and $recovery.Contains('freshUrl == state.url'))
Check 'Stalker may retry a same link only when MAG request headers rotate' ($worker.Contains('shouldRetryStalker(originalProbeUrl, parsed.url, originalProbeHeaders, parsed.headers)') -and $retryPolicy.Contains('shouldRetryStalker'))
Check 'Provider direct_source is captured and validated for playback and downloads' ($provider.Contains('optString("direct_source")') -and $policy.Contains('resolveDirectUrl') -and $worker.Contains('refreshMediaLocation(item, forceServerRefresh = true)'))
Write-Host "R4.15 Xtream server-resolution contract: $($count - $errors.Count)/$count passed"
if ($errors.Count -gt 0) { exit 1 }
exit 0
