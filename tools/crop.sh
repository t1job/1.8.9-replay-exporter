#!/bin/bash
# In-game screenshot and Blender render side by side: crop.sh config out.png scale sample:x0,y0,x1,y1 ...
cd "$(dirname "$0")/.." || exit 1
R=$(pwd -W); n=$1; out=$2; sc=$3; shift 3; a=()
for i in "$@"; do s=${i%%:*}; a+=("$R/test-data/exports/$n/screenshots/ingame_$s.png:${i#*:}" "$R/test-data/blender/${n}_$s.png:${i#*:}"); done
"C:/Program Files (x86)/Steam/steamapps/common/Blender/blender.exe" --background --factory-startup --python tools/crop_pairs.py -- "$R/test-data/blender/$out" $sc "${a[@]}" 2>&1 | grep -i error
