"""
What the weather's Blender scenes are built with: shapes, colours, baked shade, export.

Places are given as kpui has them, x to the right, y up, z towards the viewer; `at` turns them
into Blender's. Every part becomes a mesh with its colours at its corners, and `shade` darkens
those where little light comes in (ambient occlusion), which no light at run time would show.
"""
import base64
import json
import math
import os
import random
import struct

import bpy  # first: as a Python module, it is what brings bmesh and mathutils along

import bmesh
from mathutils import Matrix, Vector, noise
from mathutils.bvhtree import BVHTree

HERE = os.path.dirname(os.path.abspath(__file__))
KOTLIN = os.path.join(HERE, "..", "..", "src", "commonMain", "kotlin", "dev", "kpui", "examples", "apps", "weather")


def at(x, y, z):
    """A place given as kpui has it, as Blender has it."""
    return Vector((x, -z, y))


def rgb(value):
    return (value >> 16 & 255) / 255, (value >> 8 & 255) / 255, (value & 255) / 255


def mix(a, b, t):
    t = min(1.0, max(0.0, t))
    return tuple(p + (q - p) * t for p, q in zip(a, b))


def linear(c):
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def ease(t):
    t = min(1.0, max(0.0, t))
    return t * t * (3 - 2 * t)


# -------------------------------------------------------------------------------------------
# Shapes, each a bmesh
# -------------------------------------------------------------------------------------------

def ball(centre, radii, detail=2):
    """A ball of triangles alike all round, squashed to radii (x, y, z as kpui has them)."""
    if not hasattr(radii, "__len__"):
        radii = (radii,) * 3
    bm = bmesh.new()
    size = Matrix.Diagonal((radii[0], radii[2], radii[1], 1.0))
    bmesh.ops.create_icosphere(bm, subdivisions=detail, radius=1.0, matrix=Matrix.Translation(at(*centre)) @ size)
    return bm


def box(centre, size, round_by=0.0, segments=2, turn=None):
    """A box around centre with its edges rounded, turned by the matrix `turn` about its middle."""
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0, matrix=Matrix.Diagonal((size[0], size[2], size[1], 1.0)))
    if round_by > 0:
        bmesh.ops.bevel(bm, geom=bm.edges[:], offset=round_by, segments=segments, profile=0.5, affect="EDGES", clamp_overlap=True)
    if turn is not None:
        bmesh.ops.transform(bm, matrix=turn, verts=bm.verts)
    bmesh.ops.translate(bm, vec=at(*centre), verts=bm.verts)
    return bm


def seen(bm):
    """Leaves of a box only what a viewer in front and above sees of it: its top and its front."""
    bm.normal_update()
    bmesh.ops.delete(bm, geom=[f for f in bm.faces if f.normal.z < 0.1 and f.normal.y > -0.1], context="FACES")
    return bm


def tube(points, radii, segments=8, flat=1.0, capped=True, closed=False):
    """
    A tube through points, as thick at each as radii say; `flat` squashes it across its bend.
    `closed`: a ring, whose last point is joined to its first without a seam.
    """
    points = [at(*p) for p in points]
    if not hasattr(radii, "__len__"):
        radii = [radii] * len(points)
    bm = bmesh.new()
    rings = []
    side = None
    count = len(points)
    for i, p in enumerate(points):
        if closed:
            along = (points[(i + 1) % count] - points[i - 1]).normalized()
        else:
            along = (points[min(i + 1, count - 1)] - points[max(i - 1, 0)]).normalized()
        if side is None:
            side = along.orthogonal().normalized()
            if abs(along.z) > 0.9:
                side = Vector((1, 0, 0))
        side = (side - along * side.dot(along)).normalized()
        up = along.cross(side)
        rings.append([bm.verts.new(p + (side * math.cos(a) + up * math.sin(a) * flat) * radii[i])
                      for a in (2 * math.pi * s / segments for s in range(segments))])
    for low, high in zip(rings, rings[1:] + rings[:1] if closed else rings[1:]):
        for s in range(segments):
            n = (s + 1) % segments
            bm.faces.new((low[s], low[n], high[n], high[s]))
    if capped and not closed:
        bm.faces.new(list(reversed(rings[0])))
        bm.faces.new(rings[-1])
    return bm


def lathe(profile, segments=12, centre=(0, 0, 0)):
    """The profile's (radius, height) points turned about the upright axis at centre."""
    bm = bmesh.new()
    rings = []
    for radius, height in profile:
        if radius < 1e-4:
            rings.append([bm.verts.new(at(centre[0], centre[1] + height, centre[2]))])
        else:
            rings.append([bm.verts.new(at(centre[0] + math.cos(a) * radius, centre[1] + height, centre[2] - math.sin(a) * radius))
                          for a in (2 * math.pi * s / segments for s in range(segments))])
    for low, high in zip(rings, rings[1:]):
        for s in range(segments):
            n = (s + 1) % segments
            corners = [low[s % len(low)], low[n % len(low)], high[n % len(high)], high[s % len(high)]]
            kept = list(dict.fromkeys(corners))
            if len(kept) >= 3:
                bm.faces.new(kept)
    return bm


def sheet(rows):
    """A surface through rows of places."""
    bm = bmesh.new()
    made = [[bm.verts.new(at(*p)) for p in row] for row in rows]
    for a, b in zip(made, made[1:]):
        for i in range(len(a) - 1):
            bm.faces.new((a[i], a[i + 1], b[i + 1], b[i]))
    return bm


def leaf(root, tip, width, droop=0.0, fold=0.25, steps=4):
    """A leaf from root to tip, both its sides shown, drooping between them and folded along its middle."""
    a, b = Vector(root), Vector(tip)
    along = b - a
    side = along.cross(Vector((0, 1, 0)))
    side = side.normalized() if side.length > 1e-5 else Vector((1, 0, 0))
    rows = []
    for i in range(steps + 1):
        t = i / steps
        middle = a + along * t + Vector((0, droop * math.sin(math.pi * t), 0))
        w = width * math.sin(math.pi * min(1.0, 0.08 + t * 0.92)) ** 0.8 * (1 - 0.25 * t)
        lift = Vector((0, w * fold, 0))
        rows.append([middle - side * w + lift, middle, middle + side * w + lift])
    front = sheet(rows)
    back = sheet([list(reversed(row)) for row in rows])
    return join([front, back])


def facing(bm, direction):
    """Turns a flat shape's faces so that they look along direction, given as kpui has it; the same shape."""
    bm.normal_update()
    if sum(f.normal.dot(at(*direction)) * f.calc_area() for f in bm.faces) < 0:
        bmesh.ops.reverse_faces(bm, faces=bm.faces[:])
    return bm


def sliced(bm, axis, where, only_at=None):
    """
    The shape with an edge all along where its x, y or z, as kpui has them, is `where`: a line to
    take something away at, or for two colours to meet in. `only_at`: only in the faces around
    places that only_at(place) holds for.
    """
    across = at(*((1, 0, 0) if axis == "x" else (0, 1, 0) if axis == "y" else (0, 0, 1)))
    faces = bm.faces[:]
    if only_at:
        faces = [f for f in faces if only_at((lambda c: (c.x, c.z, -c.y))(f.calc_center_median()))]
    geom = list({v for f in faces for v in f.verts}) + list({e for f in faces for e in f.edges}) + faces
    return bmesh.ops.bisect_plane(bm, geom=geom, plane_co=across * where, plane_no=across, dist=1e-5)["geom_cut"]


def bordered(bm, inside, snap=0.15):
    """
    The shape with an edge all along where inside(place) begins to hold, place as kpui has it:
    a line that is no plane, for two colours to meet in or to take something away at. A corner
    close to the line is moved onto it, every other edge that crosses it gets a corner there.
    Gives the line's edges.
    """
    def holds(co):
        return bool(inside((co.x, co.z, -co.y)))

    def crossing(a, b):
        low, high = 0.0, 1.0
        for _ in range(16):
            middle = (low + high) / 2
            if holds(a.co.lerp(b.co, middle)) == side[a]:
                low = middle
            else:
                high = middle
        return (low + high) / 2
    bmesh.ops.triangulate(bm, faces=bm.faces[:])
    side = {v: holds(v.co) for v in bm.verts}
    moved = {}
    for e in bm.edges:
        a, b = e.verts
        if side[a] != side[b]:
            t = crossing(a, b)
            if t < snap:
                moved.setdefault(a, a.co.lerp(b.co, t))
            elif t > 1 - snap:
                moved.setdefault(b, a.co.lerp(b.co, t))
    for v, co in moved.items():
        v.co = co
    line = set(moved)
    for e in bm.edges[:]:
        a, b = e.verts
        if a not in line and b not in line and side[a] != side[b]:
            line.add(bmesh.utils.edge_split(e, a, crossing(a, b))[1])
    for f in bm.faces[:]:
        corners = f.verts[:]
        if len(corners) > 3:
            on = [k for k, v in enumerate(corners) if v in line]
            if len(on) == 2 and on[1] - on[0] not in (1, len(corners) - 1):
                bmesh.utils.face_split(f, corners[on[0]], corners[on[1]])
    bmesh.ops.triangulate(bm, faces=[f for f in bm.faces if len(f.verts) > 3])

    def within(f):
        beside = [side[v] for v in f.verts if v not in line]
        return beside[0] if beside else holds(f.calc_center_median())
    return [e for e in bm.edges if e.verts[0] in line and e.verts[1] in line and len(e.link_faces) == 2 and within(e.link_faces[0]) != within(e.link_faces[1])]


def without(bm, where):
    """
    The shape without the faces that lie wholly at places where(place) holds for: what something
    else lies on and covers. Left in, kpui would draw now the one, now the other on top.
    """
    covered = [f for f in bm.faces if all(where((v.co.x, v.co.z, -v.co.y)) for v in f.verts)]
    bmesh.ops.delete(bm, geom=covered, context="FACES")
    return bm


def sunk(other, deep):
    """
    Whether a place is inside the closed skins of other, further than `deep` under them; `deep`
    can be given for each place.
    """
    other.normal_update()
    tree = BVHTree.FromBMesh(other)

    def leaves(p, towards):
        # Going on from a place inside a skin, one leaves it once more than one enters it, however many skins lie in each other.
        count = 0
        for _ in range(64):
            hit, normal, _, _ = tree.ray_cast(p, towards)
            if hit is None:
                break
            count += 1 if normal.dot(towards) > 0 else -1
            p = hit + towards * 1e-5
        return count > 0

    def hidden(place):
        p = at(*place)
        return tree.find_nearest(p)[3] > (deep(place) if callable(deep) else deep) and leaves(p, Vector((0, 0, 1))) and leaves(p, Vector((1, 0, 0)))
    return hidden


def outside(bm, other, deep=0.004):
    """
    The shape without what of it is inside the closed skins of other, cut off a little under
    them: a neck ends in its collar, a leg in its shoe. Left in, it would be sorted with what is
    seen, and show through it. `deep`: how far under them, which deep(place) can say for each place.
    """
    hidden = sunk(other, deep)
    bordered(bm, hidden)
    bmesh.ops.delete(bm, geom=[f for f in bm.faces if hidden((lambda c: (c.x, c.z, -c.y))(f.calc_center_median()))], context="FACES")
    return bm


def join(parts):
    """One bmesh of several, which are used up."""
    out = bmesh.new()
    for part in parts:
        mesh = bpy.data.meshes.new("part")
        part.to_mesh(mesh)
        part.free()
        out.from_mesh(mesh)
        bpy.data.meshes.remove(mesh)
    return out


def melt(parts, voxel, triangles, smooth=4, swell=0.0, seed=0, scale=1.0, even=1):
    """
    Several shapes melted into one skin, as clay is: no part goes through another any more. The
    skin is smoothed, dented by noise of `swell` if asked, and cut down to so many triangles;
    what the cutting left uneven is drawn smooth again in `even` rounds.
    """
    whole = join(parts)
    bmesh.ops.triangulate(whole, faces=whole.faces[:])
    mesh = bpy.data.meshes.new("melt")
    whole.to_mesh(mesh)
    whole.free()
    thing = bpy.data.objects.new("melt", mesh)
    bpy.context.scene.collection.objects.link(thing)
    remesh = thing.modifiers.new("Remesh", "REMESH")
    remesh.mode = "VOXEL"
    remesh.voxel_size = voxel
    if smooth:
        smoother = thing.modifiers.new("Smooth", "SMOOTH")
        smoother.factor = 0.5
        smoother.iterations = smooth
    out = bmesh.new()
    out.from_object(thing, bpy.context.evaluated_depsgraph_get())
    if swell:
        out.normal_update()
        moves = [v.normal * swell * noise.noise(v.co * scale + Vector((seed * 7.3, seed * 1.7, 0))) for v in out.verts]
        for v, move in zip(out.verts, moves):
            v.co += move
    bpy.data.objects.remove(thing)
    bpy.data.meshes.remove(mesh)
    return evened(cut_down(out, triangles), even)


def evened(bm, rounds=1):
    """
    Draws every corner towards the middle of its neighbours and then a little more than half as
    far away from where those are now: the bumps that cutting down leaves go, the size stays
    (Taubin's smoothing). An open edge keeps its place, so a hem stays where it was cut.
    """
    edge = {v for e in bm.edges if len(e.link_faces) < 2 for v in e.verts}
    for _ in range(rounds):
        for factor in (0.5, -0.53):
            moves = {}
            for v in bm.verts:
                if v in edge or not v.link_edges:
                    continue
                near = [e.other_vert(v).co for e in v.link_edges]
                moves[v] = (sum(near, Vector()) / len(near) - v.co) * factor
            for v, move in moves.items():
                v.co += move
    return bm


# How much of the triangles asked for the shapes that `cut_down` makes get.
detail = 1.0


def coarser(part):
    """Makes everything from now on with this part of its triangles, for what is small on the screen and moves."""
    global detail
    detail = part


def cut_down(bm, triangles):
    triangles = max(8, int(triangles * detail))
    bmesh.ops.triangulate(bm, faces=bm.faces[:])
    if len(bm.faces) <= triangles:
        return bm
    mesh = bpy.data.meshes.new("cut")
    bm.to_mesh(mesh)
    thing = bpy.data.objects.new("cut", mesh)
    bpy.context.scene.collection.objects.link(thing)
    less = thing.modifiers.new("Decimate", "DECIMATE")
    less.ratio = triangles / len(bm.faces)
    bm.free()
    out = bmesh.new()
    out.from_object(thing, bpy.context.evaluated_depsgraph_get())
    bpy.data.objects.remove(thing)
    bpy.data.meshes.remove(mesh)
    return out


# -------------------------------------------------------------------------------------------
# Painted parts
# -------------------------------------------------------------------------------------------

class Model:
    """Parts painted and put together into one mesh, with smooth and hard edges as they need them."""

    def __init__(self, name):
        self.name = name
        self.bm = bmesh.new()
        self.colour = self.bm.verts.layers.float_color.new("Color")
        self.kept = self.bm.verts.layers.float_vector.new("Kept")
        self.bones = {}

    def add(self, bm, paint, smooth=True, weights=None, sharp=None, cuts=()):
        """
        Adds a shape painted by a colour or by paint(place, normal), both as kpui has them.
        `sharp`: edges bent by more than so many degrees are hard, their corners being doubled.
        `cuts`: where the paint changes from one colour to another, as ("y", 0.95) for all places
        that high, ("y", 0.95, where) for those of them in faces around a place that where(place)
        holds for, or as inside(place) for the edge of what it holds for. The shape gets an edge
        there with corners for either side, so the colours meet in a clean line and do not run
        into each other across a triangle; its shade stays round.
        """
        bm.normal_update()
        if sharp is not None:
            bent = [e for e in bm.edges if len(e.link_faces) == 2 and e.calc_face_angle(0) > math.radians(sharp)]
            bmesh.ops.split_edges(bm, edges=bent)
            bm.normal_update()
        round_at = {}
        for cut in cuts:
            line = bordered(bm, cut) if callable(cut) else [e for e in sliced(bm, *cut) if isinstance(e, bmesh.types.BMEdge)]
            bm.normal_update()
            for v in {v for e in line for v in e.verts}:
                round_at[v.co.copy().freeze()] = v.normal.copy()
            bmesh.ops.split_edges(bm, edges=line)
        bm.normal_update()
        made = {}
        for v in bm.verts:
            new = self.bm.verts.new(v.co)
            at_cut = round_at.get(v.co.copy().freeze())
            spot, n = v.co, v.normal
            if at_cut is not None and v.link_faces:
                # A corner on a cut is painted as the side its faces are on, and lit as before the cut.
                middle = sum((f.calc_center_median() for f in v.link_faces), Vector()) / len(v.link_faces)
                spot, n = v.co + (middle - v.co).normalized() * 0.002, at_cut
                new[self.kept] = at_cut
            place = (spot.x, spot.z, -spot.y)
            normal = (n.x, n.z, -n.y)
            c = paint(place, normal) if callable(paint) else paint
            new[self.colour] = (*c, 1.0)
            made[v] = new
            if weights is not None:
                self.bones[new] = weights(place)
        for face in bm.faces:
            corners = [made[v] for v in face.verts]
            if self.bm.faces.get(corners):
                continue  # cutting down can leave the same face twice
            new = self.bm.faces.new(corners)
            new.smooth = smooth
        bm.free()
        return self

    def shade(self, strength=0.6, reach=0.7, ground=True, rays=72, others=(), tint=(0.16, 0.18, 0.34), soft=2, joined=False):
        """
        Darkens each corner by how much of the sky over it is hidden within `reach`, towards a cool
        shadow. A corner's shade is evened out with that of its neighbours on the same skin in `soft`
        rounds: few rays and few corners would leave blotches where there is only a soft hollow.
        `joined`: corners in one place that look the same way count as one corner. A wall made of
        pieces with corners of their own is then shaded as one wall; without it each piece is evened
        out by itself, and the shade steps from piece to piece.
        """
        self.bm.normal_update()
        self.bm.verts.ensure_lookup_table()
        corners, faces = [], []

        def take(bm, move=None):
            first = len(corners)
            index = {v: first + i for i, v in enumerate(bm.verts)}
            corners.extend((move @ v.co if move else v.co.copy()) for v in bm.verts)
            faces.extend([index[v] for v in f.verts] for f in bm.faces)

        take(self.bm)
        for other, move in others:
            take(other.bm, move)
        if ground:
            first = len(corners)
            corners.extend(Vector(p) for p in ((-50, -50, 0), (50, -50, 0), (50, 50, 0), (-50, 50, 0)))
            faces.append([first, first + 1, first + 2, first + 3])
        tree = BVHTree.FromPolygons(corners, faces)
        spread = []
        for i in range(rays):
            up = 1 - (i + 0.5) / rays
            a = i * 2.399963
            spread.append(Vector((math.cos(a) * math.sqrt(1 - up * up), math.sin(a) * math.sqrt(1 - up * up), up)))
        darks = {}
        for v in self.bm.verts:
            turn = Vector((0, 0, 1)).rotation_difference(v.normal).to_matrix()
            hidden = total = 0.0
            start = v.co + v.normal * 0.012
            for ray in spread:
                _, _, _, distance = tree.ray_cast(start, turn @ ray, reach)
                total += ray.z
                if distance is not None:
                    hidden += ray.z * (1 - distance / reach)
            darks[v] = hidden / total
        same = {}
        if joined:
            for v in self.bm.verts:
                same.setdefault((*(round(c, 4) for c in v.co), *(round(c, 2) for c in v.normal)), []).append(v)

        def as_one(values):
            for group in same.values():
                if len(group) > 1:
                    mean = sum(values[v] for v in group) / len(group)
                    for v in group:
                        values[v] = mean
        as_one(darks)
        for _ in range(soft):
            evened_out = {}
            for v in self.bm.verts:
                weight, whole = 1.0, darks[v]
                for e in v.link_edges:
                    # Neighbours count the less the further away they are: a wall's far corner says nothing.
                    w = math.exp(-(e.calc_length() / (0.5 * reach)) ** 2)
                    weight += w
                    whole += w * darks[e.other_vert(v)]
                evened_out[v] = whole / weight
            darks = evened_out
            as_one(darks)
        for v in self.bm.verts:
            c = v[self.colour]
            v[self.colour] = (*(mix(c[:3], tuple(p * q for p, q in zip(c[:3], tint)), strength * darks[v])), 1.0)
        return self

    def cut(self, where):
        """Takes away the corners at places where nobody will see them."""
        gone = [v for v in self.bm.verts if where((v.co.x, v.co.z, -v.co.y))]
        for v in gone:
            self.bones.pop(v, None)
        bmesh.ops.delete(self.bm, geom=gone, context="VERTS")
        return self

    def sink_under(self, other, where, depth=0.06):
        """
        Lowers the parts put on so far where they are under the closed skin of another shape, at
        the places where(place) holds for, into a well whose rim is where that skin meets them: a
        collar's top goes down where the neck stands on it. With the other shape cut at these
        parts in its turn (`outside`), the two end at each other, and nothing of one lies right
        under the other to be sorted with it. A hole would do the same, but shows what is
        behind as soon as the two move apart. The other shape stays as it is.
        """
        hidden = sunk(other, 0.0005)

        def inside(place):
            return where(place) and hidden(place)
        before = set(self.bm.verts)
        rim = {v for e in bordered(self.bm, inside) for v in e.verts}
        for v in self.bm.verts:
            if v not in before and self.bones:
                # A corner the cut made moves as a corner beside it does.
                beside = [e.other_vert(v) for e in v.link_edges if e.other_vert(v) in self.bones]
                if beside:
                    self.bones[v] = dict(self.bones[min(beside, key=lambda o: (o.co - v.co).length)])
        for v in self.bm.verts:
            if v not in rim and inside((v.co.x, v.co.z, -v.co.y)):
                v.co.z -= depth
        return self

    def moves_as(self, reach):
        """
        For a place, how the nearest of the parts put on so far moves and how far it is, or None
        beyond `reach`: a rim that ends at them takes their weights, and stays on them however
        the two move.
        """
        self.bm.faces.ensure_lookup_table()
        self.bm.faces.index_update()
        tree = BVHTree.FromBMesh(self.bm)
        faces = self.bm.faces[:]

        def weights(place):
            spot, _, index, far = tree.find_nearest(at(*place), reach)
            if spot is None:
                return None
            corner = min(faces[index].verts, key=lambda v: (v.co - spot).length)
            return (self.bones[corner], far) if corner in self.bones else None
        return weights

    def build(self, bones=None):
        """The mesh as an object; `bones`: the names its weights go to."""
        self.bm.verts.index_update()
        weights = {v.index: w for v, w in self.bones.items()}
        for v in self.bm.verts:
            v[self.colour] = (*(linear(c) for c in v[self.colour][:3]), 1.0)
        mesh = bpy.data.meshes.new(self.name)
        kept = [v[self.kept].copy() for v in self.bm.verts]
        self.bm.verts.layers.float_vector.remove(self.kept)
        self.bm.to_mesh(mesh)
        self.bm.free()
        if any(k.length_squared > 0 for k in kept):
            # The corners doubled along a cut keep the one normal they had, or the cut would show as a fold.
            normals = []
            for face in mesh.polygons:
                for corner in face.vertices:
                    normals.append(kept[corner] if kept[corner].length_squared > 0 else mesh.vertices[corner].normal if face.use_smooth else face.normal)
            mesh.normals_split_custom_set(normals)
        mesh.color_attributes.active_color = mesh.color_attributes["Color"]
        mesh.color_attributes.render_color_index = 0
        mesh.materials.append(painted())
        thing = bpy.data.objects.new(self.name, mesh)
        if bones:
            groups = {name: thing.vertex_groups.new(name=name) for name in bones}
            for index, parts in weights.items():
                whole = sum(parts.values())
                for bone, weight in parts.items():
                    if weight / whole > 0.01:
                        groups[bone].add([index], weight / whole, "REPLACE")
        return thing


def painted():
    """The one material: the colours at the corners, and nothing that shines."""
    made = bpy.data.materials.get("Painted")
    if made is None:
        made = bpy.data.materials.new("Painted")
        made.use_nodes = True
        nodes = made.node_tree
        shader = nodes.nodes["Principled BSDF"]
        shader.inputs["Roughness"].default_value = 1.0
        colour = nodes.nodes.new("ShaderNodeVertexColor")
        colour.layer_name = "Color"
        nodes.links.new(colour.outputs["Color"], shader.inputs["Base Color"])
        made.use_backface_culling = True
    return made


# -------------------------------------------------------------------------------------------
# A body with bones
# -------------------------------------------------------------------------------------------

class Body:
    """A skeleton whose bones are given as kpui has places, and the actions they play."""

    def __init__(self, name, bones):
        self.bones = bones
        self.places = {n: (Vector(h), Vector(t)) for n, _, h, t in bones}
        data = bpy.data.armatures.new(name)
        self.rig = bpy.data.objects.new(name, data)
        bpy.context.scene.collection.objects.link(self.rig)
        bpy.context.view_layer.objects.active = self.rig
        bpy.ops.object.mode_set(mode="EDIT")
        for bone, parent, head, tail in bones:
            made = data.edit_bones.new(bone)
            made.head = at(*head)
            made.tail = at(*tail)
            if parent:
                made.parent = data.edit_bones[parent]
        bpy.ops.object.mode_set(mode="OBJECT")
        for bone in self.rig.pose.bones:
            bone.rotation_mode = "QUATERNION"
        self.rig.animation_data_create()

    def near(self, names, zone):
        """Weights by how near a place is to each of the named bones, mixed over `zone` around a joint."""
        def weigh(place):
            p = Vector(place)
            distances = {}
            for name in names:
                a, b = self.places[name]
                along = b - a
                t = min(1.0, max(0.0, (p - a).dot(along) / along.length_squared))
                distances[name] = (p - (a + along * t)).length
            least = min(distances.values())
            return {n: ease(1 - (d - least) / zone) + 1e-6 for n, d in distances.items() if d - least < zone}
        return weigh

    def wear(self, model):
        thing = model.build([n for n, _, _, _ in self.bones])
        bpy.context.scene.collection.objects.link(thing)
        thing.parent = self.rig
        thing.modifiers.new("Skeleton", "ARMATURE").object = self.rig
        return thing

    def turn(self, bone, *turns):
        """
        Turns a bone from its rest about the body's axes: ("x", d) swings what hangs down
        forwards, ("y", d) turns to its left, ("z", d) leans to its left. The body faces +z.
        """
        rotation = Matrix.Identity(3)
        for axis, degrees in turns:
            name, sign = {"x": ("X", -1), "y": ("Z", 1), "z": ("Y", -1)}[axis]
            rotation = Matrix.Rotation(math.radians(degrees * sign), 3, name) @ rotation
        rest = self.rig.data.bones[bone].matrix_local.to_3x3()
        self.rig.pose.bones[bone].rotation_quaternion = (rest.inverted() @ rotation @ rest).to_quaternion()

    def move(self, bone, x, y, z):
        rest = self.rig.data.bones[bone].matrix_local.to_3x3()
        self.rig.pose.bones[bone].location = rest.inverted() @ at(x, y, z)

    def reach(self, upper, lower, goal, elbow):
        """Bends a limb of two bones so that its end comes to goal, its joint pointing towards elbow."""
        bpy.context.view_layer.update()
        bones = self.rig.pose.bones
        start, end, hint = bones[upper].head.copy(), at(*goal), at(*elbow)
        a, b = bones[upper].length, bones[lower].length
        way = end - start
        far = min(way.length, (a + b) * 0.999)
        way.normalize()
        side = hint - start
        side = (side - way * side.dot(way)).normalized()
        along = (a * a - b * b + far * far) / (2 * far)
        joint = start + way * along + side * math.sqrt(max(0.0, a * a - along * along))
        for bone, direction in ((upper, joint - start), (lower, start + way * far - joint)):
            made = bones[bone]
            turn = made.vector.rotation_difference(direction).to_matrix().to_4x4()
            head = Matrix.Translation(made.head)
            made.matrix = head @ turn @ head.inverted() @ made.matrix
            bpy.context.view_layer.update()

    def turn_to(self, bone, direction):
        """Points a bone somewhere, whatever its parents do."""
        bpy.context.view_layer.update()
        made = self.rig.pose.bones[bone]
        head = Matrix.Translation(made.head)
        made.matrix = head @ made.vector.rotation_difference(at(*direction)).to_matrix().to_4x4() @ head.inverted() @ made.matrix

    def spin(self, bone, angle):
        """Turns a bone about itself, by an angle in radians."""
        self.rig.pose.bones[bone].rotation_quaternion = (math.cos(angle / 2), 0, math.sin(angle / 2), 0)

    def rest(self):
        for bone in self.rig.pose.bones:
            bone.rotation_quaternion = (1, 0, 0, 0)
            bone.location = (0, 0, 0)
            bone.scale = (1, 1, 1)

    def size(self, bone, x, y, z):
        """Stretches a bone and what hangs on it, y along the bone."""
        self.rig.pose.bones[bone].scale = (x, y, z)

    def action(self, name, frames, pose, step=1, keys=("rotation_quaternion",), more=None):
        """
        An action of so many frames, pose(t) setting the bones for t from 0 to 1; it loops.
        `keys`: what of every bone moves; `more`: what else of the bones named there does.
        """
        more = more or {}
        # All poses first: with an action on it, the rig would fall back to the keys it has.
        poses = []
        for frame in range(0, frames + 1, step):
            self.rest()
            pose(frame / frames)
            poses.append((frame, [(b.rotation_quaternion.copy(), b.location.copy(), b.scale.copy()) for b in self.rig.pose.bones]))
        made = bpy.data.actions.new(name)
        self.rig.animation_data.action = made
        last = {}
        for frame, places in poses:
            for bone, (q, location, scale) in zip(self.rig.pose.bones, places):
                # The shorter way round from the key before.
                if bone.name in last and last[bone.name].dot(q) < 0:
                    q = -q
                last[bone.name] = q
                bone.rotation_quaternion, bone.location, bone.scale = q, location, scale
                for key in (*keys, *more.get(bone.name, ())):
                    bone.keyframe_insert(key, frame=frame + 1)
            self.rig.pose.bones[0].keyframe_insert("location", frame=frame + 1)
        track = self.rig.animation_data.nla_tracks.new()
        track.name = name
        track.strips.new(name, 1, made)
        self.rig.animation_data.action = None
        self.rest()


# -------------------------------------------------------------------------------------------
# Out
# -------------------------------------------------------------------------------------------

def start(fps=24):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.context.scene.render.fps = fps
    random.seed(5)


def place(thing, name, x=0.0, y=0.0, z=0.0, turn=0.0, scale=1.0):
    """Puts an object, or another of the same mesh, into the scene; turn is about the upright axis."""
    if thing.name in bpy.context.scene.collection.objects:
        thing = bpy.data.objects.new(name, thing.data)
    bpy.context.scene.collection.objects.link(thing)
    thing.name = name
    thing.location = at(x, y, z)
    thing.rotation_euler = (0, 0, math.radians(turn))
    thing.scale = (scale,) * 3 if not hasattr(scale, "__len__") else (scale[0], scale[2], scale[1])
    return thing


def export(name, folder, keep=False):
    """The scene as <name>.glb in folder; `keep` leaves the .blend file, too."""
    os.makedirs(folder, exist_ok=True)
    if keep:
        bpy.ops.wm.save_as_mainfile(filepath=os.path.join(folder, name + ".blend"))
    path = os.path.join(folder, name + ".glb")
    bpy.ops.export_scene.gltf(
        filepath=path,
        export_format="GLB",
        export_yup=True,
        export_animations=True,
        export_animation_mode="NLA_TRACKS",
        export_optimize_animation_size=True,
        export_optimize_animation_keep_anim_armature=True,
        export_vertex_color="ACTIVE",
        export_texcoords=False,
        export_tangents=False,
        export_morph_tangent=False,
        export_morph_normal=True,
        export_cameras=False,
        export_lights=False,
    )
    pack(path)
    meshes = {o.data.name: sum(len(f.vertices) - 2 for f in o.data.polygons) for o in bpy.data.objects if o.type == "MESH"}
    print(f"{name}.glb: {os.path.getsize(path)} bytes, triangles: {meshes}")
    return path


def thinned(times, values, wide, slack):
    """
    The moments a track needs: those without which the straight line between its neighbours would be
    more than `slack` away from it. Blender writes every frame down.
    """
    keep, spans = {0, len(times) - 1}, [(0, len(times) - 1)]
    while spans:
        first, last = spans.pop()
        worst, where = slack, None
        for k in range(first + 1, last):
            t = (times[k] - times[first]) / (times[last] - times[first])
            off = max(abs(values[k * wide + c] - values[first * wide + c] * (1 - t) - values[last * wide + c] * t) for c in range(wide))
            if off > worst:
                worst, where = off, k
        if where is not None:
            keep.add(where)
            spans += [(first, where), (where, last)]
    return sorted(keep)


def pack(path):
    """
    Writes a .glb anew with its weights, colours and normals in bytes and its turns in 16 bits, as glTF
    allows, its places rounded to half a millimetre, which zips better, and without the tracks of
    bones that stand still and the moments a straight line hits anyway: a third of the size.
    """
    with open(path, "rb") as file:
        data = file.read()
    long = struct.unpack("<I", data[12:16])[0]
    root = json.loads(data[20:20 + long])
    binary = data[28 + long:]
    accessors, views = root["accessors"], root["bufferViews"]
    TYPES = {5120: "b", 5121: "B", 5122: "h", 5123: "H", 5125: "I", 5126: "f"}
    WIDE = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4, "MAT4": 16}

    def read(index):
        a = accessors[index]
        v = views[a["bufferView"]]
        count = a["count"] * WIDE[a["type"]]
        return struct.unpack_from(f"<{count}{TYPES[a['componentType']]}", binary, v.get("byteOffset", 0) + a.get("byteOffset", 0))

    out, made, tracks, new_views, new_accessors = bytearray(), {}, {}, [], []

    def write(index, kind=None, values=None, target=None):
        """The accessor's number in the new file, its values as they are or as `values` of another `kind`."""
        if index not in made:
            a = dict(accessors[index])
            a.pop("byteOffset", None)
            if kind is not None:
                a.update(componentType=kind, normalized=True)
                a.pop("min", None), a.pop("max", None)
            values = values or read(index)
            kind_of, thin = TYPES[a["componentType"]], a["componentType"] == 5120
            # Corners start at a multiple of four bytes.
            packed = b"".join(struct.pack("<3bx", *values[k:k + 3]) for k in range(0, len(values), 3)) if thin else struct.pack(f"<{len(values)}{kind_of}", *values)
            out.extend(b"\0" * (-len(out) % 4))
            view = {"buffer": 0, "byteOffset": len(out), "byteLength": len(packed)}
            if thin:
                view["byteStride"] = 4
            if target:
                view["target"] = target
            out.extend(packed)
            new_views.append(view)
            a["bufferView"] = len(new_views) - 1
            new_accessors.append(a)
            made[index] = len(new_accessors) - 1
        return made[index]

    def write_track(values, kind, shape):
        """The accessor's number of a track's values, one that is there already if it holds the same."""
        key = shape, tuple(values)
        if key not in tracks:
            out.extend(b"\0" * (-len(out) % 4))
            packed = struct.pack(f"<{len(values)}{TYPES[kind]}", *values)
            new_views.append({"buffer": 0, "byteOffset": len(out), "byteLength": len(packed)})
            out.extend(packed)
            a = {"bufferView": len(new_views) - 1, "componentType": kind, "count": len(values) // WIDE[shape], "type": shape}
            if kind != 5126:
                a["normalized"] = True
            if shape == "SCALAR":
                a.update(min=[min(values)], max=[max(values)])
            new_accessors.append(a)
            tracks[key] = len(new_accessors) - 1
        return tracks[key]

    def bytes_of(index):
        full = {5123: 65535, 5126: 1.0, 5121: 255}[accessors[index]["componentType"]]
        return [min(255, max(0, round(v / full * 255))) for v in read(index)]

    def weights_of(index):
        values, whole = read(index), []
        for k in range(0, len(values), 4):
            four = [round(v * 255) for v in values[k:k + 4]]
            four[four.index(max(four))] += 255 - sum(four)  # they have to come to one
            whole += four
        return whole

    for mesh in root.get("meshes", []):
        for part in mesh["primitives"]:
            for name, index in list(part["attributes"].items()):
                if name.startswith("COLOR"):
                    part["attributes"][name] = write(index, 5121, bytes_of(index), 34962)
                elif name == "NORMAL":
                    part["attributes"][name] = write(index, 5120, [round(v * 127) for v in read(index)], 34962)
                elif name.startswith("WEIGHTS"):
                    part["attributes"][name] = write(index, 5121, weights_of(index), 34962)
                elif name == "POSITION":
                    places = [round(v * 2048) / 2048 for v in read(index)]
                    part["attributes"][name] = made_of = write(index, values=places, target=34962)
                    new_accessors[made_of].update(min=[min(places[c::3]) for c in range(3)], max=[max(places[c::3]) for c in range(3)])
                else:
                    part["attributes"][name] = write(index, target=34962)
            part["indices"] = write(part["indices"], target=34963)
    for skin in root.get("skins", []):
        skin["inverseBindMatrices"] = write(skin["inverseBindMatrices"])
    nodes = root.get("nodes", [])
    turning = {}
    for animation in root.get("animations", []):
        for channel in animation["channels"]:
            values = read(animation["samplers"][channel["sampler"]]["output"])
            key = channel["target"]["node"], channel["target"]["path"]
            turning.setdefault(key, []).append(values)
    still = {}
    for (node, path_), all_values in turning.items():
        wide = 4 if path_ == "rotation" else 3
        first = all_values[0][:wide]
        rest = nodes[node].get(path_, {"rotation": (0, 0, 0, 1), "translation": (0, 0, 0), "scale": (1, 1, 1)}[path_])
        if all(abs(v - first[k % wide]) < 1e-4 for values in all_values for k, v in enumerate(values)) and all(abs(a - b) < 1e-4 for a, b in zip(first, rest)):
            still[node, path_] = True
    for animation in root.get("animations", []):
        samplers, channels = [], []
        for channel in animation["channels"]:
            path_ = channel["target"]["path"]
            if (channel["target"]["node"], path_) in still:
                continue
            sampler = dict(animation["samplers"][channel["sampler"]])
            times, values = read(sampler["input"]), read(sampler["output"])
            turns = path_ == "rotation"
            wide = 4 if turns else 3
            if sampler.get("interpolation", "LINEAR") == "LINEAR":
                needed = thinned(times, values, wide, 0.0015 if turns else 0.0005)
                times = [times[k] for k in needed]
                values = [v for k in needed for v in values[k * wide:(k + 1) * wide]]
            sampler["input"] = write_track(times, 5126, "SCALAR")
            if turns:
                sampler["output"] = write_track([max(-32767, min(32767, round(v * 32767))) for v in values], 5122, "VEC4")
            else:
                sampler["output"] = write_track(values, 5126, "VEC3")
            channel["sampler"] = len(samplers)
            samplers.append(sampler)
            channels.append(channel)
        animation["samplers"], animation["channels"] = samplers, channels
    out.extend(b"\0" * (-len(out) % 4))
    root["accessors"], root["bufferViews"] = new_accessors, new_views
    root["buffers"] = [{"byteLength": len(out)}]
    for key in ("extensionsUsed", "extensionsRequired"):
        root[key] = [*root.get(key, []), "KHR_mesh_quantization"]
    text = json.dumps(root, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 4)
    with open(path, "wb") as file:
        file.write(struct.pack("<4sII", b"glTF", 2, 28 + len(text) + len(out)))
        file.write(struct.pack("<I4s", len(text), b"JSON") + text)
        file.write(struct.pack("<I4s", len(out), b"BIN\0") + out)


def embed(paths, target, comment, package="weather"):
    """Writes files as base64 into the Kotlin object `target` of the apps' `package`: they have no files of their own."""
    parts = []
    for name, path in paths.items():
        with open(path, "rb") as file:
            text = base64.b64encode(file.read()).decode("ascii")
        lines = "\n".join(f'        "{text[i:i + 120]}",' for i in range(0, len(text), 120))
        parts.append(f"    val {name}: Array<String> get() = arrayOf(\n{lines}\n    )\n")
    with open(os.path.join(KOTLIN, "..", package, target + ".kt"), "w", encoding="utf-8") as out:
        out.write(f"package dev.kpui.examples.apps.{package}\n\n" + comment + f"internal object {target} {{\n" + "\n".join(parts) + "}\n")
