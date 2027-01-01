"""The weather's bedroom, who sleeps in it and who gets up there: see README.md."""
from house import *
from person import *

PAPER = rgb(0xB4BCE0), rgb(0xA3ADD8), rgb(0xDDE1F3)
PANEL, PANEL_LIGHT = rgb(0x8290CC), rgb(0xBAC4EC)
QUILT = [0xF08F6A, 0xFFF3DD, 0x3F8F8C, 0xF2B84B, 0xFFF3DD, 0x7FC1B8]

# The bed: its head to the left, its long side in front.
LEFT, RIGHT = -2.36, -0.14
NEAR, FAR = 0.0, -1.24
TOP = FLOOR + 0.56


def frames(name):
    model = panels(name, PANEL, PANEL_LIGHT)
    frame(model, -1.3, 1.78, 0.62, 0.62, WALNUT)
    frame(model, -0.66, 1.72, 0.3, 0.38, rgb(0xF2B84B), rgb(0xFFF3DD))
    frame(model, -1.94, 1.72, 0.3, 0.38, rgb(0xF2B84B), rgb(0xFFF3DD))
    return model.shade(strength=0.5, reach=0.2, ground=False)


def wall(name):
    """A round rug, a picture of the moon over the sea, and two of flowers."""
    model = Model(name)
    rug(model, 0.75, 0.75, 1.45, 0.62, ((0.3, 0xFFF3DD), (0.45, 0xF2B84B), (0.78, 0xFFF3DD), (0.88, 0xF08F6A), (1.0, 0xFFF3DD)))

    x, y = -1.3, 1.78
    model.add(sheet([[(x - 0.29 + 0.58 * i, y + v, BACK + 0.03) for i in (0, 1)] for v in (-0.1, 0.1, 0.29)]), lambda p, n: mix(rgb(0x7D8BD8), rgb(0x3A3F86), (p[1] - y + 0.1) * 2.5))
    model.add(sheet([[(x - 0.29 + 0.58 * i, y + v, BACK + 0.03) for i in (0, 1)] for v in (-0.29, -0.1)]), lambda p, n: mix(rgb(0x2F4C94), rgb(0x5378C4), (p[1] - y + 0.29) * 5))
    model.add(ball((x + 0.09, y + 0.1, BACK + 0.034), (0.085, 0.085, 0.004), 2), rgb(0xFFF1C4))
    for k, wide in enumerate((0.09, 0.05, 0.07, 0.035)):
        model.add(ball((x + 0.09 + 0.01 * (-1) ** k, y - 0.13 - 0.04 * k, BACK + 0.034), (wide, 0.008, 0.004), 1), rgb(0xFFE2A8))
    for x, bloom in ((-0.66, 0xF08F6A), (-1.94, 0x8A62C9)):
        model.add(tube([(x, 1.58, BACK + 0.05), (x + 0.01, 1.78, BACK + 0.05)], 0.006, 3), rgb(0x3F8F6C))
        for s in (-1, 1):
            model.add(leaf((x, 1.61, BACK + 0.05), (x + s * 0.07, 1.68, BACK + 0.055), 0.018, steps=2, fold=0), rgb(0x5DB57A))
        for k in range(6):
            a = k * math.pi / 3
            model.add(ball((x + 0.01 + math.cos(a) * 0.035, 1.79 + math.sin(a) * 0.035, BACK + 0.055), (0.024, 0.024, 0.006), 1), rgb(bloom))
        model.add(ball((x + 0.01, 1.79, BACK + 0.062), (0.02, 0.02, 0.006), 1), rgb(0xF2B84B))
    return model.shade(strength=0.6, reach=0.25, ground=False)


# -------------------------------------------------------------------------------------------
# Furniture
# -------------------------------------------------------------------------------------------

def bed(name):
    """A wooden bed with a padded head, its mattress, a sheet that hangs over and two pillows."""
    model = Model(name)
    grain = wood(rgb(0xD9A273), rgb(0xB0764C))
    middle, z = (LEFT + RIGHT) / 2, (NEAR + FAR) / 2
    wide, deep = RIGHT - LEFT, NEAR - FAR
    model.add(box((middle, FLOOR + 0.24, z), (wide, 0.2, deep), 0.03, 2), grain)
    for x in (LEFT + 0.08, RIGHT - 0.08):
        for pz in (NEAR - 0.08, FAR + 0.08):
            model.add(lathe([(0, 0), (0.03, 0), (0.045, 0.16), (0, 0.16)], 8, (x, FLOOR, pz)), WALNUT, sharp=50)
    # The padded head, buttoned.
    model.add(box((LEFT - 0.06, FLOOR + 0.62, z), (0.12, 1.14, deep + 0.12), 0.05, 3), cloth(rgb(0x3E7F8C), rgb(0x7CC0C0)))
    model.add(box((RIGHT + 0.03, FLOOR + 0.36, z), (0.07, 0.6, deep + 0.06), 0.03, 2), grain)
    model.add(cut_down(box((middle - 0.02, TOP - 0.1, z), (wide - 0.1, 0.22, deep - 0.03), 0.07, 3), 260), cloth(rgb(0xF4EFF2), rgb(0xFFFFFF)))
    for pz, px, h in ((-0.9, 0.24, 0.17), (-0.42, 0.27, 0.13)):
        model.add(melt([ball((LEFT + px, TOP + h * 0.45, pz), (0.21, h * 0.62, 0.3), 3), box((LEFT + px, TOP + h * 0.42, pz), (0.36, h * 0.6, 0.5), 0.05)], 0.024, 220, smooth=4),
                  cloth(rgb(0xF2F0FA), rgb(0xFFFFFF)) if pz > -0.6 else cloth(rgb(0xF3C9B6), rgb(0xFFE6DA)))
    return model.shade(strength=0.7, reach=0.35)


def nightstand(name):
    """Two drawers; a lamp, an alarm clock and a book on it."""
    model = Model(name)
    grain = wood(rgb(0xE3B283), rgb(0xBF8558))
    model.add(box((0, 0.33, 0), (0.5, 0.42, 0.4), 0.02, 1), grain)
    model.add(box((0, 0.56, 0), (0.56, 0.04, 0.45), 0.015, 1), grain)
    for y in (0.24, 0.43):
        model.add(seen(box((0, y, 0.2), (0.43, 0.16, 0.03), 0.012, 1)), rgb(0xF0CBA2))
        model.add(ball((0, y, 0.225), (0.022, 0.022, 0.018), 1), rgb(0xF2B84B))
    for x in (-0.2, 0.2):
        for z in (-0.15, 0.15):
            model.add(tube([(x, 0.13, z), (x * 1.12, 0, z * 1.1)], [0.024, 0.014], 6), WALNUT)
    model.add(lathe([(0, 0), (0.07, 0), (0.085, 0.05), (0.06, 0.13), (0.02, 0.16), (0.014, 0.25), (0, 0.25)], 12, (-0.12, 0.58, -0.05)), rgb(0x7FC1B8))
    model.add(lathe([(0, 0.2), (0.14, 0.2), (0.1, 0.38), (0, 0.38)], 14, (-0.12, 0.58, -0.05)), lambda p, n: mix(rgb(0xFFE0A6), rgb(0xFFF6DF), (p[1] - 0.78) / 0.18), sharp=50)
    # The clock, with its bells.
    face = lathe([(0, 0), (0.07, 0), (0.07, 0.05), (0.058, 0.055), (0, 0.05)], 14)
    bmesh.ops.transform(face, matrix=Matrix.Translation(at(0.13, 0.67, 0.04)) @ Matrix.Rotation(math.radians(90), 4, "X"), verts=face.verts)
    model.add(face, lambda p, n: TRIM if n[2] > 0.9 and math.hypot(p[0] - 0.13, p[1] - 0.67) < 0.06 else rgb(0xE8604C), sharp=40)
    for s in (-1, 1):
        model.add(ball((0.13 + s * 0.042, 0.745, 0.065), (0.028, 0.02, 0.028), 1), rgb(0xF2B84B))
        model.add(tube([(0.13 + s * 0.04, 0.62, 0.065), (0.13 + s * 0.055, 0.58, 0.07)], 0.009, 4), rgb(0xF2B84B))
    model.add(tube([(0.13, 0.67, 0.098), (0.13, 0.71, 0.098)], 0.005, 3), rgb(0x3A3450))
    model.add(tube([(0.13, 0.67, 0.098), (0.155, 0.66, 0.098)], 0.006, 3), rgb(0x3A3450))
    return model.shade(strength=0.6, reach=0.25)


def chest(name):
    """A low chest under the window with a cushion on it, a bear and a pile of jumpers."""
    model = Model(name)
    grain = wood(rgb(0xE3B283), rgb(0xBF8558))
    model.add(box((0, 0.25, 0), (1.36, 0.42, 0.42), 0.025, 2), grain)
    for k in (-1, 0, 1):
        model.add(seen(box((k * 0.43, 0.25, 0.212), (0.38, 0.3, 0.03), 0.012, 1)), rgb(0xF0CBA2))
        model.add(tube([(k * 0.43 - 0.06, 0.3, 0.235), (k * 0.43, 0.285, 0.25), (k * 0.43 + 0.06, 0.3, 0.235)], 0.01, 4), rgb(0xF2B84B))
    model.add(cut_down(box((0, 0.51, 0), (1.32, 0.11, 0.42), 0.05, 3), 160), cloth(rgb(0xF2B84B), rgb(0xFFDC92)))
    fur = cloth(rgb(0xB9784D), rgb(0xE0A878))
    x, y = 0.36, 0.56
    bear = [ball((x, y + 0.11, 0), (0.1, 0.12, 0.09), 3), ball((x, y + 0.28, 0.01), (0.09, 0.08, 0.08), 3)]
    for s in (-1, 1):
        bear += [ball((x + s * 0.07, y + 0.35, 0), (0.03, 0.03, 0.02), 2), ball((x + s * 0.09, y + 0.04, 0.09), (0.04, 0.04, 0.07), 2), tube([(x + s * 0.07, y + 0.18, 0.02), (x + s * 0.13, y + 0.1, 0.06)], [0.035, 0.03], 6)]
    model.add(melt(bear, 0.018, 420, smooth=2), fur)
    model.add(ball((x, y + 0.255, 0.085), (0.038, 0.03, 0.025), 2), rgb(0xF3D9B8))
    model.add(ball((x, y + 0.268, 0.11), (0.013, 0.01, 0.008), 1), rgb(0x3A2B3A))
    for s in (-1, 1):
        model.add(ball((x + s * 0.035, y + 0.3, 0.083), (0.01, 0.012, 0.007), 1), rgb(0x3A2B3A))
    for k, c in enumerate((0xE8745C, 0x4C5A9C, 0xFFF3DD)):
        model.add(cut_down(box((-0.38 + 0.015 * k, 0.6 + k * 0.065, 0.0), (0.36 - 0.02 * k, 0.075, 0.3), 0.03, 2), 90), cloth(rgb(c), mix(rgb(c), (1, 1, 1), 0.4)))
    return model.shade(strength=0.65, reach=0.3)


def quilt(model, place, weights=None, columns=8, rows=6, fine=2):
    """A quilt of patches with a white hem: place(u, v) says where it lies, u from its hem to the feet, v from behind to in front."""
    for i in range(columns):
        for j in range(rows):
            patch = [[place((i + a / fine) / columns, (j + b / fine) / rows) for b in range(fine + 1)] for a in range(fine + 1)]
            tone = rgb(0xFFFAEF if i == 0 else QUILT[(i * 2 + j * 3 + i * i * j) % len(QUILT)])
            model.add(sheet(patch), cloth(tone, mix(tone, (1, 1, 1), 0.5)), weights=weights)


def pushed_back(name):
    """The quilt as she left it: in waves on the lower half of the bed."""
    model = Model(name)

    def place(u, v):
        x = -1.22 + 1.06 * u + 0.05 * math.sin(v * 9)
        z = FAR + 0.03 + (NEAR - FAR + 0.02) * min(1.0, v / 0.72)
        heap = 0.05 + 0.13 * math.exp(-((u - 0.12) / 0.12) ** 2) + 0.07 * math.exp(-((u - 0.45 - 0.1 * math.sin(v * 5)) / 0.1) ** 2) + 0.03 * math.sin(v * 13 + u * 7)
        y = TOP + heap * min(1.0, u * 14 + 0.1)
        if v > 0.72:
            t = (v - 0.72) / 0.28
            y = y * (1 - t) + (TOP - 0.36 + 0.03 * math.sin(u * 17)) * t
            z += 0.05 * math.sin(math.pi * t) + 0.02 * math.sin(u * 23) * t
        return x, y, z
    quilt(model, place, columns=6, rows=7, fine=3)
    return model.shade(strength=0.6, reach=0.25, ground=False)


# -------------------------------------------------------------------------------------------
# Who sleeps there, and who gets up
# -------------------------------------------------------------------------------------------

MIDDLE = -0.46      # how far in she lies
ALONG = LEFT + 1.96  # where her feet would stand, if she stood


def sleeper(who):
    """
    On her side under the quilt, her face to the room, a hand by the pillow and one arm over
    the quilt. She is modelled standing, quilt and all, and then laid down.
    """
    body = Body("Sleeper", BONES + [("Quilt", None, (0.1, 1.0, 0), (0.3, 1.0, 0))])
    model = Model("SleeperBody")
    pyjamas(model, who, body)
    model.cut(lambda p: p[1] < 1.14 and abs(p[0]) < 0.215)
    hands(model, who)
    night_head(model, who)
    high = 0.17  # her middle over the mattress

    def stood(x, y, z):
        return y - TOP - high, ALONG - x, z - MIDDLE

    def place(u, v):
        x = LEFT + 0.6 + (RIGHT - LEFT - 0.68) * u
        body_ = 0.33 - 0.05 * math.exp(-((u - 0.22) / 0.1) ** 2) + 0.02 * math.exp(-((u - 0.4) / 0.12) ** 2) - 0.16 * ease((u - 0.45) / 0.5)
        flat = min(1.0, v / 0.74)
        z = FAR + 0.03 + (NEAR - FAR + 0.02) * flat
        # Knees drawn up a little: the ridge swings forward and back.
        ridge = MIDDLE + 0.02 + 0.16 * math.exp(-((u - 0.55) / 0.16) ** 2)
        y = TOP + 0.035 + body_ * math.exp(-((z - ridge) / 0.23) ** 2) + 0.012 * math.sin(u * 21 + v * 9)
        if v > 0.74:
            t = (v - 0.74) / 0.26
            y = y * (1 - t) + (TOP - 0.36 + 0.025 * math.sin(u * 15)) * t
            z += 0.05 * math.sin(math.pi * t) + 0.02 * math.sin(u * 21) * t
        return stood(x, y, z)

    def rising(p):
        # What lies over her chest goes up and down with it.
        k = math.exp(-((p[1] - 1.15) / 0.3) ** 2) * ease((p[0] + 0.12) / 0.2)
        return {"Quilt": k + 1e-3, "Hips": 1 - k + 1e-3}
    quilt(model, place, rising, fine=3)
    model.shade(strength=0.55, reach=0.16, ground=False)
    body.wear(model)

    def sleep(t):
        deep = 0.5 - 0.5 * math.cos(2 * math.pi * t)
        body.move("Quilt", 0.022 * deep, 0, 0)
        body.turn("Chest", ("x", 6 - 1.5 * deep))
        body.turn("Head", ("x", 12 + 1.5 * deep), ("z", 6))
        body.reach("UpperArm.R", "LowerArm.R", (-0.13, 1.42, 0.27), (-0.3, 0.9, 0.5))
        body.turn_to("Hand.R", (0.1, 1, 0.1))
        body.reach("UpperArm.L", "LowerArm.L", (0.13 + 0.015 * deep, 1.13, 0.31), (0.5, 0.9, 0.2))
        body.turn_to("Hand.L", (-0.45, -0.35, 0.4))
        blink(body, 0, closed=1.0)
    body.action("Sleep", 120, sleep, step=8, more={**EYES, "Quilt": ("location",)})
    body.rig.location = at(ALONG, TOP + high, MIDDLE)
    body.rig.rotation_euler = (0, math.radians(-90), 0)
    return body


def riser(who):
    """In her pyjamas, a mug and a slice of toast in reach: she stretches beside the bed, and has breakfast in the kitchen."""
    body = Body("Riser", BONES + [("Mug", None, (0, 0.8, 0.4), (0, 0.9, 0.4)), ("Toast", None, (0, 0.8, 0.5), (0, 0.9, 0.5))])
    model = Model("RiserBody")
    slippers(model, who)
    pyjamas(model, who, body)
    hands(model, who, curl=0.85)
    night_head(model, who)
    mug = only("Mug")
    model.add(lathe([(0, 0), (0.042, 0), (0.046, 0.015), (0.046, 0.1), (0.038, 0.1), (0.038, 0.082), (0, 0.082)], 12, (0, 0.8, 0.4)),
              lambda p, n: rgb(0x7A4A32) if math.hypot(p[0], p[2] - 0.4) < 0.037 and p[1] > 0.85 else rgb(0xF2B84B), sharp=50, weights=mug)
    model.add(tube([(0, 0.88, 0.444), (0, 0.878, 0.478), (0, 0.835, 0.478), (0, 0.825, 0.444)], 0.009, 5), rgb(0xF2B84B), weights=mug)
    toast = only("Toast")
    model.add(box((0, 0.85, 0.5), (0.1, 0.1, 0.022), 0.01, 1), lambda p, n: rgb(0xB9743C) if abs(n[2]) < 0.7 else rgb(0xF4CB8A), weights=toast)
    model.add(box((0, 0.852, 0.512), (0.075, 0.07, 0.008), 0.003, 1), rgb(0xD8453E), weights=toast)
    model.shade(strength=0.6, reach=0.16, ground=False)
    body.wear(model)

    def stretch(t):
        seconds = 7 * t
        up = ease((seconds - 0.6) / 1.1) * (1 - ease((seconds - 4.4) / 1.2))
        lean = up * math.sin((seconds - 1.6) / 2.8 * 2 * math.pi) if 1.6 < seconds < 4.4 else 0.0
        body.size("Mug", 1e-3, 1e-3, 1e-3)
        body.size("Toast", 1e-3, 1e-3, 1e-3)
        body.turn("Spine", ("x", 5 * up), ("z", 7 * lean))
        body.turn("Chest", ("x", 6 * up), ("z", 9 * lean))
        body.turn("Head", ("x", 10 * up - 6 * math.sin(math.pi * ease((seconds - 5.4) / 1.4))), ("z", 5 * lean), ("y", 14 * math.sin(math.pi * ease((seconds - 5.3) / 1.6))))
        body.move("Hips", 0, 0.012 * up, 0)
        for s, n in ((1, "L"), (-1, "R")):
            body.turn("UpperLeg." + n, ("z", s * 3))
            down, high = Vector((s * 0.27, 0.93, 0.05)), Vector((s * 0.38 + 0.08 * lean, 1.76, -0.02))
            # Out to the side on the way.
            goal = down.lerp(high, up) + Vector((s * 0.24, 0, 0.05)) * math.sin(math.pi * up)
            body.reach("UpperArm." + n, "LowerArm." + n, tuple(goal), (s * 0.9, 1.1 + 0.7 * up, -0.25 if up < 0.5 else 0.05))
            body.turn_to("Hand." + n, (s * (0.25 - 0.2 * up), -1 + 2.2 * up, 0.1))
        blink(body, seconds, 5.9, closed=ease((seconds - 1.0) / 0.4) * (1 - ease((seconds - 4.3) / 0.4)))
    tools = {"Mug": ("location", "scale"), "Toast": ("location", "scale"), **EYES}
    body.action("Stretch", 168, stretch, step=6, more=tools)

    def eat(t):
        seconds = 8 * t
        breath = math.sin(2 * math.pi * t * 2)

        def there(a, b, c, d):
            return ease((seconds - a) / (b - a)) * (1 - ease((seconds - c) / (d - c)))
        sip, bite = there(0.8, 1.7, 2.9, 3.8), there(4.3, 5.2, 6.1, 7.0)
        body.move("Hips", 0, -0.36, 0)
        body.turn("Spine", ("x", -4 + 0.5 * breath - 3 * bite))
        body.turn("Chest", ("x", -5 + 0.8 * breath + 3 * sip))
        body.turn("Head", ("x", -8 + 17 * sip - 3 * bite), ("y", 10 * math.sin(math.pi * ease((seconds - 6.9) / 1.1)) + 8 * math.sin(math.pi * ease(seconds / 0.9))))
        for s, n in ((1, "L"), (-1, "R")):
            body.reach("UpperLeg." + n, "LowerLeg." + n, (s * 0.1, 0.09, 0.42 if s > 0 else 0.3), (s * 0.14, 0.7, 1.2))
            body.turn_to("Foot." + n, (s * 0.02, -0.45, 1.0))
        # The mug at the right hand, from the table to her mouth; the toast at the left.
        cup = Vector((-0.17, 0.765, 0.45)).lerp(Vector((-0.015, 1.085, 0.26)), sip)
        slice_ = Vector((0.2, 0.79, 0.45)).lerp(Vector((0.03, 1.09, 0.25)), bite)
        body.move("Mug", cup.x, cup.y - 0.8, cup.z - 0.4)
        body.turn("Mug", ("x", 42 * ease((sip - 0.75) / 0.25)), ("y", -90))
        body.move("Toast", slice_.x, slice_.y - 0.8, slice_.z - 0.5)
        body.turn("Toast", ("x", -70 + 50 * bite), ("y", 30))
        body.reach("UpperArm.R", "LowerArm.R", (cup.x - 0.07, cup.y + 0.05, cup.z - 0.035), (-0.65, 0.55, 0.0))
        body.turn_to("Hand.R", (0.55, 0.05, 0.4))
        body.reach("UpperArm.L", "LowerArm.L", (slice_.x + 0.055, slice_.y + 0.01, slice_.z - 0.05), (0.65, 0.55, 0.0))
        body.turn_to("Hand.L", (-0.45, 0.1 + 0.4 * bite, 0.45))
        blink(body, seconds, 0.5, 4.1, 7.4, closed=0.7 * sip)
    body.action("Eat", 192, eat, step=4, more=tools)
    return body


def build(folder, keep=False):
    """The room's walls, its furniture and the quilt left on the bed as files in folder: name to path."""
    made = {
        "paper": file("bedroom-paper", folder, keep, paper("Paper", *PAPER, PANEL)),
        "frames": file("bedroom-frames", folder, keep, frames("Frames")),
        "wall": file("bedroom-wall", folder, keep, wall("Wall"), curtains("Curtains", rgb(0xD79B32), rgb(0xFBDD97))),
        "things": file("bedroom", folder, keep, bed("Bed"), (nightstand("Nightstand"), 0.34, FLOOR, -1.12), (chest("Chest"), 1.92, FLOOR, -1.22)),
        "quilt": file("bedroom-quilt", folder, keep, pushed_back("Quilt")),
    }
    return made
