"""Independent check of block changes: decode chunk and block packets of a 1.8.9 recording without Minecraft.
list_block_changes.py file.mcpr ...   prints packets seen and the ones that really change a block."""
import struct, sys, zipfile


def varint(d, i):
    r = s = 0
    while True:
        b = d[i]; i += 1; r |= (b & 127) << s; s += 7
        if b < 128: return r, i


def real_changes(path):
    raw = zipfile.ZipFile(path).read('recording.tmcpr'); i = 0; world = {}; real = []; seen = 0
    while i < len(raw):
        t, n = struct.unpack_from('>ii', raw, i); d = raw[i + 8:i + 8 + n]; i += 8 + n
        if not d: continue
        pid, k = varint(d, 0); ch = []
        def load(x, z, full, mask, at):
            if full: world[x, z] = {}
            for y in range(16):
                if mask >> y & 1:
                    world.setdefault((x, z), {})[y] = bytearray(d[at:at + 8192]); at += 8192
        if pid == 0x21:
            x, z, full, mask = struct.unpack_from('>ii?H', d, k); size, at = varint(d, k + 11)
            if full and not mask: world.pop((x, z), None)
            else: load(x, z, full, mask, at)
        elif pid == 0x26:
            sky = d[k]; count, at = varint(d, k + 1); heads = [struct.unpack_from('>iiH', d, at + j * 10) for j in range(count)]
            at += count * 10
            for x, z, mask in heads:
                load(x, z, True, mask, at)
                at += bin(mask).count('1') * (8192 + 2048 + 2048 * bool(sky)) + 256
        elif pid == 0x23:
            v = struct.unpack_from('>Q', d, k)[0]; x, y, z = v >> 38, v >> 26 & 0xFFF, v & 0x3FFFFFF
            x -= (x >> 25) << 26; z -= (z >> 25) << 26
            ch = [((x, y, z), varint(d, k + 8)[0])]
        elif pid == 0x22:
            cx, cz = struct.unpack_from('>ii', d, k); count, at = varint(d, k + 8)
            for _ in range(count):
                h = struct.unpack_from('>H', d, at)[0]; s, at = varint(d, at + 2)
                ch.append(((cx * 16 + (h >> 12), h & 255, cz * 16 + (h >> 8 & 15)), s))
        for (x, y, z), s in ch:
            seen += 1
            c = world.get((x >> 4, z >> 4))
            if c is None: continue
            b = c.setdefault(y >> 4, bytearray(8192)); o = ((y & 15) << 8 | (z & 15) << 4 | x & 15) * 2
            old = b[o] | b[o + 1] << 8
            if old != s: real.append((t, (x, y, z), (old >> 4, old & 15), (s >> 4, s & 15))); b[o], b[o + 1] = s & 255, s >> 8
    return seen, real


for p in sys.argv[1:]:
    seen, real = real_changes(p)
    print(p.replace('\\', '/').split('/')[-1], 'packets', seen, 'real changes', len(real))
    for r in real: print('  ', *r)
