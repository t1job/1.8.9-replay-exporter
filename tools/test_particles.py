"""The squares Blender really builds for the particles against what the unchanged game sent to the graphics card.
tilt: the game turns the squares by the spectated player's own pitch, Blender by the real
view, which nods up to 2.6 degrees while that player jumps or falls.
Particles made at exactly the same place get an order in depth for their first tick (STACK in the helper). That is switched off here and
tested in test_particle_controls.py.
All particles are shown, because the reference contains those around the first-person player too.
blender --background --python-exit-code 3 --python tools/test_particles.py -- export.replay [every] [saved.blend]
Needs <export.replay>.particles.gz (config "particleReference"). every: only each n-th recorded moment. With a third argument the scene
is saved, opened again without the helper, and compared then."""
import importlib.util, os, re, sys
import addon_utils, bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from check_particles import NAMES, reference

here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def helper():
    spec = importlib.util.spec_from_file_location('h', os.path.join(here, 'blender', 'setup_replay_camera.py')); h = importlib.util.module_from_spec(spec); spec.loader.exec_module(h); return h


def load(path, fps=60, base=1.0, **options):
    bpy.ops.wm.read_homefile(use_empty=True); bpy.context.scene.render.fps, bpy.context.scene.render.fps_base = fps, base
    return add(path, **options)


def add(path, **options):
    addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)
    h = helper(); bpy.ops.worldexport.import_replay(filepath=path); remarks = []; cam = h.setup(path, report=remarks.append, **options); return h, cam, remarks


def objects(): return [o for o in bpy.context.scene.objects if 'replay189_particles' in o and o.type == 'MESH']


def put(key, value):
    root = bpy.context.scene.objects['Particles']; root[key] = value; root.update_tag()  # scripts have to tell Blender, the user interface does it itself


def shown():
    """All squares at this moment in the game's axes: corners (n,4,5: x y z u v), tint, alpha, texture, half see-through, type"""
    deps = bpy.context.evaluated_depsgraph_get(); parts = []
    for o in objects():
        e = o.evaluated_get(deps); m = e.data; n = len(m.polygons)
        if not n: continue
        assert len(m.vertices) == 4 * n
        co = np.empty(12 * n, 'f4'); m.vertices.foreach_get('co', co); co = co.reshape(-1, 3).astype(float); co = co @ np.array(o.matrix_world)[:3, :3].T + np.array(o.matrix_world)[:3, 3]
        v = np.empty(4 * n, 'i4'); m.loops.foreach_get('vertex_index', v); uv = np.empty(8 * n, 'f4'); m.attributes['UVMap'].data.foreach_get('vector', uv); uv = uv.reshape(-1, 2)
        tint = np.empty(12 * n, 'f4'); m.attributes['mc_tint'].data.foreach_get('vector', tint); alpha = np.empty(4 * n, 'f4'); m.attributes['mc_alpha'].data.foreach_get('value', alpha)
        mat = np.empty(n, 'i4'); m.polygons.foreach_get('material_index', mat); mats = [re.sub(r'\.\d{3}', '', x.name) if x else '' for x in m.materials]
        tex = np.array([NAMES.index({'world': 'world.png'}.get(x.split()[1], 'particles/' + x.split()[1] + '.png')) if x else -1 for x in mats]); see = np.array([x.endswith('see-through') for x in mats])
        first = v.reshape(n, 4); w = co[first]
        parts.append((np.concatenate([np.stack([w[..., 0], w[..., 2], -w[..., 1]], 2), uv.reshape(n, 4, 2) * (1, -1) + (0, 1)], 2), tint.reshape(-1, 3)[first[:, 0]], alpha[first[:, 0]], tex[mat], see[mat], np.full(n, o['replay189_particles'])))
    if not parts: return np.empty((0, 4, 5)), np.empty((0, 3)), np.empty(0), np.empty(0, int), np.empty(0, bool), np.empty(0, str)
    return tuple(np.concatenate(p) for p in zip(*parts))


def unstack():
    for o in objects(): v = o.data.attributes['stack'].data; v.foreach_set('value', np.zeros(len(v), 'i4')); o.data.update()


def compare(path, every, frame):
    unstack()
    worst = dict.fromkeys(('position', 'size', 'tilt in degrees', 'texture position', 'colour', 'opacity'), 0.0); quads = moments = missing = extra = wrong = 0; where = ''; types = set()
    for sample, cam, rot, q in reference(path + '.particles.gz', every):
        bpy.context.scene.frame_set(int(np.floor(frame(sample))), subframe=float(frame(sample) % 1))
        corner, tint, alpha, tex, _, kind = shown(); moments += 1
        on = np.ptp(corner[:, :, :3], 1).max(1) > 0; corner, tint, alpha, tex, kind = corner[on], tint[on], alpha[on], tex[on], kind[on]
        q = q[np.ptp(q['v'][:, :, :3], 1).max(1) > 0]; v = q['v'].astype(float); v[..., 3:] -= np.floor(v[..., 3:].min(1, keepdims=True) + 1e-7); v[..., :3] += cam
        extra += max(0, len(corner) - len(v)); missing += max(0, len(v) - len(corner)); quads += len(v)
        if not len(corner) or not len(v): continue
        byte = lambda x, s: (x.astype(np.int64) >> s & 255) / 255
        color = np.stack([byte(q['rgba'], 24 - 8 * i) * byte(q['light'], 16 - 8 * i) for i in range(3)], 1); op = byte(q['rgba'], 0)
        A = np.concatenate([corner.mean(1), tint, alpha[:, None], tex[:, None] * 9.], 1); B = np.concatenate([v.mean(1), color, op[:, None], q['tex'][:, None] * 9.], 1)
        # a square can start at any corner and run either way round
        turned = [np.roll(c, k, 1) for c in (corner, corner[:, ::-1]) for k in range(4)]; free = np.ones(len(A), bool); order = np.argsort(A[:, 0]); key = A[order, 0]
        for i in range(len(B)):
            near = order[np.searchsorted(key, B[i, 0] - .01):np.searchsorted(key, B[i, 0] + .01)]; near = near[free[near]]
            if not len(near): wrong += 1; continue
            flips = np.array([np.abs(t[near] - v[i]).max((1, 2)) for t in turned]); cost = flips.min(0) + np.abs(A[near] - B[i])[:, 3:].max(1)
            j = near[cost.argmin()]; free[j] = False; best = turned[flips[:, cost.argmin()].argmin()][j]; types.add(str(kind[j]))
            a, b = (g[:, :3] - g[:, :3].mean(0) for g in (best, v[i])); long = np.linalg.norm(b, axis=1).max()
            d = {'position': np.abs(best.mean(0) - v[i].mean(0))[:3].max(), 'size': abs(np.linalg.norm(a, axis=1).max() - long), 'tilt in degrees': np.degrees(np.linalg.norm(a - b, axis=1).max() / long),
                 'texture position': np.abs(best - v[i])[:, 3:].max(), 'colour': np.abs(tint[j] - color[i]).max(), 'opacity': abs(alpha[j] - op[i])}
            wrong += tex[j] != q['tex'][i]
            if d['position'] > worst['position']: where = f'{kind[j]}, moment {sample}, {np.linalg.norm(v[i].mean(0)[:3] - cam):.0f} blocks from the camera'
            worst = {k: max(worst[k], float(d[k])) for k in worst}
    ok = quads > 0 and not missing and not extra and not wrong and worst['position'] < 1e-4 and worst['size'] < 1e-4 and worst['tilt in degrees'] < 3 and worst['texture position'] < 1e-5 and worst['colour'] < 1e-5 and worst['opacity'] < 1e-5
    print('PASS' if ok else 'FAIL', os.path.basename(path), f'{moments} moments, {quads} squares of {len(types)} types; missing {missing}, too many {extra}, wrong {wrong}; largest differences', {k: float(f'{w:.2g}') for k, w in worst.items()}, '| position:', where, flush=True)
    return ok


def main():
    args = sys.argv[sys.argv.index('--') + 1:]; path = os.path.abspath(args[0]); every = int(args[1]) if len(args) > 1 else 1
    h, cam, remarks = load(path); s = bpy.context.scene; put('all', True); info = h.read_replay(path)['info']; print('remarks', remarks)
    start, last = cam.parent.animation_data.action.frame_range; step = (last - start) / (len(info['verticalFovDegrees']) - 1); print('frames', start, last, step, s.frame_end)
    ok = compare(path, every, lambda sample: start + sample * step)
    if len(args) > 2:
        blend = os.path.abspath(args[2]); bpy.ops.wm.save_as_mainfile(filepath=blend); bpy.ops.wm.read_homefile(use_empty=True); bpy.ops.wm.open_mainfile(filepath=blend)
        print(f'saved: {os.path.getsize(blend) / 1e6:.0f} MB'); ok &= compare(path, every, lambda sample: start + sample * step)
    print('SUMMARY', 'ALL PASSED' if ok else 'FAILED'); sys.exit(0 if ok else 2)


if __name__ == '__main__': main()
