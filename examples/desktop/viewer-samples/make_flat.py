#!/usr/bin/env python3
"""Makes the flat samples of the animation viewer: two Lottie files, a GIF and a WebP.

    python3 examples/desktop/viewer-samples/make_flat.py

needs Pillow. Everything is drawn here, so the files are the project's own. The 3D samples come
from make_models.py, and the walking figure from examples/gallery/models/walker.py.
"""
import json
import math
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..", "kpui-core", "scripts"))
from lottie_samples import LINEAR, fill, fixed, group, layer_transform, moving, shape_layer, transform  # noqa: E402

from PIL import Image, ImageDraw, ImageFilter  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))


def rgb(hex_color):
    return [int(hex_color[i:i + 2], 16) / 255 for i in (0, 2, 4)]


def flat(hex_color, o=100):
    return fill(*rgb(hex_color), o=o)


def ellipse(w, h=None, p=(0, 0)):
    return {"ty": "el", "p": fixed(*p), "s": fixed(w, h or w)}


def rect(w, h, p=(0, 0), r=0):
    return {"ty": "rc", "p": fixed(*p), "s": fixed(w, h), "r": fixed(r)}


def bezier(points, closed=True):
    """points: (x, y, inX, inY, outX, outY), the handles relative to the point."""
    return {"c": closed, "v": [[p[0], p[1]] for p in points], "i": [[p[2], p[3]] for p in points], "o": [[p[4], p[5]] for p in points]}


def path(points, closed=True):
    return {"ty": "sh", "ks": fixed(bezier(points, closed))}


def straight(*points):
    return path([(x, y, 0, 0, 0, 0) for x, y in points])


def gradient(stops, start, end, radial=False):
    """stops: (offset, colour, opacity); the opacities follow the colours, as Bodymovin writes them."""
    colours = [v for at, colour, _ in stops for v in [at, *rgb(colour)]]
    alphas = [v for at, _, alpha in stops for v in [at, alpha]]
    return {"ty": "gf", "o": fixed(100), "r": 1, "t": 2 if radial else 1, "s": fixed(*start), "e": fixed(*end),
            "g": {"p": len(stops), "k": fixed(colours + alphas)}}


def line(colour, w, dashes=None, o=100):
    out = {"ty": "st", "c": fixed(*rgb(colour), 1), "o": fixed(o), "w": fixed(w), "lc": 2, "lj": 2}
    if dashes:
        out["d"] = [{"n": "d", "v": fixed(dashes[0])}, {"n": "g", "v": fixed(dashes[1])}, {"n": "o", "v": fixed(0)}]
    return out


def ks(p=None, r=None, s=None, a=(0, 0), o=None):
    out = layer_transform(a=a)
    for key, value in (("p", p), ("r", r), ("s", s), ("o", o)):
        if value is not None:
            out[key] = value
    return out


def save_lottie(name, layers, op, size=512, fr=60):
    with open(os.path.join(HERE, name), "w") as f:
        json.dump({"v": "5.9.0", "fr": fr, "ip": 0, "op": op, "w": size, "h": size, "nm": name[:-5], "ddd": 0,
                   "assets": [], "layers": layers}, f, separators=(",", ":"))


def wave(y, height, length=256, count=6):
    """A strip of water whose upper edge repeats every [length], from the left of the stage."""
    points = []
    for i in range(count * 2 + 1):
        x = -length + i * length / 2
        up = y - height if i % 2 else y + height
        points.append((x, up, -length / 5, 0, length / 5, 0))
    right = points[-1][0]
    return path(points + [(right, 700, 0, 0, 0, 0), (-length, 700, 0, 0, 0, 0)])


def sunset():
    """A boat on the sea at dusk behind a round window: gradients, a mask on every layer, dashes."""
    op = 360
    k = 0.5523 * 220
    circle = bezier([(256, 36, -k, 0, k, 0), (476, 256, 0, -k, 0, k), (256, 476, k, 0, -k, 0), (36, 256, 0, k, 0, -k)])

    def seen(layer):
        # A mask moves with its layer, so only layers that stay in place take it directly.
        layer["hasMask"] = True
        layer["masksProperties"] = [{"inv": False, "mode": "a", "pt": fixed(circle), "o": fixed(100), "x": fixed(0)}]
        return layer

    def inside(index, name, shapes, moves):
        # What moves is a group in a layer that stands still, so that the window stands still too.
        return seen(shape_layer(index, name, [{"ty": "gr", "it": shapes + [{**transform(), **moves}]}], ks(), op=op))

    stars = [group(ellipse(s), flat("FFF4D6"), tr={**transform(p=(x, y)), "o": moving((0, 100), (90 + d, 15), (180, 100), (270 - d, 25), (360, 100))})
             for x, y, s, d in ((150, 110, 5, 0), (205, 78, 4, 30), (330, 92, 6, 50), (390, 150, 4, 10), (110, 180, 4, 60), (275, 120, 3, 20))]
    rays = {"ty": "gr", "it": [ellipse(190), line("FFE3A3", 10, (3, 27)), {**transform(), "r": moving((0, 0), (op, 180), ease=LINEAR)}]}
    boat = [
        group(path([(-62, 0, 0, 0, 18, 30), (62, 0, -18, 30, 0, 0)]), flat("5A2A3C")),
        group(rect(5, 112, p=(0, -58)), flat("3B1D2E")),
        group(path([(8, -108, 0, 0, 40, 34), (62, -14, -8, -40, 0, 0), (8, -14, 0, 0, 0, 0)]), gradient([(0, "FFFFFF", 1), (1, "FFD3B0", 1)], (8, -108), (62, -14))),
        group(path([(-6, -92, 0, 0, -24, 30), (-44, -14, 8, -34, 0, 0), (-6, -14, 0, 0, 0, 0)]), gradient([(0, "FF9A7A", 1), (1, "E5566D", 1)], (-6, -92), (-44, -14))),
    ]
    sway = {"p": moving((0, [256, 352]), (90, [262, 343]), (180, [256, 352]), (270, [250, 344]), (360, [256, 352])),
            "r": moving((0, -4), (90, 4), (180, -3), (270, 3), (360, -4))}
    layers = [
        shape_layer(1, "ring", [group(ellipse(440, p=(256, 256)), line("FFF7E8", 12))], ks(), op=op),
        inside(2, "front water", [wave(392, 9), gradient([(0, "2E4C8C", 0.95), (1, "101B3F", 1)], (0, 380), (0, 480))],
               {"p": moving((0, [-512, 0]), (op, [0, 0]), ease=LINEAR)}),
        inside(3, "boat", boat, sway),
        inside(4, "glitter", [rect(120, 5, p=(256, 344), r=3), rect(84, 5, p=(262, 358), r=3), rect(150, 5, p=(250, 372), r=3), flat("FFD9A0", o=70)],
               {"o": moving((0, 80), (60, 30), (120, 90), (200, 40), (280, 85), (360, 80))}),
        inside(5, "back water", [wave(330, 7), gradient([(0, "D9707E", 1), (0.35, "7B5AA6", 1), (1, "2B3F84", 1)], (0, 320), (0, 470))],
               {"p": moving((0, [0, 0]), (op, [-256, 0]), ease=LINEAR)}),
        inside(6, "sun", [rays, group(ellipse(150), gradient([(0, "FFF6D0", 1), (0.6, "FFC46B", 1), (1, "FF8F5C", 1)], (0, 0), (75, 0), radial=True))],
               {"p": moving((0, [256, 250]), (180, [256, 285]), (360, [256, 250]))}),
        inside(7, "glow", [ellipse(420), gradient([(0, "FFD48A", 0.8), (1, "FF8F5C", 0)], (0, 0), (210, 0), radial=True)],
               {"p": moving((0, [256, 250]), (180, [256, 285]), (360, [256, 250]))}),
        inside(8, "stars", stars, {}),
        seen(shape_layer(9, "sky", [group(rect(512, 512, p=(256, 256)), gradient([(0, "2A2359", 1), (0.45, "A2477F", 1), (0.75, "FF9466", 1), (1, "FFC98A", 1)], (256, 36), (256, 340)))], ks(), op=op)),
    ]
    save_lottie("sunset.json", layers, op)


def heart():
    """A heart that beats, with a light running over it (a track matte) and sparks thrown out (a repeater)."""
    op = 120
    outline = [(0, 96, 70, -52, -70, -52), (-104, -26, 0, 40, 0, -36), (-52, -84, -30, 0, 24, 0), (0, -46, -8, -22, 8, -22),
               (52, -84, -24, 0, 30, 0), (104, -26, 0, -36, 0, 40)]
    beat = moving((0, [100, 100]), (12, [122, 122]), (24, [96, 96]), (36, [114, 114]), (54, [100, 100]), (120, [100, 100]))
    centre = fixed(256, 262)
    shine = shape_layer(3, "shine", [group(rect(46, 420), gradient([(0, "FFFFFF", 0), (0.5, "FFFFFF", 0.75), (1, "FFFFFF", 0)], (-23, 0), (23, 0)), tr=transform(r=24))],
                        ks(p=moving((0, [60, 262]), (56, [60, 262]), (104, [452, 262]), (120, [452, 262]))), op=op)
    shine["tt"] = 1
    matte = shape_layer(2, "shine's matte", [group(path(outline), flat("FFFFFF"))], ks(p=centre, s=beat), op=op)
    matte["td"] = 1
    spark = [ellipse(13), flat("FFC24B")]
    sparks = {"ty": "gr", "it": [
        {"ty": "gr", "it": spark + [{**transform(), "p": moving((10, [0, -118]), (58, [0, -214])),
                                     "s": moving((10, [100, 100]), (58, [0, 0])), "o": moving((9, 0), (12, 100), (58, 100))}]},
        {"ty": "rp", "c": fixed(12), "o": fixed(0), "m": 1, "tr": {"ty": "tr", "p": fixed(0, 0), "a": fixed(0, 0), "s": fixed(100, 100), "r": fixed(30), "so": fixed(100), "eo": fixed(100)}},
        transform()]}
    ring = shape_layer(5, "ring", [group(ellipse(150), line("FF7A9A", 7), tr={**transform(), "s": moving((8, [90, 90]), (56, [290, 290])), "o": moving((7, 0), (9, 90), (56, 0))})], ks(p=centre), op=op)
    layers = [
        matte, shine,
        shape_layer(4, "heart", [group(path(outline), gradient([(0, "FF7E9D", 1), (0.55, "F0386B", 1), (1, "B3124F", 1)], (-50, -80), (60, 110)))], ks(p=centre, s=beat), op=op),
        ring,
        shape_layer(6, "sparks", [sparks], ks(p=centre), op=op),
        shape_layer(7, "shadow", [group(ellipse(190, 26), gradient([(0, "7A1B3E", 0.35), (1, "7A1B3E", 0)], (0, 0), (95, 0), radial=True))], ks(p=fixed(256, 400), s=beat), op=op),
    ]
    save_lottie("heart.json", layers, op)


def spinner_gif():
    """Dots that run round a circle and change places: a GIF of few colours."""
    size, frames, big = 240, 48, 4
    colours = ["#246F45", "#4CB87A", "#F2B84B", "#E8654F", "#5B7BE0", "#9C62C9"]
    out = []
    for f in range(frames):
        t = f / frames
        image = Image.new("RGB", (size * big, size * big), "#F7F5EF")
        draw = ImageDraw.Draw(image)
        for i, colour in enumerate(colours):
            angle = 2 * math.pi * (i / len(colours) + t) + 0.5 * math.sin(2 * math.pi * t + i)
            reach = 66 + 22 * math.sin(4 * math.pi * t + i * math.pi / 3)
            r = 15 + 6 * math.cos(2 * math.pi * t + i)
            x, y = 120 + reach * math.cos(angle), 120 + reach * math.sin(angle)
            draw.ellipse([(x - r) * big, (y - r) * big, (x + r) * big, (y + r) * big], fill=colour)
        out.append(image.resize((size, size), Image.LANCZOS).quantize(64, dither=Image.Dither.NONE))
    out[0].save(os.path.join(HERE, "dots.gif"), save_all=True, append_images=out[1:], duration=40, loop=0)


def bubbles_webp():
    """See-through soap bubbles that rise: an animated WebP with soft edges."""
    size, frames, big = 320, 60, 2
    bubbles = [(70, 34, 0.0, 1), (160, 48, 0.35, 1), (246, 30, 0.6, 1), (118, 20, 0.75, 2), (214, 17, 0.15, 2), (278, 22, 0.9, 1)]
    out = []
    for f in range(frames):
        t = f / frames
        image = Image.new("RGBA", (size * big, size * big), (0, 0, 0, 0))
        for i, (x0, r, at, speed) in enumerate(bubbles):
            y = size + r + 6 - ((t * speed + at) % 1) * (size + 2 * r + 12)
            x = x0 + 12 * math.sin(2 * math.pi * (t * speed + at) * 2 + i)
            side = int(2 * (r + 4) * big)
            one = Image.new("RGBA", (side, side), (0, 0, 0, 0))
            draw = ImageDraw.Draw(one)
            c, R = side / 2, r * big
            hue = [(120, 190, 255), (255, 150, 200), (150, 235, 200)][i % 3]
            draw.ellipse([c - R, c - R, c + R, c + R], fill=(*hue, 60), outline=(*hue, 230), width=3 * big)
            shine = Image.new("RGBA", (side, side), (255, 255, 255, 0))
            ImageDraw.Draw(shine).ellipse([c - R * 0.62, c - R * 0.66, c - R * 0.12, c - R * 0.26], fill=(255, 255, 255, 220))
            one.alpha_composite(shine.filter(ImageFilter.GaussianBlur(r * big / 14)))
            left, top = int(x * big - c), int(y * big - c)
            box = (max(0, -left), max(0, -top), side, side)
            if box[1] < side and top < size * big:
                image.alpha_composite(one.crop(box), (max(0, left), max(0, top)))
        out.append(image.resize((size, size), Image.LANCZOS))
    out[0].save(os.path.join(HERE, "bubbles.webp"), save_all=True, append_images=out[1:], duration=33, loop=0, quality=82, method=4)


if __name__ == "__main__":
    sunset()
    heart()
    spinner_gif()
    bubbles_webp()
