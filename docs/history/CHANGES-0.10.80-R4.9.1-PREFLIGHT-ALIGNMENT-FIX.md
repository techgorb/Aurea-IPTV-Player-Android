# AUREA IPTV Player 0.10.80 — R4.9.1 stage-[7/12] preflight alignment repair

Source-only revision. Installed application identity remains `0.10.80` / `versionCode 171`.

## User-reported failures

The Windows stage-[7/12] check stopped with three messages despite the corresponding R4.9 implementations being present. Inspection found three obsolete source assumptions in `scripts/check-phone-regressions.ps1`.

### 1. Media-session notification contract

The old preflight required `MediaSession(this, "AUREA Playback")`, which belonged to the previous platform-session architecture. R4.9 uses `PlaybackKeepAliveService : MediaLibraryService`, creates a `MediaLibrarySession`, and posts a `Notification.MediaStyle` notification bound to `session.platformToken`. The notification exposes Play/Pause and Stop actions. The preflight now validates those actual elements instead of requiring a retired constructor.

### 2. Android Auto player-visibility guard

The old preflight required `setPlayerUiVisible` inside the service source. That setter is owned by the foreground player Activity/runtime. The service correctly calls `isPlayerUiVisible()` to avoid tearing down playback while the phone player remains visible. The preflight now checks the reader where it belongs.

### 3. Cross-season auto-next resolver

The old preflight expected `SeasonEpisodeOrder.isAfter`, a helper no longer used by the current resolver. The actual season-first implementation uses `nextAfter`, `nextConsecutiveAfter`, and completeness guards `isCompleteSequenceSet` / `isCompleteStalkerSeason`. The PowerShell gate now checks those shipped methods and guards.

## Permanent protection

Added `tests/check-0.10.80-r4.9.1-stage7-preflight-alignment.py`. It checks both sides of the contract: actual Kotlin implementation and exact PowerShell assertions. It also verifies that the 12-stage batch invokes the repaired gate and that CI runs the new regression. The existing phone preflight contract was expanded accordingly.

## No playback feature changes

The Kotlin playback/service implementation and R4.9 category policy are unchanged in this revision. The repair corrects release-gate assumptions; it does not claim to have performed an Android Gradle build or device verification.
