"""What the hands of one player did in a recording: list_hands.py recording.mcpr entity-id [from ms] [to ms]
Items as id:damage (+ if enchanted), s swing, u uses the item (blocks, eats, draws a bow), . stops, h hurt."""
import os, struct, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from recording import packets, varint

who, lo, hi = int(sys.argv[2]), int(sys.argv[3]) if len(sys.argv) > 3 else 0, int(sys.argv[4]) if len(sys.argv) > 4 else 1 << 30
out, using, count = [], False, {}
for t, d in packets(sys.argv[1]):
    k, what = d[0], None
    if k == 0x04:
        e, i = varint(d, 1); slot, item = struct.unpack_from('>hh', d, i)
        if slot == 0: what = f'{item}:{struct.unpack_from(">h", d, i + 5)[0]}{"+" if len(d) > i + 8 else ""}' if item > 0 else 'empty'
    elif k == 0x0B:
        e, i = varint(d, 1); what = 's' if d[i] == 0 else None
    elif k == 0x1A: e, = struct.unpack_from('>i', d, 1); what = 'h' if d[5] == 2 else 'dead' if d[5] == 3 else None
    elif k == 0x1C:
        e, i = varint(d, 1)
        if d[i] == 0 and bool(d[i + 1] & 16) != using and e == who: using = not using; what = 'u' if using else '.'
    if what and e == who and lo <= t <= hi: out.append(f'{t}={what}'); count[what] = count.get(what, 0) + 1
print(' '.join(out)[:6000]); print(count)
