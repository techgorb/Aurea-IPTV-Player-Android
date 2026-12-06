# AUREA IPTV Player 0.10.99

## Stalker counts (same method as 0.10.85)
- **Cause:** in 0.10.95 I switched off the background job that opens page 1 of every category. I took it for a full download, but it was the light "category warm-up" (one request per category, the same pattern as TiviMate in your capture). Without it, only the header totals were left, and some portals put a page-style figure there.
- **Fix:** the warm-up is back. It runs in the background after setup and refresh, and never blocks adding a source.
- Counts use 0.10.85's own rules:
  - a dedicated Movies or Series section total when the portal reports one;
  - otherwise the sum of the per-category totals, shown with "~" because categories can overlap.
- The source list updates once the warm-up finishes (reopen Settings › Sources).

## Android Auto
- **Buttons on the car screen:**
  - Play/Pause.
  - Previous/Next channel while watching Live TV.
  - Back 10 s / Forward 10 s for movies and episodes, and for Live channels that allow rewinding.
- **Always available in the car:** while Android Auto is connected, the media session is kept for anything playing, even if Background play is off for that type, so the car always shows controls.
- **Browsing:** Android Auto can browse Live TV channels and play them as audio (cars don't show video).
- Android Auto connections are recorded in the App log (AUTO).
- **Sideloaded APK:** Android Auto only lists apps installed from Play unless you enable it. On the phone: Android Auto settings → tap "Version" 10 times to unlock developer settings → ⋮ → Developer settings → turn on "Unknown sources". Then reconnect to the car.
