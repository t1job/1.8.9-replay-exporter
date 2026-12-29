"""Compares exported particles with what the unchanged game sent to the graphics card for them (config "particleReference").
check_particles.py export.replay [every]   every n-th recorded sample only. Exit code 1 if anything is off."""
import gzip, io, json, struct, sys, zipfile
import numpy as np

NAMES = ['particles/particles.png', 'particles/explosion.png', 'particles/footprint.png', 'world.png']


def load(path):
    """-> header, sprites, particles, rows (dict of columns), first row of each particle"""
    z = zipfile.ZipFile(path); o = json.loads(z.read('particles.json')); raw = z.read('particles.bin')
    raw = np.frombuffer(gzip.decompress(raw) if raw[:2] == b'\x1f\x8b' else raw, np.uint8); at = 0

    def table(count, names, floats):
        nonlocal at
        res = {}
        for n in names:
            v = raw[at:at + 4 * count].reshape(4, count).T.copy().view('>u4').ravel(); at += 4 * count
            res[n] = v.astype('u4').view('f4') if n in floats else v.astype(np.int64)
        return res
    s = table(o['sprites'], ('tex', 'l', 't', 'r', 'b'), 'ltrb')
    p = table(o['particles'], ('type', 'first', 'rows', 'time', 'life', 'near', 'vx', 'vy', 'vz'), ('vx', 'vy', 'vz'))
    r = table(o['rows'], ('x', 'y', 'z', 'size', 'rgba', 'light', 'sprite'), ('x', 'y', 'z', 'size'))
    assert at == len(raw)
    return o, s, p, r, np.concatenate(([0], np.cumsum(p['rows'])[:-1]))


def reference(path, every=1):
    """-> sample, camera, rotation, texture, corners (n,4,5), rgba, light"""
    f = gzip.open(path); n = 0
    kind = np.dtype([('tex', '>i4'), ('v', '>f4', (4, 5)), ('rgba', '>u4'), ('light', '>u4')])
    while True:
        head = f.read(4 + 24 + 20 + 4)
        if not head:
            return
        sample, *v, count = struct.unpack('>i3d5fi', head); data = f.read(count * kind.itemsize); n += 1
        if (n - 1) % every == 0:
            q = np.frombuffer(data, kind); yield sample, np.array(v[:3]), v[3:], q


def main():
    path = sys.argv[1]; every = int(sys.argv[2]) if len(sys.argv) > 2 else 1
    o, s, p, r, start = load(path); steps = o['betweenSteps']; tex = np.array([NAMES.index(t) for t in o['textures']])
    flat = np.array([t['flat'] for t in o['types']])
    worst = dict.fromkeys(('position', 'uv', 'colour', 'light'), 0.0); quads = samples = missing = extra = 0; types = set(); most = 0; where = ''
    for sample, cam, (rx, rxz, rz, ryz, rxy), q in reference(path + '.particles.gz', every):
        step = sample * steps; on = np.flatnonzero((p['first'] <= step) & (step < p['first'] + p['rows'])); row = start[on] + step - p['first'][on]
        q = q[np.ptp(q['v'][:, :, :3], 1).max(1) > 0]                    # some have no size at the very moment
        seen = r['size'][row] > 0; on, row = on[seen], row[seen]; samples += 1; quads += len(q); most = max(most, len(q))
        extra += max(0, len(on) - len(q)); missing += max(0, len(q) - len(on))
        if not len(on) or not len(q):
            continue
        h = r['size'][row].astype(float); c = np.stack([r[k][row] for k in 'xyz'], 1).astype(float) - cam; f = flat[p['type'][on]]
        a = np.array([-1, -1, 1, 1]); b = np.array([-1, 1, 1, -1])      # the game's four corners
        move = np.stack([a * rx + b * ryz, b * rxz, a * rz + b * rxy], 1)
        corner = c[:, None] + h[:, None, None] * np.where(f[:, None, None], np.array([[-1, 0, 1], [1, 0, 1], [1, 0, -1], [-1, 0, -1]])[None], move[None])
        sp = r['sprite'][row]; L, T, R, B = (s[k][sp].astype(float) for k in 'ltrb')
        u = np.where(f[:, None], np.stack([L, R, R, L], 1), np.stack([R, R, L, L], 1)); v = np.where(f[:, None], np.stack([B, B, T, T], 1), np.stack([B, T, T, B], 1))
        ours = np.concatenate([corner,  u[..., None], v[..., None]], 2)
        # lava ends upside down: the same picture whichever corner comes first, so start both at the same side of the texture
        first = lambda g: np.where((g[:, 0, 3] < g[:, 2, 3])[:, None, None], np.roll(g, 2, 1), g)
        q = q.copy(); q['v'][..., 3:] -= np.floor(q['v'][..., 3:].min(1, keepdims=True) + 1e-7)   # the texture repeats
        ours = first(ours); q['v'] = first(q['v'])
        byte = lambda x: np.stack([x >> k & 255 for k in (24, 16, 8, 0)], 1).astype(float)
        A = np.concatenate([ours.reshape(len(on), 20), byte(r['rgba'][row]) / 1000, byte(r['light'][row]) / 1000, tex[s['tex'][sp]][:, None] * 100.], 1).astype('f4')
        B_ = np.concatenate([q['v'].reshape(len(q), 20), byte(q['rgba'].astype(np.int64)) / 1000, byte(q['light'].astype(np.int64)) / 1000, q['tex'][:, None] * 100.], 1).astype('f4')
        # each drawn particle to its own nearest exported one
        free = np.ones(len(A), bool)
        order = np.argsort(A[:, 0]); key = A[order, 0]
        for i in range(len(B_)):
            lo, hi = np.searchsorted(key, (B_[i, 0] - .01, B_[i, 0] + .01)); near = order[lo:hi]; near = near[free[near]]
            if not len(near):
                missing += 1; continue
            d = np.abs(A[near] - B_[i]); k = np.argmin(d.sum(1)); d = d[k]; free[near[k]] = False
            if d[28] > 1 or d[:20].max() > 1e-2:
                missing += 1
                if missing < 4: print('  unmatched at', sample, 'drawn', B_[i].round(4).tolist(), 'nearest', A[near[k]].round(4).tolist(), o['types'][p['type'][on[near[k]]]]['name'])
                continue
            g = d[:20].reshape(4, 5)
            # floats get coarser with the distance, in the game as well: from 64 blocks on, allow that much more
            for n, w in (('position', g[:, :3].max() / max(1, np.abs(c[near[k]]).max() / 64)), ('uv', g[:, 3:].max()), ('colour', d[20:24].max() * 1000), ('light', d[24:28].max() * 1000)):
                if w > worst[n]:
                    worst[n] = float(w)
                    if n == 'position': where = f"{o['types'][p['type'][on[near[k]]]]['name']}, half size {h[near[k]]:.3g}, {np.abs(c[near[k]]).max():.0f} blocks from the camera"
        types |= {o['types'][t]['name'] for t in p['type'][on]}
    ok = not missing and not extra and worst['position'] < 2e-5 and worst['uv'] < 1e-6 and worst['colour'] < .01 and worst['light'] < .01
    print('PASS' if ok else 'FAIL', path.split('/')[-1], f'{samples} samples, {quads} drawn particles, at most {most} at once, {len(types)} types; not exported {missing}, too many {extra}; largest differences:',
          {k: float(f'{v:.3g}') for k, v in worst.items()}, '- position:', where)
    sys.exit(not ok)


if __name__ == '__main__':
    main()
