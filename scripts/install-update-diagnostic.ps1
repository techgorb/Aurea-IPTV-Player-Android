$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$apk = Join-Path $projectRoot 'app\build\outputs\apk\debug\app-debug.apk'
$packageName = 'com.techgorb.iptvplayer.native'
if (-not (Test-Path -LiteralPath $apk)) { throw "Fresh debug APK not found: $apk. Run BUILD-IPTV-PLAYER-WINDOWS.bat first." }
$adbCmd = Get-Command adb.exe -ErrorAction Stop
$androidHome = $env:ANDROID_HOME
if (-not $androidHome) { $androidHome = $env:ANDROID_SDK_ROOT }
if (-not $androidHome) { throw 'ANDROID_HOME/ANDROID_SDK_ROOT is not configured.' }
$apksigner = Get-ChildItem -Path (Join-Path $androidHome 'build-tools') -Filter 'apksigner.bat' -File -Recurse -ErrorAction Stop |
    Sort-Object { [version]($_.Directory.Name -replace '-.*$','') } -Descending | Select-Object -First 1
if (-not $apksigner) { throw 'Android SDK build-tools apksigner.bat was not found.' }
$deviceLines = & $adbCmd.Source devices
$devices = @($deviceLines | Select-Object -Skip 1 | Where-Object { $_ -match '^\S+\s+device$' })
if ($env:ANDROID_SERIAL) { $serial = $env:ANDROID_SERIAL }
elseif ($devices.Count -eq 1) { $serial = ($devices[0] -split '\s+')[0] }
elseif ($devices.Count -eq 0) { throw 'No Android device is connected and authorized for ADB.' }
else { throw 'More than one ADB device is connected. Set ANDROID_SERIAL to the Samsung device serial and retry.' }
function Invoke-Adb([string[]]$Arguments) {
    $out = & $adbCmd.Source -s $serial @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw (($out | Out-String).Trim()) }
    return $out
}
function Get-CertFingerprint([string]$Path) {
    $out = & $apksigner.FullName verify --print-certs $Path 2>&1
    if ($LASTEXITCODE -ne 0) { throw "Could not verify APK certificate for $Path : $($out -join ' ')" }
    $m = [regex]::Match(($out -join "`n"), '(?i)Signer #1 certificate SHA-256 digest:\s*([0-9a-f]+)')
    if (-not $m.Success) { throw "Could not read SHA-256 signer fingerprint for $Path." }
    return $m.Groups[1].Value.ToLowerInvariant()
}
Write-Host "Checking installed package $packageName on $serial ..."
$pathLines = Invoke-Adb @('shell','pm','path',$packageName)
$installedPath = ($pathLines | Where-Object { $_ -match '^package:' } | Select-Object -First 1) -replace '^package:',''
if (-not $installedPath) { throw "The app package $packageName is not currently installed. This is not an update test." }
$tempApk = Join-Path $env:TEMP 'iptv-player-installed-base.apk'
if (Test-Path $tempApk) { Remove-Item $tempApk -Force }
Invoke-Adb @('pull',$installedPath,$tempApk) | ForEach-Object { Write-Host $_ }
$installedCert = Get-CertFingerprint $tempApk
$candidateCert = Get-CertFingerprint $apk
Remove-Item $tempApk -Force -ErrorAction SilentlyContinue
Write-Host "Installed certificate: $installedCert"
Write-Host "Candidate certificate: $candidateCert"
if ($installedCert -ne $candidateCert) {
    Write-Error 'SIGNING CERTIFICATE MISMATCH. Android will reject an in-place update. No install was attempted and no app data was deleted. Restore the original signing keystore; do not uninstall the configured app.'
    exit 3
}
Write-Host 'Certificates match. Attempting safe in-place installation (adb install -r -t); the app will NOT be uninstalled.' -ForegroundColor Green
$installOutput = & $adbCmd.Source -s $serial install -r -t $apk 2>&1
$installExit = $LASTEXITCODE
$installOutput | ForEach-Object { Write-Host $_ }
if ($installExit -ne 0) {
    Write-Error 'Android rejected the in-place update. The exact INSTALL_FAILED_* reason is shown above. Existing app data remains untouched.'
    exit $installExit
}
Write-Host 'PASS: in-place update installed successfully; existing app data was preserved.' -ForegroundColor Green
