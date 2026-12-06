$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$main = Join-Path $root 'app\src\main'
$src = Join-Path $main 'java\com\techgorb\iptv\nativeapp\ui'
function ReadRequired([string]$path) {
    if (-not [System.IO.File]::Exists($path)) { throw "Required source is missing: $path" }
    return [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
}
$checks = [System.Collections.Generic.List[object]]::new()
function AddCheck([string]$name, [bool]$pass) { $checks.Add([pscustomobject]@{ Name = $name; Pass = $pass }) }

$manifest = ReadRequired (Join-Path $main 'AndroidManifest.xml')
$serviceBlock = [regex]::Match($manifest, '(?s)<service\b[^>]*\.ui\.PlaybackKeepAliveService[^>]*>.*?</service>')
AddCheck 'media-library service registers MEDIA_PLAY_FROM_SEARCH' (
    $serviceBlock.Success -and $serviceBlock.Value -match 'android:name="android\.media\.action\.MEDIA_PLAY_FROM_SEARCH"')

$service = ReadRequired (Join-Path $src 'PlaybackKeepAliveService.kt')
AddCheck 'LibraryResult bad-value error uses SessionError.ERROR_BAD_VALUE' (
    $service -match '(?m)^import androidx\.media3\.session\.SessionError\s*$' -and
    $service -match 'LibraryResult\.ofError\(SessionError\.ERROR_BAD_VALUE\)' -and
    $service -notmatch 'LibraryResult\.RESULT_ERROR_BAD_VALUE')

foreach ($relative in @('MobileNavigation.kt', 'MobileSettingsActivity.kt')) {
    $content = ReadRequired (Join-Path $src $relative)
    AddCheck "$relative imports AndroidX OptIn and Media3 UnstableApi" (
        $content -match '(?m)^import androidx\.annotation\.OptIn\s*$' -and
        $content -match '(?m)^import androidx\.media3\.common\.util\.UnstableApi\s*$')
    if ($relative -eq 'MobileNavigation.kt') { $decl = 'object MobileNavigation' }
    else { $decl = 'class MobileSettingsActivity' }
    AddCheck "$relative scopes UnstableApi opt-in to its declaration" (
        [regex]::IsMatch($content, '@OptIn\(UnstableApi::class\)\s*' + [regex]::Escape($decl)))
}

$gradle = ReadRequired (Join-Path $root 'app\build.gradle.kts')
AddCheck 'Lint is not disabled with abortOnError=false' ($gradle -notmatch 'abortOnError\s*=\s*false')
$lintConfig = Join-Path $root 'lint.xml'
$globalSuppression = $false
if ([System.IO.File]::Exists($lintConfig)) {
    $globalSuppression = (ReadRequired $lintConfig) -match 'UnsafeOptInUsageError'
}
AddCheck 'No project-wide UnsafeOptInUsageError suppression was added' (-not $globalSuppression)
$batch = ReadRequired (Join-Path $root 'BUILD-IPTV-PLAYER-WINDOWS.bat')
AddCheck 'Windows stage 7 invokes this Lint regression guard before stage 8' (
    $batch -match 'check-0\.10\.80-r4\.9\.3-lint-fixes\.ps1' -and
    $batch.IndexOf('[7/12]') -lt $batch.IndexOf('check-0.10.80-r4.9.3-lint-fixes.ps1') -and
    $batch.IndexOf('check-0.10.80-r4.9.3-lint-fixes.ps1') -lt $batch.IndexOf('[8/12]'))
$workflow = ReadRequired (Join-Path $root '.github\workflows\android-phone-build.yml')
AddCheck 'GitHub Actions invokes this Lint regression guard' ($workflow -match 'python3 tests/check-0\.10\.80-r4\.9\.3-lint-fixes\.py')

$failed = 0
foreach ($check in $checks) {
    if ($check.Pass) { Write-Host "PASS: $($check.Name)" -ForegroundColor Green }
    else { Write-Host "FAIL: $($check.Name)" -ForegroundColor Red; $failed++ }
}
Write-Host "R4.9.3 Lint blocker regression contract: $($checks.Count - $failed)/$($checks.Count) passed"
if ($failed -gt 0) { exit 1 }
exit 0
