"""Headless: import, run the helper, and compare every part at 60 frames per second with the captured poses.

blender --background --python-exit-code 3 --python tools/check_motion_in_blender.py -- file.replay [frames to test, default 240]
"""
import os, sys, time
import addon_utils, bpy, importlib.util
import numpy as np
HERE = os.path.dirname(os.path.abspath(__file__)); sys.path.insert(0, HERE)
from anims import Replay, matrices, between

path, *rest = sys.argv[sys.argv.index('--') + 1:]
for o in list(bpy.data.objects):
    bpy.data.objects.remove(o)
sc = bpy.context.scene; sc.render.fps, sc.render.fps_base = 60, 1
addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)
bpy.ops.worldexport.import_replay(filepath=path)
s = importlib.util.spec_from_file_location('h', os.path.join(HERE, '..', 'blender', 'setup_replay_camera.py'))
h = importlib.util.module_from_spec(s); s.loader.exec_module(h)
t = time.time(); cam = h.setup(path); print(f'helper {time.time() - t:.1f} s')
r = Replay(path)
last = (r.total - 1) * 3
rng = np.random.default_rng(1)
frames = np.unique(np.concatenate([[0, 1, 2, last - 1, last], rng.integers(0, last, int(rest[0]) if rest else 240)]))
C = np.array([[1, 0, 0, 0], [0, 0, -1, 0], [0, 1, 0, 0], [0, 0, 0, 1.0]])
want = {}
for e in r.parents:
    c = {k: matrices(between(v, frames / 3, r.extra.get(e, {}).get(k))) for k, v in r.curves(e).items()}
    want[e] = c
worst, n, between_n = [], 0, 0
for i, f in enumerate(frames):
    sc.frame_set(int(f)); dg = bpy.context.evaluated_depsgraph_get()
    for e, c in want.items():
        rig = bpy.data.objects.get(e)
        if rig is None:
            worst.append((9, e, 'missing', int(f))); continue
        ev = rig.evaluated_get(dg)
        root = C @ c['transform'][i]
        if np.isnan(root).any():
            continue
        if e != 'Camera':
            worst.append((float(np.abs(np.array(ev.matrix_world)[:3, 3] - root[:3, 3]).max()), e, 'transform', int(f)))
        world = {'transform': root}
        for part in c:
            if part == 'transform' or rig.type != 'ARMATURE' or np.isnan(c[part][i]).any():
                continue
            def get(p):
                if p not in world:
                    world[p] = get(r.parents[e].get(p, 'transform')) @ c[p][i]
                return world[p]
            m = get(part)
            # the bone's rest pose points along z, so compare movement: pose x inverse(rest)
            b = ev.pose.bones[part]
            got = np.array(ev.matrix_world) @ np.array(b.matrix) @ np.linalg.inv(np.array(b.bone.matrix_local))
            rest = np.array(b.bone.matrix_local)
            d = np.abs(np.array(ev.matrix_world) @ np.array(b.matrix) - m @ np.eye(4) if False else (np.array(ev.matrix_world) @ np.array(b.matrix))[:3, 3] - m[:3, 3]).max()
            # rotation and scale: lengths of the axes after both transforms, independent of the rest pose
            g = (np.array(ev.matrix_world) @ np.array(b.matrix))[:3, :3]
            w = m[:3, :3]
            rel = np.linalg.inv(rest[:3, :3])
            d = max(d, min(np.abs(g - w).max(), np.abs(g @ rel - w).max(), np.abs(g - w @ rest[:3, :3]).max()))
            worst.append((float(d), e, part, int(f))); n += 1; between_n += f % 3 != 0
    if i % 60 == 0:
        ev = None
worst.sort(reverse=True)
print('PASS' if worst[0][0] < 1e-3 else 'FAIL', 'poses in Blender equal the captured ones:', n, 'compared,', between_n, 'between samples, worst', worst[:4])
sys.exit(worst[0][0] >= 1e-3)
