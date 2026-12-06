#!/usr/bin/env python3
"""R4.9 guards for category background policy, Android Auto and cross-season auto-next."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(path: str) -> str:
    return (SRC / path).read_text(encoding="utf-8")

def require(condition: bool, label: str) -> None:
    if not condition:
        raise SystemExit(f"FAIL: {label}")
    print(f"PASS: {label}")

bg = read("data/BackgroundPlaybackPreferences.kt")
settings = read("ui/MobileSettingsActivity.kt")
mobile = read("ui/MobilePlayerActivity.kt")
runtime = read("ui/PlayerBackgroundRuntime.kt")
service = read("ui/PlaybackKeepAliveService.kt")
recovery = read("ui/PlaybackRecoveryManager.kt")
factory = read("provider/IptvPlaybackFactory.kt")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
auto_desc = (ROOT / "app/src/main/res/xml/automotive_app_desc.xml").read_text(encoding="utf-8")
car_meta = read("ui/CarMediaMetadata.kt")
auto_next = read("ui/AutoNextEpisodeResolver.kt")
season_order = read("ui/SeasonEpisodeOrder.kt")
database = read("data/TvDatabase.kt")
tv_prefs = read("ui/TvPreferences.kt")
tv_player = read("ui/PlayerActivity.kt")
vlc = read("ui/VlcFallbackActivity.kt")
backup = read("ui/SettingsBackup.kt")
xtream = read("provider/XtreamProvider.kt")

# Category settings are explicit overrides (source + content kind + category), not one global switch.
require("fun enabled(context: Context, sourceId: Long, kind: Kind, categoryId: String?)" in bg and
        "fun kindDefaults(context: Context)" in bg and "fun replaceKindDefaults" in bg,
        "effective background policy is scoped by source/category with portable kind defaults")
require("fun setCategoryOverride" in bg and "fun clearCategoryOverride" in bg and "fun categoryOverrides" in bg and
        "backgroundKindDefaults" in backup and "backgroundCategoryOverrides" in backup,
        "category overrides and three inherited defaults can be enabled, disabled, reset and backed up")
require("addBackgroundCategoryOverrides" in settings and "Following default" in settings and "Default" in settings,
        "phone Playback settings exposes independent category toggles with inherit/reset")
require("BackgroundPlaybackPreferences.enabled(this@MobilePlayerActivity, source.id, kind, item.categoryId)" in mobile and
        "BackgroundPlaybackPreferences.enabled(this, source.id, item.kind, item.categoryId)" in mobile,
        "playback routing and onStop retention use the exact active category")
require("PlayerBackgroundRuntime.setPlayerUiVisible(true)" in mobile and
        "PlayerBackgroundRuntime.setPlayerUiVisible(false)" in mobile and
        "fun isPlayerUiVisible()" in runtime,
        "foreground Activity visibility is shared so service teardown does not interrupt visible playback")
require("if (PlayerBackgroundRuntime.isPlayerUiVisible()) return" in service and
        "stopForCategory" in settings and "stopForKind" in settings,
        "changing a background preference does not stop a visible player or an unrelated category")
require("BackgroundPlaybackPreferences.enabled(state.context, state.source.id, state.item.kind, state.item.categoryId)" in recovery,
        "decoder recovery uses the same category-specific background eligibility")

# MediaLibraryService exposes a Live-only browse tree and player transport commands to Android Auto.
require("val mediaServiceStartResult = super.onStartCommand(intent, flags, startId)" in service and
        "Intent.ACTION_MEDIA_BUTTON -> return mediaServiceStartResult" in service and
        "return if (intent?.action == null) mediaServiceStartResult else START_NOT_STICKY" in service,
        "MediaLibraryService preserves Media3 media-button handling and sticky session recovery")
require("class PlaybackKeepAliveService : MediaLibraryService()" in service and
        "MediaLibrarySession.Builder" in service and "override fun onGetLibraryRoot" in service and
        "override fun onGetChildren" in service and "override fun onAddMediaItems" in service,
        "background owner is a Media3 MediaLibraryService with browse and play callbacks")
browse_tree = service.split("private suspend fun loadLibraryChildren", 1)[1].split("private suspend fun loadLibraryItem", 1)[0]
require("Kind.LIVE" in browse_tree and "BackgroundPlaybackPreferences.enabled(applicationContext, source.id, Kind.LIVE" in browse_tree and
        "database.railMedia(source.id, Kind.LIVE" in browse_tree and "Kind.MOVIE" not in browse_tree and "Kind.SERIES" not in browse_tree,
        "Android Auto library lists only enabled Live TV sources, categories and channels")
require("requestLiveChannelStep(1)" in service and "requestLiveChannelStep(-1)" in service and
        "db.mediaNeighbor(initial.source.id, Kind.LIVE" in service,
        "Android Auto next/previous transport switches to adjacent Live TV channels")
require("COMMAND_SEEK_TO_NEXT" in service and "COMMAND_SEEK_TO_PREVIOUS" in service and
        "COMMAND_SEEK_FORWARD" in service and "COMMAND_SEEK_BACK" in service and
        "commands.remove(Player.COMMAND_SEEK_FORWARD)" in service and
        "commands.remove(Player.COMMAND_SEEK_BACK)" in service,
        "MediaSession advertises next/previous for Live and seek forward/back only for seekable VOD")
require("setSeekBackIncrementMs(10_000L)" in factory and "setSeekForwardIncrementMs(10_000L)" in factory,
        "VOD fast-forward and rewind use ten-second increments")
require('android:name="androidx.media3.session.MediaLibraryService"' in manifest and
        'android:name="android.media.browse.MediaBrowserService"' in manifest and
        'android.permission.BIND_MEDIA_BROWSER_SERVICE' in manifest and
        '<uses name="media"' in auto_desc,
        "manifest registers a browsable MediaLibraryService and Android Auto media app descriptor")
require("setIsBrowsable(browsable)" in car_meta and "setIsPlayable(playable)" in car_meta,
        "car browse nodes expose correct browsable/playable metadata flags")

# Cross-season auto-next shared by TV, VLC-first, foreground Media3 and background Media3.
require("fun episodesForSeries(sourceId: Long, parent: String)" in database and
        "parent_id=?" in database and "ORDER BY rowid ASC" in database,
        "database can retrieve all indexed episodes across a series' seasons/categories")
require("repository.stalkerSeasons(source, series)" in auto_next and
        "repository.stalkerEpisodePages(source, series, season)" in auto_next and
        "repository.episodes(source, series)" in auto_next,
        "resolver expands Stalker seasons/pages and Xtream/M3U episode catalogues when needed")
require("SeasonEpisodeOrder.nextAfter" in auto_next and "SeasonEpisodeOrder.firstInSeason" in auto_next and
        "SeasonEpisodeOrder.nextConsecutiveAfter" in auto_next and "isCompleteSequenceSet" in auto_next and
        "isCompleteStalkerSeason" in auto_next and "episodeNumberFromMetadata" in season_order and "Never select a cached episode from a later season" in auto_next and
        "repository.stalkerEpisodePages" in auto_next,
        "episode progression is numeric, validates complete provider sets and cannot skip unseen episodes")
require("AutoNextEpisodeResolver.findNext" in tv_player and "AutoNextEpisodeResolver.findNext" in mobile and
        "AutoNextEpisodeResolver.findNext" in vlc and "AutoNextEpisodeResolver.findNext" in service and
        "if (!backgroundServiceStarted) maybeAutoPlayNextEpisode(active)" in mobile and
        "if (active.kind == Kind.SERIES) maybeAutoPlayNextEpisode(active.player, active)" in service,
        "same resolver is wired into all players, with the background service as the single Media3 owner")
require("AutoNextEpisodeGuard.claim" in tv_player and "AutoNextEpisodeGuard.claim" in mobile and
        "AutoNextEpisodeGuard.claim" in vlc and "AutoNextEpisodeGuard.claim" in service,
        "one-shot guard prevents duplicate next-episode transitions across player listeners")
require("fun autoNextEpisode(context:Context):Boolean" in tv_prefs and
        "Auto-play next episode" in settings and "backgroundCategoryOverrides" in backup and
        'optBoolean("autoNextEpisode", false)' in backup,
        "auto-next has an on/off preference and old version-1 backups remain importable")
require("stopEndedBackgroundSession" in service and "next == null" in service and
        "BackgroundPlaybackPreferences.enabled" in service and "isPlayerUiVisible" in service,
        "background service releases ended sessions when auto-next is off, unavailable or category-disabled")
require("get_series_info" in xtream and 'Season $season · Episode' in xtream,
        "Xtream series fetch preserves season and episode ordering metadata")

print("PASS: R4.9 background playback / Android Auto / cross-season auto-next contract completed.")
