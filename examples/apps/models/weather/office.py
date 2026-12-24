"""The weather's office, a building of its own, and who works there: see README.md."""
from house import *
from living import big_plant
from person import *

ROOF = 3.12                 # where its flat roof lies
PANE = (-1.95, 2.95, 1.2, 2.5)  # its band of windows: from left to right, from low to high; the app paints the sky there
BOARD = (-2.6, 1.85)         # the middle of its whiteboard
WALL, WALL_LIGHT = rgb(0xAFBEDD), rgb(0xCDD7EC)
FRAME = rgb(0x3E4A78)
STEEL = rgb(0xAEB8CC)
PALE = rgb(0xF3E2C8), rgb(0xD9BE9A)


def shell(name):
    """Slab, floor, walls and ceiling, a frame around the front, and what stands on the roof."""
    pick = random.Random(5)
    model = Model(name)
    model.add(box((0, FLOOR / 2 - 0.02, 0.05), (2 * HALF + 0.42, FLOOR, FRONT - BACK + 0.3), 0.04), rgb(0xBFC6D6))
    # A carpet in squares.
    size = 2 * HALF / 12
    for i in range(12):
        for j in range(6):
            x, z = -HALF + i * size, BACK + j * (FRONT + 0.1 - BACK) / 6
            deep = (FRONT + 0.1 - BACK) / 6
            tone = mix(rgb(0x7186B8), rgb(0x8A9DCB), 0.75 * ((i + j) % 2) + 0.25 * pick.random())
            model.add(sheet([[(q, FLOOR, r) for q in (x, x + size)] for r in (z + deep, z)]), tone)
    # The back wall around the windows, the side walls, the roof over it.
    left, right, low, high = PANE
    for x0, x1, y0, y1 in ((-HALF, left, FLOOR, ROOF), (right, HALF, FLOOR, ROOF), (left, right, FLOOR, low), (left, right, high, ROOF)):
        steps = max(1, round((x1 - x0) / 0.6))
        rows = [[(x0 + (x1 - x0) * k / steps, y0 + (y1 - y0) * r / 3, BACK) for k in range(steps + 1)] for r in range(4)]
        model.add(sheet(rows), lambda p, n: mix(WALL, WALL_LIGHT, (p[1] - 0.5) / 2.4))
    for s in (-1, 1):
        grid = [[(s * HALF, y, z) for z in ((FRONT, 0.9, 0.1, -0.7, BACK) if s < 0 else (BACK, -0.7, 0.1, 0.9, FRONT))] for y in (FLOOR, 0.9, 1.7, 2.4, ROOF)]
        model.add(sheet(grid), lambda p, n: mix(rgb(0x8298CC), rgb(0xAFC0E6), (p[1] - 0.3) / 2.6))
    # Pillars, the roof's edge and a canopy of slats.
    for s in (-1, 1):
        model.add(box((s * (HALF + 0.09), (ROOF + FLOOR) / 2, FRONT + 0.02), (0.24, ROOF - FLOOR, 0.1), 0.025), TRIM)
    slab = box((0, ROOF + 0.12, 0.08), (2 * HALF + 0.6, 0.24, FRONT - BACK + 0.36), 0.03, 1)
    slab.normal_update()
    bmesh.ops.delete(slab, geom=[f for f in slab.faces if f.normal.z < -0.9], context="FACES")
    model.add(slab, FRAME, sharp=30)
    # Its underside in pieces of their own: light over the room, the roof's colour where it stands out beyond the walls.
    wide, front = HALF + 0.27, FRONT + 0.23
    # With corners close to the walls: the shade of a corner between wall and ceiling stays in it.
    across = (-HALF, -HALF + 0.4, -2.0, -0.7, 0.7, 2.0, HALF - 0.4, HALF)
    model.add(facing(sheet([[(x, ROOF, z) for x in across] for z in (BACK, BACK + 0.4, 0.2, FRONT)]), (0, -1, 0)), rgb(0xE6EBF6))
    model.add(facing(sheet([[(-wide + 2 * wide * k / 6, ROOF, z) for k in range(7)] for z in (FRONT, front)]), (0, -1, 0)), FRAME)
    for s in (-1, 1):
        model.add(facing(sheet([[(x, ROOF, z) for x in ((-wide, -HALF) if s < 0 else (HALF, wide))] for z in (BACK, -0.5, 0.6, FRONT)]), (0, -1, 0)), FRAME)
    model.add(box((0, ROOF + 0.27, 0.08), (2 * HALF + 0.72, 0.07, FRONT - BACK + 0.46), 0.02, 1), TRIM)
    top = ROOF + 0.3
    for k in range(3):
        x = -2.5 + k * 1.05
        tilt = Matrix.Rotation(math.radians(52), 4, "X")
        model.add(box((x, top + 0.34, 0.4), (0.96, 0.04, 0.72), 0.0, turn=tilt), rgb(0xDCE4F0), smooth=False)
        for dx in (-0.36, 0.36):
            model.add(tube([(x + dx, top, 0.2), (x + dx, top + 0.52, 0.2)], 0.018, 5), STEEL)
    model.add(box((1.3, top + 0.25, -0.2), (0.9, 0.5, 0.7), 0.04, 1), rgb(0xC9D1E0))
    for k in range(5):
        model.add(box((1.3, top + 0.12 + k * 0.07, 0.16), (0.7, 0.025, 0.03)), rgb(0x8893AC), smooth=False)
    model.add(tube([(2.6, top, -0.3), (2.6, top + 1.05, -0.3)], [0.03, 0.012], 6), STEEL)
    for y, w in ((0.6, 0.3), (0.78, 0.22), (0.93, 0.14)):
        model.add(tube([(2.6 - w, top + y, -0.3), (2.6 + w, top + y, -0.3)], 0.011, 4), STEEL)
    model.add(ball((2.6, top + 1.08, -0.3), 0.045, 2), rgb(0xF2736B))
    for x in (0.55, 2.05, 3.1):
        model.add(box((x, top + 0.1, 1.2), (0.62, 0.2, 0.3), 0.03, 1), rgb(0xE98B6B))
        for k in range(5):
            model.add(cut_down(ball((x - 0.22 + k * 0.11, top + 0.26 + 0.05 * (k % 2), 1.2), (0.11, 0.12, 0.13), 2), 40), mix(rgb(0x3F9A72), rgb(0x86CF86), pick.random()))
    return model.shade(strength=0.65, reach=0.7, ground=False)


def snowed(name):
    """What lies on the roof's front edge, on the panels and on the fan when it snows."""
    pick = random.Random(21)
    model = Model(name)
    top = ROOF + 0.3
    wide = HALF + 0.3
    count = 24
    heaps = [ball((-wide + 2 * wide * k / count, top + 0.02, 1.72), (0.24, pick.uniform(0.07, 0.125) if 0 < k < count else 0.05, 0.2), 2) for k in range(count + 1)]
    model.add(melt(heaps, 0.035, 480, smooth=5), SNOW)
    for k in range(3):
        x = -2.5 + k * 1.05
        model.add(tube([(x - 0.46, top + 0.625, 0.18), (x - 0.2, top + 0.645, 0.18), (x + 0.15, top + 0.635, 0.18), (x + 0.46, top + 0.62, 0.18)], [0.03, 0.055, 0.05, 0.028], 7), SNOW)
    model.add(cut_down(ball((1.3, top + 0.49, -0.2), (0.47, 0.085, 0.36), 3), 90), SNOW)
    return model.shade(strength=0.35, reach=0.25, ground=False)


def towers():
    """The towers of the town outside: for each from where to where, how high, and whether it stands in the near row."""
    pick = random.Random(17)
    left, right, low, _ = PANE
    rows = []
    for tall in (0.4, 0.62):
        x, row = left, []
        while x < right - 0.02:
            wide = min(pick.uniform(0.22, 0.42), right - x)
            row.append((x, x + wide, low + tall * pick.uniform(0.55, 1.25)))
            x += wide
        rows.append(row)
    return rows


def skyline(name):
    """The town outside in two rows, paler further away, the windows' frames before it, a whiteboard and what lies on the roof."""
    pick = random.Random(18)
    model = Model(name)
    left, right, low, high = PANE
    near, far = towers()

    def flat(a, b, y0, y1, c):
        model.add(sheet([[(q, y, BACK + 0.01) for q in (a, b)] for y in (y0, y1)]), c)
    for a, b, top in near:
        flat(a, b, low, top, mix(rgb(0x8099CC), TRIM, pick.uniform(0, 0.12)))
    for a, b, top in far:
        c = mix(rgb(0xA9BDE2), TRIM, pick.uniform(0, 0.12))
        # Only what stands out over the near row: two faces in one plane would fight.
        for x0, x1, below in near:
            if max(a, x0) < min(b, x1) - 1e-4 and top > below:
                flat(max(a, x0), min(b, x1), below, top, c)
    frame(model, *BOARD, 1.02, 0.76, STEEL, TRIM)
    for k in range(3):
        for i in range(3):
            for j in range(2):
                tilt = Matrix.Rotation(math.radians(52), 4, "X")
                tile = box((0, 0, 0), (0.285, 0.012, 0.32), turn=tilt)
                bmesh.ops.translate(tile, vec=tilt @ at((i - 1) * 0.31, 0.026, (j - 0.5) * 0.345) + at(-2.5 + k * 1.05, ROOF + 0.64, 0.4), verts=tile.verts)
                model.add(seen(tile), lambda p, n: mix(rgb(0x2B4C9A), rgb(0x5C86DA), (p[1] - ROOF - 0.3) / 0.7), smooth=False)
    for k in range(5):
        model.add(box((left + (right - left) * k / 4, (low + high) / 2, BACK + 0.05), (0.07, high - low + 0.1, 0.07), 0.015, 1), TRIM)
    for y in (low - 0.02, high + 0.02):
        model.add(box(((left + right) / 2, y, BACK + 0.05), (right - left + 0.12, 0.08, 0.09), 0.02, 1), TRIM)
    return model


def wall(name):
    """What is on the whiteboard, lights in the town, shades rolled up over the windows, a clock."""
    model = Model(name)
    x, y = BOARD
    for k, h in enumerate((0.12, 0.2, 0.16, 0.3, 0.38)):
        c = rgb((0x3F7CC4, 0x35C2B0, 0xF2B84B, 0xF08F6A, 0xE8427C)[k])
        model.add(box((x - 0.36 + k * 0.1, y - 0.26 + h / 2, BACK + 0.045), (0.07, h, 0.015)), c, smooth=False)
    model.add(tube([(x - 0.4, y - 0.02, BACK + 0.05), (x - 0.2, y + 0.1, BACK + 0.05), (x - 0.1, y + 0.05, BACK + 0.05), (x + 0.08, y + 0.27, BACK + 0.05)], 0.009, 4), rgb(0x3A3450))
    for dx, dy, c in ((0.26, 0.2, 0xFFE28A), (0.4, 0.17, 0xF7A1C4), (0.28, 0.03, 0xB9E6DB), (0.4, -0.02, 0xFFE28A), (0.33, -0.2, 0xC4A6F0)):
        model.add(sheet([[(x + dx + a, y + dy + b, BACK + 0.045) for a in (-0.055, 0.055)] for b in (-0.055, 0.055)]), rgb(c))
    model.add(box((x, y - 0.42, BACK + 0.06), (0.7, 0.025, 0.08), 0.01, 1), STEEL)
    left, right, low, high = PANE
    pick = random.Random(19)
    for a, b, top in towers()[0]:
        for i in range(int((b - a) / 0.1)):
            for j in range(int((top - low) / 0.11)):
                if pick.random() > 0.3:
                    p, q = a + 0.035 + i * 0.1, low + 0.05 + j * 0.11
                    model.add(sheet([[(u, v, BACK + 0.014) for u in (p, p + 0.045)] for v in (q, q + 0.05)]), rgb(0xE8EEFB) if pick.random() > 0.35 else rgb(0xFFE7A8))
    for k in range(4):
        w = (right - left) / 4
        mx, drop = left + w * (k + 0.5), (0.3, 0.12, 0.12, 0.42)[k]
        model.add(sheet([[(mx + a, high + 0.03 - drop * t, BACK + 0.1) for a in (-w / 2 + 0.05, w / 2 - 0.05)] for t in (1, 0.5, 0)]), lambda p, n: mix(rgb(0xF6D9A8), rgb(0xFFF1D6), (p[1] - high + 0.5) / 0.5))
        model.add(tube([(mx - w / 2 + 0.05, high + 0.05, BACK + 0.09), (mx + w / 2 - 0.05, high + 0.05, BACK + 0.09)], 0.035, 7), TRIM)
        model.add(box((mx, high + 0.03 - drop, BACK + 0.1), (w - 0.1, 0.03, 0.03)), WALNUT, smooth=False)
    # The lamps' wires.
    for lx, ly, lz in LAMPS:
        model.add(tube([(lx, ly + 0.2, lz), (lx, ROOF, lz)], 0.01, 4), rgb(0x343A52))
        model.add(lathe([(0.0, 0.2), (0.05, 0.2), (0.04, 0.27), (0, 0.27)], 8, (lx, ly, lz)), rgb(0xF2B84B))
    rug(model, -0.75, 0.45, 1.55, 0.85, ((0.6, 0xF6D9A8), (0.8, 0xF2B84B), (1.0, 0xFFF1D6)))
    return model.shade(strength=0.5, reach=0.2, ground=False)


LAMPS = (LAMP, (0.35, 2.3, 0.3), (2.1, 2.3, 0.3))


def lights(name):
    model = Model(name)
    for spot in LAMPS:
        model.add(lathe([(0, 0.02), (0.17, 0), (0.2, 0.015), (0.17, 0.12), (0.06, 0.21), (0, 0.21)], 16, spot), lambda p, n: mix(rgb(0xFFF3CF), rgb(0xFFCF85), (p[1] - 2.3) / 0.2))
    return model


# -------------------------------------------------------------------------------------------
# What stands in it
# -------------------------------------------------------------------------------------------

def chair(name):
    """A desk chair on five wheels, facing +z."""
    model = Model(name)
    fabric = lambda p, n: mix(rgb(0x3F8F8C), rgb(0x7CC8C0), 0.3 + 0.5 * max(0.0, n[1]))
    model.add(cut_down(box((0, 0.445, 0), (0.46, 0.09, 0.45), 0.04, 3), 160), fabric)
    model.add(cut_down(box((0, 0.84, -0.235), (0.42, 0.52, 0.07), 0.034, 3, Matrix.Rotation(math.radians(6), 4, "X")), 160), fabric)
    model.add(tube([(0, 0.43, -0.1), (0, 0.43, -0.27), (0, 0.7, -0.29)], 0.022, 6), rgb(0x343A52))
    model.add(tube([(0, 0.1, 0), (0, 0.42, 0)], 0.03, 8), STEEL)
    for k in range(5):
        a = 2 * math.pi * (k + 0.3) / 5
        tip = (math.cos(a) * 0.26, 0.055, math.sin(a) * 0.26)
        model.add(tube([(0, 0.12, 0), tip], [0.026, 0.017], 5), rgb(0x343A52))
        model.add(ball((tip[0], 0.03, tip[2]), 0.03, 1), rgb(0x343A52))
    return model.shade(strength=0.6, reach=0.25)


def desk(name):
    """A desk whose user sits towards -z: laptop, a screen beside it, papers, a mug with pens, a lamp, a plant."""
    model = Model(name)
    top = 0.735
    model.add(cut_down(box((0.08, top - 0.02, 0.12), (1.5, 0.04, 0.72), 0.018, 2), 90), wood(*PALE))
    for s in (-1, 1):
        x = 0.08 + s * 0.66
        model.add(tube([(x, top - 0.04, -0.14), (x + s * 0.03, 0, -0.18)], [0.022, 0.016], 6), TRIM)
        model.add(tube([(x, top - 0.04, 0.4), (x + s * 0.03, 0, 0.42)], [0.022, 0.016], 6), TRIM)
    model.add(box((0.56, 0.5, 0.12), (0.38, 0.36, 0.52), 0.015, 1), rgb(0xF2F5FC))
    for k in range(3):
        model.add(seen(box((0.56, 0.62 - k * 0.115, -0.145), (0.34, 0.1, 0.02), 0.008, 1)), rgb((0xF2B84B, 0xF7FAFF, 0xF7FAFF)[k]))
    # The laptop: its keys towards her, its lid leaning away.
    model.add(box((0, top + 0.01, -0.03), (0.36, 0.018, 0.24), 0.007, 1), STEEL)
    model.add(sheet([[(x, top + 0.0205, z) for x in (-0.155, 0.155)] for z in (0.075, -0.05)]), rgb(0x4A5068))
    lean = Matrix.Rotation(math.radians(-18), 4, "X")
    model.add(box((0, top + 0.125, 0.125), (0.36, 0.235, 0.014), 0.006, 1, lean), STEEL)
    # The big screen on her left, turned to her.
    turn = Matrix.Rotation(math.radians(-24), 4, "Z")
    model.add(box((0.5, top + 0.32, 0.26), (0.62, 0.38, 0.03), 0.012, 1, turn), rgb(0x343A52))
    model.add(tube([(0.5, top, 0.3), (0.5, top + 0.25, 0.29)], 0.022, 6), STEEL)
    model.add(lathe([(0, 0), (0.12, 0), (0.12, 0.012), (0, 0.012)], 14, (0.5, top, 0.28)), STEEL)
    # Papers, a mug, pens, a cactus.
    for k in range(3):
        model.add(box((-0.42 + 0.012 * k, top + 0.005 + 0.007 * k, 0.02), (0.21, 0.006, 0.29), turn=Matrix.Rotation(math.radians(8 - 7 * k), 4, "Z")), rgb((0xFFFFFF, 0xF1F4FA, 0xFFFDF5)[k]), smooth=False)
    model.add(lathe([(0, 0), (0.04, 0), (0.042, 0.09), (0.034, 0.09), (0.034, 0.07), (0, 0.07)], 12, (0.27, top, -0.1)), lambda p, n: rgb(0x7A4A32) if n[1] > 0.7 and p[1] < top + 0.08 else rgb(0xE8604C), sharp=50)
    model.add(lathe([(0, 0), (0.038, 0), (0.038, 0.1), (0.03, 0.1), (0, 0.05)], 10, (-0.3, top, 0.33)), rgb(0x3F7CC4), sharp=50)
    for k, c in enumerate((0xF2B84B, 0xE8604C, 0x4FA37A, 0xFFFFFF)):
        a = k * 1.6
        model.add(tube([(-0.3, top + 0.03, 0.33), (-0.3 + math.cos(a) * 0.04, top + 0.17 + 0.01 * k, 0.33 + math.sin(a) * 0.03)], 0.007, 4), rgb(c))
    model.add(lathe([(0, 0), (0.05, 0), (0.06, 0.07), (0, 0.07)], 10, (-0.56, top, 0.33)), rgb(0xF2A0A8), sharp=50)
    model.add(ball((-0.56, top + 0.13, 0.33), (0.045, 0.08, 0.045), 2), lambda p, n: mix(rgb(0x3F9A72), rgb(0x8ACB7E), 0.5 + 0.5 * math.sin(math.atan2(n[0], n[2]) * 8)))
    model.add(ball((-0.555, top + 0.215, 0.335), 0.018, 1), rgb(0xF7A1C4))
    return model.shade(strength=0.6, reach=0.22)


def shelf(name):
    """A low shelf under the windows with folders and boxes, a printer and a plant on it."""
    pick = random.Random(3)
    model = Model(name)
    w, h, d = 2.0, 0.86, 0.36
    grain = wood(*PALE)
    model.add(box((0, h, 0), (w + 0.06, 0.045, d + 0.03), 0.014, 1), grain)
    model.add(box((0, 0.05, 0), (w, 0.05, d)), PALE[1], smooth=False)
    model.add(box((0, h / 2 + 0.02, 0), (w, 0.03, d)), PALE[1], smooth=False)
    model.add(box((0, h / 2, -d / 2 + 0.01), (w, h, 0.02)), rgb(0xC4A684), smooth=False)
    for k in range(5):
        model.add(box((-w / 2 + k * w / 4, h / 2, 0), (0.04, h, d), 0.01, 1), grain)
    folders = [0xE8604C, 0x3F7CC4, 0xF2B84B, 0x35C2B0, 0x8A62C9, 0xF7FAFF]
    for row, y in enumerate((0.08, h / 2 + 0.04)):
        for k in range(4):
            x0 = -w / 2 + k * w / 4 + 0.03
            if (k + row * 2) % 3 == 1:
                model.add(box((x0 + 0.22, y + 0.13, 0.02), (0.38, 0.26, 0.28), 0.02, 1), rgb((0xF6D9A8, 0xB9E6DB, 0xF2A0A8)[(k + row) % 3]))
                model.add(box((x0 + 0.22, y + 0.17, 0.165), (0.12, 0.035, 0.01)), WALNUT, smooth=False)
            else:
                for j in range(6 if row else 5):
                    model.add(seen(box((x0 + 0.045 + j * 0.073, y + 0.155, 0.02), (0.064, 0.31, 0.27))), rgb(folders[(j * (row + 2) + k * 3) % 6]), smooth=False)
                    model.add(sheet([[(x0 + 0.045 + j * 0.073 + a, y + 0.2 + b, 0.158) for a in (-0.018, 0.018)] for b in (-0.05, 0.05)]), rgb(0xFFFFFF))
    model.add(box((-0.6, h + 0.14, 0.0), (0.46, 0.22, 0.32), 0.03, 2), rgb(0xE6EAF3))
    model.add(box((-0.6, h + 0.09, 0.16), (0.3, 0.02, 0.12)), rgb(0xFFFFFF), smooth=False)
    model.add(box((-0.6, h + 0.2, 0.162), (0.14, 0.04, 0.01)), rgb(0x3F7CC4), smooth=False)
    model.add(lathe([(0, 0), (0.08, 0), (0.11, 0.14), (0, 0.14)], 10, (0.62, h + 0.02, 0)), rgb(0xF2B84B), sharp=50)
    for k in range(10):
        a = k * 0.66
        root = (0.62, h + 0.15, 0)
        model.add(leaf(root, (root[0] + math.cos(a) * 0.23, root[1] + 0.12 + 0.1 * (k % 3), root[2] + 0.02 + math.sin(a) * 0.12), 0.042, 0.06, steps=3), mix(rgb(0x3F9A72), rgb(0x86CF86), pick.random()))
    return model.shade(strength=0.7, reach=0.3)


def cooler(name):
    """A water cooler."""
    model = Model(name)
    model.add(box((0, 0.45, 0), (0.34, 0.9, 0.32), 0.04, 2), rgb(0xF2F5FC))
    model.add(box((0, 0.66, 0.16), (0.24, 0.24, 0.02), 0.01, 1), rgb(0x8893AC))
    for x, c in ((-0.05, 0x3F7CC4), (0.05, 0xE8604C)):
        model.add(box((x, 0.72, 0.185), (0.035, 0.05, 0.05), 0.01, 1), rgb(c))
    model.add(lathe([(0.05, 0), (0.13, 0.05), (0.14, 0.1), (0.135, 0.19), (0.14, 0.28), (0.12, 0.36), (0, 0.38)], 16, (0, 0.9, 0)), lambda p, n: mix(rgb(0x5FA8E8), rgb(0xBFE3FF), 0.4 + 0.5 * math.sin(p[1] * 30) * 0.3 + 0.3 * max(0.0, n[2])))
    return model.shade(strength=0.6, reach=0.3)


# -------------------------------------------------------------------------------------------
# Who works there
# -------------------------------------------------------------------------------------------

def worker(who):
    """Sits at the desk and types; on the train the same person sits with a phone and looks out."""
    body = Body("Worker", BONES + [("Phone", None, (0, 0.8, 0.4), (0, 0.9, 0.4))])
    model = Model("WorkerBody")
    jumper(model, who, body, cloth(*who.work), loose=0.01, hem=0.97)
    collar(model, mix(who.work[0], rgb(0xFFFFFF), 0.7))
    trousers(model, who, body, cloth(*who.work_legs), loose=0.008)
    for s, n in ((1, "L"), (-1, "R")):
        x = s * 0.085
        model.add(melt([ball((x, 0.062, 0.0), (0.043, 0.05, 0.053), 3), ball((x, 0.044, 0.09), (0.046, 0.034, 0.078), 3), ball((x, 0.045, 0.03), (0.041, 0.04, 0.09), 3)],
                       0.011, 130, smooth=2), lambda p, n: rgb(0xF7F3EA) if p[1] < 0.022 else rgb(0x5B4038), weights=only("Foot." + n), cuts=(("y", 0.022),))
    hands(model, who)
    head(model, who)
    if who.style == "long":
        loose_hair(model, who)
    if who.glasses == "always":
        glasses(model, who)
    phone = only("Phone")
    model.add(box((0, 0.85, 0.4), (0.066, 0.13, 0.01), 0.004, 1), rgb(0x2A2F4C), weights=phone)
    model.add(sheet([[(x, y, 0.394) for x in (0.028, -0.028)] for y in (0.795, 0.905)]), rgb(0xBFE0FF), weights=phone)
    model.shade(strength=0.6, reach=0.16, ground=False)
    body.wear(model)

    def seat():
        body.move("Hips", 0, -0.36, 0)

    def typing(t):
        seconds = 8 * t
        breath = math.sin(2 * math.pi * t * 2)
        # Types, looks up at the big screen in between, and goes on.
        up = ease((seconds - 3.4) / 0.5) * (1 - ease((seconds - 5.3) / 0.5))
        seat()
        body.turn("Spine", ("x", 5 + 0.5 * breath - 3 * up))
        body.turn("Chest", ("x", 3 + 0.9 * breath))
        body.turn("Head", ("x", -20 + 14 * up), ("y", 26 * up))
        for s, n in ((1, "L"), (-1, "R")):
            body.reach("UpperLeg." + n, "LowerLeg." + n, (s * 0.1, 0.09, 0.36 if s > 0 else 0.24), (s * 0.14, 0.7, 1.2))
            body.turn_to("Foot." + n, (s * 0.02, -0.45, 1.0))
            busy = 1 - 0.9 * up
            tap = busy * 0.014 * max(0.0, math.sin(2 * math.pi * (t * 20 + (0.5 if s > 0 else 0))))
            aside = busy * 0.018 * math.sin(2 * math.pi * (t * 3 + (0.2 if s > 0 else 0)))
            body.reach("UpperArm." + n, "LowerArm." + n, (s * 0.11 + aside, 0.815 + tap, 0.37), (s * 0.7, 0.6, -0.1))
            body.turn_to("Hand." + n, (-s * 0.12, -0.28 - tap * 9, 1.0))
        body.size("Phone", 1e-3, 1e-3, 1e-3)
        blink(body, seconds, 1.2, 3.5, 6.3)
    more = {"Phone": ("location", "scale"), **EYES}
    body.action("Type", 192, typing, step=2, more=more)

    def ride(t):
        seconds = 10 * t
        breath = math.sin(2 * math.pi * t * 2)
        # Reads on the phone, then looks out for a while.
        out = ease((seconds - 4.2) / 0.8) * (1 - ease((seconds - 8.6) / 0.8))
        shake = math.sin(2 * math.pi * t * 9)
        seat()
        body.turn("Spine", ("x", -4 + 0.4 * breath), ("z", 0.5 * shake))
        body.turn("Chest", ("x", -2 + 0.8 * breath))
        body.turn("Head", ("x", -22 + 20 * out), ("y", -RIDE_LOOK * out))
        for s, n in ((1, "L"), (-1, "R")):
            body.reach("UpperLeg." + n, "LowerLeg." + n, (s * 0.1, 0.09, 0.4 if s > 0 else 0.3), (s * 0.14, 0.7, 1.2))
            body.turn_to("Foot." + n, (s * 0.02, -0.45, 1.0))
        hold = Vector((0.03, 0.9 - 0.06 * out, 0.33))
        body.move("Phone", hold.x, hold.y - 0.8, hold.z - 0.4)
        body.turn("Phone", ("x", -38))
        body.reach("UpperArm.R", "LowerArm.R", (hold.x - 0.07, hold.y - 0.02, hold.z - 0.05), (-0.6, 0.5, 0.0))
        body.turn_to("Hand.R", (0.45, 0.55, 0.5))
        body.reach("UpperArm.L", "LowerArm.L", (0.13, 0.72, 0.3), (0.7, 0.6, -0.1))
        body.turn_to("Hand.L", (-0.4, -0.25, 0.7))
        blink(body, seconds, 1.5, 4.4, 7.0)
    body.action("Ride", 240, ride, step=6, more=more)
    return body


RIDE_LOOK = 38
SEAT = (-1.25, FLOOR, 0.15, 58)


def build(folder, keep=False):
    """The building, its windows, its walls, lamps and furniture as files in folder: name to path."""
    x, y, z, turn = SEAT
    c, s = math.cos(math.radians(turn)), math.sin(math.radians(turn))
    far = 0.46
    return {
        "shell": file("office-shell", folder, keep, shell("Shell")),
        "frames": file("office-frames", folder, keep, skyline("Skyline")),
        "wall": file("office-wall", folder, keep, wall("Wall")),
        "lights": file("office-lights", folder, keep, lights("Lamps")),
        "snow": file("office-snow", folder, keep, snowed("Snow")),
        "things": file(
            "office", folder, keep, (chair("Chair"), x, y, z, turn), (desk("Desk"), x + s * far, y, z + c * far, turn),
            (shelf("Shelf"), 1.55, FLOOR, BACK + 0.24), (cooler("Cooler"), -2.8, FLOOR, BACK + 0.24), (big_plant("Plant"), 2.7, FLOOR, 0.5),
        ),
    }
