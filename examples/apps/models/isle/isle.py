"""
The island of the isle launcher: its buildings, what lies about, what grows, the boat and the
clouds. One unit is about a storey, as in `IsleMeshes.kt`, which places everything.

The island is turned by a finger and seen from every side, always from above the horizon. kpui
draws the far triangles first and has no other way to tell what is in front, so every shape
here is a skin without anything inside it: no face under another, none below the ground, none
that only shows from below. A window or a door is not laid on its wall but set into it
(`inlay`): the wall has a hole there, and frame and glass fill it in the wall's own plane. A
patch before the wall would be sorted against it triangle by triangle and lose half the time,
and on a layer above the wall it would show through the building from behind.
"""
import math
import os
import random
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "weather"))

import kit  # noqa: E402  (first: it brings Blender along)
import bmesh  # noqa: E402
from kit import Model, at, ball, cut_down, ease, evened, export, facing, join, lathe, melt, mix, place, rgb, sheet, start, tube  # noqa: E402
from mathutils import Vector, noise  # noqa: E402

LIFT = 0.004  # how far the lit glass stands before the dark one: the same triangles, a hair nearer

STONE = rgb(0x8B8F98)
BARK = rgb(0x7A5438)
PLANK = rgb(0xA87C52)
CREAM = rgb(0xF3E7D3)
ROOF = rgb(0xC2603F)
GLASS = rgb(0x7FA3B8)
LIT = rgb(0xFFD98A)
SNOW = rgb(0xF4F8FC)


def away(bm, point):
    """Turns every face to look away from a place inside the shape."""
    bm.normal_update()
    middle = at(*point)
    wrong = [f for f in bm.faces if f.normal.dot(f.calc_center_median() - middle) < 0]
    if wrong:
        bmesh.ops.reverse_faces(bm, faces=wrong)
    return bm


def above(bm, level=0.0):
    """Only what is above the ground: nobody sees the rest, and it would be sorted with what is seen."""
    bmesh.ops.bisect_plane(bm, geom=bm.verts[:] + bm.edges[:] + bm.faces[:], plane_co=at(0, level, 0), plane_no=at(0, 1, 0), clear_inner=True, dist=1e-5)
    return bm


def cells(model, origin, right, up, xs, ys, paint, out):
    """
    A flat wall from origin, of cells between xs along `right` and ys along `up`, each with corners
    of its own: paint(x, y) of a cell's middle gives its colour, a paint for it, or None for a hole.
    Returns the corners of every cell, by its column and row, for what is set into the holes.
    """
    o, r, u = Vector(origin), Vector(right), Vector(up)
    made = {}
    for i in range(len(xs) - 1):
        for j in range(len(ys) - 1):
            colour = paint((xs[i] + xs[i + 1]) / 2, (ys[j] + ys[j + 1]) / 2)
            corners = [[o + r * xs[i] + u * ys[j], o + r * xs[i + 1] + u * ys[j]], [o + r * xs[i] + u * ys[j + 1], o + r * xs[i + 1] + u * ys[j + 1]]]
            made[i, j] = corners
            if colour is not None:
                model.add(facing(sheet(corners), out), colour, smooth=False)
    return made


def inlay(model, corners, fields, out=None, lift=0.0):
    """
    Fills a cell with these corners (two rows of two) with fields one inside the other, as a
    window's frame is in the wall and its glass in the frame: `fields` are (paint, (u0, u1, v0, v1))
    from the outermost in, the first paint being that of the ring from the cell's own edge to the
    next field; a paint of None leaves its ring out. Everything lies in the cell's plane and
    nothing over anything else, so no order of drawing can get it wrong.
    """
    (a, b), (c, d) = [[Vector(p) for p in row] for row in corners]
    normal = (b - a).cross(c - a).normalized()
    if out is not None and normal.dot(Vector(out)) < 0:
        normal = -normal

    def spot(u, v):
        return a.lerp(b, u).lerp(c.lerp(d, u), v) + normal * lift

    def quad(p, q, r, s, paint):
        if (q - p).cross(r - p).length + (r - q).cross(s - q).length < 1e-9:
            return
        model.add(facing(sheet([[p, q], [s, r]]), tuple(normal)), paint, smooth=False)
    outer = (0.0, 1.0, 0.0, 1.0)
    for k, (paint, _) in enumerate(fields):
        u0, u1, v0, v1 = outer
        if k + 1 == len(fields):
            if paint is not None:
                quad(spot(u0, v0), spot(u1, v0), spot(u1, v1), spot(u0, v1), paint)
            break
        i0, i1, j0, j1 = fields[k + 1][1]
        if paint is not None:
            quad(spot(u0, v0), spot(u1, v0), spot(i1, j0), spot(i0, j0), paint)
            quad(spot(u1, v0), spot(u1, v1), spot(i1, j1), spot(i1, j0), paint)
            quad(spot(u1, v1), spot(u0, v1), spot(i0, j1), spot(i1, j1), paint)
            quad(spot(u0, v1), spot(u0, v0), spot(i0, j0), spot(i0, j1), paint)
        outer = fields[k + 1][1]


def ring_cell(profile, row, segment, segments):
    """The corners of a cell of a lathe: between profile points row and row + 1, at this segment."""
    def corner(k, s):
        r, h = profile[k]
        a = 2 * math.pi * s / segments
        return (math.cos(a) * r, h, -math.sin(a) * r)
    return [[corner(row, segment), corner(row, segment + 1)], [corner(row + 1, segment), corner(row + 1, segment + 1)]]


def opened(bm, corners, part):
    """
    Opens a hole in the face of a round wall that has these corners: the part of it from u0 to u1
    across and v0 to v1 up, with the wall running on round it as smoothly as before. Returns the
    hole's corners, for what is put into it.
    """
    bm.verts.ensure_lookup_table()
    (a, b), (c, d) = [[at(*p) for p in row] for row in corners]

    def find(p):
        return min(bm.verts, key=lambda v: (v.co - p).length)
    va, vb, vc, vd = find(a), find(b), find(c), find(d)
    face = next(f for f in bm.faces if {va, vb, vc, vd} <= set(f.verts))
    bm.normal_update()
    normal = face.normal.copy()
    u0, u1, v0, v1 = part

    def spot(u, v):
        return a.lerp(b, u).lerp(c.lerp(d, u), v)
    hole = [[spot(u0, v0), spot(u1, v0)], [spot(u0, v1), spot(u1, v1)]]
    bmesh.ops.delete(bm, geom=[face], context="FACES_ONLY")
    ia, ib, ic, id_ = (bm.verts.new(p) for p in (hole[0][0], hole[0][1], hole[1][0], hole[1][1]))
    for ring in ((va, vb, ib, ia), (vb, vd, id_, ib), (vd, vc, ic, id_), (vc, va, ia, ic)):
        if len(set(ring)) == 4 and (ring[2].co - ring[1].co).length > 1e-6 and (ring[3].co - ring[0].co).length > 1e-6:
            new = bm.faces.new(ring)
            new.normal_update()
            if new.normal.dot(normal) < 0:
                new.normal_flip()
    back = [[(p.x, p.z, -p.y) for p in row] for row in hole]
    return back, (normal.x, normal.z, -normal.y)


def lump(middle, r, pick, squash=0.75, bumps=3):
    """Balls for a rock: one, and smaller ones that stand out of it."""
    x, y, z = middle
    out = [ball((x, y, z), (r, r * squash, r * 0.9), 2)]
    for _ in range(bumps):
        a = pick.uniform(0, 6.28)
        s = r * pick.uniform(0.45, 0.65)
        out.append(ball((x + math.cos(a) * r * 0.55, y + pick.uniform(-0.1, 0.35) * r, z + math.sin(a) * r * 0.55), (s, s * squash, s), 2))
    return out


def stone(tone=0.0):
    def paint(p, n):
        grain = 0.5 + 0.5 * noise.noise(Vector(p) * 6)
        return mix(mix(rgb(0x7C8089), rgb(0x99978F), tone), rgb(0xAEB0B6), 0.3 * max(0.0, n[1]) + 0.2 * grain)
    return paint


# -------------------------------------------------------------------------------------------
# Buildings
# -------------------------------------------------------------------------------------------

WALL = 0.56
HALF_X, HALF_Z = 0.49, 0.37
PITCH = 0.5 / 0.6  # how much the roof rises for each unit towards its ridge
THICK = 0.052  # the roof's thickness, measured upright
RIDGE = WALL + HALF_X * PITCH + THICK
EAVES = 0.62
VERGE = 0.45
CHIMNEY = (0.28, 1.22, -0.12)

# Where the windows and the door are: the wall, the cell's middle along it and up, its width and height.
WINDOWS = (("front", -0.3, 0.305, 0.17, 0.17), ("front", 0.3, 0.305, 0.17, 0.17), ("left", 0.0, 0.305, 0.2, 0.17), ("right", 0.0, 0.305, 0.2, 0.17), ("back", 0.0, 0.305, 0.2, 0.17))


def roof_at(x):
    return RIDGE - PITCH * abs(x)


def house_walls(model):
    """The four walls in cells, gables on the front and back ones. Returns each wall's cells and what looks out of it."""
    def wall(p, n):
        return mix(rgb(0xE6D6BE), CREAM, ease(p[1] / WALL))
    foot = rgb(0xB9AC9C)

    def painted(x, y):
        return foot if y < 0.05 else wall

    def hole(name, x, y):
        """Whether the cell with this middle is the door's or a window's."""
        if name == "front" and abs(x) < 0.01:
            return y < 0.3
        return abs(y - 0.305) < 1e-3 and (name != "front" or abs(abs(x) - 0.3) < 1e-3)
    walls = {}
    for name, origin, right, out, half in (
        ("front", (0, 0, HALF_Z), (1, 0, 0), (0, 0, 1), HALF_X), ("back", (0, 0, -HALF_Z), (-1, 0, 0), (0, 0, -1), HALF_X),
        ("right", (HALF_X, 0, 0), (0, 0, -1), (1, 0, 0), HALF_Z), ("left", (-HALF_X, 0, 0), (0, 0, 1), (-1, 0, 0), HALF_Z),
    ):
        if name == "front":
            columns = ((-half, -0.11, (0, 0.05, 0.14, 0.47, WALL)), (-0.11, 0.11, (0, 0.385, WALL)), (0.11, half, (0, 0.05, 0.14, 0.47, WALL)))
        elif name in ("left", "right", "back"):
            edge = 0.17 if name != "back" else 0.2
            columns = ((-half, -edge, (0, 0.05, 0.3, WALL)), (-edge, edge, (0, 0.05, 0.14, 0.47, WALL)), (edge, half, (0, 0.05, 0.3, WALL)))
        made = []
        for x0, x1, ys in columns:
            made.append(cells(model, origin, right, (0, 1, 0), (x0, x1), ys, lambda x, y: None if hole(name, x, y) else painted(x, y), out))
        walls[name] = (made, out, wall)
        if name in ("front", "back"):
            # The gable, in two rows that grow narrower, up to under the ridge.
            levels = (WALL, WALL + 0.2, RIDGE - THICK)
            for low, high in zip(levels, levels[1:]):
                w0, w1 = (RIDGE - THICK - low) / PITCH, max(0.004, (RIDGE - THICK - high) / PITCH)
                o, r = Vector(origin), Vector(right)
                rows = [[o + r * (w0 * k) + Vector((0, low, 0)) for k in (-1, -1 / 3, 1 / 3, 1)], [o + r * (w1 * k) + Vector((0, high, 0)) for k in (-1, -1 / 3, 1 / 3, 1)]]
                model.add(facing(sheet(rows), out), wall, smooth=False)
    return walls


def panes(model, walls, glass, frame=None, door=None, lift=0.0):
    """The windows in their cells, and with a frame and a door given, those and the wall about them too."""
    for name, (made, out, wall) in walls.items():
        for column in made:
            for (i, j), corners in column.items():
                (a, b), (c, d) = corners
                w, h = (Vector(b) - Vector(a)).length, (Vector(c) - Vector(a)).length
                if abs((a[1] + c[1]) / 2 - 0.305) > 1e-3 or name == "front" and abs(abs((a[0] + b[0]) / 2) - 0.3) > 1e-3:
                    continue
                wide = 0.17 if name == "front" else 0.2
                fw, fh, pw, ph = (wide + 0.045) / w, 0.215 / h, wide / w, 0.17 / h
                inlay(model, corners, [(wall if frame else None, None), (frame, (0.5 - fw / 2, 0.5 + fw / 2, 0.5 - fh / 2, 0.5 + fh / 2)), (glass, (0.5 - pw / 2, 0.5 + pw / 2, 0.5 - ph / 2, 0.5 + ph / 2))], out, lift)
    if door is not None:
        made, out, wall = walls["front"]
        inlay(model, made[1][0, 0], [(wall, None), (frame, (0.02, 0.98, 0.0, 1.0)), (door, (0.115, 0.885, 0.0, 0.94))], out, lift)


def house(name):
    """Walls with windows and a door, a roof of rows of tiles that stands out all round, and a chimney."""
    pick = random.Random(3)
    model = Model(name)
    walls = house_walls(model)

    def glass(p, n):
        return mix(rgb(0x5F8AA6), rgb(0xA9CBDD), ease((p[1] - 0.22) / 0.17))
    panes(model, walls, glass, frame=rgb(0xFBF6EC), door=rgb(0x7A5234))
    slope = math.hypot(1, PITCH)
    for s in (-1, 1):
        down = Vector((s / slope, -PITCH / slope, 0))
        normal = (PITCH / slope * s, 1 / slope, 0)
        run = EAVES * slope
        # Cut where the walls stand under it: a tile half over a wall and half before it would be
        # drawn as a whole before the wall or after it, and either is wrong.
        rows = [x * slope for x in (0, HALF_X / 3, 2 * HALF_X / 3, HALF_X, EAVES)]
        along = [-VERGE, -HALF_Z, -HALF_Z / 3, HALF_Z / 3, HALF_Z, VERGE]
        top = Vector((0, RIDGE, 0))
        for k in range(4):
            tone = mix(ROOF, rgb(0xA94F36), 0.5 * (k % 2) + 0.2 * pick.random())
            cells(model, top + Vector((0, 0, 0)), (0, 0, 1), down, along, rows[k:k + 2], lambda x, y, c=tone: mix(c, rgb(0xD87A55), 0.25 * pick.random()), normal)
        # Its edge all round, and what shows of it from below: only where it stands out over the walls.
        thick = Vector((0, -THICK, 0))
        eave = top + down * run
        trim = rgb(0xF6EFE2)
        for a, b in zip(along, along[1:]):
            model.add(facing(sheet([[eave + Vector((0, 0, a)), eave + Vector((0, 0, b))], [eave + thick + Vector((0, 0, a)), eave + thick + Vector((0, 0, b))]]), (s, 0, 0)), trim, smooth=False)
        for z in (-VERGE, VERGE):
            for a, b in zip(rows, rows[1:]):
                p, q = top + down * a + Vector((0, 0, z)), top + down * b + Vector((0, 0, z))
                model.add(facing(sheet([[p, q], [p + thick, q + thick]]), (0, 0, z)), trim, smooth=False)
        under = rgb(0x9A7256)
        inner = HALF_X * slope
        for a, b in zip(along, along[1:]):
            p, q = top + thick + down * inner, top + thick + down * run
            model.add(facing(sheet([[p + Vector((0, 0, a)), p + Vector((0, 0, b))], [q + Vector((0, 0, a)), q + Vector((0, 0, b))]]), (-normal[0], -normal[1], 0)), under, smooth=False)
        for z0, z1 in ((-VERGE, -HALF_Z), (HALF_Z, VERGE)):
            for a, b in ((0, inner / 2), (inner / 2, inner)):
                p, q = top + thick + down * a, top + thick + down * b
                model.add(facing(sheet([[p + Vector((0, 0, z0)), p + Vector((0, 0, z1))], [q + Vector((0, 0, z0)), q + Vector((0, 0, z1))]]), (-normal[0], -normal[1], 0)), under, smooth=False)
    # The chimney from the roof up, with a collar and its dark mouth.
    cx, top_y, cz = CHIMNEY
    h = 0.07
    brick = rgb(0x9B5A44)
    for (x0, z0), (x1, z1), out in (((cx - h, cz + h), (cx + h, cz + h), (0, 0, 1)), ((cx + h, cz + h), (cx + h, cz - h), (1, 0, 0)),
                                    ((cx + h, cz - h), (cx - h, cz - h), (0, 0, -1)), ((cx - h, cz - h), (cx - h, cz + h), (-1, 0, 0))):
        low0, low1 = roof_at(x0) - 0.004, roof_at(x1) - 0.004
        middle = (max(low0, low1) + top_y - 0.05) / 2
        rows = [[(x0, low0, z0), (x1, low1, z1)], [(x0, middle, z0), (x1, middle, z1)], [(x0, top_y - 0.05, z0), (x1, top_y - 0.05, z1)]]
        model.add(facing(sheet(rows), out), lambda p, n: mix(rgb(0x8A4E3B), brick, ease((p[1] - 0.8) / 0.3)), smooth=False)
        w = h + 0.02
        ox0, oz0 = cx + (x0 - cx) * w / h, cz + (z0 - cz) * w / h
        ox1, oz1 = cx + (x1 - cx) * w / h, cz + (z1 - cz) * w / h
        model.add(facing(sheet([[(ox0, top_y - 0.05, oz0), (ox1, top_y - 0.05, oz1)], [(ox0, top_y, oz0), (ox1, top_y, oz1)]]), out), rgb(0xB5705A), smooth=False)
    w = h + 0.02
    inlay(model, [[(cx - w, top_y, cz - w), (cx + w, top_y, cz - w)], [(cx - w, top_y, cz + w), (cx + w, top_y, cz + w)]], [(rgb(0xB5705A), None), (rgb(0x3B2A25), (0.25, 0.75, 0.25, 0.75))], (0, 1, 0))
    return model.shade(strength=0.6, reach=0.22, rays=96)


def house_lights(name):
    """The windows alone, lit: drawn over the dark ones when the lamps are on."""
    quiet = Model("quiet")
    walls = house_walls(quiet)
    quiet.bm.free()
    model = Model(name)
    panes(model, walls, lambda p, n: mix(rgb(0xFFC766), rgb(0xFFE9B0), ease((p[1] - 0.22) / 0.17)), lift=LIFT)
    return model


TOWER = 12
LAMP_LOW, LAMP_HIGH, LAMP_R = 2.44, 2.76, 0.12


def tower_r(y):
    return 0.27 - 0.12 * (y - 0.42) / 2.0


def lighthouse(name):
    """A rock, a tower in bands of white and red with a door and two windows, a gallery, the lamp's room and its roof."""
    pick = random.Random(7)
    model = Model(name)
    rock = lump((0, 0.05, 0), 0.6, pick, 0.62, 5) + lump((0.3, 0.0, 0.25), 0.36, pick, 0.6, 2) + lump((-0.36, 0.0, -0.2), 0.34, pick, 0.6, 2)
    model.add(above(melt(rock, 0.045, 190, smooth=2, even=1)), stone(0.2), smooth=False)
    # A foot of stone, in the rock: where the two meet, both have one colour.
    model.add(lathe([(0.32, 0.3), (0.3, 0.5), (tower_r(0.5), 0.5)], TOWER), stone(0.5), sharp=40)
    bands = 5
    rows = []
    for k in range(bands):
        low, high = 0.5 + k * 0.384, 0.5 + (k + 1) * 0.384
        if k == bands - 1:
            # The gallery begins below the tower's top: the tower ends there, with nothing of it inside.
            high -= 0.1
        profile = [(tower_r(low), low), (tower_r((low + high) / 2), (low + high) / 2), (tower_r(high), high)]
        rows.append(profile)
        white = k % 2 == 0
        band = lathe(profile, TOWER)
        # The door looks to the front, a window over it, and one to either side further up.
        for at_band, segment, part, glass in ((0, 8, (0.14, 0.86, 0.0, 0.9), rgb(0x6A4B33)), (2, 8, (0.28, 0.72, 0.2, 0.8), rgb(0x4F6F86)), (2, 2, (0.28, 0.72, 0.2, 0.8), rgb(0x4F6F86)), (4, 5, (0.28, 0.72, 0.2, 0.8), rgb(0x4F6F86)), (4, 11, (0.28, 0.72, 0.2, 0.8), rgb(0x4F6F86))):
            if at_band == k:
                hole, out = opened(band, ring_cell(profile, 0, segment, TOWER), part)
                inlay(model, hole, [(rgb(0xD8D2C6) if white else rgb(0xF8F5EE), None), (glass, (0.18, 0.82, 0.0 if at_band == 0 else 0.14, 0.86))], out)
        model.add(band, (lambda p, n: mix(rgb(0xE9E4DA), rgb(0xF8F5EE), 0.5 + 0.5 * n[1])) if white else rgb(0xD2503F))
    top = 0.5 + bands * 0.384
    navy = rgb(0x3A4150)
    gallery = [(tower_r(top), top - 0.1), (0.25, top - 0.02), (0.25, top + 0.1), (0.222, top + 0.1), (0.222, LAMP_LOW), (LAMP_R, LAMP_LOW)]
    model.add(lathe(gallery, TOWER), lambda p, n: mix(navy, rgb(0x596277), max(0.0, n[1])), sharp=35)
    model.add(lathe([(LAMP_R, LAMP_LOW), (LAMP_R, LAMP_HIGH)], TOWER), lambda p, n: mix(rgb(0x5E6E80), rgb(0x8A9BAC), ease((p[1] - LAMP_LOW) / 0.32)))
    model.add(lathe([(0.21, LAMP_HIGH - 0.015), (0.2, LAMP_HIGH + 0.02), (0.11, LAMP_HIGH + 0.14), (0.0, LAMP_HIGH + 0.25)], TOWER),
              lambda p, n: mix(rgb(0xB8412F), rgb(0xE0604A), max(0.0, n[1])))
    return model.shade(strength=0.6, reach=0.3, rays=96)


def lamp(name, colour):
    """The lamp's glass, lit: a hair outside the dark one."""
    model = Model(name)
    model.add(lathe([(LAMP_R + LIFT, LAMP_LOW), (LAMP_R + LIFT, LAMP_HIGH)], TOWER), colour)
    return model


MILL = 12
MILL_TOP = 1.45
HUB = 1.62


def mill_r(y):
    return 0.44 - 0.17 * (y / MILL_TOP) ** 0.85


def windmill(name):
    """A tower that grows narrower, on a foot of stone, a cap like a boat upside down, and the axle of its sails."""
    model = Model(name)
    model.add(lathe([(0.47, 0.0), (0.455, 0.12), (mill_r(0.12), 0.12)], MILL), stone(0.6), sharp=40)
    heights = [0.12, 0.42, 0.72, 1.02, 1.3, MILL_TOP]
    profile = [(mill_r(y), y) for y in heights]
    tower = lathe(profile, MILL)
    hole, out = opened(tower, ring_cell(profile, 0, 9, MILL), (0.12, 0.88, 0.0, 0.96))
    inlay(model, hole, [(rgb(0xFBF6EC), None), (rgb(0x6A4B33), (0.13, 0.87, 0.0, 0.9))], out)
    for row, segment in ((2, 9), (1, 3), (3, 6), (2, 0)):
        hole, out = opened(tower, ring_cell(profile, row, segment, MILL), (0.2, 0.8, 0.25, 0.75))
        inlay(model, hole, [(rgb(0xFBF6EC), None), (rgb(0x4F6F86), (0.15, 0.85, 0.14, 0.86))], out)
    model.add(tower, lambda p, n: mix(rgb(0xE2D4BC), rgb(0xF4EBDB), ease(p[1] / MILL_TOP)))
    slate = rgb(0x5B6B8C)
    model.add(lathe([(mill_r(MILL_TOP), MILL_TOP - 0.01), (0.345, MILL_TOP + 0.03), (0.33, MILL_TOP + 0.09), (0.25, MILL_TOP + 0.24), (0.13, MILL_TOP + 0.35), (0.0, MILL_TOP + 0.39)], MILL),
              lambda p, n: mix(rgb(0x495878), rgb(0x7384A6), max(0.0, n[1])))
    # The axle, from the cap to where the sails turn.
    model.add(tube([(0, HUB, 0.28), (0, HUB, 0.47)], 0.045, 6, capped=False), rgb(0x4A3626))
    return model.shade(strength=0.6, reach=0.3, rays=96)


def blades(name):
    """Four sails about the z axis: a stock each, and canvas on a frame beside it, seen from both sides."""
    model = Model(name)
    wood = rgb(0x6A4B33)
    model.add(tube([(0, 0, -0.03), (0, 0, 0.035), (0, 0, 0.06)], [0.07, 0.07, 0.03], 8), wood, sharp=40)
    for k in range(4):
        a = math.radians(90 * k)
        up = Vector((-math.sin(a), math.cos(a), 0))
        side = Vector((math.cos(a), math.sin(a), 0))
        # The stock in pieces, its four sides.
        steps = [0.05, 0.37, 0.69, 1.02]
        for lo, hi in zip(steps, steps[1:]):
            for dx, dz, out in ((0.022, 0, side), (-0.022, 0, -side), (0, 0.016, Vector((0, 0, 1))), (0, -0.016, Vector((0, 0, -1)))):
                across = Vector((0, 0, 1)) * 0.016 if dz == 0 else side * 0.022
                middle = side * dx + Vector((0, 0, dz))
                rows = [[up * lo + middle - across, up * lo + middle + across], [up * hi + middle - across, up * hi + middle + across]]
                model.add(facing(sheet(rows), tuple(out)), wood, smooth=False)
        # The canvas, in fields, leaning into the wind.
        lean = Vector((0, 0, -0.05))
        fields = [0.28, 0.465, 0.65, 0.835, 1.0]
        for n, (lo, hi) in enumerate(zip(fields, fields[1:])):
            tone = mix(rgb(0xF6F1E6), rgb(0xE4DAC6), 0.5 * (n % 2))
            rows = [[up * lo + side * 0.03, up * lo + side * 0.23 + lean], [up * hi + side * 0.03, up * hi + side * 0.23 + lean]]
            model.add(facing(sheet(rows), (0, 0, 1)), tone, smooth=False)
            model.add(facing(sheet(rows), (0, 0, -1)), mix(tone, rgb(0xB9AE9A), 0.35), smooth=False)
    return model


# -------------------------------------------------------------------------------------------
# What lies about
# -------------------------------------------------------------------------------------------

FIRE = (-0.95, 1.35)
ROCKS = ((-2.3, 0.75, 0.19), (-2.05, 0.95, 0.11), (2.35, 0.35, 0.16), (0.85, -2.15, 0.2), (-0.35, 2.2, 0.12))


def things(name):
    """Rocks, the stones round the fire and its logs, and a bench by it."""
    pick = random.Random(11)
    model = Model(name)
    for x, z, r in ROCKS:
        rock = above(melt(lump((x, r * 0.3, z), r, pick, 0.72, 3), r * 0.11, 40, smooth=2, even=1))
        model.add(rock, stone(pick.random()), smooth=False)
    for k in range(7):
        a = 2 * math.pi * k / 7
        r = 0.062 * pick.uniform(0.85, 1.15)
        pebble = lathe([(1.0, 0.0), (0.8, 0.62), (0.0, 1.0)], 5)
        bmesh.ops.scale(pebble, vec=(r, r * pick.uniform(0.8, 1.1), r * 0.8), verts=pebble.verts[:])
        bmesh.ops.translate(pebble, vec=at(FIRE[0] + 0.25 * math.sin(a), 0, FIRE[1] + 0.25 * math.cos(a)), verts=pebble.verts[:])
        model.add(pebble, stone(pick.random()))
    for k in range(3):
        a = math.radians(60 * k + 10)
        dx, dz = math.cos(a) * 0.17, math.sin(a) * 0.17
        log = tube([(FIRE[0] - dx, 0.035, FIRE[1] - dz), (FIRE[0], 0.075, FIRE[1]), (FIRE[0] + dx, 0.035, FIRE[1] + dz)], 0.036, 4)
        model.add(log, lambda p, n: mix(rgb(0x4A3626), rgb(0x2E2420), ease(1 - math.hypot(p[0] - FIRE[0], p[2] - FIRE[1]) / 0.17)), sharp=50)
    # The bench: two stumps and a seat of two planks.
    turn = math.radians(-42)
    along = Vector((math.cos(turn), 0, -math.sin(turn)))
    across = Vector((math.sin(turn), 0, math.cos(turn)))
    middle = Vector((-1.4, 0, 0.95))
    for s in (-1, 1):
        stump = lathe([(0.06, 0.0), (0.052, 0.15)], 6, tuple(middle + along * 0.2 * s))
        model.add(stump, BARK)
    for s in (-1, 1):
        centre = middle + across * 0.043 * s + Vector((0, 0.18, 0))
        steps = [-0.31, -0.1, 0.1, 0.31]
        for lo, hi in zip(steps, steps[1:]):
            tone = mix(PLANK, rgb(0x8F6843), 0.4 * pick.random())
            top = [[centre + along * lo - across * 0.038 + Vector((0, 0.03, 0)), centre + along * hi - across * 0.038 + Vector((0, 0.03, 0))],
                   [centre + along * lo + across * 0.038 + Vector((0, 0.03, 0)), centre + along * hi + across * 0.038 + Vector((0, 0.03, 0))]]
            model.add(facing(sheet(top), (0, 1, 0)), tone, smooth=False)
            edge = centre + across * 0.038 * s
            side = [[edge + along * lo - Vector((0, 0.03, 0)), edge + along * hi - Vector((0, 0.03, 0))], [edge + along * lo + Vector((0, 0.03, 0)), edge + along * hi + Vector((0, 0.03, 0))]]
            model.add(facing(sheet(side), tuple(across * s)), mix(tone, rgb(0x5E4330), 0.3), smooth=False)
        for e in (-1, 1):
            end = centre + along * 0.31 * e
            cap = [[end - across * 0.038 - Vector((0, 0.03, 0)), end + across * 0.038 - Vector((0, 0.03, 0))], [end - across * 0.038 + Vector((0, 0.03, 0)), end + across * 0.038 + Vector((0, 0.03, 0))]]
            model.add(facing(sheet(cap), tuple(along * e)), rgb(0xC79A6B), smooth=False)
    return model.shade(strength=0.6, reach=0.2)


def jetty(name):
    """Planks on two beams, on posts that stand in the water; out from the shore along x."""
    pick = random.Random(5)
    model = Model(name)
    for k in range(7):
        x = k * 0.185 + 0.075
        w, half = 0.075, 0.21 + pick.uniform(-0.012, 0.012)
        skew = pick.uniform(-0.008, 0.008)
        tone = mix(PLANK, rgb(0x8A6540), pick.random())
        top = [[(x - w, 0.06, -half), (x + w, 0.06, -half + skew)], [(x - w, 0.06, half), (x + w, 0.06, half + skew)]]
        model.add(facing(sheet(top), (0, 1, 0)), tone, smooth=False)
        dark = mix(tone, rgb(0x5E4330), 0.35)
        for z, out in ((half, 1), (-half, -1)):
            model.add(facing(sheet([[(x - w, 0.02, z), (x + w, 0.02, z + skew)], [(x - w, 0.06, z), (x + w, 0.06, z + skew)]]), (0, 0, out)), dark, smooth=False)
        if k == 6:
            model.add(facing(sheet([[(x + w, 0.02, -half), (x + w, 0.02, half)], [(x + w, 0.06, -half), (x + w, 0.06, half)]]), (1, 0, 0)), dark, smooth=False)
    beam = rgb(0x6B4D36)
    for z in (-0.15, 0.15):
        for x0, x1 in ((0.0, 0.43), (0.43, 0.86), (0.86, 1.26)):
            for dz, out in ((0.02, 1), (-0.02, -1)):
                model.add(facing(sheet([[(x0, -0.03, z + dz), (x1, -0.03, z + dz)], [(x0, 0.02, z + dz), (x1, 0.02, z + dz)]]), (0, 0, out)), beam, smooth=False)
    for k in range(3):
        for z in (-0.2, 0.2):
            post = lathe([(0.036, -0.3), (0.036, 0.14), (0.0, 0.165)], 5, (0.12 + k * 0.48, 0, z + (0.035 if z > 0 else -0.035)))
            model.add(post, lambda p, n: mix(rgb(0x4E3A2B), BARK, ease((p[1] + 0.25) / 0.3)), sharp=50)
    return model.shade(strength=0.5, reach=0.15, ground=False)


def boat(name):
    """A hull with a white rail, a deck, a mast with its boom, the sail behind it and the jib before it."""
    model = Model(name)
    # Stations from the stern to the bow: where, half its width at the rail, how deep, how high the rail.
    stations = [(-0.46, 0.105, -0.02, 0.2), (-0.3, 0.145, -0.07, 0.19), (-0.05, 0.16, -0.085, 0.185), (0.2, 0.15, -0.08, 0.19), (0.4, 0.1, -0.05, 0.205), (0.56, 0.012, 0.06, 0.23)]
    rows = []
    for x, half, keel, rail in stations:
        rows.append([(x, rail, -half), (x, (rail + keel) * 0.55, -half * 0.86), (x, keel, 0.0), (x, (rail + keel) * 0.55, half * 0.86), (x, rail, half)])
    hull = away(sheet(rows), (0.05, 0.12, 0))
    red, white = rgb(0xB9483A), rgb(0xF4EEE2)
    model.add(hull, lambda p, n: white if p[1] > 0.15 else mix(rgb(0x8E3528), red, ease((p[1] + 0.08) / 0.2)), cuts=(("y", 0.15),))
    x, half, keel, rail = stations[0]
    model.add(facing(sheet([[(x, keel, 0.0), (x, keel, 0.0)], [(x, (rail + keel) * 0.55, -half * 0.86), (x, (rail + keel) * 0.55, half * 0.86)], [(x, rail, -half), (x, rail, half)]]), (-1, 0, 0)), red, smooth=False)
    deck = [[(x, rail - 0.03, -half * 0.94), (x, rail - 0.03, half * 0.94)] for x, half, keel, rail in stations]
    model.add(facing(sheet(deck), (0, 1, 0)), lambda p, n: mix(PLANK, rgb(0xC79A6B), 0.5 + 0.5 * math.sin(p[2] * 90)), smooth=False)
    # A low cabin before the mast.
    for (x0, z0), (x1, z1), out in (((0.14, 0.07), (0.36, 0.055), (0, 0, 1)), ((0.36, 0.055), (0.36, -0.055), (1, 0, 0)), ((0.36, -0.055), (0.14, -0.07), (0, 0, -1)), ((0.14, -0.07), (0.14, 0.07), (-1, 0, 0))):
        model.add(facing(sheet([[(x0, 0.16, z0), (x1, 0.16, z1)], [(x0, 0.245, z0), (x1, 0.245, z1)]]), out), rgb(0xF4EEE2), smooth=False)
    model.add(facing(sheet([[(0.13, 0.245, -0.078), (0.37, 0.245, -0.062)], [(0.13, 0.245, 0.078), (0.37, 0.245, 0.062)]]), (0, 1, 0)), rgb(0x3F6C8C), smooth=False)
    mast_x = 0.06
    model.add(tube([(mast_x, 0.16, 0), (mast_x, 0.55, 0), (mast_x, 0.9, 0), (mast_x, 1.22, 0)], [0.02, 0.019, 0.016, 0.012], 5), BARK)
    model.add(tube([(mast_x, 0.33, 0), (-0.2, 0.325, 0.015), (-0.45, 0.32, 0.03)], 0.013, 4), BARK)

    def canvas(corner, tip, clew, belly, tone, fields=3):
        """A sail between three places, bellied to one side, in fields, seen from both sides."""
        a, b, c = Vector(corner), Vector(tip), Vector(clew)
        grid = []
        for i in range(fields + 1):
            u = i / fields
            row = []
            for j in range(fields + 1):
                v = j / fields
                # From the mast's foot (u=0) to its head, and out to the clew, which the head does not reach.
                p = a.lerp(b, u) + (c - a) * v * (1 - u * 0.96)
                p += Vector((0, 0, belly * math.sin(math.pi * v) * math.sin(math.pi * min(1.0, u + 0.25))))
                row.append(p)
            grid.append(row)
        for i in range(fields):
            for j in range(fields):
                quad = [[grid[i][j], grid[i][j + 1]], [grid[i + 1][j], grid[i + 1][j + 1]]]
                shade = mix(tone, rgb(0xD9CFBB), 0.3 * ((i + j) % 2))
                model.add(facing(sheet(quad), (0, 0, 1)), shade, smooth=False)
                model.add(facing(sheet(quad), (0, 0, -1)), mix(shade, rgb(0xB9AE9A), 0.25), smooth=False)

    canvas((mast_x - 0.025, 0.36, 0), (mast_x - 0.02, 1.17, 0), (-0.44, 0.35, 0.03), 0.05, rgb(0xFBF7EE))
    canvas((mast_x + 0.04, 0.3, 0), (mast_x + 0.025, 1.05, 0), (0.52, 0.27, 0), 0.04, rgb(0xF0C27B))
    return model.shade(strength=0.5, reach=0.2, ground=False)


# -------------------------------------------------------------------------------------------
# What grows
# -------------------------------------------------------------------------------------------

def trunk(model, height=0.56, lean=0.0):
    wood = tube([(0, 0.0, 0), (lean * 0.2, 0.07, 0), (lean * 0.6, height * 0.6, 0), (lean, height, 0)], [0.1, 0.07, 0.055, 0.04], 6, capped=False)
    model.add(wood, lambda p, n: mix(rgb(0x5E4330), BARK, ease(p[1] / 0.3)))


CROWNS = {
    # Balls of the crown: x, y, z, r.
    "a": ((0.0, 0.76, 0.0, 0.33), (0.11, 0.99, 0.04, 0.21), (-0.16, 0.7, 0.1, 0.2)),
    "b": ((0.0, 0.74, 0.0, 0.29), (-0.08, 1.02, -0.03, 0.23), (0.17, 0.82, -0.08, 0.2)),
}

LEAVES = {
    "spring": (rgb(0xE98FB4), rgb(0xFBD9E6)),
    "summer-a": (rgb(0x3F8A45), rgb(0x86C767)),
    "summer-b": (rgb(0x4C9A4A), rgb(0x9AD06E)),
    "autumn-a": (rgb(0xC25A26), rgb(0xF0A53C)),
    "autumn-b": (rgb(0xA83B2B), rgb(0xE5793A)),
    "autumn-c": (rgb(0xC98A28), rgb(0xF2CF5A)),
}


def leafy(name, shape, colours, seed):
    """A trunk and a crown of balls of leaves melted into one, lighter towards the sun and with patches of its other colour."""
    pick = random.Random(seed)
    model = Model(name)
    trunk(model, 0.56, pick.uniform(-0.03, 0.03))
    puffs = []
    for x, y, z, r in CROWNS[shape]:
        puffs.append(ball((x, y, z), (r, r * 0.92, r), 2))
        for k in range(2):
            a = pick.uniform(0, 6.28)
            s = r * pick.uniform(0.5, 0.62)
            puffs.append(ball((x + math.cos(a) * r * 0.6, y + pick.uniform(0.0, 0.4) * r, z + math.sin(a) * r * 0.6), s, 2))
    low, high = colours

    def paint(p, n):
        patchy = 0.5 + 0.5 * noise.noise(Vector(p) * 3.2 + Vector((seed, 0, 0)))
        return mix(low, high, 0.15 + 0.5 * ease((p[1] - 0.45) / 0.75) + 0.25 * max(0.0, n[1]) + 0.2 * (patchy - 0.5))
    model.add(melt(puffs, 0.035, 170, smooth=3, even=2), paint)
    return model.shade(strength=0.7, reach=0.35)


def bare(name, seed):
    """The tree in winter: its trunk, branches that fork, and snow in the forks."""
    pick = random.Random(seed)
    model = Model(name)
    wood = [tube([(0, 0.0, 0), (0, 0.07, 0), (0.01, 0.34, 0), (0.0, 0.6, 0), (0.02, 0.84, 0)], [0.1, 0.07, 0.055, 0.04, 0.012], 6)]
    snow = []
    for k in range(5):
        a = k * 2.399963 + pick.uniform(-0.3, 0.3)
        y = 0.36 + 0.07 * k
        reach = 0.3 - 0.03 * k
        fork = Vector((math.cos(a) * reach * 0.55, y + reach * 0.5, math.sin(a) * reach * 0.55))
        tip = Vector((math.cos(a) * reach, y + reach * 1.15, math.sin(a) * reach))
        wood.append(tube([(0, y, 0), tuple(fork), tuple(tip)], [0.035, 0.022, 0.008], 4))
        b = a + pick.choice((-0.9, 0.9))
        twig = Vector((math.cos(b) * reach * 0.95, y + reach * 0.9, math.sin(b) * reach * 0.95))
        wood.append(tube([tuple(fork), tuple(twig)], [0.02, 0.007], 4))
        if k % 2 == 0:
            snow.append(ball(tuple(fork + Vector((0, 0.03, 0))), (0.055, 0.03, 0.055), 1))
    model.add(melt(wood, 0.016, 160, smooth=1, even=1), lambda p, n: mix(rgb(0x5E4330), BARK, ease(p[1] / 0.3)))
    for lumpy in snow:
        model.add(lumpy, SNOW)
    return model.shade(strength=0.6, reach=0.2)


def pine(name, snowy, seed, tall=1.0):
    """Skirts of boughs one over the other, each with a hem of points that hang; under snow if asked."""
    pick = random.Random(seed)
    model = Model(name)
    model.add(tube([(0, 0.0, 0), (0, 0.1, 0), (0, 0.3, 0)], [0.075, 0.055, 0.05], 5, capped=False), BARK)
    tiers = 4
    points = 6
    green_low, green_high = rgb(0x24624A), rgb(0x4C9A6E)
    for t in range(tiers):
        f = t / (tiers - 1)
        base = (0.18 + 0.2 * t) * tall
        radius = 0.4 - 0.085 * t
        height = 0.42 * tall
        last = t == tiers - 1
        turn = pick.uniform(0, 6.28)
        # A skirt ends where the one above hides it; only the last has a tip.
        ends = 1.0 if last else 0.62
        rings = []
        for row, (part, wave) in enumerate(((0.0, 1.0), (0.3, 0.35), (ends, 0.0)) if not last else ((0.0, 1.0), (0.3, 0.35), (0.65, 0.0), (1.0, 0.0))):
            r = radius * (1 - part) ** 0.9 if part < 1 else 0.0
            y = base + height * part
            ring = []
            for k in range(points * 2):
                a = turn + math.pi * k / points
                out = 1.0 + wave * (0.12 if k % 2 == 0 else -0.14)
                drop = wave * (-0.035 if k % 2 == 0 else 0.025)
                ring.append((math.cos(a) * r * out, y + drop, -math.sin(a) * r * out))
            rings.append(ring + ring[:1])
        skirt = away(sheet(rings), (0, base + height * 0.3, 0))
        bmesh.ops.remove_doubles(skirt, verts=skirt.verts[:], dist=1e-5)

        def paint(p, n, base=base, height=height, f=f):
            up = (p[1] - base) / height
            green = mix(green_low, green_high, 0.25 + 0.45 * f + 0.3 * ease(up))
            if not snowy:
                return green
            flake = 0.5 + 0.5 * noise.noise(Vector((p[0] * 9, p[2] * 9, t * 3.1)))
            return mix(green, SNOW, ease((up - 0.08 - 0.22 * flake) / 0.2))
        model.add(skirt, paint)
    return model.shade(strength=0.75, reach=0.3)


# -------------------------------------------------------------------------------------------
# The sky
# -------------------------------------------------------------------------------------------

def cloud(name, seed):
    """Balls in a row melted into one, flat below as clouds are, white above and a soft grey under them."""
    pick = random.Random(seed)
    model = Model(name)
    puffs = []
    for j in range(4):
        r = 0.62 + 0.42 * pick.random() + (0.35 if j in (1, 2) else 0.0)
        x, y, z = (j - 1.5) * 0.95, 0.15 * pick.random(), 0.4 * (pick.random() - 0.5)
        puffs.append(ball((x, y + r * 0.2, z), (r, r * 0.62, r * 0.8), 2))
        a = pick.uniform(0, 6.28)
        puffs.append(ball((x + math.cos(a) * r * 0.5, y + r * 0.45, z + math.sin(a) * r * 0.35), r * 0.5, 2))
    skin = melt(puffs, 0.16, 230, smooth=4, even=2)
    low = min(v.co.z for v in skin.verts)
    for v in skin.verts:
        # Its underside is pressed flat.
        v.co.z = max(v.co.z, low + 0.22 + 0.25 * (v.co.z - low - 0.22))
    model.add(skin, lambda p, n: mix(rgb(0xC9D3E2), rgb(0xFFFFFF), ease(0.55 + 0.6 * n[1])))
    return model


# -------------------------------------------------------------------------------------------
# Out
# -------------------------------------------------------------------------------------------

def build(folder, keep=False):
    """Everything as files in folder: name to path."""
    made = {}

    def one(file, model):
        start()
        place(model.build(), model.name)
        made[file] = export("isle-" + model.name.lower(), folder, keep)

    one("house", house("House"))
    one("houseLights", house_lights("HouseLights"))
    one("lighthouse", lighthouse("Lighthouse"))
    one("lampLit", lamp("LampLit", rgb(0xFFE9A8)))
    one("windmill", windmill("Windmill"))
    one("blades", blades("Blades"))
    one("things", things("Things"))
    one("jetty", jetty("Jetty"))
    one("boat", boat("Boat"))
    for shape in CROWNS:
        for season, colours in LEAVES.items():
            if season.endswith("-" + shape) or "-" not in season or season.startswith("autumn"):
                key = season.replace("-", " ").title().replace(" ", "")
                one(f"leafy{shape.upper()}{key}", leafy(f"Leafy{shape.upper()}{key}", shape, colours, 3 if shape == "a" else 8))
        one(f"bare{shape.upper()}", bare(f"Bare{shape.upper()}", 2 if shape == "a" else 6))
    for snowy in (False, True):
        one("pineSnowy" if snowy else "pine", pine("PineSnowy" if snowy else "Pine", snowy, 4))
    for k in range(3):
        one(f"cloud{k}", cloud(f"Cloud{k}", 20 + k))
    return made
