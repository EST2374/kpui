"""The weather's train and the town it passes: see README.md. Who rides in it is the office's `worker`."""
from house import *
from park import fir, tree

LONG = 8.0                 # a carriage; the next one follows after GAP
GAP = 0.36
FAR, NEAR = -0.95, 0.95    # its walls
LOW, HIGH = 0.42, 2.72     # from the bottom of its wall to the roof
DECK = 0.8                 # its floor
STEP = 18.0                # after so much way the town comes again

IVORY, IVORY_LIGHT = rgb(0xDDD0BA), rgb(0xEDE5D6)
CORAL, NAVY = rgb(0xEE6A50), rgb(0x31417C)
STEEL = rgb(0xAEB8CC)

# The windows: middle, width, low and high edge; the narrow ones are in the doors.
WINDOWS = ((-3.0, 1.5, 1.22, 2.3), (0.0, 1.62, 1.22, 2.3), (3.0, 1.5, 1.22, 2.3))
DOORS = (-1.5, 1.5)
BANDS = (LOW, 0.7), (0.7, 1.02), (2.5, HIGH)  # the wall under and over them
SEAM = 0.012               # half the gap between a door's two leaves


def rounded(cx, cy, w, h, r, steps=4):
    """The corners of a rectangle with round corners, from its lower right one on, and for each the place on the rectangle around it."""
    out = []
    for k, (sx, sy) in enumerate(((1, -1), (1, 1), (-1, 1), (-1, -1))):
        for i in range(steps + 1):
            a = -math.pi / 2 + math.pi / 2 * (k + i / steps)
            out.append((cx + sx * (w / 2 - r) + math.cos(a) * r, cy + sy * (h / 2 - r) + math.sin(a) * r, (sx, sy), k, i / steps))
    return out


def pierced(cell, hole, z, r=0.16, rim=0.07):
    """
    A flat piece of wall facing +z, `cell` = (x0, x1, y0, y1), with a hole that has round corners.
    A `rim` around the hole has corners of its own, so that the shade of the hole's frame stays
    there and does not run out to the corners of the cell.
    """
    x0, x1, y0, y1 = cell
    cx, cy, w, h = hole
    inner, middle, outer = [], [], []
    for (x, y, (sx, sy), k, t), (mx, my, *_) in zip(rounded(cx, cy, w, h, r), rounded(cx, cy, w + 2 * rim, h + 2 * rim, r + rim)):
        ex, ey = (x1 if sx > 0 else x0), (y1 if sy > 0 else y0)
        # The arc's first half looks at one side of the cell, its second at the next one.
        along_x = (t < 0.5) == (k % 2 == 0)
        inner.append((x, y, z))
        middle.append((mx, my, z))
        outer.append((ex, ey, z) if t == 0.5 else (mx, ey, z) if along_x else (ex, my, z))
    for loop in (inner, middle, outer):
        loop.append(loop[0])
    made = sheet([outer, middle, inner] if rim else [outer, inner])
    made.normal_update()
    if sum(f.normal.dot(at(0, 0, 1)) for f in made.faces) < 0:
        bmesh.ops.reverse_faces(made, faces=made.faces[:])
    return made


def ring(cx, cy, w, h, z, r, thick, flat=0.6):
    path = [(x, y, z) for x, y, *_ in rounded(cx, cy, w, h, r)]
    return tube(path, thick, 5, flat=flat, closed=True)


def side(model, z, livery, rims=True):
    """
    One long wall with its windows and doors' panes left open, painted by livery(whether a door, from where up).
    `rims`: whether the holes have a rim that keeps their frames' shade, which the near wall needs.
    """
    for cx, w, low, high in WINDOWS:
        model.add(pierced((cx - 1.0 if cx else -1.0, cx + 1.0, 1.02, 2.5), (cx, (low + high) / 2, w, high - low), z, rim=0.07 if rims else 0.0), livery(False, 1.02))
        for low, high in BANDS:
            model.add(sheet([[(cx - 1.0 + 0.5 * k, y, z) for k in range(5)] for y in (low, high)]), livery(False, low))
    for cx in DOORS:
        for low, high in BANDS:
            door = low > LOW and low < 2
            edge = SEAM if door else 0.0
            for s in (-1, 1):
                model.add(sheet([[(cx + s * q, y, z) for q in ((edge, 0.5 - edge) if s > 0 else (0.5 - edge, edge))] for y in (low, high)]), livery(door, low))
        for s in (-1, 1):
            a, b = cx + s * SEAM, cx + s * (0.5 - SEAM)
            model.add(pierced((min(a, b), max(a, b), 1.02, 2.5), (cx + s * 0.24, 1.76, 0.3, 1.08), z, 0.09, 0.0), livery(True, 1.02))
        # The doors' edges lie in the wall itself: a strip before it would be sorted now before, now behind it.
        for x in (cx - 0.5 + SEAM / 2, cx, cx + 0.5 - SEAM / 2):
            wide = SEAM if x == cx else SEAM / 2
            model.add(sheet([[(x - wide, y, z), (x + wide, y, z)] for y in (0.7, 1.02, 1.76, 2.5)]), rgb(0x8893AC))


def shell(name):
    """The near wall in its livery, windows and doors, the roof with what is on it, and the wheels."""
    model = Model(name)

    def livery(door, low):
        if low < 0.7:
            return NAVY
        dark, light = (rgb(0xE3B25F), rgb(0xF0CE8E)) if door else (CORAL, rgb(0xFF8E6E)) if low < 1 else (IVORY, IVORY_LIGHT)
        return lambda p, n: mix(dark, light, (p[1] - low) / (0.32 if low < 1 else 1.4))
    side(model, NEAR, livery)
    for cx, w, low, high in WINDOWS:
        model.add(ring(cx, (low + high) / 2, w, high - low, NEAR + 0.005, 0.16, 0.045), rgb(0x5A6A9C))
        model.add(box((cx, high - 0.3, NEAR - 0.01), (w - 0.04, 0.025, 0.03)), rgb(0x5A6A9C), smooth=False)
    for cx in DOORS:
        for s in (-1, 1):
            model.add(ring(cx + s * 0.24, 1.76, 0.3, 1.08, NEAR + 0.004, 0.09, 0.028), rgb(0x5A6A9C))
            model.add(tube([(cx + s * 0.055, 1.02, NEAR + 0.03), (cx + s * 0.055, 1.3, NEAR + 0.03)], 0.012, 5), STEEL)
        model.add(box((cx, DECK - 0.1, NEAR + 0.08), (0.9, 0.04, 0.16), 0.012, 1), STEEL)
    model.add(box((0, 1.05, NEAR + 0.004), (LONG, 0.03, 0.012)), IVORY_LIGHT, smooth=False)
    # The roof: rounded along its edges, with boxes on it.
    rows = []
    for k in range(9):
        a = math.pi * k / 8
        rows.append([(x, HIGH + math.sin(a) ** 0.7 * 0.3, NEAR * math.cos(a) * 1.02) for x in (-LONG / 2, -2, 0, 2, LONG / 2)])
    model.add(sheet(rows), lambda p, n: mix(rgb(0x7C8BB8), rgb(0xC6D0EA), (p[1] - HIGH) / 0.3))
    model.add(tube([(-LONG / 2, HIGH, NEAR + 0.02), (LONG / 2, HIGH, NEAR + 0.02)], 0.035, 6), CORAL)
    for x, w in ((-2.4, 1.5), (2.4, 1.5)):
        model.add(box((x, HIGH + 0.36, 0), (w, 0.2, 0.9), 0.05, 2), rgb(0xD9DFEE))
        for k in range(5):
            model.add(box((x - w / 2 + 0.2 + k * (w - 0.4) / 4, HIGH + 0.36, 0.455), (0.12, 0.09, 0.012)), rgb(0x8893AC), smooth=False)
    # The arm up to the wire.
    model.add(tube([(-0.5, HIGH + 0.3, 0), (0.35, HIGH + 0.72, 0), (-0.15, HIGH + 1.12, 0)], 0.022, 5), rgb(0x4A5068))
    model.add(tube([(-0.15, HIGH + 1.12, -0.5), (-0.15, HIGH + 1.12, 0.5)], 0.02, 5), rgb(0x4A5068))
    model.add(box((-0.4, HIGH + 0.32, 0), (0.5, 0.06, 0.5), 0.02, 1), rgb(0x8893AC))
    # Under it.
    model.add(box((0, LOW - 0.02, 0.0), (LONG - 0.3, 0.12, 1.7)), rgb(0x2A3154), smooth=False)
    for cx in (-2.7, 2.7):
        model.add(box((cx, 0.28, NEAR - 0.1), (1.5, 0.14, 0.1), 0.04, 1), rgb(0x3E4A6E))
        for s in (-1, 1):
            wheel = lathe([(0, 0), (0.21, 0), (0.21, 0.05), (0.15, 0.055), (0.13, 0.035), (0.05, 0.035), (0.045, 0.07), (0, 0.07)], 18)
            bmesh.ops.transform(wheel, matrix=Matrix.Translation(at(cx + s * 0.48, 0.24, NEAR - 0.16)) @ Matrix.Rotation(math.radians(90), 4, "X"), verts=wheel.verts)
            model.add(wheel, lambda p, n: rgb(0x8893AC) if n[2] > 0.5 else rgb(0x3E4A6E), sharp=40)
    model.add(box((0.0, 0.3, NEAR - 0.12), (1.9, 0.24, 0.14), 0.03, 1), rgb(0x46537E))
    # The bellows to the next carriage.
    for k in range(4):
        x = LONG / 2 + GAP * (k + 0.5) / 4
        model.add(seen(box((x, 1.55, 0), (GAP / 4 * 0.7, 2.1, 1.6))), rgb(0x3A4468), smooth=False)
    # Its front only: seen through a window, its end would lie over the inside.
    model.add(sheet([[(LONG / 2 + dx, y, 0.75) for dx in (0, GAP)] for y in (0.55, 2.6)]), rgb(0x2A3154))
    return model.shade(strength=0.5, reach=0.25, ground=False)


def inside(name):
    """The far wall with its windows, floor and ceiling, seats facing each other, racks and poles."""
    model = Model(name)
    cream = lambda p, n: mix(rgb(0xE9C99A), rgb(0xFFF0D2), (p[1] - DECK) / 2)
    side(model, FAR, lambda door, low: cream, rims=False)
    for cx, w, low, high in WINDOWS:
        model.add(ring(cx, (low + high) / 2, w, high - low, FAR + 0.02, 0.16, 0.04), rgb(0xD8B383))
    model.add(sheet([[(x, DECK, z) for x in (-LONG / 2, -2, 0, 2, LONG / 2)] for z in (NEAR, FAR)]), rgb(0x8C9BC4))
    model.add(sheet([[(x, HIGH, z) for x in (-LONG / 2, -2, 0, 2, LONG / 2)] for z in (FAR, NEAR)]), rgb(0xFFF4DD))
    for s in (-1, 1):
        rows = [[(s * LONG / 2, y, z) for z in ((NEAR, FAR) if s < 0 else (FAR, NEAR))] for y in (DECK, HIGH)]
        model.add(sheet(rows), rgb(0xF0D6A8))
    plush = lambda p, n: mix(rgb(0x3E6FB8), rgb(0x86B4EE), 0.25 + 0.6 * max(0.0, n[1]) + 0.2 * max(0.0, n[2]))
    for cx, *_ in WINDOWS:
        for s in (-1, 1):
            x = cx + s * 0.74
            model.add(cut_down(box((x - s * 0.1, DECK + 0.4, -0.32), (0.5, 0.13, 1.0), 0.05, 2), 90), plush)
            model.add(cut_down(box((x + s * 0.14, DECK + 0.8, -0.32), (0.12, 0.86, 1.0), 0.05, 2), 90), plush)
            model.add(box((x + s * 0.14, DECK + 1.23, -0.32), (0.14, 0.14, 0.9), 0.04, 1), IVORY)
            model.add(box((x - s * 0.06, DECK + 0.17, -0.32), (0.3, 0.34, 0.9)), rgb(0x46537E), smooth=False)
        model.add(tube([(cx - 0.8, 2.42, FAR + 0.3), (cx + 0.8, 2.42, FAR + 0.3)], 0.018, 5), STEEL)
        model.add(tube([(cx - 0.8, 2.42, FAR + 0.12), (cx + 0.8, 2.42, FAR + 0.12)], 0.018, 5), STEEL)
    # Bags in the racks.
    model.add(box((0.35, 2.54, FAR + 0.22), (0.42, 0.22, 0.26), 0.05, 2), rgb(0xE8427C))
    model.add(box((-2.8, 2.53, FAR + 0.22), (0.5, 0.2, 0.26), 0.03, 1), rgb(0x8A5D46))
    model.add(box((3.2, 2.52, FAR + 0.22), (0.34, 0.18, 0.26), 0.05, 2), rgb(0x35C2B0))
    for cx in DOORS:
        for x in (cx - 0.42, cx + 0.42):
            model.add(tube([(x, DECK, 0.35), (x, HIGH, 0.35)], 0.02, 6), rgb(0xF2B84B))
    return model.shade(strength=0.6, reach=0.5, ground=False)


def lamps(name):
    """The light along the carriage's ceiling."""
    model = Model(name)
    for cx in (-3.0, -1.5, 0.0, 1.5, 3.0):
        model.add(box((cx, HIGH - 0.04, 0.1), (0.9, 0.04, 0.2), 0.015, 1), rgb(0xFFF1C8))
    return model


# -------------------------------------------------------------------------------------------
# What it passes
# -------------------------------------------------------------------------------------------

def houses():
    """Each house of the row: x, width, height to the eaves, colour, kind of roof."""
    pick = random.Random(23)
    colours = [0xF2A98A, 0xF6D58E, 0xA8CDEB, 0xF4EBDD, 0xB9DDB8, 0xE99A9A, 0xCDBCEB, 0xF7C99B, 0x9FD3CF]
    x, out = -STEP / 2, []
    wides = [2.1, 1.8, 2.4, 1.7, 2.2, 1.9, 2.3, 1.7, 1.9]
    for k, w in enumerate(wides):
        out.append((x + w / 2, w - 0.08, (3.4, 4.5, 3.0, 4.9, 3.7, 4.3, 3.2, 5.0, 3.9)[k], rgb(colours[k]), k % 3))
        x += w
    return out


def town(name):
    """A row of old houses: walls, roofs, chimneys."""
    model = Model(name)
    pick = random.Random(24)
    for x, w, h, colour, kind in houses():
        d = 1.6
        wall = [[(x + a * w / 2, y, 0) for a in (-1, 0, 1)] for y in (0, h * 0.35, h * 0.7, h)]
        model.add(sheet(wall), lambda p, n, c=colour, h=h: mix(mix(c, rgb(0x8A7A9C), 0.25), c, p[1] / h * 1.6))
        for s in (-1, 1):
            flank = [[(x + s * w / 2, y, z) for z in ((0, -d) if s > 0 else (-d, 0))] for y in (0, h)]
            model.add(sheet(flank), mix(colour, rgb(0x8A7A9C), 0.3))
        tile = mix(rgb(0xD9694E), rgb(0x9A4A3C), pick.random() * 0.7) if kind != 1 else rgb(0x5B6A92)
        if kind == 0:  # a gable to the street
            rise = w * 0.55
            model.add(sheet([[(x - w / 2, h, 0), (x + w / 2, h, 0)], [(x - w / 4, h + rise / 2, 0), (x + w / 4, h + rise / 2, 0)], [(x - 0.01, h + rise, 0), (x + 0.01, h + rise, 0)]]), colour)
            for s in (-1, 1):
                a, b = (x + s * (w / 2 + 0.1), h - 0.1), (x, h + rise + 0.06)
                lie = [[(a[0], a[1], z) for z in (0.12, -d)], [(b[0], b[1], z) for z in (0.12, -d)]]
                model.add(sheet(lie if s > 0 else [list(reversed(r)) for r in lie]), tile)
                model.add(tube([(a[0], a[1], 0.1), (b[0], b[1], 0.1)], 0.06, 4), TRIM)
        elif kind == 1:  # a steep roof with its eaves to the street
            model.add(sheet([[(x + a * (w / 2 + 0.06), y, z) for a in (-1, 0, 1)] for y, z in ((h - 0.06, 0.14), (h + 0.62, -0.2), (h + 0.95, -0.7))]), lambda p, n, c=tile, h=h: mix(c, rgb(0xA9B6DA), (p[1] - h) / 1.6))
            model.add(box((x, h, 0.06), (w + 0.1, 0.1, 0.14)), TRIM, smooth=False)
        else:  # a stepped front
            model.add(box((x, h + 0.1, -0.1), (w + 0.08, 0.2, 0.3)), TRIM, smooth=False)
            model.add(box((x, h + 0.42, -0.1), (w * 0.62, 0.46, 0.2)), colour, smooth=False)
            model.add(box((x, h + 0.7, -0.1), (w * 0.7, 0.1, 0.26)), TRIM, smooth=False)
        cx = x + w * (0.28 if kind else -0.3)
        model.add(box((cx, h + 0.75, -0.6), (0.26, 0.9, 0.26)), rgb(0xB8664F), smooth=False)
        model.add(box((cx, h + 1.22, -0.6), (0.34, 0.08, 0.34)), rgb(0xD9CFC8), smooth=False)
    return model.shade(strength=0.45, reach=0.6)


def panes():
    """Every window of the row: middle and size, and whether somebody is home."""
    pick = random.Random(31)
    for x, w, h, _, kind in houses():
        floors = max(2, round(h / 1.15))
        columns = 2 if w < 2.0 else 3
        for f in range(1, floors):
            y = 0.62 + f * (h - 0.25) / floors
            for c in range(columns):
                yield x + (c - (columns - 1) / 2) * (w - 0.35) / columns, y, 0.32, 0.5, pick.random() > 0.35
        if kind == 0:
            yield x, h + 0.35, 0.3, 0.42, pick.random() > 0.4


def fronts(name):
    """Windows, shutters, doors and shops' awnings on the row's walls."""
    model = Model(name)
    pick = random.Random(41)
    for x, w, h, colour, kind in houses():
        shutter = rgb(pick.choice((0x4F9E8E, 0x5B7FC0, 0xB8664F, 0x7A6BC0)))
        for px, py, pw, ph, _ in panes():
            if abs(px - x) > w / 2:
                continue
            model.add(sheet([[(px + a * (pw / 2 + 0.05), py + b * (ph / 2 + 0.05), 0.02) for a in (-1, 1)] for b in (-1, 1)]), TRIM)
            for s in (-1, 1):
                model.add(sheet([[(px + s * (pw / 2 + 0.115) + a * 0.055, py + b * ph / 2, 0.025) for a in (-1, 1)] for b in (-1, 1)]), shutter)
            model.add(sheet([[(px + a * (pw / 2 + 0.06), py - ph / 2 + b, z) for a in (-1, 1)] for b, z in ((-0.1, 0.12), (-0.04, 0.12))]), rgb(0xE98B6B))
        if kind == 2:  # a shop
            model.add(sheet([[(x + a, y, 0.02) for a in (-w * 0.38, w * 0.38)] for y in (0.3, 1.0)]), rgb(0x3E4A78))
            stripes = 6
            for k in range(stripes):
                a, b = x - w * 0.42 + w * 0.84 * k / stripes, x - w * 0.42 + w * 0.84 * (k + 1) / stripes
                model.add(sheet([[(q, y, z) for q in (a, b)] for y, z in ((1.02, 0.42), (1.3, 0.03))]), TRIM if k % 2 else CORAL)
        else:
            dx = x + (w * 0.22 if kind else -w * 0.18)
            model.add(sheet([[(dx + a, y, 0.02) for a in (-0.24, 0.24)] for y in (0, 1.02)]), TRIM)
            model.add(sheet([[(dx + a, y, 0.03) for a in (-0.18, 0.18)] for y in (0, 0.96)]), shutter)
    return model.shade(strength=0.0, ground=False)


def glass(name, home):
    """The panes themselves; `home`: only those with a light on, and in its colour."""
    model = Model(name)
    for x, y, w, h, light in panes():
        if home and not light:
            continue
        paint = rgb(0xFFD98A) if home else (lambda p, n, y=y, h=h: mix(rgb(0x5C78B4), rgb(0xBFD6F4), (p[1] - y) / h + 0.5))
        for s in (-1, 1):
            model.add(sheet([[(x + s * (w / 4 + 0.008) + a * (w / 4 - 0.012), y + b * h / 2, 0.04) for a in (-1, 1)] for b in (-1, 1)]), paint)
    if home:
        for x, w, _, _, kind in houses():
            if kind == 2:
                model.add(sheet([[(x + a, y, 0.04) for a in (-w * 0.34, w * 0.34)] for y in (0.36, 0.96)]), rgb(0xFFE3A6))
    return model


def mast(name):
    """A mast that carries the wire over the track."""
    model = Model(name)
    model.add(tube([(0, 0, 0), (0, 4.6, 0)], [0.07, 0.045], 6), rgb(0x6A7898))
    model.add(tube([(0, 4.1, 0), (0, 4.25, 1.5)], 0.03, 5), rgb(0x6A7898))
    model.add(tube([(0, 4.5, 0), (0, 4.25, 1.4)], 0.018, 4), rgb(0x6A7898))
    model.add(box((0, 0.1, 0), (0.3, 0.2, 0.3)), rgb(0xB5AFB5), smooth=False)
    return model.shade(strength=0.4, reach=0.3)


def sleepers(name):
    model = Model(name)
    pick = random.Random(2)
    count = 24
    for k in range(count):
        model.add(sheet([[(-STEP / 2 + STEP * (k + 0.5) / count + a, 0.045, z) for a in (-0.13, 0.13)] for z in (1.32, -1.2)]), mix(rgb(0x8A6A5A), rgb(0xA98672), pick.random()))
    return model


def rails(name):
    model = Model(name)
    for z in (-0.72, 0.8):
        model.add(sheet([[(x, y, z + d) for x in (-60, 60)] for y, d in ((0.05, 0.05), (0.15, 0.03), (0.15, -0.03))]), lambda p, n: rgb(0xD5DCEA) if p[1] > 0.1 else rgb(0x5B5F78))
    # The wire above.
    model.add(tube([(-60, HIGH + 1.17, 0), (60, HIGH + 1.17, 0)], 0.012, 3), rgb(0x4A5068))
    return model


def ballast(name):
    model = Model(name)
    model.add(sheet([[(x, y, z) for x in (-60, 0, 60)] for y, z in ((0.0, 1.95), (0.035, 1.5), (0.035, -1.4), (0.0, -1.8))]), lambda p, n: mix(rgb(0xA79C98), rgb(0xC9BFB8), p[1] / 0.035))
    return model


def verge(folder, keep):
    """What grows along the track, before the train."""
    start()
    pick = random.Random(9)
    bed, tuft = flower_bed("Bed", 5, flowers=9, stones=13).build(), grass("Grass", 4).build()
    green = bush("Bush", 3).build()
    for k in range(7):
        place(tuft, f"Grass{k}", -STEP / 2 + STEP * (k + 0.5) / 7 + pick.uniform(-0.6, 0.6), 0, pick.uniform(2.2, 2.8), k * 50, pick.uniform(1.0, 1.5))
    place(bed, "BedA", -4.8, 0, 2.6, 0, 0.9)
    place(green, "BushC", 3.4, 0, 2.6, 80, 0.75)
    place(green, "BushA", -1.4, 0, 2.5, 20, 0.7)
    place(green, "BushB", 7.6, 0, 2.5, 140, 0.8)
    return export("train-verge", folder, keep)


def line(folder, keep):
    """Trees and masts between the track and the town, of few triangles as they are worked out anew in every frame."""
    start()
    big = tree("TreeA", 2.4, [(0.05, 1.7, 0, 0.6), (-0.42, 1.5, 0.1, 0.42), (0.45, 1.45, 0.05, 0.42), (0.1, 2.1, -0.05, 0.4)], 4, triangles=200, trunk=70).build()
    needle = fir("Fir", 2.6, 2, tiers=4, boughs=8).build()
    for k, (x, z, thing, s) in enumerate(((-7.6, -5.2, big, 1.1), (-4.9, -5.8, needle, 1.0), (-2.2, -5.0, big, 0.9), (1.3, -5.6, big, 1.15), (4.0, -5.1, needle, 1.1), (6.6, -5.7, big, 1.0))):
        place(thing, f"Tree{k}", x, 0, z, k * 67, s)
    post = mast("Mast").build()
    for k in range(3):
        place(post, f"Mast{k}", -6.0 + 6.0 * k, 0, -1.7)
    return export("train-line", folder, keep)


TOWN_AT = -8.4


def build(folder, keep=False):
    """The carriage in its layers and what passes by as files in folder: name to path."""
    return {
        "ballast": file("train-ballast", folder, keep, ballast("Ballast")),
        "sleepers": file("train-sleepers", folder, keep, sleepers("Sleepers")),
        "rails": file("train-rails", folder, keep, rails("Rails")),
        "town": file("train-town", folder, keep, (town("Town"), 0, 0, TOWN_AT)),
        "fronts": file("train-fronts", folder, keep, (fronts("Fronts"), 0, 0, TOWN_AT)),
        "glass": file("train-glass", folder, keep, (glass("Glass", False), 0, 0, TOWN_AT)),
        "lit": file("train-lit", folder, keep, (glass("Lit", True), 0, 0, TOWN_AT)),
        "line": line(folder, keep),
        "verge": verge(folder, keep),
        "inside": file("train-inside", folder, keep, inside("Inside")),
        "lamps": file("train-lamps", folder, keep, lamps("CarriageLamps")),
        "shell": file("train-shell", folder, keep, shell("CarriageShell")),
    }
