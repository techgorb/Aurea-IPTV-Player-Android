param(
  [string] $Apk = "",
  [switch] $Launch
)
$ErrorActionPreference = 'Stop'
$package = 'com.techgorb.iptvplayer.native'
if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
  Write-Error 'adb is not on PATH. Install Android SDK Platform Tools first.'
}
Write-Host 'Connected Android devices:'
& adb devices
if ($Apk) {
  if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }
  Write-Host 'Attempting in-place update (never uninstalls user data)...'
  & adb install -r $Apk
  if ($LASTEXITCODE -ne 0) { throw 'Install failed. Check signing certificate, package ID, and versionCode. Existing app/data left intact.' }
}
Write-Host 'Installed native package:'
& adb shell pm list packages $package
Write-Host 'Package info (version and launcher metadata):'
& adb shell dumpsys package $package | Select-String 'versionCode|versionName|HomeActivity|LEANBACK_LAUNCHER'
if ($Launch) {
  & adb shell am start -n "$package/com.techgorb.iptv.nativeapp.ui.HomeActivity"
  Start-Sleep -Seconds 4
  Write-Host 'Recent Android fatal exceptions (review output manually):'
  & adb logcat -d -s AndroidRuntime:E | Select-Object -Last 80
}
