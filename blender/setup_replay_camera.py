"""Helper for .replay files exported from Minecraft 1.8.9 with Replay Export 1.8.9. Tested with Blender 5.3.1.

The official add-on (World Export 1.5.1) imports the world, the players and the camera path. This helper finishes the scene:
- a real Blender camera on the path, with the recorded field of view; the spectated player is hidden from its own view
- the poses captured between two samples, so motion has 60 poses per second instead of 20
- a second camera with what one player saw, if the file was exported with a first-person camera
- the light, shading, hurt flash and shadows of the game ("Minecraft look"; turn it off to light the scene yourself)
It works beside the add-on and does not change it.

Install: Edit > Preferences > Add-ons > Install from Disk, and pick the helper's .zip (or this file). Then use
    File > Import > Minecraft 1.8.9 Replay, ready to render     does everything in one step
    File > Import > Set Up Imported Minecraft 1.8.9 Replay      if you already imported the file with the add-on
To switch between the two cameras or cut from one to the other: 3D view > sidebar (N) > Replay.
Without installing: import with the add-on, open this file in the Text Editor, press Run Script, pick the same file.
From a script: import this module and call setup(path).
"""
import json
import math
import os
import re
import struct
import traceback
import zipfile
import zlib

import bpy
import mathutils
import numpy as np

bl_info = {
    "name": "Replay Export 1.8.9 Helper",
    "author": "Replay Export 1.8.9",
    "version": (1, 0, 0),
    "blender": (5, 3, 0),
    "location": "File > Import",
    "description": "Camera, light and 60 poses per second for replays from Minecraft 1.8.9",
    "category": "Import-Export",
}
TESTED = (5, 3)
MARK = "replay189"  # custom property on everything that is already set up
FIRST = "replay189_first_person"  # on each first-person camera: its number, which the hiding of that player's body looks for
OTHER = "replay189_other_camera"  # on each first-person camera: the camera of the ReplayMod path


class SetupError(RuntimeError):
    """A problem the user can solve. The scene has not been changed."""


def _ranges(flags):
    start = None
    for i, on in enumerate(list(flags) + [False]):
        if on and start is None:
            start = i
        elif not on and start is not None:
            yield start, i
            start = None


def _hide(obj, first, last):
    """Hide obj for first <= frame < last, keeping its own visibility animation outside that range."""
    scene = bpy.context.scene
    for prop in ("hide_render", "hide_viewport"):
        scene.frame_set(math.ceil(last))
        after = getattr(obj, prop)
        if obj.animation_data and obj.animation_data.action:
            for frame in range(math.floor(first), math.ceil(last)):
                try:
                    obj.keyframe_delete(prop, frame=frame)
                except RuntimeError:  # no key on this frame
                    pass
        setattr(obj, prop, True)
        obj.keyframe_insert(prop, frame=first)
        setattr(obj, prop, after)
        obj.keyframe_insert(prop, frame=last)


def _linear(c):
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


# Bits of a material in entity_info.json, see Draw.Surface in the exporter
GLINT, GLOW, FLAT, NO_TINT, ADDITIVE, BLEND, HALF = 1, 2, 4, 8, 16, 32, 64
GLINT_COLOR = 0.3, 0.07, 0.65  # what the game's purple shine adds at full strength
MEDIUM = 0.2  # display value of a typical, rather dark background
SUN_SHARE = 0.45  # part of the brightness that a real shadow takes away


class _Nodes:
    """Small helper to write shader maths."""

    def __init__(self, tree):
        self.tree = tree

    def new(self, kind, **settings):
        n = self.tree.nodes.new(kind)
        for k, v in settings.items():
            setattr(n, k, v)
        return n

    def feed(self, socket, value):
        if isinstance(value, bpy.types.NodeSocket):
            self.tree.links.new(value, socket)
        else:
            socket.default_value = value

    def math(self, op, *args, clamp=False):
        n = self.new("ShaderNodeMath", operation=op, use_clamp=clamp)
        for i, a in enumerate(args):
            self.feed(n.inputs[i], a)
        return n.outputs[0]

    def dot(self, a, b):
        n = self.new("ShaderNodeVectorMath", operation="DOT_PRODUCT")
        self.feed(n.inputs[0], a)
        self.feed(n.inputs[1], b)
        return n.outputs["Value"]

    def attribute(self, name):
        return self.new("ShaderNodeAttribute", attribute_type="OBJECT", attribute_name=name)

    def split(self, color):
        n = self.new("ShaderNodeSeparateColor")
        self.feed(n.inputs[0], color)
        return n.outputs[:3]

    def srgb(self, x):
        high = self.math("SUBTRACT", self.math("MULTIPLY", self.math("POWER", x, 1 / 2.4), 1.055), 0.055)
        low = self.math("MULTIPLY", x, 12.92)
        return self.pick(self.math("GREATER_THAN", x, 0.0031308), low, high)

    def linear(self, x):
        high = self.math("POWER", self.math("DIVIDE", self.math("ADD", x, 0.055), 1.055), 2.4)
        low = self.math("DIVIDE", x, 12.92)
        return self.pick(self.math("GREATER_THAN", x, 0.04045), low, high)

    def pick(self, f, a, b):
        n = self.new("ShaderNodeMix", data_type="FLOAT")
        self.feed(n.inputs[0], f)
        self.feed(n.inputs[2], a)
        self.feed(n.inputs[3], b)
        return n.outputs[0]


def _entity_group(flags):
    """Minecraft 1.8.9's fixed-function entity lighting as a node group: two lamps, hurt tint, light level."""
    name = f"Minecraft entity light {flags & (GLOW | FLAT | NO_TINT | ADDITIVE | HALF)}"
    if name in bpy.data.node_groups:
        return bpy.data.node_groups[name]
    tree = bpy.data.node_groups.new(name, "ShaderNodeTree")
    tree.interface.new_socket("Color", in_out="INPUT", socket_type="NodeSocketColor")
    tree.interface.new_socket("Color", in_out="OUTPUT", socket_type="NodeSocketColor")
    n = _Nodes(tree)
    source, sink = n.new("NodeGroupInput"), n.new("NodeGroupOutput")
    color = [n.srgb(c) for c in n.split(source.outputs[0])]
    if not flags & FLAT:
        geometry = n.new("ShaderNodeNewGeometry")
        side = n.math("SUBTRACT", 1.0, n.math("MULTIPLY", geometry.outputs["Backfacing"], 2.0))
        shade = 0.4
        for lamp in ((0.2, 0.7, 1.0), (-0.2, -0.7, 1.0)):  # RenderHelper's LIGHT0_POS and LIGHT1_POS in Blender axes
            length = math.sqrt(sum(v * v for v in lamp))
            facing = n.math("MULTIPLY", n.dot(geometry.outputs["True Normal"], tuple(v / length for v in lamp)), side)
            shade = n.math("ADD", shade, n.math("MULTIPLY", n.math("MAXIMUM", facing, 0.0), 0.3 if flags & HALF else 0.6))
        shade = n.math("MINIMUM", shade, 1.0)
        color = [n.math("MULTIPLY", c, shade) for c in color]
    if not flags & NO_TINT:
        overlay, amount = n.attribute("mc_overlay"), n.attribute("mc_overlay_amount")
        color = [n.pick(amount.outputs["Fac"], c, o) for c, o in zip(color, n.split(overlay.outputs["Color"]))]
    if not flags & GLOW:
        color = [n.math("MULTIPLY", c, l) for c, l in zip(color, n.split(n.attribute("mc_light").outputs["Color"]))]
    out = n.new("ShaderNodeCombineColor")
    for i, c in enumerate(color):
        if flags & ADDITIVE:  # the game adds display values, Blender adds light: right for a medium background
            c = n.math("SUBTRACT", n.linear(n.math("ADD", c, MEDIUM)), _linear(MEDIUM))
        else:
            c = n.linear(c)
        n.feed(out.inputs[i], c)
    n.feed(sink.inputs[0], out.outputs[0])
    return tree


def _entity(mat, flags, sun):
    """Entity materials: unlit, but coloured by the entity's own light level, which follows it through the world."""
    tree = mat.node_tree
    shader = next((n for n in tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
    output = next((n for n in tree.nodes if n.type == "OUTPUT_MATERIAL"), None)
    if not shader or not output:
        return
    n = _Nodes(tree)
    source = lambda s: shader.inputs[s].links[0].from_socket if shader.inputs[s].is_linked else shader.inputs[s].default_value
    clear, mix = n.new("ShaderNodeBsdfTransparent"), n.new("ShaderNodeMixShader")
    if flags is None:  # the round shadow: black, as strong as the game draws it on this ground
        dark = n.new("ShaderNodeEmission")
        dark.inputs["Color"].default_value = (0, 0, 0, 1)
        # The game mixes display values, Blender mixes light: undo and redo the power around the game's strength
        half = n.math("SUBTRACT", 1.0, n.math("POWER", n.math("SUBTRACT", 1.0, source("Alpha")), 1 / 2.2))
        alpha = n.math("MULTIPLY", half, n.attribute("mc_shadow").outputs["Fac"], clamp=True)
        n.feed(mix.inputs[0], n.math("SUBTRACT", 1.0, n.math("POWER", n.math("SUBTRACT", 1.0, alpha), 2.2)))
        surface = dark.outputs[0]
    else:
        group = n.new("ShaderNodeGroup", node_tree=_entity_group(flags))
        n.feed(group.inputs[0], source("Base Color"))
        color = group.outputs[0]
        if flags & GLINT:
            strength, both = n.srgb(source("Emission Strength")), n.new("ShaderNodeCombineColor")
            for i, (c, g) in enumerate(zip(n.split(color), GLINT_COLOR)):
                g = n.math("MULTIPLY", g, strength)  # added to display values, as in the game
                n.feed(both.inputs[i], n.linear(n.math("ADD", n.srgb(c), g, clamp=True)))
            color = both.outputs[0]
        n.feed(mix.inputs[0], source("Alpha"))
        surface = _shader(n, color, sun)
        if flags & ADDITIVE:
            mat.surface_render_method = "BLENDED"  # EEVEE's dithering would drop the glow
            add = n.new("ShaderNodeAddShader")
            n.feed(add.inputs[0], surface)
            n.feed(add.inputs[1], clear.outputs[0])
            surface = add.outputs[0]
    n.feed(mix.inputs[1], clear.outputs[0])
    n.feed(mix.inputs[2], surface)
    n.feed(output.inputs["Surface"], mix.outputs[0])
    mat.cycles.emission_sampling = "NONE"


def _shader(n, color, sun):
    """Shows a finished colour as it is, or lets the Sun lamp provide part of it so that shadows appear."""
    emission = n.new("ShaderNodeEmission")
    n.feed(emission.inputs["Color"], color)
    if not sun:
        return emission.outputs[0]
    emission.inputs["Strength"].default_value = 1 - SUN_SHARE
    diffuse, dim, add = n.new("ShaderNodeBsdfDiffuse"), n.new("ShaderNodeVectorMath", operation="SCALE"), n.new("ShaderNodeAddShader")
    n.feed(dim.inputs[0], color)
    dim.inputs["Scale"].default_value = SUN_SHARE
    n.feed(diffuse.inputs["Color"], dim.outputs[0])
    n.feed(add.inputs[0], emission.outputs[0])
    n.feed(add.inputs[1], diffuse.outputs[0])
    return add.outputs[0]


def _key(obj, name, rows, frame, width):
    """Animate a custom property in steps; rows are [sample, value...]."""
    for i, (sample, *value) in enumerate(rows):
        obj[name] = value if width > 1 else value[0]
        if len(rows) > 1:
            obj.keyframe_insert(f'["{name}"]', frame=frame(sample))
    if len(rows) < 2:
        return
    data = obj.animation_data
    for curve in data.action.layers[0].strips[0].channelbag(data.action_slot).fcurves:
        if curve.data_path == f'["{name}"]':
            curve.keyframe_points.foreach_set("interpolation", [0] * len(curve.keyframe_points))


def _utf(b, i):
    n = struct.unpack_from(">H", b, i)[0]
    return b[i + 2:i + 2 + n].decode(), i + 2 + n


def smooth_motion(b, frame, steps):
    """Adds the poses that were captured between two samples as keyframes. They are the game's own, 60 per second.

    Only stretches where a straight line between two samples would be visibly wrong have any.
    """
    entities, i, added = struct.unpack_from(">i", b)[0], 4, 0
    for _ in range(entities):
        name, i = _utf(b, i)
        parts = struct.unpack_from(">i", b, i)[0]; i += 4
        rig = next((r for r in reversed(_rigs(name)) if r.animation_data and r.animation_data.action), None)
        curves = {}
        if rig:
            data = rig.animation_data
            curves = {(c.data_path, c.array_index): c
                      for c in data.action.layers[0].strips[0].channelbag(data.action_slot).fcurves}
        for _ in range(parts):
            part, i = _utf(b, i)
            n, channels = struct.unpack_from(">ii", b, i); i += 8
            times = frame(np.frombuffer(b, ">i4", n, i) / steps); i += 4 * n
            values = np.frombuffer(b, ">f4", n * channels, i).reshape(channels, n).astype(np.float32); i += 4 * n * channels
            prefix = f'pose.bones["{part}"].'
            if part == "transform":  # the add-on turns the entity itself, not its bones, from y up to z up
                prefix = ""
                values = values[[0, 2, 1, 3, 4, 6, 5][:channels]]
                values[1::4] *= -1
            paths = [("location", k) for k in range(3)] + [("rotation_quaternion", k) for k in range(4)] + [("scale", k) for k in range(3)]
            for (path, k), extra in zip(paths, values):
                curve = curves.get((prefix + path, k))
                if curve is None:
                    continue
                points = curve.keyframe_points
                old = np.empty(len(points) * 2, np.float32)
                points.foreach_get("co", old)
                co = np.concatenate([old.reshape(-1, 2), np.stack([times, extra], 1).astype(np.float32)])
                co = co[np.argsort(co[:, 0], kind="stable")]
                points.add(n)
                points.foreach_set("co", co.ravel())
                points.foreach_set("interpolation", np.ones(len(co), np.int32))  # linear
                curve.update()
                added += n
    return added


_found = {}


def _find_rigs(collection):
    """Several replays can be in one scene; the add-on gives each import its own collection."""
    _found.clear()
    for o in collection.all_objects:
        if o.type in {"ARMATURE", "EMPTY"}:
            _found.setdefault(re.sub(r"\.\d{3}$", "", o.name), []).append(o)


def _rigs(name):
    return _found.get(name, [])


def entity_light(info, frame, shadows):
    for name, data in info["entities"].items():
        overlay = data.get("overlay", [])
        if overlay and overlay[0][0] > data["light"][0][0]:
            overlay = [[data["light"][0][0], 0, 0, 0, 0]] + overlay
        for rig in _rigs(name):
            for obj in rig.children_recursive:
                if obj.type != "MESH":
                    continue
                _key(obj, "mc_light", data["light"], frame, 3)
                _key(obj, "mc_overlay", [r[:4] for r in overlay] or [[0, 0, 0, 0]], frame, 3)
                _key(obj, "mc_overlay_amount", [[r[0], float(r[4])] for r in overlay] or [[0, 0.0]], frame, 1)
    for name, strength in info["shadows"].items():
        for rig in _rigs(name):
            for obj in rig.children_recursive:
                _key(obj, "mc_shadow", [[r[0], float(r[1])] for r in strength], frame, 1)
                if shadows != "MINECRAFT":
                    if obj.animation_data and obj.animation_data.action:
                        obj.animation_data_clear()
                    obj.hide_render = obj.hide_viewport = True


def _unlit(mat, cull, sun=False):
    tree = mat.node_tree
    shader = next((n for n in tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
    output = next((n for n in tree.nodes if n.type == "OUTPUT_MATERIAL"), None)
    if not shader or not output:
        return
    clear = tree.nodes.new("ShaderNodeBsdfTransparent")
    mix = tree.nodes.new("ShaderNodeMixShader")
    n = _Nodes(tree)
    source = lambda s: shader.inputs[s].links[0].from_socket if shader.inputs[s].is_linked else shader.inputs[s].default_value
    surface = _shader(n, source("Base Color"), sun)
    n.feed(mix.inputs["Fac"], source("Alpha"))
    if cull:  # like the game, hide faces seen from behind (the far side of glass, ice, leaves)
        geometry = tree.nodes.new("ShaderNodeNewGeometry")
        front = tree.nodes.new("ShaderNodeMath")
        front.operation, front.use_clamp = "SUBTRACT", True
        fac = mix.inputs["Fac"]
        if fac.is_linked:
            tree.links.new(fac.links[0].from_socket, front.inputs[0])
        else:
            front.inputs[0].default_value = fac.default_value
        tree.links.new(geometry.outputs["Backfacing"], front.inputs[1])
        tree.links.new(front.outputs[0], fac)
    tree.links.new(clear.outputs[0], mix.inputs[1])
    tree.links.new(surface, mix.inputs[2])
    tree.links.new(mix.outputs[0], output.inputs["Surface"])
    mat.cycles.emission_sampling = "NONE"


def _add_sun(info):
    """A Sun lamp where the game's sun (at night the moon) stands, tilted a little so noon shadows are visible."""
    a = info.get("celestialAngle", 0) * 2 * math.pi
    x, up = -math.sin(a), math.cos(a)
    if up < 0:
        x, up = -x, -up
    direction = mathutils.Vector((x, 0.35, max(up, 0.35))).normalized()
    # EEVEE runs out of shadow memory on whole maps with its usual 512 MB and would leave shadows out.
    eevee = bpy.context.scene.eevee
    if int(eevee.shadow_pool_size) < 1024:
        eevee.shadow_pool_size = "1024"
    lamp = bpy.data.lights.new("Minecraft Sun", "SUN")
    lamp.angle = math.radians(0.5)
    lamp.energy = math.pi / direction.z  # ground in the sun keeps the brightness it has in the game
    sun = bpy.data.objects.new("Minecraft Sun", lamp)
    sun.rotation_mode = "QUATERNION"
    sun.rotation_quaternion = direction.to_track_quat("Z", "Y")
    bpy.context.scene.collection.objects.link(sun)
    return sun


def _only_entities_cast(sun, info):
    """The world's own shade is already in its exported light, and arenas often lie under a lobby or a roof."""
    casters = bpy.data.collections.new("Minecraft Shadow Casters")
    for name in info["entities"]:
        for rig in _rigs(name):
            for obj in rig.children_recursive:
                if obj.type == "MESH" and obj.name not in casters.objects:
                    casters.objects.link(obj)
    sun.light_linking.blocker_collection = casters


def minecraft_look(names, materials, info, entities, sun=False):
    flags = entities["materials"] if entities else {}
    for mat in materials:
        name = re.sub(r"\.\d{3}$", "", mat.name)
        if mat.node_tree and name in names and MARK not in mat:
            mat[MARK] = "SUN" if sun else "MINECRAFT"
            if name in flags or name == "ent_shadow":
                _entity(mat, flags.get(name), sun)
            else:
                _unlit(mat, re.match(r"world|anim_", name) and not name.endswith("_2s"), sun)
    scene = bpy.context.scene
    scene.world = scene.world or bpy.data.worlds.new("World")
    scene.world.use_nodes = True
    background = scene.world.node_tree.nodes.get("Background")
    if background:
        background.inputs[0].default_value = (*map(_linear, info["skyColor"]), 1)
        background.inputs[1].default_value = 1
        if sun:  # the sky is a backdrop here, not a lamp
            path = scene.world.node_tree.nodes.new("ShaderNodeLightPath")
            scene.world.node_tree.links.new(path.outputs["Is Camera Ray"], background.inputs[1])
    if sun:
        lamp = _add_sun(info)
        if entities:
            _only_entities_cast(lamp, entities)
        scene.cycles.diffuse_bounces = 0
    scene.view_settings.view_transform = "Standard"
    scene.cycles.use_denoising = False  # nothing is noisy without lamps, and it would smear the pixels
    scene.cycles.transparent_max_bounces = max(32, scene.cycles.transparent_max_bounces)


def read_replay(path):
    """Reads everything the helper needs, so that a bad file is noticed before the scene changes."""
    path = bpy.path.abspath(path or "")
    if not path or os.path.isdir(path):
        raise SetupError("Pick a .replay file")
    if not os.path.isfile(path):
        raise SetupError(f"File not found: {path}")
    if path.lower().endswith(".mcpr"):
        raise SetupError("This is a ReplayMod recording. Export it in Minecraft first and pick the .replay file")
    try:
        with zipfile.ZipFile(path) as z:
            files = set(z.namelist())
            if "meta.json" not in files or "entities.json" not in files:
                raise SetupError("This is not a .replay file")
            if "camera_info.json" not in files:
                raise SetupError("This file was not made by Replay Export 1.8.9. Import it with the official add-on alone")
            r = {
                "info": json.loads(z.read("camera_info.json")),
                "names": list(json.loads(z.read("entities.json"))),
                "entities": json.loads(z.read("entity_info.json")) if "entity_info.json" in files else None,
                "between": z.read("between_samples.bin") if "between_samples.bin" in files else None,
                "materials": {line[7:].strip() for f in files if f.endswith(".mtl")
                              for line in z.read(f).decode().splitlines() if line.startswith("newmtl ")},
                "first": read_first_person(z, files),
            }
            fov = r["info"]["verticalFovDegrees"]
            if not fov or r["between"] and r["info"]["betweenSteps"] < 2:
                raise ValueError("no camera samples")
            return r
    except (zipfile.BadZipFile, zlib.error, EOFError, ValueError, KeyError, TypeError, AttributeError) as e:
        raise SetupError(f"The file is damaged or incomplete ({e}). Copy or export it again") from e
    except OSError as e:
        raise SetupError(f"Cannot read the file: {e}") from e


def _find_import(replay):
    """The camera Empty of the import that belongs to this file and has not been set up yet."""
    cameras = [o for o in bpy.context.scene.objects if o.type == "EMPTY" and re.sub(r"\.\d{3}$", "", o.name) == "Camera"
               and o.animation_data and o.animation_data.action and o.users_collection]
    fresh = [o for o in cameras if MARK not in o]
    if not cameras:
        raise SetupError("No imported replay in this scene. Import the .replay with the World Export add-on first")
    if not fresh:
        raise SetupError("The replay in this scene is already set up. To choose other options, undo or import it again")
    want = set(replay["names"])
    best, share = None, -1
    for o in fresh:  # the newest one wins if several match equally well
        have = {re.sub(r"\.\d{3}$", "", c.name) for c in o.users_collection[0].all_objects}
        part = len(want & have) / max(1, len(want))
        if part >= share:
            best, share = o, part
    if share < 0.5:
        raise SetupError("This is not the .replay file that was imported. Pick the same file")
    return best


def read_first_person(z, files):
    """The optional first-person camera as rows of x y z, rotation w x y z, field of view; NaN where the player is away."""
    version = json.loads(z.read("extras.json")).get("firstPerson") if "extras.json" in files else None
    if version is None:
        return None
    if version != 1:
        return {"newer": True}
    first = json.loads(z.read("first_person.json"))
    rows = np.frombuffer(z.read("first_person.bin"), ">f8").astype(float)
    if len(rows) != first["poses"] * 8 or first["betweenSteps"] < 1:
        raise ValueError("first-person camera has the wrong length")
    first["rows"] = rows = rows.reshape(-1, 8)
    there = ~np.isnan(rows).any(1)
    if not there.any() or not np.isfinite(rows[there]).all() or not ((rows[there, 7] > 0) & (rows[there, 7] < 180)).all():
        raise ValueError("first-person camera has impossible values")
    first["player"], first["hide"] = str(first["player"]), [str(n) for n in first["hide"]]
    return first


def _curves(owner, path, times, values, interpolation):
    """Fast version of keyframe_insert for whole arrays; values: one row per channel."""
    owner.keyframe_insert(path, frame=times[0])  # creates the action, its slot and the curves
    data = owner.animation_data
    curves = {c.array_index: c for c in data.action.layers[0].strips[0].channelbag(data.action_slot).fcurves if c.data_path == path}
    for k, row in enumerate(values):
        points = curves[k].keyframe_points
        points.add(len(times) - len(points))
        points.foreach_set("co", np.stack([times, row], 1).astype(np.float32).ravel())
        points.foreach_set("interpolation", interpolation)
        curves[k].update()


def _hide_own_body(number, names):
    """The game does not draw the player you look through. One switch follows the scene's camera, however it is changed: by
    hand, by timeline markers or by a script. It is saved in the .blend and works without this helper."""
    tree = bpy.data.node_groups.new("First person: hide own body", "GeometryNodeTree")
    tree.interface.new_socket("Geometry", in_out="INPUT", socket_type="NodeSocketGeometry")
    tree.interface.new_socket("Geometry", in_out="OUTPUT", socket_type="NodeSocketGeometry")
    source, switch, sink = (tree.nodes.new(k) for k in ("NodeGroupInput", "GeometryNodeSwitch", "NodeGroupOutput"))
    switch.input_type = "GEOMETRY"
    tree.links.new(source.outputs[0], switch.inputs["False"])
    tree.links.new(switch.outputs[0], sink.inputs[0])
    driver = switch.inputs["Switch"].driver_add("default_value").driver
    driver.type = "SCRIPTED"
    camera = driver.variables.new()
    camera.name, camera.type = "camera", "CONTEXT_PROP"
    camera.targets[0].context_property = "ACTIVE_SCENE"
    camera.targets[0].data_path = f'camera["{FIRST}"]'
    camera.targets[0].use_fallback_value, camera.targets[0].fallback_value = True, 0  # any other camera
    driver.expression = f"camera == {number}"  # simple enough that Blender runs it without permission for scripts
    tree[FIRST] = number
    for name in names:
        for rig in _rigs(name):
            for part in rig.children_recursive:
                if part.type == "MESH":
                    part.modifiers.new("Hidden in first person", "NODES").node_group = tree


def first_person(first, collection, third, frame, smooth):
    """Adds the camera of one player. Nothing of the camera path is touched."""
    steps, rows = first["betweenSteps"], first["rows"]
    every = 1 if smooth else steps
    index = np.arange(0, len(rows), every)
    index = index[~np.isnan(rows[index, 0])]
    if not len(index):
        return None
    times, rows = frame(index / steps), rows[index]
    # Straight lines between poses, and no movement at all while the player is away
    interpolation = np.where(np.diff(index, append=index[-1] + every) > every, 0, 1).astype(np.int32)
    data = bpy.data.cameras.new("First-Person Camera")
    data.sensor_fit, data.clip_start, data.clip_end = "VERTICAL", 0.05, 1000
    cam = bpy.data.objects.new("First-Person Camera", data)
    collection.objects.link(cam)
    cam.rotation_mode = "QUATERNION"
    # y up to z up, as the add-on does for the camera path
    _curves(cam, "location", times, (rows[:, 0], -rows[:, 2], rows[:, 1]), interpolation)
    _curves(cam, "rotation_quaternion", times, (rows[:, 3], rows[:, 4], -rows[:, 6], rows[:, 5]), interpolation)
    lens = data.sensor_height / 2 / np.tan(np.radians(rows[:, 7]) / 2)
    data.lens = lens[0]
    if np.ptp(rows[:, 7]) > 1e-9:
        _curves(data, "lens", times, [lens], interpolation)
    number = 1 + max((t[FIRST] for t in bpy.data.node_groups if FIRST in t), default=0)
    cam[FIRST], cam[OTHER], cam["player"] = number, third, first["player"]
    _hide_own_body(number, first["hide"])
    return cam


def _pair(scene):
    """(first-person camera, path camera) of the replay in use, or None"""
    pairs = [(o, o.get(OTHER)) for o in scene.objects if o.type == "CAMERA" and FIRST in o]
    return next((p for p in pairs if scene.camera in p), pairs[-1] if pairs else None)


def _shot(scene):
    """The timeline marker that sets the camera now; before the first one Blender uses the first one."""
    cuts = sorted((m for m in scene.timeline_markers if m.camera), key=lambda m: m.frame)
    return next((m for m in reversed(cuts) if m.frame <= scene.frame_current), cuts[0] if cuts else None)


def _refresh():
    """The 3D view does not notice by itself that another camera is in use. Renders do."""
    for tree in bpy.data.node_groups:
        if FIRST in tree:
            tree.update_tag()


def switch_camera(scene, camera, cut=False):
    """Use this camera from here on. With cuts in the timeline: for the shot at the current frame.

    cut: start a new shot at the current frame instead."""
    shot, name = _shot(scene), "First person" if FIRST in camera else "Third person"
    if cut:
        if not shot and scene.camera and scene.frame_current > scene.frame_start:
            old = scene.timeline_markers.new("First person" if FIRST in scene.camera else "Third person", frame=scene.frame_start)
            old.camera = scene.camera
        if not shot or shot.frame != scene.frame_current:
            shot = scene.timeline_markers.new(name, frame=scene.frame_current)
    if shot:
        shot.camera, shot.name = camera, name
    scene.camera = camera
    _refresh()


@bpy.app.handlers.persistent
def _on_frame(scene, *_):
    """Blender changes to the camera of a marker after it has updated the scene, one frame too late for the 3D view."""
    if not bpy.app.is_job_running("RENDER") and any(FIRST in t for t in bpy.data.node_groups):
        shot = _shot(scene)
        if shot and scene.camera != shot.camera:
            scene.camera = shot.camera
            _refresh()


_last = [None]


@bpy.app.handlers.persistent
def _on_change(scene, *_):
    """The camera was chosen somewhere else, for example in the scene's properties."""
    now = scene.name, scene.camera.name if scene.camera else None
    if now != _last[0] and not bpy.app.is_job_running("RENDER"):
        _last[0] = now
        _refresh()


def _materials(entities):
    """Materials of this import. The add-on does not keep the blocks of an import together (its World collection stays
    empty), but block materials are treated alike in every replay, and those of earlier imports are marked."""
    own = {s.material for o in entities.all_objects for s in o.material_slots}
    used = {s.material: None for o in bpy.context.scene.objects for s in o.material_slots if s.material}
    return [m for m in used if m in own or not m.name.startswith("ent_")]


def setup(path, look=True, shadows="MINECRAFT", smooth=True, report=print, first=True):
    """Sets up the replay that was just imported from this file and returns its camera.

    look: show the light exported from the game. smooth: add the poses captured between the samples.
    shadows: "MINECRAFT" round blobs as in the game, "SUN" characters cast real shadows from a lamp, "NONE".
    first: add the first-person camera if the file has one; the camera of the path stays the scene's camera.
    Raises SetupError, before changing anything, if the file and the scene do not fit. report gets remarks as text.
    """
    if shadows not in {"MINECRAFT", "SUN", "NONE"}:
        raise ValueError(shadows)
    replay = read_replay(path)
    info, entities, between = replay["info"], replay["entities"], replay["between"]
    empty = _find_import(replay)
    if bpy.app.version[:2] != TESTED:
        report("This helper was only tested with Blender 5.3.1")
    _find_rigs(empty.users_collection[0])
    gone = [n for n in replay["names"] if n not in _found]
    if gone:
        report(f"{len(gone)} of {len(replay['names'])} objects of the file are not in the scene, for example {gone[0]}")
    if look and not info.get("minecraftShading"):
        look = False
        report("The file was exported without Minecraft's shading, so the scene needs your own lamps")
    if look:
        minecraft_look(replay["materials"], _materials(empty.users_collection[0]), info, entities, shadows == "SUN")
    empty[MARK] = "1.0.0"
    fov = info["verticalFovDegrees"]
    first_frame, last = empty.animation_data.action.frame_range
    step = (last - first_frame) / max(1, len(fov) - 1)
    fps = bpy.context.scene.render.fps / bpy.context.scene.render.fps_base
    if len(fov) > 1 and abs(step - fps / info["samplesPerSecond"]) > 0.01 * step:
        report(f"The scene runs at {fps:g} frames per second, but the replay was imported for {step * info['samplesPerSecond']:g}. "
               "It will not play at normal speed")
    if entities and look:
        entity_light(entities, lambda sample: first_frame + sample * step, shadows)

    if smooth and between:
        smooth_motion(between, lambda sample: first_frame + sample * step, info["betweenSteps"])

    data = bpy.data.cameras.new("Minecraft Camera")
    data.sensor_fit = "VERTICAL"
    data.clip_start = 0.05
    data.clip_end = 1000
    cam = bpy.data.objects.new("Minecraft Camera", data)
    empty.users_collection[0].objects.link(cam)
    cam.parent = empty
    if max(fov) - min(fov) < 1e-3:
        data.angle_y = math.radians(fov[0])
    else:
        for i, f in enumerate(fov):
            data.angle_y = math.radians(f)
            data.keyframe_insert("lens", frame=first_frame + i * step)
        for curve in data.animation_data.action.layers[0].strips[0].channelbag(data.animation_data.action_slot).fcurves:
            curve.keyframe_points.foreach_set("interpolation", [1] * len(curve.keyframe_points))  # linear

    seen = info.get("spectating", [])
    for name in {n for n in seen if n}:
        name = re.sub(r"\.|\s", "_", name)
        for rig in _rigs(name) + _rigs(name + "_shadow"):
            for part in rig.children_recursive:
                for a, b in _ranges(n is not None and re.sub(r"\.|\s", "_", n) == name for n in seen):
                    _hide(part, first_frame + a * step, first_frame + b * step)

    if first and replay["first"]:
        if replay["first"].get("newer"):
            report("The first-person camera in this file needs a newer version of this helper")
        elif not first_person(replay["first"], empty.users_collection[0], cam, lambda sample: first_frame + sample * step, smooth):
            report("The first-person player is never there in this file")

    # An open 3D view keeps its own copy of the scene. Without this, that copy lacks the new light values and characters
    # stay black until the file is opened again.
    for obj in empty.users_collection[0].all_objects:
        obj.update_tag()
    scene = bpy.context.scene
    scene.camera = cam
    scene.frame_start, scene.frame_end = math.floor(first_frame), math.ceil(last)
    scene.frame_set(scene.frame_start)
    return cam


def show_result(context):
    """Looks through the new camera in every 3D view, with materials on."""
    for window in context.window_manager.windows if context.window_manager else ():
        for area in window.screen.areas:
            if area.type == "VIEW_3D":
                space = area.spaces.active
                space.region_3d.view_perspective = "CAMERA"
                space.shading.type = "MATERIAL"
                space.shading.use_scene_world = space.shading.use_scene_lights = True


class _Options:
    changed = False  # the scene was changed before a problem turned up
    filepath: bpy.props.StringProperty(subtype="FILE_PATH")
    filter_glob: bpy.props.StringProperty(default="*.replay", options={"HIDDEN"})
    smooth: bpy.props.BoolProperty(name="Smooth motion", default=True,
                                   description="Add the poses captured between two samples, up to 60 per second. "
                                               "Only files exported with \"60 poses per second\" have them")
    look: bpy.props.BoolProperty(name="Minecraft look", default=True,
                                 description="Show the light exported from the game. Turn it off to light the scene yourself")
    shadows: bpy.props.EnumProperty(name="Shadows", items=(
        ("MINECRAFT", "Minecraft", "The round shadows of the game"),
        ("SUN", "Sun", "Characters cast real shadows from a Sun lamp that you can turn"),
        ("NONE", "None", "No shadows")))

    first_person: bpy.props.BoolProperty(name="First-person camera", default=True,
                                         description="Add a second camera with what one player saw. "
                                                     "Only files exported with a first-person camera have it")

    def invoke(self, context, event):
        context.window_manager.fileselect_add(self)
        return {"RUNNING_MODAL"}

    def execute(self, context):
        try:
            self.run(context)
            show_result(context)
        except SetupError as e:
            self.report({"ERROR"}, str(e))
            return {"FINISHED"} if self.changed else {"CANCELLED"}  # only finished steps can be undone
        except Exception as e:
            traceback.print_exc()
            self.report({"ERROR"}, f"Unexpected problem: {e!r}. Undo or reload the scene; the system console has details")
            return {"FINISHED"}  # so that undo covers what was already done
        self.report({"INFO"}, "Replay is ready")
        return {"FINISHED"}

    def set_up(self):
        setup(self.filepath, self.look, self.shadows, self.smooth, lambda text: self.report({"WARNING"}, text), self.first_person)


class REPLAY189_OT_setup_camera(_Options, bpy.types.Operator):
    """Add the camera, light and smooth motion to a replay that the World Export add-on has imported"""
    bl_idname = "replay189.setup_camera"
    bl_label = "Set Up Imported Minecraft 1.8.9 Replay"
    bl_options = {"REGISTER", "UNDO"}

    def run(self, context):
        self.set_up()


class REPLAY189_OT_import_replay(_Options, bpy.types.Operator):
    """Import a .replay file with the World Export add-on and set it up in one step"""
    bl_idname = "replay189.import_replay"
    bl_label = "Import Minecraft 1.8.9 Replay"
    bl_options = {"REGISTER", "UNDO"}
    fps: bpy.props.EnumProperty(name="Frame rate", items=(
        ("60", "60", "Shows every captured pose"),
        ("30", "30", "Every second pose"),
        ("KEEP", "Keep the scene's", "Do not change the scene's frame rate")))

    def run(self, context):
        read_replay(self.filepath)
        if not hasattr(bpy.types, "WORLDEXPORT_OT_import_replay"):
            raise SetupError("The World Export add-on (worldexport_blender 1.5.1) is not installed or not enabled")
        render = context.scene.render
        if self.fps != "KEEP" and render.fps / render.fps_base != int(self.fps):
            if any(MARK in o for o in context.scene.objects):
                raise SetupError(f"This scene already has a replay at {render.fps / render.fps_base:g} frames per second. "
                                 'Choose "Keep the scene\'s"')
            render.fps, render.fps_base = int(self.fps), 1
        self.changed = True
        bpy.ops.worldexport.import_replay(filepath=bpy.path.abspath(self.filepath))
        self.set_up()


class REPLAY189_OT_switch_camera(bpy.types.Operator):
    """Look through this camera"""
    bl_idname = "replay189.switch_camera"
    bl_label = "Switch Replay Camera"
    bl_options = {"REGISTER", "UNDO"}
    first: bpy.props.BoolProperty(name="First person", options={"SKIP_SAVE"})
    cut: bpy.props.BoolProperty(name="Start a new shot here", options={"SKIP_SAVE"})

    @classmethod
    def description(cls, context, properties):
        who = "what the player saw" if properties.first else "the camera path made in ReplayMod"
        if properties.cut:
            return f"Cut to {who} at the current frame, with a marker in the timeline. What comes before stays as it is"
        return f"Use {who}. If the timeline has cuts, only the shot at the current frame changes"

    @classmethod
    def poll(cls, context):
        return _pair(context.scene) is not None

    def execute(self, context):
        camera = _pair(context.scene)[0 if self.first else 1]
        if not camera or camera.name not in context.scene.objects:
            self.report({"ERROR"}, "That camera is no longer in the scene")
            return {"CANCELLED"}
        switch_camera(context.scene, camera, self.cut)
        if context.area and context.area.type == "VIEW_3D":
            context.space_data.region_3d.view_perspective = "CAMERA"
        return {"FINISHED"}


class REPLAY189_OT_remove_cuts(bpy.types.Operator):
    """Remove the timeline markers that switch between the replay's cameras. The current camera stays"""
    bl_idname = "replay189.remove_cuts"
    bl_label = "Remove Cuts"
    bl_options = {"REGISTER", "UNDO"}

    @classmethod
    def poll(cls, context):
        return _pair(context.scene) is not None

    def execute(self, context):
        for m in [m for m in context.scene.timeline_markers if m.camera and m.camera in _pair(context.scene)]:
            context.scene.timeline_markers.remove(m)
        return {"FINISHED"}


class REPLAY189_PT_cameras(bpy.types.Panel):
    bl_idname = "REPLAY189_PT_cameras"
    bl_label = "Replay Cameras"
    bl_space_type = "VIEW_3D"
    bl_region_type = "UI"
    bl_category = "Replay"

    def draw(self, context):
        scene, layout = context.scene, self.layout
        pair = _pair(scene)
        if not pair:
            layout.label(text="No first-person camera here.")
            layout.label(text="Choose a player when exporting,")
            layout.label(text="then import that file.")
            return
        shot = _shot(scene)
        layout.label(text="Player: " + str(pair[0].get("player", "?")), icon="USER")
        layout.label(text="Camera of this shot:" if shot else "Camera:")
        for name, first in (("Third person", False), ("First person", True)):
            row = layout.row(align=True)
            row.scale_y = 1.3
            row.operator(REPLAY189_OT_switch_camera.bl_idname, text=name, depress=scene.camera == pair[0 if first else 1]).first = first
            cut = row.operator(REPLAY189_OT_switch_camera.bl_idname, text="Cut here", icon="MARKER_HLT")
            cut.first, cut.cut = first, True
        if shot:
            layout.operator(REPLAY189_OT_remove_cuts.bl_idname, icon="X")


def _menu(self, context):
    self.layout.operator(REPLAY189_OT_import_replay.bl_idname, text="Minecraft 1.8.9 Replay, ready to render (.replay)")
    self.layout.operator(REPLAY189_OT_setup_camera.bl_idname)


CLASSES = (REPLAY189_OT_setup_camera, REPLAY189_OT_import_replay, REPLAY189_OT_switch_camera, REPLAY189_OT_remove_cuts,
           REPLAY189_PT_cameras)
HANDLERS = (bpy.app.handlers.frame_change_pre, _on_frame), (bpy.app.handlers.depsgraph_update_post, _on_change)


def register():
    for c in CLASSES:
        bpy.utils.register_class(c)
    for handlers, f in HANDLERS:
        handlers.append(f)
    bpy.types.TOPBAR_MT_file_import.append(_menu)


def unregister():
    bpy.types.TOPBAR_MT_file_import.remove(_menu)
    for handlers, f in HANDLERS:
        handlers.remove(f)
    for c in reversed(CLASSES):
        bpy.utils.unregister_class(c)


if __name__ == "__main__":  # Run Script in the Text Editor
    for c in CLASSES:
        if c is not REPLAY189_OT_import_replay:
            bpy.utils.register_class(c)
    bpy.ops.replay189.setup_camera("INVOKE_DEFAULT")
