"""Test configs for a complete recording: make_full.py Golden [entity id]

full_<name>: through the recording player's eyes. cine_<name>: a free camera around that player with fast flights,
quick turns, pauses and roll. Both run from the first to the last packet.
"""
import json, math, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import recording as rec

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__))).replace('\\', '/')
name, player = sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 429484
source = f'{ROOT}/test-data/recordings/{name}_tag_copy.mcpr'
end = max(t for t, _ in rec.packets(source)) // 50 * 50
moves = [m for l in rec.players(source) if l['id'] == player for m in l['moves']]
low = name.lower()


def save(kind, path, shots, radius=8):
    out = f'{ROOT}/test-data/exports/{kind}_{low}/{kind}_{low}.replay'
    json.dump({'replay': source, 'out': out, 'radius': radius, 'screenshots': shots, 'path': path},
              open(f'{ROOT}/test-data/auto/{kind}_{low}.json', 'w'))
    print(f'{kind}_{low}', end, 'ms; samples', *shots)


n = end // 50
shots = sorted({round(n * f) for f in (0.02, 0.15, 0.3, 0.45, 0.6, 0.75, 0.9)} | {n - 5})
save('full', [{'at': 0, 'replayTime': 0, 'spectate': player}, {'at': end, 'replayTime': end, 'spectate': player}], shots)

path, t, i = [], 0, 0
while True:
    # A cycle of: slow orbit, quick flight, pause, fast turn, roll
    x, y, z = rec.at(moves, t)[1:] if rec.at(moves, t) else moves[0][1:]
    a, r, h, roll = math.radians(i * 77), (6, 14, 14, 5)[i % 4], (3, 8, 8, 2)[i % 4], (0, 0, 0, 35, -20)[i % 5]
    if path and i % 4 == 2:  # pause: the same pose again
        k = dict(path[-1], at=t)
        k.pop('replayTime', None)
        path[-1]['linear'] = True  # ReplayMod's splines swing between two equal poses
    else:
        cx, cy, cz = x + r * math.sin(a), y + 1.6 + h, z - r * math.cos(a)
        yaw = math.degrees(math.atan2(-(x - cx), z - cz)) + (150 if i % 4 == 3 else 0)
        if path:  # the nearest equal angle, as ReplayMod's own editor stores it
            yaw += 360 * round((path[-1]['yaw'] - yaw) / 360)
        k = {'at': t, 'x': cx, 'y': cy, 'z': cz, 'yaw': yaw, 'pitch': math.degrees(math.atan2(h, r)), 'roll': roll}
    if t in (0, end):
        k['replayTime'] = t
    path.append(k)
    if t == end:
        break
    t = min(end, t + (7000, 900, 2500, 600)[i % 4]); i += 1
    if end - t < 600:
        t = end
save('cine', path, shots)
