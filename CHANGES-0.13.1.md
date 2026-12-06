# AUREA IPTV Player 0.13.1

Install it over 0.13.0. There's no need to clear data.

## Gemini "error 503" (servers busy)
- **What it means:** 503 is Google telling the app its servers are overloaded for the moment. It's not a problem with your key or the app, and it's common on the free tier.
- **What AUREA does now:**
  - Waits briefly and retries twice (after about 1.5 and 4 seconds).
  - If it's still busy, tries up to three other Gemini "flash" models your key can use.
  - If they're all busy, shows "Gemini is busy right now… try again in a minute"; smart search and normal search keep working.
- **Key test:** "Save & test" no longer makes a busy service look like a bad key. It saves the key and says Google is busy, so AI search starts working as soon as Google recovers.
- **App log:** a new line `AI KEY_SAVED_SERVICE_BUSY` records when that happens (no key or search text).
