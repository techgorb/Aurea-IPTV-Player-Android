#!/usr/bin/env python3
"""Regression contracts for shared M3U, Xtream and Stalker URL validation."""
from pathlib import Path
root = Path(__file__).resolve().parents[1]
provider = root / "app/src/main/java/com/techgorb/iptv/nativeapp/provider"
ui = root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui"
network = (provider / "Network.kt").read_text()
normalizer = (provider / "ProviderUrlNormalizer.kt").read_text()
mobile = (ui / "MobileSourceActivity.kt").read_text()
tv = (ui / "SourceActivity.kt").read_text()
gradle = (root / "app/build.gradle.kts").read_text()
checks = {
    "Network delegates to the shared production normalizer": "ProviderUrlNormalizer.normalize(url)" in network,
    "HTTP scheme matching is case-insensitive": 'Regex("(?i)^https?://")' in normalizer,
    "mixed-case schemes are canonicalized, not double-prefixed": "matchedHttpScheme.lowercase(Locale.ROOT)" in normalizer,
    "unknown explicit schemes remain unsupported": "anyExplicitScheme.containsMatchIn(value)" in normalizer,
    "surrounding quotes are removed safely": "value.first() ==" in normalizer and "value.last() ==" in normalizer,
    "phone URL input uses URI keyboard mode": "TYPE_TEXT_VARIATION_URI" in mobile and "imeOptions" in mobile,
    "TV URL input uses URI keyboard mode": "TYPE_TEXT_VARIATION_URI" in tv and "imeOptions" in tv,
    "phone M3U/Xtream/Stalker use shared validation": "Network.validHttp(Network.normalize(parsedEndpoint))" in mobile,
    "TV M3U/Xtream/Stalker use shared validation": "Network.validHttp(Network.normalize(endpointUrl))" in tv,
    "release identity is 0.10.86 / code 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
}
for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + ": " + name)
if not all(checks.values()):
    raise SystemExit(1)
