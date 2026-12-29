#!/bin/bash
# Like check.sh, but uses the export and screenshots that are already there, at most 3 at a time:
# render_only.sh "name|sample sample ..." ["name|samples" ...]   One export may be split over several arguments.
cd "$(dirname "$0")/.." || exit 1
R=$(pwd -W); O="$R/test-data/blender"; B="C:/Program Files (x86)/Steam/steamapps/common/Blender/blender.exe"
export BLENDER_USER_RESOURCES="${BLENDER_USER_RESOURCES:-$R/test-data/blender-profile}"
one() {
  n=${1%%|*}; shots=${1#*|}; id=${n}_part${shots%% *}; X="$R/test-data/exports/$n"
  "$B" --background --python-exit-code 3 --python tools/verify_in_blender.py -- "$X/$n.replay" "$O/$n" $shots > "$O/log_$id.txt" 2>&1
  a=(); for s in $shots; do a+=("$X/screenshots/ingame_$s.png" "$O/${n}_$s.png"); done
  r=$("$B" --background --factory-startup --python tools/compare_frames.py -- "${a[@]}" "$O/cmp_$id.png" 2>&1 | grep -E "SHIFT|COLOUR|rror")
  echo "== $n $shots"; grep -E "^PASS|^FAIL|^OFF|Error|SUMMARY|^IMPORT" "$O/log_$id.txt"; echo "$r"
}
for a in "$@"; do [[ $a == *"|"* ]] || { echo "expected name|samples, got: $a"; exit 2; }; done
for a in "$@"; do
  while [ "$(jobs -rp | wc -l)" -ge 3 ]; do wait -n; done
  one "$a" &
done
wait
