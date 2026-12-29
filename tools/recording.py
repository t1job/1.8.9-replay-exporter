"""Plain reader for 1.8.9 recordings, independent of ReplayMod: players, their positions and equipment over time."""
import struct, zipfile


def varint(b, i):
    r = s = 0
    while True:
        c = b[i]; i += 1; r |= (c & 127) << s; s += 7
        if c < 128:
            return r, i


def packets(path):
    b, i = zipfile.ZipFile(path).read('recording.tmcpr'), 0
    while i < len(b):
        t, l = struct.unpack_from('>ii', b, i); i += 8
        if l:
            yield t, b[i:i + l]
        i += l


def players(path):
    """entity id -> list of lives {name, spawn, gone, moves: [(ms, x, y, z)], items: [(ms, slot, item id or 0)]}"""
    names, alive, lives = {}, {}, []
    for t, d in packets(path):
        k = d[0]
        if k == 0x38:
            act, i = varint(d, 1); n, i = varint(d, i)
            if act:
                continue
            for _ in range(n):
                u = d[i:i + 16]; i += 16
                l, i = varint(d, i); names[u] = d[i:i + l].decode(); i += l
                q, i = varint(d, i)
                for _ in range(q):
                    for _ in range(2):
                        l, i = varint(d, i); i += l
                    i += 1
                    if d[i - 1]:
                        l, i = varint(d, i); i += l
                _, i = varint(d, i); _, i = varint(d, i); i += 1
                if d[i - 1]:
                    l, i = varint(d, i); i += l
        elif k == 0x0C:
            e, i = varint(d, 1); u = d[i:i + 16]
            p = [c / 32 for c in struct.unpack_from('>3i', d, i + 16)]
            hand = struct.unpack_from('>h', d, i + 30)[0]
            alive[e] = {'id': e, 'uuid': u, 'spawn': t, 'gone': 1 << 30, 'moves': [(t, *p)], 'items': [(t, 0, hand)]}
            lives.append(alive[e])
        elif k == 0x13:
            n, i = varint(d, 1)
            for _ in range(n):
                e, i = varint(d, i)
                if e in alive:
                    alive.pop(e)['gone'] = t
        elif k in (0x01, 0x07):
            for p in alive.values():
                p['gone'] = t
            alive.clear()
        elif k in (0x15, 0x17, 0x18, 0x04):
            e, i = varint(d, 1)
            if e not in alive:
                continue
            p = alive[e]
            if k == 0x04:
                slot, item = struct.unpack_from('>hh', d, i); p['items'].append((t, slot, max(item, 0)))
            elif k == 0x18:
                p['moves'].append((t, *(c / 32 for c in struct.unpack_from('>3i', d, i))))
            else:
                last = p['moves'][-1]
                p['moves'].append((t, *(last[1 + a] + c / 32 for a, c in enumerate(struct.unpack_from('>3b', d, i)))))
    for p in lives:
        p['name'] = names.get(p.pop('uuid'), '?')  # the name can come after the player
    return lives


def at(rows, t, slot=None):
    """Latest row at time t, or None."""
    best = None
    for r in rows:
        if r[0] > t:
            break
        if slot is None or r[1] == slot:
            best = r
    return best
