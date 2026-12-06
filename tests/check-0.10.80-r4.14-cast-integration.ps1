$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$ui = Join-Path $root 'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
function Read-Text([string]$path) { return [System.IO.File]::ReadAllText((Join-Path $root $path)) }
$gradle = Read-Text 'app/build.gradle.kts'
$manifest = Read-Text 'app/src/main/AndroidManifest.xml'
$chrome = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt'
$controller = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/AureaCastController.kt'
$options = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/AureaCastOptionsProvider.kt'
$mobile = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt'
$vlc = Read-Text 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/VlcFallbackActivity.kt'
$receiver = Read-Text 'cast-receiver/receiver.js'
$receiverReadme = Read-Text 'cast-receiver/README.md'
$errors = New-Object System.Collections.Generic.List[string]
$count = 0
function Check([string]$name, [bool]$ok) {
    $script:count++
    if ($ok) { Write-Host "PASS: $name" }
    else { Write-Host "FAIL: $name"; $script:errors.Add($name) }
}
Check 'Stable Google Cast sender dependency' ($gradle.Contains('play-services-cast-framework:22.3.1'))
Check 'Stable AndroidX MediaRouter dependency' ($gradle.Contains('androidx.mediarouter:mediarouter:1.8.0'))
Check 'Cast OptionsProvider is registered' ($manifest.Contains('com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME') -and $manifest.Contains('AureaCastOptionsProvider'))
Check 'MediaTransferReceiver is declared' ($manifest.Contains('androidx.mediarouter.media.MediaTransferReceiver'))
Check 'Wi-Fi state permissions are declared' ($manifest.Contains('android.permission.ACCESS_WIFI_STATE') -and $manifest.Contains('android.permission.CHANGE_WIFI_STATE'))
Check 'Default receiver fallback exists' ($options.Contains('DEFAULT_MEDIA_RECEIVER_APPLICATION_ID'))
Check 'Cast button exists in shared player chrome' ($chrome.Contains('val castButton: MediaRouteButton'))
Check 'Cast button sits in the top toolbar' ($chrome.IndexOf('topControls.addView(castButton') -lt $chrome.IndexOf('topControls.addView(rotationLockButton'))
Check 'Media3 player uses shared Cast controller' ($mobile.Contains('AureaCastController(this, playerChrome.castButton'))
Check 'LibVLC player uses shared Cast controller' ($vlc.Contains('AureaCastController(this, playerChrome.castButton'))
Check 'Sender transfers credentials only through Cast LOAD credentials' ($controller.Contains('providerCredentials') -and $controller.Contains('setCredentials(providerCredentials') -and $controller.Contains('setCredentialsType(AUREA_CREDENTIALS_TYPE)'))
Check 'Xtream credentials are resolved on receiver' ($receiver.Contains("p.type === 'xtream'") -and $receiver.Contains('encodePath(p.password)'))
Check 'Provider handoff payload is size-bounded on sender and receiver' ($controller.Contains('MAX_CAST_CREDENTIALS_CHARS = 16_384') -and $receiver.Contains('credentials.length > 16384'))
Check 'M3U uses constrained receiver header whitelist' ($receiver.Contains("'x-api-key'") -and -not $receiver.Contains("'cookie'"))
Check 'Receiver prevents forwarding headers to other CDN origins' ($receiver.Contains('requestOrigin !== sourceOrigin'))
Check 'Receiver hides resolved URL from Cast status' ($receiver.Contains('setMediaUrlResolver'))
Check 'Receiver does not persist credentials' (-not $receiver.Contains('localStorage') -and -not $receiver.Contains('console.log'))
Check 'Stalker independent MAG login limitation is documented' ($receiverReadme.Contains('independent MAG portal handshake'))
Check 'Receiver waits for actual PLAYING state and a unique load ID' ($controller.Contains('MediaStatus.PLAYER_STATE_PLAYING') -and $controller.Contains('UUID.randomUUID()'))
Check 'Remote startup timeout is bounded' ($controller.Contains('mainHandler.postDelayed(it, 30_000L)'))
Check 'Browser-restricted M3U headers fail explicitly' ($controller.Contains('unsupportedHeaders') -and $receiver.Contains('browser-restricted headers'))
Check 'M3U headers use canonical whitelist mappings' ($receiver.Contains("'x-api-key': 'X-API-Key'") -and $receiver.Contains('result[canonical] = value'))
Check 'Default receiver blocks credential-like URL paths' ($controller.Contains('pathHasCredentialRoute'))
Check 'Offline media uses the authenticated tokenized LAN HTTP bridge' ($mobile.Contains('AureaOfflineCastServer.start(this, saved)') -and $mobile.Contains('AureaCastPayloadFactory.localFile(localUrl, mime, saved.extension)'))
Check 'Media3 sends Xtream TV-side credentials and releases the phone only after TV starts' ($mobile.IndexOf('active.stop()') -lt $mobile.IndexOf('controller.load(item.name') -and $mobile.Contains('releaseLocalPlayerForCast()'))
Check 'LibVLC stops provider request before TV login and restores on failure' ($vlc.IndexOf('active.stop() }.isSuccess') -lt $vlc.IndexOf('controller.load(title') -and $vlc.Contains('restoreLocalAfterCast(position)'))
Check 'VOD seek controls are Cast-aware' ($mobile.Contains('castController?.seekTo(target)') -and $vlc.Contains('castController?.seekTo(target)'))
Check 'Live channel changes use Cast receiver loads' ($mobile.Contains('castController?.load(nextItem.name, true') -and $vlc.Contains('castController?.load(selected.name, true'))
Check 'Cast handoff saves VOD resume position' ($mobile.Contains('pendingPrimaryFallbackPositionMs = lastCastPositionMs'))
Check 'Custom receiver registration and HTTPS hosting are documented' ($receiverReadme.Contains('Google Cast SDK Developer Console') -and $receiverReadme.Contains('HTTPS'))
$release = Read-Text 'scripts/build-phone-release.ps1'
Check 'Compile, unit-test, Lint and APK Gradle gates remain' ($release.Contains(':app:compileDebugKotlin') -and $release.Contains(':app:testDebugUnitTest') -and $release.Contains(':app:lintDebug') -and $release.Contains(':app:assembleDebug'))
Check 'No Lint error gate bypass was introduced' (-not $gradle.Contains('abortOnError = false') -and -not $gradle.Contains('lintOptions { disable'))
Write-Host "R4.14 Cast integration contract (carried forward): $($count - $errors.Count)/$count passed"
if ($errors.Count -gt 0) { exit 1 }
exit 0
