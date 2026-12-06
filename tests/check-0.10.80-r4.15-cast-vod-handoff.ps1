$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
function Read-Text([string]$path) { return [System.IO.File]::ReadAllText((Join-Path $root $path), [System.Text.Encoding]::UTF8) }
$ui = 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/'
$mobile = Read-Text ($ui + 'MobilePlayerActivity.kt')
$details = Read-Text ($ui + 'MobileVodDetailsActivity.kt')
$vlc = Read-Text ($ui + 'VlcFallbackActivity.kt')
$controller = Read-Text ($ui + 'AureaCastController.kt')
$server = Read-Text ($ui + 'AureaOfflineCastServer.kt')
$receiver = Read-Text 'cast-receiver/receiver.js'
$readme = Read-Text 'cast-receiver/README.md'
$errors = New-Object System.Collections.Generic.List[string]
$count = 0
function Check([string]$name, [bool]$ok) {
    $script:count++
    if ($ok) { Write-Host "PASS: $name" }
    else { Write-Host "FAIL: $name"; $script:errors.Add($name) }
}
Check 'VOD information page includes a Cast button and MediaRouteButton' ($details.Contains('val routeButton = MediaRouteButton(this)') -and $details.Contains('Cast to TV'))
Check 'VOD information page sends Xtream credentials in the custom Cast payload' ($details.Contains('AureaCastPayloadFactory.fromSource(effectiveXtream, item, url)'))
Check 'TV receiver directly authenticates and resolves Xtream VOD details' ($receiver.Contains('async function resolveXtreamOnTv') -and $receiver.Contains('get_vod_info') -and $receiver.Contains('get_series_info') -and $receiver.Contains('auth.server_info'))
Check 'TV prefers provider direct_source when supplied' ($receiver.Contains('providerDirectUrl(movie.direct_source') -and $receiver.Contains('providerDirectUrl(episode.direct_source') -and $receiver.Contains('if (directUrl) return directUrl'))
Check 'In-player M3U companion uses TV-side Xtream credentials' ($mobile.Contains('XtreamM3uApiCapability.providerSource(this@MobilePlayerActivity, source)') -and $mobile.Contains('XtreamProvider(companion).playbackUrl(item)'))
Check 'Cast LOAD interceptor resolves provider URL on TV' ($receiver.Contains('setMessageInterceptor(cast.framework.messages.MessageType.LOAD') -and $receiver.Contains('await resolveXtreamOnTv(p)'))
Check 'Resolved credential URL is kept behind synthetic media ID' ($receiver.Contains('resolvedMediaUrls[key] = actualUrl') -and $receiver.Contains('setMediaUrlResolver'))
Check 'Phone player pauses then stops local request before TV load' ($mobile.IndexOf('player?.pause()', $mobile.IndexOf('private fun startCastHandoff')) -lt $mobile.IndexOf('active.stop()', $mobile.IndexOf('private fun startCastHandoff')) -and $mobile.IndexOf('active.stop()', $mobile.IndexOf('private fun startCastHandoff')) -lt $mobile.IndexOf('controller.load(item.name', $mobile.IndexOf('private fun startCastHandoff')))
Check 'Phone retains local stream until TV reports PLAYING' ($controller.Contains('MediaStatus.PLAYER_STATE_PLAYING') -and $mobile.Contains('releaseLocalPlayerForCast()'))
Check 'VLC and Media3 both support offline VOD LAN handoff' ($vlc.Contains('AureaOfflineCastServer.start(this@VlcFallbackActivity, offline)') -and $mobile.Contains('AureaOfflineCastServer.start(this, saved)'))
Check 'Offline server uses random bearer token and byte-range responses' ($server.Contains('SecureRandom()') -and $server.Contains('Content-Range') -and $server.Contains('Accept-Ranges'))
Check 'Adaptive offline-cache Cast is explicitly rejected' ($server.Contains('record.cacheKeyMode == "custom"') -and $server.Contains('segmented HLS/DASH storage'))
Check 'Provider CORS and Stalker limitation are documented' ($readme.Contains('CORS') -and $readme.Contains('Stalker/MAG independent portal authentication is not implemented'))
Write-Host "R4.15 Cast VOD handoff contract: $($count - $errors.Count)/$count passed"
if ($errors.Count -gt 0) { exit 1 }
exit 0
