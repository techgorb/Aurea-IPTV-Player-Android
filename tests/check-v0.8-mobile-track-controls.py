from pathlib import Path
p=Path('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobilePlayerActivity.kt').read_text()
checks={
 'mobile audio selection':'C.TRACK_TYPE_AUDIO' in p and 'showTrackChoices(C.TRACK_TYPE_AUDIO' in p and 'PlayerPanelChoice(label, description' in p,
 'mobile subtitle selection':'C.TRACK_TYPE_TEXT' in p and 'showSubtitleMenu(it)' in p and 'PlayerPanelChoice("Subtitles off"' in p and 'PlayerPanelChoice("OpenSubtitles"' in p,
 'video quality selector is available when multiple video tracks exist':'videoCount > 1' in p and 'showTrackChoices(C.TRACK_TYPE_VIDEO, playerChrome.moreButton)' in p,
 'only supported tracks offered':'group.isTrackSupported(it)' in p,
 'track overrides applied':'setOverrideForType' in p,
 'automatic track mode restored':'clearOverridesOfType(type)' in p,
 'active playback player reused':'val active = player ?: return' in p,
 'existing player usage accounting retained':'recordBytes(sourceId, activity, bytes)' in p,
}
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL')+' '+name)
if not all(checks.values()): raise SystemExit(1)
