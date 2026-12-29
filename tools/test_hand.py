"""First-person arms and items in Blender. Two runs, the second without the helper:

blender --background --python-exit-code 3 --python tools/test_hand.py -- make   file.replay workdir [frame,frame,...] [engine]
blender --background --python-exit-code 3 --python tools/test_hand.py -- reopen file.replay workdir
make: import, compare what the camera sees of every object with the file (its own maths, not the helper's), switches, skins,
pictures at the given frames, save. reopen: the saved project without the helper.
"""
import importlib.util, json, math, os, sys, time, zipfile
import addon_utils, bpy
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from hands import Hand

part, path, work, *more = sys.argv[sys.argv.index('--') + 1:]; os.makedirs(work, exist_ok=True); engine = more[1] if len(more) > 1 else 'CYCLES'
name = os.path.splitext(os.path.basename(path))[0]; blend = os.path.join(work, name + '.blend'); hand = Hand(path); bad = []; STEPS = hand.steps
eyes = np.frombuffer(zipfile.ZipFile(path).read('first_person.bin'), '>f8').reshape(-1, 8).astype(float)


def check(what, ok, detail=''):
    print('PASS' if ok else 'FAIL', what, '|', detail, flush=True)
    if not ok: bad.append(what)


def load(p):
    im = bpy.data.images.load(p); px = np.empty(len(im.pixels), np.float32); im.pixels.foreach_get(px); bpy.data.images.remove(im); return px


def picture(tag, frame, eng=engine):
    s = bpy.context.scene; s.frame_set(frame); s.render.engine = eng; s.render.resolution_x, s.render.resolution_y, s.render.resolution_percentage = 854, 480, 100
    s.cycles.samples, s.cycles.seed, s.cycles.device = 16, 0, 'CPU'; p = s.render.filepath = os.path.join(work, f'{name}_{tag}.png'); bpy.ops.render.render(write_still=True); return load(p)


same = lambda a, b: (np.abs(a - b) * 255 > 2).mean()
label = lambda p: ('Held ' + p['name']) if p['kind'] == 'item' else 'First-Person ' + p['name'].replace('_', ' ').title()


def hand_objects(): return [o for o in bpy.context.scene.objects if o.type == 'MESH' and o.parent and o.parent.name.startswith('First-Person Hand')]


def look(cam):
    """Outside a render Blender only notices another camera when told, which the helper does while it is installed."""
    bpy.context.scene.camera = cam
    for t in bpy.data.node_groups:
        if 'replay189_first_person' in t: t.update_tag()
    bpy.context.view_layer.update()


def visible():
    g = bpy.context.evaluated_depsgraph_get(); return {o.name for o in hand_objects() if not o.hide_render and len(o.evaluated_get(g).data.polygons)}


def compare(first, tag):
    """Where the corners of every object end up in the picture, in pixels of a 1920x1080 frame, against the file."""
    s = bpy.context.scene; look(first); use = list(range(0, len(hand.rows), max(1, len(hand.rows) // 500))); worst = 0, None; wrong = []; near = 9; far = 0; seen = {}; corners = 0; light = 0; exact = 0; root = first.children[0]
    data = [(p, dict(zip(p['step'].tolist(), range(len(p['step'])))), *hand.matrices(p)) for p in hand.pieces]
    for i in use:
        s.frame_set(s.frame_start + i); g = bpy.context.evaluated_depsgraph_get(); view = np.array(first.evaluated_get(g).matrix_world.inverted()); angle = first.evaluated_get(g).data.angle_y
        want = {}
        for p, at, m, t in data:
            if i in at and p.get('worn', True): want[label(p)] = p['mesh'].reshape(-1, 3) @ m[at[i]].T + t[at[i]]
        have = visible()
        if have != set(want): wrong.append((i, sorted(have ^ set(want)))); continue
        for n, v in want.items():
            o = s.objects[n].evaluated_get(g); me = o.data; co = np.empty(len(me.vertices) * 3, np.float32); me.vertices.foreach_get('co', co)
            loops = np.empty(len(me.loops), np.int32); me.loops.foreach_get('vertex_index', loops); m = view @ np.array(o.matrix_world); b = co.reshape(-1, 3)[loops] @ m[:3, :3].T + m[:3, 3]
            ok = (v[:, 2] < -0.05) & (b[:, 2] < 0)
            px = lambda q, a: q[ok, :2] / -q[ok, 2:] * 540 / math.tan(a / 2)
            basis = [np.array(q.evaluated_get(g).matrix_basis, float) for q in (root, s.objects[n])]; local = basis[0] @ basis[1]; c = co.reshape(-1, 3)[loops] @ local[:3, :3].T + local[:3, 3]  # the same without the camera's place in the world
            x, y = px(b, angle), px(v, math.radians(hand.rows[i, 0])); inside = (np.abs(y) < (1056, 594)).all(1); exact = max(exact, np.linalg.norm(px(c, angle) - y, axis=1)[inside].max(initial=0)); y, x = y[inside], x[inside]  # the picture and a little around it
            d = np.linalg.norm(x - y, axis=1); corners += inside.sum(); seen[n] = seen.get(n, 0) + 1
            near, far = min(near, np.linalg.norm(b, axis=1).min()), max(far, np.linalg.norm(b, axis=1).max()); light = max(light, np.abs(np.array(o['mc_light']) - hand.rows[i, 1:4]).max())
            if len(d) and d.max() > worst[0]: worst = d.max(), (i, n)
    check(f'{tag}: every object is where the game draws it', worst[0] < 0.5 and exact < 0.02 and not wrong and corners, f'{len(use)} of {len(hand.rows)} poses, {corners} corners, {len(seen)} objects, at most {exact:.4f} pixels off in a 1920x1080 picture on the camera itself, {worst[0]:.4f} with the rounding of 32-bit world coordinates {worst[1]}; wrong objects {wrong[:3]}')
    check(f'{tag}: in front of everything', far < 0.171, f'all within {far:.3f} blocks of the eye'); check(f'{tag}: light level', light < 1e-3, f'{light:.1e}')


s = None
if part == 'make':
    spec = importlib.util.spec_from_file_location('h', os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), 'blender', 'setup_replay_camera.py'))
    h = importlib.util.module_from_spec(spec); spec.loader.exec_module(h); h.register()
    bpy.ops.wm.read_homefile(use_empty=True); bpy.context.scene.render.fps, bpy.context.scene.render.fps_base = 60, 1
    addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False); bpy.ops.worldexport.import_replay(filepath=path)
    t = time.time(); third = h.setup(path); took = time.time() - t; s = bpy.context.scene; first = h._pair(s)[0]
    print(f'setup {took:.1f} s, {len(hand_objects())} hand objects, {sum(1 for o in s.objects)} objects in the scene')
else:
    bpy.ops.wm.open_mainfile(filepath=blend); s = bpy.context.scene; third, first = s.objects['Minecraft Camera'], s.objects['First-Person Camera']
    check('the helper is not loaded', not hasattr(bpy.types, 'REPLAY189_OT_switch_camera'))
compare(first, part)
busy = next(i for i in range(0, len(hand.rows)) if any(i in p['step'] and p['kind'] == 'arm' for p in hand.pieces)) if any(p['kind'] == 'arm' for p in hand.pieces) else 0
held = next((int(p['step'][len(p['step']) // 2]) for p in hand.pieces if p['kind'] == 'item'), None)
for i, kind, prop in ((busy, 'Arm', 'arms'), (held, 'Held', 'items')):
    if i is None: continue
    s.frame_set(s.frame_start + i); look(first); now = visible(); look(third); gone = visible(); look(first)
    first[f'replay189_show_{prop}'] = False; first.update_tag(); bpy.context.view_layer.update(); off = visible(); first[f'replay189_show_{prop}'] = True; first.update_tag(); bpy.context.view_layer.update()
    check(f'{prop}: only in first person, and with a switch', now and not gone and not [n for n in off if kind in n or kind == 'Arm' and 'Sleeve' in n] and visible() == now, f'pose {i}: {sorted(now)}, third person {sorted(gone)}, switched off {sorted(off)}')
if part == 'make':
    for i in [int(v) for v in more[0].split(',')] if more and more[0] else ():
        s.camera = first; picture(f'pov_{i}', s.frame_start + i)
    p = picture('keep', s.frame_start + (held or busy)); s.camera = third; bpy.ops.wm.save_as_mainfile(filepath=blend)
else:
    s.camera = first; d = same(picture('again', s.frame_start + (held or busy)), load(os.path.join(work, name + '_keep.png'))); check('same picture after reopening', d < 1e-4, f'{100 * d:.3f} % differ')
print('SUMMARY', part, name, 'ALL PASSED' if not bad else bad); sys.exit(2 if bad else 0)
