"""Blender helper: crop the same area from images and stack the pairs, enlarged. crop_pairs.py -- out.png scale img:x0,y0,x1,y1 ..."""
import sys
import bpy, numpy as np
out, scale, *items = sys.argv[sys.argv.index("--") + 1:]
def load(p):
    i = bpy.data.images.load(p); w, h = i.size
    a = np.empty(w * h * 4, np.float32); i.pixels.foreach_get(a)
    return a.reshape(h, w, 4)[::-1]
tiles = []
for it in items:
    p, box = it.rsplit(":", 1); x0, y0, x1, y1 = map(int, box.split(","))
    tiles.append(load(p)[y0:y1, x0:x1].repeat(int(scale), 0).repeat(int(scale), 1))
rows = []
for a, b in zip(tiles[::2], tiles[1::2]):
    rows.append(np.concatenate([a, b], 1))
w = max(r.shape[1] for r in rows)
rows = [np.pad(r, ((0, 6), (0, w - r.shape[1]), (0, 0)), constant_values=1) for r in rows]
r = np.concatenate(rows)[::-1]
i = bpy.data.images.new("o", w, r.shape[0]); i.pixels.foreach_set(np.ascontiguousarray(r, np.float32).ravel()); i.filepath_raw = out; i.file_format = "PNG"; i.save()
