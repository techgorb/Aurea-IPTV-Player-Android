from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui'
live = (SRC / 'MobileLiveActivity.kt').read_text(encoding='utf-8')
player = (SRC / 'MobilePlayerActivity.kt').read_text(encoding='utf-8')
tv = (SRC / 'TvUi.kt').read_text(encoding='utf-8')
checks = {
    'Live category content description invokes categoryButtonLabel()': 'categoryButton.contentDescription = "Choose Live TV sources and categories. ${categoryButtonLabel()}"' in live,
    'Live source/category ScrollView uses FrameLayout.LayoutParams': 'addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))' in live and 'android.widget.ScrollView.LayoutParams' not in live,
    'VOD info ScrollView uses FrameLayout.LayoutParams': 'scroll.addView(vodInfoContent, android.widget.FrameLayout.LayoutParams(-1, -2))' in player and 'android.widget.ScrollView.LayoutParams' not in player,
    'TV placeholder references the scoped TvUi.accent palette': 'setTextColor(TvUi.accent)' in tv,
}
for name, ok in checks.items():
    print(('PASS' if ok else 'FAIL') + ' ' + name)
if not all(checks.values()):
    raise SystemExit(1)
print(f'{len(checks)}/{len(checks)} R4.12.1 Kotlin compiler regression checks passed')
