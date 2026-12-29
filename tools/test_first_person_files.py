"""Damaged, newer and unusual first-person files, other frame rates, two replays in one scene:
blender --background --python-exit-code 3 --python tools/test_first_person_files.py -- a.replay b.replay workdir     (both with first-person camera, without arms and items)"""
import importlib.util, json, os, struct, sys, zipfile
import addon_utils, bpy
import numpy as np

a, b, work = map(os.path.abspath, sys.argv[sys.argv.index('--') + 1:]); os.makedirs(work, exist_ok=True); bad = []
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
spec = importlib.util.spec_from_file_location('h', os.path.join(here, 'blender', 'setup_replay_camera.py')); h = importlib.util.module_from_spec(spec); spec.loader.exec_module(h)


def check(name, ok, detail=''):
    print('PASS' if ok else 'FAIL', name, '|', detail, flush=True)
    if not ok: bad.append(name)


def empty(fps=60, base=1.0):
    bpy.ops.wm.read_homefile(use_empty=True); r = bpy.context.scene.render; r.fps, r.fps_base = fps, base
    addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)


def load(path, **options):
    remarks = []; bpy.ops.worldexport.import_replay(filepath=path); cam = h.setup(path, report=remarks.append, **options); return cam, remarks


def firsts(): return [o for o in bpy.context.scene.objects if o.name.startswith('First-Person')]


def poses(path):
    z = zipfile.ZipFile(path); return json.loads(z.read('first_person.json')), np.frombuffer(z.read('first_person.bin'), '>f8').reshape(-1, 8)


def edited(name, **changes):
    """copy of a with files replaced (bytes or function of the old bytes) or left out (None)"""
    out = os.path.join(work, name + '.replay'); changes = {k.replace('__', '.'): v for k, v in changes.items()}
    with zipfile.ZipFile(a) as i, zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as o:
        for n in i.namelist():
            d = i.read(n)
            if n in changes: d = changes[n](d) if callable(changes[n]) else changes[n]
            if d is not None: o.writestr(n, d)
    return out


def js(**k): return lambda d: json.dumps({**json.loads(d), **k}).encode()


def drop(key): return lambda d: json.dumps({k: v for k, v in json.loads(d).items() if k != key}).encode()


nan, inf = struct.pack('>d', float('nan')), struct.pack('>d', float('inf'))
damaged = dict(
    data_missing=dict(first_person__bin=None), json_missing=dict(first_person__json=None), data_cut=dict(first_person__bin=lambda d: d[:-64]),
    data_cut_inside_a_number=dict(first_person__bin=lambda d: d[:-3]), data_empty=dict(first_person__bin=b''), json_text=dict(first_person__json=b'no json'),
    json_list=dict(first_person__json=b'[]'), extras_list=dict(extras__json=b'[]'), extras_text=dict(extras__json=b'{'), no_player=dict(first_person__json=drop('player')),
    no_hide=dict(first_person__json=drop('hide')), no_steps=dict(first_person__json=js(betweenSteps=0)), steps_text=dict(first_person__json=js(betweenSteps='x')),
    infinite=dict(first_person__bin=lambda d: inf + d[8:]), fov_zero=dict(first_person__bin=lambda d: d[:56] + bytes(8) + d[64:]), fov_200=dict(first_person__bin=lambda d: d[:56] + struct.pack('>d', 200) + d[64:]),
    never_there=dict(first_person__bin=lambda d: nan * (len(d) // 8)),
    shadow_negative=dict(first_person__json=js(shadows={'X_shadow': [[0, -1]]})), shadow_text=dict(first_person__json=js(shadows={'X_shadow': 'dark'})), shadow_short=dict(first_person__json=js(shadows={'X_shadow': [[0]]})),
    turning_alone=dict(first_person__json=lambda d: drop('views')(js(turning={'X': {'y': 1}})(d))), views_alone=dict(first_person__json=lambda d: drop('turning')(js(views=[[0, 1, 2, 3, 4]])(d))),
    views_narrow=dict(first_person__json=js(turning={'X': {'y': 1}}, views=[[0, 1, 2]])), views_back=dict(first_person__json=js(turning={'X': {'y': 1}}, views=[[3, 1, 2, 3, 4], [0, 1, 2, 3, 4]])),
    views_nan=dict(first_person__json=js(turning={'X': {'y': 1}}, views=[[0, 1, float('nan'), 3, 4]])), turning_text=dict(first_person__json=js(turning={'X': {'y': 'z'}}, views=[[0, 1, 2, 3, 4]])))
empty(); bpy.ops.worldexport.import_replay(filepath=a); before = sorted(o.name for o in bpy.data.objects), len(bpy.data.materials), len(bpy.data.node_groups)
for name, change in damaged.items():
    try: h.setup(edited(name, **change), report=print); error = 'no error'
    except h.SetupError as e: error = 'SetupError: ' + str(e)
    except Exception as e: error = f'{type(e).__name__}: {e}'
    now = sorted(o.name for o in bpy.data.objects), len(bpy.data.materials), len(bpy.data.node_groups)
    check('damaged ' + name, error.startswith('SetupError') and now == before, error[:150] + ('' if now == before else ' | SCENE CHANGED'))
cam = h.setup(a, report=print); check('the good file still works after all those errors', cam.name == 'Minecraft Camera' and len(firsts()) == 1)

empty(); cam, remarks = load(edited('newer', extras__json=b'{"firstPerson":2,"other":7}'))
check('newer first-person version: the rest imports, with a remark', cam.name == 'Minecraft Camera' and not firsts() and len(remarks) == 1, remarks)
empty(); cam, remarks = load(edited('unknown_extra', extras__json=b'{"firstPerson":1,"somethingNew":1}')); check('unknown other section is ignored', len(firsts()) == 1 and not remarks, remarks)
empty(); cam, remarks = load(edited('gone', first_person__json=js(hide=['nobody']))); check('a body that is not in the scene', len(firsts()) == 1, remarks)
empty(); cam, remarks = load(a, first=False); check('option off: no camera, no group, no driver', not firsts() and not remarks and not [g for g in bpy.data.node_groups if 'irst' in g.name] and not h._pair(bpy.context.scene), remarks)

for fps, base in ((30, 1.0), (24, 1.001), (60, 1.0), (120, 1.0)):
    empty(fps, base); cam, remarks = load(a); info, rows = poses(a); s = bpy.context.scene; first = firsts()[0]; h.switch_camera(s, first); per = fps / base / (info['samplesPerSecond'] * info['betweenSteps'])
    start = first.animation_data.action.frame_range[0]; worst = 0; k = 0
    for i in range(0, len(rows), 37):
        if np.isnan(rows[i, 0]): continue
        f = start + i * per; s.frame_set(int(f + 1e-4), subframe=min(0.99999, max(0, f - int(f + 1e-4)))); g = bpy.context.evaluated_depsgraph_get(); p = first.evaluated_get(g).matrix_world.translation
        worst = max(worst, float(np.abs(np.array(p) - rows[i, [0, 2, 1]] * [1, -1, 1]).max())); k += 1
    check(f'{fps / base:.2f} frames per second: the right moment at the right frame', worst < 2e-3 and k > 5, f'{k} poses, worst {worst:.1e} blocks (between two frames the frame number is only 32 bit)')

empty(); cam1, _ = load(a); f1 = firsts()[0]; cam2, r2 = load(b); f2 = next(o for o in firsts() if o != f1); s = bpy.context.scene
def shown(path):
    g = bpy.context.evaluated_depsgraph_get(); names = poses(path)[0]['hide']; coll = {a: cam1, b: cam2}[path].users_collection[0]
    return sum(len(m.evaluated_get(g).data.polygons) for o in coll.objects if o.name.rsplit('.', 1)[0] in names or o.name in names for m in o.children_recursive if m.type == 'MESH' and not m.hide_viewport)  # variants not in use are not evaluated
numbers = [f1.get('replay189_first_person'), f2.get('replay189_first_person')]; check('two replays: each has its own first-person camera', None not in numbers and numbers[0] != numbers[1], numbers)
s.frame_set(60); got = {}
for n, c in (('third a', cam1), ('first a', f1), ('third b', cam2), ('first b', f2)): h.switch_camera(s, c); bpy.context.view_layer.update(); got[n] = shown(a), shown(b)
full = got['third a']; check('two replays: each camera hides only its own body', full == got['third b'] and got['first a'] == (0, full[1]) and got['first b'] == (full[0], 0) and min(full) > 0, got)
print('SUMMARY', 'ALL PASSED' if not bad else bad); sys.exit(3 if bad else 0)
