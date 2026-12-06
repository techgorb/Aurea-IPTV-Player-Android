$ErrorActionPreference = 'Stop'

try {
    $testsDirectory = [System.IO.Path]::GetFullPath($PSScriptRoot)
    $projectRoot = [System.IO.Directory]::GetParent($testsDirectory).FullName
    $sourcePath = [System.IO.Path]::GetFullPath((Join-Path -Path $projectRoot -ChildPath 'app\src\main\java\com\techgorb\iptv\nativeapp\ui\SubtitleAppearance.kt'))
} catch {
    Write-Host "FAIL: Could not resolve the SubtitleAppearance source path: $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}

if (-not [System.IO.File]::Exists($sourcePath)) {
    Write-Host "FAIL: SubtitleAppearance source file not found at: $sourcePath" -ForegroundColor Red
    exit 1
}

try {
    $source = [System.IO.File]::ReadAllText($sourcePath, [System.Text.Encoding]::UTF8)
} catch {
    Write-Host "FAIL: Could not read SubtitleAppearance source at '$sourcePath': $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}

$problems = [System.Collections.Generic.List[string]]::new()
if ($source -notmatch '(?m)^import androidx\.annotation\.OptIn\s*$') {
    $problems.Add('SubtitleAppearance.kt must explicitly import androidx.annotation.OptIn.')
}
if ($source -notmatch '(?m)^import androidx\.media3\.common\.util\.UnstableApi\s*$') {
    $problems.Add('SubtitleAppearance.kt must explicitly import androidx.media3.common.util.UnstableApi.')
}
if ($source -notmatch '(?s)@OptIn\(UnstableApi::class\)\s+fun applyTo\(') {
    $problems.Add('SubtitleAppearanceSettings.applyTo must carry the scoped Media3 UnstableApi opt-in.')
}
if ($source -match '(?m)^import kotlin\.OptIn\s*$') {
    $problems.Add('Do not import Kotlin OptIn; it does not acknowledge the AndroidX Media3 marker.')
}
if ($source -match '@Suppress\("UnsafeOptInUsageError"\)') {
    $problems.Add('Do not suppress UnsafeOptInUsageError; use the AndroidX opt-in annotation.')
}

if ($problems.Count -gt 0) {
    Write-Host 'FAIL: SubtitleAppearance Media3 Lint preflight' -ForegroundColor Red
    $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'PASS: SubtitleAppearance uses androidx.annotation.OptIn for Media3 UnstableApi.' -ForegroundColor Green
