#!/usr/bin/env python3
from pathlib import Path
root=Path(__file__).resolve().parents[1]
ui=root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
helper=(ui/'ExternalMediaHandoff.kt').read_text(encoding='utf-8')
movie=(ui/'MobileVodDetailsActivity.kt').read_text(encoding='utf-8')
series=(ui/'MobileSeriesActivity.kt').read_text(encoding='utf-8')
repo=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/CatalogRepository.kt').read_text(encoding='utf-8')
resolver=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/SourceMediaResolver.kt').read_text(encoding='utf-8')
models=(root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/Models.kt').read_text(encoding='utf-8')
gradle=(root/'app/build.gradle.kts').read_text(encoding='utf-8')
checks={
    'current release identity 0.10.86 / code 181': 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle,
    'handoff resolves URLs through shared provider resolver': 'CatalogRepository(database).resolve(source, item)' in helper,
    'Android ACTION_VIEW sends the resolved URL as the intent data': 'Intent.ACTION_VIEW' in helper and 'setDataAndType(uri, mimeType(item, uri))' in helper,
    'chooser leaves app selection to Android': 'Intent.createChooser(viewIntent, "Open media with")' in helper,
    'only HTTP and HTTPS URLs are accepted': 'scheme != "http" && scheme != "https"' in helper,
    'HTTP is blocked unless source explicitly allows insecure HTTP': 'scheme == "http" && !source.allowInsecureHttp' in helper,
    'warns that provider links may contain account access details': 'Some IPTV links contain account access details' in helper,
    'does not log the provider URL': 'Never log the URL' in helper and 'Do not surface or log provider URLs' in helper,
    'movie details exposes external app action': 'Open with another app' in movie and 'ExternalMediaHandoff.offer(this@MobileVodDetailsActivity, db, item)' in movie,
    'series episode row exposes per-episode external action': 'Open episode in another app' in series and 'ExternalMediaHandoff.offer(this@MobileSeriesActivity, db, episode)' in series,
    'Stalker, Xtream and M3U resolve through the shared source-aware resolver':
        'SourceMediaResolver.resolve(db.applicationContext(), source, item)' in repo
        and 'SourceType.STALKER ->' in resolver and 'StalkerProvider.shared(source)' in resolver
        and 'SourceType.XTREAM -> XtreamProvider(source).resolvePlaybackUrl(item, forceProviderRefresh)' in resolver
        and 'SourceType.M3U ->' in resolver and 'XtreamM3uApiCapability.resolvePlaybackUrl(context, source, item)' in resolver
        and 'if (item.url.isNotBlank()) item.url' in resolver,
    'Xtream series episodes use series endpoint path': 'Kind.SERIES -> "series"' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt').read_text(encoding='utf-8'),
    'series episode model carries parent id and SERIES kind': 'val parentId: String' in models and 'Kind.SERIES' in series,
}
failed=[name for name,ok in checks.items() if not ok]
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL')+': '+name)
if failed: raise SystemExit('External handoff checks failed: '+', '.join(failed))
print(f'PASS: {len(checks)} external media handoff contract checks')
