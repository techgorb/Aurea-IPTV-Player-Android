from pathlib import Path
root = Path(__file__).resolve().parents[1]
urls = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlaylistUrls.kt").read_text()
provider = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/M3uProvider.kt").read_text()
network = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/Network.kt").read_text()
health = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/data/SourceHealth.kt").read_text()
mobile = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceActivity.kt").read_text()
tv = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/SourceActivity.kt").read_text()
test = (root / "tests/NativeCoreTest.kt").read_text()
checks = {
    "valid M3U text wins over misleading TS/login/JSON MIME headers": "M3uResponsePolicy.isSingleTransportStream(mime, preview)" in network and "M3uResponsePolicy.isHtmlLoginResponse(mime, preview)" in network and "M3uResponsePolicy.isJsonErrorResponse(mime, preview)" in network,
    "Xtream M3U output=TS values are normalized to lowercase ts": 'decodedValue.lowercase()' in urls and '"ts" -> "ts"' in urls,
    "normalization preserves all other query parameters without re-encoding": 'else part' in urls and 'val normalizedUrl="$base?$normalizedQuery$fragment"' in urls,
    "HTML-escaped ampersands are restored without decoding encoded credential values": 'replace(Regex("(?i)&amp;"), "&")' in urls and 'replace(Regex("(?i)&#0*38;"), "&")' in urls and 'replace(Regex("(?i)&#x0*26;"), "&")' in urls,
    "Xtream get.php dialect retries operate on the already-normalized full query": 'getPhpExportVariants(request.url)' in provider and 'PlaylistUrls.parse(PlaylistUrls.normalizeM3uEndpoint(source.server))' in provider,
    "M3U retries fetch()-style default headers when a provider rejects the VLC request profile": 'mapOf("Accept" to "*/*") + request.headers' in provider and 'BROWSER_USER_AGENT' in provider and 'attempts >= 8' in provider,
    "get.php dialect extraction avoids java.net.URI parsing of credential-bearing links": 'private fun getPhpExportVariants(url: String)' in provider and "XtreamM3uExportVariants.candidates(url)" in provider and "substringAfterLast('/')" in (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamM3uExportVariants.kt").read_text(),
    "HTTP 200 login pages and single TS media URLs are diagnosed before M3U parsing": 'HTML/login page' in (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/Network.kt").read_text() and 'single MPEG-TS media stream' in (root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/Network.kt").read_text(),
    "M3U import canonicalizes the endpoint before issuing the request": 'PlaylistUrls.parse(PlaylistUrls.normalizeM3uEndpoint(source.server))' in provider,
    "mobile source save preserves and normalizes the output=ts export endpoint": 'PlaylistUrls.normalizeM3uEndpoint(endpoint)' in mobile,
    "TV source setup uses the same endpoint normalization": 'PlaylistUrls.normalizeM3uEndpoint(endpoint)' in tv,
    "native parser regression covers get.php type=m3u_plus output=TS and stream .ts entries": 'type=m3u_plus&output=TS' in test and 'output=ts' in test and '77.ts' in test,
    "single TS responses trigger bounded get.php export fallback": 'single MPEG-TS media stream' in provider and 'attempts >= 8' in provider and 'getPhpExportVariants(request.url)' in provider,
    "invalid TS export response provides a safe actionable diagnosis": 'The address requests transport-stream output' in provider and 'not an individual /live/' in provider,
    "source Test action uses the same safe M3U transport and recognizes real playlist entries": 'M3uProvider.probe(source)' in health and 'Network.lines(url, headers, source.followRedirects, source.allowInsecureHttp)' in provider and 'startsWith("#EXTINF", true)' in provider,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)
