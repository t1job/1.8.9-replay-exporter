"""Summarise compare output. summary.py log [older log to compare with]"""
import re, statistics as st, sys


def read(p):
    cur, r, bad = None, {}, []
    for l in open(p, encoding='utf8'):
        if l.startswith('=='): cur = l.split()[1]
        m = re.match(r'COLOUR ingame_(\d+).png: median difference (\d+)/255, (\d+)% .*mean game (\d+) blender (\d+)', l)
        if m: r.setdefault(cur, {})[int(m[1])] = tuple(map(int, m.groups()[1:]))
        m = re.match(r'SHIFT ingame_(\d+).png: dx (-?\d+) dy (-?\d+)', l)
        if m and (m[2], m[3]) != ('0', '0'): bad.append((cur, l.strip()))
    return r, bad


new, bad = read(sys.argv[1]); old = read(sys.argv[2])[0] if len(sys.argv) > 2 else {}
print('frames', sum(map(len, new.values())), 'shifted', bad)
for n, f in new.items():
    med = [v[0] for v in f.values()]; o = old.get(n) or old.get(n.replace('full_', 'old_')) or {}
    print(n, len(f), 'frames, median difference', min(med), 'to', max(med), 'mean', round(st.mean(med), 1), '| pixels within 16:', round(st.mean(v[1] for v in f.values()), 1), '%',
          *(('| before: mean', round(st.mean(v[0] for v in o.values()), 1), round(st.mean(v[1] for v in o.values()), 1), '%') if o else ()))
    print('    worst', sorted(((s, v) for s, v in f.items()), key=lambda q: (-q[1][0], q[1][1]))[:4])
