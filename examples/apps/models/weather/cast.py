"""Everyone of CAST in each of their scenes: see README.md."""
import bedroom
import living
import office
import park
from person import *

SCENES = {"runner": park.runner, "reader": living.reader, "sleeper": bedroom.sleeper, "riser": bedroom.riser, "worker": office.worker}


def build(who, folder, keep=False, scenes=SCENES):
    """One of them asleep, up, at work, in the park and in the armchair as files in folder: name to path."""
    made = {}
    # A person is some 200 pixels tall on a phone, and worked out anew in every frame.
    coarser(0.5)
    for name in scenes:
        start()
        SCENES[name](who)
        made[name] = export(f"{who.name}-{name}", folder, keep)
    coarser(1.0)
    return made
