# AUREA IPTV Player 0.10.84 — R4.18.2 Windows preflight repair

## User-reported issue

The Windows build reached Stage 7 and failed the check:

`Stalker portal cookies and bearer tokens are not copied into media headers`

## Root cause

The Stalker media request helper contains an explanatory comment saying portal cookies and bearer tokens are deliberately **not** copied into provider-issued media/CDN requests. The PowerShell check used case-insensitive `-notmatch` against the complete source file. It therefore matched the word `cookies` inside the comment and incorrectly reported a production-code violation.

The Kotlin helper only retains headers explicitly present on the provider-issued media URL and adds the MAG-compatible `User-Agent` and `X-User-Agent` defaults. It does not obtain portal session cookies or bearer tokens or inject them into media requests. A separate unit fixture confirms that provider-supplied media URL headers can remain intact without copying the portal session.

## Change

- Updated `tests/check-0.10.82-provider-routing.ps1` to remove Kotlin block and line comments before searching executable code for Cookie/Authorization injection.
- Updated the corresponding Python source contract with the same comment-aware behavior.
- Left production playback/provider code and app identity unchanged.
- Retained the Gradle wrapper JAR in the complete source package.

## Verification

- `tests/check-0.10.82-provider-routing.py`: 37/37 passed.
- `tests/check-0.10.84-provider-refresh-recovery.py`: run separately for this package.
- `tests/run-provider-refresh-retry-policy-tests.sh`: run separately for this package.
- Windows PowerShell is not installed in the authoring environment; the corrected `.ps1` and full 12-stage Windows build still require execution on the user's laptop.
- No Android compilation, official Lint, APK assembly, signing, installation or physical-device result is claimed by this patch.
