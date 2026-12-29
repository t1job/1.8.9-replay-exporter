"""List how the in-between poses of two exports of the same moment differ: compare_between.py a.replay b.replay"""
import struct, sys, zipfile
import numpy as np


def read(p):
    d = zipfile.ZipFile(p).read('between_samples.bin'); at = 0; out = {}

    def i():
        nonlocal at
        at += 4; return struct.unpack_from('>i', d, at - 4)[0]

    def name():
        nonlocal at
        n = struct.unpack_from('>H', d, at)[0]; at += 2 + n; return d[at - n:at].decode()
    for _ in range(i()):
        e = name()
        for _ in range(i()):
            part, n, c = name(), i(), i()
            steps = np.frombuffer(d, '>i4', n, at); at += 4 * n
            v = np.frombuffer(d, '>f4', n * c, at).reshape(c, n); at += 4 * n * c
            out[e, part] = steps, v
    return out


a, b = map(read, sys.argv[1:3]); total = 0; rows = []
for k in sorted(set(a) | set(b)):
    if k not in a or k not in b or not np.array_equal(a[k][0], b[k][0]): rows.append((9, k, 'other steps')); continue
    diff = np.abs(a[k][1].astype(float) - b[k][1]).max(0); total += len(diff)
    if diff.max() > 0: rows.append((float(diff.max()), k, int((diff > 0).sum()), 'steps', a[k][0][diff > 0][:4].tolist()))
rows.sort(key=lambda r: -r[0]); print(total, 'poses,', sum(r[2] for r in rows if r[2] != 'other steps'), 'differ, in', len(rows), 'of', len(a), 'parts'); print(*rows[:12], sep='\n')
