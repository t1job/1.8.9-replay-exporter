"""Test exports for the first-person hand. For each stretch: hand_<name> looks from a free camera and adds the player's view
with arms and items; hand_<name>_ref is a path that spectates the same player, where the unchanged game draws the hand.
make_hand_tests.py name recording entity player-or-recorder from-ms to-ms radius [screenshot samples at 60 per second ...]"""
import json, math, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from recording import at, players

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__))).replace('\\', '/')
name, rec, who, pov, a, b, radius, *shots = sys.argv[1:]; who, a, b = int(who), int(a), int(b)
file = rec if '/' in rec else f'{root}/test-data/recordings/{rec}'
life = [p for p in players(file) if p['id'] == who and p['spawn'] <= a][-1]; p, q = at(life['moves'], a)[1:], at(life['moves'], b)[1:]


def key(t, ms, c, target):
    d = [target[0] - c[0], target[1] + 1 - c[1] - 1.6, target[2] - c[2]]
    return {'at': t, 'replayTime': ms, 'x': c[0], 'y': c[1], 'z': c[2], 'yaw': math.degrees(math.atan2(-d[0], d[2])), 'pitch': -math.degrees(math.atan2(d[1], math.hypot(d[0], d[2]))), 'roll': 0}


common = {'replay': file, 'radius': int(radius)}
ref = {**common, 'rate': 60, 'steps': 1, 'handReference': True, 'screenshots': [int(s) for s in shots],
       'path': [{'at': 0, 'replayTime': a, 'spectate': who}, {'at': b - a, 'replayTime': b, 'spectate': who}]}
free = {**common, 'steps': 3, 'pov': pov, 'arms': True, 'items': True, 'screenshots': [],
        'path': [key(0, a, (p[0] + 5, p[1] + 4, p[2] + 5), p), key(b - a, b, (q[0] - 4, q[1] + 5, q[2] + 5), q)]}
for n, c in ((f'hand_{name}', free), (f'hand_{name}_ref', ref)):
    c['out'] = f'{root}/test-data/exports/{n}/{n}.replay'
    json.dump(c, open(f'{root}/test-data/auto/{n}.json', 'w'), indent=1)
print('ok', p, q)
