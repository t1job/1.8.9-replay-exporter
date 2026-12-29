"""Broken and odd recordings FOR TESTING ONLY, made from copies: make_broken.py test-data-dir (with forward slashes)"""
import json, os, random, struct, sys, zipfile

def varint(v):
    out = b""
    while True:
        out += bytes([v & 127 | (128 if v > 127 else 0)]); v >>= 7
        if not v:
            return out


T = sys.argv[1]; REC = T + '/recordings/'; golden = REC + 'Golden_tag_copy.mcpr'


def packets(b):
    i = 0
    while i + 8 <= len(b):
        t, n = struct.unpack_from('>ii', b, i); yield i, t, n; i += 8 + n


def copy(src, name, change):
    with zipfile.ZipFile(src) as z, zipfile.ZipFile(REC + name, 'w', zipfile.ZIP_DEFLATED) as o:
        for i in z.namelist():
            d = z.read(i)
            if i == 'recording.tmcpr': d = change(d)
            if i != 'recording.tmcpr.crc32' or name == 'bad_packet.mcpr': o.writestr(i, d)


def at(b, ms):
    return next(i for i, t, n in packets(b) if t >= ms)


def cut(b): return b[:at(b, 105000) + 11]                          # ends in the middle of a packet


def noise(b):
    i = at(b, 105000); return b[:i] + random.Random(1).randbytes(60000) + b[i + 60000:]


def packet(b):                                                      # right length, wrong content
    i = at(b, 105000); return b[:i + 9] + bytes([b[i + 9] ^ 255]) + b[i + 10:]


def world(b):
    i = at(b, 3000); p = varint(7) + struct.pack('>iBB', -1, 1, 0) + varint(7) + b'default'
    return b[:i] + struct.pack('>ii', 3000, len(p)) + p + b[i:]


copy(golden, 'bad_cut.mcpr', cut); copy(golden, 'bad_noise.mcpr', noise); copy(REC + 'gallery_synthetic.mcpr', 'bad_world.mcpr', world)
copy(golden, 'bad_end.mcpr', lambda b: b); copy(golden, 'bad_packet.mcpr', packet); copy(golden, 'bad_before.mcpr', cut)
whole = open(golden, 'rb').read()
open(REC + 'bad_zip.mcpr', 'wb').write(whole[:len(whole) // 2]); open(REC + 'bad_text.mcpr', 'w').write('this is not a recording')


def config(name, path):
    json.dump(dict(replay=REC + name + '.mcpr', out=f'{T}/exports/{name}/{name}.replay', radius=2, path=path), open(f'{T}/auto/{name}.json', 'w'), indent=1)


watch = lambda a, b: [dict(at=0, replayTime=a, spectate=429484), dict(at=b - a, replayTime=b, spectate=429484)]
free = [dict(at=0, replayTime=100, x=4, y=68, z=17, yaw=180, pitch=25, roll=0), dict(at=6000, replayTime=6100, x=17, y=70, z=27, yaw=180, pitch=40, roll=0)]
for n in ('bad_cut', 'bad_noise', 'bad_zip', 'bad_text'):
    config(n, [dict(at=0, replayTime=100000, x=20.5, y=40, z=-10.5, yaw=30, pitch=25, roll=0), dict(at=10000, replayTime=110000, x=10.5, y=38, z=-20.5, yaw=-60, pitch=10, roll=0)])
config('bad_packet', watch(100000, 110000)); config('bad_before', watch(90000, 100000))
config('bad_world', free); config('bad_end', watch(395000, 405000))
