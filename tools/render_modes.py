"""Render one moment of an export in other ways: Sun shadows, no shadows, EEVEE, or the add-on alone (no helper).

blender --background --python tools/render_modes.py -- file.replay out.png MINECRAFT|SUN|NONE|PLAIN CYCLES|EEVEE sample
"""
import importlib.util, sys
import bpy
import addon_utils

path, out, mode, engine, sample = sys.argv[sys.argv.index('--') + 1:]
for o in list(bpy.data.objects):
    bpy.data.objects.remove(o)
addon_utils.extensions_refresh()
addon_utils.enable("bl_ext.user_default.worldexport_blender", default_set=False)
bpy.ops.worldexport.import_replay(filepath=path)
s = importlib.util.spec_from_file_location('helper', 'blender/setup_replay_camera.py')
h = importlib.util.module_from_spec(s); s.loader.exec_module(h)
if mode == 'PLAIN':
    h.setup(path, look=False)            # only the camera, materials stay as the add-on made them
    lamp = bpy.data.objects.new('Sun', bpy.data.lights.new('Sun', 'SUN')); lamp.data.energy = 3; lamp.rotation_euler = (0.6, 0.3, 0)
    bpy.context.scene.collection.objects.link(lamp)
else:
    h.setup(path, shadows=mode)
sc = bpy.context.scene
if engine == 'EEVEE':
    sc.render.engine = next(e for e in ('BLENDER_EEVEE', 'BLENDER_EEVEE_NEXT') if e in sc.render.bl_rna.properties['engine'].enum_items)
else:
    sc.render.engine = 'CYCLES'; sc.cycles.samples = 32
sc.render.resolution_x, sc.render.resolution_y, sc.render.resolution_percentage = 854, 480, 100
sc.frame_set(round(int(sample) * sc.render.fps / 20))
sc.render.filepath = out
bpy.ops.render.render(write_still=True)
print('DONE', mode, sc.render.engine)
