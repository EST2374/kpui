#!/usr/bin/env python3
"""Writes the Lottie files that LottieSkottieTest draws with kpui and with Skia's Skottie.

Each file shows a part of the format the way After Effects' exporter writes it: shapes with
eased keyframes, a path that changes its shape, trim paths, a repeater, parents, a position on a
curve, held keyframes, precompositions with their time moved, stretched and remapped, gradients,
dashes, the ends and corners of strokes, masks, track mattes and layers that start elsewhere than
at frame 0.

    python3 kpui-core/scripts/lottie_samples.py

rewrites kpui-core/src/desktopTest/resources/lottie/*.json.
"""
import json
import os

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "desktopTest", "resources", "lottie")

EASE = {"o": {"x": [0.33], "y": [0]}, "i": {"x": [0.67], "y": [1]}}
LINEAR = {"o": {"x": [0], "y": [0]}, "i": {"x": [1], "y": [1]}}


def fixed(*values):
    return {"a": 0, "k": values[0] if len(values) == 1 else list(values)}


def moving(*keys, ease=EASE):
    """keys: (frame, value) pairs; every key but the last eases to the next."""
    out = []
    for index, (t, v) in enumerate(keys):
        key = {"t": t, "s": v if isinstance(v, list) else [v]}
        if index < len(keys) - 1:
            key.update(ease)
        out.append(key)
    return {"a": 1, "k": out}


def transform(p=(0, 0), a=(0, 0), s=(100, 100), r=0, o=100):
    return {"ty": "tr", "p": fixed(*p), "a": fixed(*a), "s": fixed(*s), "r": fixed(r), "o": fixed(o)}


def layer_transform(**parts):
    tr = transform(**parts)
    del tr["ty"]
    return tr


def group(*items, tr=None):
    return {"ty": "gr", "it": list(items) + [tr or transform()]}


def fill(r, g, b, o=100, c=None):
    return {"ty": "fl", "c": c or fixed(r, g, b, 1), "o": fixed(o), "r": 1}


def stroke(r, g, b, w, o=100):
    return {"ty": "st", "c": fixed(r, g, b, 1), "o": fixed(o), "w": fixed(w), "lc": 2, "lj": 2}


def shape_layer(index, name, shapes, ks, ip=0, op=600, parent=None, st=0):
    layer = {"ddd": 0, "ind": index, "ty": 4, "nm": name, "sr": 1, "ks": ks, "ao": 0,
             "shapes": shapes, "ip": ip, "op": op, "st": st, "bm": 0}
    if parent is not None:
        layer["parent"] = parent
    return layer


def solid(index, color, w, h):
    return {"ddd": 0, "ind": index, "ty": 1, "nm": "background", "sr": 1, "ks": layer_transform(),
            "ao": 0, "sw": w, "sh": h, "sc": color, "ip": 0, "op": 600, "st": 0, "bm": 0}


def comp(name, w, h, layers, op=60, assets=()):
    return {"v": "5.7.4", "fr": 30, "ip": 0, "op": op, "w": w, "h": h, "nm": name, "ddd": 0,
            "assets": list(assets), "layers": layers}


def blob(scale):
    """A closed path of four points with curved sides, wider as `scale` grows."""
    v = [[0, -40 * scale], [50, 0], [0, 40], [-50 * scale, 0]]
    i = [[-25, 0], [0, -25 * scale], [25, 0], [0, 25]]
    o = [[25, 0], [0, 25 * scale], [-25, 0], [0, -25]]
    return {"i": i, "o": o, "v": v, "c": True}


def shapes():
    rect = group(
        {"ty": "rc", "d": 1, "p": fixed(0, 0), "s": fixed(70, 50), "r": fixed(12)},
        fill(0, 0, 0, c=moving((0, [0.91, 0.34, 0.31, 1]), (40, [0.25, 0.49, 0.84, 1]))),
        tr={"ty": "tr", "p": fixed(60, 60), "a": fixed(0, 0), "s": fixed(100, 100),
            "r": moving((0, 0), (45, 90)), "o": fixed(100)},
    )
    ellipse = group(
        {"ty": "el", "d": 1, "p": fixed(0, 0), "s": fixed(60, 60)},
        stroke(0.31, 0.64, 0.48, 6),
        tr={"ty": "tr", "p": fixed(140, 60), "a": fixed(0, 0),
            "s": moving((0, [50, 50]), (30, [120, 90]), (59, [80, 80])), "r": fixed(0), "o": fixed(100)},
    )
    star = group(
        {"ty": "sr", "sy": 1, "d": 1, "pt": fixed(5), "p": fixed(0, 0), "r": moving((0, 0), (59, 72)),
         "ir": fixed(14), "is": fixed(0), "or": fixed(34), "os": fixed(0)},
        fill(0.94, 0.71, 0.25),
        tr=transform(p=(60, 145)),
    )
    polygon = group(
        {"ty": "sr", "sy": 2, "d": 1, "pt": fixed(6), "p": fixed(0, 0), "r": fixed(0),
         "or": moving((0, 20), (30, 34), (59, 24)), "os": fixed(0)},
        stroke(0.54, 0.38, 0.79, 5),
        tr=transform(p=(140, 145)),
    )
    morph = group(
        {"ty": "sh", "d": 1, "ks": {"a": 1, "k": [
            {"t": 0, "s": [blob(0.5)], **EASE}, {"t": 40, "s": [blob(1.2)]}]}},
        fill(0.2, 0.2, 0.25, o=70),
        tr=transform(p=(100, 100), s=(60, 60)),
    )
    layers = [
        shape_layer(1, "morph", [morph], layer_transform()),
        shape_layer(2, "polygon", [polygon], layer_transform()),
        shape_layer(3, "star", [star], layer_transform()),
        shape_layer(4, "ellipse", [ellipse], layer_transform()),
        shape_layer(5, "rect", [rect], layer_transform()),
        solid(6, "#f4f1ea", 200, 200),
    ]
    return comp("shapes", 200, 200, layers)


def trim():
    wave = {"ty": "sh", "d": 1, "ks": fixed({"i": [[0, 0], [-30, 0], [-30, 0]], "o": [[30, 0], [30, 0], [0, 0]],
                                              "v": [[20, 60], [100, 20], [180, 60]], "c": False})}
    line = group(
        wave,
        stroke(0.25, 0.49, 0.84, 8),
        {"ty": "tm", "s": fixed(0), "e": moving((0, 0), (40, 100)), "o": fixed(0), "m": 1},
    )
    rings = group(
        group({"ty": "el", "d": 1, "p": fixed(60, 140), "s": fixed(60, 60)}),
        group({"ty": "el", "d": 1, "p": fixed(140, 140), "s": fixed(60, 60)}),
        stroke(0.91, 0.34, 0.31, 6),
        {"ty": "tm", "s": moving((0, 0), (59, 40)), "e": moving((0, 30), (59, 100)), "o": moving((0, 0), (59, 120)), "m": 2},
    )
    circle = group(
        {"ty": "el", "d": 1, "p": fixed(100, 100), "s": fixed(30, 30)},
        stroke(0.31, 0.64, 0.48, 5),
        {"ty": "tm", "s": fixed(10), "e": fixed(70), "o": moving((0, 0), (59, 360), ease=LINEAR), "m": 1},
    )
    layers = [shape_layer(1, "line", [line, rings, circle], layer_transform()), solid(2, "#ffffff", 200, 200)]
    return comp("trim", 200, 200, layers)


def repeat():
    petal = group(
        {"ty": "rc", "d": 1, "p": fixed(0, -45), "s": fixed(14, 36), "r": fixed(7)},
        fill(0.25, 0.49, 0.84),
        {"ty": "rp", "c": fixed(8), "o": fixed(0), "m": 1,
         "tr": {"ty": "tr", "p": fixed(0, 0), "a": fixed(0, 0), "s": fixed(100, 100), "r": fixed(45),
                "so": fixed(100), "eo": fixed(30)}},
        tr=transform(p=(0, 0)),
    )
    # A null layer that turns, and a flower that hangs from it.
    pivot = {"ddd": 0, "ind": 1, "ty": 3, "nm": "pivot", "sr": 1, "ao": 0,
             "ks": {"p": fixed(100, 100), "a": fixed(0, 0), "s": fixed(100, 100),
                    "r": moving((0, 0), (59, 90)), "o": fixed(100)},
             "ip": 0, "op": 600, "st": 0, "bm": 0}
    flower = shape_layer(2, "flower", [petal], layer_transform(p=(0, 0), s=(90, 90)), parent=1)
    # A dot that moves along a curve, and one that jumps (held keyframes).
    curve = {"a": 1, "k": [
        {"t": 0, "s": [30, 170], "to": [40, -120], "ti": [-40, -120], **EASE},
        {"t": 50, "s": [170, 170]}]}
    dot = shape_layer(3, "dot", [group({"ty": "el", "d": 1, "p": fixed(0, 0), "s": fixed(18, 18)}, fill(0.91, 0.34, 0.31))],
                      {"p": curve, "a": fixed(0, 0), "s": fixed(100, 100), "r": fixed(0), "o": fixed(100)})
    held = {"a": 1, "k": [{"t": 0, "s": [20, 20], "h": 1}, {"t": 20, "s": [100, 20], "h": 1}, {"t": 40, "s": [180, 20]}]}
    jumper = shape_layer(4, "jumper", [group({"ty": "rc", "d": 1, "p": fixed(0, 0), "s": fixed(16, 16), "r": fixed(0)},
                                             fill(0.31, 0.64, 0.48))],
                         {"p": held, "a": fixed(0, 0), "s": fixed(100, 100), "r": fixed(0), "o": fixed(100)})
    faded = shape_layer(5, "faded", [group({"ty": "rc", "d": 1, "p": fixed(170, 100), "s": fixed(40, 120), "r": fixed(0)},
                                           fill(0.94, 0.71, 0.25), tr=transform(o=60))],
                        layer_transform())
    layers = [dot, jumper, flower, pivot, faded, solid(6, "#ffffff", 200, 200)]
    return comp("repeat", 200, 200, layers)


def precomp():
    ball = shape_layer(1, "ball", [group({"ty": "el", "d": 1, "p": fixed(0, 0), "s": fixed(30, 30)}, fill(0.91, 0.34, 0.31))],
                       {"p": moving((0, [15, 50]), (30, [85, 50])), "a": fixed(0, 0), "s": fixed(100, 100),
                        "r": fixed(0), "o": fixed(100)})
    asset = {"id": "comp_ball", "layers": [ball]}

    def use(index, y, st=0, sr=1, tm=None, opacity=100):
        layer = {"ddd": 0, "ind": index, "ty": 0, "nm": f"ball {index}", "refId": "comp_ball", "sr": sr, "ao": 0,
                 "ks": layer_transform(p=(50, y), o=opacity), "w": 100, "h": 100, "ip": 0, "op": 600, "st": st, "bm": 0}
        if tm is not None:
            layer["tm"] = tm
        return layer

    layers = [
        use(1, 0),
        use(2, 50, st=15),
        use(3, 100, sr=2, opacity=60),
        use(4, 150, tm=moving((0, 1.0), (59, 0.0), ease=LINEAR)),
        solid(5, "#ffffff", 200, 250),
    ]
    return comp("precomp", 200, 250, layers, assets=[asset])


def gradient(kind, start, end, colors, opacities=(), o=100, **line):
    """kind: gf or gs; colors: (offset, r, g, b); opacities: (offset, value)."""
    flat = [v for stop in colors for v in stop] + [v for stop in opacities for v in stop]
    return {"ty": kind, "o": fixed(o), "r": 1, "g": {"p": len(colors), "k": fixed(flat)},
            "s": start, "e": end, "t": line.pop("t", 1), **line}


def circle(x, y, d):
    return {"ty": "el", "d": 1, "p": fixed(x, y), "s": fixed(d, d)}


def box(x, y, w, h, r=0):
    return {"ty": "rc", "d": 1, "p": fixed(x, y), "s": fixed(w, h), "r": fixed(r)}


def polyline(*points, closed=False):
    zero = [[0, 0]] * len(points)
    return {"ty": "sh", "d": 1, "ks": fixed({"i": zero, "o": zero, "v": [list(p) for p in points], "c": closed})}


SUNSET = ((0, 0.98, 0.78, 0.3), (0.5, 0.91, 0.34, 0.31), (1, 0.35, 0.2, 0.55))


def gradients():
    linear = group(
        box(0, 0, 80, 60, 10),
        gradient("gf", moving((0, [-40, -30]), (59, [40, -30])), fixed(40, 30), SUNSET),
        tr=transform(p=(55, 45), r=20),
    )
    radial = group(
        circle(0, 0, 80),
        gradient("gf", fixed(-10, -10), fixed(35, 10), SUNSET, t=2),
        tr={"ty": "tr", "p": fixed(150, 45), "a": fixed(0, 0), "s": moving((0, [100, 100]), (59, [110, 60])),
            "r": fixed(30), "o": fixed(100)},
    )
    fading = group(
        box(0, 0, 90, 60),
        gradient("gf", fixed(-45, 0), fixed(45, 0), ((0, 0.25, 0.49, 0.84), (1, 0.31, 0.64, 0.48)),
                 ((0, 1), (0.3, 0.2), (0.7, 1), (1, 0)), o=80),
        tr=transform(p=(55, 145)),
    )
    ring = group(
        circle(0, 0, 60),
        gradient("gs", fixed(-30, -30), fixed(30, 30), ((0, 0.25, 0.49, 0.84), (0.49, 0.25, 0.49, 0.84), (0.51, 0.94, 0.71, 0.25), (1, 0.91, 0.34, 0.31)),
                 w=fixed(12), lc=1, lj=1, ml=4),
        {"ty": "tm", "s": fixed(0), "e": moving((0, 100), (59, 40)), "o": fixed(20), "m": 1},
        tr=transform(p=(150, 145)),
    )
    layers = [shape_layer(1, "gradients", [linear, radial, fading, ring], layer_transform()), solid(2, "#f4f1ea", 200, 200)]
    return comp("gradients", 200, 200, layers)


def strokes():
    def line(points, w, lc, lj, color, closed=False, **more):
        return group(polyline(*points, closed=closed),
                     {**stroke(*color, w), "lc": lc, "lj": lj, "ml": 4, **more})

    def dashes(*lengths, offset=None):
        names = ("d", "g") * len(lengths)
        out = [{"n": n, "nm": "dash", "v": fixed(v)} for n, v in zip(names, lengths)]
        return out + [{"n": "o", "nm": "offset", "v": offset or fixed(0)}]

    blue, red, green = (0.25, 0.49, 0.84), (0.91, 0.34, 0.31), (0.31, 0.64, 0.48)
    zigzag = lambda y: [(20, y + 20), (45, y), (70, y + 20), (80, y - 8)]
    parts = [
        line(zigzag(20), 10, 1, 1, blue),
        line(zigzag(65), 10, 3, 3, red),
        line(zigzag(110), 10, 2, 2, green),
        line([(20, 160), (75, 150), (60, 185)], 9, 1, 1, blue, closed=True),
        line([(110, 20), (185, 20)], 8, 1, 1, red, d=dashes(14, 6, offset=moving((0, 0), (59, 40), ease=LINEAR))),
        line([(110, 38), (185, 38)], 8, 2, 2, red, d=dashes(0, 12)),
        line([(110, 56), (185, 56)], 6, 3, 1, red, d=dashes(10, 14, 2, 14)),
        group(circle(148, 105, 60), {**stroke(*green, 7), "lc": 1, "lj": 1, "ml": 4,
                                     "d": dashes(12, 8, 4, offset=moving((0, 0), (59, 60), ease=LINEAR))}),
        group(box(148, 168, 70, 36, 8), {**stroke(*blue, 5), "lc": 1, "lj": 1, "ml": 4, "d": dashes(9, 5)}),
    ]
    layers = [shape_layer(1, "strokes", parts, layer_transform()), solid(2, "#ffffff", 200, 200)]
    return comp("strokes", 200, 200, layers)


def mask(mode, points, handles=None, inv=False, o=None):
    """A mask along `points`; `handles` is how far a circle's vertices reach, None for straight sides."""
    n = len(points)
    if handles is None:
        i = o_ = [[0, 0]] * n
    else:
        k = handles * 0.5523
        o_ = [[k, 0], [0, k], [-k, 0], [0, -k]]
        i = [[-k, 0], [0, -k], [k, 0], [0, k]]
    return {"inv": inv, "mode": mode, "pt": fixed({"i": i, "o": o_, "v": [list(p) for p in points], "c": True}),
            "o": o or fixed(100), "x": fixed(0), "nm": "Mask"}


def round_mask(mode, x, y, r, **more):
    return mask(mode, [(x, y - r), (x + r, y), (x, y + r), (x - r, y)], handles=r, **more)


def masks():
    stripes = [group(box(0, -40 + 16 * k, 100, 9), tr=transform(r=20)) for k in range(6)]

    def tile(index, x, y, *cut, **more):
        body = [group(*stripes, fill(0.91, 0.34, 0.31)), group(box(0, 0, 90, 90), fill(0.25, 0.49, 0.84))]
        layer = shape_layer(index, f"tile {index}", body, layer_transform(p=(x, y), **more))
        layer["hasMask"] = True
        layer["masksProperties"] = list(cut)
        return layer

    square = [(-30, -30), (30, -30), (30, 30), (-30, 30)]
    layers = [
        tile(1, 50, 50, round_mask("a", 0, 0, 36), r=15),
        tile(2, 150, 50, round_mask("a", -14, 0, 24), round_mask("a", 14, 0, 24)),
        tile(3, 50, 150, mask("a", square), round_mask("s", 10, 10, 20)),
        tile(4, 150, 150, mask("a", square), round_mask("i", 14, 0, 30)),
        tile(5, 250, 50, round_mask("s", 0, 0, 24)),
        tile(6, 250, 150, round_mask("a", 0, 0, 24, inv=True, o=moving((0, 100), (59, 30)))),
        tile(7, 350, 50, round_mask("f", 0, 0, 30)),
        tile(8, 350, 150, round_mask("f", -20, 0, 18), round_mask("f", 20, 0, 18)),
        solid(9, "#ffffff", 400, 200),
    ]
    return comp("masks", 400, 200, layers)


def mattes():
    def pair(index, x, y, tt, matte_shapes, shown=None):
        matte = shape_layer(index, "matte", matte_shapes, layer_transform(p=(x, y)))
        matte["td"] = 1
        shown = shown or [group(box(0, 0, 90, 90), gradient("gf", fixed(-45, -45), fixed(45, 45), SUNSET))]
        layer = shape_layer(index + 1, "shown", shown, layer_transform(p=(x, y), r=10))
        layer["tt"] = tt
        return [matte, layer]

    star = {"ty": "sr", "sy": 1, "d": 1, "pt": fixed(5), "p": fixed(0, 0), "r": moving((0, 0), (59, 72)),
            "ir": fixed(18), "is": fixed(0), "or": fixed(42), "os": fixed(0)}
    ring = {**stroke(0, 0, 0, 14), "lc": 1, "lj": 1, "ml": 4}
    layers = [
        *pair(1, 50, 50, 1, [group(star, fill(0, 0, 0))]),
        *pair(3, 150, 50, 2, [group(star, fill(0, 0, 0))]),
        *pair(5, 50, 150, 3, [group(circle(8, 0, 30), fill(0, 0, 0)), group(circle(0, 0, 80), fill(1, 1, 1))]),
        *pair(7, 150, 150, 1, [group(circle(0, 0, 60), ring)],
              [group(box(0, 0, 90, 90, 20), fill(0.31, 0.64, 0.48)), ]),
        *pair(9, 250, 50, 4, [group(circle(0, 0, 60), fill(1, 1, 1))]),
        solid(20, "#f4f1ea", 400, 200),
    ]
    # An inverted matte that is a whole solid cut by its own masks, and one that is masked twice.
    cut = [*pair(12, 350, 50, 2, [group(box(0, 0, 300, 300), fill(1, 1, 1))]),
           *pair(14, 350, 150, 2, [group(box(0, 0, 300, 300), fill(1, 1, 1))])]
    cut[0].update(hasMask=True, masksProperties=[round_mask("a", -12, 0, 18), round_mask("a", 12, 0, 18)])
    cut[2].update(hasMask=True, masksProperties=[round_mask("a", 0, 0, 30), round_mask("s", 0, 0, 15)])
    layers = cut + layers
    # A precomposition as the matte of another, turned so that its edges are no upright box.
    asset = {"id": "bars", "layers": [shape_layer(1, "bars", [
        group(box(20 + 25 * k, 50, 15, 90), fill(0.2, 0.2, 0.25)) for k in range(4)], layer_transform())]}
    bars = {"ddd": 0, "ty": 0, "refId": "bars", "sr": 1, "ao": 0, "w": 100, "h": 100, "ip": 0, "op": 600, "st": 0, "bm": 0}
    matte = {**bars, "ind": 16, "nm": "matte", "td": 1, "ks": layer_transform(p=(250, 150), a=(50, 50), s=(80, 80), r=30)}
    shown = {**bars, "ind": 17, "nm": "shown", "tt": 1, "ks": layer_transform(p=(250, 150), a=(50, 50), s=(90, 90), r=-45)}
    return comp("mattes", 400, 200, [matte, shown] + layers, assets=[asset])


def starts():
    """Layers whose start is not 0, as cutting and moving them in After Effects leaves them."""
    body = [group(circle(0, 0, 40), fill(0.91, 0.34, 0.31)), group(box(0, 0, 60, 60), fill(0.25, 0.49, 0.84))]
    slide = {**layer_transform(), "p": moving((0, [40, 40]), (59, [160, 40])), "r": moving((0, 0), (59, 90))}
    early = shape_layer(1, "early", body, slide, st=-180)
    trimmed = shape_layer(2, "late", [group({"ty": "el", "d": 1, "p": fixed(0, 0), "s": moving((0, [20, 20]), (59, [70, 70]))},
                                            {"ty": "tm", "s": fixed(0), "e": moving((0, 10), (50, 100)), "o": fixed(0), "m": 1},
                                            stroke(0.2, 0.2, 0.25, 8))],
                          layer_transform(p=(50, 120)), st=25)
    cut = shape_layer(3, "cut", body, {**layer_transform(p=(150, 120)), "o": moving((0, 100), (59, 30))}, st=-40)
    cut["hasMask"] = True
    cut["masksProperties"] = [round_mask("a", 0, 0, 26, o=moving((0, 100), (59, 40)))]
    child = shape_layer(4, "child", [group(circle(0, 45, 14), fill(0.31, 0.64, 0.48))], layer_transform(), parent=1, st=12)
    # Its own keyframes stand in the outer time, what is inside it begins with its start.
    ball = shape_layer(1, "ball", [group(circle(0, 0, 24), fill(0.94, 0.71, 0.25))],
                       {**layer_transform(), "p": moving((0, [15, 20]), (30, [85, 20]))}, st=-7)
    inside = {"ddd": 0, "ind": 5, "ty": 0, "nm": "inside", "refId": "ball", "sr": 1, "ao": 0, "w": 100, "h": 40,
              "ks": {**layer_transform(), "p": moving((0, [0, 160]), (59, [100, 160]))}, "ip": 0, "op": 600, "st": 15, "bm": 0}
    return comp("starts", 200, 200, [early, trimmed, cut, child, inside, solid(6, "#ffffff", 200, 200)],
                assets=[{"id": "ball", "layers": [ball]}])


def main():
    os.makedirs(OUT, exist_ok=True)
    for make in (shapes, trim, repeat, precomp, gradients, strokes, masks, mattes, starts):
        data = make()
        with open(os.path.join(OUT, data["nm"] + ".json"), "w") as f:
            json.dump(data, f, separators=(",", ":"))
            f.write("\n")


if __name__ == "__main__":
    main()
