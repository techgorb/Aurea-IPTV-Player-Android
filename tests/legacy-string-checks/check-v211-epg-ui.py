from pathlib import Path
import re, sqlite3, xml.etree.ElementTree as ET
r=Path(__file__).resolve().parents[1]
p=r/'app/src/main/java/com/techgorb/iptv/nativeapp'
get=lambda filename:(p/filename).read_text()
db=get('data/TvDatabase.kt')
browser=get('ui/BrowserActivity.kt')
settings=get('ui/SettingsActivity.kt')
player=get('ui/PlayerActivity.kt')
manifest=ET.parse(r/'app/src/main/AndroidManifest.xml')
ns='{http://schemas.android.com/apk/res/android}'
assert manifest.find('.//activity[@'+ns+'name=".ui.SettingsActivity"]') is not None
assert any(f'"iptv_native.db", null, {v}' in db for v in (14,15))
assert 'if (oldVersion < 7)' in db
assert 'ALTER TABLE media ADD COLUMN epg_id' in db
assert 'ALTER TABLE scan_media ADD COLUMN epg_id' in db
assert 'CREATE TABLE IF NOT EXISTS epg_programs' in db
assert 'CREATE TABLE IF NOT EXISTS epg_checks' in db
assert 'epgPane.visibility=if(liveMode)View.VISIBLE else View.GONE' in browser
assert 'delay(240L)' in browser
assert 'epgJob?.cancel()' in browser
assert 'TvPreferences.categoryOpacity(this)' in browser
assert '"Settings" -> startActivity' in browser
assert 'showSourcePicker' not in browser
assert '"Add source"' not in browser
assert '"Refresh source"' not in browser
assert 'fun configureEpgUrl()' in settings
assert 'fun importEpg()' in settings
assert 'CredentialVault.encrypt(value)' in settings
assert 'sourcePrefs.edit().putLong("active_source_id"' in settings
assert 'content.post {if(nearCatalogEnd())loadNextPage()}' in browser
assert 'nextVodToRequest=nextVodToDisplay' in browser
assert 'showControlBar()' in player
assert 'if(hidden && event.keyCode in listOf(' in player
assert 'jumpBy(-1)' in player and 'jumpBy(1)' in player
assert 'private fun showPlayerSettings()' in player and 'private fun installPlayerControls' in player
assert 'player.release()' in player
assert '"versionCode = 12"' not in (r/'app/build.gradle.kts').read_text() # avoid quote matching false-positive
assert int(__import__('re').search(r'versionCode = (\d+)',(r/'app/build.gradle.kts').read_text()).group(1)) >= 17
# Execute fresh SQL, including extracted onCreate helper, with SQLite itself.
fresh=db.split('override fun onCreate')[1].split('override fun onUpgrade')[0]
helper=db.split('private fun createEpgTables')[1].split('/** Returns cached')[0]
def statements(text): return re.findall(r'db\.execSQL\("([^\"]+)"\)',text)
c=sqlite3.connect(':memory:')
for q in statements(fresh)+statements(helper):c.execute(q)
assert set(row[1] for row in c.execute('PRAGMA table_info(media)')) >= {'epg_id','stalker_meta'}
assert set(row[1] for row in c.execute('PRAGMA table_info(epg_programs)')) >= {'start_ms','end_ms','channel_id'}
c.execute("INSERT INTO sources(id,name,type,server) VALUES (1,'Saved','STALKER','https://test.invalid')")
c.execute("INSERT INTO media(source_id,id,uid,kind,category_id,category_name,name) VALUES (1,'ch01','ch01','LIVE','g','Group','Channel')")
c.execute("INSERT INTO epg_programs(source_id,channel_id,start_ms,end_ms,title) VALUES (1,'ch01',1000,2000,'News')")
assert c.execute('SELECT title FROM epg_programs').fetchone()[0]=='News'
assert c.execute("SELECT id FROM media WHERE kind='LIVE'").fetchone()[0]=='ch01'
print('PASS: v2.1.1 settings, explicit remote controls, guide focus, EPG SQLite DDL and preserved live catalog')
