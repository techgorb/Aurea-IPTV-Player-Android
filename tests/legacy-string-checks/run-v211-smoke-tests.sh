#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
bash tests/run-native-core-tests.sh
bash tests/run-epg-parser-tests.sh
bash tests/run-xmltv-import-tests.sh
bash tests/run-vod-prefetch-tests.sh
bash tests/run-vod-continuation-tests.sh
python3 tests/native-structure-check.py
python3 tests/check-sqlite-migration.py
python3 tests/check-saved-source-flow.py
python3 tests/check-vod-integration.py
python3 tests/check-v210-scope.py
python3 tests/check-android-widget-api.py
python3 tests/check-v211-epg-ui.py
echo 'PASS: available offline core, EPG, VOD prefetch and UI/database structural tests'
