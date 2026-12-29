"""Shadows and things that turn to the viewer, first-person camera against an export whose own camera spectated the same player at the same moments:
blender --background --python-exit-code 3 --python tools/test_first_person_look.py -- first.replay spectating.replay [...]"""
import importlib.util, json, os, re, sys, zipfile
import addon_utils, bpy
import numpy as np

args = [os.path.abspath(a) for a in sys.argv[sys.argv.index('--') + 1:]]; bad = []
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
spec = importlib.util.spec_from_file_location('h', os.path.join(here, 'blender', 'setup_replay_camera.py')); h = importlib.util.module_from_spec(spec); spec.loader.exec_module(h)


def check(name, ok, detail=''):
    print('PASS' if ok else 'FAIL', name, '|', detail, flush=True)
    if not ok: bad.append(name)


def load(path):
    bpy.ops.wm.read_homefile(use_empty=True); bpy.context.scene.render.fps = 60
    addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)
    bpy.ops.worldexport.import_replay(filepath=path); h.setup(path, report=lambda t: print('remark', t)); return bpy.context.scene


def state(scene, names, shadows, frames, prop):
    """what is drawn at these frames: vertices of the flat things in the world, strength of every shadow"""
    objects = {n: [o for r in scene.objects if re.sub(r'\.\d{3}$', '', r.name) == n and r.type != 'MESH' for o in r.children_recursive if o.type == 'MESH'] for n in {*names, *shadows}}
    out = {}
    for f in frames:
        scene.frame_set(f); g = bpy.context.evaluated_depsgraph_get()
        for n in names:
            for o in objects[n]:
                e = o.evaluated_get(g)
                if e.hide_render: continue
                v = np.empty(len(e.data.vertices) * 3); e.data.vertices.foreach_get('co', v); m = np.array(e.matrix_world); out[f, n] = v.reshape(-1, 3) @ m[:3, :3].T  # around the entity: the two exports can have different origins
        for n in shadows:
            for o in objects.get(n, ()):
                if not o.hide_render: out[f, n] = float(o.get(prop, 0))
    return out


for first, other in zip(args[::2], args[1::2]):
    name = os.path.basename(first)[:-7]; z = zipfile.ZipFile(first); info = json.loads(z.read('first_person.json')); own = set(info['hide'])
    turning = [n for n in info.get('turning', {}) if n not in own]; shadows = [n for n in info['shadows'] if n not in own]
    s = load(first); frames = list(range(s.frame_start, s.frame_end, max(3, (s.frame_end - s.frame_start) // 100 // 3 * 3)))
    camera = next(o for o in s.objects if h.FIRST in o); before = state(s, turning, [], frames, ''); h.switch_camera(s, camera)
    mine = state(s, turning, shadows, frames, 'mc_shadow_first'); s = load(other); ref = state(s, turning, shadows, frames, 'mc_shadow')
    flat = [k for k in mine if k[1] in turning]; off = [np.abs(mine[k] - ref[k]).max() for k in flat if k in ref and mine[k].shape == ref[k].shape]; was = [np.abs(before[k] - ref[k]).max() for k in flat if k in ref and mine[k].shape == ref[k].shape]
    if turning: check(f'{name}: flat things as in the spectating camera', len(off) == len(flat) and max(off) < 2e-3, f'{len(turning)} things, {len(flat)} poses, worst {max(off):.6f} blocks; without turning {max(was):.3f}')
    dark = [k for k in {**mine, **ref} if k[1] in shadows]; off = {k: abs(mine.get(k, 0) - ref.get(k, 0)) for k in dark}; worst = max(off, key=off.get)
    check(f'{name}: shadows as in the spectating camera', off[worst] < 0.006 and any(mine.get(k, 0) > .05 for k in dark), f'{len(shadows)} shadows, {len(dark)} values, worst {off[worst]:.4f} at {worst}, visible {sum(mine.get(k, 0) > .05 for k in dark)}')
print('ALL PASSED' if not bad else f'{len(bad)} FAILED: {bad}')
sys.exit(1 if bad else 0)
