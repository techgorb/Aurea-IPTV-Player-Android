#!/usr/bin/env python3
"""Structural regression checks for new TV design; not an Android compile or screenshot test."""
from pathlib import Path
from xml.etree import ElementTree
base=Path(__file__).resolve().parents[1]
u=base/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
get=lambda name:(u/name).read_text()
home=get('HomeActivity.kt');browser=get('BrowserActivity.kt');tv=get('TvUi.kt')
nav=get('NavigationRailAdapter.kt');source=get('SourceActivity.kt');settings=get('SettingsActivity.kt')
player=get('PlayerActivity.kt')
checks={
 'home has one static featured card':'buildFeaturedCard(body,sources.isEmpty())' in home,
 'featured uses cached library sample':'showFeatured(entries.first.firstOrNull() ?: entries.second.firstOrNull())' in home,
 'poster decode explicitly bounded':'cover.load(artwork) {size(225,320);crossfade(false)}' in home,
 'home rails not clipped':'LinearLayout.LayoutParams(-1,d(226))' in home,
 'browser hero avoids refetch during fast focus':'delay(170L)' in browser and 'heroArtworkJob?.cancel()' in browser,
 'browser title covers bounded':'size(140,200);crossfade(false)' in browser,
 'search hides hero':'vodHero.visibility=View.GONE' in browser,
 'live guide remains a separate pane':'epgPane.visibility=if(liveMode)' in browser,
 'no grid column reflow on navigation':'Do not change GridLayoutManager.spanCount during pane/focus transitions' in browser,
 'icon rail retains cached focus surface':'(holder.row.background as? GradientDrawable)?.setColor(fill)' in nav,
 'fields have proper focus surface':'R.drawable.tv_focus_field' in tv and 'R.drawable.tv_focus_field' in browser,
 'source tab focus contrast':'t.setOnFocusChangeListener' in source,
 'source settings use native choices':'TvUi.choices(this,"Refresh · ${src.name}"' in settings,
 'compact player still has one ExoPlayer':'player=ExoPlayer.Builder(this).build()' in player,
 'native Video and VOD are not rebuilt from web': 'WebView' not in '\n'.join(x.read_text() for x in u.glob('*.kt')),
}
for label,valid in checks.items(): assert valid,label
for f in (base/'app/src/main/res').rglob('*.xml'):ElementTree.parse(f)
assert 'versionCode = 27' in (base/'app/build.gradle.kts').read_text()
print(f'PASS: {len(checks)} cinematic UI structural assertions, Android XML, version bump (static only)')
