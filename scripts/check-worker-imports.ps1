$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$sourceRoot = Join-Path $projectRoot 'app\src\main\java'
$workerPackage = 'com.techgorb.iptv.nativeapp.data'
$workerClass = 'StalkerCatalogIndexWorker'
$workerPath = Join-Path $sourceRoot 'com\techgorb\iptv\nativeapp\data\StalkerCatalogIndexWorker.kt'

if (-not (Test-Path -LiteralPath $workerPath)) {
    Write-Error "Missing worker source: $workerPath"
    exit 1
}
$workerText = Get-Content -LiteralPath $workerPath -Raw
if ($workerText -notmatch ('(?m)^\s*package\s+' + [regex]::Escape($workerPackage) + '\s*$') -or
    $workerText -notmatch ('(?m)^\s*class\s+' + [regex]::Escape($workerClass) + '\b')) {
    Write-Error 'Stalker catalogue worker package/class declaration does not match expected import.'
    exit 1
}

$problems = @()
Get-ChildItem -LiteralPath $sourceRoot -Filter '*.kt' -File -Recurse | ForEach-Object {
    $file = $_
    $text = Get-Content -LiteralPath $file.FullName -Raw
    if ($text -match ('\b' + [regex]::Escape($workerClass) + '\b')) {
        $packageMatch = [regex]::Match($text, '(?m)^\s*package\s+([A-Za-z0-9_.]+)')
        $hasExactImport = $text -match ('(?m)^\s*import\s+' + [regex]::Escape($workerPackage + '.' + $workerClass) + '\s*$')
        $hasWildcardImport = $text -match ('(?m)^\s*import\s+' + [regex]::Escape($workerPackage) + '\.\*\s*$')
        $isFullyQualified = $text -match ([regex]::Escape($workerPackage + '.' + $workerClass))
        if (-not $packageMatch.Success) {
            $problems += "$($file.FullName): missing package declaration"
        } elseif ($packageMatch.Groups[1].Value -ne $workerPackage -and
                  -not $hasExactImport -and -not $hasWildcardImport -and -not $isFullyQualified) {
            $problems += "$($file.FullName): references $workerClass without importing $workerPackage.$workerClass"
        }
    }
}

if ($problems.Count -gt 0) {
    Write-Host 'WORKER IMPORT CHECK FAILED:' -ForegroundColor Red
    $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'PASS: Stalker catalogue worker exists and all cross-package references are imported.' -ForegroundColor Green
