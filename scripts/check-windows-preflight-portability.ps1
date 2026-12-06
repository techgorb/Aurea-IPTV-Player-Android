$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$batchPath = Join-Path $root 'BUILD-IPTV-PLAYER-WINDOWS.bat'
$batch = [System.IO.File]::ReadAllText($batchPath, [System.Text.Encoding]::UTF8)
$checks = [System.Collections.Generic.List[object]]::new()
function Add-Check([string]$Name, [bool]$Ok) { $checks.Add([pscustomobject]@{ Name = $Name; Ok = $Ok }) }

# Every PowerShell script invoked by the 12-stage Windows builder must exist in
# the extracted package. This catches ZIP omissions before any build stage runs.
$invocations = [regex]::Matches($batch, '(?im)\bpowershell(?:\.exe)?\s+[^\r\n]*?-File\s+"\.\\([^"\r\n]+\.ps1)"')
$missing = [System.Collections.Generic.List[string]]::new()
$resolved = [System.Collections.Generic.List[string]]::new()
foreach ($match in $invocations) {
    $relative = $match.Groups[1].Value -replace '/', '\'
    $path = Join-Path $root $relative
    if (Test-Path -LiteralPath $path -PathType Leaf) { $resolved.Add($relative) }
    else { $missing.Add($relative) }
}
Add-Check 'All PowerShell scripts invoked by the Windows build are present in the extracted package' ($invocations.Count -gt 0 -and $missing.Count -eq 0)
if ($missing.Count -gt 0) { $missing | ForEach-Object { Write-Host "MISSING BUILD SCRIPT: $_" -ForegroundColor Red } }
$batchPythonExecution = $batch -match '(?im)^\s*(?:@?python(?:3|\.exe)?|py(?:\.exe)?)\s+[^\r\n]*\.py(?:\s|$)'
Add-Check 'Windows batch does not directly launch a Python script' (-not $batchPythonExecution)

# The Windows release builder intentionally has no Python runtime dependency.
# CI still runs the paired Python versions; local Windows uses native PowerShell.
$pythonExecutions = [System.Collections.Generic.List[string]]::new()
$allPowerShellFiles = Get-ChildItem -LiteralPath $root -Recurse -File -Filter '*.ps1'
foreach ($file in $allPowerShellFiles) {
    $content = [System.IO.File]::ReadAllText($file.FullName, [System.Text.Encoding]::UTF8)
    if ($content -match '(?im)^\s*(?:&\s*)?(?:python(?:3(?:\.exe)?|\.exe)?|py(?:\.exe)?)\s+(?:-\w+\s+)*[^\r\n]*\.py(?:\s|$)' -or
        $content -match '(?im)Get-Command\s+python(?:3|\.exe)?\b') {
        $pythonExecutions.Add($file.FullName.Substring($root.Length).TrimStart('\', '/'))
    }
}
Add-Check 'No PowerShell script in the project requires a separately installed Python interpreter' ($pythonExecutions.Count -eq 0)
if ($pythonExecutions.Count -gt 0) { $pythonExecutions | ForEach-Object { Write-Host "PYTHON-DEPENDENT POWERSHELL SCRIPT: $_" -ForegroundColor Red } }

# R4.11 and R4.12 were historically implemented in Python. Keep identical
# check counts in the PowerShell ports used by Windows and the Python tests run
# by GitHub Actions, so local preflight cannot silently skip coverage.
$parity = @(
    @{ Name = 'R4.11'; Ps = 'tests\check-0.10.80-r4.11-live-vod-ux.ps1'; Py = 'tests\check-0.10.80-r4.11-live-vod-ux.py'; Expected = 28 },
    @{ Name = 'R4.12'; Ps = 'tests\check-0.10.80-r4.12-feature-preservation.ps1'; Py = 'tests\check-0.10.80-r4.12-feature-preservation.py'; Expected = 29 }
)
foreach ($entry in $parity) {
    $psPath = Join-Path $root $entry.Ps
    $pyPath = Join-Path $root $entry.Py
    $psText = [System.IO.File]::ReadAllText($psPath, [System.Text.Encoding]::UTF8)
    $pyText = [System.IO.File]::ReadAllText($pyPath, [System.Text.Encoding]::UTF8)
    $psCount = [regex]::Matches($psText, '(?m)^Add-Check\s').Count
    $pyCount = [regex]::Matches($pyText, '(?m)^check\(').Count
    Add-Check "$($entry.Name) PowerShell port preserves all $($entry.Expected) CI regression assertions" ($psCount -eq $entry.Expected -and $pyCount -eq $entry.Expected)
    Add-Check "$($entry.Name) PowerShell gate runs from the Windows build and Python equivalent remains in CI" ((Test-Path -LiteralPath $psPath -PathType Leaf) -and (Test-Path -LiteralPath $pyPath -PathType Leaf) -and $batch.Contains((Split-Path $entry.Ps -Leaf)))
}

$failed = @($checks | Where-Object { -not $_.Ok })
foreach ($item in $checks) {
    if ($item.Ok) { Write-Host "PASS: $($item.Name)" -ForegroundColor Green }
    else { Write-Host "FAIL: $($item.Name)" -ForegroundColor Red }
}
Write-Host "Windows preflight portability and package-integrity contract: $($checks.Count - $failed.Count)/$($checks.Count) passed; $($resolved.Count) build scripts resolved"
if ($failed.Count -gt 0) { exit 1 }
exit 0
