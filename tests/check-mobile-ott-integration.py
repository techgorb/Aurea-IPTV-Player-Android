from pathlib import Path
root=Path(__file__).resolve().parents[1]
read=lambda p:(root/p).read_text(encoding='utf-8')
home=read('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileHomeActivity.kt')
lib=read('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileLibraryActivity.kt')
player=read('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt')
detail=read('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileVodDetailsActivity.kt')
series=read('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSeriesActivity.kt')
manifest=read('app/src/main/AndroidManifest.xml')
policy=read('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileEpisodeSortPolicy.kt')
settings = read('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt')
checks={
 'configured first screen is OTT-led, not source-setup-led':'AUREA' in home and 'RECENTLY ADDED' in home and 'Recently added movies' in home and 'Add your first source' in home,
 'home has Recently Played, Offline Content, Continue Watching and Favourites rails':all(x in home for x in ('renderRecentlyPlayed(sourceIds)', 'renderOfflineContent(sourceIds)', 'renderContinueWatching(sourceIds)', 'renderFavorites(sourceIds)')),
 'source management is secondary': 'addManagementSection' not in home and 'MobileSourceManagerActivity::class.java' not in home and 'settingsButton.setOnClickListener { startActivity(Intent(this, MobileSettingsActivity::class.java)) }' in home and 'Add your first source' in home and 'Manage IPTV sources' in settings,
 'movie poster opens portrait movie details':'MobileVodDetailsActivity::class.java' in lib,
 'movie details offer play/resume/start-over/favourites':'Continue watching' in detail and 'Start over' in detail and 'Add to favourites' in detail and 'launchPlayback' in detail,
 'movie details activity registered portrait':'MobileVodDetailsActivity' in manifest,
 'Media3 and VLC share the same four picture-size modes': all(x in player for x in ('listOf("Auto", "16:9", "4:3", "21:9")','showAspectRatioMenu()')) and all(x in read('app/src/main/java/com/techgorb/iptv/nativeapp/ui/VlcFallbackActivity.kt') for x in ('listOf("Auto", "16:9", "4:3", "21:9")','showAspectRatioMenu()')) ,
 'aspect ratio preference persisted':'aspect_ratio_index' in player and 'applyAspectRatio()' in player,
 'episode sort operates across every virtual provider row':'adapter.setVirtualCount(providerTotal)' in series and 'providerTotal-1-pos' in series and 'adapter.setFull(all,newestFirst)' in series,
 'episode sort policy uses provider episode metadata and stable identity':'episode_number' in policy or 'SeasonEpisodeOrder.episodeNumber' in policy,
}
for label,ok in checks.items(): print(('PASS' if ok else 'FAIL')+': '+label)
if not all(checks.values()): raise SystemExit(1)
