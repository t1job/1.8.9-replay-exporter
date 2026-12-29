"""Compare an exported free camera with the keyframes the path was made from, and describe its motion.

check_camera.py config.json export.replay
"""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from anims import Replay, matrices

path = json.load(open(sys.argv[1]))['path']; r = Replay(sys.argv[2])
c = r.curves('Camera')['transform']; origin = np.array(json.loads(r.z.read('meta.json'))['origin'], float)
rot = matrices(c)[:, :3, :3]
rot = np.stack([rot[:, :, 0], -rot[:, :, 2], rot[:, :, 1]], 2)  # the format's camera looks along -y with z down
c = c.copy(); c[:, :3] -= 0.1 * rot[:, :, 2]  # the game draws from 0.1 blocks behind the eye


def look(yaw, pitch, roll):
    """Minecraft's camera axes (right, up, back) for these angles"""
    y, p, q = np.radians([yaw, pitch, roll])
    back = -np.array([-np.sin(y) * np.cos(p), -np.sin(p), np.cos(y) * np.cos(p)])
    right = np.array([-np.cos(y), 0, -np.sin(y)]); up = np.cross(back, right)
    return np.stack([np.cos(q) * right - np.sin(q) * up, np.sin(q) * right + np.cos(q) * up, back], 1)


angle = lambda m: np.degrees(np.arccos(np.clip((np.trace(m) - 1) / 2, -1, 1)))
off, turn, sign, n = [], [], [], 0
for k in path:
    if 'x' in k and k['at'] % 50 == 0 and k['at'] // 50 < r.total:
        s = k['at'] // 50; n += 1
        off.append(c[s, :3] + origin - [k['x'], k['y'], k['z']])
        turn.append(min(angle(look(k['yaw'], k['pitch'], f * k['roll']).T @ rot[s]) for f in (1, -1)))
        if abs(k['roll']) > 1: sign.append(angle(look(k['yaw'], k['pitch'], k['roll']).T @ rot[s]) < 1)
off = np.array(off)
print(f'{n} path keyframes: offset from the camera entity {np.round(np.median(off, 0), 4).tolist()} (eye height), spread {np.ptp(off, 0).max():.6f} blocks,',
      f'rotation off by at most {max(turn):.4f} degrees, {len(sign)} with roll, roll the same way in {sum(sign)}')
step = np.linalg.norm(np.diff(c[:, :3], axis=0), axis=1) * 20
q = c[:, 3:7]; d = np.degrees(2 * np.arccos(np.clip(np.abs((q[1:] * q[:-1]).sum(1)), 0, 1))) * 20
print(f'speed up to {step.max():.1f} blocks/s, turns up to {d.max():.0f} degrees/s, still in {np.mean((step < 1e-3) & (d < 0.1)) * 100:.1f}% of the samples, FOV {r.fov.min():.3f} to {r.fov.max():.3f}, samples {r.total}')
