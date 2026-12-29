"""Where the bytes of a .replay go, and what is in it more than once: check_duplicates.py file.replay ..."""
import hashlib, sys, zipfile
from collections import Counter, defaultdict

for p in sys.argv[1:]:
    z = zipfile.ZipFile(p); kinds = defaultdict(lambda: [0, 0, 0]); same = defaultdict(list); lines = Counter(); faces = Counter(); verts = [0, 0]
    for i in z.infolist():
        k = i.filename.rsplit('.', 1)[-1]; kinds[k][0] += 1; kinds[k][1] += i.file_size; kinds[k][2] += i.compress_size
        b = z.read(i); same[hashlib.sha1(b).digest()].append((i.filename, i.file_size, i.compress_size))
        if k == 'obj':
            t = [l for l in b.decode().split('\n')]; v = [l for l in t if l.startswith('v ')]; verts[0] += len(v); verts[1] += len(set(v))
            pos, uv = v, [l for l in t if l.startswith('vt ')]
            if i.filename.startswith(('section', 'timed')) and '_light_' not in i.filename and 'timed' not in i.filename:
                for l in t:
                    if l.startswith('f '): faces[tuple(sorted(pos[int(q.split('/')[0]) - 1] for q in l.split()[1:]))] += 1
    print(p.split('/')[-1]); [print('  ', k, 'files %d, %.1f MB, packed %.1f MB' % (n, a / 1e6, c / 1e6)) for k, (n, a, c) in sorted(kinds.items(), key=lambda q: -q[1][2])]
    twice = [v for v in same.values() if len(v) > 1]
    print('   identical files:', sum(len(v) - 1 for v in twice), 'extra copies, %.2f MB packed' % (sum(q[2] for v in twice for q in v[1:]) / 1e6), sorted(((len(v), v[0][0], v[0][1]) for v in twice), key=lambda q: -q[0] * q[2])[:6])
    print('   vertices', verts[0], 'different', verts[1], '| still world faces', sum(faces.values()), 'in the same place and vertices as another', sum(c - 1 for c in faces.values()))
