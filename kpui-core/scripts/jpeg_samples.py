#!/usr/bin/env python3
"""Writes the JPEG files of JpegTest and what each of them must look like.

The files are made by Pillow's encoder (`pip install pillow`), which is libjpeg-turbo: baseline and
progressive, the colours at full size, half as wide and half as wide and high, restart marks, grey,
CMYK, a camera's note of which way is up. What they must look like is taken from Pillow's own decoder, as a sum over the
pixels: kpui's arithmetic is libjpeg's to the bit.

    python3 kpui-core/scripts/jpeg_samples.py

rewrites kpui-core/src/commonTest/kotlin/dev/kpui/JpegSamples.kt.
"""
import base64
import io
import os
import random

from PIL import Image, ImageDraw, ImageOps

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "commonTest", "kotlin", "dev", "kpui", "JpegSamples.kt")


def checksum(image):
    """The sum JpegTest forms of a picture's ARGB values: h = h * 31 + argb, in 32 bits."""
    h = 0
    for r, g, b in image.convert("RGB").getdata():
        h = (h * 31 + (0xFF << 24 | r << 16 | g << 8 | b)) & 0xFFFFFFFF
    return h - (1 << 32) if h >= 1 << 31 else h


def picture(width, height, noise=12):
    """Soft fields, hard edges and a little noise, so that every kind of block turns up."""
    random.seed(width * 1000 + height)
    image = Image.new("RGB", (width, height))
    image.putdata([(x * 255 // width, y * 255 // height, (x + y) * 255 // (width + height)) for y in range(height) for x in range(width)])
    draw = ImageDraw.Draw(image)
    draw.ellipse([width // 5, height // 5, width * 3 // 5, height * 4 // 5], fill=(230, 40, 30))
    draw.rectangle([width // 2, height // 3, width * 9 // 10, height // 2], fill=(20, 60, 220))
    draw.line([(0, height - 1), (width - 1, 0)], fill=(255, 255, 255))
    if noise:
        image.putdata([tuple(max(0, min(255, c + random.randint(-noise, noise))) for c in p) for p in image.getdata()])
    return image


def encode(image, **options):
    data = io.BytesIO()
    image.save(data, format="JPEG", **options)
    return data.getvalue()


def shown(data):
    """What must be seen of a file: turned as its EXIF notes say, CMYK as Skia and the browsers take it."""
    image = Image.open(io.BytesIO(data))
    if image.mode == "CMYK":
        # Pillow hands out ink; what the file holds is the light that is left.
        light = [tuple(255 - c for c in p) for p in image.getdata()]
        rgb = Image.new("RGB", image.size)
        rgb.putdata([tuple((c * k + 127) // 255 for c in (r, g, b)) for r, g, b, k in light])
        return rgb
    return ImageOps.exif_transpose(image)


def turned(orientation):
    exif = Image.Exif()
    exif[0x0112] = orientation
    return encode(picture(29, 18), quality=80, exif=exif)


def samples():
    small = picture(45, 35)
    return {
        "full": encode(small, quality=90, subsampling=0),
        "halfWide": encode(small, quality=85, subsampling=1),
        "halfBoth": encode(small, quality=75, subsampling=2),
        "progressive": encode(small, quality=85, subsampling=2, progressive=True),
        "progressiveFull": encode(small, quality=95, subsampling=0, progressive=True),
        "restarts": encode(small, quality=60, subsampling=2, restart_marker_blocks=2),
        "grey": encode(small.convert("L"), quality=80, progressive=True),
        "cmyk": encode(small.convert("CMYK"), quality=85),
        "tiny": encode(picture(3, 5, noise=0), quality=90, subsampling=2),
        "turned6": turned(6),
        "turned7": turned(7),
    }


def main():
    lines = [
        "package dev.kpui",
        "",
        "// Made by kpui-core/scripts/jpeg_samples.py with libjpeg-turbo; do not edit by hand.",
        "// Each file as Base64, its size as shown, and the sum of its pixels as libjpeg-turbo decodes them.",
        "internal class JpegSample(val name: String, val width: Int, val height: Int, val sum: Int, val base64: String)",
        "",
        "internal val JPEG_SAMPLES: List<JpegSample> = listOf(",
    ]
    for name, data in samples().items():
        text = base64.b64encode(data).decode()
        image = shown(data)
        lines.append(f'    JpegSample("{name}", {image.width}, {image.height}, {checksum(image)}, listOf(')
        lines += [f'        "{text[at:at + 100]}",' for at in range(0, len(text), 100)]
        lines.append('    ).joinToString("")),')
        print(name, len(data), "bytes")
    lines.append(")")
    with open(OUT, "w") as out:
        out.write("\n".join(lines) + "\n")


if __name__ == "__main__":
    main()
