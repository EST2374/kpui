"""
Models the isle launcher's island and puts it into the app: `python build.py`, with
`pip install bpy`. `python build.py --keep <folder>` leaves the .blend and the .glb files there.
"""
import sys
import tempfile

import isle
from isle import kit

COMMENT = """/**
 * The island's buildings, trees, boat and clouds, modelled in Blender by
 * `examples/apps/models/isle/build.py`, as base64 of the .glb files: the apps have no files of
 * their own on their platforms. Made by that script, not by hand.
 */
"""

if __name__ == "__main__":
    arguments = sys.argv[1:]
    keep = "--keep" in arguments
    folder = arguments[arguments.index("--keep") + 1] if keep else tempfile.mkdtemp()
    kit.embed(isle.build(folder, keep), "IsleModels", COMMENT, "isle")
