"""Renders whole pictures of a replay for comparison with screenshots of the game (then: compare_frames.py).
blender --background --python-exit-code 3 --python tools/render_replay.py -- CYCLES|BLENDER_EEVEE outdir export.replay sample,sample,... [first]"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bpy
import test_particles as T

engine, out, f, samples, *first = sys.argv[sys.argv.index('--') + 1:]; f = os.path.abspath(f); h, cam, remarks = T.load(f); s = bpy.context.scene; r = s.render
if first: h.switch_camera(s, next(o for o in s.objects if h.FIRST in o))
r.engine, r.resolution_x, r.resolution_y, r.dither_intensity = engine, 854, 480, 0; r.image_settings.file_format = 'PNG'; s.cycles.samples = 16; s.cycles.use_adaptive_sampling = False; s.eevee.taa_render_samples = 32
a, b = cam.parent.animation_data.action.frame_range; step = (b - a) / (len(h.read_replay(f)['info']['verticalFovDegrees']) - 1)
for k in map(int, samples.split(',')):
    s.frame_set(round(a + k * step)); r.filepath = os.path.join(os.path.abspath(out), f'{os.path.basename(f)[:-7]}_{k}.png'); bpy.ops.render.render(write_still=True); print('RENDERED', r.filepath, len(T.shown()[0]), 'particles', flush=True)
