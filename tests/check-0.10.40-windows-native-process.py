#!/usr/bin/env python3
"""Guard Windows build preflight against PowerShell native-stderr false failures."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
config = (ROOT / "scripts/check-gradle-build-config.ps1").read_text(encoding="ascii")
signing = (ROOT / "scripts/check-debug-signing-key.ps1").read_text(encoding="ascii")
helper = (ROOT / "scripts/Invoke-CapturedNativeProcess.ps1").read_text(encoding="ascii")
standalone = (ROOT / "scripts/build-native-debug.ps1").read_text(encoding="ascii")
builder = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="ascii")
app = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
errors = []

def require(condition: bool, message: str) -> None:
    if not condition:
        errors.append(message)

require("Invoke-CapturedNativeProcess.ps1" in config, "Gradle config preflight does not load the safe process-capture helper.")
require("Invoke-CapturedNativeProcess -FilePath $javaCommand.Source -Arguments '-version'" in config, "Java version must be captured through ProcessStartInfo, not PowerShell's native stderr stream.")
require("& java -version 2>&1" not in config, "Fragile java -version stderr redirection remains.")
require("$javaResult.StandardError" in config and "$javaResult.ExitCode" in config, "Java stdout/stderr and process exit code are not checked separately.")
require("IPTV_STDOUT_PROBE" in config and "IPTV_STDERR_PROBE" in config, "Windows preflight does not self-test separate stdout/stderr capture on the actual host.")
require(config.index("# Prove that stderr is captured") < config.index("# Refuse an unsupported JDK"), "The native-process self-test must run before invoking java -version.")
require("exit /b 23" in config and "$exitProbe.ExitCode -ne 23" in config, "Windows preflight does not verify real non-zero child exit-code propagation.")
require("$extension -ieq '.bat'" in helper and "$extension -ieq '.cmd'" in helper and "cmd.exe" in helper, "Process helper must correctly wrap batch files through cmd.exe.")
require("ReadToEndAsync()" in helper and "RedirectStandardError = $true" in helper and "RedirectStandardOutput = $true" in helper, "Native process helper must drain both redirected pipes concurrently.")
require("$ErrorActionPreference = 'Stop'" in config, "Strict preflight error handling should remain enabled.")
require("Invoke-CapturedNativeProcess" in signing and "2>&1" not in signing, "Keytool preflight must use safe process capture as well.")
require("Invoke-CapturedNativeProcess" in standalone and "$gradleResult.ExitCode" in standalone, "Standalone debug builder must not rely on PowerShell native stderr semantics.")
require("versionCode = 181" in app and 'versionName = "0.10.86"' in app, "Candidate identity must be 0.10.86 / code 181.")
require("check-gradle-build-config.ps1" in builder and "build-phone-release.ps1" in builder, "Main Windows build must preserve the preflight and mandatory Gradle release gates.")

if errors:
    print("FAIL: Windows native-process capture regression")
    for error in errors:
        print(" -", error)
    sys.exit(1)
print("PASS: PowerShell captures Java/keytool/Gradle native streams without treating successful STDERR output as a terminating error; candidate 0.10.86 / code 181.")
