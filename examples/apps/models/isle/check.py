"""
Counts what the app's way of drawing gets wrong in a model. The app has no depth buffer on the
CPU: it draws a model's triangles from the farthest middle to the nearest. This script draws a
.glb that way and with a depth buffer, from all around, and counts the pixels where the two
differ: a wall drawn over its roof, a tower's foot over its rock.

    python build.py --keep out
    python check.py out/*.glb                    # a line for each file, then its worst pairs
    python check.py --save pictures out/isle-house.glb     # needs Pillow

`--px` is the size of a unit in pixels (300), `--yaws` and `--pitches` are lists of angles; without
them a model is seen from every 10 degrees around at the four heights the launcher's camera has.
It needs numpy, which bpy brings. A file's nodes are taken as they are, without their places.
"""
import json
import math
import struct
import sys

import numpy as np

# How much farther (in units, the camera is 7 away) a pixel must be than what should be there to
# count, and how much the two colours must differ: what is neither is not seen.
DEPTH = 0.004
COLOUR = 0.04
DISTANCE = 7.0


def load(path):
    """A .glb's triangles as corners (n, 3, 3) and one colour each (n, 3)."""
    data = open(path, "rb").read()
    length = struct.unpack("<I", data[12:16])[0]
    scene = json.loads(data[20:20 + length])
    binary = data[20 + length + 8:]

    def values(index):
        accessor = scene["accessors"][index]
        view = scene["bufferViews"][accessor["bufferView"]]
        kind = {5126: "f4", 5123: "u2", 5125: "u4", 5121: "u1"}[accessor["componentType"]]
        width = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4, "MAT4": 16}[accessor["type"]]
        start = view.get("byteOffset", 0) + accessor.get("byteOffset", 0)
        return np.frombuffer(binary, kind, accessor["count"] * width, start).reshape(-1, width)

    corners, colours = [], []
    for mesh in scene["meshes"]:
        for part in mesh["primitives"]:
            places = values(part["attributes"]["POSITION"]).astype(np.float64)
            triangles = values(part["indices"]).reshape(-1, 3)
            if "COLOR_0" in part["attributes"]:
                colour = values(part["attributes"]["COLOR_0"]).astype(np.float64)
                colour = colour[:, :3] / (65535.0 if colour.max() > 255 else 255.0 if colour.max() > 1.0 else 1.0)
            else:
                colour = np.full((len(places), 3), 0.7)
            corners.append(places[triangles])
            colours.append(colour[triangles].mean(axis=1))
    return np.concatenate(corners), np.concatenate(colours)


def view(corners, colours, yaw, pitch, px, save=None):
    """
    Draws the model from one side both ways. Returns the number of pixels that differ and, for
    each pair of triangles (the one drawn, the one that should be seen), how many of them.
    """
    low, high = corners.reshape(-1, 3).min(0), corners.reshape(-1, 3).max(0)
    centre = (low + high) / 2
    turn, up = math.radians(yaw), math.radians(pitch)
    eye = centre + DISTANCE * np.array([math.sin(turn) * math.cos(up), math.sin(up), math.cos(turn) * math.cos(up)])
    forward = (centre - eye) / DISTANCE
    right = np.cross(forward, [0, 1, 0])
    right /= np.linalg.norm(right)
    above = np.cross(right, forward)
    seen_from = corners - eye
    far = seen_from @ forward
    normals = np.cross(corners[:, 1] - corners[:, 0], corners[:, 2] - corners[:, 0])
    facing = (normals * (corners.mean(1) - eye)).sum(1) < 0
    side = int(float((high - low).max()) * 1.25 * px)
    across = (seen_from @ right / far * DISTANCE) * px + side / 2
    down = side / 2 - (seen_from @ above / far * DISTANCE) * px

    drawn = -np.ones((side, side), np.int32)        # the app's way: the last one drawn stays
    drawn_far = np.full((side, side), 1e9)
    nearest = -np.ones((side, side), np.int32)      # what is really in front
    nearest_far = np.full((side, side), 1e9)
    for t in np.argsort(-far.mean(1), kind="stable"):
        if not facing[t]:
            continue
        x, y, z = across[t], down[t], far[t]
        x0, x1 = max(0, int(math.floor(x.min()))), min(side - 1, int(math.ceil(x.max())))
        y0, y1 = max(0, int(math.floor(y.min()))), min(side - 1, int(math.ceil(y.max())))
        whole = (y[1] - y[2]) * (x[0] - x[2]) + (x[2] - x[1]) * (y[0] - y[2])
        if x1 < x0 or y1 < y0 or abs(whole) < 1e-12:
            continue
        grid_x, grid_y = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
        a = ((y[1] - y[2]) * (grid_x - x[2]) + (x[2] - x[1]) * (grid_y - y[2])) / whole
        b = ((y[2] - y[0]) * (grid_x - x[2]) + (x[0] - x[2]) * (grid_y - y[2])) / whole
        c = 1 - a - b
        inside = (a >= 0) & (b >= 0) & (c >= 0)
        depth = 1.0 / (a / z[0] + b / z[1] + c / z[2] + 1e-30)
        window = (slice(y0, y1 + 1), slice(x0, x1 + 1))
        drawn[window][inside] = t
        drawn_far[window][inside] = depth[inside]
        nearer = inside & (depth < nearest_far[window])
        nearest[window][nearer] = t
        nearest_far[window][nearer] = depth[nearer]

    wrong = (drawn != nearest) & (drawn >= 0) & (drawn_far - nearest_far > DEPTH)
    if wrong.any():
        told_apart = np.abs(colours[drawn[wrong]] - colours[nearest[wrong]]).max(1) > COLOUR
        rows, columns = np.nonzero(wrong)
        wrong[rows[~told_apart], columns[~told_apart]] = False
    pairs = {}
    for a, b in zip(drawn[wrong], nearest[wrong]):
        pairs[(int(a), int(b))] = pairs.get((int(a), int(b)), 0) + 1
    if save:
        from PIL import Image
        # Left as the app draws it, right as it should be; a second file marks the difference.
        picture = np.full((side, side * 2, 3), 40, np.uint8)
        for k, ids in enumerate((drawn, nearest)):
            half = picture[:, k * side:(k + 1) * side]
            half[ids >= 0] = (np.clip(colours[ids[ids >= 0]], 0, 1) ** (1 / 2.2) * 255).astype(np.uint8)
        Image.fromarray(picture).save(save)
        picture[:, :side][wrong] = (255, 0, 255)
        Image.fromarray(picture).save(save.replace(".png", "-marked.png"))
    return int(wrong.sum()), pairs


def check(path, px, yaws, pitches, save):
    """Prints a file's line and the pairs of triangles that are wrong most often."""
    corners, colours = load(path)
    name = path.replace("\\", "/").split("/")[-1][:-4]
    total, views, where = 0, [], {}
    for pitch in pitches:
        for yaw in yaws:
            picture = f"{save}/{name}-{yaw:g}-{pitch:g}.png" if save else None
            bad, pairs = view(corners, colours, yaw, pitch, px, picture)
            total += bad
            if bad:
                views.append((bad, yaw, pitch))
            for pair, count in pairs.items():
                where[pair] = where.get(pair, 0) + count
    views.sort(reverse=True)
    worst = ", ".join(f"{bad} at {yaw:g}/{pitch:g}" for bad, yaw, pitch in views[:4])
    print(f"{name}: {len(corners)} triangles, {total} px wrong in {len(views)} of {len(yaws) * len(pitches)} views"
          + (f"; worst {worst}" if views else ""))
    for (a, b), count in sorted(where.items(), key=lambda entry: -entry[1])[:8]:
        over, under = corners[a].mean(0), corners[b].mean(0)
        print(f"    {count:6d} px: {a} at ({over[0]:.2f} {over[1]:.2f} {over[2]:.2f})"
              f" over {b} at ({under[0]:.2f} {under[1]:.2f} {under[2]:.2f})")
    return total


if __name__ == "__main__":
    arguments = sys.argv[1:]
    px, save = 300, None
    yaws, pitches = list(range(0, 360, 10)), [7, 16, 30, 48]
    while arguments and arguments[0].startswith("--"):
        name, value = arguments[0], arguments[1]
        if name == "--px":
            px = int(value)
        elif name == "--save":
            save = value
        elif name == "--yaws":
            yaws = [float(v) for v in value.split(",")]
        elif name == "--pitches":
            pitches = [float(v) for v in value.split(",")]
        else:
            sys.exit(f"unknown option {name}")
        arguments = arguments[2:]
    if not arguments:
        sys.exit(__doc__)
    print("all files:", sum(check(path, px, yaws, pitches, save) for path in arguments), "px wrong")
