"""Synthetic recording with every particle type of Minecraft 1.8.9. FOR TESTING ONLY, not real gameplay.
make_particles.py template.mcpr out.mcpr     also writes the test setups test-data/auto/dust*.json

Four stages along z, 8 s each: all 42 types sent by the server; blocks and world effects that make particles by themselves,
with rain; what entities do; many particles at once.
"""
import math, os, random, sys
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__))).replace('\\', '/')
sys.argv = [sys.argv[0], sys.argv[1], sys.argv[2], os.devnull, '']
text = open(os.path.join(root, 'tools/make_moving.py'), encoding='utf8').read()
exec(text.split('fill(-6, 40', 1)[0])
STAGE, END = 8000, 32000
fill(-6, 40, 64, 79, -70, 22, 0)
ARGS = {36: (276,), 37: (1 | 0 << 12,), 38: (35 | 14 << 12,)}
SECOND = {36: 0}


def dust(t, kind, x, y, z, spread=(0, 0, 0), speed=0.0, count=0, far=False, args=None):
    args = ARGS.get(kind, ()) if args is None else args
    if kind == 36 and len(args) == 1:
        args = (args[0], 0)
    send(t, b'\x2a' + struct.pack('>i?7fi', kind, far, x, y, z, *spread, speed, count) + b''.join(map(varint, args)))


def effect(t, kind, x, y, z, data=0):
    send(t, b'\x28' + struct.pack('>i', kind) + position(x, y, z) + struct.pack('>i?', data, False))


def explosion(t, x, y, z, size=4.0, cells=()):
    send(t, b'\x27' + struct.pack('>4fi', x, y, z, size, len(cells)) + b''.join(struct.pack('>3b', *c) for c in cells) + struct.pack('>3f', 0, 0, 0))


status = lambda t, e, s: send(t, b'\x1a' + struct.pack('>ib', e, s))
animate = lambda t, e, s: send(t, b'\x0b' + varint(e) + bytes([s]))
gone = lambda t, *e: send(t, b'\x13' + varint(len(e)) + b''.join(map(varint, e)))

# 1: every type in its own place, alone with a direction, and as a small cloud
for kind in range(42):
    x, y = 1 + 1.7 * (kind % 11), 65 + 1.7 * (kind // 11)
    if kind == 41:
        dust(4000, kind, x, y, 0, count=1); continue          # the elder guardian
    for n in range(7):
        t = 500 + 1000 * n + 37 * (kind % 5)
        if kind == 2 and n % 3:
            continue
        if n % 2:
            dust(t, kind, x, y, 0, (0.3, 0.5, 0.2), 0.3, 0)
        else:
            dust(t, kind, x, y, 0, (0.15, 0.15, 0.15), 0.05, 1 if kind in (1, 2) else 4)

# 2: blocks
Z = -20
put = lambda x, y, z, i, m=0: W.__setitem__((x, y, z), i << 4 | m)
fill(-2, 24, 64, 69, Z - 4, Z - 4, 98)
for i, (b, m) in enumerate(((50, 5), (51, 0), (76, 5), (55, 15), (130, 2), (62, 3), (117, 0), (74, 0), (110, 0), (75, 5))):
    put(2 * i, 64, Z, b, m)
fill(0, 2, 63, 63, Z + 3, Z + 5, 11); fill(5, 7, 63, 63, Z + 3, Z + 5, 9)
fill(10, 13, 64, 67, Z + 3, Z + 3, 49); fill(11, 12, 65, 66, Z + 3, Z + 3, 90, 1)
put(16, 64, Z + 3, 116); [put(16 + a, 64, Z + 3 + b, 47) for a in (-2, 2) for b in (-1, 0, 1)]
put(20, 64, Z + 3, 119)
fill(0, 4, 68, 68, Z - 2, Z - 2, 1); fill(0, 4, 69, 69, Z - 2, Z - 2, 9); fill(8, 12, 68, 68, Z - 2, Z - 2, 1); fill(8, 12, 69, 69, Z - 2, Z - 2, 11)
fill(16, 20, 68, 69, Z - 2, Z, 18, 4)
for n in range(8):
    t = STAGE + 400 + 950 * n
    effect(t, 2000, 4, 66, Z + 1, n % 9); effect(t + 100, 2001, 22, 65, Z, (2, 1, 35 | 14 << 12, 20, 5 | 2 << 12, 31 | 1 << 12, 18, 12)[n])
    effect(t + 200, 2002, 9, 66, Z + 1, (8193, 16385, 16396, 16428, 8196, 16388, 8195, 16393)[n]); effect(t + 300, 2005, 19, 64, Z + 4, 15)
    if n % 3 == 0: effect(t + 400, 2003, 14, 66, Z + 1)
    if n % 3 == 1: effect(t + 400, 2004, 14, 65, Z + 1)
send(STAGE + 4000, b'\x2b' + struct.pack('>Bf', 7, 1.0)); send(2 * STAGE + 2000, b'\x2b' + struct.pack('>Bf', 7, 0.0))

# 3: entities
Z = -40; S0 = 2 * STAGE
fill(16, 22, 60, 63, Z + 2, Z + 6, 9)
[put(2 * i, 64, Z - 3, 50, 5) for i in range(10)]   # torches near the players, away from the camera
skins = [p for p in profiles().values() if not p[2]]
a = player(3, Z, 'Crit', skins[0]); b = player(6, Z, 'Swirl', skins[1]); c = player(9, Z, 'Ambient', skins[2])
send(S0 + 100, b'\x1c' + varint(b) + meta(i7=0x7FB8A4, b8=0)); send(S0 + 6000, b'\x1c' + varint(b) + meta(i7=0, b8=0)); send(S0 + 100, b'\x1c' + varint(c) + meta(i7=0xCD5CAB, b8=1))
v = mob(120, 12, Z, i16=1); w = mob(95, 15, Z, b16=4, b20=1); blaze = mob(61, 0, Z - 2); ender = mob(58, 18, Z - 2); witch = mob(66, 20, Z - 2); cow = mob(92, 5, Z + 4); slime = mob(55, 9, Z + 5, b16=2)
for n in range(6):
    t = S0 + 500 + 1200 * n
    animate(t, a, 4 + n % 2); status(t + 100, v, (12, 13, 14)[n % 3]); status(t + 200, w, 6 + n % 2); status(t + 300, cow, 18); status(t + 300, witch, 15)
status(S0 + 3000, cow, 3); send(S0 + 3000, b'\x1c' + varint(cow) + meta(f6=0.0))
r = player(0, Z + 7, 'Runner', skins[3 % len(skins)]); m = Mover(r, 0, 64, Z + 7); send(S0 + 100, b'\x1c' + varint(r) + meta(b0=8))
for t in range(S0 + 100, S0 + 7500, 50):
    k = (t - S0) / 1000; m.go(t, 7 + 7 * math.sin(k * .8), 64, Z + 7, yaw=-90 if math.cos(k * .8) > 0 else 90)
d = player(19, Z + 4, 'Diver', skins[4 % len(skins)], y=66); m = Mover(d, 19, 66, Z + 4)
for t in range(S0 + 100, S0 + 7500, 50):
    m.go(t, 19, 63.6 + 2.2 * math.sin((t - S0) / 500), Z + 4, yaw=0)
FIREWORK = b'\x0a\0\0' + named(10, 'Fireworks') + named(1, 'Flight') + b'\1' + named(9, 'Explosions') + b'\x0a' + struct.pack('>i', 1) + named(1, 'Type') + b'%c' \
    + named(1, 'Trail') + b'\1' + named(1, 'Flicker') + b'\1' + named(11, 'Colors') + struct.pack('>3i', 2, 0xFF3030, 0x30A0FF) + named(11, 'FadeColors') + struct.pack('>2i', 1, 0xFFFF80) + b'\0\0\0'
for n in range(5):
    t = S0 + 600 + 1300 * n
    e = thing(76, 4 + 3 * n, 66, Z + 1, data=1, v=(0, 0.3, 0), t=t, o8=item(401, nbt=FIREWORK.replace(b'%c', bytes([n])))); status(t + 600, e, 17); gone(t + 600, e)
    e = thing((61, 62)[n % 2], 11, 66, Z + 4, data=1, v=(0.1, 0, 0), t=t); status(t + 400, e, 3); gone(t + 450, e)
    e = thing(2, 1.5, 64, Z + 6, data=1, v=(0, 0.1, 0), t=t, o10=item((46, 276, 264, 3, 1)[n])); send(t + 900, b'\x0d' + varint(e) + varint(r)); gone(t + 900, e)
    e = thing(60, -4, 67, Z + 3, data=1, yaw=90, v=(1.5, 0.3, 0), t=t, b16=1); gone(t + 1000, e)
    explosion(t + 700, 13, 66, Z - 6, 4.0 if n % 2 else 1.0, [(x, 0, z) for x in range(-2, 3) for z in range(-1, 2)])
tnt = thing(50, 7, 64, Z - 5, data=1, t=S0 + 500); gone(S0 + 4400, tnt)
for n, kind in enumerate((63, 64, 66, 65, 75)):
    e = thing(kind, -3, 68 + n * .5, Z + 1 + n, data=1, v=(.4, .05, 0), t=S0 + 700 + 600 * n); gone(S0 + 2500 + 600 * n, e)

# 4: a crowd
Z = -60; S0 = 3 * STAGE; rng = random.Random(4)
for n in range(150):
    kind = rng.choice((0, 9, 10, 11, 13, 15, 21, 24, 25, 26, 29, 30, 34, 37, 38))
    dust(S0 + 50 * n, kind, rng.uniform(4, 16), rng.uniform(65, 69), Z + rng.uniform(-3, 3), (1, 1, 1), 0.1, 100)

z = -20
exec('torch = (18' + rest.split('\ntorch = (18', 1)[1].split('\npath = []', 1)[0].replace("end = 2000 * ROWS + 1000", "end = END + 2000").replace('SYNTHETIC CHARACTER TEST', 'SYNTHETIC PARTICLE TEST'))
stop = [dict(replayTime=k * STAGE + o, at=k * STAGE + o - 100, x=x, y=68, z=-20 * k + 11, yaw=yaw, pitch=8, roll=roll) for k in range(4) for o, x, yaw, roll in ((100, 8, 180, 0), (STAGE - 500, 11, 184, 6))]
common = dict(replay=os.path.abspath(target).replace('\\', '/'), radius=2, particles=16, path=stop)
def setup(name, **more):
    json.dump({**common, 'out': f'{root}/test-data/exports/{name}/{name}.replay', **more}, open(f'{root}/test-data/auto/{name}.json', 'w'), indent=1)
setup('dust_ref', steps=3, particleReference=4, screenshots=[25, 60, 110, 200, 250, 300, 360, 400, 440, 500, 560, 620])
setup('dust', steps=3); setup('dust_b', steps=3); setup('dust_20', steps=1); setup('dust_wide', steps=3, particles=64); setup('dust_off', steps=3, particles=0)
setup('dust_pov', steps=3, pov='Swirl', arms=True, items=True)
print('packets', len(out))
setup('dust_ref60', steps=1, rate=60, particleReference=13)            # between two game ticks
setup('dust_rain', steps=3, particleReference=4, path=[dict(stop[2], at=0, replayTime=13000), dict(stop[3], at=4500, replayTime=17500)])
setup('dust_slow', steps=3, particleReference=4, path=[dict(stop[4], at=0, replayTime=17000), dict(stop[5], at=20000, replayTime=22000)])
setup('dust_fast', steps=3, particleReference=2, path=[dict(stop[0], at=0, replayTime=313), dict(stop[7], at=6000, replayTime=31000)])
setup('dust_pickup', steps=1, rate=60, particleReference=1, path=[dict(stop[4], at=0, replayTime=17350), dict(stop[5], at=1500, replayTime=18850)])
setup('dust_back', steps=3, particleReference=2, path=[dict(stop[4], at=0, replayTime=20000), dict(stop[5], at=4000, replayTime=17000)])
# The same torches as the game's own rounds find them (camera inside the player) and as the second camera's round does
here = dict(x=3, y=65.62, z=-40, yaw=180, pitch=0, roll=0); away = dict(here, x=3, y=65.62, z=30)
for name, spot, more in (('dust_own', here, {}), ('dust_second', away, dict(pov='Crit')), ('dust_far', dict(here, z=0), dict(particles=64))):
    setup(name, steps=1, path=[dict(spot, at=0, replayTime=100), dict(spot, at=END - 1000, replayTime=END - 900)], **more)
