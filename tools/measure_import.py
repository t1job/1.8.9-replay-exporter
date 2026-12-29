"""Import a .replay with the official add-on and the helper; print time and peak memory. -- file.replay [fps]"""
import addon_utils, bpy, ctypes, importlib.util, os, sys, time

path, *rest = sys.argv[sys.argv.index('--') + 1:]


class Memory(ctypes.Structure):
    _fields_ = [('cb', ctypes.c_ulong), ('faults', ctypes.c_ulong)] + [(n, ctypes.c_size_t) for n in (
        'PeakWorkingSetSize', 'WorkingSetSize', 'a', 'b', 'c', 'd', 'PagefileUsage', 'PeakPagefileUsage')]


def memory():
    m = Memory(); m.cb = ctypes.sizeof(m)
    k = ctypes.windll.kernel32; k.GetCurrentProcess.restype = ctypes.c_void_p
    k.K32GetProcessMemoryInfo(ctypes.c_void_p(k.GetCurrentProcess()), ctypes.byref(m), m.cb)
    return f'now {m.WorkingSetSize >> 20} MB, peak {m.PeakWorkingSetSize >> 20} MB'


for o in list(bpy.data.objects):
    bpy.data.objects.remove(o)
sc = bpy.context.scene
sc.render.fps, sc.render.fps_base = int(rest[0]) if rest else 60, 1
addon_utils.extensions_refresh()
addon_utils.enable('bl_ext.user_default.worldexport_blender', default_set=False)
print('MEASURE empty', memory())
t = time.time(); bpy.ops.worldexport.import_replay(filepath=path)
print(f'MEASURE add-on {time.time() - t:.1f} s,', memory())
s = importlib.util.spec_from_file_location('h', os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), 'blender', 'setup_replay_camera.py'))
h = importlib.util.module_from_spec(s); s.loader.exec_module(h)
t = time.time(); h.setup(path)
print(f'MEASURE helper {time.time() - t:.1f} s,', memory())
keys = 0
for a in bpy.data.actions:
    for layer in a.layers:
        for strip in layer.strips:
            for bag in strip.channelbags:
                keys += sum(len(c.keyframe_points) for c in bag.fcurves)
print('MEASURE keyframes', keys, 'objects', len(bpy.data.objects), 'faces', sum(len(m.polygons) for m in bpy.data.meshes))
a, b = sc.frame_start, sc.frame_end
t = time.time(); n = 0
while time.time() - t < 6:  # frame changes alone, without drawing
    sc.frame_set(a + (n * 1) % (b - a)); n += 1
print(f'MEASURE playback {n / (time.time() - t):.1f} frame changes per second, frames {a} to {b}')
