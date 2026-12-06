#!/usr/bin/env python3
"""Checks intentional visual and null-safety wiring, not Android compilation."""
from pathlib import Path
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[1]
u=root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
checks={
 'nullable holder is traversed safely': 'existing?.horizontal?.layoutManager' in (u/'VodRailsAdapter.kt').read_text(),
 'old unsafe access removed': 'existing.horizontal.layoutManager' not in (u/'VodRailsAdapter.kt').read_text(),
 'coherent palette': 'val accent = Color.rgb(160,192,255)' in (u/'TvUi.kt').read_text(),
 'navbar shares accent': 'private val highlight=TvUi.accent' in (u/'NavigationRailAdapter.kt').read_text(),
 'home uses light gradient card drawable': 'R.drawable.tv_action_card' in (u/'HomeActivity.kt').read_text(),
 'search keeps dark focus': 'R.drawable.tv_focus_field)\n            setPadding(TvUi.dp(this@BrowserActivity,14)' in (u/'BrowserActivity.kt').read_text(),
 'CI compiles an Android APK': 'clean assembleDebug' in (root/'.github/workflows/android-build.yml').read_text(),
}
for path in (root/'app/src/main/res/drawable').glob('*.xml'):ET.parse(path)
for label,ok in checks.items():assert ok, label
print(f'PASS: {len(checks)} v2.8.2 visual/null-safety gates; drawable XML parsed')
