"""
The people of the weather's scenes: the bones they share, their heads and hair, and what they can
wear. They stand facing +z, their arms a little out. A new one is an entry in CAST.
"""
from dataclasses import dataclass

from kit import *


@dataclass
class Who:
    """One of the people: what of the head and the body is theirs, and the colours they wear."""

    name: str
    skin: tuple
    hair: tuple
    shine: tuple
    lips: tuple
    style: str  # how the hair is worn: "long", "short", "curls" or "ring" around a bald head
    night: tuple  # pyjamas
    slip: tuple  # slippers
    home: tuple  # what is worn in the armchair, and the trousers there
    home_legs: tuple
    work: tuple  # and at the desk
    work_legs: tuple
    run: tuple  # and in the park, with the stripe and the shoes in the accent's colour
    run_legs: tuple
    accent: tuple
    wide: float = 1.0
    belly: float = 0.0
    beard: bool = False
    moustache: bool = False
    glasses: str = "read"  # "read" for the book only, "always" or "never"


CAST = {
    who.name: who
    for who in (
        Who(
            "mila", rgb(0xF0C4A4), rgb(0x3A2B3A), rgb(0x7A5568), rgb(0xB9524F), "long",
            night=(rgb(0x7FC1B8), rgb(0xB9E6DB)), slip=(rgb(0xF2A0A8), rgb(0xFFD9DC)),
            home=(rgb(0xE8745C), rgb(0xFFA98A)), home_legs=(rgb(0x4C5A9C), rgb(0x7A8BD0)),
            work=(rgb(0xF2B84B), rgb(0xFFDD96)), work_legs=(rgb(0x3D4C86), rgb(0x6878BC)),
            run=(rgb(0x4B57D6), rgb(0x6F7BF0)), run_legs=(rgb(0x2A3060), rgb(0x4A5394)), accent=rgb(0xFF7A66),
        ),
        Who(
            "noah", rgb(0xB57F58), rgb(0x241C22), rgb(0x5A4648), rgb(0x8E4A42), "short",
            night=(rgb(0x4F6FB5), rgb(0x8FAAE0)), slip=(rgb(0x8A6A4C), rgb(0xD9BE9A)),
            home=(rgb(0x3F8F6E), rgb(0x79C29C)), home_legs=(rgb(0x8A6B55), rgb(0xBC9A80)),
            work=(rgb(0x9DBBE8), rgb(0xCBDDF8)), work_legs=(rgb(0x47506B), rgb(0x7480A0)),
            run=(rgb(0xF08A3C), rgb(0xFFB26B)), run_legs=(rgb(0x2B3A4A), rgb(0x52687E)), accent=rgb(0x35C2B0),
            wide=1.1, beard=True, glasses="never",
        ),
        Who(
            "amara", rgb(0x7E5038), rgb(0x2A1D22), rgb(0x6A4A48), rgb(0x9C4650), "curls",
            night=(rgb(0xE3A33C), rgb(0xFBD27F)), slip=(rgb(0x8A62C9), rgb(0xC4A6F0)),
            home=(rgb(0x8A62C9), rgb(0xBB9AEC)), home_legs=(rgb(0x3D6E8C), rgb(0x74A6C2)),
            work=(rgb(0xD9476E), rgb(0xF78BA6)), work_legs=(rgb(0x3A3350), rgb(0x675D86)),
            run=(rgb(0xE8427C), rgb(0xFF82A8)), run_legs=(rgb(0x3A2A5C), rgb(0x65508F)), accent=rgb(0xFFD166),
        ),
        Who(
            "emil", rgb(0xEDB899), rgb(0xA9ADBC), rgb(0xE6E8F0), rgb(0xBE6A62), "ring",
            night=(rgb(0x7A62B8), rgb(0xB3A0E4)), slip=(rgb(0xC8596A), rgb(0xEE97A0)),
            home=(rgb(0x3F6FA8), rgb(0x7BA5D6)), home_legs=(rgb(0x9A8262), rgb(0xCBB48F)),
            work=(rgb(0x5E8C6A), rgb(0x95BF9D)), work_legs=(rgb(0x6A5A4C), rgb(0x9A8878)),
            run=(rgb(0x2FA39A), rgb(0x6FD3C6)), run_legs=(rgb(0x3E4560), rgb(0x6C7698)), accent=rgb(0xF2B84B),
            wide=1.1, belly=0.05, moustache=True, glasses="always",
        ),
    )
}

BONES = [
    ("Hips", None, (0, 0.92, 0), (0, 1.04, 0)),
    ("Spine", "Hips", (0, 1.04, 0), (0, 1.2, 0)),
    ("Chest", "Spine", (0, 1.2, 0), (0, 1.4, 0)),
    ("Head", "Chest", (0, 1.43, 0), (0, 1.72, 0)),
    ("Eyes", "Head", (0, 1.6, 0.1), (0, 1.64, 0.1)),
]
for side, n in ((1, "L"), (-1, "R")):
    BONES += [
        ("UpperArm." + n, "Chest", (side * 0.16, 1.35, 0), (side * 0.27, 1.12, 0)),
        ("LowerArm." + n, "UpperArm." + n, (side * 0.27, 1.12, 0), (side * 0.36, 0.91, 0)),
        ("Hand." + n, "LowerArm." + n, (side * 0.36, 0.91, 0), (side * 0.4, 0.815, 0)),
        ("UpperLeg." + n, "Hips", (side * 0.085, 0.92, 0), (side * 0.085, 0.5, 0.012)),
        ("LowerLeg." + n, "UpperLeg." + n, (side * 0.085, 0.5, 0.012), (side * 0.085, 0.09, 0)),
        ("Foot." + n, "LowerLeg." + n, (side * 0.085, 0.09, 0), (side * 0.085, 0.03, 0.12)),
    ]

def only(bone):
    """The weights of what follows one bone and no other."""
    return lambda place: {bone: 1}


def cloth(colour, light):
    """Cloth in a colour, lighter where it faces up, uneven in wide soft patches."""
    return lambda p, n: mix(colour, light, 0.35 * max(0.0, n[1]) + 0.05 * noise.noise(Vector(p) * 3))


TRUNK = (0.93, 1.0, 1.1, 1.22, 1.32, 1.39, 1.43), (0.145, 0.143, 0.128, 0.148, 0.15, 0.1, 0.062)


def around(who, y, loose=0.0):
    """How far the trunk of who reaches to the side at a height."""
    heights, radii = TRUNK
    for k in range(1, len(heights)):
        if y <= heights[k] or k == len(heights) - 1:
            t = min(1.0, max(0.0, (y - heights[k - 1]) / (heights[k] - heights[k - 1])))
            return (radii[k - 1] + (radii[k] - radii[k - 1]) * t) * (who.wide if y < 1.35 else 1.0) + loose


def jumper(model, who, body, paint, triangles=900, loose=0.0, hem=0.93, cuts=()):
    """Torso, shoulders and sleeves as one cloth, so much looser than the body, down to `hem`; `cuts`: where its paint changes."""
    parts = [tube([(0, hem, 0.0), (0, max(1.0, hem + 0.03), 0.002), (0, 1.1, 0.005), (0, 1.22, 0.012), (0, 1.32, 0.005), (0, 1.39, -0.005), (0, 1.43, -0.008)],
                  [around(who, y, loose) for y in (hem, *TRUNK[0][1:])], 18, flat=0.72)]
    if who.belly:
        parts.append(ball((0, 1.09, 0.02), (0.15 + loose, 0.17, 0.09 + who.belly + loose), 3))
    for s in (-1, 1):
        parts.append(tube([(s * 0.09, 1.372, 0), (s * 0.16, 1.342, 0), (s * 0.205, 1.25, 0), (s * 0.27, 1.12, 0), (s * 0.315, 1.015, 0), (s * 0.36, 0.91, 0)],
                          [r + loose * 0.6 for r in (0.05, 0.06, 0.053, 0.046, 0.042, 0.036)], 12))
    trunk = ["Hips", "Spine", "Chest"]
    near_trunk = body.near(trunk, 0.09)
    near_all = body.near(trunk + ["UpperArm.L", "LowerArm.L", "UpperArm.R", "LowerArm.R"], 0.09)

    def weights(place):
        x, y, z = place
        if abs(x) < 0.12:
            return near_trunk(place)
        # Under the arm the cloth belongs to the trunk, over the shoulder to both.
        side = "L" if x > 0 else "R"
        edge = max(0.125, around(who, y, loose) - 0.01) if y < 1.24 else 0.125
        arm = ease((abs(x) - edge) / 0.05)
        out = {}
        for n, v in near_all(place).items():
            if n in trunk:
                out[n] = v * (1 - arm) + 1e-6
            elif n.endswith(side):
                out[n] = v * arm + 1e-6
        if y > 1.2:
            out["Chest"] = out.get("Chest", 0) + (1 - arm)
        return out
    model.add(melt(parts, 0.014, triangles, smooth=3), paint, weights=weights, cuts=cuts)


def collar(model, paint):
    model.add(tube([(0, 1.4, -0.006), (0, 1.42, -0.006), (0, 1.455, -0.002)], [0.087, 0.086, 0.074], 12, flat=0.95), paint, weights=only("Chest"))


def trousers(model, who, body, paint, triangles=760, loose=0.0, cuts=()):
    legs = [ball((0, 0.93, -0.012), (0.138 * who.wide, 0.085, 0.108 * who.wide + 0.4 * who.belly), 3)]
    for s in (-1, 1):
        x = s * 0.085
        legs.append(tube([(x * 0.9, 0.93, -0.005), (x, 0.82, 0), (x, 0.66, 0.008), (x, 0.52, 0.016), (x, 0.47, 0.01), (x, 0.36, -0.014), (x, 0.22, -0.004), (x, 0.1, 0)],
                         [r * (1 + (who.wide - 1) * 0.7) + loose for r in (0.088, 0.083, 0.067, 0.054, 0.05, 0.053, 0.039, 0.031)], 12))
    sides = {n: body.near(["Hips", "UpperLeg." + n, "LowerLeg." + n], 0.08) for n in "LR"}
    model.add(melt(legs, 0.013, triangles, smooth=3), paint, weights=lambda p: sides["L" if p[0] > 0 else "R"](p), cuts=cuts)


def hands(model, who):
    for s, n in ((1, "L"), (-1, "R")):
        model.add(melt([ball((s * 0.376, 0.872, 0.004), (0.027, 0.045, 0.033), 3), ball((s * 0.39, 0.838, 0.016), (0.023, 0.03, 0.026), 2), tube([(s * 0.37, 0.89, 0.02), (s * 0.372, 0.855, 0.042)], [0.012, 0.01], 6)],
                       0.009, 90, smooth=2), who.skin, weights=only("Hand." + n))


def head(model, who, hat=None):
    """Head, neck, face and hair; `hat`: "nightcap" or "scarf" over it."""
    weights = only("Head")
    blush = mix(who.skin, rgb(0xF07A6A), 0.5)

    def skin(place, normal):
        x, y, z = place
        warm = math.exp(-((abs(x) - 0.062) ** 2 + (y - 1.55) ** 2) / 0.0011) if z > 0.06 else 0.0
        return mix(who.skin, blush, warm)
    skull = melt([ball((0, 1.6, 0.005), (0.118, 0.138, 0.128), 3), ball((0, 1.545, 0.03), (0.088, 0.09, 0.098), 3),
                  ball((0, 1.578, 0.135), (0.018, 0.022, 0.024), 2), tube([(0, 1.36, -0.015), (0, 1.5, 0.0)], 0.05, 10)], 0.013, 800, smooth=3)
    if who.style != "ring":
        # What the hair hides goes, or it would show through where the two are close.
        bmesh.ops.delete(skull, geom=[v for v in skull.verts if v.co.z > 1.5 and (v.co.y > 0.05 or v.co.z > 1.72)], context="VERTS")
    model.add(skull, skin, weights=weights)
    brow = 0.0085 if who.style == "ring" else 0.007 if who.beard else 0.0055
    dark = mix(who.hair, rgb(0x9A9CA8), 0.6) if who.style == "ring" else who.hair
    for side in (-1, 1):
        model.add(ball((side * 0.044, 1.6, 0.121), (0.0125, 0.018, 0.009), 1), rgb(0x2B2435), weights=only("Eyes"))
        model.add(tube([(side * 0.026, 1.64, 0.124), (side * 0.045, 1.647, 0.121), (side * 0.064, 1.64, 0.111)], [brow * 0.73, brow, brow * 0.55], 4), dark, weights=weights)
        if who.style in ("short", "ring"):
            model.add(ball((side * 0.121, 1.583, 0.0), (0.016, 0.03, 0.02), 2), mix(who.skin, blush, 0.35), weights=weights)
    if who.beard:
        beard = melt([ball((0, 1.538, 0.028), (0.099, 0.092, 0.107), 4)], 0.012, 1500, smooth=1)

        def shaved(p):
            x, y, z = p.x, p.z, -p.y
            mouth = (x / 0.04) ** 2 + ((y - 1.52) / 0.014) ** 2 < 1
            return z < -0.01 or mouth or y > 1.545 + 0.5 * max(0.0, abs(x) - 0.03) or y < 1.45
        bmesh.ops.delete(beard, geom=[v for v in beard.verts if shaved(v.co)], context="VERTS")
        model.add(cut_down(close(beard), 260), who.hair, weights=weights)
    if who.moustache:
        for side in (-1, 1):
            model.add(tube([(0.0, 1.54, 0.142), (side * 0.022, 1.537, 0.139), (side * 0.046, 1.524, 0.124), (side * 0.06, 1.522, 0.11)], [0.011, 0.014, 0.01, 0.003], 7), strands(who), weights=weights)
    model.add(tube([(-0.03, 1.527, 0.12), (-0.015, 1.519, 0.127), (0, 1.5165, 0.129), (0.015, 1.519, 0.127), (0.03, 1.527, 0.12)], [0.003, 0.0055, 0.006, 0.0055, 0.003], 4),
              who.lips, weights=weights)
    if hat != "scarf":
        cap(model, who)
    if hat == "scarf":
        silk = who.slip
        wrap = melt([ball((0, 1.63, -0.02), (0.142, 0.155, 0.155), 4), ball((0, 1.7, -0.075), (0.125, 0.115, 0.12), 3)], 0.014, 1500, smooth=2)
        bmesh.ops.delete(wrap, geom=[v for v in wrap.verts if v.co.z < (1.665 - 0.9 * max(0.0, abs(v.co.x) - 0.07) if -v.co.y > 0.02 else 1.5)], context="VERTS")
        model.add(cut_down(close(wrap), 380), lambda p, n: mix(silk[0], silk[1], 0.5 + 0.5 * math.sin(math.atan2(p[0], p[1] - 1.6) * 9 + p[2] * 20)), weights=weights)
        for side in (-1, 1):
            model.add(ball((side * 0.035, 1.79, 0.075), (0.04, 0.022, 0.02), 2), silk[1], weights=weights)
        model.add(ball((0, 1.788, 0.082), (0.017, 0.018, 0.017), 1), silk[0], weights=weights)
    if hat == "nightcap":
        wool = who.night
        model.add(tube([(0, 1.66, -0.01), (0, 1.74, -0.015), (0.02, 1.81, -0.03), (0.09, 1.845, -0.05), (0.17, 1.79, -0.05), (0.2, 1.7, -0.04)], [0.142, 0.122, 0.09, 0.062, 0.036, 0.012], 14),
                  cloth(*wool), weights=weights)
        model.add(tube([(math.cos(a) * 0.137, 1.668 - 0.012 * math.sin(a), -0.008 - math.sin(a) * -0.142) for a in (k * math.pi / 9 for k in range(19))], 0.021, 7, capped=False), rgb(0xFFF6E3), weights=weights)
        model.add(ball((0.2, 1.68, -0.04), 0.034, 2), rgb(0xFFF6E3), weights=weights)


def close(shell):
    """Draws the open edge of what lies around the head in to the skin, so that nobody looks under it."""
    for v in {v for e in shell.edges if len(e.link_faces) == 1 for v in e.verts}:
        v.co = v.co.lerp(at(0, 1.6, 0.0), 0.15)
    return shell


def cap(model, who):
    """The hair on the head itself: each style's own shape down to its own hairline."""
    if who.style == "ring":
        shape = [ball((0, 1.585, -0.02), (0.134, 0.09, 0.143), 4)]
        covers = lambda x, y, z: 1.525 < y < 1.655 and z < 0.05 - 0.5 * max(0.0, y - 1.58)
    elif who.style == "short":
        shape = [ball((0, 1.612, -0.008), (0.128, 0.146, 0.139), 4), ball((0, 1.7, 0.02), (0.098, 0.055, 0.108), 3)]
        covers = lambda x, y, z: y > (1.695 - 1.6 * max(0.0, abs(x) - 0.085) if z > 0.045 else 1.56 if z > 0.0 else 1.5)
    elif who.style == "curls":
        # A round head of hair with bumps all over it.
        middle = Vector((0, 1.68, -0.035))
        shape = [ball(tuple(middle), (0.168, 0.15, 0.16), 4), ball((0, 1.57, -0.07), (0.13, 0.11, 0.09), 3)]
        for k in range(64):
            up = 1 - (k + 0.5) / 34
            if up < -0.88:
                break
            a = k * 2.399963
            out = Vector((math.cos(a) * math.sqrt(1 - up * up), up, math.sin(a) * math.sqrt(1 - up * up)))
            shape.append(ball(tuple(middle + Vector((out.x * 0.158, out.y * 0.142, out.z * 0.15))), 0.042, 2))
        covers = lambda x, y, z: y > (1.685 - 0.9 * max(0.0, abs(x) - 0.07) if z > 0.03 else 1.52)
    else:
        shape = [ball((0, 1.617, -0.012), (0.139, 0.15, 0.147), 4), ball((0.05, 1.7, 0.06), (0.075, 0.045, 0.07), 3), ball((-0.045, 1.695, 0.065), (0.07, 0.045, 0.062), 3),
                 ball((0, 1.56, -0.07), (0.11, 0.1, 0.08), 3)]
        # The face is free up to the hairline, the ears are under the hair.
        covers = lambda x, y, z: y > (1.69 - 1.1 * max(0.0, abs(x) - 0.075) if z > 0.02 else 1.5)
    hair = melt(shape, 0.013 if who.style == "curls" else 0.014, 2200 if who.style == "curls" else 1500, smooth=1 if who.style == "curls" else 2)
    bmesh.ops.delete(hair, geom=[v for v in hair.verts if not covers(v.co.x, v.co.z, -v.co.y)], context="VERTS")
    model.add(cut_down(close(hair), 640 if who.style == "curls" else 360), strands(who), weights=only("Head"))


def bun(model, who):
    model.add(ball((0, 1.79, -0.06), (0.07, 0.062, 0.068), 2), strands(who), weights=only("Head"))
    model.add(ball((0, 1.752, -0.05), (0.06, 0.018, 0.058), 2), rgb(0xF2B84B), weights=only("Head"))


def glasses(model, who):
    colour = rgb(0x3F4A6A) if who.glasses == "always" else rgb(0xC98A4B)
    for s in (-1, 1):
        model.add(tube([(s * 0.046 + math.cos(a) * 0.031, 1.597 + math.sin(a) * 0.031, 0.136 - abs(s * 0.046 + math.cos(a) * 0.031) * 0.12) for a in (k * math.pi / 5 for k in range(11))], 0.0042, 4, capped=False),
                  colour, weights=only("Head"))
        model.add(tube([(s * 0.077, 1.6, 0.126), (s * 0.118, 1.6, 0.06), (s * 0.126, 1.598, 0.0)], 0.0036, 4), colour, weights=only("Head"))
    model.add(tube([(-0.016, 1.603, 0.136), (0.016, 1.603, 0.136)], 0.0036, 4), colour, weights=only("Head"))


def loose_hair(model, who):
    """Hair down to the shoulders."""
    fall = [ball((0, 1.56, -0.075), (0.125, 0.12, 0.085), 3), ball((0, 1.45, -0.095), (0.125, 0.11, 0.06), 3), ball((0.02, 1.37, -0.1), (0.095, 0.07, 0.045), 3)]
    for s in (-1, 1):
        fall.append(tube([(s * 0.1, 1.68, 0.035), (s * 0.122, 1.6, 0.03), (s * 0.133, 1.53, 0.01), (s * 0.127, 1.44, -0.012), (s * 0.1, 1.36, -0.03)], [0.03, 0.036, 0.036, 0.034, 0.012], 8))
    model.add(melt(fall, 0.014, 420, smooth=2), strands(who), weights=only("Head"))


def front(model, y):
    """How far the cloth on so far reaches to the front in the middle, at a height."""
    tree = BVHTree.FromBMesh(model.bm)
    hit = tree.ray_cast(at(0, y, 1), at(0, 0, -1))[0]
    return -hit.y


def pyjamas(model, who, body):
    """A wide top with a collar and buttons, and wide trousers."""
    jumper(model, who, body, cloth(*who.night), loose=0.016, hem=0.955)
    for y, bone in ((1.33, "Chest"), (1.23, "Chest"), (1.13, "Spine")):
        model.add(ball((0, y, front(model, y)), (0.011, 0.011, 0.007), 1), rgb(0xFFF6E3), weights=only(bone))
    collar(model, rgb(0xFFF6E3))
    trousers(model, who, body, cloth(*who.night), loose=0.009)


def night_head(model, who):
    head(model, who, hat={"curls": "scarf", "ring": "nightcap"}.get(who.style))
    if who.style == "long":
        loose_hair(model, who)


def slippers(model, who):
    for s, n in ((1, "L"), (-1, "R")):
        x = s * 0.085
        model.add(melt([ball((x, 0.05, 0.0), (0.048, 0.042, 0.055), 3), ball((x, 0.046, 0.085), (0.052, 0.04, 0.08), 3), ball((x, 0.045, 0.03), (0.046, 0.04, 0.09), 3)],
                       0.012, 130, smooth=2), lambda p, n: mix(who.slip[0], who.slip[1], ease((p[1] - 0.05) / 0.03)), weights=only("Foot." + n))


def blink(body, seconds, *moments, closed=0.0):
    """Closes the eyes for a moment at each of these seconds, or as far as `closed` says."""
    for moment in moments:
        closed = max(closed, 1 - abs(seconds - moment) / 0.17)
    body.size("Eyes", 1, 1 - 0.88 * min(1.0, max(0.0, closed)), 1)


EYES = {"Eyes": ("scale",)}


def strands(who):
    """Hair in its colour, with a shine that runs along it."""
    def paint(place, normal):
        x, y, z = place
        shine = 0.5 + 0.5 * math.sin(math.atan2(x, y - 1.5) * 26 + z * 9)
        return mix(who.hair, who.shine, 0.12 * shine + 0.35 * max(0.0, normal[1]) ** 3)
    return paint
