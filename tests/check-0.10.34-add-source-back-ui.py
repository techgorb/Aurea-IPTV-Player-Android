from pathlib import Path

root = Path(__file__).resolve().parents[1]
source = (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceActivity.kt').read_text()
gradle = (root / 'app/build.gradle.kts').read_text()

assert 'MobileUi.button(this, "‹ Back")' not in source, 'The oversized full-width Back button must not return.'
assert 'val header = LinearLayout(this).apply {' in source
assert 'orientation = LinearLayout.HORIZONTAL' in source
# R4.13 has two compact back controls: first-run setup returns from the type
# picker, while the details form returns to that picker (or closes when editing).
assert 'header.addView(MobileUi.button(this, "‹") { finish() }.apply {' in source
assert 'val backButton = MobileUi.button(this, "‹") {' in source
assert 'typeDetailsShown = false; requestLocalM3uPicker = false; buildSourceTypeScreen()' in source
assert 'contentDescription = "Back"' in source
assert 'LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42))' in source
assert 'header.addView(MobileUi.label(this, "Connections")' in source
assert 'versionCode = 181' in gradle and 'versionName = "0.10.86"' in gradle

print('PASS: Add Source has a compact 42dp square back control beside the Connections label; no full-width Back button; release identity 0.10.86 / code 181.')
