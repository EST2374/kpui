#!/usr/bin/env python3
"""Writes the PNG files of AnimatedPngSkiaTest and what each of their frames must look like.

The files are made by Pillow's encoder (`pip install pillow`): frames cut down to the rectangle
that changed, laid over the last or in place of it, cleared away or taken back, with a picture
of their own for viewers without animation, and with a palette. What a frame must look like is
worked out here by the format's rules, without rounding on the way, from the still picture that
Pillow reads out of each frame: A, R, G, B premultiplied, packed by zlib. Pillow's own player is
no measure for soft frames (it gives a wrong alpha where one is blended over another), nor is
ffmpeg's (it forgets what lay under a frame that is taken back). Firefox shows them as here.

    python3 kpui-core/scripts/apng_samples.py

rewrites kpui-core/src/desktopTest/kotlin/dev/kpui/ApngSamples.kt.
"""
import base64
import io
import os
import struct
import zlib

from PIL import Image, ImageDraw, ImageFilter

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "desktopTest", "kotlin", "dev", "kpui", "ApngSamples.kt")


SIGNATURE = b"\x89PNG\r\n\x1a\n"


def chunk(kind, body):
    return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))


def encode(frames, **options):
    data = io.BytesIO()
    frames[0].save(data, format="PNG", save_all=True, append_images=frames[1:], **options)
    return data.getvalue()


def frames_of(data):
    shared, frames = b"", []
    at = 8
    while at < len(data):
        size, kind = struct.unpack(">I4s", data[at:at + 8])
        body = data[at + 8:at + 8 + size]
        if kind == b"IHDR":
            header = body
        elif kind in (b"PLTE", b"tRNS"):
            shared += chunk(kind, body)
        elif kind == b"fcTL":
            frames.append([struct.unpack(">IIIIHHBB", body[4:]), b""])
        elif kind == b"IDAT" and frames:
            frames[-1][1] += body
        elif kind == b"fdAT":
            frames[-1][1] += body[4:]
        at += size + 12

    width, height = struct.unpack(">II", header[:8])
    nothing = (0.0, 0.0, 0.0, 0.0)
    canvas = [nothing] * (width * height)
    pixels = []
    for (w, h, left, top, _, _, after, blend), body in frames:
        still = SIGNATURE + chunk(b"IHDR", struct.pack(">II", w, h) + header[8:]) + shared + chunk(b"IDAT", body) + chunk(b"IEND", b"")
        rgba = Image.open(io.BytesIO(still)).convert("RGBA").tobytes()
        before = canvas[:]
        for y in range(h):
            for x in range(w):
                r, g, b, a = rgba[(y * w + x) * 4:(y * w + x) * 4 + 4]
                new = (a, r * a / 255, g * a / 255, b * a / 255)
                to = (top + y) * width + left + x
                canvas[to] = tuple(n + o * (1 - a / 255) for n, o in zip(new, canvas[to])) if blend else new
        pixels.append(bytes(int(v + 0.5) for pixel in canvas for v in pixel))
        if after == 2:
            canvas = before
        elif after == 1:
            for y in range(top, top + h):
                canvas[y * width + left:y * width + left + w] = [nothing] * w
    return (width, height), pixels


def ball():
    """A ball that crosses a striped ground: opaque frames cut down to what changed."""
    frames = []
    for step in range(6):
        image = Image.new("RGB", (40, 30), (24, 40, 80))
        draw = ImageDraw.Draw(image)
        for y in range(20, 30, 2):
            draw.line([(0, y), (39, y)], fill=(40, 120, 60))
        draw.ellipse([2 + step * 6, 6, 10 + step * 6, 14], fill=(240, 200, 40))
        frames.append(image)
    return encode(frames, duration=[80, 80, 80, 80, 80, 400], loop=0)


def glow(colour, x):
    image = Image.new("RGBA", (24, 24), colour + (0,))
    ImageDraw.Draw(image).ellipse([x, 5, x + 12, 17], fill=colour + (255,))
    return image.filter(ImageFilter.GaussianBlur(2))


def soft():
    """Soft dots laid over each other, one cleared away and one taken back."""
    frames = [glow((230, 60, 60), 1), glow((60, 200, 90), 5), glow((70, 110, 240), 9), glow((240, 220, 80), 3)]
    return encode(frames, duration=[50, 120, 0, 250], loop=3, disposal=[0, 2, 1, 0], blend=1)


def poster():
    """A picture for viewers without animation, which is not one of the frames."""
    still = Image.new("RGBA", (24, 24), (255, 255, 255, 255))
    return encode([still, glow((230, 60, 60), 1), glow((60, 200, 90), 9)], default_image=True, duration=100, loop=0)


def palette():
    """Few colours in a palette, one of them clear."""
    frames = []
    for step in range(3):
        image = Image.new("P", (20, 16), 0)
        image.putpalette([0, 0, 0, 220, 40, 40, 40, 90, 200])
        ImageDraw.Draw(image).rectangle([2 + step * 3, 3, 8 + step * 3, 11], fill=1 + step % 2)
        frames.append(image)
    return encode(frames, duration=60, loop=0, transparency=0)


def main():
    samples = {"ball": ball(), "soft": soft(), "poster": poster(), "palette": palette()}
    lines = [
        "package dev.kpui",
        "",
        "// Made by kpui-core/scripts/apng_samples.py with Pillow's encoder; do not edit by hand.",
        "// Each file as Base64, and the pixels of all its frames by the rules of the format.",
        "internal object ApngSamples {",
    ]

    def put(name, data):
        text = base64.b64encode(data).decode()
        lines.append(f"    val {name}: String = listOf(")
        lines.extend(f'        "{text[at:at + 100]}",' for at in range(0, len(text), 100))
        lines.append('    ).joinToString("")')

    for name, data in samples.items():
        size, frames = frames_of(data)
        put(name, data)
        put(f"{name}Frames", zlib.compress(b"".join(frames), 9))
        lines.append("")
        print(name, size, len(data), "bytes,", len(frames), "frames")
    lines[-1] = "}"
    with open(OUT, "w") as out:
        out.write("\n".join(lines) + "\n")


if __name__ == "__main__":
    main()
