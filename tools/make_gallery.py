"""Write a synthetic 1.8.9 recording that shows blocks the real recordings lack. FOR TESTING ONLY, not real gameplay.

make_gallery.py template.mcpr out.mcpr
Metadata and the login packets come from a real recording; the world is generated here. ReplayMod plays it like any
other file, so the game's own screenshots are the reference.
Layout: a lawn at y=63. x 0..47: hand-made scenes. x 64..127: every block state on a grid (z = row, y = shelf).
"""
import json, struct, sys, zipfile, zlib

template, target = sys.argv[1:3]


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
W = {}


def put(x, y, z, i, m=0):
    W[x, y, z] = i << 4 | m


def fill(x0, x1, y0, y1, z0, z1, i, m=0):
    for x in range(x0, x1 + 1):
        for y in range(y0, y1 + 1):
            for z in range(z0, z1 + 1):
                put(x, y, z, i, m)


later, nbt_after = [], []   # (ms, packet)
G = 64
fill(-16, 143, 60, 62, -16, 95, 3); fill(-16, 143, 63, 63, -16, 95, 2)

# --- scene 1: water source flowing down steps, lava next to it (z 0..12)
fill(0, 7, 64, 67, 0, 6, 1)
for step in range(4):
    fill(0, 7, 67 - step + 1, 68, 3 + step, 6, 0)
fill(1, 3, 67, 67, 0, 2, 9)                             # still pool, sunk into the top
for k, m in enumerate((1, 2, 3)):                       # falling / flowing levels as the game would leave them
    pass
fill(1, 3, 67, 67, 3, 3, 0); fill(1, 3, 67, 67, 3, 3, 8, 1)
fill(1, 3, 66, 66, 4, 4, 8, 8); fill(1, 3, 65, 65, 5, 5, 8, 8); fill(1, 3, 64, 64, 6, 6, 8, 8)
for d in range(1, 8):
    fill(1, 3, 64, 64, 6 + d, 6 + d, 8, d)
fill(5, 6, 67, 67, 0, 2, 11); fill(5, 6, 67, 67, 3, 3, 10, 2); fill(5, 6, 66, 66, 4, 4, 10, 8)
fill(5, 6, 65, 65, 5, 5, 10, 8); fill(5, 6, 64, 64, 6, 6, 10, 8)
for d, m in ((7, 2), (8, 4), (9, 6)):
    fill(5, 6, 64, 64, d, d, 10, m)

# --- scene 2: connected blocks (x 10..24, z 0..12)
for k, wood in enumerate((85, 188, 113, 139)):          # fences and a wall with corner and gate
    fill(10, 14, G, G, k * 3, k * 3, wood); put(10, G, k * 3 + 1, wood); put(14, G, k * 3 + 1, wood)
put(12, G, 0, 107, 0); put(12, G, 3, 184, 4)
for k, pane in enumerate((102, 101)):
    fill(16, 20, G, G + 1, k * 3, k * 3, pane); fill(18, 18, G, G + 1, k * 3 + 1, k * 3 + 1, pane)
for c in range(5):                                      # stained panes and glass
    put(16 + c, G, 6, 160, c * 3); put(16 + c, G + 1, 6, 95, c * 3); put(16 + c, G, 7, 20)
put(16, G, 9, 64, 0); put(16, G + 1, 9, 64, 8); put(17, G, 9, 64, 0); put(17, G + 1, 9, 64, 9)   # double door
put(19, G, 9, 71, 5); put(19, G + 1, 9, 71, 8); put(21, G, 9, 193, 2); put(21, G + 1, 9, 193, 8)
for a in range(4):                                      # stairs: straight, corners, upside down
    put(10 + a, G, 13, 53, a); put(10 + a, G, 15, 109, a | 4)
fill(15, 17, G, G, 13, 13, 108, 3); put(17, G, 14, 108, 1); put(15, G, 14, 108, 0)
for a in range(6):
    put(19 + a, G, 13, 44, a); put(19 + a, G, 15, 44, a | 8); put(19 + a, G + 1, 13, 126, a % 6)
fill(10, 15, G, G, 18, 18, 55, 9); put(12, G, 19, 55, 15); put(16, G, 18, 93, 1); put(17, G, 18, 149, 2)
for k in range(6):
    put(10 + k, G, 20, 66, (0, 1, 6, 7, 8, 9)[k]); put(10 + k, G, 22, (69, 77, 143, 70, 72, 131)[k], (5, 5, 5, 0, 0, 0)[k])
fill(19, 19, G, G + 2, 19, 19, 17, 1); put(19, G, 18, 127, 8); put(20, G + 1, 19, 106, 2); put(20, G, 19, 106, 2)
fill(22, 23, G, G + 1, 18, 19, 199); put(22, G + 2, 18, 200, 0)
put(21, G, 21, 118, 3); put(22, G, 21, 154, 0); put(23, G, 21, 145, 1); put(24, G, 21, 120, 4); put(20, G, 21, 116)

# --- scene 3: special renderers (x 28..46, z 0..12)
signs, skulls, banners, pots = [], [], [], []
put(28, G, 0, 54, 3); put(30, G, 0, 54, 3); put(31, G, 0, 54, 3)            # single, double
put(33, G, 0, 146, 3); put(34, G, 0, 146, 3); put(36, G, 0, 130, 3); put(38, G, 0, 54, 4); put(38, G, 1, 54, 4)
for k in range(4):
    put(28 + k * 2, G, 3, 63, k * 2); signs.append((28 + k * 2, G, 3, ('Sign %d' % k, '\u00a7lBold\u00a7r text', '\u00a74Red \u00a72green', 'r = %d' % (k * 2))))
fill(37, 40, G, G + 1, 2, 2, 5, 1); put(37, G + 1, 3, 68, 3); put(39, G + 1, 3, 68, 3)
signs += [(37, G + 1, 3, ('Wall sign', '', '1.8.9', '')), (39, G + 1, 3, ('\u00a71Blue', 'line 2', 'line 3', 'line 4'))]
for k in range(5):
    put(28 + k * 2, G, 6, 144, 1); skulls.append((28 + k * 2, G, 6, k, k * 2))
fill(39, 43, G, G + 1, 5, 5, 5); put(40, G + 1, 6, 144, 3); skulls.append((40, G + 1, 6, 2, 0))
for k in range(4):
    put(28 + k * 2, G, 9, 176, k * 2); banners.append((28 + k * 2, G, 9, (1, 4, 11, 15)[k], ('cr', 'bo', 'gra', 'sku')[k], (15, 0, 14, 1)[k]))
put(38, G + 1, 9, 177, 3); fill(37, 39, G, G + 1, 8, 8, 1); banners.append((38, G + 1, 9, 2, 'mr', 15))
for k, (item, data) in enumerate(((38, 0), (38, 4), (6, 0), (81, 0), (40, 0))):
    put(28 + k * 2, G, 12, 140, 0); pots.append((28 + k * 2, G, 12, item, data))
put(40, G, 12, 26, 0); put(40, G, 13, 26, 8); put(42, G, 12, 92, 2); put(44, G, 12, 122)

# --- scene 4: plants, fire, transparent and tinted blocks (x 28..46, z 16..26)
for k in range(9):
    put(28 + k, G, 16, 38, k)
for k in range(6):
    put(28 + k * 2, G, 18, 175, k); put(28 + k * 2, G + 1, 18, 175, 8)
for k in range(8):
    put(28 + k, G, 20, 59, k); fill(28 + k, 28 + k, 63, 63, 20, 20, 60, 7)
put(38, G, 20, 31, 1); put(39, G, 20, 31, 2); put(40, G, 20, 32); put(41, G, 20, 6, 2); put(42, G, 20, 30); put(43, G, 20, 81)
fill(38, 40, G, G, 17, 17, 87); fill(38, 40, G + 1, G + 1, 17, 17, 51); put(42, G, 17, 51)
for k, (a, b) in enumerate(((79, 0), (165, 0), (174, 0), (18, 0), (18, 1), (161, 0), (169, 0), (168, 0), (168, 1), (168, 2), (89, 0))):
    put(28 + k, G, 23, a, b); put(28 + k, G + 1, 23, a, b)
put(41, G, 23, 90, 1); put(41, G + 1, 23, 90, 1); put(43, G, 23, 119); put(45, G, 23, 138)
fill(28, 31, 63, 63, 26, 27, 9); put(29, G, 26, 111)     # lily pad on water level with the lawn
put(34, G, 26, 50, 5); put(36, G, 26, 78, 2); put(37, G, 26, 78, 5); put(38, G, 26, 171, 14)

# --- scene 5: a covered room, for block light and ambient occlusion (x 0..8, z 18..26)
fill(0, 8, G, G + 4, 18, 26, 98); fill(1, 7, G, G + 3, 19, 25, 0); fill(3, 5, G, G + 2, 26, 26, 0); put(1, G + 1, 22, 50, 1)
put(6, G, 20, 98, 3); put(6, G, 21, 44, 5)

# --- every block state: shelves of 16 metas by 32 ids
grid = {}
for i in list(range(1, 198)):
    for m in range(16):
        x, y, z = 64 + m * 3 + (i % 2) * 0, 66 + (i // 32) * 4, (i % 32) * 3
        put(x, y, z, i, m)
        if i in (6, 31, 32, 37, 38, 39, 40, 50, 55, 59, 66, 70, 72, 78, 83, 104, 105, 111, 115, 141, 142, 171, 175):
            put(x, y - 1, z, 1)

# --- block changes (ms after start): build a tower, open a chest, swap a fence, drain and refill
def change(ms, x, y, z, i, m=0):
    later.append((ms, b'\x23' + position(x, y, z) + varint(i << 4 | m)))


for k in range(5):
    change(2000 + k * 500, 22, G + k, 4, 41)
for k in range(5):
    change(5000 + k * 500, 22, G + 4 - k, 4, 0)
change(3000, 12, G, 9, 0); change(6000, 12, G, 9, 139)
change(3500, 24, G, 6, 35, 14); change(4000, 24, G, 6, 35, 5); change(4050, 24, G, 6, 35, 11); change(6000, 24, G, 6, 0)
change(4500, 37, G + 1, 3, 0)
for ms, open_ in ((3000, 1), (6000, 0)):
    for x, i in ((28, 54), (30, 54), (36, 130)):
        later.append((ms, b'\x24' + position(x, G, 0) + bytes((1, open_)) + varint(i)))

# ---------------------------------------------------------------- packets
solid = {1, 2, 3, 5, 98, 87, 17, 41}
light = {}
torch = (1, G + 1, 22)
for x in range(0, 9):
    for y in range(G, G + 5):
        for z in range(18, 27):
            light[x, y, z] = max(0, 14 - sum(abs(a - b) for a, b in zip((x, y, z), torch)))
room = lambda x, y, z: 1 <= x <= 7 and G <= y <= G + 3 and 19 <= z <= 25


def chunk(cx, cz):
    mask, blocks, bl, sl = 0, b'', b'', b''
    for sy in range(16):
        cells = {k: v for k, v in columns.get((cx, cz), {}).items() if k[1] >> 4 == sy}
        if not cells:
            continue
        mask |= 1 << sy
        a = [0] * 4096; b = bytearray(2048); s = bytearray(b'\xff' * 2048)
        for (x, y, z), v in cells.items():
            a[(y & 15) << 8 | (z & 15) << 4 | x & 15] = v
        for i in range(4096):
            x, y, z = (cx << 4) + (i & 15), (sy << 4) + (i >> 8), (cz << 4) + (i >> 4 & 15)
            sh = 4 * (i & 1)
            sky = 0 if a[i] >> 4 in solid else (max(0, z - 19) if room(x, y, z) else 15)
            s[i >> 1] = s[i >> 1] & ~(15 << sh) & 255 | sky << sh
            b[i >> 1] |= light.get((x, y, z), 15 if a[i] >> 4 in (10, 11, 51, 89) else 0) << sh
        blocks += struct.pack('<4096H', *a); bl += bytes(b); sl += bytes(s)
    data = blocks + bl + sl + bytes([1 if cx < 8 else 21]) * 256
    return b'\x21' + struct.pack('>ii?H', cx, cz, True, mask) + varint(len(data)) + data


columns = {}
for (x, y, z), v in W.items():
    columns.setdefault((x >> 4, z >> 4), {})[x, y, z] = v


def tag_string(name, v):
    return b'\x08' + struct.pack('>H', len(name)) + name.encode() + struct.pack('>H', len(v.encode())) + v.encode()


tag_int = lambda name, v: b'\x03' + struct.pack('>H', len(name)) + name.encode() + struct.pack('>i', v)
tag_byte = lambda name, v: b'\x01' + struct.pack('>H', len(name)) + name.encode() + struct.pack('>b', v)
coords = lambda x, y, z: tag_int('x', x) + tag_int('y', y) + tag_int('z', z)
tile = lambda x, y, z, action, body: b'\x35' + position(x, y, z) + bytes([action]) + b'\x0a\0\0' + body + coords(x, y, z) + b'\0'

out = []
src = zipfile.ZipFile(template)
raw, i = src.read('recording.tmcpr'), 0
for n in range(8):                                      # login, respawn and so on
    t, l = struct.unpack_from('>ii', raw, i); i += 8
    d = raw[i:i + l]; i += l
    if d and d[0] in (0x01, 0x07) or n == 0:
        out.append((0, d))
out.append((0, b'\x05' + position(24, 66, 10)))
out.append((0, b'\x03' + struct.pack('>qq', 0, -6000)))  # noon, clock stopped
out.append((0, b'\x08' + struct.pack('>dddffb', 24, 66, 30, 180, 0, 0)))
for cx in range(-1, 9):
    for cz in range(-1, 6):
        out.append((10, chunk(cx, cz)))
for x, y, z, lines in signs:
    out.append((50, b'\x33' + position(x, y, z) + b''.join(string(json.dumps({'text': s})) for s in lines)))
for x, y, z, kind, rot in skulls:
    out.append((50, tile(x, y, z, 4, tag_string('id', 'Skull') + tag_byte('SkullType', kind) + tag_byte('Rot', rot))))
for x, y, z, base, pattern, color in banners:
    pat = b'\x09\0\x08Patterns\x0a\0\0\0\x01' + tag_string('Pattern', pattern) + tag_int('Color', color) + b'\0'
    out.append((50, tile(x, y, z, 6, tag_string('id', 'Banner') + tag_int('Base', base) + pat)))
names = {38: 'minecraft:red_flower', 6: 'minecraft:sapling', 81: 'minecraft:cactus', 40: 'minecraft:red_mushroom'}
for x, y, z, item, data in pots:
    out.append((50, tile(x, y, z, 5, tag_string('id', 'FlowerPot') + tag_string('Item', names[item]) + tag_int('Data', data))))
out += later
end = 12000
for t in range(500, end, 500):       # ReplayMod ignores KeepAlive, and rewinds when a file has no more packets
    out.append((t, b'\x03' + struct.pack('>qq', 0, -6000)))
out.sort(key=lambda p: p[0])
rec = b''.join(struct.pack('>ii', t, len(d)) + d for t, d in out)
meta = json.loads(src.read('metaData.json'))
meta.update(duration=out[-1][0], serverName='SYNTHETIC TEST GALLERY', players=[], generator='make_gallery.py')
with zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED) as z:
    z.writestr('metaData.json', json.dumps(meta)); z.writestr('recording.tmcpr', rec)
    z.writestr('recording.tmcpr.crc32', str(zlib.crc32(rec)))
print('blocks', len(W), 'packets', len(out), 'bytes', len(rec))
