"""First-person arms and items: skins, options, EEVEE, damaged and newer files, in Blender.
blender --background --python-exit-code 3 --python tools/test_hand_options.py -- part file.replay workdir
part: skins, files, options or eevee. They do not depend on each other. The file needs a sleeve and an item."""
import importlib.util, json, math, os, struct, sys, time, zipfile
import addon_utils, bpy
import numpy as np

part, path, work = sys.argv[sys.argv.index('--') + 1:]; path, work = os.path.abspath(path), os.path.abspath(work); os.makedirs(work, exist_ok=True); bad = []
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__))); z = zipfile.ZipFile(path); info = json.loads(z.read('first_person_hand.json')); name = os.path.splitext(os.path.basename(path))[0]
spec = importlib.util.spec_from_file_location('h', os.path.join(here, 'blender', 'setup_replay_camera.py')); h = importlib.util.module_from_spec(spec); spec.loader.exec_module(h); h.register()
arm = next(p for p in info['pieces'] if p['kind'] == 'arm'); start = sum(p['rows'] for p in info['pieces'][:info['pieces'].index(arm)])
steps = np.frombuffer(z.read('first_person_hand.bin'), np.dtype([('s', '>i4'), ('v', '>f4', 10)]), arm['rows'], info['poses'] * 40 + start * 44)['s']; ARM = int(steps[len(steps) // 2])


def check(what, ok, detail=''):
    print('PASS' if ok else 'FAIL', what, '|', detail, flush=True)
    if not ok: bad.append(what)


def empty(fps=60):
    bpy.ops.wm.read_homefile(use_empty=True); r = bpy.context.scene.render; r.fps, r.fps_base = fps, 1
    addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)


def load(p=path, **options):
    remarks = []; bpy.ops.worldexport.import_replay(filepath=p); cam = h.setup(p, report=remarks.append, **options); pair = h._pair(bpy.context.scene); return cam, pair and pair[0], remarks


def hands(): return sorted(o.name for o in bpy.context.scene.objects if o.type == 'MESH' and o.parent and o.parent.name.startswith('First-Person Hand'))


def render(tag, frame, engine='CYCLES', size=(854, 480)):
    s = bpy.context.scene; s.frame_set(frame); s.render.engine = engine; s.render.resolution_x, s.render.resolution_y, s.render.resolution_percentage = *size, 100
    s.cycles.samples, s.cycles.seed, s.cycles.device = 8, 0, 'CPU'; p = s.render.filepath = os.path.join(work, f'{name}_{tag}.png'); bpy.ops.render.render(write_still=True)
    im = bpy.data.images.load(p); px = np.empty(len(im.pixels), np.float32); im.pixels.foreach_get(px); bpy.data.images.remove(im); return px.reshape(size[1], size[0], -1)[::-1, :, :3] * 255


differ = lambda a, b, by=2: float((np.abs(a - b).max(2) > by).mean() * 100)


def png(file, pixels):
    """pixels: rows from the top, 0..255 rgba"""
    hh, w = pixels.shape[:2]; im = bpy.data.images.new('t', w, hh, alpha=True); im.alpha_mode = 'CHANNEL_PACKED'; im.pixels.foreach_set((pixels[::-1] / 255).astype(np.float32).ravel())
    im.filepath_raw = p = os.path.join(work, file); im.file_format = 'PNG'; im.save(); bpy.data.images.remove(im); return p


if part == 'skins':
    empty(); third, first, _ = load(); s = bpy.context.scene; h.switch_camera(s, first); f = s.frame_start + ARM; s.frame_set(f); before = render('skin_before', f); model = info['model']
    check('the arm is in the picture', differ(before, (first.__setitem__('replay189_show_arms', False), first.update_tag(), render('skin_noarm', f), first.__setitem__('replay189_show_arms', True), first.update_tag())[2]) > 1)
    own = os.path.join(work, name + '_own.png'); open(own, 'wb').write(z.read('first_person/' + ('skin.png' if 'first_person/skin.png' in z.namelist() else 'entity_alex.png')))
    fits = h.set_arm_skin(first, own, 'SLIM' if model == 'slim' else 'WIDE');  # the game fills the columns that tell a slim skin
    again = render('skin_same', f); check('the skin of the recording as a file gives the same picture', differ(before, again) < 0.01 and fits == model, f'{differ(before, again):.3f} % differ, arm width {fits}')
    yy, xx = np.mgrid[:64, :64]; paint = np.stack([xx * 4, yy * 4, np.full((64, 64), 128), np.full((64, 64), 255)], 2).astype(float); paint[32:48, 40:56, 3] = 0; paint[48:, 48:, 3] = 0  # both sleeves empty
    wide = png('wide.png', paint); slim = paint.copy(); slim[20:32, 54:56, 3] = 0; slim = png('slim.png', slim)
    sizes = {}
    for file, want in ((wide, 'default'), (slim, 'slim')):
        got = h.set_arm_skin(first, file); arms = h._arms(first); o = next(o for o in arms if 'Sleeve' not in o.name); sizes[want] = np.ptp(np.array([v.co for v in o.data.vertices]), axis=0); pic = render('skin_' + want, f)
        check(f'{want} skin: recognised, right mesh, new colours', got == want and all(a.data == a[h.MODELS[want]] for a in arms) and differ(pic, before, 16) > 1, f'{got}, arm {sizes[want].round(3)} blocks, {differ(pic, before, 16):.1f} % of the picture changed')
    check('wide arms are 4 pixels, slim arms 3', abs(sorted(sizes['default'])[0] - 0.25) < 1e-3 and abs(sorted(sizes['slim'])[0] - 0.1875) < 1e-3 and abs(max(sizes['slim']) - 0.75) < 1e-3)
    check('width by hand', h.set_arm_skin(first, slim, 'WIDE') == 'default' and h.set_arm_skin(first, wide, 'SLIM') == 'slim')
    old = np.random.default_rng(1).integers(0, 256, (32, 64, 4)).astype(float); old[..., 3] = 255; px, fits = h._full_skin(png('old.png', old)); px = (px * 255).round()
    game = {}  # what the game's skin loader copies, one pixel column at a time, from its drawImage calls
    ok = fits == 'default' and (np.abs(px[16:32, 40:56, :3] - old[16:32, 40:56, :3]) < 1).all()
    for dx1, dy1, dx2, dy2, sx1, sy1, sx2, sy2 in ((40, 48, 36, 52, 44, 16, 48, 20), (44, 48, 40, 52, 48, 16, 52, 20), (36, 52, 32, 64, 48, 20, 52, 32), (40, 52, 36, 64, 44, 20, 48, 32), (44, 52, 40, 64, 40, 20, 44, 32), (48, 52, 44, 64, 52, 20, 56, 32)):
        for i in range(4): ok &= bool((np.abs(px[dy1:dy2, dx1 - 1 - i, :3] - old[sy1:sy2, sx1 + i, :3]) < 1).all())
    check('old 64x32 skins get their left arm the way the game makes it', ok)
    for file, what in ((png('wrong.png', np.full((40, 40, 4), 255.)), 'wrong size'), (os.path.join(work, 'text.png'), 'not a picture')):
        if what == 'not a picture': open(file, 'w').write('hello')
        data = [o.data for o in h._arms(first)]
        try: res = bpy.ops.replay189.arm_skin(filepath=file)
        except RuntimeError as e: res = str(e).strip()
        check(f'{what}: refused, nothing changed', isinstance(res, str) and data == [o.data for o in h._arms(first)], res)
    check('button: choose', bpy.ops.replay189.arm_skin(filepath=wide) == {'FINISHED'} and h._arms(first)[0].material_slots[0].material.node_tree.nodes['Picture'].image.packed_file is not None)
    bpy.ops.wm.save_as_mainfile(filepath=os.path.join(work, 'skin.blend')); pic = render('skin_saved', f); bpy.ops.wm.open_mainfile(filepath=os.path.join(work, 'skin.blend')); s = bpy.context.scene; first = h._pair(s)[0]
    check('saved with the project', differ(pic, render('skin_reopened', f)) < 0.01)
    bpy.ops.replay189.arm_skin(reset=True); back = render('skin_back', f); check('button: back to the recording', differ(before, back) < 0.01, f'{differ(before, back):.3f} % differ')
elif part == 'files':
    def edited(tag, **changes):
        out = os.path.join(work, f'{name}_{tag}.replay'); changes = {k.replace('__', '.'): v for k, v in changes.items()}
        with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as o:
            for n in z.namelist():
                d = z.read(n)
                if n in changes: d = changes[n](d) if callable(changes[n]) else changes[n]
                if d is not None: o.writestr(n, d)
        return out
    def js(edit):
        def f(d): d = json.loads(d); edit(d); return json.dumps(d).encode()
        return f
    nan8, first_there = struct.pack('>d', float('nan')), info['poses'] * 40; J, D = 'first_person_hand__json', 'first_person_hand__bin'; picture = info['textures'][0]['file'].replace('.', '__')
    damaged = {'no data': {D: None}, 'no json': {J: None}, 'data cut': {D: lambda d: d[:-7]}, 'data empty': {D: b''}, 'not json': {J: b'{'}, 'a list': {J: b'[]'}, 'picture missing': {picture: None}, 'poses': {J: js(lambda d: d.update(poses=d['poses'] - 1))},
        'no steps': {J: js(lambda d: d.update(betweenSteps=0))}, 'texture number': {J: js(lambda d: d['pieces'][-1].update(texture=[99] * len(d['pieces'][-1]['texture'])) if 'texture' in d['pieces'][-1] else d['pieces'][-1]['models']['slim'].update(texture=[99] * 6))},
        'short mesh': {J: js(lambda d: next(p for p in d['pieces'] if 'xyz' in p)['xyz'].pop())}, 'unknown kind': {J: js(lambda d: d['pieces'][0].update(kind='leg'))}, 'arm model': {J: js(lambda d: d.update(model='thin'))}, 'step twice': {D: lambda d: d[:first_there + 44] + d[first_there:first_there + 4] + d[first_there + 48:]},
        'not a number': {D: lambda d: d[:first_there + 4] + struct.pack('>f', float('nan')) + d[first_there + 8:]}, 'field of view 0': {D: lambda d: bytes(8) + d[8:]}, 'hand without row': {D: lambda d: nan8 * 5 * info['poses'] + d[first_there:]}}
    empty(); bpy.ops.worldexport.import_replay(filepath=path); before = sorted(o.name for o in bpy.data.objects), len(bpy.data.materials), len(bpy.data.node_groups), len(bpy.data.images)
    for what, change in damaged.items():
        try: h.setup(edited('damaged', **change), report=print); error = None
        except h.SetupError as e: error = str(e)
        except Exception as e: error = None; print('   unexpected', type(e), e)
        check(f'damaged ({what}): a clear message, scene untouched', bool(error) and before == (sorted(o.name for o in bpy.data.objects), len(bpy.data.materials), len(bpy.data.node_groups), len(bpy.data.images)), error)
    empty(); third, first, remarks = load(edited('newer', extras__json=js(lambda d: d.update(hand=2)))); check('a newer kind of hand: camera stays, a remark', first and not hands() and any('newer version' in r for r in remarks), remarks)
    empty(); third, first, remarks = load(edited('without', extras__json=js(lambda d: d.pop('hand')), first_person_hand__json=None, first_person_hand__bin=None)); check('files of the previous phase: only the camera', first and not hands() and not remarks and abs(first.data.clip_start - 0.05) < 1e-6)
elif part == 'options':
    count = lambda kind: sum(p['kind'] in kind and p['rows'] > 0 for p in info['pieces'])
    for arms, items, first_on, want in ((True, True, True, count(('arm', 'sleeve', 'item'))), (True, False, True, count(('arm', 'sleeve'))), (False, True, True, count(('item',))), (False, False, True, 0), (True, True, False, 0)):
        empty(); third, first, remarks = load(arms=arms, items=items, first=first_on); n = hands()
        check(f'arms {arms}, items {items}, camera {first_on}', len(n) == want and bool(first) == first_on and not remarks and (not first or want or abs(first.data.clip_start - 0.05) < 1e-6), f'{len(n)} objects')
    empty(); t = time.time(); load(look=False); lit = {m.node_tree.nodes.get('Principled BSDF') is not None for m in bpy.data.materials if m.name.startswith('Hand ')}; check('without the Minecraft look the hand has ordinary materials', lit == {True})
    empty(); load(smooth=False); first = h._pair(bpy.context.scene)[0]; curves = [c for o in bpy.context.scene.objects if o.name in hands() and o.animation_data for c in o.animation_data.action.layers[0].strips[0].channelbag(o.animation_data.action_slot).fcurves]
    check('one pose per step of the file', all(abs(k.co[0] * 1.0 - round(k.co[0])) < 1e-3 for c in curves for k in c.keyframe_points) and curves, f'{len(curves)} curves')
    empty(); a = load(); b = load(); s = bpy.context.scene; cams = [o for o in s.objects if h.FIRST in o]; roots = [o for o in s.objects if o.name.startswith('First-Person Hand') and o.type == 'EMPTY']
    s.frame_set(s.frame_start + ARM); seen = []
    for c in cams:
        s.camera = c; [t.update_tag() for t in bpy.data.node_groups if h.FIRST in t]; bpy.context.view_layer.update(); g = bpy.context.evaluated_depsgraph_get()
        seen.append({o.parent.parent.name for o in s.objects if o.name in hands() and not o.hide_render and len(o.evaluated_get(g).data.polygons)})
    check('two replays in one scene: each camera has its own hand', len(cams) == 2 and seen == [{c.name} for c in cams], seen)
else:
    empty(); third, first, _ = load(); s = bpy.context.scene; h.switch_camera(s, first); s.eevee.taa_render_samples = 16; f = s.frame_start + ARM; c, e = render('cycles', f), render('eevee', f, 'BLENDER_EEVEE')
    check('EEVEE and Cycles show the same', differ(c, e, 24) < 6, f'{differ(c, e, 24):.2f} % differ by more than 24 of 255 (edges)')
    for i in range(0, info['poses'], info['poses'] // 6):  # the near clipping plane has to be close: does the world still sort properly?
        first['replay189_show_arms'] = first['replay189_show_items'] = False; first.update_tag(); near = first.data.clip_start; a = render('near', s.frame_start + i, 'BLENDER_EEVEE'); first.data.clip_start = 0.05; b = render('far', s.frame_start + i, 'BLENDER_EEVEE'); first.data.clip_start = near
        check(f'EEVEE pose {i}: the world looks the same with the near plane at {near:.4f}', differ(a, b, 8) < 0.05, f'{differ(a, b, 8):.4f} % differ')
print('SUMMARY', part, name, 'ALL PASSED' if not bad else bad); sys.exit(2 if bad else 0)
