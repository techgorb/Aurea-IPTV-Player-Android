#!/usr/bin/env python3
"""R4.12 checks for Live/VOD hand-off, floating player, TMDB repair and preserved AUREA features."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(rel: str) -> str:
    path = SRC / rel
    if not path.is_file():
        raise AssertionError(f"Missing required source: {path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")

checks: list[tuple[str, bool]] = []
def check(name: str, ok: bool) -> None:
    checks.append((name, bool(ok)))

live = read("ui/MobileLiveActivity.kt")
nav = read("ui/MobileNavigation.kt")
player = read("ui/MobilePlayerActivity.kt")
runtime = read("ui/PlayerBackgroundRuntime.kt")
service = read("ui/PlaybackKeepAliveService.kt")
settings = read("ui/MobileSettingsActivity.kt")
opensub = read("data/OpenSubtitlesClient.kt")
downloads = read("ui/DownloadsActivity.kt")
vod_details = read("ui/MobileVodDetailsActivity.kt")
tmdb = read("data/TmdbClient.kt")
tmdb_policy = read("data/TmdbMatchPolicy.kt")

# Live foreground preview hand-off and landscape/portrait interaction.
check("Live full-screen action is implemented and uses the selected channel", 
      "private fun openFullScreenPlayer()" in live and
      "val channel = selectedChannel" in live and
      "Intent(this, MobilePlayerActivity::class.java)" in live)
check("Live transfers its current preview session instead of starting a duplicate stream",
      "PlayerBackgroundRuntime.keep(active, activeSource, channel, previewResolvedUrl, previewMimeType)" in live and
      "handingOffToFullPlayer = true" in live and
      "LIVE_PREVIEW_HANDED_TO_FULL_PLAYER" in live)
check("Live Activity does not cancel/release the transferred preview while full player takes ownership",
      "if (handingOffToFullPlayer && previewPlayer != null && PlayerBackgroundRuntime.player() === previewPlayer)" in live and
      "val retainBackground = shouldRetainLivePreviewInBackground() ||" in live)
check("Live screen reattaches a retained player or re-tunes after an ineligible foreground session is released",
      "PlayerBackgroundRuntime.snapshot()?.takeIf" in live and
      "Re-tune the selected channel rather than attaching a stale player" in live)
check("Provider visibility controls remain separate from global source enablement",
      "LiveBrowsePreferences.setVisibleSourceIds" in live and
      "SourceSelection.setEnabled" not in live)
check("Source categories stay grouped per provider with searchable channel rows and horizontal guide timeline",
      "categoriesBySource[provider.id]" in live and "Search channels in selected categories" in live and
      "HorizontalScrollView(this)" in live)

# Floating mini-player can appear while provider URL/media item is still resolving.
check("Floating mini-player is not hidden just because the retained player has no MediaItem yet",
      "active.playbackState == Player.STATE_ENDED || active.currentMediaItem == null" not in nav and
      "active.playbackState == Player.STATE_ENDED)" in nav)
check("Floating mini-player shows a connecting state and disables transport until media is ready",
      'MobileUi.text(activity, "CONNECTING"' in nav and
      'miniStatus?.text = when (player.playbackState)' in nav and
      'isEnabled = ready' in nav)
check("Floating mini-player follows MediaItem transition and playback-state callbacks",
      "onMediaItemTransition" in nav and "onPlaybackStateChanged(playbackState: Int) = renderMiniPlayer()" in nav)
check("Single retained runtime still owns player, source, item and playback session metadata",
      "data class Snapshot(" in runtime and "fun keep(" in runtime and
      "fun snapshot(): Snapshot?" in runtime)
check("Foreground media service enforces per-source/category policy and reports whether a start request was accepted",
      "BackgroundPlaybackPreferences.enabled(" in service and
      "fun start(context: Context, player: Player): Boolean" in service and
      "return true" in service and "ContextCompat.startForegroundService" in service)
check("Live and VOD callers store the actual foreground-service request result, not an assumed success",
      "backgroundServiceStarted = PlaybackKeepAliveService.start(this, active)" in live and
      ".onSuccess { started ->" in player and "backgroundServiceStarted = started" in player)

# VOD portrait information + TMDB repair.
check("VOD player portrait panel supplements provider details with TMDB metadata",
      "private fun renderPlayerTmdb(item: MediaEntry?, content: LinearLayout)" in player and
      "TmdbClient.lookup(this@MobilePlayerActivity, item)" in player)
check("TMDB player panel only updates when the async result still belongs to the current title",
      "playingSource?.id != sourceId || playingEntry?.uid != itemUid" in player and
      "vodTmdbSection !== section" in player)
check("TMDB panel presents overview, rating, year, genres, cast and director when matched",
      'addTmdbField("Overview", match.overview)' in player and
      'addTmdbField("Genres", match.genres)' in player and
      "match.cast" in player and "match.director" in player and "match.rating" in player)
check("TMDB enable/API-key settings remain available to the user",
      "TmdbSettings.enabled(this@MobileSettingsActivity)" in settings and
      "showTmdbKeyDialog()" in settings)
check("Title policy generates centred multi-word windows from the entire decorated provider title",
      "val idealStart = (tokens.size - size) / 2.0" in tmdb_policy and
      "windows.sortedWith(compareBy<Window>" in tmdb_policy)
check("TMDB expands beyond the first eight title candidates when the first tranche lacks a strong title match",
      "titleQueries.take(8).forEach(::searchTitleVariant)" in tmdb and
      "titleQueries.drop(8).take(16).forEach(::searchTitleVariant)" in tmdb and
      "firstPassTitleSimilarity < 0.72" in tmdb)
check("TMDB final matching thresholds remain confidence-based after wider search",
      "val required = when" in tmdb and "val hasEnoughTitleEvidence" in tmdb and
      "val hasSeparation" in tmdb)

# Preserve options and feature integrations absent from the prototype.
check("OpenSubtitles retains enabled/API key/optional account settings and secure key handling",
      'OpenSubtitlesClient.enabled(this@MobileSettingsActivity)' in settings and
      "OpenSubtitles API key" in settings and "saveAccountCredentials" in settings and
      "testLogin" in settings)
check("OpenSubtitles search/download remains inside the compact shared player sheet",
      'PlayerPanelChoice("OpenSubtitles", "Search online subtitles")' in player and
      "showSubtitleSearchPanel()" in player and
      'showSharedPlayerSheet("OpenSubtitles", "Search and download subtitles")' in player and
      "OpenSubtitlesClient.download" in player)
check("Audio and subtitle controls continue to use the compact PlayerActionSheet, not full-screen panels",
      "private fun showPlayerChoicePanel" in player and
      "playerActionSheet.addItems" in player and
      "onAudio = { showTrackChoices" in player and
      "onSubtitles = { showSubtitleMenu" in player)
check("Subtitle appearance and sync options remain in the current player controls flow",
      "showSubtitlePlayerSettings()" in player and "SubtitleAppearanceSettings" in player and
      "adjustSubtitleOffset" in player)
check("VOD download and offline playback remain integrated from the VOD details screen",
      "OfflineDownloadManager.enqueue" in vod_details and "OfflineContentStore.find" in vod_details)
check("Downloads continue displaying measured speed and estimated time remaining",
      "formatSpeed(values.speedBytesPerSecond)" in downloads and
      "formatDuration(values.etaSeconds)" in downloads and
      "remaining" in downloads)
check("Download UI remains connected to live WorkManager progress updates",
      "OfflineDownloadWorker.KEY_SPEED_BYTES_PER_SECOND" in downloads and
      "OfflineDownloadWorker.KEY_ETA_SECONDS" in downloads and
      "refreshProgressViews()" in downloads)

# Release and build-gate wiring.
version = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
check("R4.12 retains app version 0.10.86 and versionCode 181",
      'versionName = "0.10.86"' in version and "versionCode = 181" in version)
builder = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="utf-8")
check("Windows stage [7/12] runs R4.12 integration regression before Android build stage",
      "check-0.10.80-r4.12-feature-preservation.ps1" in builder and
      builder.index("[7/12]") < builder.index("check-0.10.80-r4.12-feature-preservation.ps1") < builder.index("[8/12]"))
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
check("GitHub Actions executes the same R4.12 integration regression contract",
      "python3 tests/check-0.10.80-r4.12-feature-preservation.py" in workflow)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(("PASS: " if ok else "FAIL: ") + name)
print(f"R4.12 player, background, TMDB and preserved-feature contract: {len(checks)-len(failed)}/{len(checks)} passed")
if failed:
    sys.exit(1)
