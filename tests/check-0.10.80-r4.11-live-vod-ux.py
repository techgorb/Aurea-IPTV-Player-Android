#!/usr/bin/env python3
"""R4.11 regression checks for portrait VOD, landscape Live, provider browsing and background ownership."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp"

def read(rel: str) -> str:
    path = SRC / rel
    if not path.is_file():
        raise AssertionError(f"Missing required source: {path.relative_to(ROOT)}")
    return path.read_text(encoding="utf-8")

checks: list[tuple[str, bool]] = []
def check(name: str, ok: bool) -> None:
    checks.append((name, bool(ok)))

live = read("ui/MobileLiveActivity.kt")
nav = read("ui/MobileNavigation.kt")
prefs = read("data/LiveBrowsePreferences.kt")
player = read("ui/MobilePlayerActivity.kt")
vod_details = read("ui/MobileVodDetailsActivity.kt")

# Live entry and source/category browsing.
check("Live navigation no longer opens a source chooser when multiple providers are enabled",
      '"Choose Live TV source"' not in nav and "Intent(activity, MobileLiveActivity::class.java)" in nav)
check("Live Activity receives the complete enabled source collection",
      "availableSources = SourceSelection.enabled(this, db.sources())" in live)
check("Live visibility is persisted independently in its own preference namespace",
      'private const val PREFS = "native_tv_live_browse"' in prefs and
      "SourceSelection.isEnabled" not in prefs and "setVisibleSourceIds" in prefs)
check("Source visibility and category filters are keyed independently per provider",
      '"visible_source_ids"' in prefs and '"selected_categories_"' in prefs and
      "selectedCategoryIds(context: Context, sourceId: Long)" in prefs)
check("Category menu has All sources plus provider-specific source checkboxes and source-grouped categories",
      'text = "All sources"' in live and "sourceChecks[provider.id]" in live and
      "categoriesBySource[provider.id]" in live and 'text = "All categories"' in live)
check("A user can combine sources without changing the global enabled-source settings",
      "workingSources.addAll(enabledIds)" in live and
      "LiveBrowsePreferences.setVisibleSourceIds" in live and
      "SourceSelection.setEnabled" not in live)
check("Provider categories remain filtered per source rather than merged into one category ID set",
      "LiveBrowsePreferences.selectedCategoryIds(this@MobileLiveActivity, provider.id)" in live and
      "db.media(provider.id, Kind.LIVE" in live)
check("Channel search is positioned before the category dropdown in portrait and landscape drawer",
      "filterRow = LinearLayout" in live and
      live.index("pane.addView(filterRow") < live.index("pane.addView(categoryButton") and
      live.index("root.addView(filterRow") < live.index("root.addView(categoryButton"))
check("Channel rows show their owning provider to disambiguate same-named channels",
      'val providerName = availableSources.firstOrNull { it.id == item.sourceId }?.name' in live and
      'holder.meta.text = "$providerName ·' in live)
check("Selected Live channel expands its own guide rail, with horizontal programme scrolling",
      "holder.guide.visibility = if (selected) View.VISIBLE else View.GONE" in live and
      "val scroll = HorizontalScrollView(this)" in live and
      "adapter.setSelected(channel.sourceId, channel.uid, programmes)" in live)
check("Landscape Live uses full-screen video and a translucent left channel pane with a toggle",
      "landscapeRoot.addView(preview, FrameLayout.LayoutParams(-1, -1))" in live and
      "0xE611151A.toInt()" in live and "toggleChannelPane()" in live)
check("Landscape Live hides system bars and portrait Live keeps the compact preview layout",
      "setLiveSystemBars(fullscreen = true)" in live and
      "setLiveSystemBars(fullscreen = false)" in live and
      "MobileUi.dp(this, 196)" in live)
check("Recent Live history remains available in the category selector",
      'text = "Recently played"' in live and 'currentCategory = if (checked) "__recent__" else null' in live)

# Background Live ownership and start timing.
service_start = live.find("PlaybackKeepAliveService.start(this, active)")
url_resolve = live.find("val url = withContext(Dispatchers.IO)")
check("Live background service is requested before provider URL resolution",
      service_start >= 0 and url_resolve > service_start)
check("Live tune resolver uses an Activity-independent scope so it can finish while covered",
      "CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)" in live and
      "previewJob = previewScope.launch" in live)
check("onStop retains eligible Live player ownership instead of unconditionally releasing it",
      "private fun shouldRetainLivePreviewInBackground()" in live and
      "if (shouldRetainLivePreviewInBackground())" in live and
      "LIVE_PREVIEW_TRANSFERRED_TO_BACKGROUND" in live)
check("Ineligible Live categories still stop or release their preview player",
      "else {\n            previewToken++\n            previewJob?.cancel()\n            releasePreviewPlayer()" in live)
check("Live background runtime is updated with the resolved URL only when background playback is allowed",
      "if ((backgroundAllowed && backgroundServiceStarted) || handingOffToFullPlayer) {\n                    PlayerBackgroundRuntime.keep(active, activeSource, channel, url" in live)
check("Live reattachment compares both source ID and channel UID",
      "snapshot.source.id == selectedChannel?.sourceId" in live and
      "snapshot.item.uid == selectedChannel?.uid" in live)
check("Multi-source channel selection and favourites are scoped by source ID plus UID",
      "favoritesBySource" in live and "selectedSourceId" in live and
      "it.sourceId == sourceId && it.uid == uid" in live)

# YouTube-style portrait VOD and rotation behavior.
check("Portrait VOD information panel scrolls below the 16:9 video surface",
      "android.widget.ScrollView(this@MobilePlayerActivity)" in player and
      "params.topMargin = if (compact) videoHeight else 0" in player and
      "val videoHeight = if (compact) (width * 9f / 16f)" in player)
check("VOD description, metadata, genre, cast and director populate the lower information panel",
      "private fun renderVodInfo(item: MediaEntry?)" in player and
      "VodMetadata.parse(it.stalkerMeta)" in player and
      '"Description"' in player and "metadata.genres" in player and
      "metadata.cast" in player and "metadata.director" in player)
check("Portrait compact layout is VOD-only and landscape returns to fullscreen",
      "!isLivePlayback && !fullscreenOverride" in player and
      "ORIENTATION_PORTRAIT || windowedOverride" in player and
      "playerChrome.setFullscreen(!compact)" in player)
check("Player exposes rotation lock and unlock restores sensor orientation for VOD",
      "onToggleRotationLock = { toggleRotationLock() }" in player and
      "ActivityInfo.SCREEN_ORIENTATION_LOCKED" in player and
      "else ActivityInfo.SCREEN_ORIENTATION_SENSOR" in player)
check("VOD details page shares provider metadata and launches the native player",
      "VodMetadata.parse(item.stalkerMeta)" in vod_details and
      'putExtra("kind", item.kind.name)' in vod_details)

version = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
check("R4.11 increments Android versionCode without changing the app version name",
      'versionName = "0.10.86"' in version and "versionCode = 181" in version)
builder = (ROOT / "BUILD-IPTV-PLAYER-WINDOWS.bat").read_text(encoding="utf-8")
check("Windows stage [7/12] executes the new R4.11 regression contract",
      "check-0.10.80-r4.11-live-vod-ux.ps1" in builder and
      builder.index("[7/12]") < builder.index("check-0.10.80-r4.11-live-vod-ux.ps1") < builder.index("[8/12]"))
workflow = (ROOT / ".github/workflows/android-phone-build.yml").read_text(encoding="utf-8")
check("GitHub Actions executes the same R4.11 regression contract",
      "python3 tests/check-0.10.80-r4.11-live-vod-ux.py" in workflow)

failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(("PASS: " if ok else "FAIL: ") + name)
print(f"R4.11 Live/VOD UX and background playback contract: {len(checks)-len(failed)}/{len(checks)} passed")
if failed:
    sys.exit(1)
