#!/bin/bash
# Every test that needs the game, as many clients at a time as fit in memory. Results: test-data/logs/final_run.txt
cd "$(dirname "$0")/.." || exit 1
. tools/slots.sh
R=$(pwd -W); L=test-data/logs; exec > $L/final_run.txt 2>&1
run(){ mkdir -p "test-data/exports/$1"; python -I tools/launch_test_client.py --game $2 --heap $3 --timeout 280 "-Dreplayexport.auto=$R/test-data/auto/$1.json" > $L/$1.txt 2>&1; echo "== $1 $3: $(tail -1 $L/$1.txt)"; sed -nE 's/.*\[ReplayExport189\]: //p' test-data/game-$2/client.log | grep -E "^Exported|UI test: (b|p|e)|failed|cancelled|damaged|checksum" | cut -c1-220; grep -a -A1 "Auto export failed" test-data/game-$2/client.log | tail -1 | cut -c1-240; }
clean(){ rm -f "test-data/game-$1/replay_exports/dialog test"* "test-data/exports/$1/"*.replay*; }
sha256sum build/libs/*.jar
for a in "full_noob full_noob" "full_noob_b full_golden" "full_okayish full_okayish"; do slot; run $a 2G & sleep 6; done; wait
mapfile -t A < <(tr -d '\r' < $L/args_clean.txt); tools/check_all.sh "${A[@]}" > $L/regression_final.txt 2>&1
for n in bad_cut bad_noise bad_end bad_packet bad_before bad_world bad_zip bad_text ui ui_first_person ui_cancel ui_replace ui_blocked; do clean $n; done
for n in bad_cut bad_noise bad_end bad_packet bad_before bad_world bad_zip bad_text ui ui_first_person ui_cancel ui_replace ui_blocked; do slot; run $n $n 1500M & sleep 6; done; wait
for a in "n60_repeat n60" "n60_p1_free golden" "n60_moving moving"; do slot; run $a 1500M & sleep 6; done; wait
slot; run ui_memory ui_memory 600M & sleep 6; slot; python tools/kill_while_saving.py killed & wait
sha256sum build/libs/*.jar; echo FINISHED
