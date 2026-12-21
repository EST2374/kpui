#!/usr/bin/env python3
"""Makes the keyboard's word lists (APPS-ROADMAP.md, W10) from AOSP LatinIME's.

LatinIME's `dictionaries/<lang>_wordlist.combined.gz` are under the Apache License 2.0
(LatinIME's NOTICE). This keeps the most frequent words of each, without those LatinIME marks
offensive or as non-words, and writes them as `word<TAB>frequency` lines, most frequent first,
to `src/main/assets/keyboard/<lang>.txt`, which `KeyboardService` loads.

    python3 examples/keyboard-android/scripts/keyboard_words.py path/to/de_wordlist.combined.gz de
    python3 examples/keyboard-android/scripts/keyboard_words.py path/to/en_wordlist.combined.gz en

The lists come from
https://android.googlesource.com/platform/packages/inputmethods/LatinIME/+/refs/heads/main/dictionaries/
(`?format=TEXT` gives them base64-encoded).
"""

import gzip
import pathlib
import sys

KEEP = 50_000


def words(path):
    with gzip.open(path, "rt", encoding="utf-8") as lines:
        for line in lines:
            line = line.strip()
            if not line.startswith("word="):
                continue
            fields = dict(part.split("=", 1) for part in line.split(",") if "=" in part)
            flags = fields.get("flags", "")
            if "offensive" in flags or "nonword" in flags or fields.get("possibly_offensive") == "true":
                continue
            word = fields["word"]
            if not word or any(c.isspace() for c in word):
                continue
            yield word, int(fields["f"])


def main():
    source, language = sys.argv[1], sys.argv[2]
    best = sorted(words(source), key=lambda item: -item[1])[:KEEP]
    out = pathlib.Path(__file__).resolve().parent.parent / "src/main/assets/keyboard" / f"{language}.txt"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("".join(f"{word}\t{frequency}\n" for word, frequency in best), encoding="utf-8")
    print(f"{out}: {len(best)} words")


if __name__ == "__main__":
    main()
