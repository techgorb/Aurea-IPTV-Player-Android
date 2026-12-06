#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
kotlinc "$ROOT/app/src/main/java/com/techgorb/iptv/nativeapp/data/PortableBackupCrypto.kt" \
  "$ROOT/tests/PortableBackupCryptoTest.kt" -include-runtime -d "$OUT/portable-backup-crypto.jar"
java -jar "$OUT/portable-backup-crypto.jar"
