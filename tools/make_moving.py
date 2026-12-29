"""Synthetic recording with mobs and vehicles that walk, turn, jump, get hurt, die, teleport, spawn and despawn.
FOR TESTING ONLY, not real gameplay. make_moving.py template.mcpr out.mcpr config.json export.replay

Uses the packet writers and the world of make_characters.py. Mobs are sent like a real server does: a relative move
every three ticks, absolute positions now and then.
"""
import math, os, random
text = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'make_characters.py'), encoding='utf8').read()
head, rest = text.split('# scene 0: poses', 1)
exec(head)
END = 12000
rng = random.Random(3)


class Mover:
    """Keeps the server's 1/32 block position like a real server"""

    def __init__(self, e, x, y, z):
        self.e, self.at = e, [round(c * 32) for c in (x, y, z)]

    def go(self, t, x, y, z, yaw, pitch=0, head=True):
        new = [round(c * 32) for c in (x, y, z)]; d = [a - b for a, b in zip(new, self.at)]
        if max(map(abs, d)) > 127:
            send(t, b'\x18' + varint(self.e) + struct.pack('>3i', *new) + angle(yaw) + angle(pitch) + b'\1')
        else:
            send(t, b'\x17' + varint(self.e) + struct.pack('>bbb', *d) + angle(yaw) + angle(pitch) + b'\1')
        if head:
            send(t, b'\x19' + varint(self.e) + angle(yaw))
        self.at = new


fill(-6, 40, 64, 79, -4, 22, 0)
KINDS = (54, 90, 92, 95, 93, 52, 58, 100, 120, 99, 50, 91, 57, 98)
for i, kind in enumerate(KINDS):
    cx, cz, r, w = 1 + 3.2 * (i % 7), 2.5 + 6 * (i // 7), 1.4, (1.1 + 0.13 * i) * (-1) ** i
    pos = lambda t: (cx + r * math.cos(w * t / 1000), 64, cz + r * math.sin(w * t / 1000))
    yaw = lambda t: math.degrees(w * t / 1000) + (0 if w > 0 else 180)
    extra = {'i20': 0, 'i22': 0} if kind == 100 else {}
    if kind == 50:   # despawns and comes back with the same id
        spans = ((50, 4000), (7000, END + 5000))
    elif kind == 54:
        spans = ((50, 9000),)
    elif kind == 98:
        spans = ((3010, END + 5000),)
    else:
        spans = ((50, END + 5000),)
    for a, b in spans:
        keep = next_id[0]
        if a == 7000:
            next_id[0] = creeper - 1
        e = mob(kind, pos(a)[0], pos(a)[2], yaw=yaw(a), t=a, **extra); m = Mover(e, *pos(a))
        if kind == 50:
            creeper = e; next_id[0] = max(keep, e)
        if kind == 54: zombie = e
        if kind == 91: sheep = e
        if kind == 92: cow = e
        for t in range(a - a % 50 + 150, min(b, END + 1000), 150):
            if 5000 <= t < 6500 and i % 3 == 0:
                continue                      # stands still for a while
            if kind == 92 and t > 8500:
                cx += 0                       # the cow teleports once: see below
            x, y, z = pos(t)
            if kind == 92 and t >= 8500:
                z += 9
            if kind == 93:
                y += abs(math.sin(t / 250)) * 0.8     # a hopping chicken
            m.go(t, x, y, z, yaw(t))
        if b < END:
            send(b, b'\x13' + varint(1) + varint(e))
send(3000, b'\x1c' + varint(zombie) + meta(b0=32)); send(4200, b'\x1c' + varint(zombie) + meta(b0=0))   # invisible for a while
for t in (2500, 2900, 9400):
    send(t, b'\x1a' + struct.pack('>ib', sheep, 2))
send(10000, b'\x1c' + varint(sheep) + meta(f6=0.0)); send(10000, b'\x1a' + struct.pack('>ib', sheep, 3))
send(11300, b'\x13' + varint(1) + varint(sheep))
# vehicles
classic = [p for p in profiles().values() if not p[2] and not p[3]]
for i, (kind, name) in enumerate(((1, 'Boater'), (10, 'Driver'))):
    pos = lambda t: (2 + 18 * abs((t / 6000 + i / 2) % 2 - 1), 64.0, 15.0 + 3 * i)
    e = thing(kind, *pos(50), yaw=0); m = Mover(e, *pos(50)); p = player(*pos(50)[::2], name, classic[i], y=64)
    send(70, b'\x1b' + struct.pack('>iib', p, e, 0))
    for t in range(150, END + 1000, 150):
        m.go(t, *pos(t), yaw=0 if kind == 1 else 90, head=False)
# projectiles: thrown again and again, gone after a while; a real server also sends their velocity
for k in range(10):
    t = 500 + 1100 * k
    e = thing((60, 61, 62, 65, 75)[k % 5], -2, 66, 20, data=1, yaw=90, v=(0.8, 0.25, 0), t=t); send(t + 1000, b'\x13' + varint(1) + varint(e))
for k in range(4):   # dropped items that fall, lie and are picked up
    t = 1000 + 2500 * k
    e = thing(2, 24, 67, 3 + k, data=1, v=(-0.1, 0.1, 0), t=t, o10=item((46, 276, 264, 3)[k])); send(t + 2200, b'\x13' + varint(1) + varint(e))

z = -20
exec('torch = (18' + rest.split('\ntorch = (18', 1)[1].split('\npath = []', 1)[0].replace("end = 2000 * ROWS + 1000", "end = END + 2000").replace('SYNTHETIC CHARACTER TEST', 'SYNTHETIC MOVEMENT TEST'))
path = [{'at': 0, 'replayTime': 100, 'x': 10, 'y': 73, 'z': 30, 'yaw': 180, 'pitch': 28, 'roll': 0},
        {'at': 6000, 'replayTime': 6100, 'x': 16, 'y': 71, 'z': 29, 'yaw': 190, 'pitch': 24, 'roll': 12},
        {'at': END, 'replayTime': END + 100, 'x': 4, 'y': 70, 'z': 27, 'yaw': 165, 'pitch': 22, 'roll': 0}]
shots = [7, 48, 57, 90, 128, 171, 190, 206, 236]
json.dump({'replay': target, 'out': export, 'radius': 11, 'screenshots': shots, 'path': path}, open(config, 'w'), indent=1)
print('packets', len(out), 'entities', next_id[0] - 1000, 'samples', *shots)
