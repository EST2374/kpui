#!/usr/bin/env python3
"""Makes the keyboard's word lists (APPS-ROADMAP.md, W10) from AOSP LatinIME's.

LatinIME's `dictionaries/<lang>_wordlist.combined.gz` are under the Apache License 2.0
(LatinIME's NOTICE). This keeps the words of each and writes them as `word<TAB>frequency` lines to
`src/main/assets/keyboard/<lang>.txt`, which `KeyboardService` loads. They are sorted by the
lowercase word, as the keyboard's `WordList` keeps them, which also packs best in the APK.

Words LatinIME marks as offensive get the frequency 0: the keyboard knows them, so it changes none
that is typed, and offers none. LatinIME marks a word for one of its meanings, and
so some of the most usual ones ("kommen", "extrem", "gonna"): those in HARMLESS stay as they are.

LatinIME has the frequency 0 for two other kinds as well. Slips it knows ("amd", "os" for "is") are
no words and left out here, or they would be kept as they were typed. Words it would not offer, being
short or strange ("co", "admin"), count as rare ones: at most RARE where they are written small.

All of them are kept, the rare ones too: a word the keyboard does not know is changed into one
it knows, and of 50,000 German words "Minute", "Butter" and "wunderschön" are none.

    python3 examples/keyboard-android/scripts/keyboard_words.py path/to/de_wordlist.combined.gz de
    python3 examples/keyboard-android/scripts/keyboard_words.py path/to/en_wordlist.combined.gz en

The lists come from
https://android.googlesource.com/platform/packages/inputmethods/LatinIME/+/refs/heads/main/dictionaries/
(`?format=TEXT` gives them base64-encoded).
"""

import gzip
import pathlib
import sys

RARE = 60

HARMLESS = set(
    "kommen gekommen extrem weißer dreier böse eindringen offensive offensiven offensiver offensives "
    "Gegenoffensive Gegenoffensiven reif ausgezogen jüdisch verdammt sinnlich schmutzig dreckig geblasen "
    "blasen rasiert besoffen lecken dumm Dummkopf "
    "naked offensive offensives inoffensive seminal screw screws screwed kW kinda gonna wanna gotta gimme "
    "lemme dunno sorta gotcha ain't ma'am y'all what'd so's baton batons ids serials insertions fetus fetuses "
    "morphine supremacy placenta uterus urine urinary stripping nasty naughty harem penthouse config dev asap "
    "ow hmm heh hah hon fella fellas".split()
)


def words(path):
    with gzip.open(path, "rt", encoding="utf-8") as lines:
        for line in lines:
            line = line.strip()
            if not line.startswith("word="):
                continue
            fields = dict(part.split("=", 1) for part in line.split(",") if "=" in part)
            flags = fields.get("flags", "")
            word = fields["word"]
            marked = "offensive" in flags or "nonword" in flags or fields.get("possibly_offensive") == "true"
            if not word or any(c.isspace() for c in word):
                continue
            if fields.get("not_a_word") == "true":
                continue
            frequency = int(fields["f"])
            if marked and word not in HARMLESS or word == "KKK":
                frequency = 0
            elif frequency == 0:
                frequency = int(fields.get("originalFreq", 0)) or RARE
                if word.islower() and word not in HARMLESS:
                    frequency = min(frequency, RARE)
            yield word, frequency


def main():
    source, language = sys.argv[1], sys.argv[2]
    best = sorted(words(source), key=lambda item: (item[0].lower(), -item[1]))
    out = pathlib.Path(__file__).resolve().parent.parent / "src/main/assets/keyboard" / f"{language}.txt"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("".join(f"{word}\t{frequency}\n" for word, frequency in best), encoding="utf-8")
    print(f"{out}: {len(best)} words")


if __name__ == "__main__":
    main()
