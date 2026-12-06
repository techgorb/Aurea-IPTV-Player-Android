from pathlib import Path
r=Path(__file__).resolve().parents[1]
java=r/'app/src/main/java/com/techgorb/iptv/nativeapp'
ui=(java/'ui/BrowserActivity.kt').read_text()
player=(java/'ui/PlayerActivity.kt').read_text()
repo=(java/'data/CatalogRepository.kt').read_text()
db=(java/'data/TvDatabase.kt').read_text()
provider=(java/'provider/StalkerProvider.kt').read_text()
source=(java/'ui/SourceActivity.kt').read_text()
gradle=(r/'app/build.gradle.kts').read_text()
assert int(__import__('re').search(r'versionCode = (\d+)',gradle).group(1)) >= 17
assert 'providerVodTotals(id)' in source and 'Provider-reported totals:' in source
assert 'sample.totalReported>0' in repo
assert 'db.putVodCategories(source.id,section' in repo
assert 'db.vodCategories(source.id,currentKind)' in ui
assert 'pageTracker.exhausted(page,batch.serverPageSignature,batch.hasMore)' in ui
assert 'raw portal page' in ui.lower()
assert 'serverPageSignature' in provider
assert 'Loading more titles' in ui
assert 'installPlayerControls(parent)' in player
for control in ('Pause','+10s','-10s','Aspect','Channels'):
    assert f'"{control}"' in player
assert 'onStop()' in player and 'handler.removeCallbacks(progressUpdater)' in player
assert '"iptv_native.db", null, 5' in db
assert (r/'gradle/wrapper/gradle-wrapper.jar').stat().st_size > 30000
print('PASS: v2.0.9 provider totals, full category index, VOD continuation, basic TV controls, migration and Gradle wrapper')
