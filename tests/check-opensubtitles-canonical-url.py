from pathlib import Path
p = Path(__file__).resolve().parents[1] / "app/src/main/java/com/techgorb/iptv/nativeapp/data/OpenSubtitlesClient.kt"
s = p.read_text()
checks = {
    "OpenSubtitles parameters are alphabetically ordered": 'sortedMapOf("languages" to normalizedLanguage, "query" to normalizedQuery)' in s,
    "search query and language are normalized to lowercase": 'query.trim().lowercase(Locale.ROOT)' in s and 'language.trim().lowercase(Locale.ROOT)' in s,
    "URL encoding uses application/x-www-form-urlencoded plus-space behaviour": 'URLEncoder.encode(value, "UTF-8")' in s,
    "expensive server-side sorting is omitted": '"order_by" to' not in s and '"order_direction" to' not in s,
    "API redirect follow is explicit and bounded": 'repeat(3)' in s and 'setOf(301, 302, 303, 307, 308)' in s,
    "API credentials remain on the official HTTPS API host allowlist": 'trustedApiHosts = setOf("api.opensubtitles.com", "vip-api.opensubtitles.com")' in s and 'isTrustedApiUrl(target)' in s and 'the API key was not forwarded' in s,
    "download request uses the safe redirect executor": 'executeApiSafely(request).use { response ->' in s,
    "series search includes season, episode and episode type filters": 'parameters["type"] = "episode"' in s and 'parameters["season_number"]' in s and 'parameters["episode_number"]' in s,
    "request uses the same registered app User-Agent as the working old app": 'USER_AGENT = "PresyzIPTVPlayer v1.1"' in s,
    "invalid/HTML JSON responses produce actionable HTTP and content-type errors": 'returned an unreadable response (HTTP ${response.code}, $endpoint, $contentType)' in s,
}
for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)
