"""Renders only the particles on the background of the game's particle pictures and compares pixel by pixel.
blender --background --python-exit-code 3 --python tools/render_particles.py -- CYCLES|BLENDER_EEVEE outdir export.replay ...
Needs <export.replay>.particles.gz.game.png (config "particleReference": 1). It does not say which moment it shows: the best of all counts."""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bpy
import numpy as np
import test_particles as T

engine, out, *files = sys.argv[sys.argv.index('--') + 1:]; out = os.path.abspath(out); os.makedirs(out, exist_ok=True); bad = 0


def picture(path):
    i = bpy.data.images.load(path); i.colorspace_settings.name = 'Non-Color'; a = np.empty(len(i.pixels), 'f4'); i.pixels.foreach_get(a); a = np.round(a.reshape(i.size[1], i.size[0], -1)[..., :3] * 255); bpy.data.images.remove(i); return a


for f in map(os.path.abspath, files):
    h, cam, _ = T.load(f); s = bpy.context.scene; T.put('all', True); name = os.path.basename(f)[:-7]; game = picture(f + '.particles.gz.game.png')[::-1]  # OpenGL starts at the bottom
    for o in [o for o in s.objects if o not in (cam, cam.parent) and not o.name.startswith('Particle')]: bpy.data.objects.remove(o)  # their visibility is animated
    r = s.render; r.engine = engine; r.resolution_y, r.resolution_x = game.shape[:2]; r.resolution_percentage = 100; r.image_settings.file_format = 'PNG'; r.image_settings.color_mode = 'RGB'; r.dither_intensity = 0
    s.cycles.samples, s.cycles.pixel_filter_type, s.cycles.use_adaptive_sampling = 4, 'GAUSSIAN', False; s.cycles.filter_width = r.filter_size = .01; s.eevee.taa_render_samples = 64
    s.world.node_tree.nodes['Background'].inputs[0].default_value = (*[h._linear(v / 255) for v in (127, 153, 102)], 1); best = None; samples = len(h.read_replay(f)['info']['verticalFovDegrees']); step = (s.frame_end - s.frame_start) / (samples - 1)
    for k in range(0, samples, 5):
        s.frame_set(round(s.frame_start + k * step)); r.filepath = os.path.join(out, f'{name}_{engine[:3]}_{k}.png'); bpy.ops.render.render(write_still=True); ours = picture(r.filepath); d = np.abs(ours - game).max(2)
        if best is None or (d > 8).sum() < best[0]:
            if best: os.remove(best[2])
            best = (d > 8).sum(), k, r.filepath, d, ours
        else: os.remove(r.filepath)
    _, k, path, d, ours = best; back = np.array([127, 153, 102]); on = (np.abs(game - back).max(2) > 0) | (np.abs(ours - back).max(2) > 0); n = [int((d > v).sum()) for v in (0, 1, 2, 4, 8, 16, 32)]
    move = min((np.abs(np.roll(ours, (dy, dx), (0, 1)) - game).mean(), abs(dx) + abs(dy), dx, dy) for dx in (-1, 0, 1) for dy in (-1, 0, 1)); ok = n[4] < .02 * on.sum() and move[1] == 0; bad += not ok
    print('PASS' if ok else 'FAIL', engine, name, f'moment {k}: {on.sum()} pixels with particles; differ by more than 0 1 2 4 8 16 32 of 255: {n}; best match shifted by {move[2:]} px', flush=True)
print('SUMMARY', 'ALL PASSED' if not bad else 'FAILED'); sys.exit(2 if bad else 0)
