#!/usr/bin/env python3
"""Draws the diagrams of the docs as SVG files in docs/images/diagrams/.

The diagrams used to be text in code blocks. They are drawn here, from the coordinates below,
so that changing one is an edit of this file and a run of it, with nothing to install:

    python3 docs/diagrams/diagrams.py

The pictures follow docs/LOOK.md: off-white or near-black, boxes with one square corner (the
top-right), one calm green for the main lines. Each SVG carries both looks and takes the dark
one when the reader's system is dark, on GitHub and on the site alike.
"""

from pathlib import Path
from xml.sax.saxutils import escape

OUT = Path(__file__).resolve().parent.parent / "images" / "diagrams"

STYLE = """
  .bg { fill: #F4F4F2 }
  .box { fill: #FFFFFF; stroke: #D6D6D2; stroke-width: 1.2 }
  .box.key { stroke: #2E8B57; stroke-width: 1.6 }
  .box.later { fill: #F4F4F2; stroke-dasharray: 5 4 }
  .panel { fill: none; stroke: #D6D6D2; stroke-width: 1 }
  text { font-family: Inter, "Noto Sans", "Segoe UI", Roboto, Helvetica, Arial, sans-serif; fill: #111111 }
  .t { font-size: 15px; font-weight: 500 }
  .s { font-size: 12.5px; fill: #6B6B68 }
  .h { font-size: 13px; font-weight: 600; fill: #6B6B68; letter-spacing: .04em }
  .code { font-family: "JetBrains Mono", "Noto Sans Mono", Menlo, Consolas, monospace; font-size: 12.5px; fill: #2E8B57 }
  .edge { stroke: #9A9A96; stroke-width: 1.5; fill: none }
  .edge.key { stroke: #2E8B57; stroke-width: 2 }
  .edge.soft { stroke-dasharray: 4 4 }
  .head { fill: #9A9A96 }
  .head.key { fill: #2E8B57 }
  @media (prefers-color-scheme: dark) {
    .bg { fill: #111111 }
    .box { fill: #1F1F1F; stroke: #3A3A38 }
    .box.later { fill: #111111 }
    .panel { stroke: #3A3A38 }
    text { fill: #F2F2F0 }
    .s, .h { fill: #A3A39F }
    .code { fill: #5CC28A }
    .edge { stroke: #77776F }
    .edge.key { stroke: #5CC28A }
    .head { fill: #77776F }
    .head.key { fill: #5CC28A }
    .box.key { stroke: #5CC28A }
  }
"""


class Svg:
    def __init__(self, width, height, title):
        self.width, self.height, self.title = width, height, title
        self.parts = []

    def box(self, x, y, w, h, title, sub=None, kind="", radius=12):
        """A box in the drop shape: three rounded corners, the top-right one square."""
        r = radius
        d = (f"M{x + r},{y} H{x + w} V{y + h - r} Q{x + w},{y + h} {x + w - r},{y + h} "
             f"H{x + r} Q{x},{y + h} {x},{y + h - r} V{y + r} Q{x},{y} {x + r},{y} Z")
        self.parts.append(f'<path class="box {kind}" d="{d}"/>')
        if sub:
            self.text(x + 14, y + h / 2 - 3, title, "t")
            self.text(x + 14, y + h / 2 + 14, sub, "s")
        else:
            self.text(x + 14, y + h / 2 + 5, title, "t")
        return (x, y, w, h)

    def text(self, x, y, value, cls, anchor="start"):
        self.parts.append(f'<text class="{cls}" x="{x}" y="{y}" text-anchor="{anchor}">{escape(value)}</text>')

    def panel(self, x, y, w, h, label):
        self.parts.append(f'<rect class="panel" x="{x}" y="{y}" width="{w}" height="{h}" rx="16"/>')
        self.text(x + 18, y + 26, label.upper(), "h")

    def edge(self, points, kind="", head=True):
        """A line through the points, with an arrowhead at the last one."""
        d = "M" + " L".join(f"{px},{py}" for px, py in points)
        self.parts.append(f'<path class="edge {kind}" d="{d}"/>')
        if head:
            (x1, y1), (x2, y2) = points[-2], points[-1]
            dx, dy = x2 - x1, y2 - y1
            n = (dx * dx + dy * dy) ** 0.5
            ux, uy = dx / n, dy / n
            a, b = 9, 4.5
            p1 = (x2 - ux * a - uy * b, y2 - uy * a + ux * b)
            p2 = (x2 - ux * a + uy * b, y2 - uy * a - ux * b)
            head_kind = "key" if "key" in kind else ""
            self.parts.append(
                f'<path class="head {head_kind}" d="M{x2},{y2} L{p1[0]:.1f},{p1[1]:.1f} L{p2[0]:.1f},{p2[1]:.1f} Z"/>')

    def write(self, name):
        OUT.mkdir(parents=True, exist_ok=True)
        body = "\n  ".join(self.parts)
        svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{self.width}" height="{self.height}" '
               f'viewBox="0 0 {self.width} {self.height}" role="img" aria-label="{escape(self.title)}">\n'
               f'  <title>{escape(self.title)}</title>\n  <style>{STYLE}  </style>\n'
               f'  <rect class="bg" width="100%" height="100%"/>\n  {body}\n</svg>\n')
        (OUT / name).write_text(svg)
        print("wrote", OUT / name)


def right(b, dy=0):
    x, y, w, h = b
    return (x + w, y + h / 2 + dy)


def left(b, dy=0):
    x, y, w, h = b
    return (x, y + h / 2 + dy)


def top(b, dx=0):
    x, y, w, h = b
    return (x + w / 2 + dx, y)


def bottom(b, dx=0):
    x, y, w, h = b
    return (x + w / 2 + dx, y + h)


def layers():
    """ARCHITECTURE.md, "The three layers": from a view to the platform's pixels."""
    s = Svg(820, 392, "The layers of a frame: view, element tree, scene, platform renderer")
    rows = [
        ("Entity / View", "long-lived: your state, observers, coroutines", "Entity.kt"),
        ("Element tree", "per render: Div, Text, Img, Icon, Canvas, ...", "Element.kt, Elements.kt"),
        ("Scene", "per frame: draw operations in flat arrays", "Scene.kt"),
        ("Platform", "Skia (desktop), android.graphics (Android), WebGPU", "desktopMain, androidMain, kpui-gpu"),
    ]
    calls = ["render()", "layout() + paint()", "SceneRenderer"]
    boxes = []
    for i, (title, sub, where) in enumerate(rows):
        y = 24 + i * 92
        b = s.box(24, y, 772, 60, title, sub, "key" if i == 0 else "")
        s.text(780, y + 35, where, "s", anchor="end")
        boxes.append(b)
    for i, call in enumerate(calls):
        a, b = boxes[i], boxes[i + 1]
        s.edge([bottom(a, -300), top(b, -300)], "key")
        s.text(bottom(a)[0] - 286, a[1] + a[3] + 21, call, "code")
    s.write("frame-layers.svg")


def gpu():
    """ARCHITECTURE.md, "The GPU renderer": from a scene to WebGPU."""
    s = Svg(1000, 300, "The GPU renderer: SceneBatcher turns a Scene into a GpuFrame for WebGPU or the CPU reference")
    scene = s.box(24, 40, 120, 52, "Scene")
    batcher = s.box(190, 40, 170, 52, "SceneBatcher", None, "key")
    frame = s.box(406, 34, 270, 64, "GpuFrame", "commands + instance buffers")
    wgpu = s.box(732, 34, 244, 64, "WgpuRenderer", "kpui-wgpu, WebGPU")
    cpu = s.box(732, 118, 244, 52, "CpuRenderer", None)
    s.text(964, 149, "the tests' reference", "s", anchor="end")
    atlas = s.box(250, 150, 170, 52, "GlyphAtlas")
    raster = s.box(476, 150, 252, 52, "GlyphRasterizer, PathRasterizer", None)
    store = s.box(250, 226, 170, 52, "ImageStore")
    pixels = s.box(476, 226, 252, 52, "the pixels of an Image", None)
    s.text(476, 218, "Skia's on the desktop", "s")
    s.edge([right(scene), left(batcher)], "key")
    s.edge([right(batcher), left(frame)], "key")
    s.edge([right(frame), left(wgpu)], "key")
    s.edge([(right(frame)[0] + 20, right(frame)[1]), (right(frame)[0] + 20, left(cpu)[1]), left(cpu)])
    bx = batcher[0] + 30
    s.edge([(bx, batcher[1] + batcher[3]), (bx, left(atlas)[1]), left(atlas)])
    s.edge([(bx, left(atlas)[1]), (bx, left(store)[1]), left(store)])
    s.edge([left(raster), right(atlas)])
    s.edge([left(pixels), right(store)])
    s.write("gpu-renderer.svg")


def roadmap():
    """ROADMAP.md, "Dependency graph": which milestone needs which."""
    W = 1200
    s = Svg(W, 1150, "kpui roadmap: dependencies between the milestones and tracks")
    bw, bh = 210, 56
    col = [40, 300, 560, 820]

    # The framework milestones.
    s.panel(16, 16, W - 32, 420, "Framework milestones")
    m0 = s.box(col[0], 60, bw, bh, "M0 benchmark", None, "key")
    m1 = s.box(col[1], 60, bw, bh, "M1 view caching", None, "key")
    m2 = s.box(col[2], 60, bw, bh, "M2 allocation diet", None, "key")
    m4 = s.box(col[0], 150, bw, bh, "M4 text pipeline", None, "key")
    m5 = s.box(col[1], 150, bw, bh, "M5 GPU renderer", None, "key")
    m6 = s.box(col[2], 150, bw, bh, "M6 Kotlin/Native desktop", None, "key")
    m9 = s.box(col[3], 150, bw + 120, bh, "M9 Kotlin/Native performance", None, "key")
    m5b = s.box(col[1], 240, bw + 30, bh, "M5b GPU on macOS, Windows", "deferred", "later")
    m11 = s.box(col[3], 240, bw + 120, bh, "M11 Linux on ARM64", "part 3 on phones needs I4")
    m7 = s.box(col[3], 300 + 4, bw + 120, bh, "M7 IME", "JVM and Android parts could start early")
    m8 = s.box(col[3], 368, bw + 120, bh - 0, "M8 accessibility", "Android part could start early")
    m10 = s.box(col[1], 368, bw, bh, "M10 Web (Kotlin/Wasm)", "needs M4, M5, M6 part 1")
    m3 = s.box(col[0], 300 + 4, bw, bh, "M3 fluent styling", "independent")
    lay = s.box(col[0], 368, bw, bh, "Layout track L1–L3", "independent")
    s.edge([right(m0), left(m1)], "key")
    s.edge([right(m1), left(m2)], "key")
    s.edge([right(m2), (m9[0] + 60, right(m2)[1]), (m9[0] + 60, m9[1])], "key")
    s.edge([right(m4), left(m5)], "key")
    s.edge([right(m5), left(m6)], "key")
    s.edge([right(m6), left(m9)], "key")
    s.edge([bottom(m5), top(m5b)])
    bus = m6[0] + bw - 30
    s.edge([(bus, m6[1] + bh), (bus, left(m11)[1]), left(m11)])
    s.edge([(bus, left(m11)[1]), (bus, left(m7)[1]), left(m7)])
    s.edge([(bus, left(m7)[1]), (bus, left(m8)[1]), left(m8)])
    s.edge([(m6[0] + 40, m6[1] + bh), (m6[0] + 40, left(m10)[1]), right(m10)], "soft")

    # The smaller tracks, each a row of chips.
    y0 = 456
    s.panel(16, y0, W - 32, 330, "Tracks")
    cw, ch = 150, 48

    def track(y, label, items):
        s.text(40, y + 30, label, "h")
        boxes = []
        x = 200
        for title, sub, w in items:
            boxes.append(s.box(x, y, w, ch, title, sub))
            x += w + 22
        return boxes

    i1, i2, i3, i4, i5 = track(y0 + 44, "Input", [
        ("I1 multi-line input", None, 172), ("I2 scroll into view", None, 172),
        ("I3 popovers", None, 130), ("I4 touch gestures", None, 162),
        ("I5 touch selection", "needs I3, I4", 170)])
    s.edge([right(i4), left(i5)])
    a1, a2 = track(y0 + 112, "Actions", [
        ("A1 typed actions, key contexts", None, 252), ("A2 menus, command palette", "+ I3", 230)])
    s.edge([right(a1), left(a2)])
    v1, v2 = track(y0 + 180, "View cost", [
        ("V1 skip unchanged child views", "needs M1, M2", 262), ("V2 variable-height list", "V1 helps", 220)])
    s.edge([right(v1), left(v2)])
    track(y0 + 248, "Developer exp.", [
        ("D1 reactive props", None, 146), ("D2 window size", None, 132), ("D3 scoped themes", None, 146),
        ("D4 lookup, clock", None, 138), ("D5 inspector", "+ D4's lookup", 124), ("D6 one import", None, 126)])
    s.text(W - 40, y0 + 26, "Product: P1 Compose twin (needs M0), P2 Maven publishing", "s", anchor="end")

    # The editor, the capstone.
    y1 = 806
    s.panel(16, y1, W - 32, 328, "Editor (capstone)")
    ew, eh = 176, 60
    ex = [200, 410, 620, 830, 1000]
    pre = s.box(40, y1 + 50, 120, eh, "M1, M4", None)
    e0 = s.box(ex[0], y1 + 50, ew, eh, "E0 core, viewer", "+ I4 (Android), V2", "key")
    e1 = s.box(ex[1], y1 + 50, ew, eh, "E1 editing core", "+ I1, M7 (JVM)", "key")
    e2 = s.box(ex[2], y1 + 50, ew, eh, "E2 IDE shell", "+ I2, I3, A1, A2", "key")
    e3 = s.box(ex[3], y1 + 50, 150, eh, "E3 language", None, "key")
    e4 = s.box(1030, y1 + 50, 140, eh, "E4 native", "+ M5, M6, M8", "key")
    em1 = s.box(ex[2], y1 + 150, ew + 40, eh, "EM1 touch editing", "+ I2, I4, I5, M7 (Android)")
    em2 = s.box(866, y1 + 150, 140, eh, "EM2 phone shell", "+ I3")
    em3 = s.box(1030, y1 + 150, 140, eh, "EM3 offline", "+ E3's choice")
    em4 = s.box(1030, y1 + 240, 140, eh, "EM4 remote", "+ E3")
    s.text(40, y1 + 140, "Shared stages, then", "s")
    s.text(40, y1 + 158, "a desktop lane (E)", "s")
    s.text(40, y1 + 176, "and a phone lane (EM).", "s")
    s.edge([right(pre), left(e0)], "key")
    s.edge([right(e0), left(e1)], "key")
    s.edge([right(e1), left(e2)], "key")
    s.edge([right(e2), left(e3)], "key")
    s.edge([right(e3), left(e4)], "key")
    s.edge([bottom(e1), (bottom(e1)[0], left(em1)[1]), left(em1)])
    s.edge([right(em1), left(em2)])
    s.edge([right(em2), left(em3)])
    s.edge([(right(em2)[0] + 12, right(em2)[1]), (right(em2)[0] + 12, left(em4)[1]), left(em4)])
    s.write("roadmap-dependencies.svg")


if __name__ == "__main__":
    layers()
    gpu()
    roadmap()
