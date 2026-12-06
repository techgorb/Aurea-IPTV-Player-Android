$ErrorActionPreference = 'Continue'
$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
Set-Location $ProjectRoot
$LogPath = Join-Path $ProjectRoot 'build-output.txt'
$GradleWrapper = Join-Path $ProjectRoot 'gradlew.bat'
$DebugApk = Join-Path $ProjectRoot 'app\build\outputs\apk\debug\app-debug.apk'

# Never let an APK from an older run appear to be the output of this build.
if (Test-Path -LiteralPath $DebugApk) {
    Remove-Item -LiteralPath $DebugApk -Force
}
if (Test-Path -LiteralPath $LogPath) {
    Remove-Item -LiteralPath $LogPath -Force
}
if (-not (Test-Path -LiteralPath $GradleWrapper)) {
    Write-Error 'gradlew.bat is missing. Extract the complete source ZIP before building.'
    exit 2
}

Write-Host 'Running the direct Android debug APK build.' -ForegroundColor Cyan
Write-Host 'Gradle tasks: clean :app:assembleDebug'
Write-Host 'No custom Python, PowerShell, source-text or historical regression checks are run.'
Write-Host 'Kotlin/Java compilation and Android resource processing are performed by the Android Gradle Plugin as dependencies of assembleDebug.'
Write-Host "Full log: $LogPath"
Write-Host ''

# assembleDebug already depends on Kotlin/Java compilation, resource processing,
# manifest merging, dexing, packaging and debug signing. Do not run custom
# regression scripts, separate source-shape checks, unit-test gates or lint gates
# from this user's direct-build path.
& $GradleWrapper --no-daemon --console=plain --stacktrace clean :app:assembleDebug 2>&1 | Tee-Object -FilePath $LogPath
$GradleExit = $LASTEXITCODE

if ($GradleExit -ne 0) {
    if (Test-Path -LiteralPath $DebugApk) {
        Remove-Item -LiteralPath $DebugApk -Force
    }
    Write-Host "Gradle APK build failed with exit code $GradleExit." -ForegroundColor Red
    exit $GradleExit
}

if (-not (Test-Path -LiteralPath $DebugApk)) {
    Write-Host 'Gradle returned success, but app-debug.apk was not created.' -ForegroundColor Red
    exit 3
}

$ApkInfo = Get-Item -LiteralPath $DebugApk
if ($ApkInfo.Length -le 0) {
    Remove-Item -LiteralPath $DebugApk -Force
    Write-Host 'Gradle created an empty APK; the candidate was removed.' -ForegroundColor Red
    exit 4
}
Write-Host "PASS: Gradle created app-debug.apk ($($ApkInfo.Length) bytes)." -ForegroundColor Green
exit 0
