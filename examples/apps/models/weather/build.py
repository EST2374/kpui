"""
Models the weather's scenes and its people and puts them into the app: `python build.py`, with
`pip install bpy`. `python build.py --keep <folder>` leaves the .blend files and the .glb files
there; names after it (`office`, `noah`) build only those.
"""
import sys
import tempfile

import bedroom
import cast
import forest
import house
import kitchen
import kit
import living
import office
import park
import train
from person import CAST

COMMENT = """/**
 * {what}, modelled in Blender by `examples/apps/models/weather/build.py`, as base64 of the .glb
 * files: the apps have no files of their own on their platforms. Made by that script, not by hand.
 */
"""

PLACES = {
    "house": (house, "The house of the weather's scenes"),
    "bedroom": (bedroom, "The bedroom"),
    "kitchen": (kitchen, "The kitchen"),
    "office": (office, "The office"),
    "train": (train, "The train and the town it passes"),
    "park": (park, "The park"),
    "forest": (forest, "The forest of the weekend"),
    "living": (living, "The living room and its cat"),
}

if __name__ == "__main__":
    arguments = sys.argv[1:]
    keep = "--keep" in arguments
    folder = arguments[arguments.index("--keep") + 1] if keep else tempfile.mkdtemp()
    asked = [a for a in arguments if a in PLACES or a in CAST] or [*PLACES, *CAST]
    for name in asked:
        if name in PLACES:
            module, what = PLACES[name]
            made = module.build(folder, keep)
        else:
            what = f"{name.capitalize()}, one of the weather's people, at every hour of the day"
            made = cast.build(CAST[name], folder, keep)
        kit.embed(made, f"{name.capitalize()}Models", COMMENT.format(what=what))
