#!/usr/bin/env python3
"""Makes the keyboard's list of emoji (APPS-ROADMAP.md, W10) from emojibase-data.

emojibase-data (https://emojibase.dev, MIT, Miles Johnson) holds Unicode's emoji in the order
and the groups of `emoji-test.txt`, with the names and search words of Unicode CLDR's
annotations in each language (Unicode License v3). This writes one line for each emoji,

    group<TAB>tones<TAB>emoji<TAB>English name|search words<TAB>German name|search words

to `src/main/assets/keyboard/emoji.txt`, which `KeyboardService` loads when the emoji are first
opened. `group` is Unicode's (0 smileys, 1 people, 3 animals, 4 food, 5 travel, 6 activities,
7 objects, 8 symbols, 9 flags); `tones` is 1 where the five skin tones are made by putting the
modifier after the emoji's first code point, as `Emoji.toned` does.

    npm pack emojibase-data@18.0.0 && tar xzf emojibase-data-18.0.0.tgz
    python3 examples/keyboard-android/scripts/keyboard_emoji.py package
"""

import json
import pathlib
import sys

TONES = ["\U0001F3FB", "\U0001F3FC", "\U0001F3FD", "\U0001F3FE", "\U0001F3FF"]


def toned(emoji, tone):
    """The emoji with a skin tone, as the keyboard makes it: after the first code point."""
    rest = emoji[1:]
    if rest.startswith("\uFE0F"):
        rest = rest[1:]
    return emoji[0] + tone + rest


def names(entry):
    words = " ".join(tag for tag in entry.get("tags", []) if "\t" not in tag and "|" not in tag)
    return f"{entry['label']}|{words}"


def main():
    package = pathlib.Path(sys.argv[1])
    english = json.loads((package / "en/data.json").read_text(encoding="utf-8"))
    german = {entry["hexcode"]: entry for entry in json.loads((package / "de/data.json").read_text(encoding="utf-8"))}
    lines = []
    for entry in sorted((e for e in english if e.get("group") not in (None, 2)), key=lambda e: e["order"]):
        emoji = entry["emoji"]
        skins = [skin["emoji"] for skin in entry.get("skins", [])]
        tones = int(len(skins) == 5 and all(toned(emoji, TONES[i]) == skins[i] for i in range(5)))
        lines.append(f"{entry['group']}\t{tones}\t{emoji}\t{names(entry)}\t{names(german.get(entry['hexcode'], entry))}\n")
    out = pathlib.Path(__file__).resolve().parent.parent / "src/main/assets/keyboard/emoji.txt"
    out.write_text("".join(lines), encoding="utf-8")
    print(f"{out}: {len(lines)} emoji, {sum(line.split(chr(9))[1] == '1' for line in lines)} with skin tones")


if __name__ == "__main__":
    main()
