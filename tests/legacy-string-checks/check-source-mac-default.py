#!/usr/bin/env python3
from pathlib import Path
p = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/techgorb/iptv/nativeapp/ui/SourceActivity.kt'
s = p.read_text()
assert 'mac=field(content,"Stalker MAC (the full address registered with your provider)","")' in s
assert 'localMac()' not in s and 'SecureRandom' not in s
assert 'MacAddress.normalize(mac.text.toString())' in s
assert 'mac=validatedMac.orEmpty()' in s
print('PASS: Stalker MAC is empty initially, user-provided and normalized before saving')
