"""Write a synthetic 1.8.9 recording with entities the real recordings lack. FOR TESTING ONLY, not real gameplay.

make_characters.py template.mcpr out.mcpr config.json export.replay
Player profiles (skins, slim arms, capes) come from the template recording; everything else is generated. The game plays
it like any recording, so its own screenshots are the reference. Also writes a config with one camera stop per scene.
"""
import base64, json, struct, sys, zipfile, zlib

template, target, config, export = sys.argv[1:5]


def varint(v):
    v &= 0xFFFFFFFF
    b = bytearray()
    while True:
        b.append(v & 127 | (128 if v > 127 else 0)); v >>= 7
        if not v:
            return bytes(b)


def read_varint(b, i):
    r = s = 0
    while True:
        c = b[i]; i += 1; r |= (c & 127) << s; s += 7
        if c < 128:
            return r, i


string = lambda s: varint(len(s.encode())) + s.encode()
position = lambda x, y, z: struct.pack('>Q', (x & 0x3FFFFFF) << 38 | (y & 0xFFF) << 26 | z & 0x3FFFFFF)
fixed = lambda *v: struct.pack('>3i', *(int(round(c * 32)) for c in v))
angle = lambda a: struct.pack('>b', (int(a * 256 / 360) + 128) % 256 - 128)
src = zipfile.ZipFile(template)
raw = src.read('recording.tmcpr')


def packets():
    i = 0
    while i < len(raw):
        t, l = struct.unpack_from('>ii', raw, i); i += 8
        yield raw[i:i + l]; i += l


def profiles():
    """name -> (texture property value, signature, slim, cape) from the tab list packets."""
    res = {}
    for d in packets():
        if not d or d[0] != 0x38:
            continue
        action, i = read_varint(d, 1); n, i = read_varint(d, i)
        if action:
            continue
        for _ in range(n):
            i += 16
            l, i = read_varint(d, i); name = d[i:i + l].decode(); i += l
            count, i = read_varint(d, i)
            for _ in range(count):
                l, i = read_varint(d, i); key = d[i:i + l]; i += l
                l, i = read_varint(d, i); value = d[i:i + l].decode(); i += l
                sig = None
                if d[i]:
                    l, i = read_varint(d, i + 1); sig = d[i:i + l].decode(); i += l
                else:
                    i += 1
                if key == b'textures':
                    t = json.loads(base64.b64decode(value + '=='))['textures']
                    if 'SKIN' in t:
                        res[name] = (value, sig, t['SKIN'].get('metadata', {}).get('model') == 'slim', 'CAPE' in t)
            _, i = read_varint(d, i); _, i = read_varint(d, i)
            i += 1
            if d[i - 1]:
                l, i = read_varint(d, i); i += l
    return res


out, next_id = [], [1000]
send = lambda t, d: out.append((t, d))


def item(i, damage=0, count=1, nbt=b'\0'):
    return struct.pack('>hbh', i, count, damage) + nbt


tag_end = b'\0'
named = lambda kind, name: bytes([kind]) + struct.pack('>H', len(name)) + name.encode()
ENCHANT = b'\x0a\0\0' + named(9, 'ench') + b'\x0a' + struct.pack('>i', 1) + named(2, 'id') + struct.pack('>h', 0) + named(2, 'lvl') + struct.pack('>h', 1) + tag_end + tag_end
dye = lambda c: b'\x0a\0\0' + named(10, 'display') + named(3, 'color') + struct.pack('>i', c) + tag_end + tag_end


def meta(**v):
    """b0=byte s1=short i2=int f3=float o5=item r7=rotation; key is type letter + index."""
    kinds = {'b': (0, '>b'), 's': (1, '>h'), 'i': (2, '>i'), 'f': (3, '>f')}
    d = b''
    for k, x in v.items():
        n = int(k[1:])
        if k[0] == 'o':
            d += bytes([5 << 5 | n]) + x
        elif k[0] == 'r':
            d += bytes([7 << 5 | n]) + struct.pack('>3f', *x)
        else:
            t, f = kinds[k[0]]; d += bytes([t << 5 | n]) + struct.pack(f, x)
    return d + b'\x7f'


def eid():
    next_id[0] += 1
    return next_id[0]


def equip(e, t=60, **slots):
    for name, it in slots.items():
        send(t, b'\x04' + varint(e) + struct.pack('>h', ('hand', 'feet', 'legs', 'chest', 'head').index(name)) + it)


def player(x, z, name, profile=None, yaw=0, pitch=0, head=None, flags=0, y=64, t=50, held=0):
    e = eid(); uuid = struct.pack('>QQ', 0x1111111111114111, 0x8000000000000000 + e)
    props = varint(0)
    if profile:
        value, sig = profile[:2]
        props = varint(1) + string('textures') + string(value) + (b'\1' + string(sig) if sig else b'\0')
    send(t, b'\x38' + varint(0) + varint(1) + uuid + string(name) + props + varint(0) + varint(0) + b'\0')
    send(t, b'\x0c' + varint(e) + uuid + fixed(x, y, z) + angle(yaw) + angle(pitch) + struct.pack('>h', held)
         + meta(b0=flags, b10=127, f6=20.0))
    send(t, b'\x19' + varint(e) + angle(yaw if head is None else head))
    return e


def mob(kind, x, z, y=64, yaw=0, t=50, **m):
    e = eid()
    send(t, b'\x0f' + varint(e) + bytes([kind]) + fixed(x, y, z) + angle(yaw) + angle(0) + angle(yaw) + struct.pack('>3h', 0, 0, 0) + meta(b0=0, **m)[0:])
    return e


def thing(kind, x, y, z, data=0, yaw=0, pitch=0, v=(0, 0, 0), t=50, **m):
    e = eid()
    d = b'\x0e' + varint(e) + bytes([kind]) + fixed(x, y, z) + angle(pitch) + angle(yaw) + struct.pack('>i', data)
    send(t, d + (struct.pack('>3h', *(int(c * 8000) for c in v)) if data else b''))
    if m:
        send(t, b'\x1c' + varint(e) + meta(**m))
    return e


W = {}


def fill(x0, x1, y0, y1, z0, z1, i, m=0):
    for x in range(x0, x1 + 1):
        for y in range(y0, y1 + 1):
            for z in range(z0, z1 + 1):
                W[x, y, z] = i << 4 | m


ROWS = 8
fill(-16, 47, 62, 62, -16 * 10, 31, 3); fill(-16, 47, 63, 63, -16 * 10, 31, 2)
for r in range(ROWS):
    fill(-4, 26, 64, 68, -20 * r - 4, -20 * r - 4, 98)          # stone brick backdrop per scene
people = profiles()
slim = [p for n, p in people.items() if p[2]]; caped = [p for n, p in people.items() if p[3]]
classic = [p for n, p in people.items() if not p[2] and not p[3]]
print('profiles', len(people), 'slim', len(slim), 'capes', len(caped))
stop = lambda k: 2000 * k            # the camera is at scene k from stop(k) to stop(k)+1500

# scene 0: poses. x = 0, 2.2, 4.4 ...
s = 0; z = 0; at = lambda i: 0.5 + 2.2 * i
player(at(0), z, 'SlimSkin', slim[0], yaw=0, head=35)
player(at(1), z, 'SlimBack', slim[-1], yaw=150)
player(at(2), z, 'CapeBack', caped[0], yaw=200)
player(at(3), z, 'Sneaker', classic[0], yaw=20, flags=2, pitch=20)
swing = player(at(4), z, 'Swinger', classic[1], yaw=-20); equip(swing, hand=item(276))
hurt = player(at(5), z, 'Hurt', classic[2]); equip(hurt, head=item(46), hand=item(46), chest=item(307))
dead = player(at(6), z, 'Dying', slim[0], yaw=0)
bow = player(at(7), z, 'Archer', classic[3], yaw=-30, held=261); equip(bow, hand=item(261))
block = player(at(8), z, 'Blocker', classic[4], yaw=20, held=267); equip(block, hand=item(267))
walker = player(1, z + 2.5, 'Walker', classic[5 % len(classic)], yaw=-90)
fire = player(at(9), z, 'Burning', None, flags=1)
for t in range(100, 1600, 300):
    send(stop(s) + t, b'\x0b' + varint(swing) + b'\0')
for t in (300, 900):
    send(stop(s) + t, b'\x1a' + struct.pack('>ib', hurt, 2))
send(stop(s) + 500, b'\x1c' + varint(dead) + meta(f6=0.0)); send(stop(s) + 500, b'\x1a' + struct.pack('>ib', dead, 3))
send(stop(s) + 200, b'\x1c' + varint(bow) + meta(b0=16)); send(stop(s) + 200, b'\x1c' + varint(block) + meta(b0=16))
x = 1.0; y = 64.0; vy = 0
for k in range(34):                  # walk, sprint, then a jump
    t = 50 * k + 100; dx = 7 if k < 14 else 9
    if k == 14:
        send(t, b'\x1c' + varint(walker) + meta(b0=8))
    dy = 0
    if 20 <= k < 32:
        dy = int(round(32 * (0.42 - 0.08 * (k - 20)))) if k < 31 else 0
        y += dy / 32
        if y < 64:
            dy -= int(round((y - 64) * 32)); y = 64
    send(t, b'\x17' + varint(walker) + struct.pack('>bbb', dx, dy, 0) + angle(-90) + angle(0) + bytes([y <= 64]))

# scene 1: head blocks and other worn things
z = -20
for i, it in enumerate([item(46), item(86), item(20), item(5, 2), item(397, 0), item(397, 1), item(397, 2), item(397, 4), item(95, 3), item(276)]):
    p = player(at(i), z, f'Head{i}', classic[i % len(classic)] if i % 2 else slim[i % len(slim)], yaw=15 * (i % 5 - 2), pitch=5 * (i % 4))
    equip(p, head=it, hand=[item(46), item(1), item(280), item(50), item(264), item(346), item(368), item(95, 14), item(106), item(260)][i])

# scene 2: armour
z = -40
for i, first in enumerate((298, 302, 306, 310, 314)):
    p = player(at(i), z, f'Armour{i}', classic[i % len(classic)], yaw=(-25, 25)[i % 2], flags=2 if i == 3 else 0)
    nbt = [dye(0x3366CC), dye(0xCC3333), dye(0x33CC33), dye(0xFFFF55)] if first == 298 else [b'\0'] * 4
    equip(p, head=item(first, nbt=nbt[0]), chest=item(first + 1, nbt=nbt[1]), legs=item(first + 2, nbt=nbt[2]), feet=item(first + 3, nbt=nbt[3]),
          hand=item((268, 272, 267, 276, 283)[i]))
p = player(at(5), z, 'Enchanted', classic[1]); equip(p, head=item(310, nbt=ENCHANT), chest=item(311, nbt=ENCHANT), legs=item(312, nbt=ENCHANT), feet=item(313, nbt=ENCHANT), hand=item(276, nbt=ENCHANT))
p = player(at(6), z, 'PlainLeather', slim[0]); equip(p, head=item(298), chest=item(299), legs=item(300), feet=item(301), hand=item(258))
a = thing(78, at(7), 64, z, b10=4); equip(a, hand=item(276), head=item(306), chest=item(307))
a = thing(78, at(8), 64, z, yaw=30, b10=4 | 8, r11=(20., 30., 0.), r13=(-90., 0., -30.), r14=(-60., 20., 40.), r15=(30., 0., -10.), r16=(-20., 0., 10.)); equip(a, hand=item(46), head=item(46))
a = thing(78, at(9), 64, z, b10=1); equip(a, head=item(397, 1), chest=item(311), legs=item(312), feet=item(313))
a = thing(78, at(9) + 1.4, 64, z, b0=32, b10=4); equip(a, head=item(86), hand=item(267))

# scenes 3 to 5: mobs
z = -60
zombie = mob(54, at(0), z); equip(zombie, head=item(302), chest=item(303), hand=item(272))
mob(54, at(0.8), z, b12=1); skel = mob(51, at(1.6), z, yaw=20); equip(skel, hand=item(261))
wither = mob(51, at(2.5), z, b13=1); equip(wither, hand=item(272))
creeper = mob(50, at(3.4), z); mob(50, at(4.2), z, b17=1); mob(52, at(5.4), z, yaw=30); mob(59, at(6.4), z)
mob(58, at(7.2), z, s16=2); pig = mob(57, at(8), z); equip(pig, hand=item(283)); mob(61, at(8.8), z); mob(66, at(9.6), z)
send(stop(3) + 200, b'\x1c' + varint(creeper) + meta(b16=1))
z = -80
mob(90, at(0), z, yaw=40, b16=1); mob(91, at(0.9), z, yaw=40, b16=14); mob(91, at(1.8), z, yaw=-40, b16=16 | 5); mob(92, at(2.7), z, yaw=40); mob(93, at(3.5), z, yaw=40)
mob(94, at(4.2), z); mob(95, at(4.9), z, yaw=40, b16=4, b20=11); mob(95, at(5.7), z, yaw=40, b16=2); mob(96, at(6.5), z, yaw=40); snow = mob(97, at(7.3), z)
mob(98, at(7.9), z, yaw=40, b18=1); mob(100, at(8.9), z, yaw=40, i20=1 | 2 << 8, i22=1); mob(120, at(9.9), z, i16=2); mob(101, at(10.5), z, yaw=40)
z = -100
mob(99, at(0), z); mob(55, at(1.3), z, b16=2); mob(62, at(2.4), z, b16=3); mob(68, at(3.6), z, y=64.5, yaw=30); mob(65, at(4.6), z, y=65.5, b16=0); mob(65, at(5.2), z, y=66, b16=1)
mob(60, at(5.8), z); mob(67, at(6.3), z); boss = mob(64, at(7.6), z, y=64, t=stop(5) + 200, f6=300.0); send(stop(5) + 800, b'\x13' + varint(1) + varint(boss))   # it darkens the whole world
mob(56, at(10), z - 1, y=66)

# scene 6: things
z = -120
ride = thing(1, at(0), 64.2, z, yaw=20); rider = player(at(0), z, 'Boater', slim[0], y=64.2); send(70, b'\x1b' + struct.pack('>iib', rider, ride, 0))
cart = thing(10, at(1.2), 64, z, yaw=30); driver = player(at(1.2), z, 'Driver', classic[0]); send(70, b'\x1b' + struct.pack('>iib', driver, cart, 0))
for i, kind in enumerate((1, 2, 3, 5)):
    thing(10, at(2 + i * 0.75), 64, z, data=kind, yaw=60)
thing(60, at(5), 65, z, data=1, yaw=60, pitch=10, t=stop(6) - 100)
for i, (kind, data, m) in enumerate(((61, 0, {}), (62, 0, {}), (65, 0, {}), (72, 0, {}), (73, 8193, {}), (75, 0, {}), (76, 0, {'o8': item(401)}), (63, 1, {}), (64, 0, {}), (66, 0, {}))):
    thing(kind, at(5.4 + i * 0.45), 66 + i % 2 * 0.6, z, data=data or 1, v=(0, 0.002, 0), t=stop(6) - 100, **m)
for i, it in enumerate((item(46), item(276), item(46, count=20), item(264), item(397, 3), item(276, nbt=ENCHANT))):
    thing(2, at(5.4 + i * 0.6), 64.3, z + 1.5, data=1, o10=it)
thing(50, at(9.3), 64, z, data=1, t=stop(6) - 500); thing(70, at(10), 66.5, z, data=12, t=stop(6) + 300); thing(70, at(10.5), 68, z + 1, data=145, t=stop(6) + 200)
thing(51, at(3.6), 64, z + 2.5)
fisher = player(at(1), z + 3, 'Fisher', classic[2], yaw=-60); equip(fisher, hand=item(346)); thing(90, at(2.6), 64.5, z + 3.5, data=fisher)
cow = mob(92, at(4.6), z + 3, yaw=60); holder = player(at(6), z + 3.5, 'Holder', None, yaw=60); send(80, b'\x1b' + struct.pack('>iib', cow, holder, 1))
for i, it in enumerate((item(46), item(276), item(345), None)):   # frames on the backdrop, facing the camera
    f = thing(71, at(1 + i), 66, z - 3, data=0, yaw=0); f and it and send(60, b'\x1c' + varint(f) + meta(o8=it, b9=i))
send(50, b'\x10' + varint(eid()) + string('Pool') + position(12, 66, z - 3) + b'\0')
for i in range(3):
    send(50, b'\x11' + varint(eid()) + fixed(at(6.6 + i * 0.3), 64.3, z + 3) + struct.pack('>h', (1, 17, 149)[i]))

# scene 7: light. A roofed tunnel that gets darker, and one torch
z = -140
fill(-2, 24, 64, 67, z - 3, z + 2, 0); fill(-2, 24, 68, 68, z - 4, z + 9, 98); fill(-3, -3, 64, 68, z - 4, z + 9, 98); fill(25, 25, 64, 68, z - 4, z + 9, 98)
for i in range(10):
    p = player(at(i), z, f'Light{i}', classic[i % len(classic)], yaw=20); equip(p, head=item(46), chest=item(307), hand=item(276))
for t in (300, 1200):
    send(stop(6) + t, b'\x2c' + varint(eid()) + b'\1' + fixed(at(4.5), 64, -122))
torch = (18, 64, z - 2); W[torch] = 50 << 4 | 5
SOLID = {2, 3, 98}


def flood(level, todo):
    """Minecraft's rule: light falls by one per block."""
    while todo:
        nxt = []
        for x, y, zz in todo:
            v = level[x, y, zz] - 1
            for c in ((x - 1, y, zz), (x + 1, y, zz), (x, y - 1, zz), (x, y + 1, zz), (x, y, zz - 1), (x, y, zz + 1)):
                if level.get(c, 99) < v and W.get(c, 0) >> 4 not in SOLID:
                    level[c] = v; nxt.append(c)
        todo = nxt
    return level


box = [(x, y, zz) for x in range(-16, 48) for y in range(62, 80) for zz in range(-160, 32)]
block = {c: 0 for c in box}; block[torch] = 14; block = flood(block, [torch])
sky = {c: 0 for c in box}
for x in range(-16, 48):
    for zz in range(-160, 32):
        y = 79
        while y >= 62 and W.get((x, y, zz), 0) >> 4 not in SOLID:
            sky[x, y, zz] = 15; y -= 1
sky = flood(sky, [c for c in box if sky[c] == 15])


def chunk(cx, cz):
    cells = {k: v for k, v in W.items() if k[0] >> 4 == cx and k[2] >> 4 == cz}
    mask, blocks, bl, sl = 0, b'', b'', b''
    for sy in (3, 4):
        mask |= 1 << sy
        a, b, s = [0] * 4096, bytearray(2048), bytearray(2048)
        for (x, y, zz), v in cells.items():
            if y >> 4 == sy:
                a[(y & 15) << 8 | (zz & 15) << 4 | x & 15] = v
        for i in range(4096):
            x, y, zz = (cx << 4) + (i & 15), (sy << 4) + (i >> 8), (cz << 4) + (i >> 4 & 15)
            s[i >> 1] |= sky.get((x, y, zz), 0) << 4 * (i & 1)
            b[i >> 1] |= block.get((x, y, zz), 0) << 4 * (i & 1)
        blocks += struct.pack('<4096H', *a); bl += bytes(b); sl += bytes(s)
    data = blocks + bl + sl + bytes([1]) * 256
    return b'\x21' + struct.pack('>ii?H', cx, cz, True, mask) + varint(len(data)) + data


for n, d in enumerate(packets()):
    if n == 0 or d and d[0] in (1, 7):
        send(0, d)
    if n == 7:
        break
send(0, b'\x05' + position(10, 66, 10)); send(0, b'\x03' + struct.pack('>qq', 0, -6000))
send(0, b'\x08' + struct.pack('>dddffb', 10, 66, 10, 180, 0, 0))
for cx in range(-1, 3):
    for cz in range(-10, 2):
        send(10, chunk(cx, cz))
end = 2000 * ROWS + 1000
for t in range(500, end, 500):       # ReplayMod ignores KeepAlive, and rewinds when a file has no more packets
    send(t, b'\x03' + struct.pack('>qq', 0, -6000))
out.sort(key=lambda p: p[0])
rec = b''.join(struct.pack('>ii', t, len(d)) + d for t, d in out)
m = json.loads(src.read('metaData.json'))
m.update(duration=out[-1][0], serverName='SYNTHETIC CHARACTER TEST', players=[], generator='make_characters.py')
with zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED) as f:
    f.writestr('metaData.json', json.dumps(m)); f.writestr('recording.tmcpr', rec); f.writestr('recording.tmcpr.crc32', str(zlib.crc32(rec)))
path = []
for r in range(ROWS):
    for extra in (0, 1500):
        path.append({'at': stop(r) + extra, 'replayTime': stop(r) + extra + 100, 'x': 14 if extra else 8, 'y': 64.6, 'z': -20 * r + 8.2, 'yaw': 180, 'pitch': 6, 'roll': 0})
shots = [40 * r + k for r in range(ROWS) for k in ((4, 14, 27) if r == 0 else (4, 26))]
json.dump({'replay': target, 'out': export, 'radius': 11, 'screenshots': shots, 'path': path}, open(config, 'w'), indent=1)
print('packets', len(out), 'entities', next_id[0] - 1000, 'samples', *shots)
