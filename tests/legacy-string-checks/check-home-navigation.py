#!/usr/bin/env python3
"""Static regression: TV home remains return target after launching a section."""
from pathlib import Path
r=Path(__file__).resolve().parents[1]
h=(r/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/HomeActivity.kt').read_text()
b=(r/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/BrowserActivity.kt').read_text()
start=h.index('private fun openSection(section:String)')
end=h.index('private fun openMedia(',start)
assert 'startActivity(' in h[start:end]
assert 'finish()' not in h[start:end], 'Browser should return to Home rather than system launcher'
assert 'renderedSourceCount=sources.size' in h
assert 'now!=null && (now!=renderedSourceCount' in h
assert 'catalog_revision' in h and 'renderedCatalogRevision' in h
assert 'TvDatabase(this).use' in h, 'Close short-lived database helpers'
init=b.index('val initialSection=intent.getStringExtra("open_section")')
load=b.index('else {\n            loadCategories()',init)
assert init < load, 'Set initial section before loading categories'
assert 'private var pendingSectionRestore' not in b
assert 'tv_browse_cursor' in b and 'putInt("position:$section"' in b
assert 'getInt("position:$section"' in b
print('PASS: Home back stack, source/catalog revision refresh, and single initial catalog load')
