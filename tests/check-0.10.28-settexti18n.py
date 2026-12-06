#!/usr/bin/env python3
"""Regression check for locale-safe numeric opacity TextView labels."""
from pathlib import Path
root = Path(__file__).resolve().parents[1]
settings = (root / "app/src/main/java/com/techgorb/iptv/nativeapp/ui/SettingsActivity.kt").read_text()
strings = (root / "app/src/main/res/values/strings.xml").read_text()
assert 'opacityValue.text="Opacity $percent%"' not in settings
assert 'opacityValue.text="Opacity ${TvPreferences.categoryOpacity(this)}%"' not in settings
assert settings.count('R.string.settings_opacity_percent') == 2
assert 'settings_opacity_percent">Opacity %1$d%%</string>' in strings
print("PASS: SetTextI18n numeric opacity labels use a locale-formatted Android string resource")
