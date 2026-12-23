#!/usr/bin/env python3
"""Writes the WebP files of AnimatedWebpSkiaTest and what each of their frames must look like.

The files are made by ImageMagick (`magick`, built with libwebp), whose encoder is libwebp's
own animation encoder: frames cut down to the rectangle that changed, blended or not, lossless
and lossy with an alpha channel. What a frame must look like is taken from ImageMagick's
decoder with `-coalesce`, as the average of each colour, premultiplied, in a 4 by 4 grid of
cells: lossy frames may differ by a little between decoders, so the test allows that.

    python3 kpui-core/scripts/webp_samples.py

rewrites kpui-core/src/desktopTest/kotlin/dev/kpui/WebpSamples.kt.
"""
import base64
import os
import subprocess
import tempfile

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "desktopTest", "kotlin", "dev", "kpui", "WebpSamples.kt")


def magick(*args, data=None):
    return subprocess.run(["magick", *args], input=data, check=True, capture_output=True).stdout


def grid(rgba, width, height):
    """Per cell of a 4 by 4 grid, the average of A, R, G, B premultiplied, row after row."""
    sums = []
    for cy in range(4):
        for cx in range(4):
            x0, x1 = cx * width // 4, (cx + 1) * width // 4
            y0, y1 = cy * height // 4, (cy + 1) * height // 4
            total = [0, 0, 0, 0]
            for y in range(y0, y1):
                for x in range(x0, x1):
                    r, g, b, a = rgba[(y * width + x) * 4:(y * width + x) * 4 + 4]
                    total[0] += a
                    total[1] += r * a / 255
                    total[2] += g * a / 255
                    total[3] += b * a / 255
            n = (x1 - x0) * (y1 - y0)
            sums.extend(round(t / n) for t in total)
    return sums


def frames_of(path, width, height):
    raw = magick(path, "-coalesce", "-depth", "8", "rgba:-")
    size = width * height * 4
    return [grid(raw[i:i + size], width, height) for i in range(0, len(raw), size)]


def make(work, name, width, height, frames, options):
    files = []
    for index, draw in enumerate(frames):
        path = os.path.join(work, f"{name}-{index}.png")
        magick("-size", f"{width}x{height}", "xc:none", *draw, path)
        files.append(path)
    out = os.path.join(work, f"{name}.webp")
    magick(*options[0], *files, *options[1], out)
    with open(out, "rb") as f:
        data = f.read()
    return data, frames_of(out, width, height)


def main():
    samples = []
    with tempfile.TemporaryDirectory() as work:
        # A ball rolling over a bar, lossless: each frame only the rectangle that changed.
        bounce = []
        for i in range(6):
            x = 6 + i * 4
            bounce.append(["-fill", "#2E7DD7", "-draw", "rectangle 0,20 31,23",
                           "-fill", "#F0B440", "-draw", f"circle {x},10 {x},6"])
        samples.append(("bounce", 32, 24, *make(work, "bounce", 32, 24, bounce,
                        (["-delay", "8", "-dispose", "none"], ["-loop", "0", "-define", "webp:lossless=true"]))))
        # A soft dot changing colour, lossy with an alpha channel, played three times.
        fade = []
        for colour in ["#E8574F", "#F0B440", "#4FA37A", "#3F7CC4"]:
            fade.append(["-fill", colour, "-draw", "circle 12,12 12,3", "-channel", "A", "-blur", "0x1.5", "+channel"])
        samples.append(("fade", 24, 24, *make(work, "fade", 24, 24, fade,
                        (["-delay", "12", "-dispose", "background"], ["-loop", "3", "-quality", "90"]))))
        # One picture, lossy with alpha: a still file with VP8X, ALPH and VP8 chunks.
        still = [["-fill", "#8A62C9", "-draw", "roundrectangle 2,2 17,13 4,4"]]
        samples.append(("still", 20, 16, *make(work, "still", 20, 16, still, ([], ["-quality", "90"]))))

    lines = [
        "package dev.kpui",
        "",
        "// Made by kpui-core/scripts/webp_samples.py with ImageMagick and libwebp; do not edit by hand.",
        "// Each file as Base64, and per frame the averages of a 4 by 4 grid (A, R, G, B premultiplied).",
        "internal object WebpSamples {",
    ]
    for name, width, height, data, frames in samples:
        text = base64.b64encode(data).decode()
        lines.append(f"    val {name}: String = listOf(")
        for i in range(0, len(text), 100):
            lines.append(f'        "{text[i:i + 100]}",')
        lines.append('    ).joinToString("")')
        lines.append(f"    const val {name}Width = {width}")
        lines.append(f"    const val {name}Height = {height}")
        lines.append(f"    val {name}Frames: List<IntArray> = listOf(")
        for grid_values in frames:
            lines.append(f"        intArrayOf({', '.join(map(str, grid_values))}),")
        lines.append("    )")
        lines.append("")
    lines[-1] = "}"
    with open(OUT, "w") as f:
        f.write("\n".join(lines) + "\n")


main()
