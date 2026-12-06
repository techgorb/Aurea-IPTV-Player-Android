from pathlib import Path
r=Path(__file__).resolve().parents[1]
p=r/'app/src/main/java/com/techgorb/iptv/nativeapp'
read=lambda n: (p/n).read_text()
db=read('data/TvDatabase.kt')
repo=read('data/CatalogRepository.kt')
ui=read('ui/BrowserActivity.kt')
player=read('ui/PlayerActivity.kt')
stalker=read('provider/StalkerProvider.kt')
assert any(f'"iptv_native.db", null, {v}' in db for v in (14,15))
for v in ('ALTER TABLE media ADD COLUMN stalker_meta','ALTER TABLE scan_media ADD COLUMN stalker_meta','vod_categories','putVodCategories','fun vodCategories'):
 assert v in db,v
assert 'val kinds=when(source.type)' in repo
assert 'db.commitScan(session,source.id,kinds)' in repo
assert 'discoverStalkerCategories' in repo
assert 'db.putMedia(result.observed)' in repo
assert 'provider(source).seasons(series)' in repo
assert 'provider(source).episodes(series,season)' in repo
assert 'Dispatchers.IO' in repo
assert 'listOf(all)+combined.values.toList()' in ui
assert 'nextVodToRequest=1' in ui and 'remoteEnded' in ui
assert 'contentAdapter.appendUnique(batch.entries)' in ui
assert 'SeriesEpisodesActivity::class.java' in ui
series_ui=read('ui/SeriesEpisodesActivity.kt')
assert 'catalog.stalkerSeasons' in series_ui and 'catalog.stalkerEpisodes' in series_ui
assert 'episodesAdapter.focusIndex' in series_ui and 'episodesJob?.cancel()' in series_ui
assert '.putExtra("stalkerMeta",item.stalkerMeta)' in ui
assert 'if(kind==Kind.LIVE)' in player and 'db.media(sourceId,Kind.LIVE' in player and 'withContext(Dispatchers.IO)' in player
assert 'if(item.kind==Kind.LIVE)provider.playUrl(item) else provider.vodPlayUrl(item)' in player
assert 'fun vodPlayUrl' in stalker and 'suspend fun episodes(' in stalker and 'suspend fun vodCategories(' in stalker
assert (r/'gradle/wrapper/gradle-wrapper.jar').stat().st_size > 30_000
assert int(__import__('re').search(r'versionCode = (\d+)',(r/'app/build.gradle.kts').read_text()).group(1)) >= 17
print('PASS: VOD catalog paging, metadata migration, playback and native UI integration invariants')

# v2.0.7 regression: shared provider categories cannot be rendered in
# both sections without classified content; paging includes fallback.
assert 'val declared=db.vodCategories(source.id,currentKind)' in ui
assert 'repository.expandStalkerCategories' in ui
assert 'db.categories(source.id,currentKind).map' in ui
assert 'db.execSQL("DELETE FROM media WHERE kind IN' in db
assert 'sweepDone' in ui and 'pageTracker.exhausted(page,batch.serverPageSignature,batch.hasMore)' in ui
assert 'private val workingModules' in stalker
assert 'fun providerVodTotals' in db and 'category_id,total' in db
assert 'putVodCategoriesIfMissing' in repo and 'seedStalkerDirectory' in repo
assert 'private fun installPlayerControls' in player and 'seekBy(10_000L)' in player
print('PASS: v2.0.9 provider category directory, raw-page pagination, provider counts and player controls')
