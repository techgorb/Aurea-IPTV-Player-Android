#!/usr/bin/env python3
"""Regression checks for offline-download preflight and runtime policy agreement."""
from pathlib import Path
import re
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(rel: str) -> str:
    return (SRC / rel).read_text(encoding="utf-8")

worker = read("data/OfflineDownloadWorker.kt")
policy = read("data/DownloadUserAgentPolicy.kt")
network = read("provider/Network.kt")
segmented = read("data/SegmentedMediaDownloader.kt")
db = read("data/TvDatabase.kt")
ps = (ROOT / "scripts/check-offline-media-downloads.ps1").read_text(encoding="ascii")

checks = {
    "M3U companion capability determines Xtream transport rather than saved source type": "val usesXtreamApi = xtreamSource != null" in worker and "source.type == SourceType.XTREAM ||" in worker and "source.type == SourceType.M3U && usesXtreamApi && item.url.isBlank()" in worker,
    "per-source custom download User-Agent preference is read": 'download_user_agent_${source.id}' in worker,
    "custom User-Agent overrides a source/playlist User-Agent": 'requestedAgent != null -> Selection(requestedAgent, "custom")' in policy,
    "Match Player overrides a source/playlist User-Agent": "requested == MATCH_PLAYER_DOWNLOAD_AGENT" in policy,
    "Xtream and M3U companion downloads use AUREA identity without spoofing another app": 'DEFAULT_AUREA_USER_AGENT = "AUREA IPTV Player"' in policy and 'else -> Selection(safeDefault, "app_default")' in policy and 'TiviMate/5.3.3' not in policy,
    "download request policy no longer injects an optional ICY marker": 'applyXtreamMediaCompatibilityHeaders' not in worker and 'Icy-MetaData' not in policy,
    "non-Xtream and Xtream defaults share the same app-owned identity": 'DEFAULT_AUREA_USER_AGENT' in policy and 'usesXtreamApi' not in policy,
    "download request has one selected profile applied initially": "DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)" in worker,
    "same selected profile reapplied after provider-location rebuild": worker.count("DownloadUserAgentPolicy.apply(requestHeaders, downloadProfile)") == 2,
    "exactly one detail lookup occurs in the download 404 branch": len(re.findall(r"refreshMediaLocation\(item(?:,\s*forceServerRefresh\s*=\s*true)?\)", worker)) == 1,
    "updated VOD/episode extension is persisted without swallowed errors": "db.putMedia(listOf(refreshed))" in worker and "runCatching { db.putMedia(listOf(refreshed)) }" not in worker,
    "persisted extension is read back before retry": "db.mediaById(sourceId, kind, itemUid)" in worker and "persisted?.extension?.equals(refreshed.extension" in worker,
    "Xtream retry requires a changed provider media URL": "val originalProbeUrl = parsed.url" in worker and "shouldRetryXtream(originalProbeUrl, parsed.url)" in worker,
    "Stalker retry accepts a new media link or rotated MAG headers": "shouldRetryStalker(originalProbeUrl, parsed.url, originalProbeHeaders, parsed.headers)" in worker,
    "Stalker 401/403/404 VOD downloads refresh the portal session and retry a new link": "source.type == SourceType.STALKER" in worker and "SourceMediaResolver.resolve(applicationContext, source, item, forceProviderRefresh = true)" in worker and "STALKER_DOWNLOAD_LINK_REFRESHED" in worker,
    "retry starts with the original provider probe path and is immediate": "Network.inspectDownloadStream(\n                    parsed.url, requestHeaders" in worker and "immediateRetry=true" in worker,
    "redirect filtering strips unsafe headers and describes policy": "Do not forward credentials, cookies, origin or referrer" in network and '"accept-encoding", "icy-metadata", "range", "if-range"' in network,
    "PowerShell network redirect allowlist regex matches the Kotlin implementation": bool(re.search(r'"user-agent", "accept", "accept-language", "x-user-agent",\s+"accept-encoding", "icy-metadata", "range", "if-range"', network)) and bool(re.search(r'return headers\.filterKeys \{ it\.lowercase\(\) in safe \}', network)),
    "PowerShell Media3 redirect allowlist regex matches the Kotlin implementation": bool(re.search(r'safeCrossOriginHeaders = setOf\(', segmented)) and bool(re.search(r'"user-agent", "x-user-agent", "accept", "accept-language",\s+"if-range", "accept-encoding", "range", "icy-metadata"', segmented)) and bool(re.search(r'request\.headers\.names\(\)\.filterNot \{ it\.lowercase\(\) in safeCrossOriginHeaders \}', segmented)),
    "adaptive requests filter cross-origin headers": "safeCrossOriginHeaders" in segmented and "request.headers.names().filterNot" in segmented,
    "PowerShell gate checks capability-based routing instead of direct Xtream source type": "usesXtreamApi" in ps and "SourceType\\.XTREAM" not in ps,
    "PowerShell gate checks selected agent restoration and persisted changed URL": "DownloadUserAgentPolicy" in ps and "db\\.putMedia" in ps and "originalProbeUrl" in ps,
    "old brittle assertions are removed": "XtreamProvider\\(source\\)\\.refreshMediaExtension" not in ps and "source\\.type == SourceType\\.XTREAM" not in ps,
    "TvDatabase uses transactional update/insert for media rows": "db.beginTransaction()" in db and "db.setTransactionSuccessful()" in db and "executeUpdateDelete()" in db,
}
failed=[]
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
    if not ok: failed.append(label)
if failed:
    raise SystemExit("offline-download preflight/runtime contract failed: " + "; ".join(failed))
print(f"PASS: {len(checks)} offline-download preflight/runtime checks")
