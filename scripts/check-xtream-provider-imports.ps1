$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$sourceRoot = Join-Path $projectRoot 'app\src\main\java'
$providerPackage = 'com.techgorb.iptv.nativeapp.provider'
$providerClass = 'XtreamProvider'
$providerPath = Join-Path $sourceRoot 'com\techgorb\iptv\nativeapp\provider\XtreamProvider.kt'

if (-not (Test-Path -LiteralPath $providerPath)) {
    Write-Error "Missing provider source: $providerPath"
    exit 1
}
$providerText = Get-Content -LiteralPath $providerPath -Raw
if ($providerText -notmatch ('(?m)^\s*package\s+' + [regex]::Escape($providerPackage) + '\s*$') -or
    $providerText -notmatch ('(?m)^\s*class\s+' + [regex]::Escape($providerClass) + '\b')) {
    Write-Error 'Xtream provider package/class declaration does not match expected import.'
    exit 1
}

$problems = @()
Get-ChildItem -LiteralPath $sourceRoot -Filter '*.kt' -File -Recurse | ForEach-Object {
    $file = $_
    $text = Get-Content -LiteralPath $file.FullName -Raw
    if ($text -match ('\b' + [regex]::Escape($providerClass) + '\s*\(')) {
        $packageMatch = [regex]::Match($text, '(?m)^\s*package\s+([A-Za-z0-9_.]+)')
        $hasExactImport = $text -match ('(?m)^\s*import\s+' + [regex]::Escape($providerPackage + '.' + $providerClass) + '\s*$')
        $hasWildcardImport = $text -match ('(?m)^\s*import\s+' + [regex]::Escape($providerPackage) + '\.\*\s*$')
        $isFullyQualified = $text -match ([regex]::Escape($providerPackage + '.' + $providerClass) + '\s*\(')
        if (-not $packageMatch.Success) {
            $problems += "$($file.FullName): missing package declaration"
        } elseif ($packageMatch.Groups[1].Value -ne $providerPackage -and
                  -not $hasExactImport -and -not $hasWildcardImport -and -not $isFullyQualified) {
            $problems += "$($file.FullName): references $providerClass without importing $providerPackage.$providerClass"
        }
    }
}

if ($problems.Count -gt 0) {
    Write-Host 'XTREAM PROVIDER IMPORT CHECK FAILED:' -ForegroundColor Red
    $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}
Write-Host 'PASS: XtreamProvider exists and every cross-package constructor reference is imported or fully qualified.' -ForegroundColor Green
