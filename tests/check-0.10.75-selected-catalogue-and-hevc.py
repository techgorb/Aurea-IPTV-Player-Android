#!/usr/bin/env python3
"""Regression contracts for selected get.php catalogues and phone HEVC recovery."""
from pathlib import Path
R=Path(__file__).resolve().parents[1]
SRC=R/"app/src/main/java/com/techgorb/iptv/nativeapp"
def read(path): return (SRC/path).read_text(encoding="utf-8")
catalog=read("data/CatalogRepository.kt")
factory=read("provider/IptvPlaybackFactory.kt")
recovery=read("ui/PlaybackRecoveryManager.kt")
mobile=read("ui/MobilePlayerActivity.kt")
layout=(R/"app/src/main/res/layout/aurea_mobile_player_texture_view.xml").read_text(encoding="utf-8")
gradle=(R/"app/build.gradle.kts").read_text(encoding="utf-8")
checks={
 "credential-bearing get.php sources are recognized": "XtreamM3uCompanion.asXtreamSource(source)" in catalog,
 "Xtream account is authenticated before the scan": "withTimeout(15_000L)" in catalog and "XtreamProvider(m3uXtreamSource).authenticate()" in catalog,
 "authentication timeout and failure explicitly block full-playlist import": "The full M3U playlist was not imported" in catalog,
 "API catalogue scan refuses partial module results for companion accounts": "provider did not return a complete selected catalogue" in catalog,
 "API catalogue error does not silently fall back to get.php playlist": "falling back to the original M3U playlist" not in catalog,
 "category directories are committed only after module-integrity validation": catalog.index("provider did not return a complete selected catalogue") < catalog.index("db.putVodCategories(source.id,kind,categoryMap[kind].orEmpty())"),
 "verified API capability is stored only after catalogue commit": catalog.index("db.commitScan(session,source.id,kinds)") < catalog.index("XtreamM3uApiCapability.setApiEnabled"),
 "plain M3U remains supported through legacy importer": "M3uProvider.import(source, emitBatch)" in catalog,
 "first decoder order defaults to hardware-first": '"hardware_first"' in factory and '"hardware_first"' in factory[factory.index("val requestedDecoderMode"):factory.index("val renderers")],
 "MediaCodecSelector retains all available decoder candidates": "MediaCodecSelector.DEFAULT.getDecoderInfos" in factory and "available.sortedBy" in factory,
 "HEVC decoder inventory is logged with bounded safe names": "MimeTypes.VIDEO_H265" in factory and "available.take(16)" in factory and "hardware=${info.hardwareAccelerated}:software=${info.softwareOnly}" in factory,
 "recovery starts from hardware-first and progresses to software-first": 'decoderMode: String = "hardware_first"' in recovery and '"hardware_first" -> "software_first"' in recovery,
 "phone player inflates the TextureView PlayerView": "aurea_mobile_player_texture_view" in mobile,
 "phone PlayerView explicitly requests TextureView": 'app:surface_type="texture_view"' in layout,
 "release identity is 0.10.86 / 181": 'versionName = "0.10.86"' in gradle and "versionCode = 181" in gradle,
}
failed=[]
for name,ok in checks.items():
 print(("PASS" if ok else "FAIL")+": "+name)
 if not ok: failed.append(name)
if failed: raise SystemExit("0.10.80 selected-catalogue/HEVC contract failed: "+"; ".join(failed))
print(f"PASS: {len(checks)} selected-catalogue/HEVC regression contracts")
