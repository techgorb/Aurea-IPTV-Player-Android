# AUREA IPTV Player 0.10.80 R4.8.1 — validation report

## Release identity

- Android `versionName`: `0.10.80`
- Android `versionCode`: `171`
- Source revision: `R4.8.1` (stage [7/12] false-preflight repair)
- Complete Android Studio source project; no APK included

## Reported Windows failure fixed

The user's R4.8 Windows output showed two stage-[7/12] false failures:

1. LibVLC options had `Aspect ratio · <mode>` while the preflight still expected
   the retired `Picture size` label.
2. PowerShell 5.1 read UTF-8 Kotlin source using the ANSI default code page,
   corrupting the `♥` and `♡` characters before the favourite-contract checks.

The preflight now uses the current Aspect ratio label, explicit UTF-8 .NET file
reads, and guarded source-block extraction. New checks cover the exact cases.

## Checks passed

- **113/113** existing `tests/check-*.py` regression scripts passed individually.
- **52/52** phone preflight contract assertions passed, including UTF-8 source
  reading, current LibVLC/Media3 Aspect ratio parity and guarded extraction.
- **70/70** native OTT UI / shared-player / gesture / resource contracts passed.
- **223/223** Kotlin files parsed with Kotlin PSI; zero syntax issues.
- **33/33** Android manifest/resource XML files parsed successfully.
- Windows script encoding regression passed; all PowerShell/CMD build scripts
  remain ASCII-only.
- `scripts/mobile-release-audit.py` passed its source checks.
- `scripts/release-audit.py` passed its source checks.
- Build-gate audit confirmed all 109 CI-local Python/shell references exist,
  four PowerShell release-identity gates match 0.10.80 / code 171, and all ten
  PowerShell scripts referenced by the Windows batch exist.
- ZIP CRC/integrity and SHA-256 verified after packaging.

## Not run / not claimed

This environment does not provide Windows PowerShell 5.1, Android SDK Platform
36, or a cached Gradle 8.11.1 distribution. Therefore it did **not** run:

- the actual `BUILD-IPTV-PLAYER-WINDOWS.bat` on Windows;
- Android Gradle `:app:compileDebugKotlin`;
- Gradle unit tests;
- Android `:app:lintDebug`;
- `:app:assembleDebug` or APK signing;
- installation or Samsung S25 playback/UI tests.

The PowerShell stage-7 code and regex contracts were inspected and statically
validated, but only the user's Windows machine can confirm the actual stage-
[7/12] execution. Do not install unless all twelve stages report
`BUILD SUCCESSFUL`.
