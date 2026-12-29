#!/bin/bash
# Export a config with the test client, import it in Blender, compare with the in-game screenshots.
# check.sh name "sample sample ..." [game-dir]   (config test-data/auto/<name>.json)
cd "$(dirname "$0")/.." || exit 1
n=$1; shots=$2; g=${3:-$1}; R=$(pwd -W); X="$R/test-data/exports/$n"; O="$R/test-data/blender"
# A Blender profile with the unmodified add-on installed; set BLENDER_USER_RESOURCES to use another one
export BLENDER_USER_RESOURCES="${BLENDER_USER_RESOURCES:-$R/test-data/blender-profile}"
B="C:/Program Files (x86)/Steam/steamapps/common/Blender/blender.exe"; mkdir -p "$X"
echo "== $n"
python -I tools/launch_test_client.py --game "$g" --heap "${HEAP:-1500M}" --timeout 280 "-Dreplayexport.auto=$R/test-data/auto/$n.json" 2>&1 | tail -1
sed -nE 's/.*\[ReplayExport189\]: //p' "test-data/game-$g/client.log" | grep -vE "^Loaded|^NOT EXP|^- (ent|part)"
"$B" --background --python-exit-code 3 --python tools/verify_in_blender.py -- "$X/$n.replay" "$O/$n" $shots > "$O/log_$n.txt" 2>&1
grep -E "^PASS|^FAIL|Error|SUMMARY|^IMPORT|STATS" "$O/log_$n.txt"
a=(); for s in $shots; do a+=("$X/screenshots/ingame_$s.png" "$O/${n}_$s.png"); done
"$B" --background --factory-startup --python tools/compare_frames.py -- "${a[@]}" "$O/cmp_$n.png" 2>&1 | grep -E "SHIFT|COLOUR|rror"
