$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$ui = Join-Path $root 'app\src\main\java\com\techgorb\iptv\nativeapp\ui'
function ReadUi([string]$name) {
    $path = Join-Path $ui $name
    if (-not [System.IO.File]::Exists($path)) { throw "Required Kotlin source is missing: $name" }
    return [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::UTF8)
}
$aurea = ReadUi 'AureaStyle.kt'
$chrome = ReadUi 'UnifiedPlayerChrome.kt'
$tv = ReadUi 'TvUi.kt'
$mobile = ReadUi 'MobileUi.kt'
$checks = [System.Collections.Generic.List[object]]::new()
function AddCheck([string]$name, [bool]$pass) { $checks.Add([pscustomobject]@{ Name=$name; Pass=$pass }) }
AddCheck 'AureaStyle uses the defined TvUi.accent instead of unresolved AQUA' ($aurea -match 'setTextColor\(TvUi\.accent\)' -and $aurea -notmatch 'setTextColor\(\s*AQUA\s*\)')
AddCheck 'TvUi Minimal Dark accent is declared as an Int colour' ($tv -match 'val\s+accent\s*=\s*Color\.rgb\(131,169,196\)')
AddCheck 'Mobile and TV accent colours remain aligned' ($mobile -match 'const val ACCENT = 0xFF83A9C4\.toInt\(\)' -and $tv -match 'Color\.rgb\(131,169,196\)')
AddCheck 'Unified player high-bit stroke literal converts to Int' ($chrome -match 'bg\(0xE6222830\.toInt\(\),\s*11,\s*0xFF28313A\.toInt\(\)\)')
AddCheck 'Unified player helper stroke parameter remains Int' ($chrome -match 'fun\s+bg\(color:\s*Int,\s*radiusDp:\s*Int\s*=\s*12,\s*stroke:\s*Int\s*=')
AddCheck 'Failing unconverted stroke literal is absent' ($chrome -notmatch 'bg\(0xE6222830\.toInt\(\),\s*11,\s*0xFF28313A\)')
$failed=0
foreach($check in $checks){ if($check.Pass){Write-Host "PASS: $($check.Name)" -ForegroundColor Green}else{Write-Host "FAIL: $($check.Name)" -ForegroundColor Red;$failed++}}
Write-Host "R4.13.2 Kotlin compiler regression contract: $($checks.Count-$failed)/$($checks.Count) passed"
if($failed -gt 0){exit 1}
exit 0
