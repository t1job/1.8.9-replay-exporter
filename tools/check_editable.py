"""Edit an imported recording the way an animator would, save it, open it again and check that the edits stayed.

blender --background --python-exit-code 3 --python tools/check_editable.py -- file.replay out.blend
"""
import importlib.util, os, sys
from collections import Counter
import bpy, addon_utils

path, out = sys.argv[sys.argv.index('--') + 1:]
bad = []


def check(name, ok, info=''):
    print('PASS' if ok else 'FAIL', name, info)
    if not ok: bad.append(name)


def curves(o):
    a = o.animation_data
    return list(a.action.layers[0].strips[0].channelbag(a.action_slot).fcurves) if a and a.action else []


for o in list(bpy.data.objects):
    bpy.data.objects.remove(o)
sc = bpy.context.scene; sc.render.fps, sc.render.fps_base = 60, 1
addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)
bpy.ops.worldexport.import_replay(filepath=path)
s = importlib.util.spec_from_file_location('h', os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'blender', 'setup_replay_camera.py'))
h = importlib.util.module_from_spec(s); s.loader.exec_module(h); h.setup(path)

print('objects', dict(Counter(o.type for o in sc.objects)))
check('everything is a real, local, unlocked object', all(o.library is None and not any(o.lock_location) and not any(o.lock_rotation) and (o.data is None or o.data.library is None) for o in sc.objects))
check('nothing is an image or video stand-in', not any(o.type == 'EMPTY' and o.empty_display_type == 'IMAGE' for o in sc.objects) and not any(i.source in ('MOVIE',) for i in bpy.data.images))
mats = [m for m in bpy.data.materials if m.users]
check('materials have editable nodes', all(m.node_tree and m.node_tree.nodes for m in mats), f'{len(mats)} materials')

rig = max((o for o in sc.objects if o.type == 'ARMATURE' and 'head' in o.pose.bones), key=lambda o: sum(len(c.keyframe_points) for c in curves(o)))
c = next(c for c in curves(rig) if '"head"' in c.data_path and 'rotation' in c.data_path)
check('keys are ordinary keyframes', all(k.interpolation in ('LINEAR', 'CONSTANT') for k in c.keyframe_points), f'{rig.name} head: {len(c.keyframe_points)} keys')
k = c.keyframe_points[len(c.keyframe_points) // 2]; f = k.co[0]; k.co[1] += 0.25; c.update(); want = k.co[1]
head = rig.pose.bones['head']; sc.frame_set(int(f)); before = head.matrix.copy()
f2 = int(f) + 7; sc.frame_set(f2); arm = rig.pose.bones['left_arm']; arm.location.x += 0.5; loc = arm.location.x
check('a new key can be inserted', arm.keyframe_insert('location', index=0))
world = max((o for o in sc.objects if o.type == 'MESH' and o.name.startswith('section') and '_light_' not in o.name), key=lambda o: len(o.data.polygons))
world.data.vertices[0].co.z += 3; z = world.data.vertices[0].co.z
mats[0].node_tree.nodes[0].label = 'edited'; mat = mats[0].name
path2 = c.data_path; idx = c.array_index; names = rig.name, world.name; polys = len(world.data.polygons)
bpy.ops.wm.save_as_mainfile(filepath=out, compress=True); print('saved', os.path.getsize(out) // 1048576, 'MB')
bpy.ops.wm.open_mainfile(filepath=out)
sc = bpy.context.scene; rig, world = (bpy.data.objects[n] for n in names)
c = next(c for c in curves(rig) if c.data_path == path2 and c.array_index == idx)
check('moved key kept', abs(c.evaluate(f) - want) < 1e-5)
sc.frame_set(f2); check('new key kept', abs(rig.pose.bones['left_arm'].location.x - loc) < 1e-4)
check('moved vertex kept', abs(world.data.vertices[0].co.z - z) < 1e-5 and len(world.data.polygons) == polys, f'{polys} faces')
check('material change kept', bpy.data.materials[mat].node_tree.nodes[0].label == 'edited')
print('SUMMARY', 'ALL PASSED' if not bad else bad)
sys.exit(2 if bad else 0)
