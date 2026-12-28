"""
The weather's forest, where the person of the scene walks at the weekend, modelled in Blender:
see README.md. The firs and the trees are the park's, grown closer together and darker in the
shade of each other; the way is earth, with roots and stones on it, and ferns, moss, mushrooms
and a fallen trunk beside it.
"""
from kit import *
from park import bark, cloud, fir, grass, leaves, pebble, tree

EARTH, EARTH_LIGHT = rgb(0x8A6A52), rgb(0xB3906C)
MOSS, MOSS_LIGHT = rgb(0x4F8A5C), rgb(0x93C47D)
FERN_LOW, FERN_HIGH = rgb(0x2E7A55), rgb(0x8CCB78)


def bend(x):
    """Where the way runs, across the scene: a little further back on the left than on the right."""
    return 0.85 + 0.16 * math.sin(x * 0.42 + 0.6)


def way(name):
    """The way through the forest: trodden earth, lighter where the feet go, its edges ragged into the moss."""
    model = Model(name)
    rows = []
    for edge in (0.55, 0.3, 0.0, -0.3, -0.55):
        row = []
        for k in range(-36, 37):
            x = k * 0.45
            # The edges are not a line: they come and go with the moss.
            ragged = 0.08 * noise.noise(Vector((x * 0.9, edge * 3, 1.0))) if abs(edge) > 0.5 else 0.0
            row.append((x, 0.012, bend(x) + edge + ragged))
        rows.append(row)

    def paint(p, n):
        middle = abs(p[2] - bend(p[0]))
        worn = 1 - ease(middle / 0.45)
        return mix(mix(EARTH, EARTH_LIGHT, 0.2 + 0.55 * worn + 0.15 * noise.noise(Vector(p) * 1.9)), MOSS, 0.4 * ease((middle - 0.4) / 0.15))
    model.add(sheet(rows), paint)
    return model


def roots(name, seed):
    """Roots across the way, from a tree beside it: low humps of bark that run into the earth."""
    pick = random.Random(seed)
    model = Model(name)
    for k in range(3):
        a = pick.uniform(-0.5, 0.5)
        length = pick.uniform(0.5, 0.8)
        points = [(math.sin(a) * length * t, 0.035 * math.sin(math.pi * t) - 0.012, -math.cos(a) * length * t + 0.1 * math.sin(3 * t)) for t in (0, 0.25, 0.5, 0.75, 1)]
        model.add(tube(points, [0.05, 0.04, 0.035, 0.025, 0.008], segments=5), bark)
    return model.shade(strength=0.5, reach=0.15)


def fern(name, seed, fronds=9, size=0.5):
    """Fronds that rise from one root and bow out all round, each a row of leaflets on a stem."""
    pick = random.Random(seed)
    model = Model(name)
    turn = pick.uniform(0, 6.28)
    for k in range(fronds):
        a = turn + k * 2 * math.pi / fronds + pick.uniform(-0.2, 0.2)
        long = size * pick.uniform(0.75, 1.1)
        rise = pick.uniform(0.5, 0.8)
        out = Vector((math.cos(a), 0, math.sin(a)))
        # The stem: up and out, then bowing down at its tip.
        spine = [Vector((0, 0, 0)) + out * long * t + Vector((0, long * (rise * math.sin(math.pi * 0.8 * t)), 0)) for t in (0, 0.25, 0.5, 0.75, 1.0)]
        side = out.cross(Vector((0, 1, 0))).normalized()
        # Six pairs of leaflets: a fern is some thirty pixels on a phone.
        for i in range(1, 7):
            t = i / 7
            s = int(t * 4)
            f = t * 4 - s
            middle = spine[s].lerp(spine[min(s + 1, 4)], f)
            width = long * 0.17 * math.sin(math.pi * min(1.0, 0.15 + t)) * (1 - 0.5 * t)
            for sign in (-1, 1):
                tip = middle + side * sign * width + out * width * 0.4 + Vector((0, -width * 0.25, 0))
                model.add(leaf(tuple(middle), tuple(tip), width * 0.28, droop=width * 0.12, steps=2),
                          lambda p, n, t=t: mix(FERN_LOW, FERN_HIGH, 0.25 + 0.5 * t + 0.25 * max(0.0, n[1])))
        model.add(tube([tuple(p) for p in spine], [0.008, 0.007, 0.006, 0.004, 0.002], segments=3, capped=False), FERN_LOW)
    return model.shade(strength=0.6, reach=0.25)


def mushroom(name, seed, red=True):
    """A toadstool: a pale stem with a ring, and a cap, red with white flecks or brown."""
    pick = random.Random(seed)
    model = Model(name)
    tall = pick.uniform(0.09, 0.13)
    model.add(lathe([(0.0, 0.0), (0.024, 0.0), (0.02, tall * 0.5), (0.017, tall * 0.72), (0.028, tall * 0.74), (0.016, tall * 0.8), (0.016, tall), (0.0, tall)], 8),
              lambda p, n: mix(rgb(0xE9E1D2), rgb(0xFFF8EC), 0.5 + 0.5 * max(0.0, n[0])))
    wide = pick.uniform(0.05, 0.065)
    cap = lathe([(0.0, tall + wide * 0.7), (wide * 0.5, tall + wide * 0.62), (wide * 0.85, tall + wide * 0.38), (wide, tall + wide * 0.1), (wide * 0.92, tall - 0.004), (0.016, tall + 0.004)], 12)
    flecks = [Vector((pick.uniform(-1, 1), pick.uniform(0.3, 1), pick.uniform(-1, 1))).normalized() for _ in range(9)]
    top = Vector((0, tall, 0))

    def paint(p, n):
        if not red:
            return mix(rgb(0x7A5038), rgb(0xB98A5E), 0.3 + 0.5 * max(0.0, n[1]))
        towards = (Vector(p) - top).normalized()
        fleck = max(f.dot(towards) for f in flecks)
        under = n[1] < -0.2
        return rgb(0xF2E6D4) if under else mix(mix(rgb(0xC8332E), rgb(0xF0553F), 0.4 + 0.5 * max(0.0, n[1])), rgb(0xFFF6EA), ease((fleck - 0.93) / 0.04))
    model.add(cap, paint)
    return model.shade(strength=0.5, reach=0.08)


def log(name):
    """A trunk that fell long ago: bark, moss on its back, its cut end pale with rings, a broken branch."""
    model = Model(name)
    length = 2.1

    def paint(p, n):
        end = abs(n[0]) > 0.85 and abs(p[0]) > length / 2 - 0.02
        if end:
            r = math.hypot(p[1] - 0.2, p[2])
            return mix(rgb(0xC9A27A), rgb(0xE2C29A), 0.5 + 0.5 * math.sin(r * 90))
        moss = ease((n[1] - 0.35) / 0.4) * (0.6 + 0.4 * noise.noise(Vector((p[0] * 2, p[1], p[2] * 2))))
        return mix(bark(p, n), mix(MOSS, MOSS_LIGHT, 0.3 + 0.4 * n[1]), moss)
    model.add(tube([(-length / 2, 0.2, 0.0), (0, 0.19, 0.02), (length / 2, 0.17, 0.0)], [0.2, 0.19, 0.17], segments=12), paint, sharp=50)
    model.add(tube([(0.3, 0.32, 0.0), (0.42, 0.5, -0.05), (0.5, 0.62, -0.06)], [0.045, 0.035, 0.02], segments=5), bark)
    return model.shade(strength=0.6, reach=0.3)


def stump(name):
    model = Model(name)
    model.add(lathe([(0.0, 0.0), (0.3, 0.0), (0.24, 0.06), (0.21, 0.2), (0.2, 0.34), (0.0, 0.35)], 12),
              lambda p, n: mix(rgb(0xC9A27A), rgb(0xE2C29A), 0.5 + 0.5 * math.sin(math.hypot(p[0], p[2]) * 80)) if n[1] > 0.8 else bark(p, n), sharp=50)
    return model.shade(strength=0.5, reach=0.2)


def stones(name, seed, count=5):
    """A few stones half in the ground, grey, with moss on their tops."""
    pick = random.Random(seed)
    model = Model(name)
    for k in range(count):
        x, z = pick.uniform(-0.45, 0.45), pick.uniform(-0.15, 0.15)
        s = pick.uniform(0.06, 0.16)
        model.add(pebble((x, 0.0, z), (s * 1.3, s * 0.8, s)),
                  lambda p, n: mix(mix(rgb(0xB2AFB4), rgb(0x8D8A92), 0.5 + 0.5 * noise.noise(Vector(p) * 6)), MOSS, 0.7 * ease((n[1] - 0.6) / 0.3)))
    return model.shade(strength=0.6, reach=0.2)


def moss(name, seed):
    """A cushion of moss: a low heap, light where the sky reaches it."""
    pick = random.Random(seed)
    model = Model(name)
    puffs = [ball((pick.uniform(-0.25, 0.25), 0.0, pick.uniform(-0.1, 0.1)), (pick.uniform(0.12, 0.2), pick.uniform(0.04, 0.07), pick.uniform(0.1, 0.15)), 2) for _ in range(4)]
    model.add(melt(puffs, 0.025, 120, smooth=3), lambda p, n: mix(MOSS, MOSS_LIGHT, 0.2 + 0.6 * max(0.0, n[1]) + 0.1 * noise.noise(Vector(p) * 8)))
    return model.shade(strength=0.5, reach=0.15)


def signpost(name):
    """A post with two boards that point the ways, as forests have them."""
    model = Model(name)
    wood = lambda p, n: mix(rgb(0x8E6A4E), rgb(0xB48A64), 0.5 + 0.3 * noise.noise(Vector((p[0] * 2, p[1] * 9, p[2] * 2))))
    model.add(box((0, 0.7, 0), (0.09, 1.4, 0.09), 0.01), wood)
    model.add(lathe([(0.0, 1.4), (0.075, 1.4), (0.0, 1.47)], 4), wood, sharp=40)
    for y, turn, length in ((1.22, 8, 0.62), (1.02, -168, 0.55)):
        board = box((length / 2 - 0.03, y, 0.06), (length, 0.13, 0.03), 0.008)
        bmesh.ops.rotate(board, cent=at(0, y, 0), matrix=Matrix.Rotation(math.radians(turn), 3, "Z"), verts=board.verts)
        model.add(board, lambda p, n: rgb(0xF4ECDD) if n[2] > 0.5 or n[2] < -0.5 else wood(p, n))
    return model.shade(strength=0.5, reach=0.3)


def build(folder, keep=False):
    """The way, what grows in front of it, and the forest behind it, as files in folder: name to path."""
    pick = random.Random(21)

    start()
    place(way("Way").build(), "Way")
    root = roots("Roots", 3).build()
    for i, x in enumerate((-5.6, -1.4, 3.3, 7.4)):
        place(root, f"Roots{i}", x, 0.0, bend(x) - 0.35, pick.uniform(-20, 20))
    path = export("forest-way", folder, keep)

    start()
    big_fern = fern("Fern", 4).build()
    small_fern = fern("FernSmall", 7, fronds=7, size=0.34).build()
    red = mushroom("Toadstool", 2).build()
    brown = mushroom("Mushroom", 5, red=False).build()
    tuft = grass("Grass", 4).build()
    rocks = stones("Stones", 6).build()
    cushion = moss("Moss", 8).build()
    for i in range(14):
        x = -9.0 + i * 1.35 + pick.uniform(-0.3, 0.3)
        place(big_fern if i % 3 else small_fern, f"Fern{i}", x, 0, 2.0 + pick.uniform(-0.25, 0.35), pick.uniform(0, 360), pick.uniform(0.85, 1.2))
    for i, (x, z) in enumerate(((-3.0, 1.75), (-2.8, 1.85), (1.9, 1.7), (5.2, 1.8), (5.35, 1.7), (-6.4, 1.8))):
        place(red if i % 3 != 2 else brown, f"Toadstool{i}", x, 0, z, pick.uniform(0, 360), pick.uniform(0.9, 1.25))
    for i in range(10):
        place(tuft, f"Grass{i}", pick.uniform(-8.5, 8.5), 0, pick.choice((1.55, 2.5)) + pick.uniform(-0.15, 0.15), pick.uniform(0, 360), pick.uniform(0.8, 1.3))
    for i, x in enumerate((-4.6, 0.6, 3.9, -8.2, 8.0)):
        place(rocks if i % 2 == 0 else cushion, f"Ground{i}", x, 0, 1.7 + pick.uniform(-0.1, 0.2), pick.uniform(0, 360))
    front = export("forest-front", folder, keep)

    start()
    big = tree("Beech", 3.4, [(0.05, 2.3, 0, 0.7), (-0.6, 1.95, 0.1, 0.48), (0.6, 1.9, 0.05, 0.5), (0.1, 2.95, -0.05, 0.48)], 4).build()
    wide = tree("Oak", 2.9, [(-0.35, 1.85, 0, 0.55), (0.42, 2.0, 0.05, 0.58), (0.0, 2.5, -0.1, 0.46), (0.8, 1.6, 0.1, 0.34)], 9).build()
    tall = fir("Spruce", 4.2, 2, tiers=7).build()
    middle = fir("Fir", 3.2, 6).build()
    young = fir("FirSmall", 1.6, 11).build()
    green_fern = fern("FernBack", 9, fronds=8, size=0.45).build()
    fallen = log("Log").build()
    cut = stump("Stump").build()
    post = signpost("Signpost").build()
    # Three rows, the far one closest together: a forest, not a park's row of trees.
    stand = [(tall, 1.0), (big, 1.0), (middle, 1.05), (tall, 0.9), (wide, 1.0), (middle, 0.95)]
    for row, (z, gap, shift) in enumerate(((-1.9, 2.3, 0.0), (-3.0, 1.8, 0.9), (-4.2, 1.4, 0.35))):
        for i in range(-6, 7):
            thing, size = stand[(i + row * 2) % len(stand)]
            x = shift + i * gap + 0.35 * math.sin(i * 2.7 + row)
            place(thing, f"Tree{row}_{i}", x, 0, z + 0.25 * math.sin(i * 1.9 + row * 3), pick.uniform(0, 360), size * pick.uniform(0.9, 1.1))
    for i in range(-5, 6):
        place(young, f"Young{i}", i * 1.7 + 0.6, 0, -1.25 + 0.2 * math.sin(i * 2.1), pick.uniform(0, 360), pick.uniform(0.6, 0.9))
        if i % 2:
            place(green_fern, f"FernBack{i}", i * 1.7 - 0.2, 0, -0.35 + 0.1 * math.sin(i), pick.uniform(0, 360), pick.uniform(0.9, 1.2))
    place(fallen, "Log", -2.6, 0, -0.55, 6)
    place(cut, "Stump", 2.7, 0, -0.45)
    place(post, "Signpost", -4.4, 0, -0.25, 14)
    forest = export("forest", folder, keep)
    return {"way": path, "front": front, "forest": forest}
