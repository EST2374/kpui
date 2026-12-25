#!/usr/bin/env python3
"""Writes the WebP files of WebpTest and what each of them must look like.

The files are made by libwebp's own programs (`apt install webp`) from pictures drawn with Pillow
(`pip install pillow`): lossy with either kind of smoothing, several segments and transparency
packed in both ways, lossless with every step the encoder takes for photographs and for few
colours, a camera's note of which way is up. What they must look like is taken from libwebp's
decoder, `dwebp`, as a sum over the pixels: kpui's arithmetic is libwebp's to the bit.

    python3 kpui-core/scripts/webp_still_samples.py

rewrites kpui-core/src/commonTest/kotlin/dev/kpui/WebpStillSamples.kt. The animated files are
webp_samples.py's.
"""
import base64
import io
import os
import random
import subprocess
import tempfile

from PIL import Image, ImageOps

from jpeg_samples import picture

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "commonTest", "kotlin", "dev", "kpui", "WebpStillSamples.kt")


def soft(image):
    """The picture, clear on its left and coming in towards the right, with a hole in it."""
    out = image.convert("RGBA")
    width, height = image.size
    out.putdata([
        (r, g, b, 0 if (x - width // 2) ** 2 + (y - height // 2) ** 2 < 30 else min(255, x * 330 // width))
        for (r, g, b, _), (x, y) in zip(out.getdata(), [(x, y) for y in range(height) for x in range(width)])
    ])
    return out


def few(colors, width=45, height=35):
    """Patches of so many colours, one of them half clear."""
    random.seed(colors)
    palette = [(random.randrange(256), random.randrange(256), random.randrange(256), 255) for _ in range(colors)]
    palette[-1] = palette[-1][:3] + (120,)
    rows = [[random.choice(palette) for _ in range(width // 3 + 1)] for _ in range(height // 3 + 1)]
    image = Image.new("RGBA", (width, height))
    image.putdata([rows[y // 3][x // 3] for y in range(height) for x in range(width)])
    return image


def encode(image, *options):
    with tempfile.TemporaryDirectory() as work:
        source, out = os.path.join(work, "in.png"), os.path.join(work, "out.webp")
        image.save(source)
        subprocess.run(["cwebp", "-quiet", *options, source, "-o", out], check=True)
        with open(out, "rb") as f:
            return f.read()


def turned(orientation):
    exif = Image.Exif()
    exif[0x0112] = orientation
    data = io.BytesIO()
    picture(29, 18).save(data, format="WEBP", quality=80, exif=exif)
    return data.getvalue()


def shown(data):
    """The picture as dwebp decodes it, turned as its EXIF notes say."""
    raw = subprocess.run(["dwebp", "-quiet", "-pam", "-o", "-", "--", "-"], input=data, check=True, capture_output=True).stdout
    size = Image.open(io.BytesIO(data)).size
    image = Image.frombytes("RGBA", size, raw[raw.index(b"ENDHDR\n") + 7:])
    image.info["exif"] = Image.open(io.BytesIO(data)).getexif().tobytes()
    return ImageOps.exif_transpose(image)


def checksum(image):
    """The sum WebpTest forms of a picture's premultiplied ARGB values: h = h * 31 + argb, in 32 bits."""
    h = 0
    for r, g, b, a in image.getdata():
        h = (h * 31 + (a << 24 | r * a // 255 << 16 | g * a // 255 << 8 | b * a // 255)) & 0xFFFFFFFF
    return h - (1 << 32) if h >= 1 << 31 else h


def samples():
    small = picture(45, 35)
    clean = picture(45, 35, noise=0)
    return {
        "lossy": encode(small, "-q", "75"),
        "lossyRough": encode(small, "-q", "10", "-f", "80", "-sharpness", "0", "-segments", "4", "-sns", "100"),
        "lossyFine": encode(small, "-q", "100", "-f", "20", "-sharpness", "6"),
        "lossySimple": encode(small, "-q", "20", "-nostrong", "-f", "60", "-sharpness", "3"),
        "lossyWide": encode(picture(100, 18), "-q", "50", "-m", "6"),
        "lossyTiny": encode(picture(3, 5, noise=0), "-q", "90"),
        "alpha": encode(soft(clean), "-q", "60", "-alpha_filter", "best"),
        "alphaRaw": encode(soft(picture(20, 17)), "-q", "60", "-alpha_method", "0", "-alpha_filter", "fast"),
        "alphaRough": encode(soft(small), "-q", "60", "-alpha_q", "20", "-alpha_filter", "none"),
        "lossless": encode(small, "-lossless", "-z", "9"),
        "losslessClean": encode(clean, "-lossless", "-z", "6"),
        "losslessAlpha": encode(soft(small), "-lossless", "-z", "3", "-exact"),
        "nearLossless": encode(small, "-near_lossless", "20"),
        "onePixel": encode(few(1, 1, 1), "-lossless"),
        "twoColors": encode(few(2), "-lossless"),
        "fourColors": encode(few(4), "-lossless"),
        "twelveColors": encode(few(12), "-lossless"),
        "manyColors": encode(few(150), "-lossless"),
        "turned6": turned(6),
    }


def main():
    lines = [
        "package dev.kpui",
        "",
        "// Made by kpui-core/scripts/webp_still_samples.py with libwebp; do not edit by hand.",
        "// Each file as Base64, its size as shown, and the sum of its premultiplied pixels as libwebp decodes them.",
        "internal class WebpStillSample(val name: String, val width: Int, val height: Int, val sum: Int, val base64: String)",
        "",
        "internal val WEBP_STILL_SAMPLES: List<WebpStillSample> = listOf(",
    ]
    for name, data in samples().items():
        text = base64.b64encode(data).decode()
        image = shown(data)
        lines.append(f'    WebpStillSample("{name}", {image.width}, {image.height}, {checksum(image)}, listOf(')
        lines += [f'        "{text[at:at + 100]}",' for at in range(0, len(text), 100)]
        lines.append('    ).joinToString("")),')
        print(name, len(data), "bytes")
    lines.append(")")
    with open(OUT, "w") as out:
        out.write("\n".join(lines) + "\n")


if __name__ == "__main__":
    main()
