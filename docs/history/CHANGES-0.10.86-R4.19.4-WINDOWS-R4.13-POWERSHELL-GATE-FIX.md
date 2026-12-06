# AUREA IPTV Player 0.10.86 — R4.19.4

## R4.13 Stage 7 false failure corrected

The user's Windows Stage 7 output showed that the R4.13 Minimal Dark native UI PowerShell contract reported 13/14 checks. The failed check was not a missing invocation in the Windows build batch. It was a stale filename in the PowerShell assertion itself:

- Windows batch invocation: `check-0.10.80-r4.13-minimal-dark-native-ui.ps1`
- Incorrect PowerShell match: `check-0.10.84-r4.13-minimal-dark-native-ui.ps1`
- Corrected PowerShell match: `check-0.10.80-r4.13-minimal-dark-native-ui.ps1`

The script's two `IndexOf` ordering checks already used the correct `.80` filename. The stale `.84` match therefore guaranteed a false failure even though Stage [7/12] correctly invoked the script before Stage [8/12].

## Regression protection added

`tests/check-0.10.80-r4.13-minimal-dark-native-ui.py` now reads and validates the PowerShell gate itself. It asserts that:

1. The match expression uses the exact `.80` script filename invoked by the batch.
2. The obsolete `.84` filename is absent from the PowerShell gate.
3. The script-name ordering checks remain between Stage [7/12] and Stage [8/12].

This Python guard already runs in GitHub Actions. The corrected PowerShell script remains in the Windows Stage [7/12] sequence.

## Application/runtime changes

No Kotlin application runtime code, provider protocol behaviour, media playback behaviour or app version identity was changed in R4.19.4. This is a Windows preflight/test correction only. Application identity remains versionName `0.10.86`, versionCode `181`.
