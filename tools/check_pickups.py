"""Items that fly to whoever picks them up: is the exported item where the game draws it? check_pickups.py export.replay
Turning around its own axis leaves the middle of a model in place, so x and z must agree; the height includes the hovering."""
import json, os, sys, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from anims import curves

path = sys.argv[1]; z = zipfile.ZipFile(path)
total = json.loads(z.read('particles.json'))['poses'] + 1
items = {n: curves(z.read(n), total)['transform'] for n in z.namelist() if n.endswith('.anim') and 'Item_' in n and 'shadow' not in n}
worst = 0; low, high = 9, -9; n = 0; used = set(); steps = set()
for line in open(path + '.particles.gz.pickups.txt'):
    s, x, y, zz = line.split(); s = int(s); p = np.array([float(x), float(y), float(zz)])
    near = min((max(abs(q[s][0] - p[0]), abs(q[s][2] - p[2])), k) for k, q in items.items() if not np.isnan(q[s][0])); y = p[1] - items[near[1]][s][1]
    worst = max(worst, near[0]); low, high = min(low, y), max(high, y); n += 1; used.add(near[1]); steps.add(s)
ok = n > 0 and worst < 1e-3 and -.05 < low and high < .5
print('PASS' if ok else 'FAIL', path.split('/')[-1], f'{n} draws of flying items at {len(steps)} moments, {len(used)} items; sideways at most {worst:.2g} blocks apart, model {low:.3f} to {high:.3f} above')
sys.exit(not ok)
