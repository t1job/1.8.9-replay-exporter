"""The first-person camera in Blender. Two runs, the second without the helper:

blender --background --python-exit-code 3 --python tools/test_first_person.py -- make  file.replay workdir [frame,frame,...]
blender --background --python-exit-code 3 --python tools/test_first_person.py -- reopen file.replay workdir
make: import, compare every pose with the file, compare the scene with one set up without the first-person camera, switch,
cut, render, save. reopen: open the saved project without the helper and check poses, switching, cuts and pictures again.
Needs BLENDER_USER_RESOURCES to point at a profile with the official add-on.
"""
import importlib.util, json, math, os, sys, zipfile
import addon_utils, bpy
import numpy as np
from mathutils import Matrix, Quaternion, Vector

part, path, work, *more = sys.argv[sys.argv.index('--') + 1:]; os.makedirs(work, exist_ok=True)
name = os.path.splitext(os.path.basename(path))[0]; blend = os.path.join(work, name + '.blend')
z = zipfile.ZipFile(path); info = json.loads(z.read('first_person.json')); rows = np.frombuffer(z.read('first_person.bin'), '>f8').reshape(-1, 8).astype(float)
STEPS = info['betweenSteps']; bad = []


def check(what, ok, detail=''):
    print('PASS' if ok else 'FAIL', what, '|', detail, flush=True)
    if not ok: bad.append(what)


def fresh():
    bpy.ops.wm.read_homefile(use_empty=True); bpy.context.scene.render.fps, bpy.context.scene.render.fps_base = 60, 1
    addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)


def scene_state(skip=()):
    """Everything that can move, hide or colour an object: transforms, parents, every keyframe, modifiers, materials, lens."""
    res = {}
    for o in bpy.context.scene.objects:
        if o.name in skip or skip and o.name.startswith(('First-Person', 'Held ')): continue
        keys = []
        for d in (o, o.data):
            a = getattr(d, 'animation_data', None)
            if a and a.action:
                for c in a.action.layers[0].strips[0].channelbag(a.action_slot).fcurves:
                    if c.data_path == '["mc_shadow_first"]': continue  # how strong the shadow is in first person; the pictures below show that nothing else uses it
                    co = np.empty(len(c.keyframe_points) * 2, np.float32); c.keyframe_points.foreach_get('co', co)
                    keys.append((c.data_path, c.array_index, co.tobytes(), tuple({p.interpolation for p in c.keyframe_points})))
        res[o.name] = (o.type, o.parent and o.parent.name, tuple(map(tuple, o.matrix_basis)), o.hide_render, o.hide_viewport, tuple(keys),
                       tuple(m.type for m in o.modifiers if m.name not in ('Hidden in first person', 'Turned to the viewer in first person')), tuple(s.material and s.material.name for s in o.material_slots),
                       o.type == 'CAMERA' and (o.data.lens, o.data.sensor_fit, o.data.clip_start, o.data.clip_end))
    s = bpy.context.scene; others = [m for m in bpy.data.materials if not m.name.startswith('Hand ')]
    return res, (s.camera.name, s.frame_start, s.frame_end, s.render.fps, s.view_settings.view_transform, len(others), len({n.image.name for m in others if m.node_tree for n in m.node_tree.nodes if n.type == 'TEX_IMAGE' and n.image}))


def turned(p, q):
    d = p[:, :1] * q[:, 1:] - q[:, :1] * p[:, 1:] - np.cross(p[:, 1:], q[:, 1:])
    return np.degrees(2 * np.arcsin(np.clip(np.linalg.norm(d, axis=1), 0, 1)))


def poses(first, third, tag):
    """Compares what Blender evaluates on (nearly) every frame with the file; the conversion here is independent of the helper."""
    s = bpy.context.scene; away = np.isnan(rows[:, 0]); all_steps = [i for i in range(len(rows)) if not away[i]]
    use = all_steps[::max(1, len(all_steps) // 900)]
    got, want = [], []; third_before = []
    for i in use:
        s.frame_set(s.frame_start + i); m = first.matrix_world; g = bpy.context.evaluated_depsgraph_get()
        r = rows[i]; got.append([*m.translation, *m.to_quaternion(), math.degrees(first.evaluated_get(g).data.angle_y)])
        # C is the quarter turn from y up to z up. The file holds view * C; a Blender camera needs C * view = C * file * C^-1.
        q = Quaternion((1, 0, 0), math.pi / 2) @ Quaternion(r[3:7]) @ Quaternion((1, 0, 0), -math.pi / 2)
        want.append([r[0], -r[2], r[1], *q, r[7]])
    got, want = np.array(got), np.array(want); n = lambda a: a / np.linalg.norm(a, axis=1, keepdims=True)
    q = n(want[:, 3:7])
    def tilt(a):
        w, x, y, zz = n(a).T; return np.degrees(np.arcsin(np.clip(2 * (x * zz - w * y), -1, 1)))  # height of the camera's right side
    e = np.linalg.norm(got[:, :3] - want[:, :3], axis=1).max(), turned(n(got[:, 3:7]), n(q)).max(), np.abs(tilt(got[:, 3:7]) - tilt(q)).max(), np.abs(got[:, 7] - want[:, 7]).max()
    check(f'{tag}: camera poses in Blender', e[0] < 1e-5 and e[1] < 1e-4 and e[2] < 1e-4 and e[3] < 1e-4,
          f'{len(use)} of {len(rows)} poses: position {e[0]:.1e} blocks (coordinates up to {np.abs(want[:, :3]).max():.0f}), rotation {e[1]:.1e}, roll {e[2]:.1e} (up to {np.abs(tilt(q)).max():.1f}), field of view {e[3]:.1e} degrees')
    if away.any() and not away.all():
        i = int(np.flatnonzero(away)[0]); s.frame_set(s.frame_start + i); near = rows[i - 1] if i else rows[np.flatnonzero(~away)[0]]
        check(f'{tag}: waits while the player is away', (first.matrix_world.translation - Vector((near[0], -near[2], near[1]))).length < 1e-4, f'{int(away.sum())} poses')


def own(faces=True):
    """Visible faces of the player's own body and shadow, and of everybody else, as the view layer shows them."""
    g = bpy.context.evaluated_depsgraph_get(); mine = others = 0
    for o in bpy.context.scene.objects:
        if o.type == 'MESH' and not o.hide_render:
            n = len(o.evaluated_get(g).data.polygons)
            root = o
            while root.parent: root = root.parent
            if root.name in info['hide']: mine += n
            elif root.type == 'ARMATURE': others += n
    return mine, others


def picture(tag, frame=None, engine='CYCLES'):
    s = bpy.context.scene
    if frame is not None: s.frame_set(frame)
    s.render.engine = engine; s.render.resolution_x, s.render.resolution_y, s.render.resolution_percentage = 854, 480, 100
    s.cycles.samples, s.cycles.seed, s.cycles.device = 4, 0, 'CPU'
    p = s.render.filepath = os.path.join(work, f'{name}_{tag}.png'); bpy.ops.render.render(write_still=True)
    return load(p)


def load(p):
    im = bpy.data.images.load(p); px = np.empty(len(im.pixels), np.float32); im.pixels.foreach_get(px); bpy.data.images.remove(im); return px


same = lambda a, b: (np.abs(a - b) * 255 > 2).mean()


def body_frame(third):
    """A frame where the body is drawn, so that hiding it can be seen."""
    s = bpy.context.scene
    for f in range(s.frame_start, s.frame_end + 1, max(1, (s.frame_end - s.frame_start) // 12)):
        s.frame_set(f); g = bpy.context.evaluated_depsgraph_get()
        if own()[0] and not np.isnan(rows[f - s.frame_start, 0]): return f
    raise SystemExit('no frame shows the body')


if part == 'make':
    spec = importlib.util.spec_from_file_location('h', os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), 'blender', 'setup_replay_camera.py'))
    h = importlib.util.module_from_spec(spec); spec.loader.exec_module(h); h.register()
    fresh(); bpy.ops.worldexport.import_replay(filepath=path); h.setup(path, first=False); plain, settings = scene_state()
    s = bpy.context.scene; at = [(e, s.frame_start + (s.frame_end - s.frame_start) * k // 4) for e in ('CYCLES', 'BLENDER_EEVEE') for k in (1, 2, 3)]; without = [picture('without', f, e) for e, f in at]
    check('without the option there is no second camera', not any(h.FIRST in o for o in bpy.context.scene.objects) and not h._pair(bpy.context.scene))
    fresh(); bpy.ops.worldexport.import_replay(filepath=path); third = h.setup(path); s = bpy.context.scene
    first = next(o for o in s.objects if h.FIRST in o); both, settings2 = scene_state(skip={first.name})
    differ = [n for n in plain.keys() | both.keys() if plain.get(n) != both.get(n)]
    check('everything else in the scene is the same as without it', not differ and settings == settings2 and s.camera == third, f'{len(plain)} objects, {sum(len(v[5]) for v in plain.values())} curves, differ: {differ[:3]}')
    off = [same(picture('with', f, e), p) for (e, f), p in zip(at, without)]; check('the pictures of the other camera are the same as without it', max(off) == 0, f'{len(off)} pictures, {100 * max(off):.4f} % of values differ'); s.frame_set(s.frame_start)
    check('belongs to the chosen player', first['player'] == info['player'] and info['hide'] and all(n in s.objects for n in info['hide']), (info['player'], info['hide']))
    poses(first, third, 'new')
    f = body_frame(third); s.frame_set(f); a = own(); state = scene_state(skip={first.name})
    results = [('third', a, a)]
    for to_first in (True, False, True, False):
        bpy.ops.replay189.switch_camera(first=to_first); results.append((('third', 'first')[to_first], own(), a))
        check(f'switch to {results[-1][0]} person', s.camera == (first if to_first else third) and own() == ((0 if to_first else a[0]), a[1]), f'own faces {own()[0]}, others {own()[1]}')
    check('switching back leaves the third-person scene as it was', scene_state(skip={first.name}) == state)
    s.camera = first; bpy.context.view_layer.update(); bpy.context.view_layer.update()
    check('choosing the camera in the scene settings works too', own()[0] == 0); s.camera = third; bpy.context.view_layer.update(); bpy.context.view_layer.update()
    check('... and back', own() == a)
    for engine in ('CYCLES', 'BLENDER_EEVEE'):
        h.switch_camera(s, third); p3 = picture(f'third_{engine}', f, engine); h.switch_camera(s, first); p1 = picture(f'first_{engine}', f, engine)
        # the same picture with the body really taken away
        parts = [o for n in info['hide'] for o in s.objects[n].children_recursive if o.type == 'MESH']; coll = [(o, list(o.users_collection)) for o in parts]
        for o, cs in coll:
            for c in cs: c.objects.unlink(o)
        gone = picture(f'gone_{engine}', f, engine)
        for o, cs in coll:
            for c in cs: c.objects.link(o)
        mods = [m for o in parts for m in o.modifiers if m.name == 'Hidden in first person']
        for m in mods: m.show_render = False
        withbody = picture(f'body_{engine}', f, engine)
        for m in mods: m.show_render = True
        check(f'{engine}: own body is not in the first-person picture', same(p1, gone) < 1e-4, f'{100 * same(p1, gone):.3f} % differ from a scene without the body; with the body shown {100 * same(withbody, gone):.1f} % would')
        check(f'{engine}: the two cameras show different pictures', same(p3, p1) > 0.05, f'{100 * same(p3, p1):.0f} % differ')
    h.switch_camera(s, third)
    for frame, to in ((f + 10, True), (f + 20, False)):
        s.frame_set(frame); bpy.ops.replay189.switch_camera(first=to, cut=True)
    marks = [(m.frame, m.camera.name) for m in sorted(s.timeline_markers, key=lambda m: m.frame)]
    check('two cuts make three shots', marks == ([(s.frame_start, third.name)] if f + 10 > s.frame_start else []) + [(f + 10, first.name), (f + 20, third.name)], marks)
    json.dump({'f': f, 'faces': a}, open(os.path.join(work, name + '.json'), 'w'))
    s.frame_set(f); s.render.engine = 'CYCLES'
    for i in [int(v) for v in more[0].split(',')] if more else ():  # pictures to compare with the game, from a second scene state
        old = [(m, m.camera) for m in s.timeline_markers]
        for m, _ in old: m.camera = None
        h.switch_camera(s, first); s.cycles.samples = 16; picture(f'pov_{i}', s.frame_start + i)
        for m, c in old: m.camera = c
        s.camera = third
    s.frame_set(f); bpy.ops.wm.save_as_mainfile(filepath=blend)
    cuts = s
else:
    bpy.ops.wm.open_mainfile(filepath=blend); s = bpy.context.scene; saved = json.load(open(os.path.join(work, name + '.json'))); f, a = saved['f'], tuple(saved['faces'])
    check('the helper is not loaded', not hasattr(bpy.types, 'REPLAY189_OT_switch_camera'))
    first = s.objects['First-Person Camera']; third = s.objects['Minecraft Camera']; poses(first, third, 'reopened')
    for engine in ('CYCLES', 'BLENDER_EEVEE'):
        old = [(m, m.camera) for m in s.timeline_markers]
        for m, _ in old: m.camera = None
        for cam, tag in ((third, 'third'), (first, 'first')):
            s.camera = cam; d = same(picture(f'again_{tag}_{engine}', f, engine), load(os.path.join(work, f'{name}_{tag}_{engine}.png')))
            check(f'{engine}: same {tag}-person picture after reopening', d < 1e-4, f'{100 * d:.3f} % differ')
        for m, c in old: m.camera = c
# the cuts, frame by frame, as an animation is rendered
s.frame_set(f); s.render.engine = 'BLENDER_WORKBENCH'; s.render.resolution_x, s.render.resolution_y = 320, 180
s.frame_start, s.frame_end, keep = f + 8, f + 22, (s.frame_start, s.frame_end); s.render.filepath = os.path.join(work, f'{name}_{part}_cut_'); bpy.ops.render.render(animation=True)
s.frame_start, s.frame_end = keep; old = [(m, m.camera) for m in s.timeline_markers]; frames = {i: load(os.path.join(work, f'{name}_{part}_cut_{i:04d}.png')) for i in range(f + 8, f + 23)}
for m, _ in old: m.camera = None
parts = [o for n in info['hide'] for o in s.objects[n].children_recursive if o.type == 'MESH']; worst = 0; flips = []
for i in frames:  # each frame again, alone, with the camera set by hand
    want = first if f + 10 <= i < f + 20 else third; s.camera = want; s.render.filepath = p = os.path.join(work, 'one.png'); s.frame_set(i); bpy.ops.render.render(write_still=True)
    d = same(frames[i], load(p)); worst = max(worst, d)
    if d > 1e-3: flips.append(i - f)
check('every frame of an animation with two cuts shows the right camera', not flips, f'15 frames, at most {100 * worst:.3f} % differ, wrong {flips}')
print('SUMMARY', part, name, 'ALL PASSED' if not bad else bad); sys.exit(2 if bad else 0)
