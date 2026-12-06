$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$gradleFile = Join-Path $projectRoot 'app\build.gradle.kts'
$sourceRoot = Join-Path $projectRoot 'app\src\main\java'

if (-not (Test-Path -LiteralPath $gradleFile)) {
    Write-Error "Missing Android Gradle file: $gradleFile"
    exit 1
}
if (-not (Test-Path -LiteralPath $sourceRoot)) {
    Write-Error "Missing Kotlin source root: $sourceRoot"
    exit 1
}

$gradleText = Get-Content -LiteralPath $gradleFile -Raw
$namespaceMatch = [regex]::Match($gradleText, '(?m)^\s*namespace\s*=\s*"([^"]+)"')
if (-not $namespaceMatch.Success) {
    Write-Error 'Could not read Android namespace from app/build.gradle.kts'
    exit 1
}
$namespace = $namespaceMatch.Groups[1].Value
$requiredImport = "import $namespace.R"
$resourceUse = '(?<![\w.])R\.(?:style|drawable|layout|string|color|id|mipmap|font|xml|raw|dimen|menu|anim|animator|integer|bool|array|plurals|attr|styleable)\.'
$problems = @()

Get-ChildItem -LiteralPath $sourceRoot -Filter '*.kt' -File -Recurse | ForEach-Object {
    $file = $_
    $text = Get-Content -LiteralPath $file.FullName -Raw
    if ($text -match $resourceUse) {
        $packageMatch = [regex]::Match($text, '(?m)^\s*package\s+([A-Za-z0-9_.]+)')
        if (-not $packageMatch.Success) {
            $problems += "$($file.FullName): missing package declaration"
        } elseif ($packageMatch.Groups[1].Value -ne $namespace -and $text -notmatch ('(?m)^\s*' + [regex]::Escape($requiredImport) + '\s*$')) {
            $problems += "$($file.FullName): uses generated R but is missing '$requiredImport'"
        }
    }
}

if ($problems.Count -gt 0) {
    Write-Host 'ANDROID RESOURCE IMPORT CHECK FAILED:' -ForegroundColor Red
    $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}

Write-Host "PASS: generated R imports are valid for namespace '$namespace'." -ForegroundColor Green
