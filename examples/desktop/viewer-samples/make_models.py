"""
The viewer's sample models, made and animated in Blender and exported as glTF (.glb).

planet.glb is a small world with a rocket and a moon around it: plain objects that turn about
empties. jelly.glb hops: shape keys that squash and stretch it. walker.glb, which a skeleton
bends, is the gallery's figure (examples/gallery/models/walker.py --keep). Together they are the
three ways a model moves in kpui. After a change here, run

    blender --background --python examples/apps/viewer-samples/make_models.py

or the same with Python's `bpy` module (`pip install bpy`). `--keep` also leaves the .blend
files beside this script. Made with Blender 5.3.
"""

import math
import os
import random
import sys

import bpy  # first: as a Python module, it is what brings bmesh and mathutils along

import bmesh
from mathutils import Matrix, Vector

HERE = os.path.dirname(os.path.abspath(__file__))
FPS = 24


def linear(rgb):
    """A colour as Blender's nodes want it (linear light) from 0xRRGGBB as a screen shows it."""
    def channel(c):
        c /= 255.0
        return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
    return (channel(rgb >> 16 & 255), channel(rgb >> 8 & 255), channel(rgb & 255), 1.0)


def material(name, rgb):
    made = bpy.data.materials.get(name)
    if made is None:
        made = bpy.data.materials.new(name)
        made.use_nodes = True
        shader = made.node_tree.nodes["Principled BSDF"]
        shader.inputs["Base Color"].default_value = linear(rgb)
        shader.inputs["Roughness"].default_value = 0.8
        made.use_backface_culling = True
    return made


class Shape:
    """A mesh put together from balls, cones and boxes, a colour each."""

    def __init__(self, name):
        self.mesh = bpy.data.meshes.new(name)
        self.bm = bmesh.new()
        self.colors = []

    def _paint(self, verts, name, rgb, smooth):
        if name not in self.colors:
            self.colors.append(name)
            self.mesh.materials.append(material(name, rgb))
        for face in {face for vertex in verts for face in vertex.link_faces}:
            face.material_index = self.colors.index(name)
            face.smooth = smooth

    def ball(self, matrix, radius, color, subdivisions=2, smooth=False):
        verts = bmesh.ops.create_icosphere(self.bm, subdivisions=subdivisions, radius=radius, matrix=matrix)["verts"]
        self._paint(verts, *color, smooth)
        return verts

    def cone(self, matrix, bottom, top, depth, color, segments=10, smooth=False):
        """Along z, standing on the matrix's origin."""
        verts = bmesh.ops.create_cone(
            self.bm, cap_ends=True, segments=segments, radius1=bottom, radius2=top, depth=depth,
            matrix=matrix @ Matrix.Translation((0, 0, depth / 2)),
        )["verts"]
        self._paint(verts, *color, smooth)
        return verts

    def box(self, matrix, size, color):
        verts = bmesh.ops.create_cube(self.bm, size=1.0, matrix=matrix @ Matrix.Diagonal((*size, 1.0)))["verts"]
        self._paint(verts, *color, False)
        return verts

    def object(self, parent=None):
        self.bm.normal_update()
        self.bm.to_mesh(self.mesh)
        self.bm.free()
        made = bpy.data.objects.new(self.mesh.name, self.mesh)
        bpy.context.scene.collection.objects.link(made)
        made.parent = parent
        return made


def empty(name, parent=None, rotation=(0, 0, 0)):
    made = bpy.data.objects.new(name, None)
    made.rotation_euler = [math.radians(d) for d in rotation]
    made.parent = parent
    bpy.context.scene.collection.objects.link(made)
    return made


def keep_as(owner, name):
    """Puts the action just keyed on a track of its own: tracks of one name are one animation in the file."""
    action = owner.animation_data.action
    track = owner.animation_data.nla_tracks.new()
    track.name = name
    track.strips.new(name, 1, action)
    owner.animation_data.action = None


def spin(thing, name, frames, turns=1):
    """Turns once about its own z in that many frames, evenly."""
    thing.rotation_mode = "QUATERNION"
    rest = thing.rotation_quaternion.copy() if thing.rotation_euler[:] == (0, 0, 0) else thing.rotation_euler.to_quaternion()
    for step in range(9):
        thing.rotation_quaternion = rest @ Matrix.Rotation(2 * math.pi * turns * step / 8, 3, "Z").to_quaternion()
        thing.keyframe_insert("rotation_quaternion", frame=1 + frames * step / 8)
    even(thing.animation_data.action)
    thing.rotation_quaternion = rest
    keep_as(thing, name)


def curves(action):
    return [curve for layer in action.layers for strip in layer.strips for bag in strip.channelbags for curve in bag.fcurves]


def even(action):
    for curve in curves(action):
        for point in curve.keyframe_points:
            point.interpolation = "LINEAR"


def on_ground(direction, radius):
    """Standing on a ball of that radius around the origin, up pointing away from it."""
    direction = Vector(direction).normalized()
    return Matrix.Translation(direction * radius) @ direction.to_track_quat("Z", "Y").to_matrix().to_4x4()


def start():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.context.scene.render.fps = FPS


def export(name):
    if "--keep" in sys.argv:
        bpy.ops.wm.save_as_mainfile(filepath=os.path.join(HERE, name + ".blend"))
    path = os.path.join(HERE, name + ".glb")
    bpy.ops.export_scene.gltf(
        filepath=path, export_format="GLB", export_yup=True, export_animations=True,
        export_animation_mode="NLA_TRACKS", export_optimize_animation_size=True,
        export_texcoords=False, export_tangents=False, export_morph=True, export_morph_normal=True,
        export_cameras=False, export_lights=False,
    )
    print(f"{name}.glb: {os.path.getsize(path)} bytes")


GRASS, WATER, SAND = ("Grass", 0x7CB860), ("Water", 0x4C9BD6), ("Sand", 0xEBD39A)
LEAVES, BARK, WALL, ROOF = ("Leaves", 0x3E8A5A), ("Bark", 0x7A5238), ("Wall", 0xF4EADB), ("Roof", 0xD0563F)
HULL, NOSE, GLASS, FLAME, ROCK = ("Hull", 0xF6F4EF), ("Nose", 0xE8574F), ("Glass", 0x6FB3E0), ("Flame", 0xFAC74D), ("Rock", 0xBFC3CC)


def planet():
    start()
    dice = random.Random(7)
    world = empty("World", rotation=(18, 0, 0))

    ground = Shape("Planet")
    ground.ball(Matrix.Identity(4), 1.0, GRASS, subdivisions=4)
    # Land above the sea: each corner's height is a few waves laid over each other.
    for vertex in ground.bm.verts:
        d = vertex.co.normalized()
        height = 0.05 * math.sin(3.1 * d.x + 1.0) + 0.05 * math.sin(3.7 * d.y + 2.2 * d.z) + 0.035 * math.sin(5.3 * d.z - 2.0 * d.x)
        vertex.co = d * (1.0 + max(-0.02, height))
    for name, rgb in (WATER, SAND):
        ground.mesh.materials.append(material(name, rgb))
    for face in ground.bm.faces:
        middle = face.calc_center_median().length
        face.material_index = 1 if middle < 0.988 else 2 if middle < 1.004 else 0
    land = [face.calc_center_median() for face in ground.bm.faces if face.material_index == 0]
    ground.object(world)

    things = Shape("Woods and houses")
    placed = []
    dice.shuffle(land)
    for spot in land:
        if len(placed) == 34:
            break
        if any((spot - other).length < 0.24 for other in placed):
            continue
        placed.append(spot)
        at = on_ground(spot, spot.length - 0.01) @ Matrix.Rotation(dice.random() * 6.28, 4, "Z")
        if len(placed) % 6 == 0:
            things.box(at @ Matrix.Translation((0, 0, 0.05)), (0.12, 0.10, 0.11), WALL)
            things.cone(at @ Matrix.Translation((0, 0, 0.10)) @ Matrix.Rotation(math.pi / 4, 4, "Z"), 0.105, 0.0, 0.08, ROOF, segments=4)
        else:
            tall = 0.13 + dice.random() * 0.08
            things.cone(at, 0.016, 0.012, 0.06, BARK, segments=5)
            things.cone(at @ Matrix.Translation((0, 0, 0.045)), 0.058, 0.0, tall, LEAVES, segments=7)
    things.object(world)

    # The rocket flies along the tangent of its orbit: nose ahead, which is +y at (r, 0, 0).
    orbit = empty("Rocket's orbit", rotation=(62, 0, 25))
    rocket = Shape("Rocket")
    lying = Matrix.Translation((1.62, 0, 0)) @ Matrix.Rotation(-math.pi / 2, 4, "X")
    rocket.cone(lying @ Matrix.Translation((0, 0, -0.16)), 0.062, 0.085, 0.12, HULL, segments=12, smooth=True)
    rocket.cone(lying @ Matrix.Translation((0, 0, -0.04)), 0.085, 0.066, 0.17, HULL, segments=12, smooth=True)
    rocket.cone(lying @ Matrix.Translation((0, 0, 0.13)), 0.066, 0.0, 0.13, NOSE, segments=12, smooth=True)
    rocket.ball(lying @ Matrix.Translation((0.066, 0, 0.05)), 0.032, GLASS, smooth=True)
    for k in range(3):
        fin = lying @ Matrix.Rotation(2 * math.pi * k / 3 + 0.5, 4, "Z") @ Matrix.Translation((0.095, 0, -0.14))
        rocket.box(fin @ Matrix.Rotation(-0.35, 4, "Y"), (0.075, 0.016, 0.12), NOSE)
    rocket.object(orbit)
    flame = Shape("Flame")
    flame.cone(Matrix.Rotation(math.pi, 4, "X"), 0.048, 0.0, 0.2, FLAME, segments=8)
    fire = flame.object(orbit)
    fire.matrix_local = lying @ Matrix.Translation((0, 0, -0.155))
    flicker = [1.0, 0.7, 1.15, 0.8, 1.05, 0.65, 1.1, 0.85]
    for frame in range(0, 193, 4):
        fire.scale = (1, 1, flicker[frame // 4 % len(flicker)])
        fire.keyframe_insert("scale", frame=1 + frame)
    keep_as(fire, "Fly")

    moon_orbit = empty("Moon's orbit", rotation=(-20, 12, 0))
    moon = Shape("Moon")
    moon.ball(Matrix.Translation((-2.15, 0, 0)), 0.2, ROCK, subdivisions=2)
    moon.object(moon_orbit)

    spin(world, "Fly", 192)
    spin(orbit, "Fly", 96)
    spin(moon_orbit, "Fly", 192, turns=-1)
    export("planet")


JELLY, EYE, WHITE, CHEEK = ("Jelly", 0x58C2A2), ("Eye", 0x24323A), ("White", 0xFFFFFF), ("Cheek", 0xF08A8A)


def jelly():
    start()
    shape = Shape("Jelly")
    body = shape.ball(Matrix.Translation((0, 0, 0.5)), 0.5, JELLY, subdivisions=4, smooth=True)
    for vertex in body:
        # A drop with a flat foot: wider below, and nothing under the ground.
        z = vertex.co.z
        wide = 1.18 - 0.28 * z
        vertex.co = Vector((vertex.co.x * wide, vertex.co.y * wide, max(0.0, 1.06 * z - 0.06)))
    for side in (1, -1):
        shape.ball(Matrix.Translation((side * 0.17, -0.487, 0.56)) @ Matrix.Diagonal((1, 0.5, 1.25, 1)), 0.062, EYE, smooth=True)
        shape.ball(Matrix.Translation((side * 0.185, -0.517, 0.595)), 0.02, WHITE, subdivisions=1, smooth=True)
        shape.ball(Matrix.Translation((side * 0.30, -0.443, 0.44)) @ Matrix.Rotation(side * 0.6, 4, "Z") @ Matrix.Diagonal((1.2, 0.35, 0.75, 1)), 0.055, CHEEK, smooth=True)
    thing = shape.object()

    thing.shape_key_add(name="Basis")
    def key(name, change):
        made = thing.shape_key_add(name=name)
        for vertex, point in zip(thing.data.vertices, made.data):
            point.co = change(vertex.co)
    key("Squash", lambda p: Vector((p.x * (1.32 - 0.12 * p.z), p.y * (1.32 - 0.12 * p.z), p.z * 0.6)))
    key("Stretch", lambda p: Vector((p.x * 0.84, p.y * 0.84, p.z * 1.28)))
    key("Lean", lambda p: Vector((p.x + 0.35 * p.z * p.z, p.y, p.z)))
    keys = thing.data.shape_keys

    def action(name, frames, pose):
        for frame in range(frames + 1):
            up, turn, values = pose(frame / frames)
            thing.location = (0, 0, up)
            thing.rotation_euler = (0, 0, turn)
            thing.keyframe_insert("location", frame=1 + frame)
            thing.keyframe_insert("rotation_euler", frame=1 + frame)
            for block in keys.key_blocks[1:]:
                block.value = values.get(block.name, 0.0)
                block.keyframe_insert("value", frame=1 + frame)
        for owner in (thing, keys):
            even(owner.animation_data.action)
            keep_as(owner, name)
        thing.location = (0, 0, 0)
        thing.rotation_euler = (0, 0, 0)
        for block in keys.key_blocks[1:]:
            block.value = 0.0

    def hop(t):
        # Down to gather strength, up and over, and a landing that swings out.
        if t < 0.25:
            return 0.0, 0.0, {"Squash": math.sin(math.pi / 2 * min(1.0, t / 0.18))}
        if t < 0.7:
            s = (t - 0.25) / 0.45
            fast = abs(1 - 2 * s)
            return 2.6 * s * (1 - s), 0.0, {"Stretch": 0.9 * fast * fast, "Squash": max(0.0, 1 - s * 8)}
        s = (t - 0.7) / 0.3
        swing = math.cos(s * 3 * math.pi) * (1 - s) ** 2
        return 0.0, 0.0, {"Squash": max(0.0, swing), "Stretch": max(0.0, -swing)}

    def dance(t):
        a = 2 * math.pi * t
        beat = math.sin(2 * a)
        return 0.0, 0.5 * math.sin(a), {"Lean": math.sin(a), "Squash": max(0.0, beat) * 0.5, "Stretch": max(0.0, -beat) * 0.6}

    action("Hop", 30, hop)
    action("Dance", 36, dance)
    export("jelly")


planet()
jelly()
