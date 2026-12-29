"""Compare two exports of the same path: compare_exports.py a.replay b.replay. Prints every file that differs."""
import io, struct, sys, zipfile


def read(b):
    f, res = io.BytesIO(b), {}
    g = lambda m: struct.unpack('>' + m, f.read(struct.calcsize('>' + m)))
    for _ in range(g('i')[0]):
        n = f.read(g('H')[0]).decode(); fmt, start, count = g('bii')
        for ch in range((0, 3, 7, 10)[fmt]):
            res[n, start, ch] = g(f'{count}f')
    return res


a, b = (zipfile.ZipFile(p) for p in sys.argv[1:3])
A, B = set(a.namelist()), set(b.namelist())
print('files', len(A), len(B), 'only in one:', sorted(A ^ B)[:20])
bad = 0
for n in sorted(A & B):
    x, y = a.read(n), b.read(n)
    if x == y:
        continue
    bad += 1
    if n.endswith('.anim'):
        x, y = read(x), read(y)
        worst = max(((max(abs(p - q) for p, q in zip(x[k], y[k])), k) for k in x.keys() & y.keys()), default=None)
        print('DIFFERS', n, 'same curves' if x.keys() == y.keys() else 'other curves', 'largest difference', worst)
    else:
        print('DIFFERS', n, len(x), len(y))
print('IDENTICAL' if not bad and A == B else f'{bad} files differ')
