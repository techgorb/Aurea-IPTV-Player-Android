from pathlib import Path
p=Path(__file__).resolve().parents[1]/'app/src/main/java/com/techgorb/iptv/nativeapp'
src=(p/'ui/SourceActivity.kt').read_text()
br=(p/'ui/BrowserActivity.kt').read_text()
db=(p/'data/TvDatabase.kt').read_text()
st=(p/'provider/StalkerProvider.kt').read_text()
assert 'editing: Source? = null' in src
assert 'db.source(editId)' in src
assert 'name.setText(old.name)' in src and 'url.setText(old.server)' in src and 'mac.setText(old.mac)' in src
assert 'db.updateSource(pending)' in src and 'db.saveSource(pending)' in src
assert 'editing=src' in src and 'scan.text="Save and refresh  →"' in src
assert 'putLong("active_source_id",id)' in src
assert 'status.text="Loading live channels…"' in src
settings=(p/'ui/SettingsActivity.kt').read_text()
assert '"Saved playlists"' in settings and '"Edit playlist"' in settings
assert '"Settings" -> startActivity(Intent(this,SettingsActivity::class.java))' in br
assert 'val nowSource=preferredSource()' in br and 'startActivity(Intent(this,SourceActivity::class.java))' in br
assert 'categoryHint.visibility=if(cats.isEmpty()) View.VISIBLE else View.GONE' in br
assert 'fun updateSource(s: Source)' in db
assert 'writableDatabase.update("sources", v, "id=?"' in db
update=db.split('fun updateSource(s: Source)')[1].split('fun sources():')[0]
assert 'delete("media"' not in update and 'delete("sources"' not in update
assert 'records(call("itv","get_all_channels"))' in st
assert 'requestCurrent("itv","get_genres",emptyMap())' in st
assert 'authMutex.withLock {if(token==originalToken)authenticate()}' in st and 'requestCurrent(type,action,extra)' in st
assert 'orderedChannels("*", emptyMap())' in st
assert '"category" to genre' in st and '"genre" to genre' in st
assert 'result.size==before' in st
print('PASS: saved source re-edit, persistence, active source, scan handoff, empty catalog, Stalker fallback')
