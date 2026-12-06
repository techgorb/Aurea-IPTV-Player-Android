$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$rootBuild = Get-Content -LiteralPath (Join-Path $root 'build.gradle.kts') -Raw
$appBuild = Get-Content -LiteralPath (Join-Path $root 'app\build.gradle.kts') -Raw
$settings = Get-Content -LiteralPath (Join-Path $root 'settings.gradle.kts') -Raw
$wrapper = Get-Content -LiteralPath (Join-Path $root 'gradle\wrapper\gradle-wrapper.properties') -Raw
$workflow = Get-Content -LiteralPath (Join-Path $root '.github\workflows\android-phone-build.yml') -Raw
$problems = [System.Collections.Generic.List[string]]::new()
. (Join-Path $PSScriptRoot 'Invoke-CapturedNativeProcess.ps1')

$agpMatch = [regex]::Match($rootBuild, 'id\("com\.android\.application"\)\s+version\s+"([^"]+)"')
$kotlinMatch = [regex]::Match($rootBuild, 'id\("org\.jetbrains\.kotlin\.android"\)\s+version\s+"([^"]+)"')
$gradleMatch = [regex]::Match($wrapper, 'distributionUrl=.*gradle-([0-9]+(?:\.[0-9]+){1,2})-bin\.zip')
if (-not $agpMatch.Success) { $problems.Add('Android Gradle Plugin version declaration is missing.') }
if (-not $kotlinMatch.Success) { $problems.Add('Kotlin Android Gradle Plugin version declaration is missing.') }
if (-not $gradleMatch.Success) { $problems.Add('Gradle wrapper distribution version cannot be determined.') }

$agp = if ($agpMatch.Success) { $agpMatch.Groups[1].Value } else { '' }
$kotlin = if ($kotlinMatch.Success) { $kotlinMatch.Groups[1].Value } else { '' }
$gradle = if ($gradleMatch.Success) { $gradleMatch.Groups[1].Value } else { '' }
# LibVLC 3.7.7 declares minCompileSdk 36. AGP 8.10 supports API 36 and
# requires Gradle 8.11.1. KGP 2.2.21 fully supports Gradle 8.11.1 / AGP 8.10.1.
if ($agp -ne '8.10.1') { $problems.Add("Expected Android Gradle Plugin 8.10.1; found '$agp'.") }
if ($kotlin -ne '2.2.21') { $problems.Add("Expected Kotlin Gradle Plugin 2.2.21 for the selected AGP; found '$kotlin'.") }
if ($gradle -ne '8.11.1') { $problems.Add("Expected Gradle wrapper 8.11.1 for AGP 8.10.x; found '$gradle'.") }

if ($appBuild -notmatch 'compileSdk\s*=\s*36') { $problems.Add('compileSdk must be Android API 36 for LibVLC 3.7.7.') }
$sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { '' }
if (-not $sdkRoot -or -not (Test-Path -LiteralPath (Join-Path $sdkRoot 'platforms\android-36\android.jar'))) { $problems.Add('Android SDK Platform 36 is missing; install Android 16 / API 36 in SDK Manager.') }
if (-not $sdkRoot -or -not (Test-Path -LiteralPath (Join-Path $sdkRoot 'build-tools\35.0.0\aapt.exe'))) { $problems.Add('Android SDK Build Tools 35.0.0 are missing; install Build Tools 35.0.0 in SDK Manager.') }
if ($appBuild -notmatch 'minSdk\s*=\s*29') { $problems.Add('minSdk must remain 29.') }
if ($appBuild -notmatch 'sourceCompatibility\s*=\s*JavaVersion\.VERSION_17' -or $appBuild -notmatch 'targetCompatibility\s*=\s*JavaVersion\.VERSION_17' -or $appBuild -notmatch 'jvmTarget\.set\(JvmTarget\.JVM_17\)') { $problems.Add('Java source/target and typed Kotlin compilerOptions JVM target must all be 17.') }
if ($settings -notmatch 'google\(\)' -or $settings -notmatch 'mavenCentral\(\)' -or $settings -notmatch 'gradlePluginPortal\(\)') { $problems.Add('Plugin and dependency repositories must include Google Maven, Maven Central and the Gradle Plugin Portal.') }
if (-not (Test-Path -LiteralPath (Join-Path $root 'gradlew.bat')) -or -not (Test-Path -LiteralPath (Join-Path $root 'gradle\wrapper\gradle-wrapper.jar'))) { $problems.Add('Gradle wrapper launchers or wrapper JAR are missing.') }

$core = [regex]::Match($appBuild, 'implementation\s*\(\s*"androidx\.media3:media3-exoplayer:([^" ]+)"\s*\)')
if ($appBuild -notmatch 'org\.videolan\.android:libvlc-all:3\.7\.7') {
    $problems.Add('LibVLC Android first-choice player dependency must be pinned to stable 3.7.7.')
}
if (-not $core.Success) {
    $problems.Add('Media3 core ExoPlayer dependency is missing.')
} else {
    $media3Version = $core.Groups[1].Value
    $requiredMedia3 = @('media3-exoplayer-hls', 'media3-exoplayer-dash', 'media3-exoplayer-smoothstreaming', 'media3-exoplayer-rtsp', 'media3-datasource-okhttp', 'media3-database', 'media3-common', 'media3-datasource', 'media3-extractor', 'media3-ui')
    foreach ($module in $requiredMedia3) {
        $coordinate = 'androidx.media3:{0}:{1}' -f $module, $media3Version
        $pattern = 'implementation\s*\(\s*"' + [regex]::Escape($coordinate) + '"\s*\)'
        if ($appBuild -notmatch $pattern) { $problems.Add("Missing or misaligned required Media3 dependency: $coordinate") }
    }
    $media3Lines = [regex]::Matches($appBuild, 'implementation\s*\(\s*"androidx\.media3:[^"]+"\s*\)')
    foreach ($line in $media3Lines) {
        if ($line.Value -notmatch (':' + [regex]::Escape($media3Version) + '"\s*\)$')) { $problems.Add("Media3 artifact does not share core version $media3Version`: $($line.Value)") }
    }
}

# Prove that stderr is captured as data (not a terminating PowerShell error),
# batch files are wrapped with cmd.exe correctly, and non-zero exit codes survive.
$probeBatch = Join-Path ([System.IO.Path]::GetTempPath()) ('iptv-native-capture-{0}.cmd' -f [guid]::NewGuid().ToString('N'))
try {
    $probeBatchText = "@echo off`r`necho IPTV_STDOUT_PROBE`r`necho IPTV_STDERR_PROBE 1>&2`r`nif /I `"%~1`"==`"nonzero`" exit /b 23`r`nexit /b 0`r`n"
    [System.IO.File]::WriteAllText($probeBatch, $probeBatchText, [System.Text.Encoding]::ASCII)
    $captureProbe = Invoke-CapturedNativeProcess -FilePath $probeBatch
    if ($captureProbe.ExitCode -ne 0 -or $captureProbe.StandardOutput -notmatch 'IPTV_STDOUT_PROBE' -or $captureProbe.StandardError -notmatch 'IPTV_STDERR_PROBE') {
        $problems.Add('Native-process capture self-test failed to capture separate stdout/stderr streams from a .cmd file with exit code 0.')
    }
    $exitProbe = Invoke-CapturedNativeProcess -FilePath $probeBatch -Arguments 'nonzero'
    if ($exitProbe.ExitCode -ne 23) {
        $problems.Add("Native-process capture self-test did not preserve .cmd exit code 23; received $($exitProbe.ExitCode).")
    }
} finally {
    if (Test-Path -LiteralPath $probeBatch) { Remove-Item -LiteralPath $probeBatch -Force -ErrorAction SilentlyContinue }
}


# Refuse an unsupported JDK before Gradle emits a much noisier AGP failure.
# java -version writes to STDERR on a normal successful invocation. Capture it
# with System.Diagnostics.Process so PowerShell's ErrorActionPreference cannot
# turn that expected stream into a terminating NativeCommandError.
$javaMajor = 0
$javaCommand = Get-Command java.exe -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $javaCommand) {
    $problems.Add('Java executable was not found on PATH. Configure JAVA_HOME to a supported JDK.')
} else {
    $javaResult = Invoke-CapturedNativeProcess -FilePath $javaCommand.Source -Arguments '-version'
    $javaText = $javaResult.StandardOutput + "`n" + $javaResult.StandardError
    $javaVersionMatch = [regex]::Match($javaText, 'version "([0-9]+)')
    if ($javaResult.ExitCode -ne 0 -or -not $javaVersionMatch.Success) {
        $problems.Add('A working Java runtime could not be queried. ' + $javaText.Trim())
    } else {
        $javaMajor = [int]$javaVersionMatch.Groups[1].Value
        if ($javaMajor -lt 17 -or $javaMajor -gt 22) { $problems.Add("Gradle 8.11.1 / AGP 8.10.1 release gate is pinned to JDK 17 through 22; found Java $javaMajor. Install a supported JDK in that range.") }
    }
}
if ($appBuild -notmatch 'applicationId\s*=\s*"com\.techgorb\.iptvplayer\.native"' -or $appBuild -notmatch 'versionCode\s*=\s*181' -or $appBuild -notmatch 'versionName\s*=\s*"0\.10\.86"') { $problems.Add('Unexpected application ID or candidate version; expected com.techgorb.iptvplayer.native / 0.10.86 / code 181.') }

# Prevent stale per-task version assertions or missing local test files from
# surviving until the later [7/12] or [8/12] Windows build gates.
foreach ($gateName in @('check-gradle-build-config.ps1', 'check-offline-media-downloads.ps1', 'check-opensubtitles-settings.ps1', 'check-phone-regressions.ps1')) {
    $gatePath = Join-Path $PSScriptRoot $gateName
    if (-not (Test-Path -LiteralPath $gatePath)) {
        $problems.Add("Required Windows release gate is missing: $gateName")
        continue
    }
    $gateText = Get-Content -LiteralPath $gatePath -Raw
    # Child gates contain PowerShell regex literals. Inspect their source text
    # literally; applying -match to the source would interpret the backslashes
    # and falsely reject every valid gate, including this script itself.
    $versionCodeGuard = "-notmatch 'versionCode\s*=\s*181'"
    $versionNameGuard = '-notmatch ''versionName\s*=\s*"0\.10\.86"'''
    if (-not $gateText.Contains($versionCodeGuard) -or -not $gateText.Contains($versionNameGuard)) {
        $problems.Add("Windows release gate does not enforce 0.10.86 / code 181: $gateName")
    }
}
$localRefs = [regex]::Matches($workflow, '(?:tests|scripts)/[A-Za-z0-9_./-]+\.(?:py|sh)')
foreach ($reference in $localRefs) {
    if (-not (Test-Path -LiteralPath (Join-Path $root $reference.Value))) {
        $problems.Add("CI workflow references a missing local script: $($reference.Value)")
    }
}
if ($problems.Count) {
    Write-Host 'GRADLE BUILD CONFIG PREFLIGHT FAILED:' -ForegroundColor Red
    $problems | ForEach-Object { Write-Host " - $_" -ForegroundColor Red }
    exit 1
}
Write-Host ('PASS: AGP {0} + Gradle {1} + Kotlin Gradle Plugin {2}; JDK {3}; supported runtime range 17-22; API 36 compile / Java 17 bytecode; all required Media3 modules aligned at {4}; repositories, wrapper and release identity verified.' -f $agp, $gradle, $kotlin, $javaMajor, $media3Version) -ForegroundColor Green
