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


def dressed(model, who, body, top, legs, neck, triangles=1480, loose=0.0, wide=0.0, hem=0.93, cuts=(), leg_cuts=()):
    """
    What who wears, as one skin with nothing inside: torso, shoulders and sleeves of one cloth,
    `loose` over the body and down to `hem`, a collar painted `neck`, and trousers, `wide` over
    the legs. Where two of them meet the skin has an edge, so each ends where the next begins;
    put the shoes on first, and the legs end in them.
    `cuts`, `leg_cuts`: where the paint of the top and of the trousers changes.
    """
    parts = [tube([(0, hem, 0.0), (0, max(1.0, hem + 0.03), 0.002), (0, 1.1, 0.005), (0, 1.22, 0.012), (0, 1.32, 0.005), (0, 1.39, -0.005), (0, 1.43, -0.008)],
                  [around(who, y, loose) for y in (hem, *TRUNK[0][1:])], 18, flat=0.72),
             tube([(0, 1.38, -0.006), (0, 1.42, -0.006), (0, 1.458, -0.002)], [0.089, 0.087, 0.073], 14, flat=0.95)]
    if who.belly:
        parts.append(ball((0, 1.09, 0.02), (0.15 + loose, 0.17, 0.09 + who.belly + loose), 3))
    for s in (-1, 1):
        parts.append(tube([(s * 0.09, 1.372, 0), (s * 0.16, 1.342, 0), (s * 0.205, 1.25, 0), (s * 0.27, 1.12, 0), (s * 0.315, 1.015, 0), (s * 0.36, 0.91, 0)],
                          [r + loose * 0.6 for r in (0.05, 0.06, 0.053, 0.046, 0.042, 0.036)], 12))
        x = s * 0.085
        parts.append(tube([(x * 0.9, 0.93, -0.005), (x, 0.82, 0), (x, 0.66, 0.008), (x, 0.52, 0.016), (x, 0.47, 0.01), (x, 0.36, -0.014), (x, 0.22, -0.004), (x, 0.1, 0), (x, 0.065, 0)],
                          [r * (1 + (who.wide - 1) * 0.7) + wide for r in (0.088, 0.083, 0.067, 0.054, 0.05, 0.053, 0.039, 0.031, 0.03)], 12))
    parts.append(ball((0, 0.93, -0.012), (0.138 * who.wide, 0.085, 0.108 * who.wide + 0.4 * who.belly), 3))
    trunk = ["Hips", "Spine", "Chest"]
    near_trunk = body.near(trunk, 0.09)
    near_all = body.near(trunk + ["UpperArm.L", "LowerArm.L", "UpperArm.R", "LowerArm.R"], 0.09)
    near_legs = {n: body.near(["Hips", "UpperLeg." + n, "LowerLeg." + n], 0.08) for n in "LR"}
    # The cloth of the top ends a little under where its shape does: the step down to the trousers is its hem.
    line = hem - 0.006

    def in_neck(p):
        return p[1] > 1.408 + 1.6 * max(0.0, math.hypot(p[0], (p[2] + 0.006) / 0.95) - 0.078)

    def in_legs(p):
        # The sleeves hang lower than the hem.
        return p[1] < line and abs(p[0]) < 0.24

    def of(colour, p, n):
        return colour(p, n) if callable(colour) else colour

    def paint(p, n):
        return of(neck, p, n) if in_neck(p) else of(legs, p, n) if in_legs(p) else of(top, p, n)

    def upper(place):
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

    def weights(place):
        # Down to the hem the skin goes with the trunk, as the top does, and from there on with the legs.
        down = ease((line - place[1]) / 0.05) if abs(place[0]) < 0.24 else 0.0
        out = {}
        for part, share in ((upper, 1 - down), (near_legs["L" if place[0] > 0 else "R"], down)):
            if share > 0:
                found = part(place)
                whole = sum(found.values())
                for n, v in found.items():
                    out[n] = out.get(n, 0.0) + share * v / whole
        return out

    def only_in(part, cut):
        axis, where, *only_at = cut
        return axis, where, lambda p: part(p) and (not only_at or only_at[0](p))
    skin = melt(parts, 0.0135, triangles, smooth=3)
    if model.bm.faces:
        # Shoes that are on already: the legs end in them.
        skin = outside(skin, model.bm, 0.0015)
    model.add(skin, paint, weights=weights,
              cuts=(in_neck, ("y", line, lambda p: abs(p[0]) < 0.24), *(only_in(lambda p: not in_legs(p), c) for c in cuts), *(only_in(in_legs, c) for c in leg_cuts)))


# The fingers from the little one to the first: where each leaves the palm across the hand, and how long it is.
FINGERS = (-0.0255, 0.031), (-0.0085, 0.039), (0.0085, 0.042), (0.0255, 0.037)


def hands(model, who, curl=0.3):
    """
    Hands with a thumb and four fingers, which end in the palm and lie side by side without
    touching. `curl` bends them, from 0 for a flat hand to 1 for a fist.
    """
    for s, n in ((1, "L"), (-1, "R")):
        wrist = Vector((s * 0.36, 0.91, 0))
        along = (Vector((s * 0.4, 0.815, 0)) - wrist).normalized()
        across = Vector((0, 0, 1))
        inwards = along.cross(across) * s

        def place(far, aside, deep):
            return tuple(wrist + along * far + across * aside + inwards * deep)

        def finger(far, aside, deep, long, spread, radii, bends):
            # Two bones, the second bent further towards the palm than the first, and a round tip.
            points, angle = [place(far, aside, deep)], 0.0
            for part, bend in zip((0.5, 0.38, 0.12), (*bends, 0)):
                angle += math.radians(bend) * curl
                far += long * part * math.cos(angle)
                deep += long * part * math.sin(angle)
                aside += spread * part
                points.append(place(far, aside, deep))
            return tube(points, [*radii, radii[-1] * 0.5], 5)
        lump = [ball(place(0.034, 0, 0), (0.0155, 0.037, 0.034), 3),
                tube([place(-0.012, 0, 0), place(0.022, 0, 0)], [0.019, 0.022], 8, flat=0.8)]
        fingers = [finger(0.018, 0.022, 0.003 + 0.008 * curl, 0.052, 0.03 - 0.034 * curl, [0.0105, 0.0098, 0.0088], (45, 80))]
        for aside, long in FINGERS:
            fingers.append(finger(0.05, aside, 0.0, 0.012 + long, aside * (0.2 - 0.2 * curl), [0.0084, 0.0082, 0.0076], (90, 130)))
        if curl > 0.7:
            # A fist is one lump: its fingers lie on each other and on the palm.
            whole = melt(lump + fingers, 0.004, 280, smooth=2)
        else:
            palm = melt(lump, 0.006, 100, smooth=2)
            whole = join([palm, *(outside(part, palm, 0.001) for part in fingers)])
        model.add(whole, who.skin, weights=only("Hand." + n))


# The bare head: the balls of the skull, the jaw and the nose, and the neck's two ends and how thick it is.
BARE = ((0, 1.6, 0.005), (0.118, 0.138, 0.128)), ((0, 1.545, 0.03), (0.088, 0.09, 0.098)), ((0, 1.578, 0.135), (0.018, 0.022, 0.024))
NECK = (0, 1.36, -0.015), (0, 1.5, 0.0), 0.05


def off(place):
    """How far a place is outside the bare head."""
    p = Vector(place)
    low, high, thick = NECK
    t = min(1.0, max(0.0, (p.y - low[1]) / (high[1] - low[1])))
    far = [(p - Vector(low).lerp(Vector(high), t)).length - thick]
    for centre, radii in BARE:
        out = p - Vector(centre)
        q = math.sqrt(sum((o / r) ** 2 for o, r in zip(out, radii)))
        far.append(out.length * (1 - 1 / max(q, 1e-6)))
    return min(far)


def band_at(who, z):
    """How high a band around the head of who is, from the forehead up to the back of the head: higher over curls."""
    return 1.666 + (0.022 if who.style == "curls" else 0.0) + 0.21 * z


def hair(who, hat=None, down=False, band=False):
    """
    The shapes of the hair on the head, each style's own, and where it grows close to the head,
    down to its own hairline; `down`: long hair falls to the shoulders; `band`: curls leave room
    for a band. Under a "scarf" it is the scarf.
    """
    if hat == "scarf":
        shape = [ball((0, 1.63, -0.02), (0.142, 0.155, 0.155), 4), ball((0, 1.7, -0.075), (0.125, 0.115, 0.12), 3)]
        grows = lambda x, y, z: y > (1.665 - 0.9 * max(0.0, abs(x) - 0.07) if z > 0.02 else 1.5)
    elif who.style == "ring":
        shape = [ball((0, 1.585, -0.02), (0.134, 0.09, 0.143), 4)]
        grows = lambda x, y, z: 1.525 < y < 1.655 and z < 0.05 - 0.5 * max(0.0, y - 1.58)
    elif who.style == "short":
        shape = [ball((0, 1.612, -0.008), (0.128, 0.146, 0.139), 4), ball((0, 1.7, 0.02), (0.098, 0.055, 0.108), 3)]
        grows = lambda x, y, z: y > (1.695 - 1.6 * max(0.0, abs(x) - 0.085) if z > 0.045 else 1.56 if z > 0.0 else 1.5)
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
            bump = middle + Vector((out.x * 0.158, out.y * 0.142, out.z * 0.15))
            if not band or abs(bump.y - band_at(who, bump.z)) > 0.05:
                shape.append(ball(tuple(bump), 0.042, 2))
        if band:
            # The band presses the curls down: a ring for it to lie on, and no bumps over it.
            ring = [(math.cos(a) * 0.168, 0.0, middle.z + math.sin(a) * 0.16) for a in (k * math.pi / 12 for k in range(24))]
            shape.append(tube([(x, band_at(who, z), z) for x, _, z in ring], 0.02, 6, closed=True))
        grows = lambda x, y, z: y > (1.685 - 0.9 * max(0.0, abs(x) - 0.07) if z > 0.03 else 1.52)
    else:
        shape = [ball((0, 1.617, -0.012), (0.139, 0.15, 0.147), 4), ball((0.05, 1.7, 0.06), (0.075, 0.045, 0.07), 3), ball((-0.045, 1.695, 0.065), (0.07, 0.045, 0.062), 3),
                 ball((0, 1.56, -0.07), (0.11, 0.1, 0.08), 3)]
        # The face is free up to the hairline, the ears are under the hair.
        grows = lambda x, y, z: y > (1.69 - 1.1 * max(0.0, abs(x) - 0.075) if z > 0.02 else 1.5)
    # Hair ends at its hairline: beyond it a shape is drawn into the head, and is gone when the two are melted.
    for part in shape:
        line = {v for e in bordered(part, lambda p: grows(*p)) for v in e.verts}
        for v in part.verts:
            if v not in line and not grows(v.co.x, v.co.z, -v.co.y):
                v.co = at(0, 1.6, 0).lerp(v.co, 0.45)
    if down:
        shape += [ball((0, 1.56, -0.075), (0.125, 0.12, 0.085), 3), ball((0, 1.45, -0.095), (0.125, 0.11, 0.06), 3), ball((0.02, 1.37, -0.1), (0.095, 0.07, 0.045), 3)]
        for s in (-1, 1):
            shape.append(tube([(s * 0.1, 1.68, 0.035), (s * 0.122, 1.6, 0.03), (s * 0.133, 1.53, 0.01), (s * 0.127, 1.44, -0.012), (s * 0.1, 1.36, -0.03)], [0.03, 0.036, 0.036, 0.034, 0.012], 8))
    return shape, grows


def head(model, who, hat=None, down=False, band=None):
    """
    Head, neck, face and hair, as one skin: hair is where its shapes stand out of the head and
    where it grows close to it, and the two colours meet in an edge of that skin. So there is no
    scalp under the hair to show through it, and no neck inside the collar. `hat`: "nightcap" or
    "scarf" over it; `down`: long hair falls to the shoulders; `band`: the colour of a band
    around the head, which is painted onto that skin.
    """
    blush = mix(who.skin, rgb(0xF07A6A), 0.5)
    shape, grows = hair(who, hat, down, band is not None)
    parts = [ball(*BARE[0], 3), ball(*BARE[1], 3), ball(*BARE[2], 2), tube(NECK[:2], NECK[2], 10)]
    if who.beard:
        parts.append(ball((0, 1.538, 0.028), (0.099, 0.092, 0.107), 4))
    # A nightcap is of the same skin: its brim around the head, the cap hanging to one side, a bobble at its end.
    brim = [(math.cos(a) * 0.137, 1.668 - 0.012 * math.sin(a), -0.008 + math.sin(a) * 0.142) for a in (k * math.pi / 9 for k in range(18))]
    bobble = Vector((0.2, 1.68, -0.04))
    if hat == "nightcap":
        parts += [tube([(0, 1.66, -0.01), (0, 1.74, -0.015), (0.02, 1.81, -0.03), (0.09, 1.845, -0.05), (0.17, 1.79, -0.05), (0.2, 1.7, -0.04)], [0.142, 0.122, 0.09, 0.062, 0.036, 0.012], 14),
                  tube(brim, 0.021, 7, closed=True), ball(tuple(bobble), 0.034, 2)]
    curly = who.style == "curls" and hat != "scarf"
    whole = melt(parts + shape, 0.013, 1150 + (240 if curly else 0) + (260 if down else 0) + (260 if hat == "nightcap" else 0), smooth=2 if curly else 3)

    def beside_neck(place):
        low, high, _ = NECK
        return math.hypot(place[0], place[2] - low[2] - (high[2] - low[2]) * (place[1] - low[1]) / (high[1] - low[1])) if place[1] < high[1] else 1.0
    # What is inside the collar goes. The neck ends right at the collar's top, which goes down into a well under it,
    # so that neither is sorted with the other; hair that hangs onto the shoulders ends a little under them.
    solid = whole.copy()
    whole = outside(whole, model.bm, lambda place: 0.0005 if beside_neck(place) < 0.075 else 0.01)
    model.sink_under(solid, lambda place: beside_neck(place) < 0.06)
    solid.free()
    cloth_at = model.moves_as(0.025)

    def weights(place):
        # The neck's foot stays on the collar when the head turns: it moves as the cloth it stands on, and
        # what is above it more and more as the head does.
        far = beside_neck(place)
        found = cloth_at(place) if far < 0.09 else None
        stays = (1 - ease(found[1] / 0.025)) * (1 - ease((far - 0.06) / 0.03)) if found else 0.0
        if stays <= 0:
            return {"Head": 1}
        whole = sum(found[0].values())
        return {"Head": 1 - stays, **{bone: stays * weight / whole for bone, weight in found[0].items()}}

    def white(place):
        # The brim, about its ring, and the bobble.
        p = Vector(place)
        a = math.atan2((p.z + 0.008) / 0.142, p.x / 0.137)
        ring = Vector((math.cos(a) * 0.137, 1.668 - 0.012 * math.sin(a), -0.008 + math.sin(a) * 0.142))
        return hat == "nightcap" and ((p - ring).length < 0.024 or (p - bobble).length < 0.036)

    def capped(place):
        return hat == "nightcap" and (place[1] > 1.668 or place[0] > 0.15)

    def shaved(place):
        x, y, z = place
        mouth = z > 0.05 and (x / 0.046) ** 2 + ((y - 1.521) / 0.021) ** 2 < 1
        return mouth or y > 1.545 + 0.5 * max(0.0, abs(x) - 0.03)

    def haired(place):
        if who.beard and place[2] > -0.01 and place[1] < 1.6:
            return not shaved(place) and off(place) > 0.004
        return grows(*place) or off(place) > 0.006

    def skin(place, normal):
        x, y, z = place
        warm = math.exp(-((abs(x) - 0.062) ** 2 + (y - 1.55) ** 2) / 0.0011) if z > 0.06 else 0.0
        return mix(who.skin, blush, warm)
    silk = who.slip
    grown = (lambda p, n: mix(silk[0], silk[1], 0.5 + 0.5 * math.sin(math.atan2(p[0], p[1] - 1.6) * 9 + p[2] * 20))) if hat == "scarf" else strands(who)

    def banded(place):
        return band is not None and abs(place[1] - band_at(who, place[2])) < 0.013
    wool = cloth(*who.night)

    def paint(p, n):
        return rgb(0xFFF6E3) if white(p) else wool(p, n) if capped(p) else band if banded(p) else grown(p, n) if haired(p) else skin(p, n)
    model.add(whole, paint, weights=weights, cuts=(haired, *((capped, white) if hat == "nightcap" else ()),
                    # A band is narrower than the triangles are wide: an edge for either of its sides.
                    *((lambda p, side=side: p[1] > band_at(who, p[2]) + side * 0.013) for side in ((-1, 1) if band else ()))))
    brow = 0.0085 if who.style == "ring" else 0.007 if who.beard else 0.0055
    dark = mix(who.hair, rgb(0x9A9CA8), 0.6) if who.style == "ring" else who.hair
    for side in (-1, 1):
        model.add(ball((side * 0.044, 1.6, 0.121), (0.0125, 0.018, 0.009), 1), rgb(0x2B2435), weights=only("Eyes"))
        model.add(tube([(side * 0.026, 1.64, 0.124), (side * 0.045, 1.647, 0.121), (side * 0.064, 1.64, 0.111)], [brow * 0.73, brow, brow * 0.55], 4), dark, weights=weights)
        if who.style in ("short", "ring") and hat != "scarf":
            model.add(ball((side * 0.121, 1.583, 0.0), (0.016, 0.03, 0.02), 2), mix(who.skin, blush, 0.35), weights=weights)
    if who.moustache:
        for side in (-1, 1):
            model.add(tube([(0.0, 1.54, 0.142), (side * 0.022, 1.537, 0.139), (side * 0.046, 1.524, 0.124), (side * 0.06, 1.522, 0.11)], [0.011, 0.014, 0.01, 0.003], 7), strands(who), weights=weights)
    out = 0.007 if who.beard else 0.0
    model.add(tube([(-0.03, 1.527, 0.12 + out), (-0.015, 1.519, 0.127 + out), (0, 1.5165, 0.129 + out), (0.015, 1.519, 0.127 + out), (0.03, 1.527, 0.12 + out)], [0.003, 0.0055, 0.006, 0.0055, 0.003], 4),
              who.lips, weights=weights)
    if hat == "scarf":
        for side in (-1, 1):
            model.add(ball((side * 0.035, 1.79, 0.075), (0.04, 0.022, 0.02), 2), silk[1], weights=weights)
        model.add(ball((0, 1.788, 0.082), (0.017, 0.018, 0.017), 1), silk[0], weights=weights)

def tied(model, hair, tie, colour, paint, weights, hair_weights=None):
    """
    Hair that stands off a head that is there already, a bun or a tail, with a band around where
    it leaves the head: the hair ends at the head's skin, and of the band only what is seen is
    kept. `tie(surface)` gives the band, `surface(place, towards)` being where a ray from a place
    meets the head.
    """
    model.bm.normal_update()
    tree = BVHTree.FromBMesh(model.bm)

    def surface(place, towards):
        hit = tree.ray_cast(at(*place), at(*towards))[0]
        return (hit.x, hit.z, -hit.y)
    band = tie(surface)
    # Hair, band and head move as one where they meet, so they are cut right at each other's skin.
    model.add(outside(hair, model.bm, 0.0005), paint, weights=hair_weights or weights)
    model.add(outside(band, model.bm, 0.0005), colour, weights=weights)


def bun(model, who):
    """A bun on the back of the head's top, sunk a little into the hair, and a band around its foot."""
    def band(surface):
        ring = [surface((math.cos(a) * 0.057, 2.2, -0.06 + math.sin(a) * 0.057), (0, -1, 0)) for a in (2 * math.pi * k / 12 for k in range(12))]
        return tube([(x, y + 0.005, z) for x, y, z in ring], 0.011, 6, closed=True)
    model.bm.normal_update()
    top = BVHTree.FromBMesh(model.bm).ray_cast(at(0, 2.2, -0.06), at(0, -1, 0))[0].z
    tied(model, ball((0, top + 0.043, -0.06), (0.07, 0.062, 0.068), 2), band, rgb(0xF2B84B), strands(who), only("Head"))


def glasses(model, who):
    colour = rgb(0x3F4A6A) if who.glasses == "always" else rgb(0xC98A4B)
    for s in (-1, 1):
        model.add(tube([(s * 0.046 + math.cos(a) * 0.031, 1.597 + math.sin(a) * 0.031, 0.136 - abs(s * 0.046 + math.cos(a) * 0.031) * 0.12) for a in (k * math.pi / 5 for k in range(11))], 0.0042, 4, capped=False),
                  colour, weights=only("Head"))
        model.add(tube([(s * 0.077, 1.6, 0.126), (s * 0.118, 1.6, 0.06), (s * 0.126, 1.598, 0.0)], 0.0036, 4), colour, weights=only("Head"))
    model.add(tube([(-0.016, 1.603, 0.136), (0.016, 1.603, 0.136)], 0.0036, 4), colour, weights=only("Head"))


def front(model, y):
    """How far the cloth on so far reaches to the front in the middle, at a height."""
    tree = BVHTree.FromBMesh(model.bm)
    hit = tree.ray_cast(at(0, y, 1), at(0, 0, -1))[0]
    return -hit.y


def pyjamas(model, who, body):
    """A wide top with a collar and buttons, and wide trousers."""
    dressed(model, who, body, cloth(*who.night), cloth(*who.night), rgb(0xFFF6E3), loose=0.016, wide=0.009, hem=0.955)
    for y, bone in ((1.33, "Chest"), (1.23, "Chest"), (1.13, "Spine")):
        model.add(ball((0, y, front(model, y)), (0.011, 0.011, 0.007), 1), rgb(0xFFF6E3), weights=only(bone))


def night_head(model, who):
    head(model, who, hat={"curls": "scarf", "ring": "nightcap"}.get(who.style), down=who.style == "long")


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
