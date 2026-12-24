"""The weather's kitchen at breakfast: see README.md. Who sits there is the bedroom's `riser`."""
from house import *

PAPER = rgb(0xF1DDB0), rgb(0xEBCB92), rgb(0xFBF1D8)
PANEL, PANEL_LIGHT = rgb(0x7DB3C8), rgb(0xB9DDE8)
CREAM, SAGE = rgb(0xFBF3E4), rgb(0x8DBB9A)
STEEL = rgb(0xAEB8CC)


def frames(name):
    """Panelling, two shelves on their brackets, a hood over the stove and the clock."""
    model = panels(name, PANEL, PANEL_LIGHT)
    for y in (1.62, 2.06):
        model.add(box((-1.75, y, BACK + 0.13), (1.5, 0.045, 0.26), 0.015, 1), wood(rgb(0xE3B283), rgb(0xBF8558)))
        for x in (-2.35, -1.15):
            model.add(tube([(x, y - 0.03, BACK + 0.22), (x, y - 0.16, BACK + 0.02)], 0.014, 4), WALNUT)
    clock(model, 0.72, 2.45, rgb(0xE8604C))
    return model.shade(strength=0.5, reach=0.2, ground=False)


def wall(name):
    """What stands on the shelves, a short curtain with a wavy hem, the clock's hands and a chequered floor."""
    pick = random.Random(14)
    model = Model(name)
    size = 0.36
    for i in range(18):
        for j in range(9):
            if (i + j) % 2 == 0:
                x, z = -HALF + i * size, BACK + 0.02 + j * size
                a, b = max(x, -HALF), min(x + size, HALF)
                model.add(sheet([[(q, FLOOR + 0.01, r) for q in (a, b)] for r in (z + size, z)]), mix(rgb(0xF7EBD8), rgb(0xEEDFC8), pick.random()))
    # Plates on edge, cups on hooks, jars.
    for k in range(4):
        disc = lathe([(0, 0), (0.09, 0.0), (0.14, 0.02), (0.13, 0.025), (0.085, 0.01), (0, 0.01)], 16)
        x = -2.28 + k * 0.22
        bmesh.ops.transform(disc, matrix=Matrix.Translation(at(x, 2.22, BACK + 0.08 + 0.01 * k)) @ Matrix.Rotation(math.radians(80), 4, "X"), verts=disc.verts)
        rim = rgb((0x3F7CC4, 0xF08F6A, 0x4FA37A, 0xF2B84B)[k])
        model.add(disc, lambda p, n, c=rim, x=x: c if 0.08 < math.hypot(p[0] - x, p[1] - 2.22) < 0.135 and n[2] > 0.5 else CREAM)
    for k, (c, h) in enumerate(((0xE8745C, 0.2), (0xF2B84B, 0.17), (0x4FA37A, 0.14))):
        x = -1.38 + k * 0.17
        model.add(lathe([(0, 0), (0.065, 0), (0.07, 0.02), (0.07, h), (0.055, h + 0.01), (0.055, h + 0.035), (0, h + 0.04)], 12, (x, 2.085, BACK + 0.13)), lambda p, n, c=rgb(c), y=2.085 + h: rgb(0xD39A66) if p[1] > y else c, sharp=50)
    for k in range(5):
        x = -2.3 + k * 0.17
        c = rgb((0xFFFFFF, 0x7FC1B8, 0xF7A1C4, 0xF2B84B, 0x8FB4F0)[k])
        model.add(lathe([(0, 0), (0.04, 0), (0.052, 0.09), (0.044, 0.09), (0.036, 0.02), (0, 0.02)], 10, (x, 1.645, BACK + 0.14)), c, sharp=50)
        model.add(tube([(x + 0.045, 1.72, BACK + 0.15), (x + 0.075, 1.7, BACK + 0.16), (x + 0.045, 1.67, BACK + 0.15)], 0.007, 4), c)
    model.add(lathe([(0, 0), (0.07, 0), (0.1, 0.13), (0, 0.13)], 10, (-1.2, 1.645, BACK + 0.14)), rgb(0xE98B6B), sharp=50)
    for k in range(9):
        a = k * 0.7
        root = (-1.2, 1.77, BACK + 0.14)
        model.add(leaf(root, (root[0] + math.cos(a) * 0.2, root[1] + (0.14 if k % 2 else -0.1), root[2] + 0.04 + math.sin(a) * 0.1), 0.036, 0.07, steps=3), rgb(0x6CC08B) if k % 2 else rgb(0x3F9A72))
    model.add(box((-1.52, 1.75, BACK + 0.12), (0.24, 0.21, 0.13), 0.02, 1), rgb(0xE8604C))
    # The curtain: a strip over the window.
    x, wide = 1.9, 1.16
    rows = []
    for y, out in ((2.64, 0.0), (2.5, 0.6), (2.36, 0.9), (2.22, 1.0)):
        rows.append([(x - wide + 2 * wide * c / 48, y - 0.05 * out * abs(math.sin(c / 48 * math.pi * 6)) * (y < 2.3), BACK + 0.14 + 0.035 * out * math.sin(c / 48 * math.pi * 24)) for c in range(49)])
    strip = sheet(list(reversed(rows)))
    model.add(strip, lambda p, n: mix(rgb(0xD9574F), rgb(0xFF9B88), ease((p[2] - BACK - 0.1) / 0.075)) if p[1] > 2.3 else rgb(0xFFF3DD))
    model.add(tube([(x - 1.22, 2.66, BACK + 0.14), (x + 1.22, 2.66, BACK + 0.14)], 0.022, 6), WALNUT)
    hands_of(model, 0.72, 2.45, 7.6, 36)
    return model.shade(strength=0.55, reach=0.22, ground=False)


# -------------------------------------------------------------------------------------------
# Along the wall
# -------------------------------------------------------------------------------------------

HIGH = 0.73  # the worktop over the floor


def counter(name):
    """Cupboards from the stove to the right wall, a worktop with a sink under the window, and what stands on it."""
    model = Model(name)
    left, right = 0.36, HALF - 0.02
    z, deep = BACK + 0.32, 0.6
    model.add(box(((left + right) / 2, FLOOR + 0.06, z - 0.05), (right - left, 0.12, deep - 0.12)), rgb(0x55677A), smooth=False)
    n = 6
    w = (right - left) / n
    for k in range(n):
        x = left + w * (k + 0.5)
        model.add(seen(box((x, FLOOR + 0.4, z), (w - 0.004, 0.58, deep - 0.06))), SAGE, smooth=False)
        if k in (1, 4):
            for y, h in ((0.22, 0.17), (0.4, 0.15), (0.57, 0.15)):
                model.add(seen(box((x, FLOOR + y, z + deep / 2 - 0.025), (w - 0.05, h, 0.03), 0.012, 1)), mix(SAGE, CREAM, 0.35))
                model.add(ball((x, FLOOR + y, z + deep / 2 + 0.0), 0.018, 1), rgb(0xF2B84B))
        else:
            model.add(seen(box((x, FLOOR + 0.39, z + deep / 2 - 0.025), (w - 0.05, 0.52, 0.03), 0.012, 1)), mix(SAGE, CREAM, 0.35))
            model.add(ball((x + (w / 2 - 0.09) * (1 if k % 2 == 0 else -1), FLOOR + 0.52, z + deep / 2 + 0.0), 0.018, 1), rgb(0xF2B84B))
    top = FLOOR + HIGH
    for k in range(3):
        a, b = left - 0.01 + (right - left) * k / 3, left + (right - left) * (k + 1) / 3
        model.add(box(((a + b) / 2, top - 0.025, z + 0.01), (b - a, 0.05, deep + 0.03), 0.012, 1), wood(rgb(0xE3B283), rgb(0xBF8558)))
    # The tap, bent over the sink.
    model.add(tube([(1.9, top, z - 0.18), (1.9, top + 0.24, z - 0.18), (1.9, top + 0.31, z - 0.12), (1.9, top + 0.3, z - 0.04), (1.9, top + 0.24, z - 0.03)], 0.018, 7), STEEL)
    model.add(lathe([(0, 0), (0.035, 0), (0.03, 0.04), (0, 0.04)], 10, (1.9, top, z - 0.18)), STEEL)
    model.add(box((1.9, top + 0.012, z + 0.06), (0.56, 0.03, 0.36), 0.012, 1), rgb(0xDCE4F0))
    # Bread, a board leaning, a bowl of lemons, bottles, washing-up brush.
    loaf = lambda p, n: mix(rgb(0xC98142), rgb(0xF0BE7C), 0.4 + 0.6 * max(0.0, math.sin(p[0] * 45)))
    model.add(cut_down(ball((0.72, top + 0.08, z + 0.06), (0.19, 0.09, 0.09), 3), 160), loaf)
    model.add(box((0.72, top + 0.02, z + 0.06), (0.46, 0.03, 0.26), 0.01, 1), rgb(0xB9784D))
    model.add(lathe([(0, 0), (0.08, 0), (0.17, 0.1), (0.155, 0.1), (0.07, 0.02), (0, 0.02)], 14, (2.72, top, z + 0.04)), rgb(0x3F7CC4), sharp=60)
    for k, (dx, dy, dz) in enumerate(((-0.06, 0.1, 0.03), (0.06, 0.1, 0.02), (0.0, 0.1, -0.06), (0.0, 0.16, 0.0))):
        model.add(ball((2.72 + dx, top + dy, z + 0.04 + dz), (0.062, 0.05, 0.05), 2), rgb(0xFFD23F))
    for x, c, h in ((1.18, 0x4FA37A, 0.26), (1.3, 0xD9A23A, 0.22)):
        model.add(lathe([(0, 0), (0.04, 0), (0.042, h * 0.6), (0.016, h * 0.78), (0.016, h), (0, h)], 10, (x, top, z - 0.1)), rgb(c), sharp=60)
    return model.shade(strength=0.65, reach=0.3)


def stove(name):
    """An oven with a round window, four knobs, and a kettle on it."""
    model = Model(name)
    w = 0.62
    model.add(box((0, 0.36, 0), (w, 0.72, 0.58), 0.03, 2), lambda p, n: CREAM)
    model.add(box((0, 0.735, 0), (w + 0.01, 0.03, 0.6), 0.01, 1), rgb(0x4A5068))
    model.add(seen(box((0, 0.3, 0.29), (w - 0.08, 0.42, 0.03), 0.02, 1)), rgb(0xE8604C))
    model.add(seen(box((0, 0.3, 0.31), (w - 0.24, 0.22, 0.012), 0.006, 1)), lambda p, n: mix(rgb(0x3A3450), rgb(0xF2934B), ease((0.33 - p[1]) / 0.2)))
    model.add(tube([(-0.2, 0.47, 0.31), (-0.2, 0.47, 0.35), (0.2, 0.47, 0.35), (0.2, 0.47, 0.31)], 0.012, 5), STEEL)
    for k in range(4):
        model.add(ball((-0.21 + 0.14 * k, 0.62, 0.295), (0.028, 0.028, 0.02), 1), rgb(0x4A5068))
    model.add(lathe([(0, 0), (0.12, 0), (0.135, 0.03), (0.12, 0.12), (0.06, 0.18), (0.02, 0.185), (0.022, 0.21), (0, 0.215)], 14, (0.05, 0.75, 0.05)), rgb(0x3F8F8C))
    model.add(tube([(-0.06, 0.8, 0.08), (-0.13, 0.86, 0.1), (-0.17, 0.92, 0.11)], [0.026, 0.02, 0.014], 7), rgb(0x3F8F8C))
    model.add(tube([(-0.05, 0.9, 0.05), (-0.03, 1.0, 0.05), (0.05, 1.03, 0.05), (0.13, 1.0, 0.05), (0.15, 0.9, 0.05)], 0.012, 5), WALNUT)
    return model.shade(strength=0.6, reach=0.3)


def fridge(name):
    """Round-edged, as they were built once, with notes and magnets on its door."""
    model = Model(name)
    body = box((0, 0.86, 0), (0.72, 1.62, 0.6), 0.1, 4)
    body.normal_update()
    # Without what its doors cover: large faces close behind each other would fight.
    bmesh.ops.delete(body, geom=[f for f in body.faces if f.normal.y < -0.99], context="FACES")
    model.add(body, cloth_of(rgb(0xF08F7A), rgb(0xFFC2B0)))
    model.add(seen(box((0, 0.62, 0.3), (0.64, 1.02, 0.03), 0.015, 1)), rgb(0xF49C88))
    model.add(seen(box((0, 1.38, 0.3), (0.64, 0.42, 0.03), 0.015, 1)), rgb(0xF49C88))
    for y, h in ((0.98, 0.24), (1.27, 0.14)):
        model.add(tube([(-0.25, y - h / 2, 0.32), (-0.25, y - h / 2, 0.36), (-0.25, y + h / 2, 0.36), (-0.25, y + h / 2, 0.32)], 0.014, 5), STEEL)
    for x, y, c in ((0.08, 1.42, 0xFFF3DD), (0.2, 1.36, 0xFFE28A), (0.1, 0.92, 0xD8F0E4)):
        model.add(sheet([[(x + dx, y + dy, 0.355) for dx in (-0.06, 0.06)] for dy in (-0.07, 0.07)]), rgb(c))
        model.add(ball((x, y + 0.055, 0.36), (0.016, 0.016, 0.01), 1), rgb(0x3F7CC4))
    for x in (-0.28, 0.28):
        model.add(tube([(x, 0.07, 0.2), (x, 0, 0.2)], 0.03, 6), rgb(0x4A5068))
    # A basket on top.
    model.add(lathe([(0, 0), (0.17, 0), (0.21, 0.14), (0.18, 0.14), (0.15, 0.05), (0, 0.05)], 14, (0.05, 1.67, 0)), rgb(0xD9AC74), sharp=60)
    for k, c in enumerate((0xE8604C, 0xF39A4A, 0x9CCB6A)):
        a = k * 2.1
        model.add(ball((0.05 + math.cos(a) * 0.08, 1.82, math.sin(a) * 0.08), 0.07, 2), rgb(c))
    return model.shade(strength=0.6, reach=0.3)


def cloth_of(colour, light):
    return lambda p, n: mix(colour, light, 0.4 * max(0.0, n[1]) + 0.15 * max(0.0, n[2]))


# -------------------------------------------------------------------------------------------
# At the table
# -------------------------------------------------------------------------------------------

def chair(name, cushion):
    """A chair with a rounded back of bars, facing +z."""
    model = Model(name)
    grain = wood(rgb(0xF3E2C8), rgb(0xD9BE9A), 1)
    model.add(cut_down(box((0, 0.42, 0), (0.42, 0.05, 0.42), 0.022, 2), 90), grain)
    model.add(cut_down(box((0, 0.455, 0.0), (0.39, 0.045, 0.39), 0.02, 2), 90), rgb(cushion))
    for s in (-1, 1):
        model.add(tube([(s * 0.17, 0.41, 0.17), (s * 0.2, 0, 0.21)], [0.022, 0.015], 6), grain)
        model.add(tube([(s * 0.17, 0.41, -0.17), (s * 0.2, 0, -0.23)], [0.022, 0.015], 6), grain)
    model.add(tube([(math.cos(a) * 0.2, 0.44 + math.sin(a) ** 0.6 * 0.46, -0.18 - 0.08 * math.sin(a)) for a in (math.pi * k / 10 for k in range(11))], 0.018, 6), grain)
    for k in range(4):
        x = -0.105 + k * 0.07
        model.add(tube([(x, 0.43, -0.185), (x * 1.1, 0.44 + math.sqrt(max(0.0, 1 - (x / 0.2) ** 2)) ** 0.6 * 0.45, -0.255)], 0.009, 5), grain)
    return model.shade(strength=0.6, reach=0.25)


def table(name):
    """A round table on one foot, laid for breakfast; the edge towards -z is hers."""
    model = Model(name)
    top = 0.735
    model.add(lathe([(0, top - 0.045), (0.46, top - 0.045), (0.5, top - 0.03), (0.5, top - 0.008), (0.49, top), (0, top)], 28), wood(rgb(0xF0C795), rgb(0xD09A66)), sharp=50)
    model.add(lathe([(0, 0), (0.28, 0), (0.27, 0.03), (0.09, 0.08), (0.05, 0.16), (0.05, 0.6), (0.12, 0.7), (0, 0.7)], 16), CREAM)
    top += 0.001
    # A mat and a plate with an egg and a croissant.
    model.add(lathe([(0, 0), (0.17, 0), (0.17, 0.006), (0, 0.006)], 20, (0.03, top, -0.24)), rgb(0x7FC1B8), sharp=50)
    model.add(lathe([(0, 0.006), (0.08, 0.006), (0.13, 0.02), (0.125, 0.024), (0.075, 0.014), (0, 0.014)], 18, (0.03, top, -0.24)), rgb(0xFFFDF8), sharp=60)
    model.add(tube([(-0.03, top + 0.035, -0.22), (0.0, top + 0.05, -0.17), (0.05, top + 0.055, -0.16), (0.1, top + 0.045, -0.19), (0.115, top + 0.032, -0.24)], [0.012, 0.03, 0.036, 0.028, 0.01], 8), lambda p, n: mix(rgb(0xC97B35), rgb(0xF3BC72), 0.5 + 0.5 * math.sin(p[0] * 140)))
    # A coffee pot, juice, jam, a flower.
    model.add(lathe([(0, 0), (0.08, 0), (0.085, 0.02), (0.06, 0.16), (0.066, 0.19), (0.05, 0.2), (0.015, 0.22), (0.018, 0.24), (0, 0.245)], 14, (0.27, top, 0.12)), rgb(0x3F7CC4))
    model.add(tube([(0.2, top + 0.09, 0.12), (0.155, top + 0.13, 0.12), (0.135, top + 0.18, 0.12)], [0.022, 0.016, 0.011], 7), rgb(0x3F7CC4))
    model.add(tube([(0.335, top + 0.16, 0.12), (0.39, top + 0.14, 0.12), (0.385, top + 0.07, 0.12), (0.345, top + 0.05, 0.12)], 0.011, 5), rgb(0x2A2F4C))
    model.add(lathe([(0, 0), (0.034, 0), (0.04, 0.1), (0, 0.1)], 12, (-0.26, top, 0.02)), lambda p, n: mix(rgb(0xFFA62B), rgb(0xFFD27A), (p[1] - top) / 0.1), sharp=50)
    model.add(lathe([(0, 0), (0.042, 0), (0.045, 0.06), (0.036, 0.07), (0, 0.07)], 12, (-0.12, top, 0.14)), rgb(0xD8453E), sharp=50)
    model.add(lathe([(0, 0.07), (0.044, 0.07), (0.044, 0.09), (0, 0.092)], 12, (-0.12, top, 0.14)), rgb(0xFFF3DD), sharp=50)
    model.add(lathe([(0, 0), (0.04, 0), (0.05, 0.05), (0.02, 0.12), (0.026, 0.15), (0, 0.15)], 10, (0.04, top, 0.22)), rgb(0xFFFDF8))
    for k, c in enumerate((0xF2736B, 0xF9C74F, 0xF7A1C4)):
        a = k * 2.1 + 0.4
        tip = (0.04 + math.cos(a) * 0.07, top + 0.3 + 0.03 * k, 0.22 + math.sin(a) * 0.05)
        model.add(tube([(0.04, top + 0.13, 0.22), tip], 0.006, 3), rgb(0x4FA36E))
        model.add(ball(tip, (0.036, 0.03, 0.036), 1), rgb(c))
        model.add(ball((tip[0], tip[1] + 0.01, tip[2] + 0.028), 0.014, 1), rgb(0xFFF1C4))
    return model.shade(strength=0.6, reach=0.2)


SEAT = (-1.86, FLOOR, 0.2, 58)


def build(folder, keep=False):
    """The room's walls and its furniture as files in folder: name to path."""
    x, y, z, turn = SEAT
    c, s = math.cos(math.radians(turn)), math.sin(math.radians(turn))
    far = 0.78
    other = 1.5
    return {
        "paper": file("kitchen-paper", folder, keep, paper("Paper", *PAPER, PANEL)),
        "frames": file("kitchen-frames", folder, keep, frames("Frames")),
        "wall": file("kitchen-wall", folder, keep, wall("Wall")),
        "things": file(
            "kitchen", folder, keep,
            (chair("Chair", 0xE8604C), x, y, z, turn), (chair("Chair2", 0xF2B84B), x + s * other, y, z + c * other, turn + 180), (table("Table"), x + s * far, y, z + c * far, turn),
            counter("Counter"), (stove("Stove"), 0.0, FLOOR, BACK + 0.32), (fridge("Fridge"), -2.72, FLOOR, BACK + 0.34),
        ),
    }
