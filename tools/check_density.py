"""Torches of the synthetic recording near a player: does the second camera's round, and the wide one, find them as often as the
game's own does? The expected numbers come from the game's rule: 1000 blocks per tick, more of them near the middle."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from check_particles import load
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
bad = 0
for n, at, radius in (('own', (3, 65, -40), 16), ('second', (3, 64, -40), 16), ('far', (3, 65, 0), 64)):
    o, s, p, r, start = load(f'{root}/test-data/exports/dust_{n}/dust_{n}.replay'); flame = p['type'] == [t['name'] for t in o['types']].index('flame')
    pos = np.stack([r[k][start] for k in 'xyz'], 1)[flame & (p['rows'] > 0)]; z = -43 + .5 - ((at[2] if n != 'second' else 30) // 16 * 16)
    found = int(((np.abs(pos[:, 2] - z) < .06) & (np.abs(pos[:, 1] - 64.7) < .1)).sum())
    f = lambda d: max(0, 1 - abs(d) / radius); hit = sum(f(2 * i - at[0]) for i in range(10)) * f(64 - at[1]) * f(-43 - at[2]) * 1000 / 4096
    want = hit * 620; sigma = (found - want) / want ** .5; bad += abs(sigma) > 3
    print(f'{n}: {found} flames, expected {want:.0f} ({sigma:+.1f} standard deviations)')
print('FAIL' if bad else 'PASS'); sys.exit(bad > 0)
