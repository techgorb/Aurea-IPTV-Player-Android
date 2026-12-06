from pathlib import Path
r=Path(__file__).resolve().parents[1]/"app/src/main/java/com/techgorb/iptv/nativeapp/ui"
player=(r/"PlayerActivity.kt").read_text()
home=(r/"HomeActivity.kt").read_text()
adapter=(r/"TvUi.kt").read_text()
settings=(r/"SettingsActivity.kt").read_text()
assert "FrameLayout.LayoutParams(-1,dp(87),Gravity.BOTTOM)" in player
assert "fun focusedPill():StateListDrawable" in player
assert "showSidePanel" in player and "showTracks(C.TRACK_TYPE_AUDIO)" in player
assert all(s in player for s in ["Subtitles","Picture size","Playback speed","Add or remove favorite"])
assert 'quickAction("⌕","SEARCH"' in home
assert 'quickAction("♡","FAVORITES"' in home
assert 'quickAction("☷","PLAYLISTS"' in home
assert "RECENTLY PLAYED  /  CONTINUE WATCHING" in home and "openResumeMedia(item)" in home
assert "progressFraction" in adapter and "holder.progressTrack?.visibility" in adapter
assert all(section in settings for section in ["LIBRARY & SOURCES","PLAYBACK & TV GUIDE","APPEARANCE","PARENTAL CONTROLS","ADVANCED & DATA"])
print("PASS: v2.9.13 compact player, Home shortcuts/history, Settings structure")
