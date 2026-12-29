"""Headless check: import a .replay with the unmodified official add-on and compare the scene with the file's data.

blender --background --python-exit-code 3 --python tools/verify_in_blender.py -- file.replay out_prefix [samples to render...]
Needs BLENDER_USER_RESOURCES to point at a profile that has the official add-on installed.
"""
import importlib.util, io, json, math, os, struct, sys, time, zipfile
import addon_utils, bpy
import numpy as np
from mathutils import Matrix, Quaternion, Vector

path, out, *shots = sys.argv[sys.argv.index("--") + 1:]
C = Matrix(((1, 0, 0, 0), (0, 0, -1, 0), (0, 1, 0, 0), (0, 0, 0, 1)))


def read_anim(b):
    """Independent reader, written from the format description."""
    f, res = io.BytesIO(b), {}
    get = lambda fmt: struct.unpack(">" + fmt, f.read(struct.calcsize(">" + fmt)))
    for _ in range(get("i")[0]):
        name = f.read(get("H")[0]).decode()
        fmt, start, n = get("bii")
        ch = (0, 3, 7, 10)[fmt]
        data = [get(f"{n}f") for _ in range(ch)]
        if not ch:  # nothing moves: the pose before it holds
            held = res[name][start - 1]
            res[name].update((start + i, held) for i in range(n))
            continue
        for i in range(n):
            res.setdefault(name, {})[start + i] = [c[i] for c in data]
    return res


for o in list(bpy.data.objects):
    bpy.data.objects.remove(o)
sc = bpy.context.scene
sc.render.fps, sc.render.fps_base = 60, 1
addon_utils.extensions_refresh()
addon_utils.enable("bl_ext.user_default.worldexport_blender", default_set=False)
t0 = time.time()
print("RESULT", bpy.ops.worldexport.import_replay(filepath=path))
print(f"IMPORT {time.time() - t0:.1f} s")
z = zipfile.ZipFile(path)
parents = json.loads(z.read("entities.json"))
ents = {e: read_anim(z.read(e + ".anim")) for e in parents}
world = json.loads(z.read("world.json"))
fail = []


def check(name, ok, detail=""):
    print("PASS" if ok else "FAIL", name, detail)
    if not ok:
        fail.append(name)


check("all entities imported", all(e in bpy.data.objects for e in ents), len(ents))
check("all world meshes imported", all(w in bpy.data.objects for w in world), len(world))
check("all textures loaded", all(i.size[0] > 0 for i in bpy.data.images if i.name != "Render Result"), len(bpy.data.images))

spec = importlib.util.spec_from_file_location("h", os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                                                              "blender", "setup_replay_camera.py"))
h = importlib.util.module_from_spec(spec)
spec.loader.exec_module(h)
t0 = time.time()
cam = h.setup(path, shadows=os.environ.get("SHADOWS", "MINECRAFT"))
print(f"IMPORT helper {time.time() - t0:.1f} s")
info = json.loads(z.read("camera_info.json"))

err = dict.fromkeys(("root position", "vertex position", "camera position", "camera direction", "fov", "part shown while the game does not draw it",
                     "part hidden while the game draws it"), 0.0)
seen_visible = set()
n_verts = 0
total = len(info["verticalFovDegrees"])


def obj_parts(entity, cache={}):
    if entity not in cache:
        res = cache[entity] = {}
        for line in z.read(entity + ".obj").decode().splitlines():
            t = line.split()
            if t[0] == "g":
                cur = res.setdefault(t[1], [])
            elif t[0] == "v":
                cur.append(tuple(map(float, t[1:4])))
    return cache[entity]


def trs(v):
    v = list(v) + [1, 0, 0, 0, 1, 1, 1][len(v) - 3:]
    return Matrix.LocRotScale(Vector(v[:3]), Quaternion(v[3:7]), Vector(v[7:10]))


def chain(entity, part, s):
    """Matrix of a part from the file alone: entity position, then every bone from the root down."""
    if part == "transform":
        return trs(ents[entity][part][s])
    return chain(entity, parents[entity].get(part, "transform"), s) @ trs(ents[entity][part][s])


t0 = time.time()
for s in range(0, total, max(13, total // 120)):  # long exports are covered evenly
    sc.frame_set(s * 3)
    dg = bpy.context.evaluated_depsgraph_get()
    cv = ents["Camera"]["transform"][s]
    m = cam.matrix_world
    err["camera position"] = max(err["camera position"], (m.translation - C @ Vector(cv[:3])).length)
    # stored rotation is q * RotX(90), so -Z of the original view is q*(0,0,-1) = stored * RotX(-90) * (0,0,-1)
    look = Quaternion(cv[3:7]) @ Quaternion((1, 0, 0), -math.pi / 2) @ Vector((0, 0, -1))
    err["camera direction"] = max(err["camera direction"], (m.to_quaternion() @ Vector((0, 0, -1)) - C.to_3x3() @ look).length)
    err["fov"] = max(err["fov"], abs(math.degrees(cam.data.evaluated_get(dg).angle_y) - info["verticalFovDegrees"][s]))
    for e, a in ents.items():
        if e == "Camera" or s not in a["transform"]:
            continue
        rig = bpy.data.objects[e]
        err["root position"] = max(err["root position"], (rig.matrix_world.translation - C @ Vector(a["transform"][s])).length)
        # The strictest test: every deformed vertex Blender would render, against OBJ vertex * recorded matrices
        for o in rig.children_recursive:
            if o.type != "MESH":
                continue
            if o.hide_viewport and info["spectating"][s] in (e, e.replace("_shadow", "")):
                continue  # hidden on purpose, and Blender does not update hidden objects
            ev = o.evaluated_get(dg)
            got = np.array([ev.matrix_world @ v.co for v in ev.data.vertices])
            groups = [g.name for g in o.vertex_groups]
            src = {}
            for part, verts in obj_parts(e).items():
                if part in groups and s in a[part]:
                    src[part] = np.array([(C @ chain(e, part, s)) @ Vector(v) for v in verts])
                    seen_visible.add((e, part))
                elif part in groups and any(groups[g.group] == part for v in o.data.vertices for g in v.groups):
                    err["part shown while the game does not draw it"] += not o.hide_render
            used = {groups[g.group] for v in o.data.vertices for g in v.groups}
            for part in used & set(src):
                idx = [v.index for v in o.data.vertices if any(groups[g.group] == part for g in v.groups)]
                d = np.linalg.norm(got[idx][:, None] - src[part][None], axis=2)
                off = max(d.min(1).max(), d.min(0).max())
                if off > err["vertex position"]:
                    err["vertex position"] = off
                    if off > 1e-3:
                        print("OFF", s, e, part, o.name, off)
                n_verts += len(idx)
                err["part hidden while the game draws it"] += o.hide_render
for k, v in err.items():
    check(k, v < (0.01 if k == "fov" else 1e-3), f"max error {v:.2e}")
if any(o.type == "ARMATURE" for o in bpy.data.objects): check("vertices were compared", n_verts > 0, n_verts)
if fail:
    print("rig example", [(o.name, o.type, [c.name for c in o.children]) for o in bpy.data.objects if o.type == "ARMATURE"][:1])

sc.render.resolution_x, sc.render.resolution_y = 854, 480
sc.render.engine = "CYCLES"
sc.cycles.samples, sc.cycles.device = 16, "CPU"
if not info.get("minecraftShading"):  # otherwise the helper has set up the Minecraft look
    sc.world = sc.world or bpy.data.worlds.new("w")
    sc.world.use_nodes = True
    sc.world.node_tree.nodes["Background"].inputs[0].default_value = (0.55, 0.7, 1, 1)
    sc.view_settings.view_transform = "Standard"
timed = {w: m for w, m in world.items() if "startTick" in m or "endTick" in m}
bad = 0
for w, m in timed.items():
    a, b = m.get("startTick", 0), m.get("endTick", 10 ** 9)
    for t, want in ((a - 1, False), (a, True), (min(b, total), True), (b + 1, False)):
        if 0 <= t <= total:
            sc.frame_set(t * 3)
            bad += (not bpy.data.objects[w].hide_render) != want
check("timed meshes appear and disappear on their tick", bad == 0, f"{len(timed)} meshes, {bad} wrong")
print("STATS", "objects", len(bpy.data.objects), "faces", sum(len(o.data.polygons) for o in bpy.data.objects if o.type == "MESH"),
      "materials", len(bpy.data.materials), "images", len(bpy.data.images))
for s in shots:
    sc.frame_set(int(s) * 3)
    sc.render.filepath = f"{out}_{s}.png"
    bpy.ops.render.render(write_still=True)
print("SUMMARY", "FAILED " + ", ".join(fail) if fail else "ALL PASSED")
sys.exit(3 if fail else 0)
