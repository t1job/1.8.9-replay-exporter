#!/bin/bash
# Every test that needs the game, three clients at a time, about 12 minutes. Results: test-data/logs/final_run.txt
cd "$(dirname "$0")/.." || exit 1
R=$(pwd -W); L=test-data/logs; exec > $L/final_run.txt 2>&1
run(){ mkdir -p "test-data/exports/$1"; python -I tools/launch_test_client.py --game $2 --heap $3 --timeout 280 "-Dreplayexport.auto=$R/test-data/auto/$1.json" > $L/$1.txt 2>&1; echo "== $1 $3: $(tail -1 $L/$1.txt)"; sed -nE 's/.*\[ReplayExport189\]: //p' test-data/game-$2/client.log | grep -E "^Exported|UI test: (b|p|e)|failed|cancelled|damaged|checksum" | cut -c1-220; grep -a -A1 "Auto export failed" test-data/game-$2/client.log | tail -1 | cut -c1-240; }
clean(){ rm -f "test-data/game-$1/replay_exports/dialog test"* "test-data/exports/$1/"*.replay*; }
sha256sum build/libs/*.jar
run full_noob full_noob 2G & run full_noob_b full_golden 2G & run full_okayish full_okayish 2G & wait
mapfile -t A < <(tr -d '\r' < $L/args_clean.txt); tools/check_all.sh "${A[@]}" > $L/regression_final.txt 2>&1
for n in bad_cut bad_noise bad_end bad_packet bad_before bad_world bad_zip bad_text ui ui_cancel ui_replace ui_blocked; do clean $n; done
run bad_cut bad_cut 3G & run bad_noise bad_noise 3G & run bad_end bad_end 3G & wait
run bad_packet bad_packet 3G & run bad_before bad_before 3G & run bad_world bad_world 3G & wait
run bad_zip bad_zip 3G & run bad_text bad_text 3G & run ui ui 3G & wait
run ui_cancel ui_cancel 3G & run ui_replace ui_replace 3G & run ui_blocked ui_blocked 3G & wait
run n60_repeat n60 3G & run n60_p1_free golden 3G & run n60_moving moving 3G & wait
run ui_memory ui_memory 600M & python tools/kill_while_saving.py killed & wait
sha256sum build/libs/*.jar; echo FINISHED
