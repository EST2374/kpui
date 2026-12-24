"""The weather's room in the evening and who is in it: see README.md."""
from house import *
from person import *


PAPER = rgb(0xE2C3A0), rgb(0xD9AE88), rgb(0xEBD8BE)
PANEL, PANEL_LIGHT = rgb(0x7FB5A0), rgb(0xB4DBC8)


def frames(name):
    """Panelling, two pictures' frames and the clock. Under `wall`."""
    model = panels(name, PANEL, PANEL_LIGHT)
    frame(model, -1.0, 1.95, 0.86, 0.56, WALNUT)
    frame(model, -0.28, 2.1, 0.24, 0.3, rgb(0xF2B84B), rgb(0xE8F1EA))
    clock(model, 0.35, 2.5, rgb(0xF2B84B))
    return model.shade(strength=0.5, reach=0.2, ground=False)


def wall(name):
    """The rug, the pictures and the clock's hands."""
    model = Model(name)
    rug(model, 0.35, 0.5, 1.5, 0.72, ((0.2, 0xF6E3C5), (0.42, 0xE98B6B), (0.56, 0xF6E3C5), (0.82, 0x3F8F8C), (0.9, 0xF2B84B), (1.0, 0xF6E3C5)))
    # In the frames a sunset behind hills and a leaf.
    def view(p, n):
        u, v = (p[0] + 1.43) / 0.86, (p[1] - 1.67) / 0.56
        for low, high, middle, wide, c in ((0, 0.24, 0.45, 0.8, 0x3E4478), (0, 0.42, 0.72, 0.33, 0x5F5590), (0, 0.6, 0.3, 0.33, 0x8E6FA8)):
            if v < high * max(0.0, math.cos((u - middle) / wide * math.pi / 2)):
                return rgb(c)
        if math.hypot((u - 0.6) * 0.86, (v - 0.64) * 0.56) < 0.075:
            return rgb(0xFFF1C4)
        return mix(rgb(0xF9C27A), rgb(0xE9786B), v)
    model.add(sheet([[(-1.41 + 0.82 * i / 14, 1.69 + 0.52 * j / 9, BACK + 0.03) for i in range(15)] for j in range(10)]), view)
    for k in range(5):
        a = math.radians(30 + k * 30)
        model.add(leaf((-0.28, 2.0, BACK + 0.07), (-0.28 + math.cos(a) * 0.09, 2.02 + math.sin(a) * 0.18, BACK + 0.075), 0.02, steps=2, fold=0), rgb(0x3F8F6C))
    hands_of(model, 0.35, 2.5, 3.8, 0)
    return model.shade(strength=0.6, reach=0.25, ground=False)


def bookcase(name):
    pick = random.Random(21)
    model = Model(name)
    grain = wood(rgb(0xE3B283), rgb(0xBF8558), 1)
    w, h, d = 0.92, 2.05, 0.34
    for s in (-1, 1):
        model.add(box((s * w / 2, h / 2, 0), (0.05, h, d), 0.012, 1), grain)
    model.add(box((0, h / 2, -d / 2 + 0.01), (w, h, 0.02)), rgb(0xB57B54), smooth=False)
    model.add(box((0, h + 0.01, 0), (w + 0.13, 0.06, d + 0.05), 0.02, 1), grain)
    model.add(box((0, 0.05, 0.0), (w, 0.1, d - 0.03)), rgb(0xA96F4B), smooth=False)
    colours = [0xD9574F, 0x3F7CC4, 0xF0B440, 0x4FA37A, 0x8A62C9, 0xF1E6D4, 0xE07B39, 0x2F6E78, 0xF2A0A8]
    levels = 5
    for k in range(levels):
        y = 0.1 + k * (h - 0.12) / levels
        model.add(box((0, y, 0), (w - 0.04, 0.035, d - 0.01), 0.008, 1), grain)
        x = -w / 2 + 0.04
        stop = w / 2 - (0.06 if k in (1, 3) else 0.3)
        if k == 2:
            x += 0.24
            stop = w / 2 - 0.05
        last = None
        while x < stop:
            wide, tall = pick.uniform(0.035, 0.07), pick.uniform(0.21, 0.315)
            c = pick.choice([c for c in colours if c != last])
            last = c
            lean = 9 if pick.random() > 0.88 else 0
            if lean:
                x += 0.025
            bk = box((x + wide / 2, y + 0.018 + tall / 2, 0.015 + pick.uniform(-0.01, 0.02)), (wide, tall, 0.23), turn=Matrix.Rotation(math.radians(-lean), 4, "Y"))
            band = y + 0.018 + tall * pick.choice((0.75, 0.2))
            model.add(seen(bk), rgb(c), smooth=False)
            model.add(sheet([[(x + 0.004 + dx, band + dy, 0.153) for dx in (0, wide - 0.008)] for dy in (0, 0.022)]) if not lean else bmesh.new(), rgb(0xFFF0C9))
            x += wide + (0.03 if lean else 0.004)
    # A pot with a trailing plant, a globe, a box, a vase.
    def shelf(k):
        return 0.1 + k * (h - 0.12) / levels + 0.018
    model.add(ball((0.31, shelf(0) + 0.15, 0.02), 0.1, 2), lambda p, n: rgb(0x6CC08B) if noise.noise(Vector(p) * 13) > 0.08 else rgb(0x5AA3DA))
    model.add(lathe([(0, 0), (0.07, 0), (0.02, 0.03), (0.02, 0.05), (0, 0.05)], 10, (0.31, shelf(0), 0.02)), WALNUT)
    model.add(lathe([(0, 0), (0.06, 0), (0.085, 0.08), (0.05, 0.17), (0.035, 0.22), (0.045, 0.235), (0, 0.235)], 12, (-0.29, shelf(2), 0.02)), rgb(0xF2B84B))
    model.add(box((0.31, shelf(4) + 0.08, 0.02), (0.2, 0.16, 0.2), 0.02, 1), rgb(0xEFA9A0))
    model.add(lathe([(0, 0), (0.09, 0), (0.12, 0.17), (0, 0.17)], 10, (-0.2, h + 0.04, 0)), rgb(0x6FA8D8), sharp=50)
    for k in range(9):
        a = k * 0.7
        root = (-0.2, h + 0.2, 0)
        model.add(leaf(root, (-0.2 + math.cos(a) * 0.25, h + 0.2 + (0.12 if k % 2 else -0.08), 0.06 + math.sin(a) * 0.14), 0.045, 0.09, steps=3), rgb(0x6CC08B) if k % 2 else rgb(0x3F9A72))
    return model.shade(strength=0.75, reach=0.3)


def armchair(name):
    """A wing chair with rolled arms, its cushions, a throw over one arm, and a pouf before it."""
    model = Model(name)
    def velvet(p, n):
        return mix(rgb(0x1F7F80), rgb(0x57BDB3), 0.3 + 0.4 * max(0.0, n[1]) + 0.25 * max(0.0, n[2]) + 0.05 * noise.noise(Vector(p) * 3))
    lean = Matrix.Rotation(math.radians(-10), 4, "X")
    parts = [box((0, 0.27, 0.0), (0.84, 0.24, 0.8), 0.07, 3), box((0, 0.74, -0.33), (0.72, 0.86, 0.17), 0.08, 3, lean),
             ball((0, 1.14, -0.41), (0.33, 0.1, 0.09), 3)]
    for s in (-1, 1):
        parts.append(box((s * 0.4, 0.42, 0.03), (0.14, 0.34, 0.76), 0.06, 3))
        parts.append(tube([(s * 0.42, 0.62, -0.32), (s * 0.42, 0.62, 0.1), (s * 0.42, 0.61, 0.42)], [0.1, 0.1, 0.095], 12))
        parts.append(tube([(s * 0.36, 0.66, -0.26), (s * 0.37, 0.88, -0.29), (s * 0.34, 1.08, -0.36)], [0.09, 0.085, 0.06], 10))
    # Not what the seat's cushion and the throw lie on.
    under_cushion = lambda p: abs(p[0]) < 0.29 and -0.27 < p[2] < 0.39 and 0.3 < p[1] < 0.5
    under_throw = lambda p: 0.069 < p[2] < 0.351 and (p[0] < -0.26 and p[1] > 0.6 or p[0] < -0.45 and p[1] > 0.39)
    frame = melt(parts, 0.025, 900, smooth=4)
    for z in (0.07, 0.35):
        sliced(frame, "z", z, lambda p: p[0] < -0.2 and p[1] > 0.3)
    model.add(without(frame, lambda p: under_cushion(p) or under_throw(p)), velvet)
    model.add(cut_down(box((0, 0.44, 0.06), (0.62, 0.16, 0.7), 0.07, 3), 200), lambda p, n: mix(velvet(p, n), rgb(0x8ADBCB), 0.22))
    for s in (-1, 1):
        for z in (-0.32, 0.32):
            model.add(tube([(s * 0.33, 0.17, z), (s * 0.37, 0.0, z * 1.08)], [0.035, 0.018], 6), WALNUT)
        # Where the arm's cloth is gathered.
        model.add(ball((s * 0.42, 0.61, 0.515), (0.035, 0.035, 0.012), 1), rgb(0xF2B84B))
    # A knitted throw over the arm on the right of who sits there.
    # Each stripe is a band of its own: a colour changes between corners, not at them.
    for stripe in range(5):
        rows = []
        for r in range(9):
            t = r / 8
            a = math.pi * (0.02 + 0.96 * t)
            rows.append([(-0.42 - math.cos(a) * 0.155, 0.635 + math.sin(a) * 0.15 - 0.28 * max(0.0, (0.16 - t) / 0.16), 0.06 + 0.06 * (stripe + c)) for c in (0, 1)])
        model.add(sheet(rows), rgb(0xFFF3DD) if stripe % 2 else rgb(0xF08F6A))
    model.shade(strength=0.7, reach=0.35)
    return model


def pouf(name):
    model = Model(name)
    rows = []
    for radius, y in ((0.001, 0.385), (0.12, 0.385), (0.22, 0.365), (0.285, 0.3), (0.305, 0.2), (0.29, 0.1), (0.24, 0.025), (0.2, 0.0)):
        rows.append([(math.cos(a) * radius, y, math.sin(a) * radius) for a in (2 * math.pi * k / 20 for k in range(21))])
    top = sheet(rows)
    bmesh.ops.remove_doubles(top, verts=top.verts[:], dist=2e-3)
    bmesh.ops.recalc_face_normals(top, faces=top.faces[:])
    model.add(top, lambda p, n: mix(rgb(0xD98E2F), rgb(0xFFD27A), 0.25 + 0.55 * max(0.0, n[1])))
    return model.shade(strength=0.6, reach=0.3)


def side_table(name):
    model = Model(name)
    model.add(lathe([(0, 0.55), (0.25, 0.55), (0.265, 0.565), (0.265, 0.585), (0.25, 0.6), (0, 0.6)], 18), wood(rgb(0xE3B283), rgb(0xBF8558)), sharp=40)
    for k in range(3):
        a = k * 2 * math.pi / 3 + 0.5
        model.add(tube([(math.cos(a) * 0.07, 0.56, math.sin(a) * 0.07), (math.cos(a) * 0.2, 0, math.sin(a) * 0.2)], [0.022, 0.014], 6), WALNUT)
    # A mug, a plate of biscuits, two books.
    model.add(lathe([(0, 0), (0.05, 0), (0.055, 0.02), (0.055, 0.11), (0.045, 0.11), (0.045, 0.09), (0, 0.09)], 12, (0.11, 0.6, 0.08)), lambda p, n: rgb(0x7A4A32) if math.hypot(p[0] - 0.11, p[2] - 0.08) < 0.04 and p[1] > 0.65 else rgb(0xF08F6A), sharp=50)
    model.add(tube([(0.16, 0.69, 0.08), (0.195, 0.685, 0.08), (0.195, 0.64, 0.08), (0.16, 0.63, 0.08)], 0.01, 5), rgb(0xF08F6A))
    for k, c in enumerate((0x8A62C9, 0x3F7CC4)):
        model.add(box((-0.09, 0.62 + k * 0.042, -0.03), (0.2, 0.04, 0.27), 0.008, 1, Matrix.Rotation(math.radians(12 + 25 * k), 4, "Z")), rgb(c))
    return model.shade(strength=0.6, reach=0.25)


def big_plant(name):
    """A tall plant with broad leaves in a basket."""
    pick = random.Random(9)
    model = Model(name)
    # A woven basket: lighter towards its rim, and darker bands round it at the heights of its corners.
    weave = lambda p, n: mix(rgb(0xC6935E), rgb(0xECC893), ease(p[1] / 0.36) * (0.55 if 0.1 < p[1] < 0.14 or 0.24 < p[1] < 0.28 else 1.0))
    model.add(lathe([(0, 0), (0.17, 0), (0.22, 0.12), (0.225, 0.26), (0.19, 0.36), (0.2, 0.38), (0.17, 0.38), (0.16, 0.33), (0, 0.33)], 16), weave, sharp=60)
    for k in range(13):
        a = k * 2.4
        high = 0.55 + 0.75 * (k / 12) + pick.uniform(-0.05, 0.05)
        far = 0.42 - 0.2 * k / 12
        knee = (math.cos(a) * far * 0.45, high, math.sin(a) * far * 0.45)
        model.add(tube([(0, 0.32, 0), (knee[0] * 0.5, 0.32 + (high - 0.32) * 0.65, knee[2] * 0.5), knee], [0.016, 0.012, 0.007], 4, capped=False), rgb(0x3F8F5C))
        tip = (math.cos(a) * (far * 0.45 + 0.34), high - 0.02 + pick.uniform(-0.08, 0.1), math.sin(a) * (far * 0.45 + 0.34))
        tone = mix(rgb(0x2F8562), rgb(0x5FB078), pick.random())
        model.add(leaf(knee, tip, 0.105, 0.09, 0.3, steps=4), lambda p, n, c=tone: mix(c, rgb(0xA9DD9A), 0.3 * max(0.0, n[1])))
    return model.shade(strength=0.6, reach=0.4)


def yarn(name):
    """A basket of wool beside the chair."""
    model = Model(name)
    model.add(lathe([(0, 0), (0.15, 0), (0.19, 0.17), (0.2, 0.19), (0.17, 0.19), (0.16, 0.12), (0, 0.12)], 14), rgb(0xD9AC74), sharp=60)
    for x, y, z, r, c in ((-0.06, 0.19, 0.03, 0.09, 0xF08F6A), (0.07, 0.18, 0.05, 0.08, 0x8A62C9), (0.0, 0.19, -0.07, 0.085, 0xFFF3DD)):
        model.add(ball((x, y, z), r, 2), lambda p, n, c=rgb(c): mix(c, (1, 1, 1), 0.18 + 0.18 * math.sin(p[1] * 160 + p[0] * 120)))
    return model.shade(strength=0.6, reach=0.2)


def cat():
    """Asleep, curled up; it breathes."""
    body = Body("Cat", [("Floor", None, (0, 0, 0), (0, 0.1, 0)), ("Back", "Floor", (0, 0.06, 0), (0, 0.26, 0)), ("CatHead", "Floor", (0.24, 0.12, 0.1), (0.3, 0.2, 0.14))])
    model = Model("CatBody")
    def fur(p, n):
        x, y, z = p
        # Soft stripes: a hard one would be torn between the corners it falls between.
        stripe = math.sin(math.atan2(z, x) * 7 + y * 5)
        c = mix(rgb(0xEFA35C), rgb(0xC9713A), 0.6 * ease((stripe + 0.1) / 0.9) * ease((y - 0.1) / 0.06))
        return mix(c, rgb(0xFFF0DC), ease((0.075 - y) / 0.06))
    ring = [(math.cos(a) * 0.21, 0.13, math.sin(a) * 0.15) for a in (math.radians(d) for d in (40, 80, 130, 180, 230, 280, 330, 365))]
    parts = [tube(ring, [0.07, 0.1, 0.13, 0.145, 0.14, 0.125, 0.1, 0.06], 12), ball((-0.03, 0.12, 0), (0.17, 0.1, 0.13), 3)]
    model.add(melt(parts, 0.016, 420, smooth=4), fur, weights=lambda p: {"Back": ease((p[1] - 0.02) / 0.1) + 1e-3, "Floor": 1 - ease((p[1] - 0.02) / 0.1) + 1e-3})
    skull = [ball((0.27, 0.13, 0.12), (0.1, 0.08, 0.085), 3), ball((0.31, 0.105, 0.185), (0.045, 0.035, 0.035), 2)]
    for s, (x, z) in ((-1, (0.21, 0.13)), (1, (0.325, 0.085))):
        skull.append(tube([(x, 0.18, z), (x + 0.008 * s, 0.245, z)], [0.038, 0.006], 6))
    on = only("CatHead")
    model.add(melt(skull, 0.011, 330, smooth=2), lambda p, n: mix(rgb(0xEFA35C), rgb(0xFFF0DC), ease((p[2] - 0.17) / 0.03)) if p[1] < 0.19 else rgb(0xDF8C4B), weights=on)
    model.add(ball((0.325, 0.118, 0.217), (0.01, 0.008, 0.007), 1), rgb(0xE07A78), weights=on)
    for x, z in ((0.262, 0.2), (0.338, 0.165)):
        model.add(tube([(x - 0.016, 0.142, z - 0.001), (x, 0.134, z + 0.006), (x + 0.016, 0.142, z - 0.006)], 0.004, 3), rgb(0x5A3324), weights=on)
    # The tail around it, over the paws.
    model.add(tube([(-0.27, 0.07, 0.04), (-0.18, 0.055, 0.15), (-0.04, 0.05, 0.215), (0.1, 0.048, 0.235), (0.2, 0.046, 0.25)], [0.04, 0.045, 0.043, 0.04, 0.016], 8), lambda p, n: rgb(0xFFF0DC) if p[0] > 0.12 else rgb(0xE08E4C), weights=only("Floor"))
    model.shade(strength=0.6, reach=0.14)
    body.wear(model)

    def breathe(t):
        deep = 0.5 - 0.5 * math.cos(2 * math.pi * t)
        body.rig.pose.bones["Back"].scale = (1 + 0.03 * deep, 1 + 0.1 * deep, 1 + 0.03 * deep)
        body.move("CatHead", 0, 0.004 * deep, 0)
        body.turn("CatHead", ("x", -2 * deep))
    body.action("Breathe", 84, breathe, step=6, keys=("rotation_quaternion", "location", "scale"))
    return body


PAGE_W, PAGE_H = 0.17, 0.24


def reader(who):
    """
    She sits deep in the chair with her feet on the pouf, a book on her lap: she breathes, her
    eyes follow the lines, and every eight seconds she turns a page.
    """
    # The book lies open on a slope towards her face: its spine from near to far, from its middle.
    spine = Vector((0.0, 0.82, 0.3))
    tilt = math.radians(48)
    far = Vector((0, math.sin(tilt), math.cos(tilt)))      # up the page
    face = Vector((0, math.cos(tilt), -math.sin(tilt)))     # out of the page, to her
    body = Body("Reader", BONES + [("Book", None, tuple(spine), tuple(spine + face * 0.1)), ("Page", None, tuple(spine - far * 0.1), tuple(spine + far * 0.1))])
    model = Model("ReaderBody")
    jumper(model, who, body, cloth(*who.home), loose=0.012)
    collar(model, who.home[0])
    trousers(model, who, body, cloth(*who.home_legs), loose=0.01)
    for s, n in ((1, "L"), (-1, "R")):
        x = s * 0.085
        model.add(melt([ball((x, 0.066, 0.0), (0.045, 0.055, 0.055), 3), ball((x, 0.046, 0.085), (0.047, 0.036, 0.075), 3), ball((x, 0.045, 0.03), (0.042, 0.04, 0.09), 3), tube([(x, 0.07, -0.005), (x, 0.16, -0.004)], 0.046, 10)],
                       0.012, 170, smooth=2), lambda p, n: rgb(0xF2B84B) if p[2] > 0.11 or p[1] > 0.135 else rgb(0xFFF3DD), weights=only("Foot." + n), cuts=(("z", 0.11), ("y", 0.135)))
    hands(model, who)
    head(model, who)
    if who.style == "long":
        bun(model, who)
    if who.glasses != "never":
        glasses(model, who)

    def flat(u, v, lift):
        p = spine + Vector((u, 0, 0)) + far * v + face * lift
        return tuple(p)
    book = only("Book")
    for s in (-1, 1):
        # A cover, and the pages on it, thick at the spine and falling to the edge.
        cover = sheet([[flat(s * (PAGE_W + 0.012) * i, v, 0.006 + 0.045 * i) for i in (0, 1)] for v in (-PAGE_H / 2 - 0.01, PAGE_H / 2 + 0.01)])
        block = sheet([[flat(s * PAGE_W * i / 4, v, 0.014 + 0.05 * (i / 4) + 0.022 * math.sin(math.pi * i / 4) ** 0.7) for i in range(5)] for v in (-PAGE_H / 2, 0, PAGE_H / 2)])
        for part, colour in ((cover, rgb(0x2F6E9E)), (block, None)):
            back = part.copy()
            bmesh.ops.reverse_faces(back, faces=back.faces[:])
            if colour is None:
                paper = lambda p, n: rgb(0xFFFAEF)
                model.add(part, paper, weights=book)
                back.free()  # the cover is behind it
            else:
                model.add(part, colour, weights=book)
                model.add(back, colour, weights=book)
    lines = 6
    for s in (-1, 1):
        for k in range(lines):
            v = PAGE_H * (0.36 - 0.72 * k / (lines - 1))
            wide = 0.8 if k < lines - 1 else 0.5
            strip = sheet([[flat(s * PAGE_W * i, v + dv, 0.014 + 0.05 * i + 0.022 * math.sin(math.pi * i) ** 0.7 + 0.004) for i in ((0.14, 0.5, wide + 0.06) if s > 0 else (wide + 0.06, 0.5, 0.14))] for dv in (-0.005, 0.005)])
            bmesh.ops.reverse_faces(strip, faces=strip.faces[:])
            strip.normal_update()
            if sum(f.normal.dot(at(*face)) for f in strip.faces) < 0:
                bmesh.ops.reverse_faces(strip, faces=strip.faces[:])
            model.add(strip, rgb(0xB9B2BE), weights=book)
    # The page that turns: at rest it lies on the right half, from her side the left one.
    page = sheet([[flat(PAGE_W * i / 3, v, 0.02 + 0.05 * i / 3 + 0.022 * math.sin(math.pi * i / 3) ** 0.7) for i in range(4)] for v in (-PAGE_H / 2 + 0.004, PAGE_H / 2 - 0.004)])
    back = page.copy()
    bmesh.ops.reverse_faces(back, faces=back.faces[:])
    model.add(page, rgb(0xFFFAEF), weights=only("Page"))
    model.add(back, rgb(0xFFFAEF), weights=only("Page"))
    model.shade(strength=0.6, reach=0.16, ground=False)
    body.wear(model)

    axis = far

    def read(t):
        seconds = 8 * t
        breath = math.sin(2 * math.pi * t * 2)
        turning = ease((seconds - 6.3) / 1.0)
        reaching = ease((seconds - 5.6) / 0.6) * (1 - ease((seconds - 7.35) / 0.6))
        body.move("Hips", 0, -0.35, -0.08)
        body.turn("Hips", ("x", 17))
        body.turn("Spine", ("x", 3 + 0.6 * breath))
        body.turn("Chest", ("x", -9 + 1.2 * breath))
        # Down one page and down the other, a line at a time.
        side = -1 if seconds < 3 else 1
        body.turn("Head", ("x", -24 - 5 * ((seconds % 3) / 3 if seconds < 6 else 1 - ease((seconds - 6) / 2))),
                  ("y", side * 5 * (ease(seconds / 0.4) if seconds < 3 else ease((seconds - 3) / 0.4) * 2 - 1) if seconds < 6 else 5 - 10 * ease((seconds - 6.2) / 1.2)))
        for s, n in ((1, "L"), (-1, "R")):
            body.reach("UpperLeg." + n, "LowerLeg." + n, (s * 0.07, 0.45, 0.84), (s * 0.13, 1.6, 0.5))
            body.turn_to("Foot." + n, (s * 0.02, 1.0, 0.28))
        # The hands at the book's lower edges; the left one fetches the page and lays it over.
        rest = {s: Vector(flat(s * (PAGE_W * 0.93), -PAGE_H * 0.3, 0.05)) for s in (-1, 1)}
        a = math.pi * turning
        across = spine + Vector((math.cos(a) * PAGE_W * 0.9, 0, 0)) + face * (0.04 + math.sin(a) * PAGE_W * 0.9) - axis * 0.04
        goals = {1: rest[1].lerp(across, reaching), -1: rest[-1]}
        for s, n in ((1, "L"), (-1, "R")):
            goal = goals[s] + Vector((s * 0.03, -0.055, -0.02))
            body.reach("UpperArm." + n, "LowerArm." + n, tuple(goal), (s * 0.7, 0.5, 0.0))
            body.turn_to("Hand." + n, (-s * 0.25, 0.75, 0.55))
        body.spin("Page", math.pi * turning if seconds < 7.6 else 0.0)
        blink(body, seconds, 1.67, 5.0)
    body.action("Read", 192, read, step=4, more=EYES)
    return body


CHAIR = (-0.85, FLOOR, -0.45, 38)


def build(folder, keep=False):
    """The room's walls, its furniture and the cat as files in folder: name to path."""
    x, y, z, turn = CHAIR
    c, s = math.cos(math.radians(turn)), math.sin(math.radians(turn))
    made = {
        "paper": file("living-paper", folder, keep, paper("Paper", *PAPER, PANEL)),
        "frames": file("living-frames", folder, keep, frames("Frames")),
        "wall": file("living-wall", folder, keep, wall("Wall"), curtains("Curtains", rgb(0xD9694E), rgb(0xF7AE8C))),
        "things": file(
            "living", folder, keep,
            (armchair("Armchair"), x, y, z, turn), (pouf("Pouf"), x + s * 0.8, y, z + c * 0.8, turn), (side_table("SideTable"), -1.75, FLOOR, -0.15),
            (bookcase("Bookcase"), -2.55, FLOOR, -1.32), (big_plant("Plant"), 2.7, FLOOR, 0.55), (yarn("Yarn"), -1.75, FLOOR, 0.75),
        ),
    }
    start()
    cat()
    made["cat"] = export("cat", folder, keep)
    return made
