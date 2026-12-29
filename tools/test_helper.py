"""Installs the packed helper and the official add-on in an empty Blender profile and tests them the way a user meets them.

blender --background --python-exit-code 3 --python tools/test_helper.py -- PART helper.zip addon.zip a.replay b.replay workdir
PART: install (messages, frame rates, repeated use) or render:MINECRAFT|SUN|NONE (render, save, move, reopen, render again)
"""
import json, os, shutil, sys, zipfile
import bpy, addon_utils
import numpy as np

part, helper, addon, a, b, work = sys.argv[sys.argv.index('--') + 1:]
bad = []; os.makedirs(work, exist_ok=True)
assert 'helper_test' in bpy.utils.resource_path('USER').replace('\\', '/'), 'needs an empty profile in a folder called helper_test...'


def check(name, ok, info=''):
    print('PASS' if ok else 'FAIL', name, '|', info, flush=True)
    if not ok: bad.append(name)


def says(name, want, op, **k):
    try:
        r = op(**k)
    except RuntimeError as e:
        r = str(e).strip()
    check(name, want in str(r), str(r).split('\n')[0][:230])


def install(z): bpy.ops.extensions.package_install_files(filepath=z, repo='user_default', enable_on_install=True, overwrite=True)


def empty(): bpy.ops.wm.read_homefile(use_empty=True)


def cams(): return [o for o in bpy.context.scene.objects if o.type == 'CAMERA']


def look(tag, *paths):
    """Every material of the exports must have been changed to the game's look."""
    names = set()
    for p in paths:
        with zipfile.ZipFile(p) as z:
            names |= {l[7:].strip() for n in z.namelist() if n.endswith('.mtl') for l in z.read(n).decode().splitlines() if l.startswith('newmtl ')}
    used = {s.material for o in bpy.context.scene.objects for s in o.material_slots if s.material}
    mine = [m for m in used if m.name.split('.0')[0] in names]
    left = [m.name for m in mine if any(n.type == 'OUTPUT_MATERIAL' and n.inputs[0].links[0].from_node.type == 'BSDF_PRINCIPLED' for n in m.node_tree.nodes)]
    check('every material has the look: ' + tag, not left and any(m.name.startswith('world') for m in mine) and any(m.name.startswith('ent_') for m in mine), (len(mine), left[:4]))


def keys(o):
    d = o.animation_data; return sum(len(c.keyframe_points) for c in d.action.layers[0].strips[0].channelbag(d.action_slot).fcurves)


install(helper); both, setup = bpy.ops.replay189.import_replay, bpy.ops.replay189.setup_camera
if part == 'install':
    check('helper installs as an extension', hasattr(bpy.types, 'REPLAY189_OT_import_replay'), bpy.app.version_string)
    says('official add-on missing', 'World Export add-on', both, filepath=a)
    check('nothing was changed', len(bpy.context.scene.objects) == 3 or not bpy.context.scene.animation_data, len(bpy.context.scene.objects))
install(addon)
if part == 'install':
    empty()
    f = lambda n: os.path.join(work, n)
    open(f('text.replay'), 'w').write('hello'); d = open(a, 'rb').read(); open(f('cut.replay'), 'wb').write(d[:len(d) // 2])
    hurt = bytearray(d)
    with zipfile.ZipFile(a) as z:
        i = z.getinfo('camera_info.json').header_offset
    hurt[i + 60:i + 160] = bytes(100); open(f('hurt.replay'), 'wb').write(hurt)
    with zipfile.ZipFile(a) as z, zipfile.ZipFile(f('other_mod.replay'), 'w') as o:
        for n in ('meta.json', 'entities.json'): o.writestr(n, z.read(n))
    with zipfile.ZipFile(f('zip.replay'), 'w') as o: o.writestr('x', 'y')
    shutil.copy(f('text.replay'), f('rec.mcpr'))
    for op, tag in ((both, 'import: '), (setup, 'set up: ')):
        says(tag + 'no path', 'Pick a .replay', op, filepath='')
        says(tag + 'folder', 'Pick a .replay', op, filepath=work)
        says(tag + 'missing file', 'File not found', op, filepath=f('nothing.replay'))
        says(tag + 'recording instead of export', 'ReplayMod recording', op, filepath=f('rec.mcpr'))
        says(tag + 'not a zip', 'damaged or incomplete', op, filepath=f('text.replay'))
        says(tag + 'cut off file', 'damaged or incomplete', op, filepath=f('cut.replay'))
        says(tag + 'damaged content', 'damaged or incomplete', op, filepath=f('hurt.replay'))
        says(tag + 'some other zip', 'not a .replay', op, filepath=f('zip.replay'))
        says(tag + 'file of another exporter', 'not made by', op, filepath=f('other_mod.replay'))
    says('nothing imported yet', 'No imported replay', setup, filepath=a)
    check('scene still empty', not bpy.context.scene.objects and not bpy.data.materials)
    bpy.context.scene.render.fps = 24
    says('one step', 'FINISHED', both, filepath=a)
    n60 = {o.name: keys(o) for o in bpy.data.objects if o.type == 'ARMATURE' and o.animation_data}
    check('60 frames per second and one camera', bpy.context.scene.render.fps == 60 and len(cams()) == 1 and bpy.context.scene.camera in cams())
    says('second time', 'already set up', setup, filepath=a)
    says('other frame rate in the same scene', 'already has a replay', both, filepath=b, fps='30')
    mats = {m.name: len(m.node_tree.nodes) for m in bpy.data.materials if m.node_tree}
    says('another replay in the same scene', 'FINISHED', both, filepath=b)
    look('two replays', a, b)
    check('two cameras', len(cams()) == 2, [c.parent.name for c in cams()])
    check('first replay untouched', all(keys(bpy.data.objects[n]) == k for n, k in n60.items()) and all(len(bpy.data.materials[n].node_tree.nodes) == k for n, k in mats.items() if n in bpy.data.materials), f'{len(n60)} rigs, {len(mats)} materials')
    empty()
    bpy.context.scene.render.fps = 60
    says('official import alone', 'FINISHED', bpy.ops.worldexport.import_replay, filepath=a)
    says('wrong file for this scene', 'not the .replay', setup, filepath=b)
    check('wrong file changed nothing', not cams() and not any('replay189' in o for o in bpy.context.scene.objects))
    says('two steps', 'FINISHED', setup, filepath=a)
    look('two steps', a)
    check('two steps give the same keys as one', n60 == {o.name: keys(o) for o in bpy.data.objects if o.type == 'ARMATURE' and o.animation_data})
    empty()
    says('30 frames per second', 'FINISHED', both, filepath=a, fps='30')
    check('half the length', bpy.context.scene.render.fps == 30, (bpy.context.scene.frame_start, bpy.context.scene.frame_end))
    says('disable', 'FINISHED', bpy.ops.preferences.addon_disable, module='bl_ext.user_default.replay189_helper')
    check('operators and menu are gone', not hasattr(bpy.types, 'REPLAY189_OT_import_replay'))
    says('enable again', 'FINISHED', bpy.ops.preferences.addon_enable, module='bl_ext.user_default.replay189_helper')
else:
    mode = part.split(':')[1]; empty()
    copy = os.path.join(work, f'{mode}_source.replay'); shutil.copy(a, copy)
    says('import and set up', 'FINISHED', both, filepath=copy, shadows=mode)
    look(mode, a)

    def render(tag):
        out = {}; sc = bpy.context.scene
        sc.render.resolution_x, sc.render.resolution_y, sc.render.resolution_percentage = 854, 480, 100
        for engine in ('CYCLES', 'BLENDER_EEVEE'):
            sc.render.engine = engine; sc.cycles.samples = 8; sc.cycles.seed = 0
            for f in (40, 301):
                sc.frame_set(f); p = os.path.join(work, f'{mode}_{engine}_{f}_{tag}.png'); sc.render.filepath = p
                bpy.ops.render.render(write_still=True)
                im = bpy.data.images.load(p); px = np.empty(len(im.pixels), np.float32); im.pixels.foreach_get(px); out[engine, f] = px; bpy.data.images.remove(im)
        return out

    first = render('before'); fps, fov = bpy.context.scene.render.fps, bpy.context.scene.camera.data.angle_y
    blend = os.path.join(work, f'{mode}.blend'); bpy.ops.wm.save_as_mainfile(filepath=blend)
    os.remove(copy); moved = os.path.join(work, 'moved'); os.makedirs(moved, exist_ok=True)
    blend2 = os.path.join(moved, f'{mode}.blend'); os.replace(blend, blend2); empty(); bpy.ops.wm.open_mainfile(filepath=blend2)
    missing = [i.name for i in bpy.data.images if i.source == 'FILE' and not i.packed_file and i.users and i.name != 'Render Result']
    check('all textures are inside the .blend', not missing, missing[:3])
    check('camera kept', bpy.context.scene.render.fps == fps and abs(bpy.context.scene.camera.data.angle_y - fov) < 1e-6)
    second = render('after')
    for k in first:
        d = np.abs(first[k] - second[k]) * 255
        check(f'same picture after reopening {k}', d.max() <= 1.01 or (d > 2).mean() < 1e-4, f'largest difference {d.max():.0f}, {100 * (d > 1).mean():.3f} % differ, picture spread {first[k].std():.2f}')
print('SUMMARY', part, 'ALL PASSED' if not bad else bad)
sys.exit(2 if bad else 0)
