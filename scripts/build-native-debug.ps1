$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Invoke-CapturedNativeProcess.ps1')
Set-Location (Split-Path -Parent $PSScriptRoot)
$paths = @($env:ANDROID_SDK_ROOT, $env:ANDROID_HOME, "$env:LOCALAPPDATA\Android\Sdk") | Where-Object { $_ -and (Test-Path $_) }
if ($paths.Count -eq 0) { throw 'Android SDK missing. Install Android SDK Platform 36 and Build Tools in Android Studio SDK Manager.' }
$sdk = $paths[0]
if (-not (Test-Path (Join-Path $sdk 'platforms\android-36\android.jar'))) { throw "Missing SDK Platform 36 at $sdk. Install Android API 36." }
if (-not (Test-Path (Join-Path $sdk 'build-tools\35.0.0\aapt.exe'))) { throw "Missing Android Build Tools 35.0.0 at $sdk. Install Build Tools 35.0.0." }
if (-not (Get-Command java -ErrorAction SilentlyContinue)) { throw 'Java not found. Configure JAVA_HOME to Android Studio JBR (Java 17+).'}
Write-Host 'Native Android TV debug build, APK signed with local debug signing key.'
$gradleResult = Invoke-CapturedNativeProcess -FilePath (Join-Path (Get-Location) 'gradlew.bat') -Arguments ':app:assembleDebug --stacktrace'
if ($gradleResult.StandardOutput) { Write-Host $gradleResult.StandardOutput }
if ($gradleResult.StandardError) { Write-Host $gradleResult.StandardError }
if ($gradleResult.ExitCode -ne 0) { throw "Gradle build failed with exit code $($gradleResult.ExitCode); do not install APK." }
$apk='app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path $apk)) { throw 'Build returned success without expected APK.' }
Write-Host "APK: $(Resolve-Path $apk)"
