from pathlib import Path
from xml.etree import ElementTree as ET
p=Path(__file__).resolve().parents[1]
ui=p/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
player=(ui/'PlayerActivity.kt').read_text()
browser=(ui/'BrowserActivity.kt').read_text()
details=(ui/'VodDetailsActivity.kt').read_text()
episodes=(ui/'SeriesEpisodesActivity.kt').read_text()
view=p/'app/src/main/res/layout/aurea_live_preview_player.xml'
ET.parse(view)
assert 'app:surface_type="surface_view"' in view.read_text(), 'Keep the preview on the full-screen player SurfaceView path'
assert 'previewHost.addView(previewPlaceholder,FrameLayout.LayoutParams(-1,TvUi.dp(this,48),Gravity.BOTTOM))' in browser
assert 'override fun onRenderedFirstFrame()' in browser
assert 'onTracksChanged(tracks:androidx.media3.common.Tracks)' in browser
assert 'clipToOutline=false' in browser
assert 'preview.stop()' in browser
assert 'previewHost.addView(previewView' in browser and 'visibility=View.VISIBLE' in browser
assert 'val allCategory=Category("*"' in browser
assert browser.index('loadItems()\n        categoryFocusIndex=quickCategories') < browser.index('lifecycleScope.launch {\n            val cats=withContext(Dispatchers.IO)'), 'First fetch must precede slow genre lookup'
assert 'if(catIdentity(categoryBeforeUpdate)!=catIdentity(currentCategory))loadItems()' in browser
assert 'val recentEpisode=if(item.kind==Kind.SERIES)' in details
assert '"↻  Continue watching"' in details
assert '.putExtra("resume_episode_uid",history.id)' in details
assert 'startSelected(startFromBeginning=true)' in details
assert 'intent.getBooleanExtra("startFromBeginning",false)' in player
assert 'pendingResumeMs=if(requestGeneration==0' in player
assert 'resumeEpisodeUid=intent.getStringExtra("resume_episode_uid")' in episodes
assert 'if(resumeEpisodeUid.isNotBlank())' in episodes
assert 'unfinishedIds:Set<String>' in episodes
assert 'it.parentId==series!!.uid' not in episodes # scoped episode source check uses entry alias
assert 'entry.sourceId==sourceId' in episodes
print('PASS current contracts: preview lifecycle / video tracks / rapid pane rendering / movie & episode resume')
