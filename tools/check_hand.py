"""Compare the exported first-person hand with the one the unchanged game drew while ReplayMod spectated the same player.
check_hand.py hand.replay reference.replay.hand.txt        every object at every pose: is it there, and the box around it, in blocks. The first second (or the seconds given as
third argument) does not count: ReplayMod has only just begun to spectate and starts the arm's sway and equip movement anew."""
import os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from hands import Hand

h = Hand(sys.argv[1]); mine = h.boxes(); same = extra = lost = 0; worst, where, names, wrong = 0, None, {}, []
skip = int(60 * float(sys.argv[3] if len(sys.argv) > 3 else 1)); rows = [l.split() for l in open(sys.argv[2])]; compared = min(len(rows), len(h.rows)); flames = rod = inside = 0
for r in rows[skip:compared]:
    s, v = int(r[0]), np.array(r[1:], float).reshape(-1, 7); a = list(mine.get(s, []))
    ok = len(a) == len(v)
    for ref in v:  # the same number of faces and the nearest place
        fits = [i for i, m in enumerate(a) if m[1] == ref[0]]
        if not fits: ok = False; continue
        i = min(fits, key=lambda i: np.abs(a[i][2] - ref[1:]).max()); n, _, box = a.pop(i); d = np.abs(box - ref[1:]).max()
        names[n] = names.get(n, 0) + 1; same += 1
        if d > worst: worst, where = d, (s, n)
        if d > 2e-5: ok = False
    left = sorted(v[:, 0]) if len(v) else []
    for m in mine.get(s, []):
        if m[1] in left: left.remove(m[1])
    if ok: continue
    if left == [1] and not a and any(q[0] == 1 and np.allclose(q[1:], (-1, -1, -.5, 1, 1, -.5)) for q in v): inside += 1  # the head is inside a block: its picture covers the view; in the log too
    elif left == [1, 1] and not a: flames += 1  # drawn over the whole view, which the log of the export says
    elif len(v) == 1 and len(a) == 1 and a[0][0].startswith('fishing_rod'): rod += 1  # ReplayMod never shows a cast rod
    else: wrong.append(s)
print(f"{os.path.basename(sys.argv[1])}: {compared - skip} poses, {same} objects compared, largest difference {worst:.2e} blocks at {where}; seen: {names}")
print(f"  known: {rod} poses with a cast fishing rod, {flames} with flames and {inside} with the inside of a block over the view; {len(wrong)} other poses differ" + (f", {wrong[:40]}" if wrong else '')); print('  FAIL' if wrong or not same else '  PASS'); sys.exit(bool(wrong) or not same)
