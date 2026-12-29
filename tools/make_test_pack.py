"""Make a small, obvious 1.8.9 resource pack for testing: make_test_pack.py out.zip"""
import json, struct, sys, zipfile, zlib


def png(w, h, f):
    raw = b''.join(b'\0' + b''.join(bytes(f(x, y)) for x in range(w)) for y in range(h))
    c = lambda t, d: struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d))
    return b'\x89PNG\r\n\x1a\n' + c(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)) + c(b'IDAT', zlib.compress(raw)) + c(b'IEND', b'')


T = 'assets/minecraft/textures/'
with zipfile.ZipFile(sys.argv[1], 'w') as z:
    z.writestr('pack.mcmeta', json.dumps({'pack': {'pack_format': 1, 'description': 'Exporter test'}}))
    # 64x64 stone with rings, 32x32 grass top, chest in solid purple, gold block animated in uneven order
    z.writestr(T + 'blocks/stone.png', png(64, 64, lambda x, y: (200, 60, 60, 255) if ((x - 32) ** 2 + (y - 32) ** 2) // 90 % 2 else (240, 220, 200, 255)))
    z.writestr(T + 'blocks/grass_top.png', png(32, 32, lambda x, y: ((150, 150, 150, 255), (220, 220, 220, 255))[(x // 8 + y // 8) % 2]))
    z.writestr(T + 'entity/chest/normal.png', png(128, 128, lambda x, y: (150 + y % 8 * 8, 60, 200, 255)))
    cols = ((255, 0, 0, 255), (0, 255, 0, 255), (0, 0, 255, 255))
    z.writestr(T + 'blocks/gold_block.png', png(32, 96, lambda x, y: cols[y // 32]))
    z.writestr(T + 'blocks/gold_block.png.mcmeta', json.dumps({'animation': {'frametime': 5, 'frames': [0, 2, {'index': 1, 'time': 10}]}}))
