from pathlib import Path
root=Path(__file__).resolve().parents[1]
settings=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt').read_text()
player=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt').read_text()
client=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/OpenSubtitlesClient.kt').read_text()
memory=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/SubtitleMemory.kt').read_text()
home=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileHomeActivity.kt').read_text()
checks={
 'phone settings entry': 'MobileSettingsActivity' in home,
 'OpenSubtitles is configurable in settings and searchable from player': 'opensubtitles_enabled' in client and 'showSubtitleApiKeyPanel()' in player and 'OpenSubtitlesClient.enabled(this@MobilePlayerActivity)' in player and 'withContext(Dispatchers.IO)' in player and 'saveAndEnableApiKey(this@MobileSettingsActivity, key)' in settings and 'Enable OpenSubtitles' in settings and 'MobileUi.input(this, "OpenSubtitles API key"' in settings and 'private fun showSubtitleSearchPanel()' in player,
 'encrypted API key storage': 'CredentialVault.encrypt' in client and 'CredentialVault.decrypt' in client,
 'OpenSubtitles REST search and download': 'val url = "https://api.opensubtitles.com/api/v1/subtitles?$queryString"' in client and 'Request.Builder().url("https://$apiHost/api/v1/download")' in client and 'requestBuilder.header("Authorization", "Bearer ${it.token}")' in client,
 'prefilled editable title and language': 'setText(titleAtSearch)' in player and 'MobileUi.input(this, "Language code")' in player and 'setSingleLine(true)' in player,
 'downloaded subtitle rendered in an overlay without replacing Media3 item': 'DownloadedSubtitleOverlay(this, videoHost)' in player and 'enableDownloadedSubtitle(saved.file)' in player and 'setSubtitleConfigurations(listOf(config))' not in player and 'DownloadedSubtitleOverlay' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/DownloadedSubtitleOverlay.kt').read_text(),
 'per-content subtitle retention': 'SubtitleMemory.get(this, source.id, item.uid)' in player and 'SubtitleMemory.save' in player,
 'per-content sync persisted': 'setOffset(context' in memory and 'saved.offsetMs' in memory,
 'sync regenerated from original': 'val original = saved.file.readText' in memory and 'synced.srt' in memory,
 'TMDB opt-in controls use secure storage and truthful provider-only catalogue wording': 'Enable TMDB metadata lookups' in settings and 'TMDB v3 API key' in settings and 'TMDB-only titles are never added to playback lists' in settings and 'CredentialVault.encrypt' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/TmdbSettings.kt').read_text(),
}
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL')+': '+name)
if not all(checks.values()): raise SystemExit(1)
