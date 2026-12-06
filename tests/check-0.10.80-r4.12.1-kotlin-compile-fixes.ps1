$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$live = Get-Content -LiteralPath (Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp\ui\MobileLiveActivity.kt') -Raw
$player = Get-Content -LiteralPath (Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp\ui\MobilePlayerActivity.kt') -Raw
$tv = Get-Content -LiteralPath (Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp\ui\TvUi.kt') -Raw
$problems = New-Object System.Collections.Generic.List[string]
if ($live -notmatch 'categoryButton\.contentDescription\s*=\s*"Choose Live TV sources and categories\. \$\{categoryButtonLabel\(\)\}"') { $problems.Add('Live category accessibility description must invoke categoryButtonLabel().') }
if ($live -notmatch 'addView\(content, android\.widget\.FrameLayout\.LayoutParams\(-1, -2\)\)' -or $live -match 'android\.widget\.ScrollView\.LayoutParams') { $problems.Add('Live source/category ScrollView must use valid FrameLayout.LayoutParams.') }
if ($player -notmatch 'scroll\.addView\(vodInfoContent, android\.widget\.FrameLayout\.LayoutParams\(-1, -2\)\)' -or $player -match 'android\.widget\.ScrollView\.LayoutParams') { $problems.Add('VOD info ScrollView must use valid FrameLayout.LayoutParams.') }
if ($tv -notmatch 'setTextColor\(TvUi\.accent\)') { $problems.Add('TV artwork placeholder must use the scoped TvUi.accent palette reference.') }
if ($problems.Count -gt 0) { $problems | ForEach-Object { Write-Host "FAIL: $_" }; exit 1 }
Write-Host 'PASS: R4.12.1 Kotlin compiler regression guards (4/4)'
