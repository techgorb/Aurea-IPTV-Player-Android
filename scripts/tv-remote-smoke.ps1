$ErrorActionPreference='Stop'
# Install debug APK first and launch the app on emulator/TV.
# This script exercises remote key events; screenshots/logcat must still be reviewed by a tester.
$package='com.techgorb.iptvplayer.native'
& adb shell am start -n "$package/com.techgorb.iptv.nativeapp.ui.BrowserActivity"
if ($LASTEXITCODE -ne 0) {throw 'ADB launch failed'}
Write-Host 'Sending 30 alternating Up/Down keys to detect focus loss in the logs...'
1..15 | ForEach-Object {& adb shell input keyevent 20;& adb shell input keyevent 19}
& adb shell input keyevent 22
& adb shell input keyevent 23
& adb shell input keyevent 4
& adb shell input keyevent 4
Write-Host 'Check the TV visually for focus visibility; inspect crash output:'
& adb logcat -d -s AndroidRuntime:E ExoPlayerImpl:E MediaCodec:E | Select-Object -Last 120
