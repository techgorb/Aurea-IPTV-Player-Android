#!/usr/bin/env python3
"""R4.8 source guards for the player, subtitle controls, favourites and Settings UX."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui"

def read(name: str) -> str:
    return (SRC / name).read_text(encoding="utf-8")

mobile = read("MobilePlayerActivity.kt")
vlc = read("VlcFallbackActivity.kt")
chrome = read("UnifiedPlayerChrome.kt")
appearance = read("SubtitleAppearance.kt")
settings = read("MobileSettingsActivity.kt")
content_actions = read("ContentActions.kt")
home = read("MobileHomeActivity.kt")
library = read("MobileLibraryActivity.kt")
all_library = read("MobileAllLibraryActivity.kt")
details = read("MobileVodDetailsActivity.kt")
live = read("MobileLiveActivity.kt")
tv_ui = read("TvUi.kt")
rails = read("VodRailsAdapter.kt")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")

def require(ok: bool, message: str) -> None:
    if not ok:
        raise SystemExit("FAIL: " + message)
    print("PASS: " + message)

# Subtitle controls are exposed in both player menus.
require("showSubtitlePlayerSettings" in mobile and "showSubtitlePlayerSettings" in vlc,
        "both player backends expose in-player subtitle settings")
require("showSubtitleSyncFloater" in mobile and "showSubtitleSync()" in vlc,
        "both players expose subtitle timing adjustments")
require("showSubtitleFontSizes" in mobile and "showSubtitleFontSizes" in vlc,
        "both players expose font-size selection")
require("showSubtitleTextColors" in mobile and "showSubtitleTextColors" in vlc and "KEY_TEXT_COLOR" in appearance and "textColors" in appearance,
        "text colour is selectable and persisted")
require("Media3 embedded tracks do not expose delay control" in mobile,
        "Media3 embedded-track sync limitation is communicated accurately")

# Portrait VOD uses a 16:9 host with information beneath; landscape expands.
for name, source in (("Media3", mobile), ("LibVLC", vlc)):
    require("isPortraitCompactPlayer" in source and "applyResponsivePlayerLayout" in source,
            f"{name} supports the compact portrait VOD layout")
    require("width * 9f / 16f" in source and "vodInfoPanel" in source,
            f"{name} keeps a 16:9 VOD preview above title details")
    require("toggleRotationLock" in source and "SCREEN_ORIENTATION_LOCKED" in source,
            f"{name} has a separate orientation lock")
    require("toggleFullscreen" in source and "windowedOverride" in source and "fullscreenOverride" in source,
            f"{name} has portrait/landscape fullscreen and windowed toggles")
require(not re.search(r'android:name="\.ui\.(?:MobilePlayerActivity|VlcFallbackActivity)"[^>]*android:screenOrientation="sensorLandscape"', manifest),
        "phone player activities are no longer forced to landscape")
require("onToggleRotationLock" in chrome and "onToggleFullscreen" in chrome and "fullscreenButton" in chrome and "else \"↻\"" in chrome,
        "shared controls expose rotation lock and bottom-row fullscreen")
require("fun setCompactMode(compact: Boolean)" in chrome,
        "portrait player uses compact control layout")

# Aspect ratio only changes after a choice is selected.
require('aspectButton = button("▭"' in chrome and 'button("AR"' not in chrome,
        "aspect-ratio action uses an icon rather than AR text")
for name, source in (("Media3", mobile), ("LibVLC", vlc)):
    require("showAspectRatioMenu()" in source and "setAspectRatio(index)" in source,
            f"{name} opens a selectable aspect-ratio menu")

# Compact heart actions, with long-press Add/Remove menu.
require('"Remove from favourites"' in content_actions and '"Add to favourites"' in content_actions,
        "shared long-press actions offer Add or Remove from favourites")
for name, source in (("Home", home), ("Movies and series", library), ("All library", all_library), ("VOD details", details), ("Live TV", live)):
    require('"♥"' in source and '"♡"' in source,
            f"{name} uses a heart favourite control")
require("cornerActionIcon" in tv_ui and 'if(active) "♥" else "♡"' in tv_ui and "ContentActions.show" in tv_ui,
        "TV poster cards use consistent heart actions and long-press menu")
require("onFavoriteLongPress" in rails and "cornerActionIcon" in rails,
        "VOD rails expose long-press heart actions")
for name, source in (("Home", home), ("Movies and series", library), ("All library", all_library)):
    require("setOnLongClickListener" in source and "ContentActions.show" in source,
            f"{name} long-press can remove an item from favourites")

# Native Settings landing page and categories.
require("addCategoryRow(" in settings and 'MobileUi.text(this, "Settings", 26f, true)' in settings,
        "Settings home uses the lightweight Minimal Dark category list")
for category in ("Connections", "Downloads & storage", "Library & artwork", "Subtitles", "Playback", "Security & privacy"):
    require(f'createCategoryPage("{category}"' in settings,
            f"Settings contains the {category} category")
require("WebView" not in settings,
        "Settings remains native Android")

print("PASS: R4.8 player UX regression contract completed.")
