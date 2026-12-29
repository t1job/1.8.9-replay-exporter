"""Write a test config whose camera circles one real player of a recording.

make_closeup.py recording.mcpr name start_ms seconds player [radius] ["sample sample ..."]
make_closeup.py recording.mcpr --list start_ms seconds          players present all the time, and when they wear TNT
"""
import json, math, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import recording

rec, name, start, seconds = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
lives, end = recording.players(rec), start + seconds * 1000
if name == '--list':
    for p in lives:
        if p['spawn'] <= start and p['gone'] > end:
            m = [r for r in p['moves'] if start <= r[0] <= end] or [recording.at(p['moves'], start)]
            way = sum(math.dist(a[1:], b[1:]) for a, b in zip(m, m[1:]))
            first = recording.at(p['items'], start, 4)
            print(p['name'], 'walks %.0f' % way, 'at', [round(c, 1) for c in m[0][1:]], 'head at start', first and first[2],
                  'changes', [(r[0] - start, r[2]) for r in p['items'] if r[1] == 4 and start < r[0] <= end])
    sys.exit()
target = sys.argv[5]; radius = float(sys.argv[6]) if len(sys.argv) > 6 else 3
p = next(p for p in lives if p['name'] == target and p['spawn'] <= start and p['gone'] > end)
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__))).replace('\\', '/')
path = []
for ms in range(0, seconds * 1000 + 1, 250):
    near = [recording.at(p['moves'], start + ms + k) or p['moves'][0] for k in range(-300, 301, 100)]
    x, y, z = (sum(r[i] for r in near) / len(near) for i in (1, 2, 3))
    a = math.radians(40 + 280 * ms / (seconds * 1000))
    dx, dy, dz = radius * math.cos(a), 1.2, radius * math.sin(a)
    path.append({'at': ms, 'replayTime': start + ms, 'x': x + dx, 'y': y + dy + 0.9 - 1.62, 'z': z + dz,
                 'yaw': math.degrees(math.atan2(dx, -dz)), 'pitch': math.degrees(math.atan2(dy, radius)), 'roll': 0})
for a, b in zip(path, path[1:]):         # no full turns between keyframes
    b['yaw'] += 360 * round((a['yaw'] - b['yaw']) / 360)
shots = [int(s) for s in sys.argv[7].split()] if len(sys.argv) > 7 else list(range(5, seconds * 20, seconds * 20 // 6))
json.dump({'replay': os.path.abspath(rec).replace('\\', '/'), 'out': f'{root}/test-data/exports/{name}/{name}.replay', 'radius': 4,
           'screenshots': shots, 'path': path}, open(f'{root}/test-data/auto/{name}.json', 'w'), indent=1)
os.makedirs(f'{root}/test-data/exports/{name}', exist_ok=True)
print(name, 'samples', *shots)
