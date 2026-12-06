#!/usr/bin/env python3
"""Guard against the unsupported Kotlin EditText singleLine assignment."""
from pathlib import Path
import re
root = Path(__file__).resolve().parents[1]
for kt in (root / 'app/src/main/java').rglob('*.kt'):
    data = kt.read_text(encoding='utf-8')
    if re.search(r'(?<![\w.])singleLine\s*=', data):
        raise SystemExit(f'FAIL: Invalid Kotlin singleLine assignment in {kt}')
source = (root / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/BrowserActivity.kt').read_text(encoding='utf-8')
assert 'setSingleLine(true)' in source
print('PASS: Android EditText uses setSingleLine(true); no unsupported singleLine assignments')
