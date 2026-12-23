#!/usr/bin/env python3
"""Writes the Lottie files that LottieSkottieTest draws with kpui and with Skia's Skottie.

Each file shows a part of the format the way After Effects' exporter writes it: shapes with
eased keyframes, a path that changes its shape, trim paths, a repeater, parents, a position on a
curve, held keyframes, precompositions with their time moved, stretched and remapped.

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


def main():
    os.makedirs(OUT, exist_ok=True)
    for make in (shapes, trim, repeat, precomp):
        data = make()
        with open(os.path.join(OUT, data["nm"] + ".json"), "w") as f:
            json.dump(data, f, separators=(",", ":"))
            f.write("\n")


main()
