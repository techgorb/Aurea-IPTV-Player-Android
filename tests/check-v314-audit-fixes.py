#!/usr/bin/env python3
"""v3.1.4 regression guards: assertions only, not Android compilation."""
from pathlib import Path
p=Path(__file__).resolve().parents[1] / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
b=(p/'BrowserActivity.kt').read_text()
h=(p/'HomeActivity.kt').read_text()
g=(p/'EpgGuideActivity.kt').read_text()
s=(p/'SettingsActivity.kt').read_text()
r=(p/'VodRailsAdapter.kt').read_text()
a=(p/'AureaStyle.kt').read_text()
assert 'val sourceId=selected?.sourceId ?: activeSource?.id ?: return' in b
assert 'epgChannel?.sourceId==channel.sourceId && epgChannel?.uid==channel.uid' in b
assert 'epgChannel?.sourceId!=channel.sourceId || epgChannel?.uid!=channel.uid' in b
assert 'previewItem?.sourceId==item.sourceId && previewItem?.uid==item.uid' in b
assert 'catch(cancel:kotlinx.coroutines.CancellationException) { throw cancel }' in b
assert 'record.parentId==item.uid || record.parentId==item.id' in h
assert 'ParentalControls.visibleMedia(this@EpgGuideActivity,channel)' in g
assert 'if(passed++ < requestedOffset)continue' in g
assert 'isSelected=channel.id==intent.getStringExtra("channelId")' in g
for old in ('private fun chooseRestrictedKind(', 'private fun showRestrictedCategories(',
            'private fun showSources(', 'private fun confirmRemove('):
    assert old not in s,old
assert 'private fun showEpisodes(' not in b
assert 'fun section(context:Context,' not in a
for old in ('fun isFirstColumn(', 'fun isLastLoadedCard('):
    assert old not in r
print('PASS v3.1.4: multi-source EPG, source-qualified preview, continue-watching parent, parental guide paging, and 8 unused methods absent')
