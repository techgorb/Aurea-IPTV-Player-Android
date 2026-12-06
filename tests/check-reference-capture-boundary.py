#!/usr/bin/env python3
"""Keep user-supplied network captures outside AUREA runtime and package assets."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main"
profiles = APP / "java/com/techgorb/iptv/nativeapp/provider/IptvRequestProfiles.kt"
ua_policy = APP / "java/com/techgorb/iptv/nativeapp/data/DownloadUserAgentPolicy.kt"
assert 'AUREA IPTV Player' in profiles.read_text(encoding="utf-8")
assert 'TiviMate/5.3.3' not in profiles.read_text(encoding="utf-8")
assert 'AUREA IPTV Player' in ua_policy.read_text(encoding="utf-8")
assert 'TiviMate/5.3.3' not in ua_policy.read_text(encoding="utf-8")

# A raw capture must never be included in app source/assets or the deliverable tree.
raw_capture_suffixes = {".pcap", ".pcapng"}
raw_captures = [p.relative_to(ROOT).as_posix() for p in ROOT.rglob("*")
                if p.is_file() and p.suffix.lower() in raw_capture_suffixes
                and not any(part in {".git", "build", ".gradle"} for part in p.parts)]
assert not raw_captures, "Raw network captures must remain reference material outside the app/source package: " + ", ".join(raw_captures)

# The retained CSV is a sanitized test fixture extracted from observed request counts,
# not a PCAP/PCAPNG file and not an Android app asset.
fixture = ROOT / "tests/fixtures_provider_catalogue_counts_redacted.csv"
if fixture.exists():
    assert APP not in fixture.parents

workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
assert "python3 tests/check-reference-capture-boundary.py" in workflow
print("PASS: captures remain reference-only; no raw PCAP is in the project tree; runtime client identity is AUREA")
