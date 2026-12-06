# AUREA IPTV Player 0.10.79

**Version:** 0.10.79  
**versionCode:** 170  
**Application ID:** `com.techgorb.iptvplayer.native`

## 1. Background playback now matches GPTv50 defaults

- Live TV, Movies and Series retain three independent background-play preferences.
- A missing preference now defaults to `false`, matching GPTv50's `bgPlayLive`,
  `bgPlayMovie` and `bgPlaySeries` defaults.
- Explicitly saved preferences are not overwritten by the upgrade.
- Settings copy now says background playback is off by default and explains that
  enabling/disabling one category does not change the other two.
- The Media3 foreground-service path remains in use for a category whose background
  playback is enabled. This keeps its notification/media-session route separate from
  LibVLC sessions, which do not provide the same background-service attachment.

## 2. Xtream 404 recovery uses provider-owned media location

- The 0.10.78 recovery asked for an alternate extension. When the provider's detail
  response contained the same extension as the catalogue item, no new URL could be
  generated.
- On a movie HTTP 404, AUREA now requests `get_vod_info` and reads both
  `movie_data.stream_id` and `movie_data.container_extension`.
- For a series episode HTTP 404, AUREA requests `get_series_info`, finds the selected
  episode in the returned season arrays, and reads its episode ID and extension.
- The URL builder validates the provider-returned media locator and constructs the
  matching `/movie/...` or `/series/...` path. No guessed `.mp4`, `.mkv`, `.avi`,
  `.ts`, `.mov` or `.m4v` cycling is performed.
- If the provider response resolves to the same URL, AUREA does not loop/retry the
  same failing URL. The error remains visible/diagnosable.
- The provider stream ID remains a transport locator only. The saved MediaEntry ID,
  UID, favorites, history, resume identity, subtitle association and download identity
  are not replaced by the refreshed provider stream ID. Only a changed valid extension
  is persisted to the local media row.

## 3. Download recovery follows the same Xtream location correction

- On the initial progressive download probe's HTTP 404, the worker resolves the same
  provider-owned ID/extension pair and performs one changed-URL-only probe retry.
- The existing selected download User-Agent policy is reapplied after URL refresh.
- `Accept-Encoding: identity`, redirect policy, cross-host credential stripping,
  range/resume and durable progress handling remain in place.
- Provider lookup errors, cancellation and same-URL results do not trigger repeated
  arbitrary retries.

## 4. Carried-forward fixes and release identity

- New Android version identity is `0.10.79` / code `170` so it can upgrade an installed
  0.10.78 / code 169 build.
- Retains AGP 8.10.1, Gradle 8.11.1, Kotlin Gradle Plugin 2.2.21, compileSdk 36,
  targetSdk 34, minSdk 29, Java/Kotlin target 17 and LibVLC 3.7.7.
- Retains the prior fixes for the compileSdk 36 AAR metadata requirement, the
  `PlaybackRecoveryManager.resolveUrl()` context-parameter compiler error, the
  `VlcFallbackActivity.speedButton` declaration/initialization, Media3 `UnstableApi`
  annotations, Windows PowerShell literal-source version checks, all four release
  identity gates, and clean stale-APK removal on build failure.
- Adds `tests/check-0.10.79-xtream-media-location-recovery.py` to CI and Windows
  regression preflight. The existing 0.10.78 background-isolation check now also
  asserts the OFF-by-default semantics.

## 5. Known verification boundary

The source and isolated regression checks do not prove that the provider will accept
the refreshed URL in the user's account. The available TiviMate captures show successful
`get_vod_info` responses and a movie request using the returned `mkv` extension,
followed by a provider redirect to a CDN. In the inspected captured titles, the API
`stream_id` matched the requested `vod_id`; therefore the newly added authoritative-ID
retry is defensive and may not change the URL for every title. If 0.10.79 still receives
404 for the same item, the next required evidence is the sanitized generated route
shape, HTTP status and redirect outcome (never credentials or full URLs).

The player remains based on two internal playback Activities for LibVLC and Media3;
therefore a complete single-controller/single-surface UI unification is not claimed
by this release. Background-enabled sessions remain on Media3, as before.
