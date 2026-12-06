$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
function ReadRequired([string]$relative) {
    $path = Join-Path $root $relative
    if (-not [System.IO.File]::Exists($path)) { throw "Required source is missing: $relative" }
    return [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
}
$checks = [System.Collections.Generic.List[object]]::new()
function AddCheck([string]$name, [bool]$pass) { $checks.Add([pscustomobject]@{ Name = $name; Pass = $pass }) }
$ui = 'app\src\main\java\com\techgorb\iptv\nativeapp\ui\'
$mobile = ReadRequired ($ui + 'MobileUi.kt')
$tv = ReadRequired ($ui + 'TvUi.kt')
$aurea = ReadRequired ($ui + 'AureaStyle.kt')
$nav = ReadRequired ($ui + 'MobileNavigation.kt')
$dropdown = ReadRequired ($ui + 'MobileDropdown.kt')
$choice = ReadRequired ($ui + 'MobileChoiceDialog.kt')
$sheet = ReadRequired ($ui + 'PlayerActionSheet.kt')
$source = ReadRequired ($ui + 'MobileSourceActivity.kt')
$player = ReadRequired ($ui + 'MobilePlayerActivity.kt')
$settings = ReadRequired ($ui + 'MobileSettingsActivity.kt')
$service = ReadRequired ($ui + 'PlaybackKeepAliveService.kt')
$downloads = ReadRequired ($ui + 'DownloadsActivity.kt')
$openSubs = ReadRequired 'app\src\main\java\com\techgorb\iptv\nativeapp\data\OpenSubtitlesClient.kt'
$tmdb = ReadRequired 'app\src\main\java\com\techgorb\iptv\nativeapp\data\TmdbClient.kt'
$styles = ReadRequired 'app\src\main\res\values\styles.xml'
$gradle = ReadRequired 'app\build.gradle.kts'

AddCheck 'Phone design tokens match Minimal Dark' (
    $mobile -match '0xFF0B0D10' -and $mobile -match '0xFF11151A' -and $mobile -match '0xFF171D23' -and
    $mobile -match '0xFF202830' -and $mobile -match '0xFFF1F2F3' -and $mobile -match '0xFFA0A8B0' -and
    $mobile -match '0xFF83A9C4' -and $mobile -match '0xFFA6C5DA' -and $mobile -match '0xFF253747' -and
    $mobile -match '0xFF28313A' -and $mobile -match '0xFFDBE5EB')
AddCheck 'TV tokens match Minimal Dark and focus no longer uses warm brown' (
    $tv -match 'Color.rgb\(11,13,16\)' -and $tv -match 'Color.rgb\(17,21,26\)' -and
    $tv -match 'Color.rgb\(241,242,243\)' -and $tv -match 'Color.rgb\(131,169,196\)' -and
    $aurea -match 'Color.rgb\(37,55,71\)' -and $aurea -notmatch 'Color.rgb\(64,51,36\)')
AddCheck 'Phone navigation and common popups use shared design tokens' (
    $nav -match 'MobileUi.ACCENT_SOFT' -and $dropdown -match '0xF511151A' -and $dropdown -match '0x5528313A' -and
    $choice -match 'MobileUi.STROKE' -and $sheet -match 'MobileUi.PANEL')
AddCheck 'Player compact sheet and mini-player support remain' (
    $sheet -match 'Gravity.END or Gravity.CENTER_VERTICAL' -and $sheet -match 'dp\(360\)' -and
    $nav -match 'renderMiniPlayer\(\)' -and $nav -match 'PlayerBackgroundRuntime')
AddCheck 'Native first-run source selection includes Stalker, Xtream, M3U and local file' (
    $source -match 'buildSourceTypeScreen\(\)' -and $source -match 'Stalker Portal / MAG' -and
    $source -match 'Xtream Codes' -and $source -match 'M3U playlist' -and $source -match 'Local playlist file' -and $source -match 'import android.graphics.drawable.GradientDrawable')
AddCheck 'Local M3U uses Android document picker and persistent URI access' (
    $source -match 'ActivityResultContracts.OpenDocument\(\)' -and $source -match 'takePersistableUriPermission' -and $source -match 'requestLocalM3uPicker')
AddCheck 'Source test is actual repository import, not simulated UI success' (
    $source -match 'CatalogRepository\(db\)' -and $source -match 'repository.scan\(saved\)')
AddCheck 'Source form keeps failed new imports for retry and rolls back failed edits' (
    $source -match 'private fun saveOnly\(\)' -and $source -match 'private fun saveAndScan\(\)' -and
    $source -match 'db\.updateSource\(originalSource\)' -and $source -match 'editing = originalSource' -and
    $source -match 'editing = source\.copy\(id = newlyCreatedSourceId\)' -and $source -match 'Retry catalogue import' -and
    $source -notmatch 'db\.removeSource\(newlyCreatedSourceId\)')
AddCheck 'TMDB and OpenSubtitles features remain wired' (
    $player -match 'TmdbClient.lookup' -and $settings -match 'showTmdbKeyDialog' -and
    $openSubs -match 'saveAccountCredentials' -and $player -match 'OpenSubtitlesClient.download')
AddCheck 'Background playback, Android media session and download speed/ETA remain' (
    $service -match 'BackgroundPlaybackPreferences' -and $service -match 'MediaLibraryService' -and
    $downloads -match 'formatSpeed\(values.speedBytesPerSecond\)' -and $downloads -match 'formatDuration\(values.etaSeconds\)')
AddCheck 'Native app uses shared system dark theme dialogs' ($styles -match '@style/MobileAlertDialogTheme' -and $styles -match '#0B0D10' -and $styles -match '#11151A')
AddCheck 'No Lint suppression or baseline was added' (
    $gradle -notmatch 'abortOnError\s*=\s*false' -and $gradle -notmatch 'lint-baseline\.xml' -and
    -not [System.IO.File]::Exists((Join-Path $root 'lint-baseline.xml')))
AddCheck 'App identity remains 0.10.86 / versionCode 181' ($gradle -match 'versionName\s*=\s*"0\.10\.86"' -and $gradle -match 'versionCode\s*=\s*181')
$builder = ReadRequired 'BUILD-IPTV-PLAYER-WINDOWS.bat'
AddCheck 'Windows build runs this regression in stage [7/12]' (
    $builder -match 'check-0\.10\.80-r4\.13-minimal-dark-native-ui\.ps1' -and
    $builder.IndexOf('[7/12]') -lt $builder.IndexOf('check-0.10.80-r4.13-minimal-dark-native-ui.ps1') -and
    $builder.IndexOf('check-0.10.80-r4.13-minimal-dark-native-ui.ps1') -lt $builder.IndexOf('[8/12]'))

$failed = 0
foreach ($check in $checks) {
    if ($check.Pass) { Write-Host "PASS: $($check.Name)" -ForegroundColor Green }
    else { Write-Host "FAIL: $($check.Name)" -ForegroundColor Red; $failed++ }
}
Write-Host "R4.13 Minimal Dark native UI regression contract: $($checks.Count - $failed)/$($checks.Count) passed"
if ($failed -gt 0) { exit 1 }
exit 0
