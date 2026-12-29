"""Compare an exported first-person camera with ReplayMod's own spectator view from another export.

check_first_person.py pov.replay spectator.replay [skip]
The spectator export is a camera path that spectates the same player over the same time, so its camera is the game's own.
skip: seconds to leave out of the field of view comparison after the spectator view starts and each time it finds the
player again. ReplayMod's viewer then still eases from the free camera's field of view, which the player never saw.
"""
import json, os, sys
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from anims import Replay

a, b = Replay(sys.argv[1]), Replay(sys.argv[2]); skip = float(sys.argv[3]) if len(sys.argv) > 3 else 0
info = json.loads(a.z.read('first_person.json')); rows = np.frombuffer(a.z.read('first_person.bin'), '>f8').reshape(-1, 8).astype(float)
origin = lambda r: np.array(json.loads(r.z.read('meta.json'))['origin'], float)
cam = b.curves('Camera')['transform']; other = json.loads(b.z.read('camera_info.json')); fov = np.array(other['verticalFovDegrees'])
# the reference counts samples at 20 per second, or every pose at 60 when it was made with "rate": 60, "steps": 1
every = info['betweenSteps'] if len(cam) < 0.6 * len(rows) or len(rows) == len(cam) * info['betweenSteps'] - 2 else 1
mine = rows[::every]; n = min(len(mine), len(cam)); mine, cam, fov, seen = mine[:n], cam[:n], fov[:n], other['spectating'][:n]
use = np.array([s == info['player'] for s in seen]) & ~np.isnan(mine[:, 0]); wrong = sorted({s for s in seen if s and s != info['player']})
print(f"{os.path.basename(sys.argv[1])}: {n} matching moments, {n / (60 if every == 1 else 20):.1f} s; both show {info['player']} in {use.sum()}, other names {wrong}, player away in {int(np.isnan(mine[:, 0]).sum())}")


def turned(p, q):
    """degrees between rotations; the sine keeps tiny angles exact"""
    d = p[:, :1] * q[:, 1:] - q[:, :1] * p[:, 1:] - np.cross(p[:, 1:], q[:, 1:])
    return np.degrees(2 * np.arcsin(np.clip(np.linalg.norm(d, axis=1) / np.linalg.norm(p, axis=1) / np.linalg.norm(q, axis=1), 0, 1)))


def roll(q):
    """degrees between the camera's right side and the horizon"""
    w, x, y, z = q.T
    return np.degrees(np.arcsin(np.clip(2 * (x * y + w * z), -1, 1)))


m, c = mine[use], cam[use]; o = np.linalg.norm(m[:, :3] + origin(a) - c[:, :3] - origin(b), axis=1); t = turned(m[:, 3:7], c[:, 3:7])
r = np.abs(roll(m[:, 3:7]) - roll(c[:, 3:7])); per = 60 if every == 1 else 20
starts = np.flatnonzero(use & ~np.r_[False, use[:-1]]); late = np.array([i - starts[starts <= i][-1] >= skip * per for i in np.flatnonzero(use)]); f = np.abs(mine[use, 7] - fov[use])[late]
print(f'  position off by at most {o.max():.2e} blocks (coordinates up to {np.abs(c[:, :3]).max():.0f} from the origin), rotation {t.max():.2e} degrees, roll {r.max():.2e} degrees, field of view {f.max():.2e} degrees')
print(f'  in this stretch: roll {roll(m[:, 3:7]).min():.2f} to {roll(m[:, 3:7]).max():.2f}, tilted in {(np.abs(roll(m[:, 3:7])) > 0.5).sum()} moments, field of view {mine[use, 7].min():.2f} to {mine[use, 7].max():.2f}')
shift = [np.linalg.norm(m[4 + k:len(m) - 4 + k, :3] + origin(a) - c[4:-4, :3] - origin(b), axis=1).mean() for k in range(-3, 4)]
print('  average distance if shifted by -3..3 moments:', ' '.join(f'{s:.5f}' for s in shift))
if (f > 1e-3).any(): print('  field of view differs by more than 0.001 in', int((f > 1e-3).sum()), 'moments, the last at', np.flatnonzero(use)[late][np.flatnonzero(f > 1e-3)[-1]])
ok = use.sum() > 0 and not wrong and o.max() < 1e-5 and t.max() < 1e-4 and r.max() < 1e-4 and f.max() < 2e-4 and shift[3] <= min(shift) + 1e-9
print('  PASS' if ok else '  FAIL'); sys.exit(0 if ok else 1)
