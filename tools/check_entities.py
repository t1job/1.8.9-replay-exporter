"""Compare which entities an export shows, when, and where, with the spawn, move and destroy packets of the recording.

check_entities.py recording.mcpr export.replay start_ms      (the export must play the recording at normal speed)
Independent of ReplayMod and the exporter.
"""
import json, os, struct, sys
from bisect import bisect_right
from collections import Counter, defaultdict
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from anims import Replay
from recording import packets, varint

rec, path, start = sys.argv[1], sys.argv[2], int(sys.argv[3])
FOREVER = 1 << 30


def flags(d, i):
    """The status byte (index 0) in entity metadata, or None if this packet does not change it"""
    while i < len(d) and d[i] != 0x7F:
        kind, index = d[i] >> 5, d[i] & 31; i += 1
        if index == 0 and kind == 0:
            return d[i]
        if kind == 4:
            n, i = varint(d, i); i += n
        elif kind == 5:
            return None
        else:
            i += (1, 2, 4, 4, 0, 0, 12, 12)[kind]


names, alive, lives = {}, {}, []
import recording
players = defaultdict(list)
for p in recording.players(rec):
    players[p['id']].append((p['spawn'], p['name']))
for t, d in packets(rec):
    k = d[0]
    if k in (0x0C, 0x0E, 0x0F, 0x2C):
        e, i = varint(d, 1); f = 0
        if k == 0x0C:
            xyz = struct.unpack_from('>3i', d, i + 16); kind = 'player'; f = flags(d, i + 32)
            name = next(n for s, n in players[e] if s == t)
        else:
            kind = {0x0E: 'object', 0x0F: 'mob', 0x2C: 'lightning'}[k] + f' {d[i]}'; xyz = struct.unpack_from('>3i', d, i + 1); name = str(e)
            if k == 0x0F:
                f = flags(d, i + 1 + 12 + 3 + 6)
        p = {'id': e, 'name': name, 'kind': kind, 'spawn': t, 'gone': t + 1000 if k == 0x2C else FOREVER,
             'moves': [(t, *(c / 32 for c in xyz))], 'flags': [(t, f or 0)]}
        if e in alive and k != 0x2C:  # the same id again replaces the old one
            alive[e]['gone'] = t
        lives.append(p)
        if k != 0x2C:
            alive[e] = p
    elif k == 0x13:
        n, i = varint(d, 1)
        for _ in range(n):
            e, i = varint(d, i)
            if e in alive:
                alive.pop(e)['gone'] = t
    elif k == 0x0D:
        e, i = varint(d, 1)
        if e in alive:
            alive.pop(e)['gone'] = t
    elif k in (0x01, 0x07):
        for p in alive.values():
            p['gone'] = t
        alive.clear()
    elif k in (0x14, 0x15, 0x16, 0x17, 0x18, 0x1C):
        e, i = varint(d, 1)
        if e not in alive:
            continue
        p = alive[e]
        if k == 0x1C:
            f = flags(d, i)
            if f is not None:
                p['flags'].append((t, f))
        elif k == 0x18:
            p.setdefault('jumps', set()).add(len(p['moves']))
            p['moves'].append((t, *(c / 32 for c in struct.unpack_from('>3i', d, i))))
        elif k in (0x14, 0x16):  # turns the head or body, and starts the three ticks again
            p['moves'].append((t, *p['moves'][-1][1:]))
        else:
            last = p['moves'][-1]
            p['moves'].append((t, *(last[1 + a] + c / 32 for a, c in enumerate(struct.unpack_from('>3b', d, i)))))

r = Replay(path)
origin = np.array(json.loads(r.z.read('meta.json'))['origin'], float)
end = start + r.total * 50


def simulate(p, first, count):
    """Position of a living entity at each sample, as the game gets it from the packets: three ticks per move"""
    m, i = p['moves'], 1
    pos = goal = np.array(m[0][1:]); left = 0; res = {}
    t = p['spawn'] - (p['spawn'] - first) % 50 + 50 if (p['spawn'] - first) % 50 else p['spawn']
    while t < min(p['gone'], first + count * 50):
        while i < len(m) and m[i][0] <= t:
            new = np.array(m[i][1:])
            goal = pos if len(m[i]) == 4 and i in p.get('jumps', ()) and np.all(abs(new - pos) < (0.03125, 0.015625, 0.03125)) else new
            left = 3; i += 1
        res[t] = pos  # what is drawn at the very start of a tick is the position before it
        if left:
            pos = pos + (goal - pos) / left; left -= 1
        t += 50
    return res


def off(p, t, at):
    """Distance from the path of the packets of the last 200 ms (the game takes three ticks to move there)"""
    m = p['moves']; ts = p.setdefault('ts', [q[0] for q in m])
    hi = bisect_right(ts, t); lo = max(0, bisect_right(ts, t - 250) - 1)
    pts = np.array([q[1:] for q in m[lo:max(hi, lo + 1)]])
    if len(pts) == 1:
        return np.linalg.norm(at - pts[0])
    a, b = pts[:-1], pts[1:]; ab = b - a; n = (ab * ab).sum(1)
    f = np.clip(((at - a) * ab).sum(1) / np.where(n == 0, 1, n), 0, 1)
    return np.linalg.norm(at - (a + ab * f[:, None]), axis=1).min()


shown = {}
for e in r.parents:
    if e == 'Camera' or e.endswith('_shadow'):
        continue
    c = r.curves(e)
    body = c.get('body', None)
    there = np.any([~np.isnan(v[:, 0]) for k, v in c.items() if k not in ('transform', 'root')], axis=0)
    shown[e] = (c['transform'][:, :3] + origin, there, np.zeros(r.total, bool) if body is None else ~np.isnan(body[:, 0]))
print(path.replace('\\', '/').rsplit('/', 1)[-1], 'origin', origin.tolist(), '| in packets:', dict(Counter(p['kind'] for p in lives if p['spawn'] < end and p['gone'] > start)))

by = defaultdict(list)
for p in lives:
    by[p['name'].replace('.', '_') if p['kind'] == 'player' else p['name']].append(p)
missing, extra, far, hidden, seen, dist, late = Counter(), Counter(), Counter(), 0, 0, defaultdict(list), Counter()
matched = set()
exact_d, wrong = defaultdict(list), Counter()
examples = {}
for key, ps in by.items():
    exact = [e for e in shown if e == key or e.rsplit('_', 1)[-1] == key and ps[0]['kind'] != 'player']
    if not any(p['spawn'] < end and p['gone'] > start for p in ps):
        continue
    if not exact:
        w = [(max(p['spawn'], start), min(p['gone'], end)) for p in ps if p['spawn'] < end and p['gone'] > start]
        missing[ps[0]['kind'], key, 'never exported', str(w[:3])] += 1
        continue
    matched.update(exact)
    pos, there, body = shown[exact[0]]
    for s in range(r.total):
        t = start + 50 * s
        # a packet takes effect in the game tick after it, so the 100 ms around a change can be either way
        now = [p for p in ps if p['spawn'] <= t < p['gone']]
        sure = [p for p in now if p['spawn'] <= t - 100 and t + 100 < p['gone']]
        kind = ps[0]['kind']
        if not now and there[s] and not [p for p in ps if p['spawn'] <= t + 100 and t - 100 < p['gone']]:
            extra[kind, key] += 1; examples.setdefault(('extra', key), t)
        if sure:
            p = sure[-1]
            fl = [f for q, f in p['flags'] if q <= t]
            near = {f >> 5 & 1 for q, f in p['flags'] if t - 100 <= q <= t + 100} | {fl[-1] >> 5 & 1}
            if near == {1}:
                hidden += 1; late['invisible but body shown', key] += bool(body[s])
            elif near == {0}:
                if not there[s] and p['kind'] != 'lightning 1':  # bolts flicker, and end when they like
                    missing[kind, key] += 1; examples.setdefault(('missing', key), t)
        if now and there[s]:
            p = now[-1]
            if kind == 'player' or kind.startswith('mob'):
                if 'sim' not in p:
                    p['sim'] = simulate(p, start % 50, (end - start % 50) // 50 + 1)
                want = p['sim'].get(t)
                if want is not None:
                    exact_d[kind].append(np.linalg.norm(want - pos[s]))
                    if exact_d[kind][-1] > 0.05:
                        wrong[key] += 1; examples.setdefault(('wrong', key), (t, round(float(exact_d[kind][-1]), 2)))
            d = off(p, t, pos[s]); dist[kind].append(d); seen += 1
print('compared', seen, 'entity samples;', hidden, 'samples of invisible players;', len(matched), 'exported entities matched, not in packets:',
      sorted(set(shown) - matched))
for k, v in dist.items():
    v = np.array(v); print(f'  {k}: distance from the packets\' path median {np.median(v):.4f}, 99% {np.percentile(v, 99):.3f}, max {v.max():.3f} blocks ({len(v)})')
for k, v in exact_d.items():
    v = np.array(v); print(f'  {k}: distance from the game\'s movement worked out from the packets: median {np.median(v):.5f}, 99% {np.percentile(v, 99):.5f}, 99.9% {np.percentile(v, 99.9):.4f}, max {v.max():.3f} blocks, {np.mean(v > 0.05) * 100:.3f}% above 0.05')
late = {k: v for k, v in late.items() if v}
for n, c in (('missing', missing), ('shown without being there', extra), ('not where the packets put it', wrong), ('late', late)):
    print(f'  {n}: {sum(c.values())}', dict(sorted(c.items(), key=lambda q: -q[1])[:12]))
print('  first times', dict(list(examples.items())[:20]))
