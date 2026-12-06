#!/usr/bin/env python3
"""Source-level guardrails for the RC2 TV layout, not an emulator acceptance test."""
from pathlib import Path
from xml.etree import ElementTree
p=Path(__file__).resolve().parents[1]
u=p/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
b=(u/'BrowserActivity.kt').read_text()
n=(u/'NavigationRailAdapter.kt').read_text()
t=(u/'TvUi.kt').read_text()
r=(u/'VodRailsAdapter.kt').read_text()
checks={
 'menu uses consistent 57dp targets':'RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,TvUi.dp(ctx,57))' in n,
 'menu expands and collapses without replacing adapter':'fun setExpanded(value:Boolean)' in n and 'mounted.forEach(::style)' in n,
 'menu has selected/focus states':'if(focused)TvUi.focusInk' in n and 'holder.label.setTextColor' in n,
 'no built-in Android icons':'android.R.drawable' not in n,
 'live video uses remaining screen':'container.addView(epgPane,TvUi.weight(1f))' in b and 'liveListWidthDp' in b,
 'preview is in large video surface':'previewHost.addView(previewView' in b and 'epgPane.addView(previewHost,LinearLayout.LayoutParams(-1,0,1f)' in b,
 'preview focus is debounced':'previewHoverJob?.cancel()' in b and 'delay(800L)' in b,
 'preview uses muted reused player':'created.volume=0f' in b and 'previewPlayer ?: ExoPlayer.Builder(this).build()' in b,
 'content grid span stays fixed during pane changes':'grid.spanCount=wanted' not in b and 'private fun gridColumns()' in b,
 'VOD down is explicitly bounded':'if(next<total) {contentAdapter.focusIndex(content,next);return true}' in b,
 'VOD returns focus rather than jumping to Home':'inside(previous,content) && inside(next,rail)' in b,
 'VOD focus index remembered':'lastContentFocusIndex=index' in b and 'focusIndex(content,lastContentFocusIndex)' in b,
 'VOD carousel remembers horizontal offset':'horizontalPositions[categories[row].id]' in r,
 'posters have readable fallback':'holder.placeholder.text=label(item)' in t and 'val artFrame=FrameLayout(ctx)' in t,
 'search can use full width':'contentPane.layoutParams=(contentPane.layoutParams as LinearLayout.LayoutParams).apply {width=0;weight=1f}' in b,
}
for label,result in checks.items():
 assert result,label
for name in ('home','live','movies','series','favorites','search','settings'):
 q=p/f'app/src/main/res/drawable/ic_nav_{name}.xml'
 assert q.is_file(),f'missing {q.name}'
 tag=ElementTree.parse(q).getroot()
 assert tag.tag=='vector',q.name
 assert any(key.endswith('pathData') for node in tag for key in node.attrib),q.name
print(f'PASS: {len(checks)} navigation/layout guardrails and 7 vector icons (static only)')
