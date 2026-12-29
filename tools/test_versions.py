"""Old and new files with the old and the new helper must give the same scene, apart from the first-person camera, arms and items.

blender --background --python-exit-code 3 --python tools/test_versions.py -- old_helper.py old.replay new.replay
old_helper.py: setup_replay_camera.py of a release. The two files hold the same camera path; new.replay may also have a first-person camera and particles.
Particles must be there exactly when the helper and the file have them; they are counted and must not change anything else.
A file with a first-person camera also holds shadows that are only visible from there (strength 0 for the other camera). They may differ; to show
that nothing else does, pictures of the other camera have to be the same.
With particles, items that are picked up fly on for a moment: only those may differ, and they are listed.
"""
import hashlib, importlib.util, json, os, sys, tempfile, zipfile
sys.dont_write_bytecode = True  # nothing may be added to the folder of a release
import addon_utils, bpy
import numpy as np

old_helper, old_file, new_file = sys.argv[sys.argv.index('--') + 1:]
here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def helper(p):
    spec = importlib.util.spec_from_file_location('h', p); h = importlib.util.module_from_spec(spec); spec.loader.exec_module(h); return h


def scene(h, file):
    bpy.ops.wm.read_homefile(use_empty=True); s = bpy.context.scene; s.render.fps, s.render.fps_base = 60, 1
    addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)
    bpy.ops.worldexport.import_replay(filepath=os.path.abspath(file)); remarks = []; h.setup(os.path.abspath(file), report=remarks.append)
    s = bpy.context.scene; res = {'': (s.camera.name, s.frame_start, s.frame_end, s.view_settings.view_transform)}; extra = []; dust = 0
    for o in s.objects:
        if any(c.name == 'Particles' for c in o.users_collection): dust += 1; continue
        if o.name.startswith(('First-Person', 'Held ')): extra.append(o.name); continue
        d = hashlib.sha256(repr((o.type, o.parent and o.parent.name, [tuple(r) for r in o.matrix_basis], o.hide_render, o.hide_viewport, [m.type for m in o.modifiers if m.type != 'NODES'],
                                 [s.material and s.material.name for s in o.material_slots], sorted((k, str(o[k])) for k in o.keys() if k.startswith('mc_')))).encode())
        if o.type == 'MESH':
            co = np.empty(len(o.data.vertices) * 3, np.float32); o.data.vertices.foreach_get('co', co); d.update(co.tobytes())
        if o.type == 'CAMERA': d.update(repr((o.data.lens, o.data.clip_start, o.data.clip_end, o.data.sensor_fit)).encode())
        for owner in (o, o.data):
            a = getattr(owner, 'animation_data', None)
            if a and a.action:
                for c in a.action.layers[0].strips[0].channelbag(a.action_slot).fcurves:
                    co = np.empty(len(c.keyframe_points) * 2, np.float32); c.keyframe_points.foreach_get('co', co); d.update(repr((c.data_path, c.array_index)).encode() + co.tobytes())
        res[o.name] = d.hexdigest()
    for m in bpy.data.materials:
        if m.get('replay189') == 'PARTICLE': dust += 1; continue
        if m.node_tree and not m.name.startswith('Hand '): res['material ' + m.name] = repr([(n.type, n.name) for n in m.node_tree.nodes])
    s.render.engine = 'BLENDER_EEVEE'; s.eevee.taa_render_samples = 1; s.render.resolution_x, s.render.resolution_y, s.render.resolution_percentage = 640, 360, 100; s.render.image_settings.file_format = 'PNG'; shots = []
    for k in range(1, 6):
        s.frame_set(s.frame_start + (s.frame_end - s.frame_start) * k // 6); s.render.filepath = os.path.join(tempfile.gettempdir(), f'test_versions_{os.getpid()}.png'); bpy.ops.render.render(write_still=True)
        im = bpy.data.images.load(s.render.filepath, check_existing=False); a = np.empty(len(im.pixels), 'f4'); im.pixels.foreach_get(a); bpy.data.images.remove(im); shots.append(a); os.remove(s.render.filepath)
    return res, extra, dust, remarks, shots


def extras(f):
    z = zipfile.ZipFile(f); return json.loads(z.read('extras.json')) if 'extras.json' in z.namelist() else {}


def longer(old, new):
    """dropped items whose track in new has more poses than in old"""
    old, new = zipfile.ZipFile(old), zipfile.ZipFile(new); names = set(old.namelist()) & set(new.namelist())
    return tuple(n.split('/')[-1][:-5] for n in names if n.endswith('.anim') and 'Item_' in n and len(new.read(n)) > len(old.read(n)))


picked = longer(old_file, new_file) if 'particles' in extras(new_file) else ()
own_shadows = set(json.loads(zipfile.ZipFile(new_file).read('first_person.json')).get('shadows', {})) if 'firstPerson' in extras(new_file) else set()
bad = 0; base = None
for hname, h in (('1.0.0 helper', helper(os.path.abspath(old_helper))), ('new helper', helper(os.path.join(here, 'blender', 'setup_replay_camera.py')))):
    for fname, f in (('1.0.0 file', old_file), ('new file', new_file)):
        got, extra, dust, remarks, shots = scene(h, f); base = base or got; first_shots = shots if base is got else first_shots
        differ = [k for k in base.keys() | got.keys() if base.get(k) != got.get(k)]; want = hname[0] == 'n' and fname[0] == 'n' and 'firstPerson' in extras(f)
        flying = [k for k in differ if fname[0] == 'n' and k.startswith(picked)] if picked else []; differ = [k for k in differ if k not in flying]
        faded = [k for k in differ if fname[0] == 'n' and (k == 'material ent_shadow' or k in own_shadows or k.rsplit('.', 1)[0] in own_shadows)]; differ = [k for k in differ if k not in faded]
        off = [round(float((np.abs(a - b) > 2 / 255).mean()), 6) for a, b in zip(shots, first_shots)]
        ok = not differ and (dust or max(off) == 0) and ('First-Person Camera' in extra if want else not extra) and bool(dust) == (hname[0] == 'n' and fname[0] == 'n' and 'particles' in extras(f)); bad += not ok
        print('PASS' if ok else 'FAIL', hname, 'with', fname, '|', len(got) - 1, 'objects and materials, different:', differ[:3], '| shadows for the first-person view:', len(faded), '| pictures differ:', off, '| of picked-up items:', sorted(flying), '| added:', extra, '| particle objects and materials:', dust, '| remarks:', remarks, flush=True)
print('SUMMARY', 'ALL PASSED' if not bad else 'FAILED'); sys.exit(2 if bad else 0)
