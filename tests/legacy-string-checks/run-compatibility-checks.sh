#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
bash tests/run-tv-focus-tests.sh
bash tests/run-native-core-tests.sh
bash tests/run-epg-parser-tests.sh
bash tests/run-xmltv-import-tests.sh
bash tests/run-mac-validation-tests.sh
bash tests/run-provider-response-tests.sh
bash tests/run-stalker-handshake-tests.sh
bash tests/run-stalker-catalog-tests.sh
bash tests/run-stalker-vod-tests.sh
bash tests/run-stalker-repository-index-tests.sh
bash tests/run-stalker-vod-paging-regression.sh
bash tests/run-vod-continuation-tests.sh
bash tests/run-vod-prefetch-tests.sh
python3 tests/native-structure-check.py
python3 tests/check-home-navigation.py
python3 tests/check-saved-source-flow.py
python3 tests/check-source-mac-default.py
python3 tests/check-vod-integration.py
python3 tests/check-v210-scope.py
python3 tests/check-android-widget-api.py
python3 tests/check-v211-epg-ui.py
python3 scripts/release-audit.py
echo 'PASS: all native core / provider / Stalker / structure checks'
