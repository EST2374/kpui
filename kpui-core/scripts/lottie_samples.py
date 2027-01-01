#!/usr/bin/env python3
"""Writes the Lottie files that LottieSkottieTest draws with kpui and with Skia's Skottie.

Each file shows a part of the format the way After Effects' exporter writes it: shapes with
eased keyframes, a path that changes its shape, trim paths, a repeater, parents, a position on a
curve, held keyframes, precompositions with their time moved, stretched and remapped, gradients,
dashes, the ends and corners of strokes, masks, track mattes, layers that start elsewhere than
at frame 0, text with the shapes of its letters, which are drawn by hand here: no font's, fills by
the even-odd rule, merged paths, blend modes, effects, soft masks and shadows, also of images, and mattes
that are images or gradients, and blurs in one direction.

    python3 kpui-core/scripts/lottie_samples.py

rewrites kpui-core/src/desktopTest/resources/lottie/*.json.
"""
import base64
import json
import math
import os
import struct
import zlib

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


def outline(*contours):
    """A letter's contours: lists of points joined by straight lines."""
    return [{"ty": "gr", "it": [
        {"ty": "sh", "ks": fixed({"i": [[0, 0]] * len(c), "o": [[0, 0]] * len(c), "v": [list(p) for p in c], "c": True})}
        for c in contours]}]


def round_letter():
    """An O: a ring of two ellipses, the inner one the other way round so that it is a hole."""
    def ring(rx, ry, way):
        k = 0.5523
        v = [[34, -35 - ry], [34 + way * rx, -35], [34, -35 + ry], [34 - way * rx, -35]]
        o = [[way * rx * k, 0], [0, ry * k], [-way * rx * k, 0], [0, -ry * k]]
        return {"ty": "sh", "ks": fixed({"i": [[-x, -y] for x, y in o], "o": o, "v": v, "c": True})}
    return [{"ty": "gr", "it": [ring(30, 36, 1), ring(17, 23, -1)]}]


LETTERS = {
    "A": (66, outline([(2, 0), (26, -70), (40, -70), (64, 0), (50, 0), (45, -16), (21, -16), (16, 0)],
                      [(25, -28), (41, -28), (33, -52)])),
    "I": (28, outline([(7, 0), (21, 0), (21, -70), (7, -70)])),
    "L": (52, outline([(7, 0), (48, 0), (48, -13), (21, -13), (21, -70), (7, -70)])),
    "O": (68, round_letter()),
    "T": (58, outline([(22, 0), (36, 0), (36, -57), (56, -57), (56, -70), (2, -70), (2, -57), (22, -57)])),
    " ": (30, []),
}


def with_letters(data):
    data["fonts"] = {"list": [{"fName": "Sample-Bold", "fFamily": "Sample", "fStyle": "Bold", "ascent": 72}]}
    data["chars"] = [{"ch": ch, "size": 30, "style": "Bold", "w": w, "fFamily": "Sample", "data": {"shapes": shapes}}
                     for ch, (w, shapes) in LETTERS.items()]
    return data


def says(text, size=30, color=(0.2, 0.2, 0.25), j=0, tr=0, lh=None, **more):
    return {"s": size, "f": "Sample-Bold", "t": text, "ca": 0, "j": j, "tr": tr, "lh": lh or size * 1.2, "ls": 0,
            "fc": list(color), **more}


def text_layer(index, documents, ks, animators=(), grouping=1, alignment=(0, 0)):
    keys = [{"s": d, "t": t} for t, d in documents] if isinstance(documents, list) else [{"s": documents, "t": 0}]
    return {"ddd": 0, "ind": index, "ty": 5, "nm": "text", "sr": 1, "ks": ks, "ao": 0, "ip": 0, "op": 600, "st": 0, "bm": 0,
            "t": {"d": {"k": keys}, "p": {}, "m": {"g": grouping, "a": fixed(*alignment)}, "a": list(animators)}}


def animator(moves, shape=1, based=1, start=None, end=None, offset=None, amount=None, **more):
    return {"nm": "animator", "a": moves, "s": {
        "t": 0, "xe": fixed(0), "ne": fixed(0), "a": amount or fixed(100), "b": based, "rn": 0, "sh": shape, "sm": fixed(100),
        "r": 1, "s": start or fixed(0), "e": end or fixed(100), "o": offset or fixed(0), **more}}


def text():
    """What texts look like without an animator: how lines are set, wrapped and stroked."""
    red, blue = (0.91, 0.34, 0.31), (0.25, 0.49, 0.84)
    layers = [
        text_layer(1, says("TOLL\rIL A", 26), layer_transform(p=(10, 30))),
        text_layer(2, says("TOLL\rIL A", 26, red, j=1), layer_transform(p=(200, 30))),
        text_layer(3, says("TOLL\rIL A", 26, blue, j=2), layer_transform(p=(300, 30))),
        text_layer(4, says("A LOT TO TILT", 22, sz=[110, 90], ps=[0, 0]), layer_transform(p=(10, 90))),
        text_layer(5, says("A LOT TO TILT", 22, red, j=2, lh=30, sz=[110, 90], ps=[-55, -45]), layer_transform(p=(200, 135))),
        text_layer(6, says("LOT", 34, (1, 1, 1), sc=list(blue), sw=5, of=False), layer_transform(p=(275, 120))),
        text_layer(7, says("LOT", 34, (0.94, 0.71, 0.25), sc=list(blue), sw=3, of=True),
                   {**layer_transform(p=(330, 165), a=(35, -12)), "r": moving((0, 0), (59, 40)), "s": moving((0, [100, 100]), (59, [130, 80]))}),
        text_layer(8, [(0, says("ALL", 18)), (20, says("TOTAL", 18, red)), (40, says("", 18))], layer_transform(p=(180, 90), o=70)),
    ]
    return with_letters(comp("text", 400, 200, layers + [solid(20, "#ffffff", 400, 200)]))


def letters():
    """Animators that move the letters of a text apart: the shapes of a selector and what it counts.

    Skottie knows nothing of an animator's skew and anchor, of a text's tracking, nor of the
    height that its letters are aligned by; LottieTest has those.
    """
    blue = (0.25, 0.49, 0.84)
    through = moving((0, 0), (59, 100))
    layers = [
        text_layer(1, says("TOTAL LOT", 24), layer_transform(p=(10, 30)),
                   [animator({"p": fixed(0, 40), "o": fixed(0)}, start=through)]),
        text_layer(2, says("TOTAL LOT", 24, blue), layer_transform(p=(210, 30)),
                   [animator({"s": fixed(30, 30), "r": fixed(90)}, shape=2, ne=fixed(40), xe=fixed(30), offset=moving((0, -100), (59, 100)))]),
        text_layer(3, says("TOTAL LOT", 24), layer_transform(p=(10, 75)),
                   [animator({"p": fixed(0, -14), "fc": fixed(0.91, 0.34, 0.31, 1)}, shape=4, start=fixed(0), end=fixed(60),
                             offset=moving((0, -30), (59, 70)))]),
        text_layer(4, says("TOTAL LOT", 24, blue, j=2), layer_transform(p=(290, 75)),
                   [animator({"t": moving((0, 0), (59, 9))})]),
        text_layer(5, says("AT LIL TOT", 24), layer_transform(p=(10, 120)),
                   [animator({"p": fixed(0, 30), "r": fixed(-20)}, based=3, start=through)], grouping=2),
        text_layer(6, says("IL LOT", 24, blue, sc=[0.94, 0.71, 0.25], sw=2, of=True), layer_transform(p=(210, 120)),
                   [animator({"o": fixed(20)}, shape=5, start=fixed(20), end=fixed(80)),
                    animator({"p": fixed(6, 8), "o": fixed(100)}, shape=3, offset=through)]),
        text_layer(7, says("TOTAL LOT", 24), layer_transform(p=(10, 170)),
                   [animator({"p": fixed(0, 20)}, shape=6),
                    animator({"s": fixed(150, 100)}, based=2, r=2, start=fixed(2), end=moving((0, 2), (59, 7)))]),
        text_layer(8, says("LIT", 40, blue), layer_transform(p=(230, 175)),
                   [animator({"r": fixed(60), "o": fixed(60)}, amount=moving((0, 0), (59, 100)))], alignment=(60, 0)),
    ]
    return with_letters(comp("letters", 400, 200, layers + [solid(20, "#ffffff", 400, 200)]))


def text_path():
    """Texts along a path: from the left, the right and the middle, round a circle, on one that bends, and past its ends."""
    red, blue = (0.91, 0.34, 0.31), (0.25, 0.49, 0.84)

    def along(layer, pt, first=0, last=0, turning=1, back=0):
        """`layer` along the path `pt`, which is a mask of it that cuts nothing."""
        layer["hasMask"] = True
        layer["masksProperties"] = [{"inv": False, "mode": "n", "pt": pt, "o": fixed(100), "x": fixed(0), "nm": "Path"}]
        still = lambda v: v if isinstance(v, dict) else fixed(v)
        layer["t"]["p"] = {"m": 0, "f": still(first), "l": still(last), "a": fixed(0), "p": fixed(turning), "r": fixed(back)}
        return layer

    def wave(high):
        return {"i": [[-30, 0], [-30, 0], [-30, 0]], "o": [[30, 0], [30, 0], [30, 0]],
                "v": [[0, 0], [80, -high], [160, 0]], "c": False}

    ring = round_mask("n", 0, 0, 34)["pt"]
    bends = {"a": 1, "k": [{"t": 0, "s": [wave(40)], **EASE}, {"t": 59, "s": [wave(-30)]}]}
    layers = [
        along(text_layer(1, says("TOTAL LOT", 22), layer_transform(p=(20, 60))), fixed(wave(40)), first=moving((0, 0), (59, 90))),
        along(text_layer(2, says("TOTAL LOT", 22, red, j=1), layer_transform(p=(220, 60))), fixed(wave(40)), last=-10),
        along(text_layer(3, says("TOTAL LOT", 22, blue, j=2), layer_transform(p=(20, 120))), bends),
        along(text_layer(4, says("A LOT TO TILT", 18, red), layer_transform(p=(250, 140))), ring, first=moving((0, 0), (59, -100))),
        along(text_layer(5, says("TOLL TILL", 18, blue), layer_transform(p=(350, 140))), ring, back=1),
        along(text_layer(6, says("TOTAL", 22), layer_transform(p=(20, 190))), fixed(wave(30)), turning=0, first=20),
        along(text_layer(7, says("LIT", 22, red), layer_transform(p=(20, 190)),
                         [animator({"p": fixed(0, -12), "r": fixed(40)}, start=moving((0, 0), (59, 100)))]), fixed(wave(30)), first=110),
    ]
    return with_letters(comp("textpath", 400, 200, layers + [solid(20, "#ffffff", 400, 200)]))


def even_odd():
    """Fills by the even-odd rule: rings, a star that crosses itself, a gradient, a clip and a matte."""
    def odd(paint):
        return {**paint, "r": 2}

    blue, red = (0.25, 0.49, 0.84), (0.91, 0.34, 0.31)
    # Five points of a circle, every second one after the other.
    star = [(round(40 * math.sin(4 * math.pi * k / 5), 3), round(-40 * math.cos(4 * math.pi * k / 5), 3)) for k in range(5)]
    five = polyline(*star, closed=True)
    turning = {"ty": "tr", "p": fixed(150, 50), "a": fixed(0, 0), "s": fixed(100, 100), "r": moving((0, 0), (59, 60)), "o": fixed(100)}
    rings = [circle(0, 0, 84), circle(0, 0, 60), circle(0, 0, 36), circle(0, 0, 12)]
    grown = {**circle(0, 0, 0), "s": moving((0, [20, 20]), (59, [80, 80]))}
    parts = [
        group(*rings, odd(fill(*blue)), tr=transform(p=(50, 50))),
        group(five, odd(fill(*red)), tr=turning),
        # The same shapes under a stroke, which goes by no rule, and by the other rule.
        group(five, stroke(0.2, 0.2, 0.25, 2), fill(*red), tr=transform(p=(250, 50))),
        group(box(0, 0, 80, 60, 10), grown, odd(gradient("gf", fixed(-40, -30), fixed(40, 30), SUNSET)), tr=transform(p=(50, 150))),
    ]
    clipped = shape_layer(2, "clipped", [group(five, circle(0, 0, 50), odd(fill(*blue)))], layer_transform(p=(150, 150), s=(110, 110)))
    clipped.update(hasMask=True, masksProperties=[round_mask("a", 8, 0, 30)])
    matte = shape_layer(3, "matte", [group(*rings, odd(fill(0, 0, 0)))], layer_transform(p=(250, 150)))
    matte["td"] = 1
    shown = shape_layer(4, "shown", [group(box(0, 0, 70, 70), fill(0.31, 0.64, 0.48))], layer_transform(p=(250, 150), r=15))
    shown["tt"] = 1
    layers = [shape_layer(1, "fills", parts, layer_transform()), clipped, matte, shown, solid(9, "#ffffff", 300, 200)]
    return comp("evenodd", 300, 200, layers)


def merge():
    """Merge Paths in its five modes: filled, stroked, of groups, and of what overlaps itself."""
    def merged(mode):
        return {"ty": "mm", "mm": mode, "nm": "Merge Paths"}

    blue, red, green = (0.25, 0.49, 0.84), (0.91, 0.34, 0.31), (0.31, 0.64, 0.48)
    sliding = {**circle(0, 0, 44), "p": moving((0, [-6, -14]), (59, [22, 10]))}
    turned = group(box(0, 0, 60, 20, 6), tr={"ty": "tr", "p": fixed(6, 12), "a": fixed(0, 0), "s": fixed(100, 100),
                                             "r": moving((0, 0), (59, 120)), "o": fixed(100)})
    parts = []
    for k, mode in enumerate((1, 2, 3, 4, 5)):
        x = 45 + 80 * k
        third = [] if mode == 4 else [turned]
        parts.append(group(box(-8, -4, 44, 44, 8), sliding, *third, merged(mode), fill(*blue), tr=transform(p=(x, 45))))
        parts.append(group(box(-8, -4, 44, 44, 8), sliding, *third, merged(mode), stroke(*red, 3), tr=transform(p=(x, 125))))
    parts += [
        # Shapes that do not touch, one that crosses itself, and pointed corners where outlines met.
        group(polyline((-34, -24), (10, 20), (10, -24), (-34, 20), closed=True), circle(0, 0, 26), box(26, 0, 8, 50), merged(5),
              {**stroke(*green, 3), "lc": 1, "lj": 1, "ml": 4}, tr=transform(p=(45, 205))),
        # Merged twice: a ring, and then what of it lies in a star.
        group(group(circle(0, 0, 60), circle(0, 0, 34), merged(3)),
              {"ty": "sr", "sy": 1, "d": 1, "pt": fixed(5), "p": fixed(0, 0), "r": moving((0, 0), (59, 72)),
               "ir": fixed(16), "is": fixed(0), "or": fixed(38), "os": fixed(0)},
              merged(4), fill(*green), tr=transform(p=(125, 205))),
        # Edges that lie on each other, in full or in part, and a corner on an edge.
        group(box(-15, 0, 30, 30), box(15, 0, 30, 30), box(0, -20, 20, 10), merged(2), stroke(*blue, 3), tr=transform(p=(205, 205))),
        group(box(0, 0, 50, 50), box(0, 0, 50, 50), box(12.5, 0, 25, 50), merged(5), fill(*blue), tr=transform(p=(285, 205))),
        group(box(0, 0, 56, 40), polyline((-20, 30), (0, -20), (20, 30), closed=True), merged(3), gradient(
            "gf", fixed(-30, 0), fixed(30, 0), SUNSET), tr=transform(p=(365, 205))),
    ]
    return comp("merge", 400, 250, [shape_layer(1, "merged", parts, layer_transform()), solid(2, "#ffffff", 400, 250)])


def blend():
    """A layer in each blend mode over stripes of all colours, faded ones, and one in a precomposition."""
    stripes = ((0.91, 0.34, 0.31), (0.31, 0.64, 0.48), (0.25, 0.49, 0.84), (0.98, 0.78, 0.3), (0.12, 0.12, 0.15), (0.6, 0.6, 0.6))
    backdrop = shape_layer(20, "stripes", [
        group(box(200, 14 + 70 * row + 10 * k, 400, 10), fill(*color)) for row in range(4) for k, color in enumerate(stripes)
    ], layer_transform())
    layers = []
    for k in range(16):
        x, y = 50 + 100 * (k % 4), 40 + 70 * (k // 4)
        body = [group(box(0, 0, 76, 56, 8), gradient("gf", moving((0, [-38, 0]), (59, [0, 0])), fixed(38, 28), SUNSET))]
        # The faded ones in the last column: a mode and an opacity at once.
        layer = shape_layer(k + 1, f"mode {k + 1}", body, layer_transform(p=(x, y), o=60 if k % 4 == 3 else 100))
        layer["bm"] = k + 1
        layers.append(layer)
    # In a precomposition the mode mixes with what is in it.
    dot = shape_layer(1, "dot", [group(circle(0, 0, 50), fill(0.2, 0.75, 0.9))], layer_transform(p=(60, 35)))
    dot["bm"] = 1
    asset = {"id": "inside", "layers": [dot, shape_layer(2, "card", [group(box(50, 35, 90, 56, 10), fill(0.98, 0.78, 0.3))], layer_transform())]}
    inside = {"ddd": 0, "ind": 17, "ty": 0, "nm": "inside", "refId": "inside", "sr": 1, "ao": 0, "w": 100, "h": 70,
              "ip": 0, "op": 600, "st": 0, "bm": 0, "ks": layer_transform(p=(50, 320), a=(50, 35))}
    masked = shape_layer(18, "masked", [group(box(0, 0, 90, 60), fill(0.91, 0.34, 0.31))], layer_transform(p=(150, 320)))
    masked.update(hasMask=True, masksProperties=[round_mask("a", 0, 0, 26)], bm=10)
    return comp("blend", 400, 360, layers + [inside, masked, backdrop, solid(30, "#f4f1ea", 400, 360)], assets=[asset])


def effects():
    """The effects that change colours: on shapes, a gradient, a text, a precomposition, faded, and one after the other."""
    def effect(kind, *values):
        still = lambda v: v if isinstance(v, dict) else fixed(*v) if isinstance(v, tuple) else fixed(v)
        return {"ty": kind, "nm": "effect", "en": 1, "ef": [{"ty": 0, "v": still(v)} for v in values]}

    def filled(color, opacity=1):
        return effect(21, 0, 0, color, 0, 0, 0, opacity)

    def tint(dark, bright, amount=100):
        return effect(20, dark, bright, amount)

    def tritone(bright, middle, dark, stays=0):
        return effect(23, bright, middle, dark, stays)

    navy, cream, red, green = (0.1, 0.12, 0.4, 1), (1, 0.95, 0.8, 1), (0.91, 0.34, 0.31, 1), (0.31, 0.64, 0.48, 1)
    stripes = [group(box(-36 + 12 * k, 0, 12, 60), fill(*c)) for k, c in enumerate(
        [(0, 0, 0), (0.91, 0.34, 0.31), (0.31, 0.64, 0.48), (0.25, 0.49, 0.84), (0.98, 0.78, 0.3), (0.6, 0.6, 0.6), (1, 1, 1)])]

    def tile(index, x, y, body, *efs, **more):
        layer = shape_layer(index, f"tile {index}", body, layer_transform(p=(x, y), **more))
        layer["ef"] = list(efs)
        return layer

    ball = [group(circle(0, 0, 60), gradient("gf", fixed(-30, 0), fixed(30, 0), SUNSET))]
    words = text_layer(9, says("TOTAL", 24), layer_transform(p=(210, 190)))
    words["ef"] = [filled(green)]
    inside = {"ddd": 0, "ind": 10, "ty": 0, "nm": "inside", "refId": "inside", "sr": 1, "ao": 0, "w": 100, "h": 70, "ip": 0, "op": 600,
              "st": 0, "bm": 0, "ks": layer_transform(p=(350, 180), a=(50, 35)), "ef": [tint(navy, cream)]}
    assets = [{"id": "inside", "layers": [tile(1, 50, 35, stripes[2:5], filled(red, 0.5)), tile(2, 50, 35, stripes)]}]
    layers = [
        tile(1, 50, 45, stripes, tint(navy, cream)),
        tile(2, 150, 45, stripes, tint(navy, cream, moving((0, 0), (59, 100)))),
        tile(3, 250, 45, stripes, tritone(cream, red, navy)),
        tile(4, 350, 45, stripes, tritone(cream, green, navy, stays=60)),
        tile(5, 50, 115, stripes[1:6], filled(red, moving((0, 1), (59, 0.3)))),
        tile(6, 150, 115, stripes, tint(navy, cream), tint(red, green)),
        tile(7, 250, 115, ball, tint(navy, cream)),
        tile(8, 350, 115, ball, filled(green), o=60),
        words, inside,
    ]
    return with_letters(comp("effects", 400, 220, layers + [solid(20, "#ffffff", 400, 220)], assets=assets))


def soft_masks():
    """Masks that fade out: one, several, on a layer that is turned and sized, and over an image's worth of shapes."""
    square = [(-26, -26), (26, -26), (26, 26), (-26, 26)]
    blue, red, green = (0.25, 0.49, 0.84), (0.91, 0.34, 0.31), (0.31, 0.64, 0.48)

    def cut(kind, *where, f=0, **more):
        made = mask(kind, square, **more) if not where else round_mask(kind, *where, **more)
        made["f"] = f if isinstance(f, dict) else fixed(f, f)
        return made

    def tile(index, at, color, *cuts, **more):
        body = [group(box(0, 0, 90, 90), fill(*color)), group(box(0, 0, 100, 100), fill(0.98, 0.78, 0.3))]
        layer = shape_layer(index, f"tile {index}", body, layer_transform(p=(50 + 100 * (at % 4), 50 + 100 * (at // 4)), **more))
        layer["hasMask"] = True
        layer["masksProperties"] = list(cuts)
        return layer

    wide = solid(8, "#e8574f", 200, 60)
    wide["ks"] = layer_transform(p=(350, 150), a=(100, 30), s=(45, 45), r=20)
    wide["hasMask"] = True
    wide["masksProperties"] = [mask("a", [(30, 10), (170, 10), (170, 50), (30, 50)])]
    wide["masksProperties"][0]["f"] = fixed(40, 40)
    layers = [
        tile(1, 0, blue, cut("a", f=moving((0, [4, 4]), (59, [40, 40])))),
        tile(2, 1, red, cut("s", 0, 0, 26, f=20)),
        tile(3, 2, green, cut("a", -14, 0, 20, f=16), cut("a", 14, 0, 20, f=16)),
        tile(4, 3, blue, cut("a", f=10), cut("i", 8, 8, 24, f=10)),
        tile(5, 4, red, cut("a", f=12, o=60), r=30),
        tile(6, 5, green, cut("a", 0, 0, 30, f=24), cut("a", 0, 0, 12)),
        tile(7, 6, blue, cut("a", 0, 0, 20, f=12, inv=True), s=(80, 80)),
        wide,
    ]
    return comp("softmasks", 400, 200, layers + [solid(20, "#ffffff", 400, 200)])


def shadows():
    """Drop shadows and blurs: of shapes, a turned solid, a text and a precomposition."""
    still = lambda v: v if isinstance(v, dict) else fixed(*v) if isinstance(v, tuple) else fixed(v)

    def effect(kind, *values):
        return {"ty": kind, "nm": "effect", "en": 1, "ef": [{"ty": 0, "v": still(v)} for v in values]}

    def shadow(color=(0, 0, 0, 1), opacity=128, direction=135, distance=10, softness=12, only=0):
        return effect(25, color, opacity, direction, distance, softness, only)

    def blur(amount, directions=1):
        return effect(29, amount, directions, 0)

    blue, red, green = (0.25, 0.49, 0.84), (0.91, 0.34, 0.31), (0.31, 0.64, 0.48)
    pair = [group(circle(-12, -8, 30), fill(*red)), group(box(8, 8, 36, 30), fill(*blue))]

    def tile(index, at, body, *efs, **more):
        layer = shape_layer(index, f"tile {index}", body, layer_transform(p=(50 + 100 * (at % 4), 50 + 100 * (at // 4)), **more))
        layer["ef"] = list(efs)
        return layer

    plate = solid(7, "#4fa37a", 60, 40)
    plate["ks"] = layer_transform(p=(250, 150), a=(30, 20), r=moving((0, 0), (59, 90)))
    plate["ef"] = [shadow(opacity=200, direction=90, distance=12, softness=8)]
    words = text_layer(8, says("LOTTO", 26), layer_transform(p=(316, 160)))
    words["ef"] = [shadow(color=(0.35, 0.2, 0.55, 1), opacity=255, distance=5, softness=6)]
    inside = {"ddd": 0, "ind": 9, "ty": 0, "nm": "inside", "refId": "inside", "sr": 1, "ao": 0, "w": 100, "h": 100, "ip": 0, "op": 600,
              "st": 0, "bm": 0, "ks": layer_transform(p=(50, 250), a=(50, 50), s=(80, 80)), "ef": [blur(moving((0, 0), (59, 30)))]}
    veiled = tile(10, 9, [group(box(0, 0, 70, 70), fill(*blue))], shadow(softness=20))
    veiled["hasMask"] = True
    veiled["masksProperties"] = [round_mask("a", 0, 0, 24)]
    assets = [{"id": "inside", "layers": [tile(1, 0, pair)]}]
    layers = [
        tile(1, 0, pair, shadow()),
        tile(2, 1, pair, shadow(softness=0, distance=moving((0, 0), (59, 20)))),
        tile(3, 2, pair, shadow(opacity=255, softness=30, distance=0, color=(0.98, 0.6, 0.1, 1))),
        tile(4, 3, pair, shadow(only=1)),
        tile(5, 4, pair, blur(moving((0, 2), (59, 24)))),
        tile(6, 5, pair, shadow(distance=8, direction=moving((0, 0), (59, 360))), r=30, s=(70, 70), o=70),
        plate, words, inside, veiled,
        tile(11, 10, [group(box(0, 0, 50, 50), gradient("gf", fixed(-25, 0), fixed(25, 0), SUNSET))], blur(12), s=(150, 60)),
        tile(12, 11, [group(circle(0, 0, 40), stroke(*green, 6))], shadow(opacity=220, softness=6), blur(6)),
    ]
    return with_letters(comp("shadows", 400, 300, layers + [solid(20, "#ffffff", 400, 300)], assets=assets))


def png(width, height, pixel):
    """A picture as it is in a file: pixel(x, y) gives red, green, blue and alpha up to 255."""
    rows = b"".join(b"\0" + bytes(v for x in range(width) for v in pixel(x, y)) for y in range(height))
    chunk = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    data = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b""))
    return "data:image/png;base64," + base64.b64encode(data).decode()


def effect(kind, *values):
    still = lambda v: v if isinstance(v, dict) else fixed(*v) if isinstance(v, tuple) else fixed(v)
    return {"ty": kind, "nm": "effect", "en": 1, "ef": [{"ty": 0, "v": still(v)} for v in values]}


PICTURE_SIZES = {"photo": (60, 40), "ring": (60, 60), "small": (30, 20)}


def picture_assets(images):
    """Three images. Skottie shows none in a test, so it gets the same pictures drawn with shapes: images=False."""
    # A photo's stand-in, which covers all of its box, and a ring with clear corners.
    def block(x, y):
        return 60 + 35 * x, 200 - 40 * y, 230 if (x + y) % 2 else 90

    def ring(x, y):
        inside = sum(12 <= math.hypot(x + i / 8 - 29.9375, y + j / 8 - 29.9375) <= 28 for i in range(8) for j in range(8))
        return 232, 87, 79, round(255 * inside / 64)

    def blocks(wide, high):
        return [group(box(10 * x + 5, 10 * y + 5, 10, 10), fill(*(c / 255 for c in block(x, y)))) for x in range(wide) for y in range(high)]

    def drawing(name, width, height, body):
        if images:
            return {"id": name, "w": width, "h": height, "u": "", "e": 1, "p": body}
        return {"id": name, "layers": [shape_layer(1, name, body, layer_transform())]}

    photo = lambda x, y: (*block(x // 10, y // 10), 255)
    round_shape = [group(circle(30, 30, 56), circle(30, 30, 24), {**fill(232 / 255, 87 / 255, 79 / 255), "r": 2})]
    assets = [drawing("photo", 60, 40, png(60, 40, photo) if images else blocks(6, 4)),
              drawing("ring", 60, 60, png(60, 60, ring) if images else round_shape),
              drawing("small", 30, 20, png(30, 20, photo) if images else blocks(3, 2))]
    return assets


def picture_layer(images, index, name, at, efs=(), **more):
    """One of picture_assets in the middle of the tile at."""
    width, height = PICTURE_SIZES[name]
    where = {"p": (50 + 100 * (at % 4), 50 + 100 * (at // 4)), "a": (width / 2, height / 2), **more}
    layer = {"ddd": 0, "ind": index, "ty": 2 if images else 0, "nm": f"tile {index}", "refId": name, "sr": 1, "ao": 0, "ip": 0,
             "op": 600, "st": 0, "bm": 0, "ks": layer_transform(**where)}
    if efs:
        layer["ef"] = list(efs)
    if not images:
        layer["w"], layer["h"] = width, height
    return layer


def pictures(images=True):
    """Images under effects: blurred, with shadows, in other colours, turned, larger and smaller than they are."""
    def shadow(color=(0, 0, 0, 1), opacity=160, direction=135, distance=10, softness=12, only=0):
        return effect(25, color, opacity, direction, distance, softness, only)

    def blur(amount):
        return effect(29, amount, 1, 0)

    def tile(index, name, *efs, a=(30, 30), **more):
        return picture_layer(images, index, name, index - 1, efs, a=a, **more)

    flat = (30, 20)
    teal, navy, cream = (0.1, 0.6, 0.6, 1), (0.1, 0.12, 0.3, 1), (1, 0.95, 0.8, 1)
    layers = [
        tile(1, "photo", blur(moving((0, 0), (59, 40))), a=flat),
        tile(2, "ring", blur(8)),
        tile(3, "photo", shadow(), a=flat),
        tile(4, "ring", shadow(softness=moving((0, 0), (59, 30)))),
        tile(5, "ring", shadow(color=(0.35, 0.2, 0.55, 1), direction=90, opacity=255), r=moving((0, 0), (59, 90)), s=(120, 120)),
        tile(6, "photo", effect(21, 0, 0, teal, 0, 0, 0, 1), a=flat),
        tile(7, "photo", effect(20, navy, cream, 100), a=flat),
        tile(8, "ring", shadow(only=1)),
        tile(9, "small", blur(moving((0, 1), (59, 6))), a=(15, 10), s=(200, 200)),
        tile(10, "photo", blur(20), shadow(distance=14), a=flat, o=80),
        tile(11, "ring", blur(6), effect(21, 0, 0, teal, 0, 0, 0, 0.6), s=(60, 60)),
        tile(12, "photo", shadow(softness=0, distance=6), a=flat, r=-20),
    ]
    return comp("pictures" if images else "pictures-drawn", 400, 300, layers + [solid(20, "#ffffff", 400, 300)], assets=picture_assets(images))


def pictures_drawn():
    return pictures(images=False)


def shaded_mattes(images=True):
    """Mattes that let more through in one place than in another: images, see-through ones too, and gradients."""
    layers = []

    def picture(name, size=130, **more):
        return lambda index, at: picture_layer(images, index, name, at, s=(size, size), **more)

    def shape(*items, **more):
        return lambda index, at: shape_layer(index, f"tile {index}", list(items), layer_transform(p=(50 + 100 * (at % 4), 50 + 100 * (at // 4)), **more))

    def tile(at, matte, shown, kind):
        index = 2 * at + 1
        layers.append({**matte(index, at), "td": 1})
        layers.append({**shown(index + 1, at), "tt": kind})

    def sliding(index, at):
        layer = picture("ring")(index, at)
        x, y = layer["ks"]["p"]["k"]
        layer["ks"]["p"] = moving((0, [x - 20, y]), (59, [x + 20, y]))
        return layer

    grey = lambda *place, t=1: gradient("gf", fixed(*place[:2]), fixed(*place[2:]), [(0, 0, 0, 0), (1, 1, 1, 1)], t=t)
    fading = group(box(0, 0, 80, 80), gradient("gf", fixed(-40, 0), fixed(40, 0), [(0, 1, 0, 0), (1, 0, 0, 1)], [(0, 0), (0.5, 1), (1, 0.2)]))
    red = shape(group(box(0, 0, 90, 90), fill(0.85, 0.25, 0.2)))
    two = shape(group(circle(-15, 0, 60), fill(0.2, 0.4, 0.9)),
                group(box(0, 0, 90, 70), gradient("gf", fixed(-40, 0), fixed(40, 0), [(0, 1, 0.8, 0.2), (1, 0.1, 0.6, 0.4)])))
    tile(0, picture("ring"), red, 1)
    tile(1, picture("ring", r=20), two, 2)
    tile(2, picture("photo"), red, 3)
    tile(3, picture("photo"), two, 4)
    tile(4, picture("ring", o=50), two, 1)
    tile(5, sliding, picture("photo", 140), 1)
    tile(6, shape(fading), red, 1)
    tile(7, shape(fading), two, 2)
    tile(8, shape(group(box(0, 0, 80, 80), grey(-40, 0, 40, 0))), red, 3)
    tile(9, shape(group(circle(0, 0, 40), fill(0, 0, 0, o=50)), group(box(0, 0, 80, 80), grey(0, 0, 40, 0, t=2))), two, 4)
    tile(10, shape(group(circle(-10, 0, 40), fill(1, 1, 1)), group(box(0, 0, 80, 80), grey(-40, 0, 40, 0))), picture("photo", 150), 3)
    tile(11, picture("small", 150), red, 4)
    name = "shadedmattes" if images else "shadedmattes-drawn"
    return comp(name, 400, 300, layers + [solid(99, "#ffffff", 400, 300)], assets=picture_assets(images))


def shaded_mattes_drawn():
    return shaded_mattes(images=False)


def smears(images=True):
    """Blurs in one direction only: of shapes, gradients, strokes and images, turned, cut, and one in the other."""
    layers = []

    def blur(amount, directions):
        return effect(29, amount, directions, 0)

    def add(at, layer, *efs, **more):
        layers.append({**layer, "ind": len(layers) + 1, "ef": list(efs), **more})

    def shape(at, *items, **more):
        return shape_layer(0, f"tile {at}", list(items), layer_transform(p=(50 + 100 * (at % 4), 50 + 100 * (at // 4)), **more))

    def picture(at, name, **more):
        return picture_layer(images, 0, name, at, **more)

    blue, red, green = (0.25, 0.49, 0.84), (0.91, 0.34, 0.31), (0.31, 0.64, 0.48)
    pair = [group(circle(-10, -8, 30), fill(*red)), group(box(8, 8, 36, 30), fill(*blue))]
    add(0, shape(0, *pair), blur(moving((0, 0), (59, 40)), 2))
    add(1, shape(1, *pair), blur(moving((0, 3), (59, 50)), 3))
    add(2, shape(2, group(box(0, 0, 50, 30), fill(*green))), blur(30, 2), blur(8, 1))
    add(3, shape(3, group(box(0, 0, 60, 60), gradient("gf", fixed(-30, 0), fixed(30, 0), SUNSET))), blur(30, 3))
    add(4, picture(4, "photo"), blur(moving((0, 0), (59, 40)), 2))
    add(5, picture(5, "ring"), blur(20, 3))
    add(6, picture(6, "photo", r=30), blur(20, 2))
    add(7, picture(7, "small", s=(200, 200)), blur(moving((0, 1), (59, 12)), 3))
    # A layer's own mask is smeared with it, a matte is not.
    add(8, shape(8, group(box(0, 0, 90, 90), fill(*blue))), blur(20, 2), hasMask=True, masksProperties=[round_mask("a", 0, 0, 24)])
    add(9, shape(9, group(circle(0, 0, 60), fill(0, 0, 0))), td=1)
    add(9, shape(9, *pair), blur(30, 2), tt=1)
    turned = shape(10, group(box(0, 0, 50, 24), fill(*red)), group(circle(0, 0, 60), stroke(*green, 6)))
    add(10, solid(0, "#4fa37a", 60, 40), blur(24, 2), ks=layer_transform(p=(250, 250), a=(30, 20), r=moving((0, 0), (59, 80))))
    inside = [{**turned, "ks": layer_transform(p=(50, 50)), "ind": 1, "ef": [blur(24, 3)]}]
    add(11, {"ddd": 0, "ty": 0, "nm": "inside", "refId": "inside", "sr": 1, "ao": 0, "w": 100, "h": 100, "ip": 0, "op": 600, "st": 0,
             "bm": 0, "ks": layer_transform(p=(350, 250), a=(50, 50), s=(80, 80))}, blur(24, 2))
    name = "smears" if images else "smears-drawn"
    return comp(name, 400, 300, layers + [solid(99, "#ffffff", 400, 300)], assets=picture_assets(images) + [{"id": "inside", "layers": inside}])


def smears_drawn():
    return smears(images=False)


def style(kind, **values):
    """A layer style: 0 stroke, 1 drop shadow, 2 inner shadow, 3 outer glow, 4 inner glow, 7 colour overlay."""
    still = lambda v: v if isinstance(v, dict) else fixed(*v) if isinstance(v, tuple) else fixed(v)
    return {"ty": kind, "nm": "style", **{name: still(v) for name, v in values.items()}}


def styles(images=True):
    """The layer styles that Skottie draws too, one on each layer: shadows and glows, outside and inside."""
    layers = []

    def add(at, layer, made, **more):
        layers.append({**layer, "ind": len(layers) + 1, "sy": [made], **more})

    def shape(at, *items, **more):
        return shape_layer(0, f"tile {at}", list(items), layer_transform(p=(50 + 100 * (at % 4), 50 + 100 * (at // 4)), **more))

    def picture(at, name, **more):
        return picture_layer(images, 0, name, at, **more)

    blue, red, green = (0.25, 0.49, 0.84), (0.91, 0.34, 0.31), (0.31, 0.64, 0.48)
    black, gold, night = (0, 0, 0, 1), (1, 0.75, 0.1, 1), (0.05, 0.05, 0.3, 1)
    pair = [group(circle(-10, -8, 36), fill(*red)), group(box(10, 8, 40, 34), fill(*blue))]
    add(0, shape(0, *pair), style(1, c=black, o=75, a=moving((0, 0), (59, 180)), s=20, d=10))
    add(1, shape(1, *pair), style(3, c=gold, o=100, s=moving((0, 0), (59, 40))))
    add(2, shape(2, *pair), style(2, c=black, o=75, a=120, s=14, d=8))
    add(3, shape(3, *pair), style(4, c=gold, o=90, s=moving((0, 4), (59, 40)), sr=1))
    add(4, shape(4, *pair, r=20), style(4, c=(1, 1, 1, 1), o=80, s=30, sr=2))
    add(5, text_layer(0, says("LOTTO", 26), layer_transform(p=(116, 160))), style(1, c=(0.35, 0.2, 0.55, 1), o=100, a=120, s=6, d=5))
    # Lengths are the page's, however large the layer is drawn: also those of an image.
    add(6, picture(6, "ring", s=(130, 130), r=30), style(1, c=night, o=100, a=90, s=16, d=8))
    add(7, picture(7, "photo"), style(2, c=night, o=100, a=135, s=20, d=6))
    add(8, picture(8, "ring"), style(3, c=(*blue, 1), o=100, s=30))
    # The layer's opacity and its own mask come before, a matte after.
    add(9, shape(9, group(box(0, 0, 80, 80), fill(*blue)), o=60), style(2, c=black, o=100, a=120, s=20, d=8),
        hasMask=True, masksProperties=[round_mask("a", 0, 0, 28)])
    layers.append({**shape(10, group(circle(0, 0, 70), fill(0, 0, 0))), "ind": len(layers) + 1, "td": 1})
    add(10, shape(10, group(box(10, 10, 50, 50), fill(*red))), style(3, c=black, o=100, s=30), tt=1)
    # A matte made of a layer and its shadow.
    layers.append({**shape(11, group(box(0, -10, 50, 30), fill(0, 0, 0))), "ind": len(layers) + 1, "td": 1,
                   "sy": [style(1, c=black, o=100, a=90, s=10, d=20)]})
    layers.append({**shape(11, group(box(0, 0, 90, 90), fill(*green))), "ind": len(layers) + 1, "tt": 1})
    name = "styles" if images else "styles-drawn"
    return with_letters(comp(name, 400, 300, layers + [solid(99, "#f2efe9", 400, 300)], assets=picture_assets(images)))


def styles_drawn():
    return styles(images=False)


def outlines():
    """The layer styles that Skottie does not draw: strokes around everything a layer can hold, spread shadows, a colour."""
    layers = []

    def add(at, layer, *made, **more):
        layers.append({**layer, "ind": len(layers) + 1, "sy": list(made), **more})

    def shape(at, *items, **more):
        return shape_layer(0, f"tile {at}", list(items), layer_transform(p=(50 + 100 * (at % 4), 50 + 100 * (at // 4)), **more))

    blue, red, green = (0.25, 0.49, 0.84), (0.91, 0.34, 0.31), (0.31, 0.64, 0.48)
    white, black, gold = (1, 1, 1, 1), (0, 0, 0, 1), (1, 0.75, 0.1, 1)
    pair = [group(circle(-10, -8, 36), fill(*red)), group(box(10, 8, 40, 34), fill(*blue))]
    around = style(0, c=white, s=5)
    add(0, shape(0, *pair), style(0, c=white, s=moving((0, 0), (59, 12))))
    # Into a hole as well, and a star's points come out round.
    add(1, shape(1, group(circle(0, 0, 60), circle(0, 0, 36), {**fill(*red), "r": 2})), around)
    add(2, shape(2, group(polyline((-24, -20), (24, 20)), {**stroke(*green, 8), "lc": 1}), group(polyline((-24, 20), (24, -20)), stroke(*blue, 8))), around)
    add(3, solid(0, "#4fa37a", 60, 40), around, ks=layer_transform(p=(350, 50), a=(30, 20), r=moving((0, 0), (59, 90))))
    add(4, picture_layer(True, 0, "ring", 4, r=20), style(0, c=(*blue, 1), s=5))
    add(5, picture_layer(True, 0, "photo", 5), style(0, c=(*blue, 1), s=moving((0, 0), (59, 16))))
    add(6, text_layer(0, says("LOTTO", 26), layer_transform(p=(216, 160))), around)
    add(7, shape(7, group(box(0, 0, 80, 80), fill(*blue))), around, hasMask=True, masksProperties=[round_mask("a", 0, 0, 28), round_mask("s", 0, 0, 10)])
    inside = [{**shape(0, *pair), "ind": 1}]
    add(8, {"ddd": 0, "ty": 0, "nm": "inside", "refId": "inside", "sr": 1, "ao": 0, "w": 60, "h": 100, "ip": 0, "op": 600, "st": 0, "bm": 0,
            "ks": layer_transform(p=(50, 250), a=(50, 50))}, around)
    add(9, shape(9, *pair), style(1, c=black, o=60, a=135, s=20, d=10, ch=moving((0, 0), (59, 100))))
    add(10, shape(10, *pair), style(3, c=gold, o=100, s=24, ch=50), around, style(1, c=black, o=60, a=135, s=10, d=14))
    add(11, shape(11, *pair), style(7, c=(*green, 1), so=moving((0, 0), (59, 100))), style(4, c=white, o=80, s=16, sr=1))
    return comp("outlines", 400, 300, layers + [solid(99, "#8f9db0", 400, 300)], assets=picture_assets(True) + [{"id": "inside", "layers": inside}])


def main():
    os.makedirs(OUT, exist_ok=True)
    for make in (shapes, trim, repeat, precomp, gradients, strokes, masks, mattes, starts, text, letters, text_path, even_odd, merge, blend, effects, soft_masks, shadows, pictures, pictures_drawn,
                 shaded_mattes, shaded_mattes_drawn, smears, smears_drawn, styles, styles_drawn, outlines):
        data = make()
        with open(os.path.join(OUT, data["nm"] + ".json"), "w") as f:
            json.dump(data, f, separators=(",", ":"))
            f.write("\n")


if __name__ == "__main__":
    main()
