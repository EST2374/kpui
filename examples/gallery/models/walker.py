"""
The gallery's walking figure: built, rigged and animated in Blender, exported as glTF.

kpui reads what Blender exports (Model3D.gltf). This script is the "artist" of the gallery's
example: it models a small figure from tubes and balls, gives it a skeleton of thirteen bones
and two actions, "Walk" and "Wave", exports it as a .glb with Blender's own exporter, and
writes that file as text into WalkerModel.kt, since the gallery has no files of its own on
its platforms. After a change here, run

    blender --background --python examples/gallery/models/walker.py

or the same with Python's `bpy` module in place of Blender (`pip install bpy`, then
`python3 examples/gallery/models/walker.py`). `-- --keep` (after Blender's own arguments)
or `--keep` also leaves walker.blend and walker.glb beside this script, to open and look at.
Made with Blender 5.3.
"""

import base64
import math
import os
import sys
import tempfile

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


MATERIALS = [
    ("Coat", 0x3F48B4),
    ("Trousers", 0x2C3150),
    ("Skin", 0xEBC3A6),
    ("Hair", 0x2F2A3A),
    ("Scarf", 0xF0B440),
    ("Shoes", 0xFBF8F3),
]
BONES = [
    # name, parent, head, tail (Blender's axes: x to the figure's left, -y ahead of it, z up)
    ("Hips", None, (0, 0, 0.92), (0, 0, 1.08)),
    ("Spine", "Hips", (0, 0, 1.08), (0, 0, 1.42)),
    ("Head", "Spine", (0, 0, 1.42), (0, 0, 1.76)),
    ("UpperArm.L", "Spine", (0.235, 0, 1.34), (0.235, 0, 1.07)),
    ("LowerArm.L", "UpperArm.L", (0.235, 0, 1.07), (0.235, 0, 0.78)),
    ("UpperArm.R", "Spine", (-0.235, 0, 1.34), (-0.235, 0, 1.07)),
    ("LowerArm.R", "UpperArm.R", (-0.235, 0, 1.07), (-0.235, 0, 0.78)),
    ("UpperLeg.L", "Hips", (0.09, 0, 0.92), (0.09, 0, 0.50)),
    ("LowerLeg.L", "UpperLeg.L", (0.09, 0, 0.50), (0.09, 0, 0.09)),
    ("Foot.L", "LowerLeg.L", (0.09, 0, 0.09), (0.09, -0.16, 0.03)),
    ("UpperLeg.R", "Hips", (-0.09, 0, 0.92), (-0.09, 0, 0.50)),
    ("LowerLeg.R", "UpperLeg.R", (-0.09, 0, 0.50), (-0.09, 0, 0.09)),
    ("Foot.R", "LowerLeg.R", (-0.09, 0, 0.09), (-0.09, -0.16, 0.03)),
]
GROUP = {name: i for i, (name, _, _, _) in enumerate(BONES)}


# -------------------------------------------------------------------------------------------
# The mesh
# -------------------------------------------------------------------------------------------

def blend(z, joint, above, below, zone=0.07):
    """Weights of a limb's vertex at height z: the bone above the joint, the one below, mixed near it."""
    t = min(1.0, max(0.0, (joint + zone - z) / (2 * zone)))
    return {above: 1.0 - t, below: t}


def weigh(deform, vertex, weights):
    for bone, weight in weights.items():
        if weight > 0.001:
            vertex[deform][GROUP[bone]] = weight


def tube(bm, deform, x, rings, material, weights, segments=10):
    """A tube along z at x: rings of (z, radius across, radius front to back), closed at both ends."""
    loops = []
    for z, rx, ry in rings:
        loop = []
        for s in range(segments):
            a = 2 * math.pi * s / segments
            v = bm.verts.new((x + math.cos(a) * rx, math.sin(a) * ry, z))
            weigh(deform, v, weights(z))
            loop.append(v)
        loops.append(loop)
    faces = []
    for lower, upper in zip(loops, loops[1:]):
        for s in range(segments):
            n = (s + 1) % segments
            faces.append(bm.faces.new((lower[s], lower[n], upper[n], upper[s])))
    faces.append(bm.faces.new(list(reversed(loops[0]))))
    faces.append(bm.faces.new(loops[-1]))
    for face in faces:
        face.material_index = material
        face.smooth = True


def ball(bm, deform, centre, radii, material, bone, u=10, v=6, keep=None):
    """A ball squashed to radii, held by one bone; keep(co) leaves a part of it out (a cap of hair)."""
    made = bmesh.ops.create_uvsphere(
        bm, u_segments=u, v_segments=v, radius=1.0,
        matrix=Matrix.Translation(centre) @ Matrix.Diagonal((*radii, 1.0)),
    )["verts"]
    if keep is not None:
        gone = [vertex for vertex in made if not keep(vertex.co)]
        bmesh.ops.delete(bm, geom=gone, context="VERTS")
        made = [vertex for vertex in made if vertex.is_valid]
    faces = set()
    for vertex in made:
        weigh(deform, vertex, {bone: 1.0})
        faces.update(vertex.link_faces)
    for face in faces:
        face.material_index = material
        face.smooth = True


def build_mesh():
    mesh = bpy.data.meshes.new("Walker")
    for name, rgb in MATERIALS:
        material = bpy.data.materials.new(name)
        material.use_nodes = True
        shader = material.node_tree.nodes["Principled BSDF"]
        shader.inputs["Base Color"].default_value = linear(rgb)
        shader.inputs["Roughness"].default_value = 0.8
        # Fronts only: kpui draws no backs, and says so by not doubling a closed shape.
        material.use_backface_culling = True
        mesh.materials.append(material)
    coat, trousers, skin, hair, scarf, shoes = range(6)

    bm = bmesh.new()
    deform = bm.verts.layers.deform.verify()

    for side, name in ((1, "L"), (-1, "R")):
        tube(bm, deform, side * 0.09,
             [(0.09, 0.058, 0.058), (0.22, 0.062, 0.062), (0.43, 0.066, 0.066), (0.50, 0.068, 0.068),
              (0.57, 0.07, 0.07), (0.78, 0.078, 0.078), (0.94, 0.082, 0.082)],
             trousers, lambda z, n=name: blend(z, 0.50, "UpperLeg." + n, "LowerLeg." + n))
        ball(bm, deform, (side * 0.09, -0.055, 0.052), (0.066, 0.135, 0.052), shoes, "Foot." + name, u=8, v=5)
        tube(bm, deform, side * 0.235,
             [(0.80, 0.044, 0.044), (0.94, 0.048, 0.048), (1.02, 0.05, 0.05), (1.07, 0.052, 0.052),
              (1.12, 0.054, 0.054), (1.28, 0.058, 0.058), (1.36, 0.05, 0.05)],
             coat, lambda z, n=name: blend(z, 1.07, "UpperArm." + n, "LowerArm." + n, zone=0.06), segments=8)
        ball(bm, deform, (side * 0.235, 0, 0.77), (0.052, 0.052, 0.058), skin, "LowerArm." + name, u=8, v=5)
        # An eye, a little proud of the face.
        ball(bm, deform, (side * 0.058, -0.148, 1.615), (0.019, 0.012, 0.024), hair, "Head", u=6, v=4)

    tube(bm, deform, 0,
         [(0.88, 0.15, 0.10), (0.96, 0.185, 0.125), (1.10, 0.18, 0.12), (1.24, 0.195, 0.125),
          (1.35, 0.185, 0.115), (1.41, 0.11, 0.085)],
         coat, lambda z: blend(z, 1.10, "Spine", "Hips", zone=0.12), segments=12)
    tube(bm, deform, 0, [(1.375, 0.125, 0.105), (1.40, 0.14, 0.12), (1.44, 0.14, 0.12), (1.465, 0.125, 0.105)],
         scarf, lambda z: {"Spine": 1.0}, segments=12)
    ball(bm, deform, (0, 0, 1.60), (0.16, 0.16, 0.165), skin, "Head", u=12, v=8)
    # Hair: a cap over the top and the back that leaves the face free, and a bun.
    ball(bm, deform, (0, 0.012, 1.612), (0.172, 0.172, 0.172), hair, "Head", u=12, v=8,
         keep=lambda co: co.z > 1.70 or co.y > 0.0)
    ball(bm, deform, (0, 0.135, 1.735), (0.07, 0.07, 0.07), hair, "Head", u=8, v=5)

    bm.normal_update()
    bm.to_mesh(mesh)
    bm.free()
    return mesh


# -------------------------------------------------------------------------------------------
# The skeleton
# -------------------------------------------------------------------------------------------

def build_armature(collection):
    data = bpy.data.armatures.new("Skeleton")
    armature = bpy.data.objects.new("Walker", data)
    collection.objects.link(armature)
    bpy.context.view_layer.objects.active = armature
    bpy.ops.object.mode_set(mode="EDIT")
    for name, parent, head, tail in BONES:
        bone = data.edit_bones.new(name)
        bone.head = head
        bone.tail = tail
        if parent is not None:
            bone.parent = data.edit_bones[parent]
    bpy.ops.object.mode_set(mode="OBJECT")
    for bone in armature.pose.bones:
        bone.rotation_mode = "QUATERNION"
    return armature


def turn(armature, name, *turns):
    """
    Turns a bone from its rest by angles about the figure's axes, not the bone's own: "x" is the
    axis from its right to its left (a positive turn swings what hangs down backwards), "y" the
    one from front to back, "z" up.
    """
    rotation = Matrix.Identity(3)
    for axis, degrees in turns:
        rotation = Matrix.Rotation(math.radians(degrees), 3, axis.upper()) @ rotation
    rest = armature.data.bones[name].matrix_local.to_3x3()
    armature.pose.bones[name].rotation_quaternion = (rest.inverted() @ rotation @ rest).to_quaternion()


def key(armature, frame, location=("Hips",)):
    for bone in armature.pose.bones:
        bone.keyframe_insert("rotation_quaternion", frame=frame)
    for name in location:
        armature.pose.bones[name].keyframe_insert("location", frame=frame)


def action(armature, name, frames, pose):
    """An action of that many frames, pose(armature, t) setting the bones for t from 0 to 1; it loops."""
    made = bpy.data.actions.new(name)
    armature.animation_data.action = made
    for frame in range(frames + 1):
        for bone in armature.pose.bones:
            bone.rotation_quaternion = (1, 0, 0, 0)
            bone.location = (0, 0, 0)
        pose(armature, frame / frames)
        key(armature, frame + 1)
    # Put aside on a track of its own, where the exporter finds every action.
    track = armature.animation_data.nla_tracks.new()
    track.name = name
    track.strips.new(name, 1, made)
    armature.animation_data.action = None
    for bone in armature.pose.bones:
        bone.rotation_quaternion = (1, 0, 0, 0)
        bone.location = (0, 0, 0)


def walk(armature, t):
    phase = 2 * math.pi * t
    for side, sign in (("L", 1), ("R", -1)):
        swing = math.sin(phase) * sign
        lift = max(0.0, math.cos(phase) * sign)
        turn(armature, "UpperLeg." + side, ("x", -30 * swing - 6 * lift))
        turn(armature, "LowerLeg." + side, ("x", 6 + 52 * lift))
        turn(armature, "Foot." + side, ("x", -8 * swing - 12 * lift))
        turn(armature, "UpperArm." + side, ("x", 26 * swing), ("y", -4 * sign))
        turn(armature, "LowerArm." + side, ("x", -18 - 14 * max(0.0, -swing)))
    turn(armature, "Hips", ("z", 5 * math.sin(phase)))
    turn(armature, "Spine", ("z", -10 * math.sin(phase)), ("x", -3))
    turn(armature, "Head", ("z", 5 * math.sin(phase)))
    # Up at each step: the hips' bone points up, so its own y is the figure's z.
    armature.pose.bones["Hips"].location = (0, 0.022 * math.cos(2 * phase) - 0.022, 0)


def wave(armature, t):
    def ease(x):
        x = min(1.0, max(0.0, x))
        return x * x * (3 - 2 * x)
    # Up in the first fifth, down in the last, waving three times in between.
    up = ease(t / 0.2) * ease((1 - t) / 0.2)
    sway = math.sin(2 * math.pi * 3 * (t - 0.2) / 0.6) if 0.2 < t < 0.8 else 0.0
    turn(armature, "UpperArm.R", ("y", 118 * up))
    turn(armature, "LowerArm.R", ("y", (38 + 26 * sway) * up))
    turn(armature, "Head", ("y", 7 * up), ("z", -8 * up))
    turn(armature, "Spine", ("y", -3 * up))
    turn(armature, "UpperArm.L", ("y", -5 * up))


def main():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.fps = FPS
    collection = scene.collection

    armature = build_armature(collection)
    body = bpy.data.objects.new("Body", build_mesh())
    collection.objects.link(body)
    for name, _, _, _ in BONES:
        body.vertex_groups.new(name=name)
    body.parent = armature
    body.modifiers.new("Skeleton", "ARMATURE").object = armature

    armature.animation_data_create()
    action(armature, "Walk", FPS, walk)
    action(armature, "Wave", 2 * FPS, wave)

    keep = "--keep" in sys.argv
    folder = HERE if keep else tempfile.mkdtemp()
    if keep:
        bpy.ops.wm.save_as_mainfile(filepath=os.path.join(HERE, "walker.blend"))
    exported = os.path.join(folder, "walker.glb")
    bpy.ops.export_scene.gltf(
        filepath=exported,
        export_format="GLB",
        export_yup=True,
        export_animations=True,
        export_animation_mode="NLA_TRACKS",
        # Leave out what an action does not move: a smaller file, and an action that moves
        # only an arm can then play over another one.
        export_optimize_animation_size=True,
        export_optimize_animation_keep_anim_armature=False,
        export_skins=True,
        export_texcoords=False,
        export_tangents=False,
        export_morph=False,
        export_cameras=False,
        export_lights=False,
    )
    embed(exported)


def embed(exported):
    """Writes the exported file into WalkerModel.kt as base64, a hundred characters a line."""
    with open(exported, "rb") as file:
        data = file.read()
    text = base64.b64encode(data).decode("ascii")
    lines = [text[i:i + 100] for i in range(0, len(text), 100)]
    target = os.path.join(HERE, "..", "src", "commonMain", "kotlin", "dev", "kpui", "examples", "gallery", "WalkerModel.kt")
    with open(target, "w", encoding="utf-8") as out:
        out.write(KOTLIN.replace("@BYTES@", str(len(data))).replace("@LINES@", "\n".join(f'        "{line}",' for line in lines)))
    print(f"walker.glb: {len(data)} bytes, written into {os.path.normpath(target)}")


KOTLIN = """package dev.kpui.examples.gallery

import dev.kpui.Model3D
import kotlin.io.encoding.Base64

/**
 * The walking figure of the gallery's 3D section: a model built, rigged and animated in Blender
 * and exported as a glTF file (.glb, @BYTES@ bytes), which is below as base64 because the gallery
 * has no files of its own on its platforms. An app would read the bytes from its resources.
 *
 * Written by `examples/gallery/models/walker.py`, which is the figure's source: change it
 * there and run it again.
 */
internal object WalkerModel {
    /** The model, read when first asked for: thirteen bones, the actions "Walk" and "Wave". */
    val model: Model3D by lazy { Model3D.gltf(Base64.decode(DATA.joinToString(""))) }

    private val DATA = arrayOf(
@LINES@
    )
}
"""


main()
