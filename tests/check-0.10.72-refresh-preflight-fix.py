from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
refresh = (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/data/SourceRefreshWorker.kt').read_text(encoding='utf-8')
preflight = (root / 'scripts/check-phone-regressions.ps1').read_text(encoding='utf-8')
recovery = (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlaybackRecoveryManager.kt').read_text(encoding='utf-8')
gradle = (root / 'app/build.gradle.kts').read_text(encoding='utf-8')
workflow = (root / '.github/workflows/android-phone-build.yml').read_text(encoding='utf-8')

# Exercise the exact .NET-compatible regex patterns embedded in PowerShell against the real Kotlin source.
ps_patterns = {
    'refreshIntervalsValid': r'require\s*\(\s*hours\s+in\s+(?:listOf|setOf|intArrayOf)\s*\(\s*0\s*,\s*6\s*,\s*12\s*,\s*24\s*\)\s*\)',
    'refreshUniqueName': r'private\s+fun\s+unique\s*\(\s*sourceId\s*:\s*Long\s*\)\s*=\s*"playlist_refresh_\$sourceId"',
    'refreshUniqueEnqueue': r'enqueueUniquePeriodicWork\s*\(\s*unique\s*\(\s*sourceId\s*\)\s*,\s*ExistingPeriodicWorkPolicy\.UPDATE',
    'refreshTimestampWrite': r'putLong\s*\(\s*"last_success_\$sourceId"\s*,\s*System\.currentTimeMillis\s*\(\s*\)\s*\)',
}
for variable, pattern in ps_patterns.items():
    assignment_pattern = rf"\${re.escape(variable)}\s*=\s*\[regex\]::IsMatch\(\$refreshWorker,\s*'([^']+)'\)"
    assignment = re.search(assignment_pattern, preflight)
    if assignment is None or assignment.group(1) != pattern or re.search(pattern, refresh) is None:
        raise SystemExit(f'FAIL: PowerShell regex {variable} does not match the Kotlin implementation exactly')
print('PASS: exact PowerShell .NET regex patterns match the Kotlin refresh implementation')

checks = {
    'refresh interval implementation is accepted in the supported Kotlin collection form': bool(re.search(r'require\s*\(\s*hours\s+in\s+(?:listOf|setOf|intArrayOf)\s*\(\s*0\s*,\s*6\s*,\s*12\s*,\s*24\s*\)\s*\)', refresh)),
    'PowerShell preflight no longer requires the wrong intArrayOf literal': 'intArrayOf\\(0, 6, 12, 24\\)' not in preflight and 'refreshIntervalsValid' in preflight,
    'each source has its own stable unique work name': 'private fun unique(sourceId:Long)="playlist_refresh_$sourceId"' in refresh,
    'periodic enqueue uses the per-source unique name and UPDATE policy': 'enqueueUniquePeriodicWork(unique(sourceId),ExistingPeriodicWorkPolicy.UPDATE,request)' in refresh,
    'network connectivity is required': 'setRequiredNetworkType(NetworkType.CONNECTED)' in refresh,
    'low battery blocks optional refresh': 'setRequiresBatteryNotLow(true)' in refresh,
    'success timestamp is written using current time': '.putLong("last_success_$sourceId",System.currentTimeMillis())' in refresh,
    'last-success time is recorded after the catalogue scan succeeds': refresh.index('catalog.scan(source)') < refresh.index('markSuccessfulRefresh(applicationContext, id)'),
    'PowerShell preflight checks every refresh requirement': all(token in preflight for token in ('refreshUniqueName', 'refreshUniqueEnqueue', 'refreshNetworkConstraint', 'refreshBatteryConstraint', 'refreshTimestampWrite', 'refreshRecordedAfterSuccess')),
    'Xtream 404 checks provider detail once and only retries when URL changes': 'Provider media URL was not found. The same URL will not be retried.' in recovery and 'recoverXtreamNotFound(state, error)' in recovery and 'refreshMediaLocation(state.item, forceServerRefresh = true)' in recovery,
    'release identity is 0.10.86 / versionCode 181': 'versionName = "0.10.86"' in gradle and 'versionCode = 181' in gradle,
    'CI executes this regression before Android build gates': 'python3 tests/check-0.10.72-refresh-preflight-fix.py' in workflow,
}

failed = [name for name, passed in checks.items() if not passed]
for name, passed in checks.items():
    print(('PASS' if passed else 'FAIL') + ': ' + name)
if failed:
    raise SystemExit(f'{len(failed)} refresh/preflight regression checks failed: {failed}')
