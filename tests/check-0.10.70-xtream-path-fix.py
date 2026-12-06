from pathlib import Path

root = Path(__file__).resolve().parents[1]
network = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/Network.kt').read_text()
xtream = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt').read_text()
encoder = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamPathSegmentEncoder.kt').read_text()
recovery = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlaybackRecoveryManager.kt').read_text()
worker = (root/'app/src/main/java/com/techgorb/iptv/nativeapp/data/OfflineDownloadWorker.kt').read_text()
test = (root/'app/src/test/java/com/techgorb/iptv/nativeapp/provider/XtreamPlaybackUrlTest.kt').read_text()
gradle = (root/'app/build.gradle.kts').read_text()
windows_preflight = (root/'scripts/check-phone-regressions.ps1').read_text()
ci_workflow = (root/'.github/workflows/android-phone-build.yml').read_text()

checks = {
    'query encoder remains separate from path-segment encoder': 'fun encode(s: String)' in network and 'fun encodePathSegment(value: String)' in network,
    'path encoder uses UTF-8 bytes and RFC 3986 unreserved set': 'value.toByteArray(Charsets.UTF_8)' in encoder and 'c == 0x2d || c == 0x2e || c == 0x5f || c == 0x7e' in encoder,
    'Xtream username, password and stream ID all use the path encoder': all(f'Network.encodePathSegment({value})' in xtream for value in ('source.username', 'source.password', 'streamId')),
    'Xtream root normalizer removes known copied API endpoints': 'ProviderUrlNormalizer.normalizeXtreamServer(source.server)' in xtream,
    'URL builder tests reserved characters and copied get.php endpoint': 'credentialsAndStreamIdUseRfc3986PathSegments' in test and 'copiedXtreamGetPhpEndpointIsReducedToItsServerRoot' in test,
    'Xtream and verified M3U-companion 404 recovery fetches provider details once and retries only a changed URL': 'if (status in setOf(401, 403, 404) && usesXtreamMediaRoute)' in recovery and 'recoverXtreamNotFound(state, error)' in recovery and 'refreshMediaLocation(state.item, forceServerRefresh = true)' in recovery and 'freshUrl == state.url' in recovery and 'xtreamExtensionRefreshAttempted' in recovery and 'get_vod_info' in xtream and 'get_series_info' in xtream,
    'Stalker 4xx portal-handshake recovery remains enabled': 'forcePortalHandshake = rejected' in recovery and 'if (forceProviderRefresh) StalkerProvider.forget(source.id)' in (root/'app/src/main/java/com/techgorb/iptv/nativeapp/provider/SourceMediaResolver.kt').read_text(),
    'Xtream download failure logs sanitized route, stream ID and extension': 'XTREAM_DOWNLOAD_TARGET' in worker and 'streamId=$streamId extension=$extension' in worker,
    'Windows release preflight enforces the verified-capability Xtream recovery guards': r'Network\.encodePathSegment\(source\.username\)' in windows_preflight and 'playback404CapabilityGate' in windows_preflight and 'download404SingleRefresh' in windows_preflight and r'freshUrl == state\.url' in windows_preflight and 'XTREAM_DOWNLOAD_TARGET' in windows_preflight,
    'CI runs the Xtream URL/recovery contract audit': 'python3 tests/check-0.10.70-xtream-path-fix.py' in ci_workflow,
    'candidate release identity is 0.10.86/code 181': 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
}

failed = [label for label, ok in checks.items() if not ok]
for label, ok in checks.items():
    print(('PASS' if ok else 'FAIL') + ': ' + label)
if failed:
    raise SystemExit(f'{len(failed)} Xtream path-encoding regression checks failed: {failed}')
