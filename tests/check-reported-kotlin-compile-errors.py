from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
base = root / "app/src/main/java/com/techgorb/iptv/nativeapp"
models = (base / "data/Models.kt").read_text()
library = (base / "ui/MobileLibraryActivity.kt").read_text()
live = (base / "ui/MobileLiveActivity.kt").read_text()
details = (base / "ui/MobileVodDetailsActivity.kt").read_text()
metadata = (base / "ui/VodMetadata.kt").read_text()
history = (base / "ui/WatchHistory.kt").read_text()

checks = {
    "Category model requires Kind before optional sourceId": bool(re.search(
        r"data class Category\(val id: String, val name: String, val kind: Kind,.*?val sourceId:Long = -1L\)",
        models, re.S)),
    "Mobile library has All and Recently Played category filters for the selected source":
        '"__recent__" to "Recently played"' in library and '"" to "All categories"' in library and 'db.categories(source.id, kind)' in library,
    "Mobile live screen resolves Live categories from the correct source and kind":
        'db.categories(provider.id, Kind.LIVE)' in live and 'categoriesBySource' in live and 'renderCategoryTabs()' in live,
    "Vod details no longer imports UI classes from the data package": all(
        line not in details for line in (
            "import com.techgorb.iptv.nativeapp.data.VodMetadata",
            "import com.techgorb.iptv.nativeapp.data.WatchHistory",
        )),
    "VodMetadata is declared in the same UI package as the details activity":
        metadata.startswith("package com.techgorb.iptv.nativeapp.ui\n") and "data class VodMetadata" in metadata,
    "WatchHistory is declared in the same UI package as the details activity":
        history.startswith("package com.techgorb.iptv.nativeapp.ui\n") and "object WatchHistory" in history,
    "Details activity still calls the local metadata and history implementations":
        "VodMetadata.parse(item.stalkerMeta)" in details and "WatchHistory.resume(" in details,
}

for label, ok in checks.items():
    print(("PASS" if ok else "FAIL") + ": " + label)
if not all(checks.values()):
    raise SystemExit(1)
