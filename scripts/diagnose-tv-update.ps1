# Compare native and previous React Native app IDs and installed versions.
# Read-only: does not install, uninstall, or modify the TV.
param([string]$Apk='app\build\outputs\apk\debug\app-debug.apk')
$ErrorActionPreference='Stop'
$adb=Get-Command adb -ErrorAction SilentlyContinue
if(-not $adb) { throw 'adb not found. Add Android SDK platform-tools to PATH.' }
Write-Host 'Connected Android devices:'
& adb devices
foreach($package in @('com.techgorb.iptvplayer.native','com.techgorb.iptvplayer.tv')) {
  Write-Host "`nInstalled package $package"
  $details = (& adb shell dumpsys package $package 2>$null) -join "`n"
  if($details -match 'versionCode=([0-9]+)') {
    Write-Host "  versionCode $($Matches[1])"
    if($details -match 'versionName=([^\r\n]+)') { Write-Host "  versionName $($Matches[1])" }
    & adb shell pm path $package
  } else { Write-Host '  Not installed' }
}
Write-Host "`nCandidate APK: $Apk"
if(-not (Test-Path $Apk)) { Write-Host 'APK not found; build with .\gradlew.bat :app:assembleDebug first.'; exit 0 }
$buildTools=Join-Path $env:LOCALAPPDATA 'Android\Sdk\build-tools'
$aapt=Get-ChildItem $buildTools -Filter aapt.exe -Recurse -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
if($aapt) {
  $badging=(& $aapt.FullName dump badging $Apk | Select-String '^package:')
  Write-Host "APK package/version: $badging"
}
Write-Host "`nRequirements for updating: same package ID, same signing certificate, and newer/equal version code."
Write-Host 'If adb install -r hangs, capture its actual installer error before uninstalling; this script does not make changes.'
