#!/bin/bash
# Packs the helper and runs its tests, each in an empty Blender profile: run_helper_tests.sh addon.zip a.replay b.replay pov.replay [hand.replay skin.png [particles.replay]]
# a and b: two exports without a first-person camera; pov: one with it; hand: one with arms and items; particles: one with many. The last tests open a Blender window for some minutes.
cd "$(dirname "$0")/.." || exit 1
for f in "$@"; do [ -f "$f" ] || { echo "no such file: $f"; exit 1; }; done
R=$(pwd -W); W="$R/test-data/helper"; addon=$1; a=$(cygpath -m "$(realpath "$2")"); b=$(cygpath -m "$(realpath "$3")"); pov=$(cygpath -m "$(realpath "$4")")
B="C:/Program Files (x86)/Steam/steamapps/common/Blender/blender.exe"; mkdir -p "$W"; python tools/pack_helper.py "$W/helper.zip" > /dev/null
P="${TMPDIR:-/tmp}/helper_tests_$$"; mkdir -p "$P"; P=$(cygpath -m "$P")
part(){ local n=${1/:/_}; mkdir -p "$P/helper_test_$n"; BLENDER_USER_RESOURCES="$P/helper_test_$n" "$B" --background --python-exit-code 3 --python tools/test_helper.py -- "$1" "$W/helper.zip" "$addon" "$a" "$b" "$W/work_$n" > "$W/$n.txt" 2>&1; }
part install & part render:NONE & wait; part render:MINECRAFT & part render:SUN & wait
export BLENDER_USER_RESOURCES="$P/helper_test_install"  # has both add-ons installed now
"$B" --python tools/test_helper_window.py -- "$a" "$W/window" > "$W/window_out.txt" 2>&1
"$B" --python tools/test_first_person_window.py -- "$pov" "$W/window" >> "$W/window_out.txt" 2>&1
w="window/window window/first_person_window"
if [ -n "$5" ]; then w="$w window/hand_window"; "$B" --python tools/test_hand_window.py -- "$(cygpath -m "$(realpath "$5")")" "$(cygpath -m "$(realpath "$6")")" "$W/window" >> "$W/window_out.txt" 2>&1; fi
if [ -n "$7" ]; then w="$w window/particles_window"; "$B" --python tools/test_particles_window.py -- "$(cygpath -m "$(realpath "$7")")" "$W/window" >> "$W/window_out.txt" 2>&1; fi
for f in install render_NONE render_MINECRAFT render_SUN $w; do
  echo "== $f: $(grep -c ^PASS "$W/$f.txt") passed"; grep -E "^FAIL|^SUMMARY|^Traceback" "$W/$f.txt" | cut -c1-300; grep -q ^SUMMARY "$W/$f.txt" || echo "FAIL: ended without a summary"
done
rm -rf "$P"
