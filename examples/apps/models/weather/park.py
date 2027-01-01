"""The weather's park in the evening, and the runner in it, modelled in Blender: see README.md."""
from kit import *
from person import *

# -------------------------------------------------------------------------------------------
# What grows
# -------------------------------------------------------------------------------------------

BARK = rgb(0x8A6650)
LEAF_LOW, LEAF_HIGH = rgb(0x2C7663), rgb(0xA6D183)
FIR_LOW, FIR_HIGH = rgb(0x1F6A63), rgb(0x6FBF95)


def bark(place, normal):
    grain = 0.5 + 0.5 * noise.noise(Vector((place[0] * 5, place[2] * 5, place[1] * 1.2)))
    return mix(mix(BARK, rgb(0x5E4540), 0.4 * grain), rgb(0xB28A68), 0.3 * max(0.0, normal[0]))


def leaves(low, high, bottom, top):
    """Leaves that are light where they are high and face the sky, in wide soft patches."""
    def paint(place, normal):
        height = (place[1] - bottom) / (top - bottom)
        patch = 0.05 * noise.noise(Vector(place) * 1.3)
        return mix(low, high, 0.1 + 0.5 * ease(height) + 0.34 * max(-0.4, normal[1]) + patch)
    return paint


def cloud(middle, r, pick, lobes=5, flat=0.9):
    """A round heap for a crown or a bush: a ball with smaller ones that stand out of it all round its upper half, none like the next."""
    x, y, z = middle
    out = [ball((x, y, z), (r, r * flat, r), 3)]
    turn = pick.uniform(0, 6.28)
    for k in range(lobes):
        a = turn + k * 2.399963
        up = 0.75 - 0.9 * (k + 0.5) / lobes
        level = math.sqrt(1 - up * up)
        s = r * pick.uniform(0.5, 0.6)
        out.append(ball((x + math.cos(a) * level * r * 0.62, y + up * r * flat * 0.62, z + math.sin(a) * level * r * 0.62), s, 2))
    return out


def tree(name, height, crowns, seed, triangles=620, trunk=300):
    """A trunk that splits into branches, and a crown of clouds of leaves melted together."""
    pick = random.Random(seed)
    model = Model(name)
    fork = height * 0.4
    lean = pick.uniform(-0.08, 0.08)
    wood = [tube([(0, -0.02, 0), (lean * 0.2, 0.12, 0), (lean * 0.6, fork * 0.6, 0.02), (lean, fork, 0), (lean * 1.2, height * 0.62, 0)],
                 [0.24, 0.145, 0.115, 0.1, 0.05], segments=8)]
    for x, y, z, r in crowns:
        a = Vector((lean * 0.8, fork * 0.86, 0))
        b = Vector((x * 0.9, y - r * 0.35, z * 0.9))
        middle = a.lerp(b, 0.5) + Vector((0, -0.06, 0))
        wood.append(tube([a, middle, b], [0.07, 0.05, 0.025], segments=6))
    # Roots that run into the ground.
    for k in range(4):
        a = k * math.pi / 2 + pick.uniform(0, 1)
        wood.append(tube([(0, 0.14, 0), (math.cos(a) * 0.17, 0.05, math.sin(a) * 0.17), (math.cos(a) * 0.32, -0.03, math.sin(a) * 0.32)],
                         [0.07, 0.06, 0.02], segments=5))
    model.add(melt(wood, 0.035, trunk, smooth=2), bark)
    puffs = []
    for x, y, z, r in crowns:
        puffs += cloud((x, y, z), r, pick)
    bottom = min(y - r for _, y, _, r in crowns)
    top = max(y + r for _, y, _, r in crowns)
    model.add(melt(puffs, 0.05, triangles, smooth=4, even=2), leaves(LEAF_LOW, LEAF_HIGH, bottom, top))
    return model.shade(strength=0.75, reach=0.9)


def fir(name, height, seed, tiers=6, boughs=11):
    """Skirts of drooping boughs, each with a wavy hem, one over the other."""
    pick = random.Random(seed)
    model = Model(name)

    def tier(t):
        f = t / (tiers - 1)
        return height * (0.15 + 0.66 * f), (1 - f) ** 0.85 * height * 0.27 + 0.2, height * (0.3 - 0.1 * f)

    def meets(t):
        """
        Where skirt t runs into the underside of the one above: its radius and height. Both end
        there, in one ring. Whole cones one inside the other would have faces nobody sees, which
        kpui sorts with those that are seen and draws through them.
        """
        base, radius, rise = tier(t)
        over, wide, tall = tier(t + 1)
        fall = 0.95 * radius / (0.96 * rise)
        under = 0.68 * wide / (0.3 * tall)
        y = (radius + fall * (base + 0.04 * rise) - 0.8 * wide - under * over) / (fall - under)
        y = min(max(y, over + 0.02 * tall), over + 0.3 * tall)
        return 0.8 * wide - under * (y - over), y

    foot, _, first = tier(0)
    model.add(tube([(0, -0.02, 0), (0, 0.15, 0), (0, foot + 0.3 * first, 0)], [0.17, 0.11, 0.09], segments=8, capped=False), bark)
    for t in range(tiers):
        f = t / (tiers - 1)
        base, radius, rise = tier(t)
        n = (boughs - t) * 2
        phase = pick.uniform(0, 6)
        top = (0.05 * radius, base + rise) if t == tiers - 1 else meets(t)
        inside = (0.12 * radius, base + 0.3 * rise) if t == 0 else meets(t - 1)
        # The slope in two pieces, the upper one behind the hem of the skirt above: one long
        # piece would be sorted by its middle, which is before that hem.
        split = base + rise * 0.5 if t == tiers - 1 else min(tier(t + 1)[0] - 0.08 * tier(t + 1)[1], top[1] - 0.02)
        part = (split - (base + 0.04 * rise)) / (top[1] - (base + 0.04 * rise))
        middle = (radius + (top[0] - radius) * part, split)
        rows = []
        for ring in range(5):
            row = []
            for s in range(n + 1):
                k = s % n
                a = 2 * math.pi * k / n + phase
                if ring in (2, 3):
                    tip = 1.0 if k % 2 == 0 else 0.0
                    wave = 0.8 + 0.2 * tip + 0.05 * math.sin(k * 2.1 + phase)
                    rr = radius * (1.0 if ring == 2 else 0.8) * wave
                    y = base + (rise * 0.04 if ring == 2 else 0.0) - 0.08 * tip * radius
                else:
                    rr, y = (top, middle, None, None, inside)[ring]
                row.append((math.cos(a) * rr, y, -math.sin(a) * rr))
            rows.append(row)
        skirt = sheet(list(reversed(rows)))
        bmesh.ops.remove_doubles(skirt, verts=skirt.verts[:], dist=1e-4)

        def paint(place, normal, base=base, radius=radius):
            out = math.hypot(place[0], place[2]) / radius
            return mix(FIR_LOW, FIR_HIGH, 0.04 + 0.62 * out ** 1.5 + 0.2 * f + 0.05 * noise.noise(Vector(place) * 1.5))
        model.add(skirt, paint)
    return model.shade(strength=0.8, reach=0.55)


def bush(name, seed, bloom=None):
    pick = random.Random(seed)
    model = Model(name)
    # Three round heaps side by side, the middle one the tallest.
    puffs = []
    for k, (x, r) in enumerate(((-0.3, 0.19), (0.02, 0.25), (0.33, 0.2))):
        puffs += cloud((x + pick.uniform(-0.03, 0.03), r * 0.72, pick.uniform(-0.04, 0.04)), r, pick, lobes=3)
    model.add(melt(puffs, 0.03, 240, smooth=4, even=2), leaves(rgb(0x2D7A60), rgb(0x86CB86), 0, 0.46))
    if bloom:
        for k in range(7):
            a = pick.uniform(0, 6.28)
            x, y, z = pick.uniform(-0.4, 0.4), pick.uniform(0.2, 0.36), pick.uniform(0.1, 0.22)
            model.add(cut_down(ball((x, y, z), (0.034, 0.032, 0.028), 2), 36), rgb(pick.choice(bloom)))
    return model.shade(strength=0.7, reach=0.35)


def pebble(middle, radii):
    """A round stone that lies in the ground: only its upper half is there, a low dome."""
    stone = lathe([(1.0, 0.0), (0.88, 0.5), (0.52, 0.88), (0.0, 1.0)], 7)
    bmesh.ops.scale(stone, vec=(radii[0], radii[2], radii[1]), verts=stone.verts)
    bmesh.ops.translate(stone, vec=at(*middle), verts=stone.verts)
    return stone


def flower_bed(name, seed, flowers=24, stones=20):
    """A curved bed edged with stones, tulips and daisies in it."""
    pick = random.Random(seed)
    model = Model(name)
    model.add(cut_down(ball((0, -0.02, 0), (0.95, 0.09, 0.3), 3), 110), lambda p, n: mix(rgb(0x6A4A3E), rgb(0x8A6450), n[1] * 0.6))
    for k in range(stones):
        a = 2 * math.pi * k / stones
        s = pick.uniform(0.05, 0.064)
        model.add(pebble((math.cos(a) * 0.96, 0.0, math.sin(a) * 0.31), (s * 1.25, s * 0.85, s)), mix(rgb(0xDDD7CF), rgb(0xB9B5BC), pick.random()))
    colours = [0xF2736B, 0xF9C74F, 0xF7A1C4, 0xFFFFFF, 0xB892EA, 0xF58F52]
    for k in range(flowers):
        a, r = pick.uniform(0, 6.28), math.sqrt(pick.uniform(0, 0.75))
        x, z = math.cos(a) * r * 0.9, math.sin(a) * r * 0.26
        h = pick.uniform(0.17, 0.3)
        lean = pick.uniform(-0.03, 0.03)
        base = 0.08 * (1 - r * r)
        model.add(tube([(x, base, z), (x + lean, base + h, z)], 0.008, segments=3, capped=False), rgb(0x4FA36E))
        for side in ((-1, 1) if k % 3 == 0 else (-1,) if k % 3 == 1 else (1,)):
            model.add(leaf((x, base, z), (x + side * 0.07, base + h * 0.72, z + 0.02), 0.02, droop=0.02, steps=2), rgb(0x5DB57A))
        colour = rgb(colours[k % len(colours)])
        if k % 3 == 2:
            # A daisy: petals around a yellow button.
            for p in range(6):
                b = p * math.pi / 3
                c, d = (x + lean, base + h, z + 0.012), (math.cos(b), math.sin(b))
                model.add(sheet([[(c[0] + d[0] * u - d[1] * v, c[1] + d[1] * u + d[0] * v, c[2] + 0.02 * (1 - u / 0.066)) for u, v in row]
                                 for row in (((0.0, 0.0), (0.045, -0.024)), ((0.045, 0.024), (0.066, 0.0)))]), colour)
            model.add(ball((x + lean, base + h, z + 0.02), 0.018, 1), rgb(0xF6B93B))
        else:
            model.add(lathe([(0.0, 0), (0.034, 0.012), (0.04, 0.04), (0.03, 0.075), (0.012, 0.05)], 6, (x + lean, base + h, z)),
                      lambda p, n, c=colour, y=base + h: mix(mix(c, (0.5, 0.1, 0.2), 0.25), mix(c, (1, 1, 1), 0.25), (p[1] - y) / 0.07))
    return model.shade(strength=0.6, reach=0.2)


def grass(name, seed):
    """A tuft of blades."""
    pick = random.Random(seed)
    model = Model(name)
    for k in range(9):
        a = pick.uniform(0, 6.28)
        h = pick.uniform(0.1, 0.22)
        x, z = pick.uniform(-0.07, 0.07), pick.uniform(-0.04, 0.04)
        model.add(leaf((x, 0, z), (x + math.cos(a) * 0.09, h, z + math.sin(a) * 0.05), 0.011, droop=0.02, steps=2),
                  lambda p, n, h=h: mix(rgb(0x4E9E78), rgb(0xB5E3A0), p[1] / h))
    return model


# -------------------------------------------------------------------------------------------
# What was built
# -------------------------------------------------------------------------------------------

IRON = rgb(0x39415C)


def bench(name):
    model = Model(name)
    plank = lambda p, n: mix(rgb(0xC98B5C), rgb(0xE3AE7B), 0.5 + 0.3 * noise.noise(Vector((p[0] * 1.2, p[1] * 5, p[2] * 5))))
    # The seat's and the back's slats follow a gentle curve, as one sits.
    places = [(0.45, 0.2, 4), (0.44, 0.09, 0), (0.435, -0.02, -4)]
    for y, z, tilt in places:
        model.add(box((0, y, z), (1.42, 0.04, 0.098), 0.014, 2, Matrix.Rotation(math.radians(tilt), 4, "X")), plank)
    for y, z, tilt in ((0.6, -0.125, 14), (0.725, -0.16, 17), (0.85, -0.205, 22)):
        model.add(box((0, y, z), (1.42, 0.098, 0.035), 0.013, 2, Matrix.Rotation(math.radians(tilt), 4, "X")), plank)
    # The iron keeps a finger's width from the wood all along: behind the back's slats, under the
    # seat's, and the armrest comes down before the seat and not through it.
    for x in (-0.56, 0.56):
        model.add(tube([(x, 0, 0.27), (x, 0.03, 0.235), (x, 0.24, 0.2), (x, 0.38, 0.21), (x, 0.395, 0.08), (x, 0.38, -0.085), (x, 0.55, -0.165),
                        # In short pieces behind the slats: a long triangle there is sorted before them by its middle.
                        (x, 0.64, -0.192), (x, 0.73, -0.219), (x, 0.82, -0.245), (x, 0.92, -0.275)],
                       0.02, segments=6), IRON)
        model.add(tube([(x, 0, -0.28), (x, 0.2, -0.2), (x, 0.385, -0.09)], 0.02, segments=6), IRON)
        # The armrest, rolled up at its end; it begins before the back's lowest slat.
        model.add(tube([(x, 0.635, -0.095), (x, 0.66, 0.02), (x, 0.65, 0.2), (x, 0.6, 0.285), (x, 0.54, 0.285), (x, 0.4, 0.275), (x, 0.375, 0.22)], 0.018, segments=6), IRON)
    return model.shade(strength=0.65, reach=0.3)


def lamp_post(name):
    model = Model(name)
    model.add(lathe([(0, 0), (0.17, 0), (0.17, 0.05), (0.13, 0.08), (0.12, 0.2), (0.075, 0.3), (0.06, 0.36), (0.07, 0.38), (0.045, 0.43),
                     (0.038, 1.5), (0.055, 1.52), (0.055, 1.56), (0.036, 1.58), (0.03, 2.62), (0.06, 2.66), (0.03, 2.7), (0.09, 2.76), (0.1, 2.79), (0.0, 2.79)], 12),
              lambda p, n: mix(IRON, rgb(0x6A7594), 0.25 + 0.35 * max(0.0, n[0]) + 0.2 * max(0.0, n[1])), sharp=50)
    # Four bars around the glass, a hat over it.
    for k in range(4):
        a = math.pi / 4 + k * math.pi / 2
        c, s = math.cos(a), math.sin(a)
        model.add(tube([(c * 0.09, 2.78, s * 0.09), (c * 0.165, 3.12, s * 0.165)], 0.011, segments=4), IRON)
    model.add(lathe([(0.0, 3.11), (0.215, 3.11), (0.22, 3.135), (0.13, 3.23), (0.06, 3.29), (0.035, 3.33), (0.045, 3.355), (0.0, 3.4)], 12), IRON, sharp=50)
    return model.shade(strength=0.5, reach=0.3)


def lamp_glass(name):
    model = Model(name)
    return model.add(lathe([(0, 2.79), (0.075, 2.79), (0.145, 3.11), (0, 3.11)], 12), lambda p, n: mix(rgb(0xFFF3C9), rgb(0xFFD58A), abs(p[1] - 2.93) * 4))


def path(name):
    """The way through the park: paving stones between two rows of kerb, winding a little."""
    pick = random.Random(3)
    model = Model(name)
    bend = lambda x: 0.9 + 0.12 * math.sin(x * 0.5)
    rows = [[(x * 0.5, 0.012, bend(x * 0.5) + z) for x in range(-32, 33)] for z in (0.42, -0.42)]
    # Sand between grey stone: lighter, the evening sun makes one white band of way and kerb.
    model.add(sheet(rows), lambda p, n: mix(rgb(0xDCC8A8), rgb(0xCFBA98), 0.5 + 0.5 * noise.noise(Vector(p) * 1.7)))
    for side in (-0.45, 0.45):
        for k in range(-40, 41):
            x = k * 0.4
            tone = mix(rgb(0xD6D2CC), rgb(0xC8C4BE), pick.random())
            stone = box((x, 0.02, side), (0.375, 0.05, 0.08))
            for v in stone.verts:
                # Each stone turns with the way, so the row is one line and not a stair.
                v.co.y -= bend(v.co.x)
            model.add(seen(stone), tone, smooth=False)
    return model


# -------------------------------------------------------------------------------------------
# The runner
# -------------------------------------------------------------------------------------------

STRIPE = rgb(0xFFD166)


def runner(who):
    swings = who.style == "long"
    body = Body("Runner", BONES + ([
        ("Tail", "Head", (0, 1.7, -0.13), (0, 1.62, -0.3)),
        ("Tail2", "Tail", (0, 1.62, -0.3), (0, 1.46, -0.4)),
    ] if swings else []))
    model = Model("RunnerBody")
    shirt, plain = cloth(*who.run), cloth(*who.run_legs)
    for s, n in ((1, "L"), (-1, "R")):
        x = s * 0.085
        foot = only("Foot." + n)
        model.add(melt([ball((x, 0.066, 0.0), (0.042, 0.05, 0.055), 3), ball((x, 0.052, 0.09), (0.045, 0.036, 0.075), 3), ball((x, 0.05, 0.03), (0.04, 0.04, 0.09), 3)],
                       0.011, 120, smooth=2), lambda p, n: mix(rgb(0xF9F7F2), who.accent, 0.8 * math.exp(-((p[2] - 0.035) / 0.022) ** 2)), weights=foot)
        model.add(melt([ball((x, 0.02, -0.018), (0.045, 0.021, 0.05), 3), ball((x, 0.02, 0.09), (0.05, 0.02, 0.083), 3), box((x, 0.02, 0.03), (0.08, 0.036, 0.12), 0.012)],
                       0.011, 90, smooth=1), who.accent, weights=foot)
    # A stripe down the side of each leg, from the hip to the ankle.
    dressed(model, who, body, shirt, lambda p, n: STRIPE if abs(p[0]) > 0.085 and abs(p[2]) < 0.016 and p[1] < 0.9 else plain(p, n), STRIPE, hem=0.955,
            leg_cuts=(("z", -0.016, lambda p: abs(p[0]) > 0.07), ("z", 0.016, lambda p: abs(p[0]) > 0.07)))
    hands(model, who, curl=0.85)
    head(model, who, band=None if who.style == "ring" else who.accent)
    if who.glasses == "always":
        glasses(model, who)
    if swings:
        # And the tail that swings, with a band where it leaves the head.
        def band(surface):
            ring = [surface((math.cos(a) * 0.031, 1.7 + math.sin(a) * 0.031, -1), (0, 0, 1)) for a in (2 * math.pi * k / 10 for k in range(10))]
            return tube([(x, y, z - 0.004) for x, y, z in ring], 0.01, 5, closed=True)
        tied(model, tube([(0, 1.7, -0.1), (0, 1.7, -0.2), (0, 1.64, -0.28), (0, 1.55, -0.345), (0, 1.46, -0.39), (0, 1.41, -0.4)], [0.02, 0.045, 0.056, 0.05, 0.033, 0.006], 8),
             band, who.accent, strands(who), only("Head"), body.near(["Tail", "Tail2"], 0.1))
    model.shade(strength=0.6, reach=0.16, ground=False)
    body.wear(model)

    def run(t):
        phase = 2 * math.pi * t
        for n, shift in (("L", 0.0), ("R", math.pi)):
            p = phase + shift
            # The thigh swings; the knee folds as the leg comes forward and straightens to land.
            body.turn("UpperLeg." + n, ("x", 12 + 42 * math.sin(p)))
            fold = max(0.0, math.cos(p + 0.45)) ** 1.4
            give = max(0.0, math.cos(p - math.pi + 0.5)) ** 2
            body.turn("LowerLeg." + n, ("x", -(14 + 88 * fold + 14 * give)))
            body.turn("Foot." + n, ("x", 6 + 12 * math.sin(p) - 34 * max(0.0, math.cos(p + 1.5)) ** 2))
            body.turn("UpperArm." + n, ("x", -8 - 40 * math.sin(p)), ("z", -10 if n == "L" else 10))
            body.turn("LowerArm." + n, ("x", 88 - 16 * math.sin(p)), ("y", -20 if n == "L" else 20))
            body.turn("Hand." + n, ("x", 8))
        twist = math.sin(phase)
        body.turn("Hips", ("x", -7), ("y", 9 * twist))
        body.turn("Spine", ("x", -2), ("y", -9 * twist))
        body.turn("Chest", ("x", -2), ("y", -11 * twist))
        body.turn("Head", ("x", 9), ("y", 10 * twist))
        beat = math.sin(2 * phase + 0.6)
        if swings:
            body.turn("Tail", ("x", 26 + 20 * beat), ("z", 10 * twist))
            body.turn("Tail2", ("x", 14 + 22 * math.sin(2 * phase - 0.3)), ("z", 12 * math.sin(phase - 0.6)))
        body.move("Hips", 0, 0.035 * math.cos(2 * phase + 0.4) + 0.005, 0)
    body.action("Run", 16, run)

    def walk(t):
        # A walk at the weekend, in the forest: the legs swing less than in the run and the
        # knee folds only as the foot comes through; the arms hang and swing, opposite the legs.
        phase = 2 * math.pi * t
        for n, shift in (("L", 0.0), ("R", math.pi)):
            p = phase + shift
            body.turn("UpperLeg." + n, ("x", 4 + 22 * math.sin(p)))
            swing = max(0.0, math.cos(p + 0.6)) ** 1.6
            body.turn("LowerLeg." + n, ("x", -(6 + 46 * swing)))
            body.turn("Foot." + n, ("x", 4 + 10 * math.sin(p) - 16 * max(0.0, math.cos(p + 1.4)) ** 2))
            body.turn("UpperArm." + n, ("x", -4 - 18 * math.sin(p)), ("z", -6 if n == "L" else 6))
            body.turn("LowerArm." + n, ("x", 18 - 8 * math.sin(p)), ("y", -10 if n == "L" else 10))
            body.turn("Hand." + n, ("x", 4))
        twist = math.sin(phase)
        body.turn("Hips", ("x", -2), ("y", 5 * twist))
        body.turn("Spine", ("y", -4 * twist))
        body.turn("Chest", ("y", -5 * twist))
        body.turn("Head", ("x", 3), ("y", 4 * twist))
        if swings:
            body.turn("Tail", ("x", 12 + 8 * math.sin(2 * phase + 0.6)), ("z", 6 * twist))
            body.turn("Tail2", ("x", 8 + 8 * math.sin(2 * phase - 0.3)), ("z", 7 * math.sin(phase - 0.6)))
        body.move("Hips", 0, 0.018 * math.cos(2 * phase + 0.4) + 0.002, 0)
    body.action("Walk", 28, walk)


def build(folder, keep=False):
    """The way, what grows before it, the park behind, and its lamp's glass as files in folder: name to path."""
    pick = random.Random(12)

    def tufts(count, rows):
        tuft = grass("Grass", 4).build()
        for i in range(count):
            place(tuft, f"Grass{i}", pick.uniform(-8.5, 8.5), 0, pick.choice(rows) + pick.uniform(-0.15, 0.15), pick.uniform(0, 360), pick.uniform(0.8, 1.4))

    start()
    place(path("Path").build(), "Path")
    tufts(12, (-0.9, 0.15))
    way = export("park-path", folder, keep)

    start()
    bed = flower_bed("Bed", 5).build()
    for i, (x, z, turn) in enumerate(((-3.3, 2.1, 8), (1.25, 2.2, -6), (6.0, 2.1, 10), (-8.0, 2.2, -4))):
        place(bed, f"Bed{i}", x, 0, z, turn)
    tufts(16, (1.6, 2.6, 2.9))
    front = export("park-front", folder, keep)

    start()
    big = tree("TreeA", 2.9, [(0.05, 1.95, 0, 0.62), (-0.5, 1.7, 0.1, 0.42), (0.52, 1.62, 0.05, 0.44), (0.1, 2.5, -0.05, 0.42)], 4).build()
    wide = tree("TreeB", 2.5, [(-0.3, 1.6, 0, 0.5), (0.38, 1.75, 0.05, 0.52), (0.0, 2.15, -0.1, 0.42), (0.75, 1.4, 0.1, 0.3)], 9).build()
    needle = fir("Fir", 3.0, 2).build()
    small = fir("FirSmall", 1.7, 6).build()
    green = bush("Bush", 3).build()
    blooming = bush("BushBloom", 8, [0xF7A1C4, 0xFFFFFF, 0xF2736B]).build()
    seat = bench("Bench").build()
    trees = [(big, 0.0, 1.0), (needle, 0.0, 1.05), (wide, 0.0, 1.05), (big, 140.0, 0.9), (needle, 70.0, 0.9), (wide, 200.0, 1.1)]
    for i in range(-5, 7):
        thing, turn, size = trees[i % 6]
        x = -1.1 + i * 2.05 + 0.25 * math.sin(i * 3.1)
        z = -2.3 - (i % 2) * 1.5
        place(thing, f"Tree{i}", x, 0, z, turn, size)
        if i % 2:
            place(small, f"Small{i}", x + 1.05, 0, z - 0.7, i * 40, 0.8 + 0.1 * (i % 3))
    for i, (x, z, s) in enumerate([(-6.4, -1.3, 1.2), (-4.0, -1.5, 1.0), (-0.95, -1.7, 1.1), (1.2, -1.6, 1.0), (3.9, -1.2, 1.15), (6.2, -1.6, 1.2), (8.5, -1.3, 1.0), (-8.6, -1.4, 1.1)]):
        place(blooming if i % 2 else green, f"Bush{i}", x, 0, z, i * 77 % 40 - 20, s)
    for i, x in enumerate((-7.4, -2.3, 2.35, 7.6)):
        place(seat, f"Bench{i}", x, 0, -0.55)
    place(lamp_post("LampPost").build(), "LampPost", 0, 0, -0.4)
    park = export("park", folder, keep)

    start()
    place(lamp_glass("LampGlass").build(), "LampGlass", 0, 0, -0.4)
    glass = export("park-lamp", folder, keep)
    return {"path": way, "front": front, "park": park, "lamp": glass}

