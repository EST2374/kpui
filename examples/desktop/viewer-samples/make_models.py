"""
The viewer's sample models, made and animated in Blender and exported as glTF (.glb).

planet.glb is a small world with a rocket and a moon around it: plain objects that turn about
empties. jelly.glb hops: shape keys that squash and stretch it. walker.glb, which a skeleton
bends, is the gallery's figure (examples/gallery/models/walker.py --keep). Together they are the
three ways a model moves in kpui. camp.glb brings its own light and cameras: the moon, a fire, a
lantern that swings, one camera that stands and one that flies round. stage.glb has three spots
whose cones sweep over the stage a small robot dances on. After a change here, run

    blender --background --python examples/desktop/viewer-samples/make_models.py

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


def export(name, staged=False):
    """Writes the scene; `staged` takes its cameras and lights along."""
    if "--keep" in sys.argv:
        bpy.ops.wm.save_as_mainfile(filepath=os.path.join(HERE, name + ".blend"))
    path = os.path.join(HERE, name + ".glb")
    bpy.ops.export_scene.gltf(
        filepath=path, export_format="GLB", export_yup=True, export_animations=True,
        export_animation_mode="NLA_TRACKS", export_optimize_animation_size=True,
        export_texcoords=False, export_tangents=False, export_morph=True, export_morph_normal=True,
        export_cameras=staged, export_lights=staged,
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


MEADOW, TENT, TENT_IN, EMBER, LOG = ("Meadow", 0x6FA35E), ("Tent", 0xE08A4B), ("Tent inside", 0x8A4B2A), ("Ember", 0xFFB347), ("Log", 0x8A5F40)
IRON, FIR, STONE = ("Iron", 0x4A4F57), ("Fir", 0x3F7D5A), ("Stone", 0xA9ADB3)
BOARDS, TIN = ("Boards", 0xC9C4CF), ("Tin", 0xE8E8EE)


def lamp(kind, name, color, energy, parent=None):
    data = bpy.data.lights.new(name, kind)
    data.color = linear(color)[:3]
    data.energy = energy
    made = bpy.data.objects.new(name, data)
    made.parent = parent
    bpy.context.scene.collection.objects.link(made)
    return made


def camera(name, at, target, lens, parent=None):
    data = bpy.data.cameras.new(name)
    data.lens = lens
    made = bpy.data.objects.new(name, data)
    made.parent = parent
    made.location = at
    made.rotation_euler = (Vector(target) - Vector(at)).to_track_quat("-Z", "Y").to_euler()
    bpy.context.scene.collection.objects.link(made)
    return made


def camp():
    start()
    dice = random.Random(3)

    # Cut fine, for light falls on corners: the fire's glow on the grass is as round as they allow.
    meadow = Shape("Meadow")
    rings, around = 14, 40
    rows = [[meadow.bm.verts.new((0, 0, 0))]]
    for ring in range(1, rings + 1):
        r = 4.2 * ring / rings
        row = []
        for k in range(around):
            a = 2 * math.pi * (k + 0.5 * (ring % 2)) / around
            calm = min(1.0, max(0.0, (r - 1.6) / 1.5))
            row.append(meadow.bm.verts.new((r * math.cos(a), r * math.sin(a), calm * 0.12 * (math.sin(2.1 * a) + math.sin(3 * a + r)))))
        rows.append(row)
    for k in range(around):
        meadow.bm.faces.new((rows[0][0], rows[1][k], rows[1][(k + 1) % around]))
    for ring in range(1, rings):
        a, b = rows[ring], rows[ring + 1]
        shift = ring % 2
        for k in range(around):
            n = (k + 1) % around
            if shift:
                meadow.bm.faces.new((a[k], b[k], b[n]))
                meadow.bm.faces.new((a[k], b[n], a[n]))
            else:
                meadow.bm.faces.new((a[k], b[k], a[n]))
                meadow.bm.faces.new((b[k], b[n], a[n]))
    meadow._paint(meadow.bm.verts, *MEADOW, True)
    meadow.object()

    tent = Shape("Tent")
    long, wide, high = 1.0, 0.95, 1.25
    at = Matrix.Translation((-1.75, 0.95, 0.0)) @ Matrix.Rotation(math.radians(38), 4, "Z")
    cuts = 8
    for side in (1, -1):
        grid = [[tent.bm.verts.new(at @ Vector((
            side * wide * (1 - v / cuts) + side * 0.05 * math.sin(math.pi * v / cuts), long * (2 * u / cuts - 1), high * v / cuts,
        ))) for u in range(cuts + 1)] for v in range(cuts + 1)]
        faces = []
        for v in range(cuts):
            for u in range(cuts):
                ring = (grid[v][u], grid[v][u + 1], grid[v + 1][u + 1], grid[v + 1][u])
                faces.append(tent.bm.faces.new(ring if side == 1 else ring[::-1]))
        tent._paint([vertex for row in grid for vertex in row], *TENT, False)
    # The back wall follows the bow of the sides.
    bow = [(wide * (1 - v / cuts) + 0.05 * math.sin(math.pi * v / cuts), high * v / cuts) for v in range(cuts)]
    outline = [(x, z) for x, z in bow] + [(0, high)] + [(-x, z) for x, z in reversed(bow)]
    back = [tent.bm.verts.new(at @ Vector((x, long, z))) for x, z in outline]
    tent.bm.faces.new(back[::-1])
    tent._paint(back, *TENT_IN, False)
    for stuff in tent.mesh.materials:
        stuff.use_backface_culling = False
    tent.object()

    fire = Shape("Fireplace")
    for k in range(9):
        a = 2 * math.pi * k / 9
        fire.ball(Matrix.Translation((0.42 * math.cos(a), 0.42 * math.sin(a), 0.05)) @ Matrix.Rotation(a, 4, "Z") @ Matrix.Diagonal((0.8, 1.1, 0.8, 1)), 0.12, STONE, subdivisions=1)
    for k in range(4):
        lean = Matrix.Rotation(math.pi * k / 2 + 0.4, 4, "Z") @ Matrix.Translation((0.24, 0, 0.02)) @ Matrix.Rotation(-0.75, 4, "Y")
        fire.cone(lean, 0.045, 0.04, 0.42, LOG, segments=7)
    for turn, away in ((2.5, 1.35), (4.4, 1.45)):
        lying = Matrix.Rotation(turn, 4, "Z") @ Matrix.Translation((away, -0.5, 0.15)) @ Matrix.Rotation(-math.pi / 2, 4, "X")
        fire.cone(lying, 0.15, 0.15, 1.0, LOG, segments=10)
    fire.object()
    glow = material(EMBER[0], 0x000000).node_tree.nodes["Principled BSDF"]
    glow.inputs["Emission Color"].default_value = linear(EMBER[1])
    glow.inputs["Emission Strength"].default_value = 1.0
    flame = Shape("Flames")
    flame.cone(Matrix.Translation((0, 0, 0.08)), 0.17, 0.0, 0.62, EMBER, segments=8)
    flame.cone(Matrix.Translation((0.1, 0.05, 0.08)) @ Matrix.Rotation(0.25, 4, "Y"), 0.09, 0.0, 0.38, EMBER, segments=7)
    flames = flame.object()
    sizes = [1.0, 0.82, 1.12, 0.9, 1.05, 0.78, 1.08, 0.94]
    for frame in range(0, 193, 4):
        flames.scale = (1, 1, sizes[frame // 4 % len(sizes)])
        flames.keyframe_insert("scale", frame=1 + frame)
    keep_as(flames, "Evening")
    lamp("POINT", "Firelight", 0xFF9A4A, 160).location = (0, 0, 0.75)

    # The lantern hangs on a post and swings, and its light with it.
    post = Shape("Post")
    post.cone(Matrix.Translation((1.75, 0.9, 0)), 0.05, 0.04, 1.75, LOG, segments=8)
    post.box(Matrix.Translation((1.55, 0.9, 1.68)), (0.5, 0.06, 0.06), LOG)
    post.object()
    hook = empty("Lantern")
    hook.location = (1.35, 0.9, 1.65)
    lantern = Shape("Lantern's frame")
    lantern.cone(Matrix.Translation((0, 0, -0.18)), 0.006, 0.006, 0.18, IRON, segments=5)
    lantern.cone(Matrix.Translation((0, 0, -0.26)), 0.1, 0.02, 0.09, IRON, segments=8)
    lantern.cone(Matrix.Translation((0, 0, -0.5)), 0.09, 0.09, 0.03, IRON, segments=8)
    lantern.cone(Matrix.Translation((0, 0, -0.47)), 0.065, 0.065, 0.21, EMBER, segments=8)
    lantern.object(hook)
    lamp("POINT", "Lantern light", 0xFFD08A, 60, hook).location = (0, 0, -0.62)
    for frame in range(0, 193, 4):
        hook.rotation_euler = (0.32 * math.sin(2 * math.pi * frame / 48), 0.12 * math.sin(2 * math.pi * frame / 96), 0)
        hook.keyframe_insert("rotation_euler", frame=1 + frame)
    even(hook.animation_data.action)
    keep_as(hook, "Evening")

    woods = Shape("Firs")
    for k in range(15):
        a = 0.35 + k * 0.29 + dice.uniform(-0.08, 0.08)
        r = dice.uniform(2.9, 3.8)
        tall = dice.uniform(0.9, 1.5)
        foot = Matrix.Translation((r * math.cos(a), r * math.sin(a), 0.0)) @ Matrix.Rotation(dice.random() * 6, 4, "Z")
        woods.cone(foot, 0.07, 0.06, 0.3, BARK, segments=6)
        for step in range(3):
            woods.cone(foot @ Matrix.Translation((0, 0, 0.22 + tall * 0.27 * step)), 0.42 - 0.1 * step, 0.0, tall * 0.5, FIR, segments=9)
    woods.object()

    moon = lamp("SUN", "Moon", 0x9DB8F2, 2.2)
    moon.rotation_euler = (math.radians(38), math.radians(-32), 0)

    camera("By the fire", (1.1, -3.3, 1.05), (-0.25, 0.35, 0.62), 32)
    round_it = empty("Round it")
    camera("Flight", (0, -6.4, 2.6), (0, 0, 0.45), 38, round_it)
    spin(round_it, "Evening", 192)
    export("camp", staged=True)


def stage():
    start()

    # Cut fine, for light falls on corners: a cone's rim is as round as they allow.
    floor = Shape("Stage")
    rings, around = 24, 72
    rows = [[floor.bm.verts.new((0, 0, 0))]]
    for ring in range(1, rings + 1):
        turned = [2 * math.pi * (k + 0.5 * (ring % 2)) / around for k in range(around)]
        rows.append([floor.bm.verts.new((2.4 * ring / rings * math.cos(a), 2.4 * ring / rings * math.sin(a), 0)) for a in turned])
    for k in range(around):
        n = (k + 1) % around
        floor.bm.faces.new((rows[0][0], rows[1][k], rows[1][n]))
        for ring in range(1, rings):
            a, b = rows[ring], rows[ring + 1]
            if ring % 2:
                floor.bm.faces.new((a[k], b[k], b[n]))
                floor.bm.faces.new((a[k], b[n], a[n]))
            else:
                floor.bm.faces.new((a[k], b[k], a[n]))
                floor.bm.faces.new((b[k], b[n], a[n]))
    floor._paint(floor.bm.verts, *BOARDS, True)
    floor.object()
    edge = Shape("Edge")
    upper, lower = ([edge.bm.verts.new((2.4 * math.cos(2 * math.pi * k / around), 2.4 * math.sin(2 * math.pi * k / around), z)) for k in range(around)] for z in (0, -0.25))
    for k in range(around):
        n = (k + 1) % around
        edge.bm.faces.new((lower[k], lower[n], upper[n], upper[k]))
    edge._paint(edge.bm.verts, *IRON, True)
    edge.object()

    frame = Shape("Frame")
    for side in (1, -1):
        frame.cone(Matrix.Translation((2.0 * side, -0.7, 0)), 0.05, 0.05, 2.9, IRON, segments=8)
    frame.box(Matrix.Translation((0, -0.7, 2.86)), (4.2, 0.1, 0.1), IRON)
    frame.object()

    # Each lamp hangs from the frame and sweeps over the stage, and its cone with it.
    for name, x, aim, color, swing in (
        ("Rose", -1.45, (-0.75, -0.55), 0xFF4F8B, 14), ("Warm", 0.0, (0.0, -0.1), 0xFFE2B0, 5), ("Blue", 1.45, (0.75, -0.55), 0x4F8BFF, -14),
    ):
        hung = empty(name)
        hung.location = (x, -0.7, 2.74)
        hung.rotation_mode = "QUATERNION"
        down = Vector((aim[0] - x, aim[1] + 0.7, -2.74)).to_track_quat("-Z", "Y")
        can = Shape(name + " can")
        can.cone(Matrix.Translation((0, 0, -0.2)), 0.13, 0.08, 0.26, IRON, segments=12)
        can.cone(Matrix.Translation((0, 0, -0.205)), 0.115, 0.115, 0.01, (name + " glass", color), segments=12)
        glow = material(name + " glass", color).node_tree.nodes["Principled BSDF"]
        glow.inputs["Emission Color"].default_value = linear(color)
        glow.inputs["Emission Strength"].default_value = 1.0
        can.object(hung)
        beam = lamp("SPOT", name + " light", color, 420, hung)
        beam.location = (0, 0, -0.22)
        beam.data.spot_size = math.radians(30)
        beam.data.spot_blend = 0.25
        for step in range(17):
            sway = Matrix.Rotation(math.radians(swing) * math.sin(2 * math.pi * step / 16), 3, "Y").to_quaternion()
            hung.rotation_quaternion = sway @ down
            hung.keyframe_insert("rotation_quaternion", frame=1 + 6 * step)
        even(hung.animation_data.action)
        hung.rotation_quaternion = down
        keep_as(hung, "Show")

    dancer = empty("Dancer")
    robot = Shape("Robot")
    for side in (1, -1):
        robot.cone(Matrix.Translation((0.13 * side, 0, 0)), 0.09, 0.05, 0.3, IRON, segments=10)
        robot.ball(Matrix.Translation((0.31 * side, -0.02, 0.5)), 0.08, IRON)
        robot.cone(Matrix.Translation((0.07 * side, 0, 1.02)) @ Matrix.Rotation(0.4 * side, 4, "Y"), 0.012, 0.012, 0.16, IRON, segments=6)
        robot.ball(Matrix.Translation((0.1 * side, -0.2, 0.92)), 0.045, IRON, smooth=True)
    robot.cone(Matrix.Translation((0, 0, 0.27)), 0.24, 0.2, 0.42, TIN, segments=20)
    robot.ball(Matrix.Translation((0, 0, 0.88)), 0.22, TIN, subdivisions=3, smooth=True)
    robot.object(dancer)
    for step in range(33):
        beat = 2 * math.pi * step / 8
        dancer.location = (0.18 * math.sin(beat / 2), 0, 0.09 * abs(math.sin(beat / 2)))
        dancer.rotation_euler = (0, 0.12 * math.sin(beat / 2), 0.35 * math.sin(beat / 4))
        dancer.keyframe_insert("location", frame=1 + 3 * step)
        dancer.keyframe_insert("rotation_euler", frame=1 + 3 * step)
    keep_as(dancer, "Show")

    lamp("SUN", "Hall", 0x8F9BC8, 0.25).rotation_euler = (math.radians(35), math.radians(20), 0)
    camera("From the seats", (0.0, -6.6, 2.1), (0, 0, 1.3), 38)
    export("stage", staged=True)


planet()
jelly()
camp()
stage()
