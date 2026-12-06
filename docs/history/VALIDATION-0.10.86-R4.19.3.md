# AUREA IPTV Player 0.10.86 — R4.19.3 validation report

## Candidate identity and package contents

- Application ID: `com.techgorb.iptvplayer.native`
- Version name/code: `0.10.86` / `181`
- Gradle wrapper: 8.11.1; wrapper JAR present (43,453 bytes)
- Android Gradle Plugin: 8.10.1
- Kotlin Gradle Plugin: 2.2.21
- Compile SDK 36; target SDK 34; min SDK 29; Java/Kotlin bytecode target 17
- Source ZIP only. No APK, AAB, signing key, raw PCAP or PCAPNG file.
- Test-only redacted catalogue-count CSV remains under `tests/`; it is not referenced by app runtime or resources.

## The two reported Stage 7 problems and their fixes

### A. The PCAP was reference-only

The previous iteration incorrectly carried TiviMate's literal User-Agent into AUREA runtime request profiles. That was not required by protocol compatibility and was removed. AUREA now uses its own default identity for API/M3U/media requests; source/playlist headers and explicit user overrides still take precedence. Identity content encoding remains on media transfers for stable byte ranges. No default `Icy-MetaData` header is sent; explicitly supplied safe headers may be retained by redirect policy.

The preflight message was changed from `TIVIMATE PCAP / VOD PREFLIGHT FAILED` to `REFERENCE-CAPTURE / VOD PREFLIGHT FAILED`. The production app source directory now contains no TiviMate or PCAP references. Raw captures are absent from the source tree/package.

### B. Range response preflight false failure

The actual `ProgressiveResumePolicy` used `responseBodyLength == declaredRangeBytes`. The Stage 7 PowerShell guard had the operand order reversed, so it falsely reported a defect even though the Kotlin logic was correct. The assertion now matches the real policy. The related test checks Content-Range parsing, requested range start, end/total boundaries, body-length agreement when declared, and final streamed-byte verification when the response length is unknown.

## Source-level / regression verification

| Gate | Result |
|---|---:|
| Python regression/preflight scripts | **131/131 passed** |
| Kotlin/JVM shell runners (`tests/run-*.sh`) | **50/50 passed** |
| Kotlin PSI syntax audit | **242 application/test Kotlin files parsed** |
| CI local script references | **133/133 present** (92 Python + 41 shell) |
| Windows batch PowerShell invocations | **24/24 files present** |
| Windows batch stages | **12/12 stage markers present** |
| PowerShell/CMD encoding checks | **36/36 ASCII-only** |
| Gradle configuration/dependency audit | **PASS** |
| Release and mobile structural audits | **PASS** |
| Reference-capture boundary audit | **PASS; no raw PCAP/PCAPNG and no runtime impersonation** |
| ZIP integrity/SHA-256 and extracted-archive checks | **PASS** |

The 50 Kotlin/JVM shell runners cover request profiles, VOD range/resume, redirect policy, M3U parsing and URL normalization, Xtream catalogue/companion/API capability/VOD extension/path rules, provider authentication/refresh, Stalker handshake/catalogue/VOD/search/paging/captured-wire/secondary membership, EPG/XMLTV, subtitles, backup, player/network/episode ordering, and download/usage policies. A handful of fake/stub test sources emit harmless compiler warnings about unused parameters or continuation parameter names; all corresponding test processes returned success.

Additional focused checks passed:

- Request profiles: AUREA-owned API/M3U/media identity, no reference-app impersonation, identity media encoding.
- Download User-Agent policy: AUREA default with provider, playlist, Match Player and Custom overrides.
- Progressive resume policy: byte-range planning, validators/overlap and body-byte validation.
- M3U/Xtream selected-catalogue: authenticated `get.php` companion, fail-closed staging, retained previous library, direct signed M3U URL authority.
- Reference-capture VOD contract: 22/22 checks.
- Build-gate completeness: 133 CI paths, 24 PowerShell paths and all 12 Windows stages checked.
- Windows script encoding: 36 files checked.

## Windows/Gradle/Android execution not completed in this environment

The following have **not** been executed successfully here and are not claimed as passed:

- Running the 12-stage `.bat` under Windows PowerShell.
- Android Gradle Kotlin type compilation and Android unit tests.
- Official Android `lintDebug`.
- `assembleDebug`, APK signing, installation or update verification.
- Real provider/network testing or physical-device playback.

`./gradlew --version --no-daemon --stacktrace` attempted to download Gradle 8.11.1 and failed with `UnknownHostException: services.gradle.org`. There is no Android SDK Platform `android.jar` in this authoring environment (`ANDROID_HOME`/`ANDROID_SDK_ROOT` are unset), and neither `powershell.exe` nor `pwsh` is installed. Kotlin PSI and standalone Kotlin/JVM tests are not substitutes for Android type compilation or official Android Lint.

## New-laptop signing key warning

The Windows Stage 10 preflight refuses to build if `%USERPROFILE%\.android\debug.keystore` is missing. To update an existing app on the phone, copy the original keystore from the previous laptop and compare its SHA-256 fingerprint. For a clean install only, a new standard debug keystore can be generated using the `keytool` command in `START-HERE-0.10.86-R4.19.3.txt`. Do not replace the old key if the phone must retain its existing app installation/data.

## Release status

R4.19.3 corrects the false Range preflight failure, removes reference-app identity spoofing, keeps raw capture files outside the app/package, and passes the available source, Kotlin/JVM, CI-path, Windows-script static and archive checks. **It is not an Android-build-verified APK release.** The new laptop must still run the full Windows batch through all 12 stages, the actual Gradle compile/unit tests/official Lint/APK assembly, and phone verification. No APK is included or claimed to have been built.
