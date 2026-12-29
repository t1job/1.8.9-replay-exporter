"""Render several frames of one export with Cycles and EEVEE in one shadow mode, and compare the two engines.

blender --background --python-exit-code 3 --python tools/check_modes.py -- file.replay out_prefix MINECRAFT|SUN|NONE frame [frame ...]
Frames are Blender frames at 60 per second, so they can lie between two samples.
"""
import importlib.util, os, sys, time
import bpy, addon_utils
import numpy as np

path, out, mode, *frames = sys.argv[sys.argv.index('--') + 1:]
for o in list(bpy.data.objects):
    bpy.data.objects.remove(o)
sc = bpy.context.scene; sc.render.fps, sc.render.fps_base = 60, 1
addon_utils.extensions_refresh(); addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)
bpy.ops.worldexport.import_replay(filepath=path)
s = importlib.util.spec_from_file_location('h', os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'blender', 'setup_replay_camera.py'))
h = importlib.util.module_from_spec(s); s.loader.exec_module(h); h.setup(path, shadows=mode)
sc.render.resolution_x, sc.render.resolution_y, sc.render.resolution_percentage = 854, 480, 100
sc.cycles.samples = 32


def load(p):
    i = bpy.data.images.load(p); a = np.empty(len(i.pixels), np.float32); i.pixels.foreach_get(a)
    bpy.data.images.remove(i)
    return a.reshape(480, 854, -1)[..., :3] * 255


seconds = {}
for engine in ('CYCLES', next(e for e in ('BLENDER_EEVEE', 'BLENDER_EEVEE_NEXT') if e in sc.render.bl_rna.properties['engine'].enum_items)):
    sc.render.engine = engine; t = time.time()
    for f in frames:
        sc.frame_set(int(f)); sc.render.filepath = f'{out}_{mode}_{engine[-6:]}_{f}.png'; bpy.ops.render.render(write_still=True)
    seconds[engine] = round((time.time() - t) / len(frames), 2)
for f in frames:
    a, b = (load(f'{out}_{mode}_{e}_{f}.png') for e in ('CYCLES', '_EEVEE'))
    d = np.abs(a - b).max(2)
    print(f'MODE {mode} frame {f}: EEVEE against Cycles median {np.median(d):.0f}/255, {np.mean(d <= 16) * 100:.0f}% within 16, mean {a.mean():.0f} and {b.mean():.0f}')
print('MODE', mode, 'seconds per frame, loading included', seconds)
