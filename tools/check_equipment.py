"""Compare worn and held items in an export with the equipment packets of the recording, read without ReplayMod.

check_equipment.py recording.mcpr export.replay start_ms      (the export must play the recording at normal speed)
"""
import io, json, struct, sys, zipfile
sys.path.insert(0, __file__.rsplit('check_', 1)[0])
import recording

rec, path, start = sys.argv[1], sys.argv[2], int(sys.argv[3])
ITEMS = {46: 'tnt', 345: 'compass', 341: 'slime_ball', 339: 'paper'}


def visible(b):
    f, res = io.BytesIO(b), {}
    get = lambda fmt: struct.unpack('>' + fmt, f.read(struct.calcsize('>' + fmt)))
    for _ in range(get('i')[0]):
        name = f.read(get('H')[0]).decode(); fmt, first, n = get('bii')
        f.read(4 * n * (0, 3, 7, 10)[fmt]); res.setdefault(name, set()).update(range(first, first + n))
    return res


z = zipfile.ZipFile(path); parents = json.loads(z.read('entities.json'))
lives = recording.players(rec)
total = {}; wrong = []; changes = 0; worn = set()
for name in parents:
    mine = [p for p in lives if p['name'].replace('.', '_') == name]
    if not mine:
        continue
    parts = visible(z.read(name + '.anim'))
    for s in sorted(parts.get('body', ())):
        for slot, prefixes in ((4, ('head_',)), (0, ('right_arm_', 'body_', ''))):
            # changes may show one or two samples later: packets are applied between ticks
            want = set()
            for t in (start + 50 * (s + k) for k in (-2, -1, 0, 1)):
                p = next((p for p in reversed(mine) if p['spawn'] <= t < p['gone']), None)
                r = p and recording.at(p['items'], t, slot)
                want.add(ITEMS.get(r[2], r[2] and 'other') if r else 0)
            shown = {i for i in ITEMS.values() for q in prefixes for n in parts if (n == q + i or n.startswith(q + i + '_')) and s in parts[n]
                     and not (slot == 0 and n.startswith('head_'))}
            changes += len(want) > 1
            ok = bool(shown & want) if shown else bool({0, 'other'} & want)
            for w in shown or {'nothing'}:
                total[slot, w] = total.get((slot, w), 0) + 1
            if slot == 4 and shown:
                worn.add(name)
            if not ok:
                wrong.append((name, s, slot, sorted(map(str, want)), sorted(shown)))
print(path.rsplit('/', 1)[-1], 'player samples:', {f"{'head' if k[0] else 'hand'} {k[1]}": v for k, v in sorted(total.items())},
      '| players with TNT heads:', len(worn), '| samples next to a change:', changes)
print('PASS' if not wrong else 'FAIL', 'equipment matches the packets,', len(wrong), 'wrong', wrong[:8])
