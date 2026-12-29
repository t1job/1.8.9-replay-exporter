"""Reads the first-person hand of a .replay, independent of the exporter and the helper."""
import json, zipfile
import numpy as np


class Hand:
    def __init__(self, path):
        z = zipfile.ZipFile(path); self.info = o = json.loads(z.read('first_person_hand.json')); b = z.read('first_person_hand.bin')
        n = o['poses']; self.steps = o['betweenSteps']
        self.rows = np.frombuffer(b, '>f8', n * 5).reshape(n, 5).astype(float); at = n * 40
        self.pieces = []
        for p in o['pieces']:
            r = np.frombuffer(b, np.dtype([('step', '>i4'), ('v', '>f4', 10)]), p['rows'], at); at += p['rows'] * 44
            mesh = p['models'][o['model']] if 'models' in p else p
            self.pieces.append({**p, 'step': r['step'].astype(int), 'trs': r['v'].astype(float), 'mesh': np.array(mesh['xyz'], float).reshape(-1, 4, 3)})
        assert at == len(b)

    def matrices(self, p):
        w, x, y, z = (p['trs'][:, 3:7] / np.linalg.norm(p['trs'][:, 3:7], axis=1, keepdims=True)).T
        r = np.stack([1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y), 2 * (x * y + w * z), 1 - 2 * (x * x + z * z),
                      2 * (y * z - w * x), 2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y)], 1).reshape(-1, 3, 3)
        return r * p['trs'][:, None, 7:], p['trs'][:, :3]

    def boxes(self):
        """step -> list of (name, quads, min xyz max xyz) in eye space"""
        out = {}
        for p in (p for p in self.pieces if p.get('worn', True)):
            m, t = self.matrices(p); v = np.einsum('nij,kj->nki', m, p['mesh'].reshape(-1, 3)) + t[:, None]
            for s, box in zip(p['step'], np.concatenate([v.min(1), v.max(1)], 1)): out.setdefault(int(s), []).append((p['name'], len(p['mesh']), box))
        return out
