#!/usr/bin/env python3
"""Prints the table of Graphemes.kt: the Unicode properties that say where one character ends.

Needs the `regex` package (pip install regex), whose Unicode data decides the version; paste the
output over the table in kpui-core/src/commonMain/kotlin/dev/kpui/Graphemes.kt and say the
version in its KDoc. GraphemesTest holds cases for every rule.
"""
import regex

OTHER, CR, LF, CONTROL, EXTEND, ZWJ, SPACING_MARK, PREPEND = range(8)
HANGUL_L, HANGUL_V, HANGUL_T, HANGUL_LV, HANGUL_LVT, REGIONAL, PICTOGRAPH, CONSONANT, LINKER, LINKER_ALONE = range(8, 18)

BREAK = {
    "CR": CR, "LF": LF, "Control": CONTROL, "Extend": EXTEND, "ZWJ": ZWJ, "SpacingMark": SPACING_MARK,
    "Prepend": PREPEND, "L": HANGUL_L, "V": HANGUL_V, "T": HANGUL_T, "LV": HANGUL_LV, "LVT": HANGUL_LVT,
    "Regional_Indicator": REGIONAL,
}


def members(pattern):
    found = regex.compile(pattern)
    return {c for c in range(0x110000) if not 0xD800 <= c <= 0xDFFF and found.match(chr(c))}


def main():
    kinds = [OTHER] * 0x110000
    for name, kind in BREAK.items():
        for c in members(r"\p{GCB=%s}" % name):
            kinds[c] = kind
    # A lone half of a surrogate pair is a control character to the rules.
    for c in range(0xD800, 0xE000):
        kinds[c] = CONTROL
    for name, kind in (("Extended_Pictographic", PICTOGRAPH), ("InCB=Consonant", CONSONANT), ("InCB=Linker", LINKER)):
        for c in members(r"\p{%s}" % name):
            # The rules ask these of characters that are otherwise nothing; most linkers are marks.
            if kind == LINKER and kinds[c] == OTHER:
                kinds[c] = LINKER_ALONE
                continue
            assert kinds[c] == (EXTEND if kind == LINKER else OTHER), hex(c)
            kinds[c] = kind
    # What the conjunct rule lets stand between a consonant and the next: checked against the
    # code, which takes marks, linkers and the joiner.
    between = members(r"\p{InCB=Extend}")
    taken = {c for c in range(0x110000) if kinds[c] in (EXTEND, ZWJ)}  # linkers are neither
    assert between - taken == set(), sorted(map(hex, between - taken))[:20]
    assert taken - between == {0x200C}, sorted(map(hex, taken - between))[:20]
    # Hangul syllables are told by arithmetic, in the code.
    for c in range(0xAC00, 0xD7A4):
        assert kinds[c] == (HANGUL_LV if (c - 0xAC00) % 28 == 0 else HANGUL_LVT)
        kinds[c] = OTHER
    starts = []
    last = OTHER
    for c in range(0x300, 0x110000):
        if kinds[c] != last:
            starts.append((c << 5) | kinds[c])
            last = kinds[c]
    # Below U+0300 the code decides by itself.
    low = {c: kinds[c] for c in range(0x300) if kinds[c] != OTHER}
    expected = {0x0D: CR, 0x0A: LF, 0xAD: CONTROL, 0xA9: PICTOGRAPH, 0xAE: PICTOGRAPH}
    expected.update({c: CONTROL for c in list(range(0x20)) + list(range(0x7F, 0xA0)) if c not in (0x0D, 0x0A)})
    assert low == expected
    lines = []
    for i in range(0, len(starts), 10):
        lines.append("        " + ", ".join("0x%X" % s for s in starts[i:i + 10]) + ",")
    print("\n".join(lines))
    print("// %d entries" % len(starts))


main()
