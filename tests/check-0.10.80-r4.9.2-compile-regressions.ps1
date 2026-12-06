$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$src = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp'
function ReadSource([string]$relative) {
    $path = Join-Path $src $relative
    if (-not [System.IO.File]::Exists($path)) { throw "Required Kotlin source is missing: $relative" }
    return [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
}
$checks = [System.Collections.Generic.List[object]]::new()
function AddCheck([string]$name, [bool]$pass) { $checks.Add([pscustomobject]@{ Name = $name; Pass = $pass }) }

$factory = ReadSource 'provider\IptvPlaybackFactory.kt'
AddCheck '10-second seek increments are set on ExoPlayer.Builder before build' (
    [regex]::IsMatch($factory, 'ExoPlayer\.Builder\([^\r\n]+\)[\s\S]*?\.setSeekBackIncrementMs\(10_000L\)[\s\S]*?\.setSeekForwardIncrementMs\(10_000L\)[\s\S]*?\.build\(\)') -and
    $factory -notmatch 'player\.setSeekBackIncrementMs|player\.setSeekForwardIncrementMs')

$resolver = ReadSource 'ui\AutoNextEpisodeResolver.kt'
AddCheck 'auto-next resolver imports Xtream M3U capability' ($resolver -match '(?m)^import com\.techgorb\.iptv\.nativeapp\.provider\.XtreamM3uApiCapability\s*$')

$service = ReadSource 'ui\PlaybackKeepAliveService.kt'
AddCheck 'Media3 LibraryResult uses top-level session package' (
    $service -match '(?m)^import androidx\.media3\.session\.LibraryResult\s*$' -and
    $service -notmatch 'MediaLibraryService\.LibraryResult')
AddCheck 'automotive ForwardingPlayer retains delegate as a property' (
    $service -match 'class\s+AutomotiveCommandPlayer\(private val delegate:\s*Player\)\s*:\s*ForwardingPlayer\(delegate\)')
AddCheck 'MediaLibraryService LibraryParams import is valid' ($service -match '(?m)^import androidx\.media3\.session\.MediaLibraryService\.LibraryParams\s*$')

$metadata = ReadSource 'ui\CarMediaMetadata.kt'
AddCheck 'MediaMetadata uses setAlbumTitle and setArtworkUri' (
    $metadata -match '\.setAlbumTitle\(' -and $metadata -match 'setArtworkUri\(' -and $metadata -notmatch '\.setAlbum\(')

$backup = ReadSource 'ui\SettingsBackup.kt'
AddCheck 'settings backup imports BackgroundPlaybackPreferences and Kind' (
    $backup -match '(?m)^import com\.techgorb\.iptv\.nativeapp\.data\.BackgroundPlaybackPreferences\s*$' -and
    $backup -match '(?m)^import com\.techgorb\.iptv\.nativeapp\.data\.Kind\s*$')

$allLibrary = ReadSource 'ui\MobileAllLibraryActivity.kt'
AddCheck 'All-library adapter uses Activity Context for badge dimensions' (
    $allLibrary -match 'FrameLayout\.LayoutParams\(MobileUi\.dp\(this@MobileAllLibraryActivity, 34\)' -and
    $allLibrary -notmatch 'FrameLayout\.LayoutParams\(MobileUi\.dp\(this, 34\)')
$library = ReadSource 'ui\MobileLibraryActivity.kt'
AddCheck 'Library adapter uses Activity Context for badge dimensions' (
    $library -match 'FrameLayout\.LayoutParams\(MobileUi\.dp\(this@MobileLibraryActivity, 34\)' -and
    $library -notmatch 'FrameLayout\.LayoutParams\(MobileUi\.dp\(this, 34\)')

foreach ($relative in @('ui\MobilePlayerActivity.kt', 'ui\VlcFallbackActivity.kt')) {
    $content = ReadSource $relative
    AddCheck "$relative retains FrameLayout.LayoutParams before gravity assignment" (
        [regex]::IsMatch($content, 'val\s+videoLayoutParams\s*=\s*\(videoHost\.layoutParams\s+as\?\s+FrameLayout\.LayoutParams\)[\s\S]{0,220}videoLayoutParams\.gravity\s*='))
}

$diagnostics = ReadSource 'ui\PlaybackDiagnostics.kt'
AddCheck 'PlaybackDiagnostics accepts Throwable and keeps typed Media3 error-code access' (
    $diagnostics -match 'error:\s*Throwable\?\s*=\s*null' -and
    [regex]::IsMatch($diagnostics, 'if\s*\(error\s+is\s+PlaybackException\)[\s\S]{0,150}error\.errorCodeName') -and
    $diagnostics -match 'fun httpStatus\(error: Throwable\)')

$failed = 0
foreach ($check in $checks) {
    if ($check.Pass) { Write-Host "PASS: $($check.Name)" -ForegroundColor Green }
    else { Write-Host "FAIL: $($check.Name)" -ForegroundColor Red; $failed++ }
}
Write-Host "R4.9.2 Kotlin compiler regression contract: $($checks.Count - $failed)/$($checks.Count) passed"
if ($failed -gt 0) { exit 1 }
exit 0
