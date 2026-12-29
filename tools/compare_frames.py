"""Compare in-game screenshots with Blender renders: finds the pixel shift that best aligns their edges.

blender --background --python tools/compare_frames.py -- ingame.png render.png [ingame.png render.png ...] out.png
Writes a side-by-side sheet to out.png. A shift of (0, 0) means the camera, blocks and players line up.
"""
import sys
import bpy
import numpy as np


def load(p):
    i = bpy.data.images.load(p)
    a = np.array(i.pixels[:], dtype=np.float32).reshape(i.size[1], i.size[0], 4)[..., :3]
    return a


def edges(a):
    g = a.mean(2)
    e = np.hypot(*np.gradient(g))
    e = np.minimum(e / (e.mean() * 4), 1)
    return e - e.mean()


*files, out = sys.argv[sys.argv.index("--") + 1:]
rows = []
for a, b in zip(files[::2], files[1::2]):
    x, y = load(a), load(b)
    if x.shape != y.shape:
        raise SystemExit(f"size mismatch {x.shape} {y.shape}")
    ex, ey = edges(x), edges(y)
    c = np.fft.ifft2(np.fft.fft2(ex) * np.conj(np.fft.fft2(ey))).real / np.sqrt((ex ** 2).sum() * (ey ** 2).sum())
    dy, dx = np.unravel_index(c.argmax(), c.shape)
    dy, dx = (int((d + n // 2) % n - n // 2) for d, n in ((dy, c.shape[0]), (dx, c.shape[1])))
    away = c.copy(); away[:4], away[-4:], away[:, :4], away[:, -4:] = -1, -1, -1, -1
    print(f"SHIFT {a.split('/')[-1]}: dx {dx} dy {dy} px, correlation {c.max():.3f} (best elsewhere {away.max():.3f})")
    d = np.abs(x - y).max(2) * 255
    print(f"COLOUR {a.split('/')[-1]}: median difference {np.median(d):.0f}/255, "
          f"{(d <= 16).mean() * 100:.0f}% of pixels within 16, mean game {x.mean() * 255:.0f} blender {y.mean() * 255:.0f}")
    rows.append(np.concatenate([x, y], 1))
sheet = np.concatenate(rows[::-1], 0)
img = bpy.data.images.new("sheet", sheet.shape[1], sheet.shape[0])
img.pixels = np.concatenate([sheet, np.ones(sheet.shape[:2] + (1,), np.float32)], 2).ravel()
img.filepath_raw, img.file_format = out, "PNG"
img.save()
