# AUREA 0.10.80 — R4.13.1
## Stage [7/12] regression-preflight alignment repair

### 1. Shared player sheet token

`PlayerActionSheet` previously used a literal translucent surface colour while the Windows preflight still expected a different, retired colour literal. The two player backends already instantiated the same `UnifiedPlayerChrome` and `PlayerActionSheet`; the failure was the stale colour assertion, not separate player implementations.

R4.13.1 adds `MobileUi.PANEL_OVERLAY` as a named Minimal Dark surface token and uses it in the shared action sheet. The visual colour is preserved. Regression checks now test the shared token and the two shared player renderers rather than a historical literal.

### 2. Settings landing-page preflight

The preflight still required the old R4.8 category-grid implementation and its legacy strings (`categoryGridRow`, `Make AUREA feel right for you`, `SETTINGS CATEGORIES`). R4.13 uses the latest supplied Minimal Dark prototype as its reference, whose Settings screen is a clean single-column list.

The gate now verifies:
- the `Make it yours` eyebrow and Settings heading;
- category-row click navigation;
- the Connections, Downloads & storage, Library & artwork, Subtitles, Playback, and Security & privacy sections.

The source implementation retains the six existing Settings sections; no feature or section was removed to silence the guard.

### 3. Historical contract updates

The broader regression suite contained additional stale implementation-level assertions. These were updated only where the current source provides the equivalent or stronger behaviour:
- Add Source back navigation returns from provider details to the source-type chooser for a new source, while edit mode exits the screen.
- The floating mini-player is retained while a player snapshot exists and a recoverable/connecting player has not ended; the old `currentMediaItem == null` rejection is not the current contract.
- TMDB performs a bounded two-pass title-variant search (up to 8 initial variants, then up to 16 more when title similarity is weak), even when a provider external ID is present. The check now tests that actual bounded strategy.
- Live TV source selection is a grouped multi-select dialog with All sources, provider checkboxes and per-provider category selections. It is not the old single-selection dropdown expected by a legacy assertion.

### 4. Resource policy

No WebView, Compose migration, new Gradle dependency, continuous animation, shader, blur layer or other heavy runtime UI component was added. The app remains a native Android view-based application.

### 5. Versioning

Version name remains `0.10.80`, version code remains `175`. The R4.13 package had failed at stage [7/12] and had not produced a successful APK; keeping the same code allows this source correction to replace that unbuilt candidate without forcing an unnecessary version bump.
