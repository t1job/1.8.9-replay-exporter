"""compare_particles.py a.replay b.replay: the same particles in both? With 60 and 20 poses per second the common moments are compared.
With "second" as third argument: b was made with a first-person camera as well and may have more."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import collections
import numpy as np
from check_particles import load


def common(path, steps):
    o, s, p, r, start = load(path); k = o['betweenSteps'] // steps
    names = [t['name'] for t in o['types']]; tex = o['textures']
    index = np.repeat(np.arange(len(start)), p['rows']); step = np.arange(len(index)) - start[index] + p['first'][index]
    keep = (step % k == 0) & (r['size'] > 0); index, step = index[keep], step[keep] // k; sp = r['sprite'][keep]
    order = {n: i for i, n in enumerate(sorted(set(names)))}; files = {n: i for i, n in enumerate(['particles/particles.png', 'particles/explosion.png', 'particles/footprint.png', 'world.png'])}
    kind = np.array([order[n] for n in names])[p['type'][index]]; t = np.array([files[n] for n in tex])[s['tex'][sp]]
    cols = [step, kind, p['time'][index], p['life'][index], p['near'][index]] + [p[v][index] for v in ('vx', 'vy', 'vz')] + [r[c][keep] for c in ('x', 'y', 'z', 'size', 'rgba', 'light')] + [t] + [s[c][sp] for c in 'ltrb']
    return sorted(set(names)), np.stack([c.astype('f8') for c in cols], 1)


def main():
    a, b = sys.argv[1:3]; steps = min(load(x)[0]['betweenSteps'] for x in (a, b))
    (na, A), (nb, B) = common(a, steps), common(b, steps); rows = lambda M: collections.Counter(map(bytes, M))
    if sys.argv[3:] == ['second']:   # b also has the surroundings of a second camera: is all of a in there?
        A[:, 4] = 0; B[:, 4] = 0; left = rows(A) - rows(B); print('MISSING' if left else 'CONTAINED', sum(left.values()), 'of', len(A), 'poses,', len(B), 'in', b.split('/')[-1]); return bool(left)
    if A.shape == B.shape and na == nb and (A == B).all():
        print('SAME', len(A), 'poses', a.split('/')[-1], b.split('/')[-1]); return 0
    x, y = rows(A), rows(B); print('DIFFERENT', len(A), len(B), 'poses; only in a', sum((x - y).values()), 'only in b', sum((y - x).values()), na == nb)
    d = np.array([np.frombuffer(k) for k in (x - y)] or np.zeros((0, 19))); e = np.array([np.frombuffer(k) for k in (y - x)] or np.zeros((0, 19)))
    np.set_printoptions(linewidth=250, suppress=True, precision=5)
    for q in (d, e):
        q = q[np.lexsort((q[:, 1], q[:, 0], q[:, 2]))]; print('made at', collections.Counter(q[:, 2]).most_common(3), 'types', {na[int(k)]: n for k, n in collections.Counter(q[:, 1]).most_common(12)} if len(q) else ''); print(q[:4])
    return 1


if __name__ == '__main__':
    sys.exit(main())
