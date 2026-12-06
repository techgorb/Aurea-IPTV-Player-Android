$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Invoke-CapturedNativeProcess.ps1')
if ([string]::IsNullOrWhiteSpace($env:USERPROFILE)) { throw 'USERPROFILE is not available; cannot locate the persistent Android debug signing key.' }
$keyStore = Join-Path $env:USERPROFILE '.android\debug.keystore'
if (-not (Test-Path -LiteralPath $keyStore)) {
    Write-Warning "No existing Android debug keystore was found at: $keyStore"
    Write-Host 'PASS: this is a new build machine; the Android Gradle Plugin will generate a local debug key during APK assembly.' -ForegroundColor Yellow
    Write-Host 'IMPORTANT: this new certificate will not update an app installed with a different debug key. To preserve app data, restore the old laptop debug.keystore before building. Otherwise, Android may require uninstalling the old app before installing this APK.' -ForegroundColor Yellow
    exit 0
}
$keyTool = Get-Command keytool.exe -ErrorAction SilentlyContinue
if (-not $keyTool -and $env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
    if (Test-Path -LiteralPath $candidate) { $keyTool = @{ Source = $candidate } }
}
if (-not $keyTool) { throw 'keytool.exe not found. Install/configure JDK 17 before building.' }
$keyToolArguments = '-list -v -keystore "{0}" -alias androiddebugkey -storepass android -keypass android' -f $keyStore
$keyToolResult = Invoke-CapturedNativeProcess -FilePath $keyTool.Source -Arguments $keyToolArguments
$outputText = $keyToolResult.StandardOutput + "`n" + $keyToolResult.StandardError
if ($keyToolResult.ExitCode -ne 0) { Write-Host $outputText; throw 'The persistent debug keystore could not be opened. No APK should be built.' }
$fingerprint = [regex]::Match($outputText, '(?i)SHA256:\s*([0-9A-F:]{32,})')
if (-not $fingerprint.Success) { throw 'Could not read the debug certificate SHA-256 fingerprint.' }
Write-Host "PASS: persistent Android debug signing key found. SHA-256: $($fingerprint.Groups[1].Value)" -ForegroundColor Green
Write-Host 'Keep this file permanently; all update APKs must be signed with this same key.'
