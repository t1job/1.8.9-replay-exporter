#!/bin/bash
# Only the exports, as many clients at once as fit: run_exports.sh name name ...  (configs test-data/auto/<name>.json)
cd "$(dirname "$0")/.." || exit 1
. tools/slots.sh
R=$(pwd -W)
one(){ python -I tools/launch_test_client.py --game "$1" --heap "${HEAP:-1G}" --timeout 280 "-Dreplayexport.auto=$R/test-data/auto/$1.json" > "test-data/logs/$1.txt" 2>&1; echo "== $1: $(tail -1 "test-data/logs/$1.txt" | cut -c1-60)"; sed -nE 's/.*\[ReplayExport189\]: //p' "test-data/game-$1/client.log" | grep -E "irst-person (camera|player)|failed" | cut -c1-220; }
for a in "$@"; do slot; one "$a" & sleep 5; done; wait; echo FINISHED
