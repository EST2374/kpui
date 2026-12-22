#!/usr/bin/env python3
"""Writes the GIF files of AnimatedImageTest and what each of their frames must look like.

The files are made by Pillow's encoder (`pip install pillow`), a real one: frames cut down to
the rectangle that changed, clear colours, palettes per frame, code tables that fill up. What a
frame must look like is taken from Pillow's own decoder, as a sum over its pixels.

    python3 kpui-core/scripts/gif_samples.py

rewrites kpui-core/src/commonTest/kotlin/dev/kpui/GifSamples.kt.
"""
import base64
import io
import os
import random

from PIL import Image, ImageDraw

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "commonTest", "kotlin", "dev", "kpui", "GifSamples.kt")


def checksum(image):
    """The sum AnimatedImageTest forms of a frame's ARGB values: h = h * 31 + argb, in 32 bits."""
    h = 0
    for r, g, b, a in image.convert("RGBA").getdata():
        argb = (0xFF << 24 | r << 16 | g << 8 | b) if a else 0
        h = (h * 31 + argb) & 0xFFFFFFFF
    return h - (1 << 32) if h >= 1 << 31 else h


def encode(frames, **options):
    data = io.BytesIO()
    frames[0].save(data, format="GIF", save_all=len(frames) > 1, append_images=frames[1:], **options)
    return data.getvalue()


def frames_of(data):
    image = Image.open(io.BytesIO(data))
    sums = []
    for index in range(getattr(image, "n_frames", 1)):
        image.seek(index)
        sums.append(checksum(image))
    return sums


def ball():
    """A ball that crosses a striped ground: cut-down frames over a picture that stays."""
    frames = []
    for step in range(6):
        image = Image.new("RGB", (40, 30), (24, 40, 80))
        draw = ImageDraw.Draw(image)
        for y in range(20, 30, 2):
            draw.line([(0, y), (39, y)], fill=(40, 120, 60))
        draw.ellipse([2 + step * 6, 6, 10 + step * 6, 14], fill=(240, 200, 40))
        frames.append(image)
    return encode(frames, duration=[80, 80, 80, 80, 80, 400], loop=0, optimize=True)


def sticker():
    """A shape on nothing that changes its colours: clear pixels, each frame cleared away."""
    frames = []
    for step in range(4):
        image = Image.new("RGBA", (24, 24), (0, 0, 0, 0))
        draw = ImageDraw.Draw(image)
        colour = [(230, 60, 60, 255), (60, 200, 90, 255), (70, 110, 240, 255), (240, 220, 80, 255)][step]
        draw.polygon([(12, 1 + step), (22 - step, 22), (2 + step, 22)], fill=colour)
        frames.append(image)
    return encode(frames, duration=[50, 120, 0, 250], loop=3, disposal=2)


def noise():
    """One picture of 256 colours without order, in interlaced rows: the code table fills up."""
    random.seed(4)
    image = Image.new("P", (64, 48))
    palette = []
    for index in range(256):
        palette += [index, (index * 7) % 256, 255 - index]
    image.putpalette(palette)
    image.putdata([random.randrange(256) for _ in range(64 * 48)])
    return encode([image], interlace=True)


def restored():
    """A flash over a picture that comes back: frames that are taken away again (disposal 3)."""
    base = Image.new("RGB", (20, 16), (200, 220, 240))
    ImageDraw.Draw(base).rectangle([3, 3, 16, 12], fill=(30, 60, 120))
    flash = base.copy()
    ImageDraw.Draw(flash).rectangle([6, 5, 13, 10], fill=(255, 255, 255))
    mark = base.copy()
    ImageDraw.Draw(mark).rectangle([1, 1, 4, 4], fill=(220, 40, 40))
    return encode([base, flash, mark, base], duration=100, disposal=[1, 3, 1, 1], optimize=True)


def main():
    samples = {"ball": ball(), "sticker": sticker(), "noise": noise(), "restored": restored()}
    lines = [
        "package dev.kpui",
        "",
        "// Made by kpui-core/scripts/gif_samples.py with Pillow's encoder; do not edit by hand.",
        "// Each file as Base64, and the sum of every frame's pixels as Pillow's decoder shows it.",
        "internal object GifSamples {",
    ]
    for name, data in samples.items():
        text = base64.b64encode(data).decode()
        parts = [text[at:at + 100] for at in range(0, len(text), 100)]
        lines.append(f"    val {name}: String = listOf(")
        lines += [f'        "{part}",' for part in parts]
        lines.append('    ).joinToString("")')
        sums = ", ".join(str(value) for value in frames_of(data))
        lines.append(f"    val {name}Frames: IntArray = intArrayOf({sums})")
        lines.append("")
    lines[-1] = "}"
    with open(OUT, "w") as out:
        out.write("\n".join(lines) + "\n")
    for name, data in samples.items():
        print(name, len(data), "bytes,", len(frames_of(data)), "frames")


if __name__ == "__main__":
    main()
