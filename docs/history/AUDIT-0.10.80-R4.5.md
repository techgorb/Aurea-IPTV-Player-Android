# Deep audit — AUREA IPTV Player 0.10.80 R4.5

## Reported failure

R4.4 failed Windows stage [9/12] with three requirements:

1. Player API-key entry must keep compact keyboard mode, support Done-to-save and move the action sheet above the IME.
2. The player must save and verify the API key off the main thread.
3. The subtitle-search button must be attached exactly once in order to avoid a duplicate-parent runtime exception.

## Root cause

The player API-key workflow had previously redirected users to Settings. This did not satisfy the intended in-player compact editor contract, even though Settings itself had encrypted key storage. The original stage-9 script also used broad checks (for example, finding `Dispatchers.IO` somewhere in the VLC Activity) rather than proving the key-save call was nested inside an IO context. That allowed Media3 and VLC paths to drift independently.

An older navigation regression also expected the retired redirect-to-Settings implementation. It was stale after adding the in-player editor and has been updated to test the current flow.

## Source corrections

### Media3 and VLC player paths

Both `MobilePlayerActivity` and `VlcFallbackActivity` now:

- Create the API-key EditText inside the same themed `PlayerActionSheet` used for audio/subtitle/options panels.
- Set `IME_ACTION_DONE`, `IME_FLAG_NO_EXTRACT_UI` and `IME_FLAG_NO_FULLSCREEN`.
- Focus the field and request the keyboard when the editor opens.
- Save from the Done action or the explicit Save & enable button.
- Execute `OpenSubtitlesClient.saveAndEnableApiKey(...)` within `withContext(Dispatchers.IO)`.
- Hide the keyboard and open subtitle search only after the secure save reports success.
- Observe IME insets through `ViewCompat.setOnApplyWindowInsetsListener` and call `PlayerActionSheet.updateImeInset(...)`.

Both Activities declare `windowSoftInputMode="adjustResize"`.

### Persistence and verification

`OpenSubtitlesClient.saveAndEnableApiKey` remains the canonical persistence path. It encrypts via `CredentialVault`, writes with synchronous `commit()`, enables only after a successful save, decrypts the key for equality verification, and checks the final enabled state. No plaintext fallback was introduced. The full operation is called from IO in both playback paths; player search configuration checks also run on IO.

### Duplicate view prevention

The player search button is created once, added to its panel once, and then receives the click listener. The VLC path follows the same pattern. The stage-9 script extracts each search-panel method block and requires exactly one matching `addView(searchButton...)` statement.

## Preflight improvements

`scripts/check-opensubtitles-settings.ps1` now extracts scoped blocks for the canonical client save routine and each player's API-key editor. It verifies:

- encryption, committed write, enable and read-back inside the canonical client save sequence;
- Done action calls the local save routine in both editors;
- compact IME flags and explicit keyboard request;
- both shared panels observe IME insets;
- player save call nested inside `withContext(Dispatchers.IO)` for each backend;
- `adjustResize` on both Activities;
- exactly-one search-button attachment in each search panel;
- Settings provider controls and release identity.

The test suite `tests/check-opensubtitles-settings.py` mirrors these requirements, including checking that the Windows preflight itself contains the stricter IO-scoped VLC and Media3 patterns.

## Regression audit

- 110/110 top-level Python regression scripts pass in four bounded batches.
- Stage-9 direct PowerShell-condition emulation passes 12/12.
- Stage-7 phone preflight: 49/49.
- Historical Media3 subtitle opt-in/Lint protection: 7/7.
- Unified UI/player controls: 70/70.
- VLC-first/recovery: 30/30.
- 21 Windows scripts ASCII-only; 32 Android XML resources parse.

## Build limitation

The actual PowerShell script and Android Gradle release build were not executed in this environment. PowerShell is unavailable; Android SDK Platform 36 is unavailable; Gradle 8.11.1 could not be downloaded because `services.gradle.org` was not resolvable. Thus the Windows 12-stage batch, Kotlin compilation, unit tests, real Android Lint and APK assembly remain unverified. This report distinguishes static source regression results from those release build gates.
