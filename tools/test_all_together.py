"""World, players, both cameras, arms, items and particles in one scene, with cuts between the cameras on the timeline:
blender --background --python-exit-code 3 --python tools/test_all_together.py -- export.replay workdir
Pictures of an animation with cuts must be the same as single pictures with the camera chosen by hand, also from the saved file without the helper."""
import importlib.util, os, subprocess, sys, zipfile
import addon_utils, bpy
import numpy as np

args = sys.argv[sys.argv.index('--') + 1:]; bad = []; again = args[0] == 'again'; path, work = map(os.path.abspath, args[-2:]); name = os.path.basename(path)[:-7]; os.makedirs(work, exist_ok=True)
FRAMES = [20, 21, 22, 23, 24, 25]


def check(what, ok, detail=''):
    print('PASS' if ok else 'FAIL', f'{name}{" reopened" if again else ""}: {what}', '|', detail, flush=True)
    if not ok: bad.append(what)


def picture(p):
    i = bpy.data.images.load(p, check_existing=False); a = np.empty(len(i.pixels), 'f4'); i.pixels.foreach_get(a); bpy.data.images.remove(i); return a


def pictures(tag, animation):
    s = bpy.context.scene; r = s.render; r.engine = 'BLENDER_EEVEE'; r.resolution_x, r.resolution_y, r.resolution_percentage = 640, 360, 100; r.image_settings.file_format = 'PNG'; s.eevee.taa_render_samples = 1; r.filter_size = 0; out = []
    if animation:
        old = s.frame_start, s.frame_end; s.frame_start, s.frame_end = base + FRAMES[0], base + FRAMES[-1]; r.filepath = os.path.join(work, f'{tag}_####'); bpy.ops.render.render(animation=True); s.frame_start, s.frame_end = old
        return [picture(os.path.join(work, f'{tag}_{base + f:04d}.png')) for f in FRAMES]
    for f in FRAMES:
        s.frame_set(base + f); r.filepath = os.path.join(work, f'{tag}_{f}.png'); bpy.ops.render.render(write_still=True); out.append(picture(r.filepath))
    return out


blend = os.path.join(work, name + '.blend')
if again:
    bpy.ops.wm.open_mainfile(filepath=blend); s = bpy.context.scene; base = s['base']
    want = np.load(os.path.join(work, name + '.npy')); got = pictures('again', True); off = [float((np.abs(a - b) > 2 / 255).mean()) for a, b in zip(got, want)]
    check('animation with cuts is the same without the helper', max(off) == 0, off); print('SUMMARY', 'ALL PASSED' if not bad else bad); sys.exit(3 if bad else 0)

here = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
spec = importlib.util.spec_from_file_location('h', os.path.join(here, 'blender', 'setup_replay_camera.py')); h = importlib.util.module_from_spec(spec); spec.loader.exec_module(h)
bpy.ops.wm.read_homefile(use_empty=True); bpy.context.scene.render.fps = 60; addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)
bpy.ops.worldexport.import_replay(filepath=path); plain = len(bpy.data.objects); remarks = []; third = h.setup(path, report=remarks.append); s = bpy.context.scene; s['base'] = base = s.frame_start; first = next(o for o in s.objects if h.FIRST in o)
files = set(zipfile.ZipFile(path).namelist()); check('everything is in the file', {'first_person.json', 'first_person_hand.json', 'particles.json', 'entity_info.json', 'world.json'} - files <= {'world.json'} and any(f.startswith('section') for f in files) and not remarks, remarks)
hands = [o for o in s.objects if o.name.startswith(('First-Person ', 'Held ')) and o.type == 'MESH']; clouds = [o for o in s.objects if o.type in {'MESH', 'POINTCLOUD'} and any(m.type == 'NODES' and m.node_group and 'article' in m.node_group.name for m in o.modifiers)]
check('objects', len(hands) and len(clouds) and len(bpy.data.objects) < plain + 60, f'{plain} from the add-on, {len(bpy.data.objects) - plain} more: {len(hands)} for hands, {len(clouds)} for particles')
s.frame_set(base + FRAMES[0]); s.camera = third; one = pictures('third', False); h.switch_camera(s, first); two = pictures('first', False)
differ = [round(float((np.abs(a - b) > .1).mean()), 3) for a, b in zip(one, two)]; check('the two cameras show different pictures', min(differ) > .03, differ)  # flat grass and sky look alike
h.switch_camera(s, third); s.frame_set(base); first_cuts = {22: first, 24: third, 25: first}
for f, c in first_cuts.items(): s.frame_set(base + f); h.switch_camera(s, c, cut=True)
want = [one[0], one[1], two[2], two[3], one[4], two[5]]; got = pictures('cuts', True); off = [float((np.abs(a - b) > 2 / 255).mean()) for a, b in zip(got, want)]
check('animation with cuts: every picture is that of its camera', max(off) == 0, off)
np.save(os.path.join(work, name + '.npy'), np.array(got)); bpy.ops.wm.save_as_mainfile(filepath=blend); print('SUMMARY', 'ALL PASSED' if not bad else bad); sys.stdout.flush()
code = subprocess.run([bpy.app.binary_path, '--background', '--factory-startup', '--python-exit-code', '3', '--python', os.path.abspath(__file__), '--', 'again', path, work], capture_output=True, text=True); print('\n'.join(l for l in code.stdout.splitlines() if l.startswith(('PASS', 'FAIL', 'SUMMARY')))); sys.exit(3 if bad or code.returncode else 0)
