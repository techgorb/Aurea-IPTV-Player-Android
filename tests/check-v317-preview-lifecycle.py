#!/usr/bin/env python3
"""Source-contract guard for the Live TV visual-preview regression.
This is not a substitute for Android Media3 compile or runtime playback.
"""
from pathlib import Path
root=Path(__file__).resolve().parents[1]
browser=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/BrowserActivity.kt').read_text()
layout=(root/'app/src/main/res/layout/aurea_live_preview_player.xml').read_text()
assert 'app:surface_type="surface_view"' in layout
assert 'app:use_controller="false"' in layout
assert 'previewView.visibility=View.GONE' not in browser
assert 'previewView.visibility=View.INVISIBLE' not in browser
assert 'previewView.visibility=View.VISIBLE' not in browser or 'visibility=View.VISIBLE' in browser
assert 'previewHost.addView(previewView' in browser
assert 'previewView.player=created' in browser
assert 'preview.stop()' in browser
assert 'preview.clearMediaItems()' in browser
assert 'override fun onRenderedFirstFrame()' in browser
assert 'override fun onVideoSizeChanged(' in browser
assert 'override fun onTracksChanged(' in browser
assert 'if(previewPlayer===created)' in browser and 'previewFrameRendered=true' in browser and 'previewPlaceholder.visibility=View.GONE' in browser
assert 'if(previewItem?.sourceId==channel.sourceId && previewItem?.uid==channel.uid &&' in browser
assert 'previewHost.addView(previewPlaceholder,FrameLayout.LayoutParams(-1,TvUi.dp(this,48),Gravity.BOTTOM))' in browser
assert 'private fun stopPreview(clear:Boolean=false)' in browser
print('PASS Live TV preview lifecycle source contract')
