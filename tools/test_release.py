"""Installs the add-ons in an empty Blender profile, as a user does with a release, and uses them. Every part is its own Blender.

blender --background --python-exit-code 3 --python tools/test_release.py -- PART ...
fresh addon.zip helper.zip new.replay workdir     installs both, imports a file with first person, a held item and particles, renders, saves
alone workdir                                     opens that scene in a profile without the helper: same pictures
old addon.zip old_helper.zip old.replay workdir   the same with an older release and its file
update helper.zip new.replay workdir              in the profile of "old": installs the new helper over it
after new.replay old.replay workdir               the next start of that profile: the old scene is as before, old and new files can be imported
"""
import os, sys
import addon_utils, bpy
import numpy as np

part, *args = sys.argv[sys.argv.index('--') + 1:]; work = args[-1]; bad = []; os.makedirs(work, exist_ok=True)
assert 'release_test' in bpy.utils.resource_path('USER').replace('\\', '/'), 'needs its own profile in a folder called release_test...'
HELPER = 'bl_ext.user_default.replay189_helper'


def check(name, ok, info=''):
    print('PASS' if ok else 'FAIL', part, name, '|', info, flush=True)
    if not ok: bad.append(name)


def install(z): bpy.ops.extensions.package_install_files(filepath=os.path.abspath(z), repo='user_default', enable_on_install=True, overwrite=True)


def version():
    addon_utils.modules_refresh()
    return next(('.'.join(map(str, addon_utils.module_bl_info(m)['version'])) for m in addon_utils.modules() if m.__name__ == HELPER), None)


def bring(replay):
    bpy.ops.wm.read_homefile(use_empty=True); r = bpy.ops.replay189.import_replay(filepath=os.path.abspath(replay))
    return r == {'FINISHED'}


def cameras(): return {o.name: o for o in bpy.context.scene.objects if o.type == 'CAMERA'}


def pictures(tag):
    s = bpy.context.scene; s.render.engine = 'BLENDER_EEVEE'; s.render.resolution_x, s.render.resolution_y, s.render.resolution_percentage = 854, 480, 100
    out = {}; start = s.camera
    for name, cam in sorted(cameras().items()):
        s.camera = cam
        for f in (s.frame_start + 60, (s.frame_start + s.frame_end) // 2, s.frame_end - 60):
            s.frame_set(f); s.render.filepath = os.path.join(work, f'{tag}_{name}_{f}.png'); bpy.ops.render.render(write_still=True)
            im = bpy.data.images.load(s.render.filepath); p = np.empty(len(im.pixels), np.float32); im.pixels.foreach_get(p); out[name, f] = p; bpy.data.images.remove(im)
    s.camera = start
    return out


def save(scene, pics):
    np.savez(os.path.join(work, scene + '.npz'), **{f'{n}|{f}': p for (n, f), p in pics.items()}); bpy.ops.wm.save_as_mainfile(filepath=os.path.join(work, scene + '.blend'))


def same(scene):
    bpy.ops.wm.open_mainfile(filepath=os.path.join(work, scene + '.blend')); now = pictures(scene + '_again'); was = np.load(os.path.join(work, scene + '.npz'))
    worst = max(float((np.abs(now[k] - was[f'{k[0]}|{k[1]}']) * 255 > 2).mean()) for k in now)
    check(f'{scene} scene looks as when it was saved', len(now) == len(was.files) and worst < 1e-4, f'{len(now)} pictures, at most {100 * worst:.4f} % of the values differ')


def new_scene(replay):
    check('file with everything imports', bring(replay)); names = {o.name for o in bpy.context.scene.objects}
    check('both cameras', {'Minecraft Camera', 'First-Person Camera'} <= set(cameras()), sorted(cameras()))
    check('arms and items', any('Arm' in n for n in names) and any(n.startswith('Held ') for n in names), sorted(n for n in names if n.startswith(('First-', 'Held'))))
    check('particles', bpy.data.collections.get('Particles') is not None and len(bpy.data.collections['Particles'].all_objects) > 1, [o.name for o in bpy.data.collections['Particles'].all_objects] if 'Particles' in bpy.data.collections else '')
    marks = {str(o['replay189']) for o in bpy.context.scene.objects if 'replay189' in o and o.type == 'EMPTY' and o.name.startswith('Camera')}
    check('scene says which version made it', version() in marks, marks)


if part == 'fresh':
    check('nothing installed before', not hasattr(bpy.types, 'REPLAY189_OT_import_replay') and not hasattr(bpy.types, 'WORLDEXPORT_OT_import_replay'), bpy.app.version_string)
    install(args[0]); install(args[1]); check('both installed', version() is not None and hasattr(bpy.types, 'WORLDEXPORT_OT_import_replay'), version())
    new_scene(args[2]); p = pictures('new'); check('pictures show something', all(v.std() > 0.05 for v in p.values()), [round(float(v.std()), 2) for v in p.values()]); save('new', p)
elif part == 'alone':
    check('no helper here', not hasattr(bpy.types, 'REPLAY189_OT_import_replay')); same('new')
elif part == 'old':
    install(args[0]); install(args[1]); check('older helper installed', version() is not None, version()); check('its file imports', bring(args[2])); save('old', pictures('old'))
elif part == 'update':
    was = version(); install(args[0]); now = version(); check('newer helper installed over it', was != now, (was, now)); new_scene(args[1])
elif part == 'after':
    check('helper is on after a restart', hasattr(bpy.types, 'REPLAY189_PT_particles'), version()); same('old'); new_scene(args[0]); check('older file still imports', bring(args[1]) and len(cameras()) == 1, sorted(cameras()))
if part in ('fresh', 'old', 'update'): bpy.ops.wm.save_userpref()  # as a Blender window does when it closes
print('SUMMARY', part, 'ALL PASSED' if not bad else bad)
sys.exit(2 if bad else 0)
