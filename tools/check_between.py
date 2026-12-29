"""How far Blender's motion between two samples is from what the game draws there.

check_between.py normal.replay fine.replay      (fine: the same path, exported with "rate" 100)
"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from anims import Replay, between, matrices

a, b = Replay(sys.argv[1]), Replay(sys.argv[2])
k = round(b.total / a.total)
times = np.arange((a.total - 1) * k) / k
inner = np.arange(len(times)) % k != 0
kinds, worst = {}, []
for e in a.parents:
    if e not in b.parents or e == 'Camera':
        continue
    pa, pb = a.points(e, times), b.points(e)
    kind = 'shadow' if e.endswith('_shadow') else 'player' if 'right_leg' in pa and 'jacket' in pa else 'other'
    for part in pa.keys() & pb.keys():
        d = np.linalg.norm(pa[part] - pb[part][:len(times)], axis=2).max(1)
        d = np.where(inner, d, np.nan)
        ok = d[~np.isnan(d)]
        if len(ok):
            kinds.setdefault(kind, []).append(ok)
            worst.append((round(float(ok.max()), 4), e, part, round(float(times[int(np.nanargmax(d))]), 2)))
for kind, v in kinds.items():
    v = np.concatenate(v)
    print(f'{kind}: {len(v)} part poses between samples, distance from the game in blocks: median {np.median(v):.5f}, '
          f'95% {np.percentile(v, 95):.5f}, 99% {np.percentile(v, 99):.5f}, 99.9% {np.percentile(v, 99.9):.5f}, max {v.max():.4f}')
print('worst', sorted(worst, reverse=True)[:10])
ca, cb = between(a.curves('Camera')['transform'], times, a.extra.get('Camera', {}).get('transform')), b.curves('Camera')['transform'][:len(times)]
look = lambda v: matrices(v)[:, :3, :3]
angle = np.degrees(np.arccos(np.clip((np.einsum('tij,tij->t', look(ca), look(cb)) - 1) / 2, -1, 1)))
fov = np.interp(times, np.arange(a.total), a.fov) - b.fov[:len(times)]
print(f'camera: position max {np.linalg.norm(ca[:, :3] - cb[:, :3], axis=1).max():.4f} blocks, rotation 99% {np.percentile(angle, 99):.3f}, '
      f'max {angle.max():.3f} degrees, fov max {abs(fov).max():.3f} degrees')
