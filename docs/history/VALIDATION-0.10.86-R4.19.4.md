# Validation — AUREA IPTV Player 0.10.86 / R4.19.4

## Scope

R4.19.4 corrects a false failure in the R4.13 Minimal Dark native UI PowerShell regression gate. No production Kotlin or Android resource code changed.

## Checks run on this revision

- R4.13 Minimal Dark source/PowerShell contract: **27/27 passed**.
- R4.10 Minimal Dark compatibility guard: **24/24 passed**.
- Build-gate completeness: **133 CI-local Python/shell references and 24 Windows PowerShell script references resolved; all 12 Windows stage markers and all four release identity checks passed**.
- Windows batch reference audit: **24/24 PowerShell script paths exist**.
- Windows Stage [7/12] audit: **16/16 PowerShell gate paths exist** and the R4.13 gate is ordered between Stage [7/12] and Stage [8/12].
- Windows script encoding: **36/36 ASCII-only scripts passed**.
- Release audit: source/resource/navigation/player checks passed. Android Gradle compilation, APK generation/install and device tests are explicitly marked NOT VERIFIED.
- Mobile release audit: source/preflight checks passed. Android Gradle type compilation, APK generation/install and device tests are explicitly marked NOT VERIFIED.
- Fresh archive integrity and SHA-256 sidecar verification: passed after packaging.
- Fresh extraction audit: targeted R4.13, R4.10, build-gate, encoding and release-audit checks passed from the extracted package.

## Previously completed validation carried forward

R4.19.3 validation recorded 131/131 Python regression contracts, 50/50 Kotlin/JVM shell runners and Kotlin PSI syntax parsing of 242 Kotlin files. R4.19.4 changes only the R4.13 PowerShell preflight and its Python static contract; it does not change application Kotlin code. The full 131-test suite was attempted again during this corrective pass, but the combined execution exceeded the hosted execution window. Therefore this report does **not** claim a fresh 131/131 rerun for R4.19.4.

## Not run / not verified

This environment has no PowerShell runtime, Android SDK or usable Gradle distribution cache, and cannot resolve `services.gradle.org`. Consequently the following were not executed in this environment:

- Actual execution of the Windows PowerShell Stage [7/12] script (the corrected expression and its ordering are statically verified; the live 14/14 PowerShell result must be confirmed on Windows).
- Android Gradle Kotlin type compilation.
- Gradle unit-test task.
- Official Android Lint task.
- Debug APK assembly/signing/install.
- Physical device playback, downloads or provider tests.

Do not treat the source/static contracts as a substitute for these tasks. The release is not described as APK-build-verified until the Windows 12-stage script completes all mandatory Gradle tasks.
