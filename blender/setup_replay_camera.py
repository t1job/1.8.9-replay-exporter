"""Helper for .replay files exported from Minecraft 1.8.9 with Replay Export 1.8.9. Tested with Blender 5.3.1.

The official add-on (World Export 1.5.1) imports the world, the players and the camera path. This helper finishes the scene:
- a real Blender camera on the path, with the recorded field of view; the spectated player is hidden from its own view
- the poses captured between two samples, so motion has 60 poses per second instead of 20
- a second camera with what one player saw, if the file was exported with a first-person camera, and on it that player's own
  arms and held items as separate objects
- the particles, if the file was exported with them: one object per type, each point of it is one particle
- the light, shading, hurt flash and shadows of the game ("Minecraft look"; turn it off to light the scene yourself)
It works beside the add-on and does not change it.

Install: Edit > Preferences > Add-ons > Install from Disk, and pick the helper's .zip (or this file). Then use
    File > Import > Minecraft 1.8.9 Replay, ready to render     does everything in one step
    File > Import > Set Up Imported Minecraft 1.8.9 Replay      if you already imported the file with the add-on
To switch between the two cameras, cut from one to the other, or change the arms or the particles: 3D view > sidebar (N) > Replay.
Without installing: import with the add-on, open this file in the Text Editor, press Run Script, pick the same file.
From a script: import this module and call setup(path).
"""
import json
import math
import os
import re
import struct
import tempfile
import traceback
import zipfile
import zlib

import bpy
import mathutils
import numpy as np

bl_info = {
    "name": "Replay Export 1.8.9 Helper",
    "author": "Replay Export 1.8.9",
    "version": (1, 1, 0),
    "blender": (5, 3, 0),
    "location": "File > Import",
    "description": "Cameras, light, first-person arms, particles and 60 poses per second for replays from Minecraft 1.8.9",
    "category": "Import-Export",
}
TESTED = (5, 3)
MARK = "replay189"  # custom property on everything that is already set up
FIRST = "replay189_first_person"  # on each first-person camera: its number, which the hiding of that player's body looks for
OTHER = "replay189_other_camera"  # on each first-person camera: the camera of the ReplayMod path
SHOW = {"arm": "replay189_show_arms", "sleeve": "replay189_show_sleeves", "item": "replay189_show_items"}  # switches on that camera
SKIN = "replay189_skin"  # on the material of the arms: the picture from the recording
MODELS = {"default": "replay189_wide", "slim": "replay189_slim"}  # on each arm: its mesh in both widths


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
HAND = 128  # only used here: a mesh that is stretched to fit the camera's field of view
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

    def turn(self, vector, a, b, kind="VECTOR"):
        n = self.new("ShaderNodeVectorTransform", vector_type=kind, convert_from=a, convert_to=b)
        self.feed(n.inputs[0], vector)
        return n.outputs[0]

    def hand_normal(self):
        """The normals the game gives its lamps, as they are before the field of view stretches the hand."""
        n = self.new("ShaderNodeVectorMath", operation="MULTIPLY")
        both = self.new("ShaderNodeCombineXYZ")
        self.feed(both.inputs[0], self.attribute("mc_stretch").outputs["Fac"])
        self.feed(both.inputs[1], self.attribute("mc_stretch").outputs["Fac"])
        both.inputs[2].default_value = 1
        self.feed(n.inputs[0], self.turn(self.new("ShaderNodeAttribute", attribute_type="GEOMETRY", attribute_name="mc_normal").outputs["Vector"],
                                         "OBJECT", "CAMERA", "NORMAL"))
        self.feed(n.inputs[1], both.outputs[0])
        unit = self.new("ShaderNodeVectorMath", operation="NORMALIZE")
        self.feed(unit.inputs[0], n.outputs[0])
        return self.turn(unit.outputs[0], "CAMERA", "WORLD")

    def pick(self, f, a, b):
        n = self.new("ShaderNodeMix", data_type="FLOAT")
        self.feed(n.inputs[0], f)
        self.feed(n.inputs[2], a)
        self.feed(n.inputs[3], b)
        return n.outputs[0]


def _entity_group(flags):
    """Minecraft 1.8.9's fixed-function entity lighting as a node group: two lamps, hurt tint, light level."""
    name = f"Minecraft entity light {flags & (GLOW | FLAT | NO_TINT | ADDITIVE | HALF | HAND)}"
    if name in bpy.data.node_groups:
        return bpy.data.node_groups[name]
    tree = bpy.data.node_groups.new(name, "ShaderNodeTree")
    tree.interface.new_socket("Color", in_out="INPUT", socket_type="NodeSocketColor")
    if flags & HAND:
        tree.interface.new_socket("Tint", in_out="INPUT", socket_type="NodeSocketColor")
    tree.interface.new_socket("Color", in_out="OUTPUT", socket_type="NodeSocketColor")
    n = _Nodes(tree)
    source, sink = n.new("NodeGroupInput"), n.new("NodeGroupOutput")
    color = [n.srgb(c) for c in n.split(source.outputs[0])]
    if not flags & FLAT:
        geometry = n.new("ShaderNodeNewGeometry")
        side = 1.0 if flags & HAND else n.math("SUBTRACT", 1.0, n.math("MULTIPLY", geometry.outputs["Backfacing"], 2.0))
        normal = n.hand_normal() if flags & HAND else geometry.outputs["True Normal"]
        shade = 0.4
        for lamp in ((0.2, 0.7, 1.0), (-0.2, -0.7, 1.0)):  # RenderHelper's LIGHT0_POS and LIGHT1_POS in Blender axes
            length = math.sqrt(sum(v * v for v in lamp))
            facing = n.math("MULTIPLY", n.dot(normal, tuple(v / length for v in lamp)), side)
            shade = n.math("ADD", shade, n.math("MULTIPLY", n.math("MAXIMUM", facing, 0.0), 0.3 if flags & HALF else 0.6))
        if flags & HAND:  # the game limits the light only after tinting, so a tinted face can get more than full light
            color = [n.math("MULTIPLY", c, n.math("MINIMUM", n.math("MULTIPLY", t, shade), 1.0)) for c, t in zip(color, n.split(source.outputs[1]))]
        else:
            shade = n.math("MINIMUM", shade, 1.0)
            color = [n.math("MULTIPLY", c, shade) for c in color]
    elif flags & HAND:
        color = [n.math("MULTIPLY", c, t) for c, t in zip(color, n.split(source.outputs[1]))]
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
                "hand": read_hand(z, files),
                "particles": read_particles(z, files),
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
    first["shadows"], first["turning"] = first.get("shadows", {}), first.get("turning", {})  # not in files of earlier versions
    first["views"] = np.array(first.get("views", []), float).reshape(-1, 5)
    shadows = [np.array(rows, float).reshape(-1, 2) for rows in first["shadows"].values()]
    if not all(len(s) and (s >= 0).all() and np.isfinite(s).all() for s in shadows) or not np.isfinite(first["views"]).all() \
            or (np.diff(first["views"][:, 0]) < 1).any() or bool(first["turning"]) != bool(len(first["views"])):
        raise ValueError("first-person view of shadows or flat things is broken")
    first["turning"] = {name: {part: int(kind) for part, kind in parts.items()} for name, parts in first["turning"].items()}
    return first


def read_hand(z, files):
    """The optional arms and held items of the first-person view, see docs/File_Format.md."""
    version = json.loads(z.read("extras.json")).get("hand") if "extras.json" in files else None
    if version is None:
        return None
    if version != 1:
        return {"newer": True}
    hand, data = json.loads(z.read("first_person_hand.json")), z.read("first_person_hand.bin")
    poses, row = hand["poses"], np.dtype([("step", ">i4"), ("value", ">f4", 10)])
    if poses < 1 or hand["betweenSteps"] < 1 or len(data) != poses * 40 + row.itemsize * sum(p["rows"] for p in hand["pieces"]):
        raise ValueError("first-person hand has the wrong length")
    hand["rows"] = rows = np.frombuffer(data, ">f8", poses * 5).reshape(-1, 5).astype(float)
    there, at = ~np.isnan(rows).any(1), poses * 40
    if not np.isfinite(rows[there]).all() or not ((rows[there, 0] > 0) & (rows[there, 0] < 180)).all():
        raise ValueError("first-person hand has impossible values")
    for t in hand["textures"]:
        t["png"] = z.read(t["file"])
        t["changes"] = np.array(t.get("changes") or [[0, 0]], int).reshape(-1, 2)
        if t["frames"] < 1 or t["changes"].min() < 0 or t["changes"][:, 1].max() >= t["frames"]:
            raise ValueError("first-person hand has impossible pictures")
    hand["shine"] = z.read(hand["glint"]) if "glint" in hand else None
    for p in hand["pieces"]:
        keys = np.frombuffer(data, row, p["rows"], at); at += keys.nbytes
        p["step"], p["value"] = keys["step"].astype(int), keys["value"].astype(float)
        if len(keys) and (np.diff(p["step"]) < 1).any() or not np.isfinite(p["value"]).all() or not there[p["step"]].all():
            raise ValueError("first-person hand has impossible poses")
        p["meshes"] = {"default" if m is p else m_name: _hand_mesh(m, len(hand["textures"]), p["flags"])
                       for m_name, m in (p["models"].items() if "models" in p else [("default", p)])}
        if p["kind"] not in SHOW or "models" in p and hand["model"] not in p["meshes"]:
            raise ValueError("first-person hand has an unknown part")
    return hand


def _hand_mesh(m, textures, flags):
    mesh = {"xyz": np.array(m["xyz"], float).reshape(-1, 4, 3), "uv": np.array(m["uv"], float).reshape(-1, 4, 2),
            "rgb": np.array(m["rgb"], int).reshape(-1, 4), "texture": np.array(m["texture"], int)}
    if flags & GLINT and "glintUv" in m:
        mesh["glint"] = np.array(m["glintUv"], float).reshape(-1, 4, 2)
    across = np.cross(mesh["xyz"][:, 2] - mesh["xyz"][:, 0], mesh["xyz"][:, 3] - mesh["xyz"][:, 1])
    mesh["normal"] = np.array(m["normal"], float).reshape(-1, 3) if "normal" in m else across / np.maximum(np.linalg.norm(across, axis=1), 1e-12)[:, None]
    if "glint" in mesh:  # the shine is drawn once for each layer lying on the same spot, as on potions, each with its own pattern
        size = np.linalg.norm(across, axis=1)
        facing, middle = across / np.maximum(size, 1e-12)[:, None], mesh["xyz"].mean(1)
        low, high = mesh["xyz"].min(1) - 0.005, mesh["xyz"].max(1) + 0.005
        same = (facing @ facing.T > 0.999) & (np.abs((middle[:, None] - middle[None]) @ facing[:, :, None])[..., 0] < 0.005)
        same &= (middle[:, None] > low).all(2) & (middle[:, None] < high).all(2) & (size > 1e-9)
        np.fill_diagonal(same, False)
        own, points = mesh["glint"], np.concatenate([mesh["xyz"], np.ones((len(size), 4, 1))], 2)
        for k in range(same.sum(1).max()):  # k: the further layers
            others = [np.flatnonzero(row) for row in same]
            mesh[f"glint{k + 2}"] = np.array([points[i] @ np.linalg.lstsq(points[o[k]], own[o[k]], rcond=None)[0] if len(o) > k else own[i]
                                              for i, o in enumerate(others)])
            mesh[f"layer{k + 2}"] = np.array([len(o) > k for o in others], float)
    n = len(mesh["texture"])
    if not n or any(len(v) != n for v in mesh.values()) or mesh["texture"].min() < 0 or mesh["texture"].max() >= textures:
        raise ValueError("first-person hand has a broken mesh")
    return mesh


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
    tree, _ = _in_first_person("First person: hide own body", number)
    for name in names:
        for rig in _rigs(name):
            for part in rig.children_recursive:
                if part.type == "MESH":
                    part.modifiers.new("Hidden in first person", "NODES").node_group = tree


def _drive(socket, expression):
    """Lets a socket follow the number of the first-person camera in use; 0 is any other camera."""
    driver = socket.driver_add("default_value").driver
    driver.type = "SCRIPTED"
    camera = driver.variables.new()
    camera.name, camera.type = "camera", "CONTEXT_PROP"
    camera.targets[0].context_property = "ACTIVE_SCENE"
    camera.targets[0].data_path = f'camera["{FIRST}"]'
    camera.targets[0].use_fallback_value, camera.targets[0].fallback_value = True, 0  # any other camera
    driver.expression = expression  # simple enough that Blender runs it without permission for scripts


def _in_first_person(name, number):
    """A geometry node group that passes everything on, except through this camera. Returns it and the socket for that case."""
    tree = bpy.data.node_groups.new(name, "GeometryNodeTree")
    tree.interface.new_socket("Geometry", in_out="INPUT", socket_type="NodeSocketGeometry")
    tree.interface.new_socket("Geometry", in_out="OUTPUT", socket_type="NodeSocketGeometry")
    source, switch, sink = (tree.nodes.new(k) for k in ("NodeGroupInput", "GeometryNodeSwitch", "NodeGroupOutput"))
    switch.input_type = "GEOMETRY"
    tree.links.new(source.outputs[0], switch.inputs["False"])
    tree.links.new(switch.outputs[0], sink.inputs[0])
    _drive(switch.inputs["Switch"], f"camera == {number}")
    tree[FIRST] = number
    return tree, switch.inputs["True"]


def _shadows_from_there(shadows, number, frame, look):
    """The game's round shadows fade with the distance from the viewer, so each camera has its own strength."""
    for name, rows in shadows.items():
        for rig in _rigs(name):
            for obj in rig.children_recursive:
                if obj.type != "MESH":
                    continue
                obj["mc_first"] = number
                _key(obj, "mc_shadow_first", [[r[0], float(r[1])] for r in rows], frame, 1)
                mat = obj.active_material
                if not look or not mat or "First person" in mat.node_tree.nodes:
                    continue
                n, old = _Nodes(mat.node_tree), next((x for x in mat.node_tree.nodes if getattr(x, "attribute_name", "") == "mc_shadow"), None)
                if not old:
                    continue
                camera = n.new("ShaderNodeValue", name="First person", label="First-person camera in use")
                _drive(camera.outputs[0], "camera")
                here = n.math("COMPARE", camera.outputs[0], n.attribute("mc_first").outputs["Fac"], 0.1)
                to = [link.to_socket for link in old.outputs["Fac"].links]
                both = n.pick(here, old.outputs["Fac"], n.attribute("mc_shadow_first").outputs["Fac"])
                for socket in to:
                    n.feed(socket, both)


def _turn_to_there(first, number, frame, smooth):
    """Snowballs, orbs and flames are flat, and the game turns them to the viewer. In the file they face the camera of the path."""
    steps, rows = first["betweenSteps"], first["views"]
    whole = rows[rows[:, 0] % steps == 0]
    if not smooth and len(whole):
        rows = whole
    every = steps if not smooth and len(whole) else 1
    parts = [(o, kinds) for name, kinds in first["turning"].items() for rig in _rigs(name) for o in rig.children_recursive if o.type == "MESH"]
    if not parts:
        return
    # The turn from one view to the other, in the axes of the meshes. All entities have the same
    up = parts[0][0].matrix_world.to_quaternion().inverted() @ mathutils.Quaternion((1, 0, 0), math.pi / 2)
    level = lambda yaw: mathutils.Quaternion((0, 1, 0), math.radians(180 - yaw))
    view = lambda yaw, pitch: level(yaw) @ mathutils.Quaternion((1, 0, 0), math.radians(-pitch))
    turns = [], []
    for _, yaw, pitch, old_yaw, old_pitch in rows.tolist():
        for list_, q in zip(turns, (view(yaw, pitch) @ view(old_yaw, old_pitch).inverted(), level(yaw) @ level(old_yaw).inverted())):
            q = up @ q @ up.inverted()
            list_.append(-q if list_ and q.dot(list_[-1]) < 0 else q)
    tree, sink = _in_first_person("First person: turn to the viewer", number)
    n = _Nodes(tree)
    kind = n.new("GeometryNodeInputNamedAttribute", data_type="INT")
    kind.inputs["Name"].default_value = "mc_turning"
    geometry = next(x for x in tree.nodes if x.type == "GROUP_INPUT").outputs[0]
    times = frame(rows[:, 0] / steps)
    interpolation = np.where(np.diff(rows[:, 0], append=rows[-1, 0] + every) > every, 0, 1).astype(np.int32)
    for i, list_ in enumerate(turns):
        turn = n.new("FunctionNodeQuaternionToRotation", name=("Flat things", "Flames")[i])
        for k in range(4):
            values = [q[k] for q in list_]
            turn.inputs[k].default_value = values[0]
            if len(values) > 1:
                _curves(tree, f'nodes["{turn.name}"].inputs[{k}].default_value', times, [values], interpolation)
        rotate, move = n.new("FunctionNodeRotateVector"), n.new("GeometryNodeSetPosition")
        n.feed(rotate.inputs[0], n.new("GeometryNodeInputPosition").outputs[0])
        n.feed(rotate.inputs[1], turn.outputs[0])
        n.feed(move.inputs["Geometry"], geometry)
        n.feed(move.inputs["Selection"], n.math("COMPARE", kind.outputs["Attribute"], i + 1, 0.1))
        n.feed(move.inputs["Position"], rotate.outputs[0])
        geometry = move.outputs[0]
    n.feed(sink, geometry)
    for obj, kinds in parts:
        groups = {g.index: kinds.get(g.name, 0) for g in obj.vertex_groups}
        values = [max((groups.get(g.group, 0) for g in v.groups), default=0) for v in obj.data.vertices]
        obj.data.attributes.new("mc_turning", "INT", "POINT").data.foreach_set("value", values)
        obj.modifiers.new("Turned to the viewer in first person", "NODES").node_group = tree


def first_person(first, collection, third, frame, smooth, look):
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
    _shadows_from_there(first["shadows"], number, frame, look)
    if len(first["views"]):
        _turn_to_there(first, number, frame, smooth)
    return cam


# ---- first-person arms and held items ----

HAND_REACH = 0.17  # blocks: nothing solid is nearer to a player's eyes than 0.18. Much smaller would make 32-bit positions too coarse


def _picture(name, png, exact=False):
    """A picture stored in the .blend. exact: shaders get the numbers of the file, not light."""
    with tempfile.TemporaryDirectory() as folder:
        path = os.path.join(folder, "picture.png")
        with open(path, "wb") as f:
            f.write(png)
        image = bpy.data.images.load(path)
        image.name = name
        if exact:
            image.colorspace_settings.name, image.alpha_mode = "Non-Color", "CHANNEL_PACKED"
        image.pack()
    image.filepath_raw = ""  # the other name for it would make Blender look for the file again
    return image


def _hand_material(name, image, frames, frame_property, flags, cull, shine, layers, look):
    mat = bpy.data.materials.new(name)
    mat[MARK] = "HAND"
    mat.use_nodes = True
    tree = mat.node_tree
    tree.nodes.clear()
    n = _Nodes(tree)
    texture = n.new("ShaderNodeTexImage", image=image, interpolation="Closest", extension="EXTEND")
    texture.name = "Picture"
    if frames > 1:  # the pictures are below each other; an object property says which one shows
        uv, place = n.new("ShaderNodeSeparateXYZ"), n.new("ShaderNodeCombineXYZ")
        n.feed(uv.inputs[0], n.new("ShaderNodeUVMap", uv_map="UVMap").outputs[0])
        n.feed(place.inputs[0], uv.outputs[0])
        down = n.math("ADD", n.math("SUBTRACT", 1.0, uv.outputs[1]), n.attribute(frame_property).outputs["Fac"])
        n.feed(place.inputs[1], n.math("SUBTRACT", 1.0, n.math("DIVIDE", down, float(frames))))
        n.feed(texture.inputs[0], place.outputs[0])
    tint, output = n.new("ShaderNodeAttribute", attribute_type="GEOMETRY", attribute_name="mc_tint").outputs["Color"], n.new("ShaderNodeOutputMaterial")
    alpha = texture.outputs["Alpha"]
    if cull:
        alpha = n.math("MULTIPLY", alpha, n.math("SUBTRACT", 1.0, n.new("ShaderNodeNewGeometry").outputs["Backfacing"]))
    if not look:  # for the user's own lamps
        shader = n.new("ShaderNodeBsdfPrincipled")
        shader.inputs["Roughness"].default_value = 1
        shader.inputs["Specular IOR Level"].default_value = 0
        both = n.new("ShaderNodeCombineColor")
        for i, (c, t) in enumerate(zip(n.split(texture.outputs["Color"]), n.split(tint))):
            n.feed(both.inputs[i], n.linear(n.math("MULTIPLY", n.srgb(c), t)))
        n.feed(shader.inputs["Base Color"], both.outputs[0])
        n.feed(shader.inputs["Alpha"], alpha)
        n.feed(output.inputs["Surface"], shader.outputs[0])
        return mat
    group = n.new("ShaderNodeGroup", node_tree=_entity_group(flags & (GLOW | FLAT | HALF) | NO_TINT | HAND))
    n.feed(group.inputs[0], texture.outputs["Color"])
    n.feed(group.inputs[1], tint)
    color = group.outputs[0]
    if shine:  # the game draws the item twice more with a moving purple picture and adds its square
        total = [n.srgb(c) for c in n.split(color)]
        light = [1.0] * 3 if flags & GLOW else n.split(n.attribute("mc_light").outputs["Color"])
        for layer in range(1, layers + 1):
            uv, there = n.new("ShaderNodeSeparateXYZ"), None
            n.feed(uv.inputs[0], n.new("ShaderNodeUVMap", uv_map="Shine" + (str(layer) if layer > 1 else "")).outputs[0])
            v = n.math("SUBTRACT", 1.0, uv.outputs[1])  # the game counts from the top
            if layer > 1:
                there = n.new("ShaderNodeAttribute", attribute_type="GEOMETRY", attribute_name=f"mc_layer{layer}").outputs["Fac"]
            for angle, period in ((-50, 3000.0), (10, -4873.0)):
                c, s, place = math.cos(math.radians(angle)), math.sin(math.radians(angle)), n.new("ShaderNodeCombineXYZ")
                x = n.math("SUBTRACT", n.math("MULTIPLY", uv.outputs[0], 8 * c), n.math("MULTIPLY", v, 8 * s))
                y = n.math("ADD", n.math("MULTIPLY", uv.outputs[0], 8 * s), n.math("MULTIPLY", v, 8 * c))
                n.feed(place.inputs[0], n.math("ADD", x, n.math("DIVIDE", n.attribute("mc_time").outputs["Fac"], period)))
                n.feed(place.inputs[1], n.math("SUBTRACT", 1.0, y))
                moving = n.new("ShaderNodeTexImage", image=shine, interpolation="Linear", extension="REPEAT")
                n.feed(moving.inputs[0], place.outputs[0])
                for i, (g, purple) in enumerate(zip(n.split(moving.outputs["Color"]), (128 / 255, 64 / 255, 204 / 255))):
                    g = n.math("MULTIPLY", n.math("MULTIPLY", n.srgb(g), purple), light[i])
                    g = n.math("MULTIPLY", g, g)
                    total[i] = n.math("ADD", total[i], n.math("MULTIPLY", g, there) if there else g, clamp=True)
        both = n.new("ShaderNodeCombineColor")
        for i, c in enumerate(total):
            n.feed(both.inputs[i], n.linear(c))
        color = both.outputs[0]
    clear, mix = n.new("ShaderNodeBsdfTransparent"), n.new("ShaderNodeMixShader")
    n.feed(mix.inputs[0], alpha)
    n.feed(mix.inputs[1], clear.outputs[0])
    n.feed(mix.inputs[2], _shader(n, color, False))
    n.feed(output.inputs["Surface"], mix.outputs[0])
    mat.cycles.emission_sampling = "NONE"
    return mat


def _build_mesh(name, m, materials):
    points, index = np.unique(np.round(m["xyz"].reshape(-1, 3), 6), axis=0, return_inverse=True)
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(points.tolist(), [], index.reshape(-1, 4).tolist())
    # Quads without area stay, so that corners and colours keep the order of the file
    for key in m:
        if key == "uv" or key.startswith("glint"):
            uv = m[key].reshape(-1, 2) * (1, -1) + (0, 1)
            mesh.uv_layers.new(name="UVMap" if key == "uv" else key.replace("glint", "Shine")).data.foreach_set("uv", uv.astype(np.float32).ravel())
    rgb = m["rgb"].reshape(-1)
    tint = np.stack([rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, np.full(len(rgb), 255)], 1) / 255
    mesh.attributes.new("mc_tint", "FLOAT_COLOR", "CORNER").data.foreach_set("color", tint.astype(np.float32).ravel())
    mesh.attributes.new("mc_normal", "FLOAT_VECTOR", "FACE").data.foreach_set("vector", m["normal"].astype(np.float32).ravel())
    for key in [k for k in m if k.startswith("layer")]:
        mesh.attributes.new("mc_" + key, "FLOAT", "FACE").data.foreach_set("value", m[key].astype(np.float32))
    used = list(dict.fromkeys(m["texture"].tolist()))
    for t in used:
        mesh.materials.append(materials[t])
    mesh.polygons.foreach_set("material_index", [used.index(t) for t in m["texture"]])
    mesh.update()
    return mesh


def _move(owner, path, times, values, interpolation, step=False):
    """Keyframes only where something changes. values: one row per channel."""
    values = np.atleast_2d(np.asarray(values, float))
    same = (values[:, 1:] == values[:, :-1]).all(0)
    prop, width = path[2:-2] if path.startswith("[") else None, len(values)
    if same.all():
        first = values[:, 0].tolist() if width > 1 else float(values[0, 0])
        if prop:
            owner[prop] = first
        else:
            setattr(owner, path, first)
        return
    keep = np.ones(len(times), bool)
    if step:
        keep[1:] = ~same
    else:  # a key between two equal ones says nothing
        keep[1:-1] = ~(same[1:] & same[:-1]) | (interpolation[1:-1] == 0) | (interpolation[:-2] == 0)
    if prop:
        owner[prop] = values[:, 0].tolist() if width > 1 else float(values[0, 0])
    _curves(owner, path, times[keep], values[:, keep], np.zeros(keep.sum(), np.int32) if step else interpolation[keep])


def _hand_switch(cam, number, kind):
    """Shows a part only through its own camera and only while its switch on that camera is on. Saved in the .blend."""
    tree = bpy.data.node_groups.new(f"First person: show {kind}s", "GeometryNodeTree")
    tree.interface.new_socket("Geometry", in_out="INPUT", socket_type="NodeSocketGeometry")
    tree.interface.new_socket("Geometry", in_out="OUTPUT", socket_type="NodeSocketGeometry")
    source, switch, sink = (tree.nodes.new(k) for k in ("NodeGroupInput", "GeometryNodeSwitch", "NodeGroupOutput"))
    switch.input_type = "GEOMETRY"
    tree.links.new(source.outputs[0], switch.inputs["True"])
    tree.links.new(switch.outputs[0], sink.inputs[0])
    driver = switch.inputs["Switch"].driver_add("default_value").driver
    driver.type = "SCRIPTED"
    camera = driver.variables.new()
    camera.name, camera.type = "camera", "CONTEXT_PROP"
    camera.targets[0].context_property = "ACTIVE_SCENE"
    camera.targets[0].data_path = f'camera["{FIRST}"]'
    camera.targets[0].use_fallback_value, camera.targets[0].fallback_value = True, 0
    for name, prop in [("on", SHOW[kind])] + ([("arm", SHOW["arm"])] if kind == "sleeve" else []):
        v = driver.variables.new()
        v.name, v.type = name, "SINGLE_PROP"
        v.targets[0].id, v.targets[0].data_path = cam, f'["{prop}"]'
    driver.expression = f"camera == {number} and on" + (" and arm" if kind == "sleeve" else "")
    tree[FIRST] = number
    return tree


def first_person_hand(hand, first, cam, collection, frame, smooth, look, arms, items):
    """Adds the arms and held items as separate objects on the first-person camera, as the game drew them.

    The game draws the hand with a field of view of its own, over everything else. Here it is stretched by the difference and
    made small and near, which looks the same through the camera and keeps it in front of walls. The world is not changed."""
    steps, rows = hand["betweenSteps"], hand["rows"]
    pieces = [p for p in hand["pieces"] if (items if p["kind"] == "item" else arms) and len(p["step"])]
    if not pieces:
        return None
    every = 1 if smooth else steps
    n = min(len(rows), len(first["rows"]))
    stretch = np.full(len(rows), np.nan)
    stretch[:n] = np.tan(np.radians(first["rows"][:n, 7]) / 2) / np.tan(np.radians(rows[:n, 0]) / 2)
    index = np.arange(0, len(rows), every)
    index = index[~np.isnan(stretch[index])]
    if not len(index):
        return None
    reach = 1e-6
    for p in pieces:
        mesh = np.concatenate([m["xyz"].reshape(-1, 3) for m in p["meshes"].values()])
        box = np.array(np.meshgrid(*zip(mesh.min(0), mesh.max(0)))).reshape(3, -1)  # its 8 corners
        w, x, y, z = p["value"][:, 3:7].T / np.linalg.norm(p["value"][:, 3:7], axis=1)
        turn = np.array([[1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y)],
                         [2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x)],
                         [2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y)]]).transpose(2, 0, 1)
        corners = turn @ (box[None] * p["value"][:, 7:, None]) + p["value"][:, :3, None]
        corners[:, :2] *= stretch[p["step"], None, None]
        reach = max(reach, np.nanmax(np.linalg.norm(corners, axis=1)))
    small = min(1.0, HAND_REACH / reach)
    own = bpy.data.collections.new("First-Person Hand")
    collection.children.link(own)
    root = bpy.data.objects.new("First-Person Hand", None)
    own.objects.link(root)
    root.parent, root.empty_display_size = cam, 0.2
    ones = np.where(np.diff(index, append=index[-1] + every) > every, 0, 1).astype(np.int32)
    k = np.round(stretch[index], 7)
    _move(root, "scale", frame(index / steps), (k * small, k * small, np.full(len(k), small)), ones)
    cam.data.clip_start *= small  # the game cuts the hand off at the same place

    shine = _picture("enchanted_item_glint", hand["shine"]) if hand["shine"] else None
    images, materials, number = {}, {}, cam[FIRST]
    for kind in SHOW:
        cam[SHOW[kind]] = True
    worn = [p.get("worn", True) for p in pieces if p["kind"] == "sleeve"]
    cam[SHOW["sleeve"]] = not worn or any(worn)
    switches, light = {}, np.round(rows[:, 1:4], 4)
    for p in pieces:
        use = p["step"][p["step"] % every == 0]
        if not len(use):  # only there between two samples
            continue
        value = p["value"][p["step"] % every == 0]

        layers = max(sum(key.startswith("glint") for key in m) for m in p["meshes"].values())

        def material(t):
            key = t, p["flags"], p["cull"], "models" in p, layers
            if key not in materials:
                picture = hand["textures"][t]
                name = os.path.basename(picture["file"])[:-4]
                if t not in images:
                    images[t] = _picture(name, picture["png"])
                materials[key] = _hand_material("Hand " + name, images[t], picture["frames"], f"mc_frame_{t}", p["flags"], p["cull"],
                                                shine if p["flags"] & GLINT else None, layers, look)
            return materials[key]

        name = {"item": "Held "}.get(p["kind"], "First-Person ") + (p["name"] if p["kind"] == "item" else p["name"].replace("_", " ").title())
        meshes = {}
        for model, m in p["meshes"].items():
            meshes[model] = _build_mesh(name + (" slim" if model == "slim" else ""), m, {t: material(t) for t in set(m["texture"].tolist())})
        obj = bpy.data.objects.new(name, meshes[hand["model"]] if "models" in p else meshes["default"])
        own.objects.link(obj)
        obj.parent = root
        if "models" in p:
            for model, mesh in meshes.items():
                obj[MODELS[model]] = mesh
        obj.rotation_mode = "QUATERNION"
        obj.visible_shadow = obj.visible_diffuse = obj.visible_glossy = False
        times = frame(use / steps)
        run = np.where(np.diff(use, append=use[-1] + every) > every, 0, 1).astype(np.int32)
        _move(obj, "location", times, value[:, :3].T, run)
        _move(obj, "rotation_quaternion", times, value[:, 3:7].T, run)
        _move(obj, "scale", times, value[:, 7:].T, run)
        _move(obj, '["mc_light"]', times, light[use].T, run, step=True)
        _move(obj, '["mc_stretch"]', times, np.round(stretch[use], 7), run)
        obj["mc_overlay"], obj["mc_overlay_amount"] = [0.0, 0.0, 0.0], 0.0
        if p["flags"] & GLINT:
            _move(obj, '["mc_time"]', times, rows[use, 4], run)
        for t in {t for m in p["meshes"].values() for t in m["texture"].tolist()}:
            picture = hand["textures"][t]
            if picture["frames"] > 1:
                at = np.searchsorted(picture["changes"][:, 0], use, side="right") - 1
                _move(obj, f'["mc_frame_{t}"]', times, picture["changes"][np.maximum(at, 0), 1], run, step=True)
        gone = [(use[0], True)] + [s for i in np.flatnonzero(run == 0) for s in ((use[i] + every, False), (use[i + 1], True))]
        if use[0] > 0:
            gone.insert(0, (0, False))
        if use[-1] + every < len(rows):
            gone.append((use[-1] + every, False))
        shown = np.array(gone, int)
        for path in ("hide_render", "hide_viewport"):
            if len(shown) > 1:
                _curves(obj, path, frame(shown[:, 0] / steps), [1 - shown[:, 1]], np.zeros(len(shown), np.int32))
        if p["kind"] not in switches:
            switches[p["kind"]] = _hand_switch(cam, number, p["kind"])
        obj.modifiers.new("Only in first person", "NODES").node_group = switches[p["kind"]]
    return root


def _arms(cam):
    """The arms and sleeves on this first-person camera."""
    return [o for root in cam.children for o in root.children if o.type == "MESH" and any(m in o for m in MODELS.values())]


def _full_skin(path):
    """Reads a skin picture like the game does. Returns its size, pixels with the first row on top, and the arm width it is made for."""
    image = bpy.data.images.load(path)
    try:
        w, h = image.size
        if w < 64 or w % 64 or h not in (w, w // 2):
            raise SetupError(f"This is not a Minecraft skin: {w} x {h} pixels instead of 64 x 64" if w and h else "Blender cannot read this picture")
        image.alpha_mode = "CHANNEL_PACKED"
        pixels = np.empty(w * h * 4, np.float32)
        image.pixels.foreach_get(pixels)
    finally:
        bpy.data.images.remove(image)
    pixels, k = pixels.reshape(h, w, 4)[::-1].copy(), w // 64
    part = lambda x, y, x2, y2: (slice(y * k, y2 * k), slice(x * k, x2 * k))
    if h < w:  # old skins have one arm for both sides, which the game mirrors
        pixels = np.concatenate([pixels, np.zeros_like(pixels)])
        for to, source, size in ((36, 44, (4, 4)), (40, 48, (4, 4))):
            pixels[part(to, 48, to + 4, 52)] = pixels[part(source, 16, source + 4, 20)][:, ::-1]
        for to, source in ((32, 48), (36, 44), (40, 40), (44, 52)):
            pixels[part(to, 52, to + 4, 64)] = pixels[part(source, 20, source + 4, 32)][:, ::-1]
        slim = False
    else:
        slim = bool((pixels[part(54, 20, 56, 32)][..., 3] < 0.1).all())  # narrow arms leave these columns empty
    pixels[..., 3] = pixels[..., 3] > 0.1
    for area in ((40, 16, 56, 32), (32, 48, 48, 64)):  # under the sleeves nothing is ever see-through
        pixels[part(*area)][..., 3] = 1
    return pixels, "slim" if slim else "default"


def set_arm_skin(cam, path=None, model="AUTO"):
    """Puts a skin file on the first-person arms of this camera; without a file the skin from the recording comes back.

    model: "AUTO" looks at the skin, "WIDE" and "SLIM" choose the arm width."""
    arms = _arms(cam)
    if not arms:
        raise SetupError("This first-person camera has no arms. Export again with arms switched on")
    materials = {s.material for o in arms for s in o.material_slots if s.material} | {
        s for o in arms for m in MODELS.values() if m in o for s in o[m].materials if s}
    if path:
        pixels, fits = _full_skin(bpy.path.abspath(path))
        image = bpy.data.images.new(os.path.splitext(os.path.basename(path))[0], pixels.shape[1], pixels.shape[0], alpha=True)
        image.alpha_mode = "CHANNEL_PACKED"
        image.pixels.foreach_set(pixels[::-1].ravel())
        image.update()
        image.pack()
    for mat in materials:
        node = mat.node_tree.nodes.get("Picture")
        if not node:
            continue
        if SKIN not in mat:
            mat[SKIN] = node.image
            mat[SKIN + "_model"] = next(k for k, m in MODELS.items() if arms[0].get(m) == arms[0].data)
        node.image = image if path else mat[SKIN]
        if not path:
            fits = mat[SKIN + "_model"]
    if model != "AUTO":
        fits = "slim" if model == "SLIM" else "default"
    for o in arms:
        if MODELS[fits] in o:
            o.data = o[MODELS[fits]]
    if path:
        cam[SHOW["sleeve"]] = True
        cam.update_tag()
    return fits


# ---- particles ----

PARTICLES = "replay189_particles"  # on the Empty that all particles of one import hang on
GROUPS = {"BLOCKS": "Blocks", "COMBAT": "Combat", "FIRE": "Fire and smoke", "BLASTS": "Explosions and fireworks",
          "LIQUID": "Water and lava", "MAGIC": "Magic and potions", "OTHER": "Other"}
KINDS = {  # Minecraft 1.8.9's own names: where they belong, and what to call them
    "blockcrack": ("BLOCKS", "Block pieces"), "blockdust": ("BLOCKS", "Landing dust"), "barrier": ("BLOCKS", "Barrier"),
    "crit": ("COMBAT", "Critical hit"), "magicCrit": ("COMBAT", "Magic critical hit"),
    "smoke": ("FIRE", "Smoke"), "largesmoke": ("FIRE", "Large smoke"), "flame": ("FIRE", "Flame"), "lava": ("FIRE", "Lava sparks"),
    "explode": ("BLASTS", "Explosion puff"), "largeexplode": ("BLASTS", "Large explosion"), "hugeexplosion": ("BLASTS", "Huge explosion"),
    "fireworksSpark": ("BLASTS", "Firework spark"), "fireworksFlash": ("BLASTS", "Firework flash"),
    "bubble": ("LIQUID", "Bubble"), "splash": ("LIQUID", "Splash"), "wake": ("LIQUID", "Fishing wake"), "suspended": ("LIQUID", "Floating in water"),
    "droplet": ("LIQUID", "Rain drop"), "dripWater": ("LIQUID", "Dripping water"), "dripLava": ("LIQUID", "Dripping lava"),
    "spell": ("MAGIC", "Splash potion"), "instantSpell": ("MAGIC", "Instant potion"), "mobSpell": ("MAGIC", "Potion effect"),
    "mobSpellAmbient": ("MAGIC", "Potion effect, faint"), "witchMagic": ("MAGIC", "Witch magic"), "portal": ("MAGIC", "Portal"),
    "enchantmenttable": ("MAGIC", "Enchanting letters"),
    "angryVillager": ("OTHER", "Angry villager"), "happyVillager": ("OTHER", "Happy villager"), "heart": ("OTHER", "Heart"), "note": ("OTHER", "Note"),
    "cloud": ("OTHER", "Cloud"), "reddust": ("OTHER", "Redstone"), "snowballpoof": ("OTHER", "Snowball"), "snowshovel": ("OTHER", "Snow"),
    "slime": ("OTHER", "Slime"), "iconcrack": ("OTHER", "Item pieces"), "footstep": ("OTHER", "Footstep"), "townaura": ("OTHER", "Mycelium spores"),
    "depthsuspend": ("OTHER", "Void fog"),
}
STACK = 3e-5  # how much nearer to the camera each of several particles at the same place is, as a share of its distance
BACKGROUNDS = 0.15, 0.65  # display values behind a half see-through particle for which its colour is exactly the game's


def read_particles(z, files):
    """The optional particles, see docs/File_Format.md: tables of pictures, particles, and what each particle looked like at every step."""
    version = json.loads(z.read("extras.json")).get("particles") if "extras.json" in files else None
    if version is None:
        return None
    if version != 1:
        return {"newer": True}
    p, raw = json.loads(z.read("particles.json")), np.frombuffer(z.read("particles.bin"), np.uint8)
    counts, at = [p[k] for k in ("sprites", "particles", "rows")], 0
    if min(counts) < 1 or len(raw) != 4 * (5 * counts[0] + 9 * counts[1] + 7 * counts[2]):
        raise ValueError("particles have the wrong length")
    tables = []
    for count, columns in zip(counts, ("i4 f4 f4 f4 f4", "i4 i4 i4 i4 i4 i4 f4 f4 f4", "f4 f4 f4 f4 u4 u4 i4")):
        tables.append([])
        for kind in columns.split():  # each column: first all highest bytes, then all second ones and so on
            planes = raw[at:at + 4 * count].reshape(4, count); at += 4 * count
            tables[-1].append(planes.T.copy().view(">" + kind).ravel().astype(kind))
    p["sprite"], p["particle"], p["row"] = tables
    (texture, *rect), (kind, first, rows, _, _, near, *_), (*place, size, _, _, sprite) = tables
    p["png"] = [z.read(t) for t in p["textures"]]
    p["types"] = [(str(t["name"]), bool(t["flat"])) for t in p["types"]]
    inside = lambda v, end: v.min() >= 0 and v.max() < end
    if not all(png.startswith(b"\x89PNG") and png[16:24] > bytes(8) for png in p["png"]):  # width and height
        raise ValueError("particles have a broken picture")
    if (p["poses"] < 1 or p["distance"] < 1 or p["samplesPerSecond"] < 1 or p["betweenSteps"] < 1 or not inside(texture, len(p["png"])) or not inside(kind, len(p["types"]))
            or not inside(sprite, counts[0]) or not inside(near, 4) or first.min() < 0 or rows.min() < 1 or (first.astype(int) + rows).max() > p["poses"]
            or rows.sum(dtype=int) != counts[2] or not all(np.isfinite(v).all() for v in rect + place + [size]) or size.min() < 0
            or min(v.min() for v in rect) < -0.001 or max(v.max() for v in rect) > 1.001):
        raise ValueError("particles have impossible values")
    return p


def _solid(image, rect):
    """For each picture on this texture: is every pixel of it either there or not?"""
    w, h = image.size
    pixels = np.empty(w * h * 4, np.float32)
    image.pixels.foreach_get(pixels)
    alpha = pixels.reshape(h, w, 4)[::-1, :, 3]
    partly = np.zeros((h + 1, w + 1), int)
    partly[1:, 1:] = ((alpha > 0.002) & (alpha < 0.998)).cumsum(0).cumsum(1)
    left, right = np.sort([rect[0], rect[2]], 0) * w
    top, bottom = np.sort([rect[1], rect[3]], 0) * h
    a, b = (np.clip(np.floor(v + 1e-3).astype(int), 0, end) for v, end in ((left, w), (top, h)))
    c, d = (np.clip(np.ceil(v - 1e-3).astype(int), 0, end) for v, end in ((right, w), (bottom, h)))
    return partly[d, c] - partly[b, c] - partly[d, a] + partly[b, a] == 0


def _particle_material(name, image, solid, look):
    """The game multiplies picture, colour and light as display values and shows the result as it is."""
    mat = bpy.data.materials.new(name)
    mat[MARK] = "PARTICLE"
    mat.use_nodes = True
    tree = mat.node_tree
    tree.nodes.clear()
    n = _Nodes(tree)
    own = lambda key: n.new("ShaderNodeAttribute", attribute_type="GEOMETRY", attribute_name=key)
    texture = n.new("ShaderNodeTexImage", image=image, interpolation="Closest", extension="EXTEND")
    n.feed(texture.inputs[0], own("UVMap").outputs["Vector"])
    color = [n.math("MULTIPLY", c, t) for c, t in zip(n.split(texture.outputs["Color"]), n.split(own("mc_tint").outputs["Color"]))]
    alpha = n.math("MULTIPLY", texture.outputs["Alpha"], own("mc_alpha").outputs["Fac"])
    output, both, clear = n.new("ShaderNodeOutputMaterial"), n.new("ShaderNodeCombineColor"), n.new("ShaderNodeBsdfTransparent")
    if not solid:
        mat.surface_render_method = "BLENDED"
    if not look:  # for the user's own lamps
        shader = n.new("ShaderNodeBsdfPrincipled")
        shader.inputs["Roughness"].default_value = 1
        shader.inputs["Specular IOR Level"].default_value = 0
        for i, c in enumerate(color):
            n.feed(both.inputs[i], n.linear(c))
        n.feed(shader.inputs["Base Color"], both.outputs[0])
        n.feed(shader.inputs["Alpha"], alpha)
        n.feed(output.inputs["Surface"], shader.outputs[0])
        return mat
    glow = n.new("ShaderNodeEmission")
    n.feed(glow.inputs["Color"], both.outputs[0])
    if solid:
        mix = n.new("ShaderNodeMixShader")
        for i, c in enumerate(color):
            n.feed(both.inputs[i], n.linear(c))
        n.feed(mix.inputs[0], alpha)
        n.feed(mix.inputs[1], clear.outputs[0])
        n.feed(mix.inputs[2], glow.outputs[0])
    else:
        # The game mixes display values, Blender mixes light. Let through and add as much as is right for a dark and a bright background
        mix, through = n.new("ShaderNodeAddShader"), n.new("ShaderNodeCombineColor")
        rest, (dark, bright) = n.math("SUBTRACT", 1.0, alpha), BACKGROUNDS
        for i, c in enumerate(color):
            c = n.math("MULTIPLY", c, alpha)
            low, high = (n.linear(n.math("ADD", c, n.math("MULTIPLY", rest, b))) for b in (dark, bright))
            t = n.math("DIVIDE", n.math("SUBTRACT", high, low), _linear(bright) - _linear(dark), clamp=True)
            n.feed(through.inputs[i], t)
            n.feed(both.inputs[i], n.math("MAXIMUM", n.math("SUBTRACT", low, n.math("MULTIPLY", t, _linear(dark))), 0.0))
        n.feed(clear.inputs["Color"], through.outputs[0])
        n.feed(mix.inputs[0], glow.outputs[0])
        n.feed(mix.inputs[1], clear.outputs[0])
    n.feed(output.inputs["Surface"], mix.outputs[0])
    mat.cycles.emission_sampling = "NONE"
    return mat


class _Fields(_Nodes):
    """The same for geometry nodes."""

    def do(self, kind, *values, out=0, **settings):
        n = self.new(kind, **settings)
        for socket, v in zip([s for s in n.inputs if s.enabled], values):
            if v is not None:
                self.feed(socket, v)
        return [s for s in n.outputs if s.enabled][out]

    def named(self, name, kind="FLOAT"):
        return self.do("GeometryNodeInputNamedAttribute", name, data_type=kind)

    def store(self, geometry, name, kind, value, domain="POINT"):
        return self.do("GeometryNodeStoreNamedAttribute", geometry, None, name, value, data_type=kind, domain=domain)

    def sample(self, geometry, value, index, kind="FLOAT"):
        return self.do("GeometryNodeSampleIndex", geometry, value, index, data_type=kind)

    def whole(self, op, a, b):
        return self.do("FunctionNodeIntegerMath", a, b, operation=op)

    def vector(self, op, a, b=None):
        return self.do("ShaderNodeVectorMath", a, b, operation=op)

    def between(self, f, a, b, kind="FLOAT"):
        return self.do("ShaderNodeMix", f, a, b, data_type=kind)

    def follow(self, owner, prop):
        """A number that follows a custom property."""
        node = self.new("ShaderNodeValue", label=prop)
        driver = node.outputs[0].driver_add("default_value").driver
        driver.type = "SCRIPTED"
        v = driver.variables.new()
        v.name, v.type = "value", "SINGLE_PROP"
        v.targets[0].id, v.targets[0].data_path = owner, f'["{prop}"]'
        driver.expression = "value"
        return node.outputs[0]


def _particle_tree(root, tracks, pictures, materials, rate, number):
    """Shows the particles that exist at the moment: finds their place and look in the tracks and puts a square there that faces
    the scene's camera, turned like the game does. All particle objects of an import share it. Works without this helper."""
    tree = bpy.data.node_groups.new("Replay Particles", "GeometryNodeTree")
    add = lambda *a, **k: tree.interface.new_socket(*a, **k)
    add("Geometry", in_out="INPUT", socket_type="NodeSocketGeometry")
    add("Show", in_out="INPUT", socket_type="NodeSocketBool").default_value = True
    for name, most, text in (("Opacity", 1, "1 is as in the game"), ("Size", 10, "1 is as in the game")):
        s = add(name, in_out="INPUT", socket_type="NodeSocketFloat", description=text)
        s.default_value, s.min_value, s.max_value = 1, 0, most
    add("Geometry", in_out="OUTPUT", socket_type="NodeSocketGeometry")
    n = _Fields(tree)
    source, sink = n.new("NodeGroupInput"), n.new("NodeGroupOutput")
    points, show, opacity, scale = source.outputs[:4]
    tracks, pictures = (n.do("GeometryNodeObjectInfo", o, out=4, transform_space="ORIGINAL") for o in (tracks, pictures))
    start, count, near = (n.named(k, "INT") for k in ("start", "count", "near"))

    # Which ones exist now, and at which step of their life they are
    age = n.math("SUBTRACT", n.math("SUBTRACT", n.follow(root, "time"), n.math("MULTIPLY", n.named("delay"), rate)), n.named("first", "INT"))
    step = n.math("FLOOR", n.math("ADD", age, 0.01))  # keyframes are not perfectly exact
    first = n.new("ShaderNodeValue", label="first-person camera in use")
    driver = first.outputs[0].driver_add("default_value").driver
    driver.type = "SCRIPTED"
    camera = driver.variables.new()
    camera.name, camera.type = "camera", "CONTEXT_PROP"
    camera.targets[0].context_property = "ACTIVE_SCENE"
    camera.targets[0].data_path = f'camera["{FIRST}"]'
    camera.targets[0].use_fallback_value, camera.targets[0].fallback_value = True, 0
    driver.expression = f"camera == {number}"
    game = n.pick(first.outputs[0], n.math("MODULO", near, 2.0), n.math("GREATER_THAN", near, 1.5))
    exists = n.math("MULTIPLY", n.math("GREATER_THAN", step, -0.5), n.math("LESS_THAN", step, count))
    exists = n.math("MULTIPLY", exists, n.math("MAXIMUM", game, n.follow(root, "all")))
    exists = n.math("MULTIPLY", exists, n.math("MULTIPLY", n.follow(root, "show"), show))
    points = n.do("GeometryNodeSeparateGeometry", points, n.math("GREATER_THAN", exists, 0.5), domain="POINT")

    # Between two steps everything changes evenly
    row = n.whole("ADD", start, step)
    after = n.whole("ADD", start, n.whole("MINIMUM", n.whole("ADD", step, 1), n.whole("SUBTRACT", count, 1)))
    sizes = [n.sample(tracks, n.named("size"), i) for i in (row, after)]
    part = n.math("SUBTRACT", age, step)
    part = n.math("MULTIPLY", part, n.math("GREATER_THAN", part, 0.01))
    part = n.math("MULTIPLY", part, n.math("MULTIPLY", n.math("GREATER_THAN", sizes[0], 0.0), n.math("GREATER_THAN", sizes[1], 0.0)))
    here = n.do("GeometryNodeInputPosition")
    places = [n.sample(tracks, here, i, "FLOAT_VECTOR") for i in (row, after, start)]
    place = n.vector("ADD", n.between(part, *places[:2], "VECTOR"), n.vector("SUBTRACT", here, places[2]))  # a moved point moves its whole track
    tint = n.between(part, *(n.sample(tracks, n.named("tint", "FLOAT_VECTOR"), i, "FLOAT_VECTOR") for i in (row, after)), "VECTOR")
    alpha = n.between(part, *(n.sample(tracks, n.named("alpha"), i) for i in (row, after)))
    alpha = n.math("MULTIPLY", n.math("MULTIPLY", alpha, n.named("opacity")), n.math("MULTIPLY", opacity, n.follow(root, "opacity")))
    sprite = n.sample(tracks, n.named("sprite", "INT"), row, "INT")
    low, high = (n.sample(pictures, n.named(k, "FLOAT_VECTOR"), sprite, "FLOAT_VECTOR") for k in ("low", "high"))
    n_low, n_high = (n.do("ShaderNodeSeparateXYZ", v, out=2) for v in (low, high))  # texture; whether it is solid
    see_through = n.math("SUBTRACT", 1.0, n.math("MULTIPLY", n_high, n.math("GREATER_THAN", alpha, 0.9999)))
    size = n.math("MULTIPLY", n.math("MULTIPLY", n.between(part, *sizes), n.named("scale")), scale)
    speed = n.new("ShaderNodeVectorMath", operation="SCALE")
    n.feed(speed.inputs[0], n.vector("SUBTRACT", *places[1::-1]))
    speed.inputs["Scale"].default_value = rate
    # One node writes one value, and writing must not disturb what the next one reads. The place comes last
    for name, kind, value in (("mc_age", "FLOAT", age), ("mc_size", "FLOAT", size), ("mc_tint", "FLOAT_VECTOR", tint), ("mc_alpha", "FLOAT", alpha), ("mc_low", "FLOAT_VECTOR", low),
                              ("mc_high", "FLOAT_VECTOR", high), ("velocity", "FLOAT_VECTOR", speed.outputs[0]),
                              ("mc_material", "INT", n.math("ADD", n.math("MULTIPLY", n_low, 2.0), see_through))):
        points = n.store(points, name, kind, value)
    # Upright squares, even if the camera is rolled
    eye = n.new("GeometryNodeObjectInfo", transform_space="RELATIVE")
    n.feed(eye.inputs[0], n.do("GeometryNodeInputActiveCamera"))
    look = eye.outputs["Rotation"]
    back = n.do("FunctionNodeRotateVector", (0, 0, 1), look)
    side = n.vector("CROSS_PRODUCT", (0, 0, 1), back)
    length = n.new("ShaderNodeVectorMath", operation="LENGTH")
    n.feed(length.inputs[0], side)
    side = n.do("GeometryNodeSwitch", n.math("LESS_THAN", length.outputs["Value"], 1e-4), side, n.do("FunctionNodeRotateVector", (1, 0, 0), look), input_type="VECTOR")

    # Some are made at exactly the same place. For their first game tick each lies a hair in front of the one before, as they are drawn
    away = n.new("ShaderNodeVectorMath", operation="DISTANCE")
    n.feed(away.inputs[0], here)
    n.feed(away.inputs[1], eye.outputs["Location"])
    lift = n.new("ShaderNodeVectorMath", operation="SCALE")
    n.feed(lift.inputs[0], back)
    n.feed(lift.inputs["Scale"], n.math("MULTIPLY", n.math("MULTIPLY", n.named("stack", "INT"), n.math("LESS_THAN", n.named("mc_age"), rate / 20 - 0.01)),
                                        n.math("MULTIPLY", away.outputs["Value"], STACK)))
    points = n.do("GeometryNodeSetPosition", points, None, n.vector("ADD", place, lift.outputs[0]))
    turn = n.do("FunctionNodeAxesToRotation", back, side, primary_axis="Z", secondary_axis="X")
    turn = n.do("GeometryNodeSwitch", n.named("flat", "INT"), turn, None, input_type="ROTATION")
    square = n.new("GeometryNodeMeshGrid")
    for i, v in enumerate((2, 2, 2, 2)):
        square.inputs[i].default_value = v
    shapes = n.do("GeometryNodeInstanceOnPoints", points, None, square.outputs[0], None, None, turn, n.named("mc_size"))
    shapes = n.do("GeometryNodeRealizeInstances", shapes)
    corner = n.do("ShaderNodeSeparateXYZ", square.outputs[1]), n.do("ShaderNodeSeparateXYZ", square.outputs[1], out=1)
    (left, top), (right, bottom) = ([n.do("ShaderNodeSeparateXYZ", n.named(k, "FLOAT_VECTOR"), out=i) for i in (0, 1)] for k in ("mc_low", "mc_high"))
    uv = n.do("ShaderNodeCombineXYZ", n.between(corner[0], left, right), n.math("SUBTRACT", 1.0, n.between(corner[1], bottom, top)))
    shapes = n.store(shapes, "UVMap", "FLOAT2", uv, "CORNER")
    for i, mat in materials.items():
        shapes = n.do("GeometryNodeSetMaterial", shapes, n.do("FunctionNodeCompare", n.named("mc_material", "INT"), i, data_type="INT", operation="EQUAL"), mat)
    n.feed(sink.inputs[0], shapes)
    tree[FIRST] = 0  # so that the 3D view notices another camera, see _refresh
    return tree


def _table(name, collection, places, **columns):
    """A hidden mesh of loose points that holds numbers for the particles."""
    obj = _points(name, collection, places, **columns)
    obj.hide_render = obj.hide_viewport = obj.hide_select = True
    return obj


def _points(name, collection, places, **columns):
    mesh = bpy.data.meshes.new(name)
    mesh.vertices.add(len(places))
    mesh.vertices.foreach_set("co", places.astype(np.float32).ravel())
    for key, v in columns.items():
        kind, field, exact = ("FLOAT_VECTOR", "vector", np.float32) if v.ndim > 1 else ("FLOAT", "value", np.float32) if v.dtype.kind == "f" else ("INT", "value", np.int32)
        mesh.attributes.new(key, kind, "POINT").data.foreach_set(field, v.astype(exact).ravel())
    mesh.update()
    obj = bpy.data.objects.new(name, mesh)
    collection.objects.link(obj)
    return obj


def particles(p, collection, frame, first, look, groups):
    """Adds one object per type of particle. Each of its points is one particle: select it in Edit Mode to move or delete it."""
    (texture, left, top, right, bottom), (kind, begins, rows, _, _, near, *_), (x, y, z, size, rgba, light, sprite) = p["sprite"], p["particle"], p["row"]
    wanted = [i for i in np.unique(kind) if KINDS.get(p["types"][i][0], ("OTHER",))[0] in groups]
    if not wanted:
        return None
    rate = p["samplesPerSecond"] * p["betweenSteps"]
    own = bpy.data.collections.new("Particles")
    collection.children.link(own)
    root = bpy.data.objects.new("Particles", None)
    own.objects.link(root)
    root.empty_display_size = 0.5
    root[PARTICLES], root["rate"] = True, rate  # steps per second
    for name, value, text in (("show", True, "Show the particles"), ("opacity", 1.0, "1 is as in the game"),
                              ("all", p["distance"] > 16, "Also show particles that are too far from the camera in use to be shown by the game")):
        root[name] = value
        ui = root.id_properties_ui(name)
        ui.update(description=text, **({"min": 0.0, "max": 1.0} if name == "opacity" else {}))
    # Two keyframes play all particles. Move or scale them to change the time
    root["time"], last = 0.0, p["poses"] - 1
    if last:
        _curves(root, '["time"]', frame(np.array([0, last]) / p["betweenSteps"]), [[0, last]], [1, 1])

    # Only what the wanted types need
    start = np.concatenate([[0], np.cumsum(rows, dtype=int)[:-1]])
    take = np.isin(kind, wanted)
    if not take.all():
        keep = np.repeat(take, rows)
        x, y, z, size, rgba, light, sprite = (v[keep] for v in (x, y, z, size, rgba, light, sprite))
        kind, begins, rows, near = (v[take] for v in (kind, begins, rows, near))
        start = np.concatenate([[0], np.cumsum(rows, dtype=int)[:-1]])
    byte = lambda v, shift: (v >> shift & 255).astype(np.float32) / 255
    place = np.stack([x, -z, y], 1)  # y up to z up, as the add-on does
    tracks = _table("Particle Tracks", own, place, size=size, sprite=sprite, alpha=byte(rgba, 0),
                    tint=np.stack([byte(rgba, 24 - 8 * i) * byte(light, 16 - 8 * i) for i in range(3)], 1))
    images, solid = {}, np.zeros(len(texture))
    for t in np.unique(texture[np.unique(sprite)]):
        images[t] = _picture("Particle " + os.path.basename(p["textures"][t])[:-4], p["png"][t], exact=True)
        on = texture == t
        solid[on] = _solid(images[t], [v[on] for v in (left, top, right, bottom)])
    pictures = _table("Particle Pictures", own, np.zeros((len(texture), 3)), low=np.stack([left, top, texture], 1), high=np.stack([right, bottom, solid], 1))
    materials = {2 * int(t) + see: _particle_material(image.name + (" see-through" if see else ""), image, not see, look)
                 for t, image in images.items() for see in (0, 1)}
    same = np.unique(np.column_stack([begins, place[start].astype(np.float32).view(np.int32)]), axis=0, return_inverse=True)[1].ravel()
    order = np.argsort(same, kind="stable")
    stack = np.empty(len(same), int)  # how many before it were made at the same time and place
    stack[order] = np.arange(len(same)) - np.searchsorted(same[order], same[order])
    tree = _particle_tree(root, tracks, pictures, materials, rate, first[FIRST] if first else -1)
    for i in wanted:
        mine, (name, flat) = kind == i, p["types"][i]
        count, one = int(mine.sum()), np.ones(mine.sum())
        obj = _points("Particles " + name, own, place[start[mine]], start=start[mine], count=rows[mine], first=begins[mine], near=near[mine], stack=stack[mine],
                      flat=np.full(count, int(flat)), scale=one, opacity=one, delay=0 * one)
        obj.parent = root
        obj[PARTICLES] = name
        obj.visible_shadow = obj.visible_diffuse = False
        obj.modifiers.new("Particles", "NODES").node_group = tree
        for t in np.unique(texture[np.unique(sprite[np.repeat(mine, rows)])]):
            obj.data.materials.append(materials[2 * int(t)])
            obj.data.materials.append(materials[2 * int(t) + 1])
    for obj in (tracks, pictures):
        obj.parent = root
    return root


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


def setup(path, look=True, shadows="MINECRAFT", smooth=True, report=print, first=True, arms=True, items=True, dust=tuple(GROUPS)):
    """Sets up the replay that was just imported from this file and returns its camera.

    look: show the light exported from the game. smooth: add the poses captured between the samples.
    shadows: "MINECRAFT" round blobs as in the game, "SUN" characters cast real shadows from a lamp, "NONE".
    first: add the first-person camera if the file has one; the camera of the path stays the scene's camera.
    arms, items: also add that player's own arms and held items, if the file has them.
    dust: the groups of particles to add, if the file has particles; see GROUPS.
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
    empty[MARK] = "1.1.0"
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

    eyes = None
    if first and replay["first"]:
        if replay["first"].get("newer"):
            report("The first-person camera in this file needs a newer version of this helper")
        else:
            times = lambda sample: first_frame + sample * step
            eyes = first_person(replay["first"], empty.users_collection[0], cam, times, smooth, look and shadows == "MINECRAFT")
            if not eyes:
                report("The first-person player is never there in this file")
            elif replay["hand"] and (arms or items):
                if replay["hand"].get("newer"):
                    report("The first-person arms and items in this file need a newer version of this helper")
                else:
                    first_person_hand(replay["hand"], replay["first"], eyes, empty.users_collection[0], times, smooth, look, arms, items)

    if dust and replay["particles"]:
        if replay["particles"].get("newer"):
            report("The particles in this file need a newer version of this helper")
        else:
            particles(replay["particles"], empty.users_collection[0], lambda sample: first_frame + sample * step, eyes, look, dust)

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
    arms: bpy.props.BoolProperty(name="Arms", default=True, description="Add the arms the player saw, as separate objects")
    items: bpy.props.BoolProperty(name="Held items", default=True, description="Add the items the player held, as separate objects")
    dust: bpy.props.EnumProperty(name="Particles", options={"ENUM_FLAG"}, default=set(GROUPS), items=tuple(
        (key, name, "Add these particles: " + ", ".join(label.lower() for group, label in KINDS.values() if group == key))
        for key, name in GROUPS.items()))

    def draw(self, context):
        layout = self.layout
        layout.use_property_split, layout.use_property_decorate = True, False
        for name in ("fps", "smooth", "look", "shadows", "first_person", "arms", "items"):
            if hasattr(self, name):
                layout.prop(self, name)
        layout.label(text="Particles, if the file has them:")
        column = layout.column(align=True)
        column.use_property_split = False
        column.prop(self, "dust")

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
        setup(self.filepath, self.look, self.shadows, self.smooth, lambda text: self.report({"WARNING"}, text), self.first_person,
              self.arms, self.items, self.dust)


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


class REPLAY189_OT_arm_skin(bpy.types.Operator):
    """Put your own skin file on the first-person arms. Recordings do not contain the recorder's skin"""
    bl_idname = "replay189.arm_skin"
    bl_label = "Choose Arm Skin"
    bl_options = {"REGISTER", "UNDO"}
    filepath: bpy.props.StringProperty(subtype="FILE_PATH", options={"SKIP_SAVE"})
    filter_glob: bpy.props.StringProperty(default="*.png", options={"HIDDEN"})
    model: bpy.props.EnumProperty(name="Arm width", items=(
        ("AUTO", "As the skin", "Narrow arms if the skin is made for them"),
        ("WIDE", "Wide", "Classic arms, 4 pixels wide"),
        ("SLIM", "Slim", "Narrow arms, 3 pixels wide")))
    reset: bpy.props.BoolProperty(options={"HIDDEN", "SKIP_SAVE"})

    @classmethod
    def description(cls, context, properties):
        return "Use the skin the game showed in the recording again" if properties.reset else cls.__doc__

    @classmethod
    def poll(cls, context):
        pair = _pair(context.scene)
        return pair is not None and bool(_arms(pair[0]))

    def invoke(self, context, event):
        if self.reset:
            return self.execute(context)
        context.window_manager.fileselect_add(self)
        return {"RUNNING_MODAL"}

    def execute(self, context):
        try:
            if not self.reset and not os.path.isfile(bpy.path.abspath(self.filepath)):
                raise SetupError("Pick a skin file (.png)")
            set_arm_skin(_pair(context.scene)[0], None if self.reset else self.filepath, self.model if not self.reset else "AUTO")
        except (SetupError, RuntimeError) as e:  # RuntimeError: Blender cannot read the picture
            self.report({"ERROR"}, str(e))
            return {"CANCELLED"}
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
        cam, arms = pair[0], _arms(pair[0])
        if SHOW["item"] not in cam:
            return
        layout.label(text="In first person show:")
        row = layout.row(align=True)
        for kind, text in (("arm", "Arms"), ("sleeve", "Sleeves"), ("item", "Items")):
            row.prop(cam, f'["{SHOW[kind]}"]', text=text, toggle=True)
        if arms:
            row = layout.row(align=True)
            row.operator(REPLAY189_OT_arm_skin.bl_idname, text="Arm skin...", icon="FILE_IMAGE")
            if any(SKIN in s.material for o in arms for s in o.material_slots if s.material):
                row.operator(REPLAY189_OT_arm_skin.bl_idname, text="", icon="LOOP_BACK").reset = True


def _dust(root):
    """The particle objects of one import, by name."""
    return sorted((o for o in root.children if o.type == "MESH" and PARTICLES in o), key=lambda o: o.name)


def _switch(obj):
    """The Show switch in the modifier of a particle object, if the user has not removed it."""
    for m in obj.modifiers:
        if m.type == "NODES" and m.node_group:
            for item in m.node_group.interface.items_tree:
                if item.item_type == "SOCKET" and item.in_out == "INPUT" and item.name == "Show":
                    return getattr(m.properties.inputs, item.identifier, None)


class REPLAY189_OT_edit_particles(bpy.types.Operator):
    """Edit the particles of this type that exist at the current frame. Each point is one of them, at the place where it appeared. """ \
        """Move a point to move the particle's whole way, or delete it. Alt+H shows the points of all times, Tab ends editing"""
    bl_idname = "replay189.edit_particles"
    bl_label = "Edit Single Particles"
    bl_options = {"REGISTER", "UNDO"}
    name: bpy.props.StringProperty(options={"HIDDEN", "SKIP_SAVE"})

    def execute(self, context):
        obj = context.scene.objects.get(self.name)
        if not obj or PARTICLES not in obj or not obj.parent or "time" not in obj.parent:
            self.report({"ERROR"}, "These particles are no longer in the scene")
            return {"CANCELLED"}
        if not obj.visible_get():
            self.report({"ERROR"}, "These particles are hidden. Show them first")
            return {"CANCELLED"}
        if context.mode != "OBJECT":
            bpy.ops.object.mode_set(mode="OBJECT")
        for o in context.selected_objects:
            o.select_set(False)
        context.view_layer.objects.active = obj
        obj.select_set(True)
        mesh, n = obj.data, len(obj.data.vertices)
        columns = {}
        for key, kind in (("first", np.int32), ("count", np.int32), ("delay", np.float32)):
            columns[key] = np.empty(n, kind)
            mesh.attributes[key].data.foreach_get("value", columns[key])
        age = obj.parent["time"] - columns["first"] - columns["delay"] * obj.parent["rate"] + 0.01
        away = (age < 0) | (age >= columns["count"])
        mesh.vertices.foreach_set("hide", away)
        mesh.vertices.foreach_set("select", np.zeros(n, bool))
        mesh.update()
        bpy.ops.object.mode_set(mode="EDIT")
        self.report({"INFO"}, f"{n - away.sum()} of {n} particles exist at this frame")
        return {"FINISHED"}


class REPLAY189_PT_particles(bpy.types.Panel):
    bl_idname = "REPLAY189_PT_particles"
    bl_label = "Replay Particles"
    bl_space_type = "VIEW_3D"
    bl_region_type = "UI"
    bl_category = "Replay"

    @classmethod
    def poll(cls, context):
        return any(PARTICLES in o and o.type == "EMPTY" for o in context.scene.objects)

    def draw(self, context):
        for root in [o for o in context.scene.objects if PARTICLES in o and o.type == "EMPTY" and "show" in o]:
            layout = self.layout.box()
            row = layout.row(align=True)
            row.scale_y = 1.3
            row.prop(root, '["show"]', text="Particles", toggle=True)
            row.prop(root, '["all"]', text="Distant ones too", toggle=True)
            layout.prop(root, '["opacity"]', text="Opacity", slider=True)
            grid = layout.column(align=True)
            for obj in _dust(root):
                row, switch = grid.row(align=True), _switch(obj)
                text = KINDS.get(obj[PARTICLES], ("", obj[PARTICLES]))[1]
                if switch:
                    row.prop(switch, "value", text=text, toggle=True)
                else:
                    row.label(text=text)
                row.operator(REPLAY189_OT_edit_particles.bl_idname, text="", icon="EDITMODE_HLT").name = obj.name


def _menu(self, context):
    self.layout.operator(REPLAY189_OT_import_replay.bl_idname, text="Minecraft 1.8.9 Replay, ready to render (.replay)")
    self.layout.operator(REPLAY189_OT_setup_camera.bl_idname)


CLASSES = (REPLAY189_OT_setup_camera, REPLAY189_OT_import_replay, REPLAY189_OT_switch_camera, REPLAY189_OT_remove_cuts,
           REPLAY189_OT_arm_skin, REPLAY189_OT_edit_particles, REPLAY189_PT_cameras, REPLAY189_PT_particles)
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
