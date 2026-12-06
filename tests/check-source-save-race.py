from pathlib import Path
p = Path('app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSourceActivity.kt')
s = p.read_text()
start = s.index('    private fun saveOnly()')
end = s.index('    private fun saveAndScan()', start)
block = s[start:end]
assert 'setBusy(true)' in block, 'save-only path must lock both save actions before launching async persistence'
assert 'setBusy(false)' in block, 'save-only path must re-enable actions after persistence failure'
assert 'saveOnlyButton.isEnabled = !value' in s, 'busy state must disable the save-only control'
assert 'saveButton.isEnabled = !value' in s, 'busy state must disable the save-and-scan control'
print('PASS: save-only source persistence is protected against duplicate taps')
