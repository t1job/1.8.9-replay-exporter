"""Particle options and switches, single particles, frame rates, retiming, two replays, damaged files.
blender --background --python-exit-code 3 --python tools/test_particle_controls.py -- all_types.replay with_first_person.replay other.replay wide.replay workdir"""
import json, os, struct, sys, zipfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bpy
import numpy as np
import test_particles as T
from check_particles import load as table

a, pov, other, wide, work = map(os.path.abspath, sys.argv[sys.argv.index('--') + 1:]); os.makedirs(work, exist_ok=True); bad = []


def check(name, ok, detail=''):
    print('PASS' if ok else 'FAIL', name, '|', str(detail)[:300], flush=True)
    if not ok: bad.append(name)


def at(frame): bpy.context.scene.frame_set(int(np.floor(frame)), subframe=float(frame % 1)); return T.shown()
def center(x): return x[0][:, :, :3].mean(1)
def socket(o, name): return getattr(o.modifiers[0].properties.inputs, next(i.identifier for i in o.modifiers[0].node_group.interface.items_tree if i.item_type == 'SOCKET' and i.in_out == 'INPUT' and i.name == name))


def expected(path, step, bit=None, part=0.0):
    """places at a step of the file, straight from the tables"""
    o, s, p, r, start = table(path); on = (p['first'] <= step) & (step < p['first'] + p['rows']) & ((p['near'] & bit > 0) if bit else True)
    row = start[on] + step - p['first'][on]; nxt = np.where(step + 1 < (p['first'] + p['rows'])[on], row + 1, row); seen = r['size'][row] > 0
    get = lambda i: np.stack([r[k][i] for k in 'xyz'], 1).astype(float); both = (r['size'][row] > 0) & (r['size'][nxt] > 0)
    return (get(row) + (get(nxt) - get(row)) * part * both[:, None])[seen]


def same(x, want, limit=1e-4):
    have = center(x)[np.ptp(x[0][:, :, :3], 1).max(1) > 0]
    if len(have) != len(want): return f'{len(have)} instead of {len(want)}'
    far = max((np.abs(want[i:i + 500, None] - have[None]).max(2).min(1).max() for i in range(0, len(want), 500)), default=0)
    return True if far < limit else f'{far:.4f} blocks away'


# ---- switches ----
h, cam, remarks = T.load(a); s = bpy.context.scene; objs = T.objects(); info = table(a)[0]
check('one object per type in its own collection', len(objs) == len({o['replay189_particles'] for o in objs}) and all(o.users_collection[0].name == 'Particles' for o in objs) and not remarks, f'{len(objs)} objects, {len(s.objects)} in the scene, {remarks}')
full = at(300); check('as in the file', same(full, expected(a, 300)) is True, f'{len(full[0])} particles')
T.put('show', False); check('all off', len(at(300)[0]) == 0); T.put('show', True); check('all on again', len(at(300)[0]) == len(full[0]))
o = next(o for o in objs if len(o.data.vertices) and (full[5] == o['replay189_particles']).sum() > 1); kind = o['replay189_particles']; n = (full[5] == kind).sum()
socket(o, 'Show').value = False; o.update_tag(); x = at(300); check('one type off', len(x[0]) == len(full[0]) - n and kind not in x[5], f'{kind}: {n} fewer'); socket(o, 'Show').value = True
socket(o, 'Size').value = 2; socket(o, 'Opacity').value = .5; o.update_tag(); x = at(300); m = x[5] == kind; f = full[5] == kind
size = lambda x, m: np.ptp(x[0][m][:, :, :3], 1).max(1).sum()
check('size and opacity of one type', abs(size(x, m) / size(full, f) - 2) < 1e-3 and np.allclose(x[2][m], full[2][f] * .5) and x[4][m].all() and np.allclose(x[2][~m], full[2][~f]), kind)
socket(o, 'Size').value = 1; socket(o, 'Opacity').value = 1; o.update_tag(); T.put('opacity', .25); x = at(300); check('opacity of all', np.allclose(x[2], full[2] * .25) and x[4].all()); T.put('opacity', 1.0)
o.hide_render = True; check("Blender's own switches stay free", o.modifiers[0].show_render and not o.animation_data)

# ---- single particles ----
at(300); r = bpy.ops.replay189.edit_particles if hasattr(bpy.types, 'REPLAY189_OT_edit_particles') else None
if not r: [bpy.utils.register_class(c) for c in h.CLASSES]
bpy.ops.replay189.edit_particles(name=o.name); check('edit mode offers the particles of this frame', bpy.context.mode == 'EDIT_MESH')
bpy.ops.object.mode_set(mode='OBJECT'); hide = np.empty(len(o.data.vertices), bool); o.data.vertices.foreach_get('hide', hide); check('and hides the others', (~hide).sum() == n, f'{(~hide).sum()} of {len(hide)}')
bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.mesh.select_all(action='SELECT'); bpy.ops.transform.translate(value=(0, 0, 3)); bpy.ops.object.mode_set(mode='OBJECT')
x = at(300); m = x[5] == kind; d = np.sort(center(x)[m][:, 1]) - np.sort(center(full)[f][:, 1]); y = at(306); check('moving the points moves the particles', np.allclose(d, 3, atol=1e-4), d[:3])
bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.mesh.delete(type='VERT'); bpy.ops.object.mode_set(mode='OBJECT'); x = at(300); check('deleting them removes the particles', kind not in x[5] and len(x[0]) == len(full[0]) - n and len(o.data.vertices) == len(hide) - n)
o2 = next(q for q in objs if q != o and (full[5] == q['replay189_particles']).sum() > 1); k2 = o2['replay189_particles']; m2 = o2.data
m2.attributes['delay'].data.foreach_set('value', np.full(len(m2.vertices), .5, 'f4')); m2.update(); o2.update_tag(); x, y = at(330), full; check('a delay of half a second', np.allclose(center(x)[x[5] == k2], center(y)[y[5] == k2], atol=1e-3), k2)
s.objects['Particles'].location.z = 5; x = at(300); m = x[5] != k2; check('moving the Empty moves everything', abs(center(x)[m][:, 1].mean() - center(full)[(full[5] != k2) & ~f][:, 1].mean() - 5) < 1e-3)

# ---- particles made at exactly the same place: a small order in depth, the last one in front, for their first game tick only ----
h, cam, _ = T.load(a); s = bpy.context.scene; o = T.objects()[[q['replay189_particles'] for q in T.objects()].index('fireworksSpark')]; get = lambda k: np.array([d.value for d in o.data.attributes[k].data])
first, stack, places = get('first'), get('stack'), np.array([v.co for v in o.data.vertices]); born = first[stack.argmax()]; pile = np.flatnonzero((first == born) & (np.abs(places - places[stack.argmax()]).max(1) == 0))
check('counted in the order of the file', (np.diff(pile) > 0).all() and (stack[pile] == np.arange(len(pile))).all() and len(pile) > 100, f'{len(pile)} at one place'); piled = {}
for later in (0, 2, 3):
    x = at(born + later); T.unstack(); y = at(born + later); m = x[5] == 'fireworksSpark'; gap = center(x) - center(y); eyes = np.array(cam.matrix_world.translation)[[0, 2, 1]] * (1, 1, -1); far = np.linalg.norm(center(y) - eyes, axis=1); share = np.linalg.norm(gap, axis=1) / far
    piled[later] = (share.max(), (gap * (eyes - center(y))).sum(1).min() > -1e-3, (share > 1e-6).sum()); v = o.data.attributes['stack'].data; v.foreach_set('value', stack.astype('i4')); o.data.update()
check('towards the camera, at most 3e-5 of the distance each', 0 < piled[0][0] <= stack.max() * 3.1e-5 and piled[0][1] and piled[2][2] > 0, piled); check('gone after one game tick', piled[3][0] < 1e-6)

# ---- any camera: squares face it, stay upright when it is rolled, and straight up or down is no special case ----
from mathutils import Euler
view = bpy.data.objects.new('Test camera', bpy.data.cameras.new('Test camera')); s.collection.objects.link(view); view.location = (8, 29, 75); s.camera = view; before = center(at(300)); worst = {}
for name, turn in dict(level=(90, 0, 40), rolled=(90, 35, 40), upside_down=(70, 180, 10), down=(0, 0, 25), up=(180, 0, 25), nearly_down=(.05, 0, 25), oblique=(50, 20, -130)).items():
    view.rotation_mode = 'XYZ'; view.rotation_euler = Euler([np.radians(turn[0]), 0, np.radians(turn[2])]); bpy.context.view_layer.update()
    view.matrix_world = view.matrix_world @ Euler((0, 0, np.radians(turn[1]))).to_matrix().to_4x4(); bpy.context.view_layer.update(); x = at(300); m = x[5] != 'footstep'; m &= np.ptp(x[0][:, :, :3], 1).max(1) > 0; q = x[0][m][:, :, :3]
    a1, a2 = q[:, 1] - q[:, 0], q[:, 2] - q[:, 1]; normal = np.cross(a1, a2); normal /= np.linalg.norm(normal, axis=1)[:, None]; z = np.array(view.matrix_world)[:3, 2][[0, 2, 1]] * (1, 1, -1)
    faces = np.abs(normal @ z).min(); flat = min(np.abs(a1[:, 1]).max(), np.abs(a2[:, 1]).max()); square = np.abs(np.linalg.norm(a1, axis=1) / np.linalg.norm(a2, axis=1) - 1).max(); worst[name] = round(float(faces), 6), round(float(flat), 6), round(float(square), 5)
    check(f'camera {name}', faces > .99999 and flat < 1e-3 and square < 1e-3 and len(q) > 100 and np.abs(center(x) - before).max() < .02, f'{len(q)} squares; facing, tilt of the horizontal side, not square: {worst[name]}')
s.camera = cam; bpy.data.objects.remove(view)

# ---- choosing at import ----
h, cam, _ = T.load(a, dust=('COMBAT', 'FIRE')); got = {o['replay189_particles'] for o in T.objects()}; o, *_ , p = (*table(a)[:1], table(a)[2]); want = {t['name'] for i, t in enumerate(o['types']) if h.KINDS[t['name']][0] in ('COMBAT', 'FIRE') and (p['type'] == i).any()}
x = at(300); check('chosen groups only', got == want and set(x[5]) <= want, sorted(got)); keep = np.isin(full[5], list(want)); check('they are unchanged', np.allclose(np.sort(center(x), 0), np.sort(center(full)[keep], 0)), len(x[0]))
h, cam, _ = T.load(a, dust=()); check('none chosen', not T.objects() and 'Particles' not in bpy.data.collections and 'Particle Tracks' not in bpy.data.objects)
check('every type of the game has a group and a name', all(t['name'] in h.KINDS for t in o['types']) and {g for g, _ in h.KINDS.values()} == set(h.GROUPS))
h, cam, _ = T.load(a, look=False); x = at(300); check('without the Minecraft look', len(x[0]) == len(full[0]) and all(any(n.type == 'BSDF_PRINCIPLED' for n in m.node_tree.nodes) for m in bpy.data.materials if m.name.startswith('Particle ')))

# ---- which camera shows which ----
h, cam, _ = T.load(pov); s = bpy.context.scene; f = table(pov); near = f[2]['near']; eye = next(o for o in s.objects if h.FIRST in o); per = 60 // f[0]['samplesPerSecond'] // f[0]['betweenSteps']  # frames per step
for name, c, bit in (('third', cam, 1), ('first', eye, 2)):
    good = []
    for t in (120, 300, 501):
        s.camera = c; at(t); [g.update_tag() for g in bpy.data.node_groups if h.FIRST in g]; good.append(same(at(t), expected(pov, t // per, bit)))
    check(f'{name} person shows what the game shows there', all(g is True for g in good), good)
T.put('all', True); check('"Distant ones too" shows all', same(at(300), expected(pov, 300 // per)) is True, f'near: {np.bincount(near)}')
h, cam, _ = T.load(wide); root = bpy.context.scene.objects['Particles']; check('a 64-block file shows all from the start', root['all'] and same(at(300), expected(wide, 300)) is True)
T.put('all', False); check('and can show only what the game shows', same(at(300), expected(wide, 300, 1)) is True)

# ---- frame rates: same particles at the same time ----
for fps, base in ((60, 1), (30, 1), (24, 1.001), (25, 1), (120, 1)):
    h, cam, remarks = T.load(a, fps, base); good = []; rate = info['samplesPerSecond'] * info['betweenSteps']; start = cam.parent.animation_data.action.frame_range[0]
    for frame in (41, 97, 203):
        t = (frame - start) * base / fps * rate; k = int(np.floor(t + .01)); part = t - k if t - k > .01 else 0; good.append(same(at(frame), expected(a, k, None, part), 2e-3))
    check(f'{fps / base:.3f} frames per second', all(g is True for g in good) and not remarks, good)
h, cam, _ = T.load(a); s = bpy.context.scene; mid = at(300); eye = cam.matrix_world.copy(); s.render.frame_map_old, s.render.frame_map_new = 100, 50; x = at(150)
check('after a new frame rate with time remapping, still together with the camera', same(x, expected(a, 300)) is True and np.allclose(cam.matrix_world, eye, atol=1e-5)); s.render.frame_map_new = 100
for act in bpy.data.actions:
    for c in act.layers[0].strips[0].channelbags[0].fcurves:
        co = np.empty(2 * len(c.keyframe_points), 'f4'); c.keyframe_points.foreach_get('co', co); co[::2] *= .4; c.keyframe_points.foreach_set('co', co); c.update()
x = at(120); check('after scaling all keyframes from 60 to 24, still together with the camera', same(x, expected(a, 300), 2e-3) is True and np.allclose(cam.matrix_world, eye, atol=1e-3))

# ---- two replays in one scene, once more the first ----
h, cam, _ = T.load(a); n1 = len(T.objects()); T.add(other); s = bpy.context.scene; roots = [o for o in s.objects if o.type == 'EMPTY' and h.PARTICLES in o]
check('two replays, each with its own particles', len(roots) == 2 and len(h._dust(roots[0])) == n1 and len({o.modifiers[0].node_group.name for r in roots for o in h._dust(r)}) == 2, [len(h._dust(r)) for r in roots])
x = at(300); check('both are shown', len(x[0]) == len(expected(a, 300)) + len(expected(other, 300, 1)), len(x[0]))

# ---- damaged files ----
def edited(name, **changes):
    out = os.path.join(work, name + '.replay'); changes = {k.replace('__', '/').replace('_json', '.json').replace('_bin', '.bin').replace('_png', '.png'): v for k, v in changes.items()}
    with zipfile.ZipFile(other) as i, zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as o:
        for n in i.namelist():
            d = i.read(n)
            if n in changes: d = changes[n](d) if callable(changes[n]) else changes[n]
            if d is not None: o.writestr(n, d)
    return out


js = lambda **k: lambda d: json.dumps({**json.loads(d), **k}).encode()
drop = lambda key: lambda d: json.dumps({k: v for k, v in json.loads(d).items() if k != key}).encode()
o = table(other)[0]; S, P, R = (o[k] for k in ('sprites', 'particles', 'rows'))


def cell(tab, column, value, index=0):
    """one number of the tables replaced"""
    def f(d):
        count = (S, P, R)[tab]; base = (0, 20 * S, 20 * S + 36 * P)[tab] + 4 * count * column; d = bytearray(d)
        for i, b in enumerate(value): d[base + i * count + index] = b
        return bytes(d)
    return f


i4, f4 = (lambda v: struct.pack('>i', v)), (lambda v: struct.pack('>f', v))
damaged = dict(data_missing=dict(particles_bin=None), json_missing=dict(particles_json=None), cut=dict(particles_bin=lambda d: d[:-64]), cut_inside=dict(particles_bin=lambda d: d[:-3]), longer=dict(particles_bin=lambda d: d + bytes(4)),
               empty=dict(particles_bin=b''), json_text=dict(particles_json=b'no json'), json_list=dict(particles_json=b'[]'), extras_list=dict(extras_json=b'[]'), no_types=dict(particles_json=drop('types')), no_distance=dict(particles_json=drop('distance')),
               no_picture=dict(particles__particles_png=None), broken_picture=dict(particles__particles_png=b'no picture'), no_steps=dict(particles_json=js(betweenSteps=0)), text=dict(particles_json=js(rows='x')), negative=dict(particles_json=js(rows=-1)),
               few_types=dict(particles_json=js(types=[])), sprite_picture=dict(particles_bin=cell(0, 0, i4(9))), sprite_place=dict(particles_bin=cell(0, 1, f4(7))), type=dict(particles_bin=cell(1, 0, i4(99))), first=dict(particles_bin=cell(1, 1, i4(-5))),
               rows=dict(particles_bin=cell(1, 2, i4(1 << 30))), near=dict(particles_bin=cell(1, 5, i4(8))), place_nan=dict(particles_bin=cell(2, 0, f4(float('nan')), R // 2)), size_infinite=dict(particles_bin=cell(2, 3, f4(float('inf')))),
               size_negative=dict(particles_bin=cell(2, 3, f4(-1))), sprite=dict(particles_bin=cell(2, 6, i4(S))))
bpy.ops.wm.read_homefile(use_empty=True); bpy.ops.worldexport.import_replay(filepath=other); count = lambda: tuple(len(getattr(bpy.data, k)) for k in ('objects', 'meshes', 'materials', 'node_groups', 'images', 'actions', 'collections')); before = count()
for name, change in damaged.items():
    try: h.setup(edited(name, **change), report=print); error = 'no error'
    except h.SetupError as e: error = 'SetupError: ' + str(e)
    except Exception as e: error = f'{type(e).__name__}: {e}'
    check('damaged ' + name, error.startswith('SetupError') and count() == before, error[:160] + ('' if count() == before else ' | SCENE CHANGED'))
h.setup(other, report=print); check('the good file still works after all those errors', len(T.objects()) > 0)
bpy.ops.wm.read_homefile(use_empty=True); h, cam, remarks = T.add(edited('newer', extras_json=b'{"particles":2}')); check('newer particles: the rest imports, with a remark', cam and not T.objects() and len(remarks) == 1, remarks)
print('SUMMARY', 'ALL PASSED' if not bad else f'{len(bad)} FAILED: {bad}'); sys.exit(2 if bad else 0)
