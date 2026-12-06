#!/usr/bin/env python3
from pathlib import Path
r=Path(__file__).resolve().parents[1]
src=r/'app/src/main/java/com/techgorb/iptv/nativeapp'
read=lambda x:(src/x).read_text()
prefs=read('ui/TvPreferences.kt');settings=read('ui/SettingsActivity.kt')
player=read('ui/PlayerActivity.kt');home=read('ui/HomeActivity.kt')
source=read('ui/SourceManagerActivity.kt');health=read('data/SourceHealth.kt');backup=read('ui/SettingsBackup.kt')
checks={
 'resume choices persisted': 'fun resumeMode' in prefs and 'forceResume' in player and 'When reopening unfinished video' in settings,
 'next cached episode safe': 'AutoNextEpisodeResolver.findNext' in player and 'AutoNextEpisodeGuard.claim' in player and 'TvPreferences.autoNextEpisode(this)' in player,
 'sleep timer cancel and cleanup': 'sleepTimerExpired' in player and 'handler.removeCallbacks(sleepTimerExpired)' in player and 'Sleep timer for new playback' in settings,
 'source-based previous channel': 'previousLive' in player and 'switchToPreviousLiveChannel()' in player and 'KEYCODE_MEDIA_PREVIOUS' in player,
 'track preferences applied': '.setPreferredAudioLanguage(audio).setPreferredTextLanguage(captions)' in player and 'Preferred subtitle language' in settings,
 'home rail preferences': 'homeSettingsRevision' in home or 'displayedHomeSettingsRevision' in home,
 'source health no rescans': 'SourceHealth.test(source,applicationContext)' in source and '.authenticate()' in health and '.scan(' not in health,
 'private preference backup': 'Aurea preferences file' in settings and 'getBoolean' in backup and not any(w in backup for w in ['.mac', '.password', 'source.server', 'stalkerMeta']),
 'playback diagnostics': 'Video codec' in player and 'Audio codec' in player,
}
for name,ok in checks.items():print(('PASS' if ok else 'FAIL'),name)
assert all(checks.values())
