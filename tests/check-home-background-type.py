"""Regression gate for Kotlin receiver shadowing in the Home card construction.

This is a targeted static guard, not a replacement for compiling the Android app.
"""
from pathlib import Path
import re
root=Path(__file__).resolve().parents[1]
p=root/'app/src/main/java/com/techgorb/iptv/nativeapp/ui/HomeActivity.kt'
s=p.read_text(encoding='utf-8')
assert re.search(r'fun\s+actionTile\([^)]*backgroundRes\s*:\s*Int',s), 'actionTile must not shadow View.background'
assert 'setBackgroundResource(backgroundRes)' in s, 'actionTile needs named resource parameter'
assert 'this.background=AureaStyle.surface(this@HomeActivity,false,7)' in s, 'assign drawable to ImageView receiver explicitly'
assert 'icon:Int,background:Int' not in s, 'old shadowing parameter reintroduced'
assert not re.search(r'(?<!this\.)\bbackground\s*=\s*AureaStyle\.surface\(this@HomeActivity,false,7\)', s), 'unqualified background assignment reintroduced'
print('PASS Home tile drawable assignment and shadowing regression guard')
