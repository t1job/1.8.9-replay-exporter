"""Compare an export that starts later with the same moments of a longer one: check_drift.py long.replay short.replay offset_samples"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from anims import Replay
a, b, k = Replay(sys.argv[1]), Replay(sys.argv[2]), int(sys.argv[3])
origin = [np.array(__import__('json').loads(r.z.read('meta.json'))['origin'], float) for r in (a, b)]
n, worst, only = 0, [], []
for e in b.parents:
    if e not in a.parents:
        only.append(e); continue
    pa, pb = a.points(e), b.points(e)
    for part in pb:
        if part not in pa:
            only.append((e, part)); continue
        x, y = pa[part][k:k + b.total] + origin[0], pb[part] + origin[1]
        d = np.abs(x - y).max((1, 2)); vis = np.isnan(x[:, 0, 0]) != np.isnan(y[:, 0, 0])
        ok = d[~np.isnan(d)]; n += len(ok)
        worst.append((round(float(ok.max()), 6) if len(ok) else 0, int(vis.sum()), e, part))
worst.sort(reverse=True)
ca, cb = a.curves('Camera')['transform'][k:k + b.total], b.curves('Camera')['transform']
print(f'{n} part poses, largest corner difference {worst[0][0]} blocks, shown/hidden differs in {sum(w[1] for w in worst)}, only in the later one {only[:6]};',
      f'camera {np.abs(ca[:, :3] + origin[0] - cb[:, :3] - origin[1]).max():.2e} blocks, {np.abs(np.abs((ca[:, 3:7] * cb[:, 3:7]).sum(1)) - 1).max():.1e}; worst', worst[:4])
