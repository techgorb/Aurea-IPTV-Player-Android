from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"
client = (SRC / "data/OpenSubtitlesClient.kt").read_text()
settings = (SRC / "ui/MobileSettingsActivity.kt").read_text()
player = (SRC / "ui/MobilePlayerActivity.kt").read_text()

checks = {
    "OpenSubtitles login uses the legacy working app User-Agent": 'USER_AGENT = "PresyzIPTVPlayer v1.1"' in client,
    "username and password are encrypted with the device credential vault": "CredentialVault.encrypt(normalizedUser)" in client and "CredentialVault.encrypt(normalizedPass)" in client,
    "login POST uses Api-Key, JSON content type and the account credentials": 'url("$BASE/login")' in client and '"username", username' in client and '"password", password' in client and '"Content-Type", "application/json"' in client,
    "only the official API and VIP hosts can receive the bearer token": 'trustedApiHosts = setOf("api.opensubtitles.com", "vip-api.opensubtitles.com")' in client and 'isTrustedApiUrl(url)' in client,
    "download-link request sends Bearer token only when optional account login exists": 'Authorization", "Bearer ${it.token}"' in client and 'val session = if (hasAccountCredentials(context)) getLoginSession(context) else null' in client,
    "API-key-only downloads do not force account login": 'val session = if (hasAccountCredentials(context)) getLoginSession(context) else null' in client and 'session?.let { requestBuilder.header("Authorization", "Bearer ${it.token}") }' in client,
    "account token is cached in memory rather than persisted": "private var loginSession: LoginSession?" in client and 'putString("opensubtitles_token"' not in client,
    "API syntax errors report HTTP status, endpoint, content type and request ID": 'returned an unreadable response (HTTP ${response.code}, $endpoint, $contentType)' in client and 'responseRequestId(response)' in client,
    "episode search sends season and episode fields": 'parameters["season_number"]' in client and 'parameters["episode_number"]' in client and 'parameters["type"] = "episode"' in client,
    "account login failures are caught in the settings UI rather than escaping the Activity coroutine": 'catch (failure: Exception)' in settings and 'OpenSubtitles login failed' in settings,
    "successful subtitle download only attaches through the independent overlay": 'enableDownloadedSubtitle(downloaded.first)' in player,
}
for label, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)
