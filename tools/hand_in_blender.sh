#!/bin/bash
# Blender test of the first-person hand, then compare its pictures with the game: hand_in_blender.sh name [frame,frame,...] [engine]
# (exports test-data/exports/<name> and, for pictures, <name>_ref)
cd "$(dirname "$0")/.." || exit 1
R=$(pwd -W); W="$R/test-data/first_person"; n=$1; f="test-data/exports/$n/$n.replay"; mkdir -p "$W"
export BLENDER_USER_RESOURCES="${BLENDER_USER_RESOURCES:-$R/test-data/blender-profile}"
B="C:/Program Files (x86)/Steam/steamapps/common/Blender/blender.exe"
for p in make reopen; do
  "$B" --background --python-exit-code 3 --python tools/test_hand.py -- $p "$f" "$W" "$2" $3 > "$W/${p}_$n.txt" 2>&1
  { echo "== $n $p"; grep -E "^FAIL|^PASS|^setup|rror|SUMMARY" "$W/${p}_$n.txt" | cut -c1-420; }
done
[ -n "$2" ] || exit 0
a=(); for s in ${2//,/ }; do a+=("$R/test-data/exports/${n}_ref/screenshots/ingame_$s.png" "$W/${n}_pov_$s.png"); done
"$B" --background --factory-startup --python tools/compare_frames.py -- "${a[@]}" "$W/cmp_$n.png" 2>&1 | grep -E "SHIFT|rror"
