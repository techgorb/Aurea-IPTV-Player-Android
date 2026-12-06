#!/usr/bin/env python3
"""Three independent static audits for RC3. These do not replace Android TV tests."""
from pathlib import Path
from xml.etree import ElementTree
from collections import defaultdict
r=Path(__file__).resolve().parents[1]
ui=r/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
d=lambda n:(ui/n).read_text()
browser=d('BrowserActivity.kt');player=d('PlayerActivity.kt');source=d('SourceActivity.kt');rails=d('VodRailsAdapter.kt')
settings=d('SettingsActivity.kt');home=d('HomeActivity.kt');tv=d('TvUi.kt')
rails=d('VodRailsAdapter.kt');search=d('SearchResultsAdapter.kt');nav=d('NavigationRailAdapter.kt')
series=d('SeriesEpisodesActivity.kt')
checks=defaultdict(list)
def check(group, test, condition):
    assert condition, f'{group}: {test}'
    checks[group].append(test)
# Round 1: remote-first UI + navigation contract.
check('UX','persistent icon navigation','NavigationRailAdapter' in browser and 'setNavigationState' in browser)
check('UX','category pane reflows without recreation','categoryPane.visibility=if(categoriesOpen)View.VISIBLE else View.GONE' in browser and 'fixVodCanvasWidth()' in browser and 'content.post {syncFixedPosterGrid()}' in browser and 'private fun syncFixedPosterGrid()' in browser)
check('UX','menu to category path','if(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && rail.hasFocus())' in browser)
check('UX','VOD row left boundary','vodRails.moveLeftWithinRail(currentFocus,content)' in browser and 'if(index==0)onNavigateToMenu()' in rails)
check('UX','sort reachable from top row','sortButton.requestFocus()' in browser)
check('UX','remote-safe add-source focus','add(mac);add(copy)' in source and 'add(scan);add(save)' in source)
check('UX','settings categories are actionable','Playback & Guide' in settings and 'Library & Sources' in settings and 'selectPage(index)' in settings and 'firstFocusable(pages[index])' in settings)
check('UX','compact player controls','parent.addView(controls,FrameLayout.LayoutParams(-1,dp(87),Gravity.BOTTOM))' in player and 'add("1×","Playback speed"' in player and 'add("CC","Subtitles"' in player)
check('UX','dedicated native option panels','fun choices(' in tv and 'fun textEntry(' in tv)
check('UX','episode labels and sort','EpisodeDisplayNames.format' in series and 'newestFirst' in series)
# Round 2: catalogue, playback, and source correctness.
check('Behavior','no broad initial VOD crawl','prepareStalkerVod(src)' in source and 'Do not stop after an arbitrary 15–55 second timeout' in source)
check('Behavior','provider reported totals','providerVodTotals(id)' in source)
check('Behavior','VOD All uses rails for all providers','private fun sourceShowsRails():Boolean =\n        kind!=Kind.LIVE' in browser)
check('Behavior','grouped live/movie/series search','"CHANNELS"' in search and '"MOVIES"' in search and '"SERIES"' in search)
check('Behavior','search query typing debounce','delay(350L)' in browser and 'searchAllVod(term)' in browser)
check('Behavior','numeric TV tuning','applyChannelNumber()' in player and 'KEYCODE_NUMPAD_0' in player)
check('Behavior','player returns to preview','previewItem?.takeIf' in browser and 'stopPreview()' in browser)
check('Behavior','preview only after settled focus','delay(250L)' in browser and 'previewHoverJob?.cancel()' in browser and 'startPreview(channel)' in browser)
check('Behavior','error not displaying provider credentials','Playback unavailable · check source or stream' in player)
# Round 3: low-memory paging and lifecycle.
check('Performance','no WebView or React UI',not any(x in '\n'.join(p.read_text() for p in ui.glob('*.kt')) for x in ('WebView(', 'ReactRootView')))
check('Performance','bounded poster memory decode','prefetchArtworkAhead' in tv and 'ahead.coerceIn(1,7)' in tv and '.size(TvUi.dp(context,posterWidthDp' in tv)
check('Performance','RecyclerView animations off','itemAnimator=null' in tv)
check('Performance','bounded row cache','MAX_CACHED_CATEGORIES' in rails and 'complete.remove(eldest.key)' in rails)
check('Performance','shared recycle pool','setRecycledViewPool(sharedPool)' in rails)
check('Performance','VOD next page buffered','VodPrefetchPolicy.pagesToLaunch' in browser)
check('Performance','video preview uses single ExoPlayer','val preview=previewPlayer ?: com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.create(this,channel.sourceId' in browser and 'previewPlayer=created' in browser)
check('Performance','preview cleanup on pause','stopPreview()\n        heroArtworkJob?.cancel()\n        ++listGeneration' in browser)
check('Performance','home cached poster rows','db.mediaFromSources(visibleSources.map {it.id},Kind.MOVIE,limit=14' in home and 'Kind.SERIES,limit=14' in home)
check('Performance','no decoder work during rapid focus','previewHoverJob?.cancel()' in browser and 'delay(250L)' in browser)
for xml in (r/'app/src/main/res/values/styles.xml',r/'app/src/main/res/drawable/tv_focus.xml',r/'app/src/main/res/drawable/tv_focus_field.xml',r/'app/src/main/AndroidManifest.xml'):
    ElementTree.parse(xml)
for group,passed in checks.items():print(f'PASS {group}: {len(passed)} checks')
print('PASS XML: 4 resources')
