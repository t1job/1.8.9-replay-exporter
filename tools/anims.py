"""Reads .replay animation into arrays and rebuilds world matrices the way Blender does. Independent of the exporter."""
import io, json, struct, zipfile
import numpy as np

IDENTITY = np.array([0, 0, 0, 1, 0, 0, 0, 1, 1, 1.0])


def curves(b, total):
    """part -> array [sample, 10]: position, quaternion wxyz, scale; NaN where the part is not there"""
    f, res, last = io.BytesIO(b), {}, {}
    get = lambda m: struct.unpack('>' + m, f.read(struct.calcsize('>' + m)))
    for _ in range(get('i')[0]):
        name = f.read(get('H')[0]).decode(); fmt, start, n = get('bii')
        a = res.setdefault(name, np.full((total, 10), np.nan))
        ch = (0, 3, 7, 10)[fmt]
        if not ch:
            a[start:start + n] = last[name]
            continue
        v = np.tile(IDENTITY, (n, 1))
        v[:, :ch] = np.frombuffer(f.read(4 * n * ch), '>f4').reshape(ch, n).T
        a[start:start + n] = v; last[name] = v[-1]
    return res


def matrices(v):
    q = v[:, 3:7] / np.linalg.norm(v[:, 3:7], axis=1, keepdims=True)
    w, x, y, z = q.T
    r = np.stack([1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y),
                  2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x),
                  2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y)], 1).reshape(-1, 3, 3)
    m = np.zeros((len(v), 4, 4)); m[:, 3, 3] = 1
    m[:, :3, :3] = r * v[:, None, 7:10]; m[:, :3, 3] = v[:, :3]
    return m


def between(a, times, extra=None):
    """Linear keyframes evaluated at fractional samples, as Blender does. extra: (times, values) of more keyframes."""
    there = ~np.isnan(a[:, 0])
    k, v = np.flatnonzero(there).astype(float), a[there]
    if extra is not None:
        k = np.concatenate([k, extra[0]]); o = np.argsort(k, kind='stable')
        k, v = k[o], np.concatenate([v, extra[1]])[o]
    r = np.stack([np.interp(times, k, c) for c in v.T], 1)
    r[~there[np.floor(times + 1e-9).astype(int)]] = np.nan
    return r


def extras(b, steps):
    """entity -> part -> (times in samples, values) from between_samples.bin"""
    res, i = {}, 4

    def utf():
        nonlocal i
        n = struct.unpack_from('>H', b, i)[0]; i += 2 + n
        return b[i - n:i].decode()
    for _ in range(struct.unpack_from('>i', b)[0]):
        e = res.setdefault(utf(), {})
        n = struct.unpack_from('>i', b, i)[0]; i += 4
        for _ in range(n):
            part = utf(); c, ch = struct.unpack_from('>ii', b, i); i += 8
            t = np.frombuffer(b, '>i4', c, i) / steps; i += 4 * c
            v = np.tile(IDENTITY, (c, 1)); v[:, :ch] = np.frombuffer(b, '>f4', c * ch, i).reshape(ch, c).T; i += 4 * c * ch
            e[part] = t, v
    assert i == len(b)
    return res


class Replay:
    def __init__(self, path):
        self.z = zipfile.ZipFile(path)
        self.info = json.loads(self.z.read('camera_info.json'))
        self.total = len(self.info['verticalFovDegrees'])
        self.parents = json.loads(self.z.read('entities.json'))
        name = 'between_samples.bin'
        self.extra = extras(self.z.read(name), self.info['betweenSteps']) if name in self.z.namelist() else {}
        self.fov = np.array(self.info['verticalFovDegrees'])

    def curves(self, entity):
        return curves(self.z.read(entity + '.anim'), self.total)

    def corners(self, entity):
        """part -> the eight corners of its mesh"""
        res, cur = {}, None
        if entity + '.obj' not in self.z.namelist():
            return res
        for line in self.z.read(entity + '.obj').decode().splitlines():
            t = line.split()
            if t and t[0] == 'g':
                cur = res.setdefault(t[1], [])
            elif t and t[0] == 'v':
                cur.append([float(c) for c in t[1:4]])
        out = {}
        for k, v in res.items():
            lo, hi = np.min(v, 0), np.max(v, 0)
            out[k] = np.array([[(lo, hi)[i >> j & 1][j] for j in range(3)] + [1] for i in range(8)])
        return out

    def points(self, entity, times=None):
        """part -> [time, 8, 3] corners in world space, NaN where hidden"""
        c = self.curves(entity)
        if times is not None:
            c = {k: between(v, times, self.extra.get(entity, {}).get(k)) for k, v in c.items()}
        world = {}

        def get(part):
            if part not in world:
                m = matrices(c[part])
                world[part] = m if part == 'transform' else get(self.parents[entity].get(part, 'transform')) @ m
            return world[part]
        return {p: np.einsum('tij,kj->tki', get(p), v)[..., :3] for p, v in self.corners(entity).items()}
