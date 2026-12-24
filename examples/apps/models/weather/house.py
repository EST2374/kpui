"""The house of the weather's scenes, open in front like a doll's house, and what each of its rooms can use: see README.md."""
from kit import *
from park import bush, flower_bed, grass

FLOOR = 0.2
HALF = 3.24        # from the middle to a side wall
BACK = -1.54       # the back wall
FRONT = 1.68
EAVES = 3.0        # where the roof sits on the walls
RISE = 1.34        # and how much higher it is in the middle

TRIM = rgb(0xFBF8F3)
SNOW = rgb(0xCFD9EA)  # as the app paints it on everything outside
OAK, WALNUT = rgb(0xD39A66), rgb(0x8A5D46)


def wood(light, dark, along=0):
    """
    Wood with its grain along x (0), y (1) or z (2): wide soft streaks. A grain finer than the
    corners are apart would only give each corner a shade of its own, and blotches between them.
    """
    def paint(p, n):
        q = [c * 3.5 for c in p]
        q[along] = p[along] * 0.7
        return mix(light, dark, 0.35 + 0.3 * noise.noise(Vector(q)))
    return paint


def roof_at(x):
    return EAVES + RISE * (1 - abs(x) / HALF)


def house(name):
    pick = random.Random(4)
    model = Model(name)
    # The slab it stands on, and boards of several lengths and shades.
    model.add(box((0, FLOOR / 2 - 0.02, 0.05), (2 * HALF + 0.42, FLOOR, FRONT - BACK + 0.3), 0.04), rgb(0xCFC4BC))
    rows = 10
    for r in range(rows):
        z0 = BACK + (FRONT + 0.1 - BACK) * r / rows
        z1 = BACK + (FRONT + 0.1 - BACK) * (r + 1) / rows - 0.012
        x = -HALF - pick.uniform(0, 1.2)
        while x < HALF:
            length = pick.uniform(1.3, 2.0)
            a, b = max(-HALF, x), min(HALF, x + length - 0.012)
            if b > a:
                tone = mix(rgb(0xDDA873), rgb(0xC68C5E), pick.random())
                steps = 2
                model.add(sheet([[(a + (b - a) * k / steps, FLOOR, z) for k in range(steps + 1)] for z in (z1, z0)]), tone)
            x += length
    model.add(sheet([[(x, FLOOR - 0.006, z) for x in (-HALF, HALF)] for z in (FRONT + 0.1, BACK)]), rgb(0xA87650))
    for s in (-1, 1):
        # The wall's thickness in front, trimmed white, with a foot and a head.
        model.add(box((s * (HALF + 0.09), (EAVES + FLOOR) / 2, FRONT + 0.02), (0.24, EAVES - FLOOR, 0.1), 0.025), TRIM)
        model.add(box((s * (HALF + 0.09), FLOOR + 0.1, FRONT + 0.05), (0.3, 0.2, 0.12), 0.025), TRIM)
        model.add(box((s * (HALF + 0.09), EAVES - 0.12, FRONT + 0.05), (0.32, 0.12, 0.12), 0.025), TRIM)
    model.shade(strength=0.7, reach=0.9, ground=False)
    return model


def paper(name, low, stripe, high, panel):
    """A room's walls inside: paper in soft stripes, growing lighter towards the roof, over the ground of its panelling."""
    model = Model(name)
    # The back wall up to the roof, papered in soft stripes, each lit by itself.
    stripes = 24
    for k in range(stripes):
        x0, x1 = -HALF + 2 * HALF * k / stripes, -HALF + 2 * HALF * (k + 1) / stripes
        tone = 0.0 if k % 2 else 0.6
        ys = [1.12, 1.6, 2.1, 2.6, 3.0]
        rows = [[(x0, y, BACK), (x1, y, BACK)] for y in ys] + [[(x0, roof_at(x0), BACK), (x1, roof_at(x1), BACK)]]
        model.add(sheet(rows), lambda p, n, t=tone: mix(mix(low, stripe, t * 0.55), high, (p[1] - 1.1) / 3))
    for s in (-1, 1):
        grid = [[(s * HALF, y, z) for z in ((FRONT, 0.9, 0.1, -0.7, BACK) if s < 0 else (BACK, -0.7, 0.1, 0.9, FRONT))] for y in (1.12, 1.75, 2.4, EAVES)]
        model.add(sheet(grid), lambda p, n: mix(low, high, (p[1] - 1.1) / 3))
        base = [[(s * HALF, y, z) for z in ((FRONT, 0.6, -0.5, BACK) if s < 0 else (BACK, -0.5, 0.6, FRONT))] for y in (FLOOR, 1.12)]
        model.add(sheet(base), panel)
    # The panelling's ground behind.
    model.add(sheet([[(x * HALF / 4, y, BACK + 0.01) for x in range(-4, 5)] for y in (FLOOR, 0.7, 1.12)]), panel)
    return model.shade(strength=0.7, reach=0.9, ground=False)


def roof(name):
    """Planks and rafters under it, tiles over it, a white board along its front, and the chimney."""
    pick = random.Random(8)
    model = Model(name)
    length = math.hypot(HALF, RISE)
    slope = math.atan2(RISE, HALF)
    over = 0.62  # how far the eaves stand out
    ridge = EAVES + RISE + 0.02
    for s in (-1, 1):
        out = Vector((s * math.cos(slope), -math.sin(slope), 0))
        up = Vector((s * math.sin(slope), math.cos(slope), 0))
        top = Vector((0, ridge, 0))
        run = length + over

        def spot(t, lift, z):
            p = top + out * t + up * lift
            return (p.x, p.y, z)
        def strip(rows, paint):
            """A band along the roof, its face turned to whoever looks from in front and below."""
            band = sheet(rows)
            band.normal_update()
            if sum(f.normal.dot(at(0, -1, 1)) for f in band.faces) < 0:
                bmesh.ops.reverse_faces(band, faces=band.faces[:])
            model.add(band, paint, smooth=False)
        # Its underside, plank by plank. Everything under the roof is cut where the planks end and
        # where the rafters cross them: kpui draws the far triangles first, and one as long as the
        # roof is neither before nor behind a short one.
        planks = 8
        cuts = [run * k / planks for k in range(planks + 1)]
        rafters = (-0.9, 0.1, 1.05)
        for k in range(planks):
            a, b = cuts[k], cuts[k + 1]
            tone = mix(rgb(0xD6A074), rgb(0xC08A60), pick.random())
            strip([[spot(t, 0.0, z) for z in (BACK, *rafters, FRONT + 0.25)] for t in (a, b)], tone)
        beam = mix(WALNUT, rgb(0x6B4636), 0.45)
        for z in rafters:
            # Of a rafter, its underside and the side that looks to the front are seen.
            strip([[spot(t, -0.11, z + d) for t in cuts] for d in (-0.05, 0.05)], beam)
            strip([[spot(t, lift, z + 0.05) for t in cuts] for lift in (-0.11, 0.0)], beam)
        # The wall ends a finger under the planks: a lath closes that, or the sky looks through.
        strip([[spot(length * k / planks, lift, BACK) for k in range(planks + 1)] for lift in (-0.045, 0.0)], beam)
        # What the tiles lie on, and before it the board with a hem of half rounds: rounded at
        # its edges, in as many pieces as there are half rounds.
        n = 17
        along = [(run + 0.02) * k / n for k in range(n + 1)]
        strip([[spot(t, lift, FRONT + 0.26) for t in along] for lift in (0.08, 0.16)], rgb(0x9A4A3C))
        board = sheet([[spot(t, lift, FRONT + d) for t in along] for lift, d in ((-0.05, 0.265), (-0.05, 0.3), (-0.036, 0.315), (0.096, 0.315), (0.11, 0.3), (0.11, 0.265))])
        board.normal_update()
        if sum(f.normal.dot(at(0, 0, 1)) for f in board.faces) < 0:
            bmesh.ops.reverse_faces(board, faces=board.faces[:])
        model.add(board, TRIM, sharp=50)
        for k in range(n):
            t = run * (k + 0.5) / n
            c = spot(t, -0.05, FRONT + 0.3)
            fan = [[c] * 9, [(c[0] + math.cos(slope * -s + math.pi + math.pi * q / 8) * 0.095, c[1] + math.sin(slope * -s + math.pi + math.pi * q / 8) * 0.095, c[2]) for q in range(9)]]
            disc = sheet(list(reversed(fan)))
            bmesh.ops.remove_doubles(disc, verts=disc.verts[:], dist=1e-5)
            model.add(disc, TRIM)
        # Tiles: rounded, each lying over the next, two rows of them from the front.
        n = 15
        for k in range(n):
            t = run * (k + 0.5) / n
            for z in (FRONT + 0.12, FRONT - 0.3):
                c = spot(t, 0.185, z)
                tone = mix(rgb(0xE07A5B), rgb(0xBF5644), pick.random())
                model.add(seen(box(c, (run / n * 1.16, 0.075, 0.42), 0.03, 1, Matrix.Rotation(slope * s + s * 0.13, 4, "Y"))), tone)
    model.add(tube([(0, ridge + 0.24, FRONT + 0.34), (0, ridge + 0.24, BACK)], 0.09, 8), rgb(0xBF5644))
    return model.shade(strength=0.55, reach=0.6, ground=False)


def chimney(name):
    """Courses of bricks, a slab and a pot on it."""
    pick = random.Random(2)
    model = Model(name)
    x, z = 1.75, -0.5
    for row in range(9):
        y = 3.5 + row * 0.105
        for k in range(2 if row % 2 else 3):
            w = 0.21 if row % 2 else (0.1, 0.21, 0.1)[k]
            bx = x + ((k - 0.5) * 0.22 if row % 2 else (-0.165, 0, 0.165)[k])
            if y > roof_at(bx) + 0.45:  # only what shows over the roof: the rest would be drawn through it
                model.add(box((bx, y, z), (w, 0.095, 0.42), 0.012, 1), mix(rgb(0xC06A54), rgb(0x99493F), pick.random()))
    model.add(box((x, 4.26, z), (0.4, 0.38, 0.38)), rgb(0xD8C3B4), smooth=False)
    model.add(box((x, 4.46, z), (0.56, 0.08, 0.54), 0.02, 1), rgb(0xD9CFC8))
    model.add(lathe([(0.12, 0), (0.1, 0.17), (0.13, 0.18), (0.13, 0.22), (0, 0.22)], 10, (x, 4.5, z)), rgb(0xCB6E52), sharp=50)
    return model.shade(strength=0.5, reach=0.3, ground=False)


def panels(name, panel, raised):
    """What lies on a room's walls: raised panels and the rails over and under them."""
    model = Model(name)
    for k in range(9):
        w = 2 * HALF / 9
        model.add(seen(box((-HALF + w * (k + 0.5), 0.71, BACK + 0.015), (w - 0.12, 0.62, 0.04), 0.016, 1)), mix(panel, raised, 0.45), sharp=60)
    model.add(box((0, 1.12, BACK + 0.03), (2 * HALF, 0.05, 0.08), 0.015, 1), TRIM)
    model.add(seen(box((0, FLOOR + 0.07, BACK + 0.03), (2 * HALF, 0.14, 0.05))), TRIM, smooth=False)
    for s in (-1, 1):
        for y, h in ((1.12, 0.05), (FLOOR + 0.06, 0.12)):
            model.add(box((s * (HALF - 0.02), y, 0.05), (0.05, h, FRONT - BACK - 0.1)), TRIM, smooth=False)
    return model


def window(name):
    """The frames of the window and of the round one under the roof."""
    model = Model(name)
    x, y = 1.9, 1.72
    for dx, dy, w, h in ((-0.71, 0, 0.13, 1.36), (0.71, 0, 0.13, 1.36), (0, 0.62, 1.55, 0.13), (0, -0.62, 1.55, 0.13)):
        model.add(box((x + dx, y + dy, BACK + 0.04), (w, h, 0.09), 0.02, 1), TRIM)
    model.add(box((x, y, BACK + 0.05), (0.05, 1.16, 0.04)), TRIM, smooth=False)
    model.add(box((x, y + 0.08, BACK + 0.05), (1.32, 0.05, 0.04)), TRIM, smooth=False)
    # The pane of the round window under the roof; its frame is one of the `walls`.
    pane = sheet([[(math.cos(a) * r, 3.52 + math.sin(a) * r, BACK + 0.02) for a in (k * math.pi / 12 for k in range(25))] for r in (0.25, 0.001)])
    model.add(pane, lambda p, n: mix(rgb(0x8FB4DC), rgb(0x5F86BE), (p[1] - 3.3) / 0.5))
    return model.shade(strength=0.5, reach=0.2, ground=False)


def frame(model, cx, cy, w, h, colour, card=None):
    """A picture's frame on the back wall, on a card if there is one."""
    for dx, dy, bw, bh in ((-w / 2, 0, 0.05, h + 0.09), (w / 2, 0, 0.05, h + 0.09), (0, -h / 2, w, 0.05), (0, h / 2, w, 0.05)):
        model.add(box((cx + dx, cy + dy, BACK + 0.03), (bw, bh, 0.05), 0.012, 1), colour)
    if card:
        model.add(sheet([[(cx + dx * w / 2, cy + dy * h / 2, BACK + 0.02) for dx in (-1, 1)] for dy in (-1, 1)]), card)


def clock(model, x, y, rim):
    """A wall clock's face; `hands` go over it."""
    face = lathe([(0, 0), (0.17, 0), (0.17, 0.03), (0.145, 0.045), (0.14, 0.03), (0, 0.03)], 20)
    bmesh.ops.transform(face, matrix=Matrix.Translation(at(x, y, BACK)) @ Matrix.Rotation(math.radians(90), 4, "X"), verts=face.verts)
    model.add(face, lambda p, n: TRIM if math.hypot(p[0] - x, p[1] - y) < 0.143 else rim, sharp=40)


def hands_of(model, x, y, hour, minute):
    for turn, length, thick in ((minute / 60, 0.1, 0.008), (hour / 12, 0.075, 0.01)):
        a = 2 * math.pi * turn
        model.add(tube([(x, y, BACK + 0.05), (x + math.sin(a) * length, y + math.cos(a) * length, BACK + 0.05)], thick, 4), rgb(0x3A3450))


def rug(model, x, z, wide, deep, rings):
    """An oval rug; `rings`: how far out each colour goes, from its middle."""
    def paint(p, n):
        r = math.hypot((p[0] - x) / wide, (p[2] - z) / deep)
        for edge, c in rings:
            if r < edge:
                return rgb(c)
        return rgb(rings[-1][1])
    cuts = [0.001] + [q for edge, _ in rings[:-1] for q in (edge - 0.01, edge + 0.01)] + [1.0]
    disc = sheet([[(x + math.cos(a) * r * wide, FLOOR + 0.012, z - math.sin(a) * r * deep) for a in (2 * math.pi * k / 32 for k in range(33))] for r in cuts])
    bmesh.ops.reverse_faces(disc, faces=disc.faces[:])
    model.add(disc, paint)


def sill(name):
    """The window's sill with two pots, the round window's bars, and what the lamp and the small lights hang from."""
    model = Model(name)
    # The window's sill with two pots.
    x, y = 1.9, 1.72
    model.add(box((x, y - 0.72, BACK + 0.12), (1.8, 0.06, 0.26), 0.02, 1), TRIM)
    for dx, pot, green in ((-0.42, 0xE98B6B, 0x5DB57A), (0.4, 0x6FA8D8, 0x8ACB7E)):
        model.add(lathe([(0, 0), (0.06, 0), (0.08, 0.12), (0.09, 0.13), (0.0, 0.13)], 10, (x + dx, y - 0.69, BACK + 0.15)), rgb(pot), sharp=50)
        for k in range(6):
            a = k * 1.05
            root = (x + dx, y - 0.57, BACK + 0.15)
            model.add(leaf(root, (root[0] + math.cos(a) * 0.12, root[1] + 0.17, root[2] + math.sin(a) * 0.07), 0.035, 0.02, steps=2), rgb(green))
    model.add(tube([(math.cos(a) * 0.26, 3.52 + math.sin(a) * 0.26, BACK + 0.03) for a in (k * math.pi / 12 for k in range(25))], 0.04, 6, capped=False), TRIM)
    model.add(seen(box((0, 3.52, BACK + 0.04), (0.46, 0.03, 0.03))), TRIM, smooth=False)
    model.add(seen(box((0, 3.52, BACK + 0.04), (0.03, 0.46, 0.03))), TRIM, smooth=False)
    hang(model)
    return model.shade(strength=0.6, reach=0.25, ground=False)


def curtains(name, dark, light):
    """Long curtains, gathered and tied back, on their rod."""
    model = Model(name)
    x = 1.9
    for s in (-1, 1):
        rows = []
        for r in range(8):
            t = r / 7
            yy = 2.62 - 1.75 * t
            tie = math.exp(-((t - 0.66) / 0.2) ** 2)
            wide = 0.5 - 0.27 * tie + 0.1 * t * (1 - tie)
            outer = x + s * 1.12
            row = []
            for c in range(11):
                u = c / 10
                row.append((outer - s * u * wide, yy, BACK + 0.13 + 0.045 * math.sin(u * 5 * math.pi) * (1 - 0.5 * tie)))
            rows.append(row)
        cloth_ = sheet(rows if s < 0 else [list(reversed(row)) for row in rows])
        bmesh.ops.reverse_faces(cloth_, faces=cloth_.faces[:])
        model.add(cloth_, lambda p, n: mix(dark, light, ease((p[2] - BACK - 0.085) / 0.09)))
        model.add(tube([(x + s * 1.14, 1.47, BACK + 0.1), (x + s * 1.0, 1.44, BACK + 0.2), (x + s * 0.86, 1.47, BACK + 0.13)], 0.022, 5), rgb(0xF2B84B))
        model.add(ball((x + s * 1.24, 2.66, BACK + 0.14), 0.045, 1), WALNUT)
    model.add(tube([(x - 1.22, 2.66, BACK + 0.14), (x + 1.22, 2.66, BACK + 0.14)], 0.022, 6), WALNUT)
    return model.shade(strength=0.6, reach=0.25, ground=False)


LAMP = (-1.4, 2.3, 0.3)


def hang(model):
    x, y, z = LAMP
    model.add(tube([(x, y + 0.2, z), (x, roof_at(x) - 0.02, z)], 0.012, 4), rgb(0x343A52))
    model.add(lathe([(0.0, 0.2), (0.05, 0.2), (0.04, 0.29), (0, 0.29)], 8, LAMP), rgb(0xF2B84B))
    # The wire of the lights, from one end of the back wall to the other in five bows.
    model.add(tube([(p[0], p[1] + 0.03, p[2]) for p in string(40)], 0.006, 3, capped=False), rgb(0x4A5068))


def string(steps):
    out = []
    for k in range(steps + 1):
        t = k / steps
        bow = abs(math.sin(math.pi * 5 * t)) * 0.16
        out.append((-HALF + 0.1 + (2 * HALF - 0.2) * t, 2.95 - bow, BACK + 0.09))
    return out


def lights(name):
    """What shines at night: the lamp's shade and the small lights."""
    model = Model(name)
    x, y, z = LAMP
    model.add(lathe([(0, 0.02), (0.25, 0), (0.29, 0.015), (0.2, 0.15), (0.06, 0.22), (0, 0.22)], 16, LAMP), lambda p, n: mix(rgb(0xFFF0BF), rgb(0xFFC875), (p[1] - y) / 0.2))
    for k, p in enumerate(string(20)):
        if 0 < k < 20:
            model.add(ball(p, (0.032, 0.042, 0.032), 1), rgb((0xFFE3A0, 0xFFC9A0, 0xFFF1C9)[k % 3]))
    return model


def garden(name):
    pick = random.Random(6)
    model = Model(name)
    for x, z, w in ((0.35, 2.2, 0.32), (0.12, 2.75, 0.36), (0.5, 3.35, 0.4)):
        model.add(cut_down(lathe([(0, 0.0), (w, 0), (w, 0.03), (w * 0.92, 0.045), (0, 0.045)], 11, (x, 0, z)), 60), mix(rgb(0xD9D3CB), rgb(0xB5AFB5), pick.random()), sharp=50)
    return model


def file(name, folder, keep, *parts):
    """A file of parts, each a Model or one with its place: (model, x, y, z, turn, scale)."""
    start()
    for part in parts:
        part, *where = part if isinstance(part, tuple) else (part,)
        place(part.build(), part.name, *where)
    return export(name, folder, keep)


def outside(folder, keep):
    """Beds of flowers, tufts of grass, stepping stones and bushes around the house."""
    start()
    bed, tuft = flower_bed("Bed", 5).build(), grass("Grass", 4).build()
    place(bed, "Bed0", -1.9, 0, 2.3, 3, 0.95)
    place(bed, "Bed1", 2.35, 0, 2.3, 180, 0.95)
    for k, gx in enumerate((-3.3, -0.6, 0.95, 3.5, -4.6, 4.7)):
        place(tuft, f"Grass{k}", gx, 0, 2.0 + 0.3 * math.sin(k * 5), k * 50, 1.1)
    place(garden("Stones").build(), "Stones")
    green, blooming = bush("Bush", 3).build(), bush("BushBloom", 8, [0xF7A1C4, 0xFFFFFF, 0xF2736B]).build()
    for k, (bx, bz, s, turn) in enumerate(((-3.95, 1.5, 1.5, 10), (3.98, 1.35, 1.6, -14), (-4.5, 0.6, 1.4, 60), (4.6, 0.4, 1.3, 30))):
        place(blooming if k < 2 else green, f"Bush{k}", bx, 0, bz, turn, s)
    return export("house-garden", folder, keep)


def snow(name):
    """What lies on the roof's front edge and on the chimney when it snows, in soft heaps."""
    pick = random.Random(12)
    model = Model(name)
    slope = math.atan2(RISE, HALF)
    run = math.hypot(HALF, RISE) + 0.6
    heaps = []
    for s in (-1, 1):
        count = 13
        for k in range(count + 1):
            t = run * k / count
            thick = 0.05 if k == count else pick.uniform(0.095, 0.15)
            x, y = s * math.cos(slope) * t, EAVES + RISE + 0.02 - math.sin(slope) * t + 0.17
            heaps.append(ball((x, y, FRONT + 0.16), (0.27, thick, 0.2), 2))
    model.add(melt(heaps, 0.035, 620, smooth=5), SNOW)
    model.add(cut_down(ball((1.75, 4.5, -0.5), (0.29, 0.085, 0.28), 3), 90), SNOW)
    return model.shade(strength=0.35, reach=0.25, ground=False)


def build(folder, keep=False):
    """What every room has, as files in folder: name to path."""
    return {
        "house": file("house", folder, keep, house("House"), roof("Roof"), chimney("Chimney")),
        "window": file("house-window", folder, keep, window("Window")),
        "sill": file("house-sill", folder, keep, sill("Sill")),
        "lights": file("house-lights", folder, keep, lights("Lights")),
        "garden": outside(folder, keep),
        "snow": file("house-snow", folder, keep, snow("Snow")),
    }
