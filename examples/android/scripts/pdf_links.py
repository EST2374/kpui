#!/usr/bin/env python3
"""Writes a PDF whose first page links to the others in every way a PDF can (W7).

Tools write a link to a page of the same document in different forms: LibreOffice as a /Dest
straight on the link, pdfLaTeX's hyperref as a GoTo action to a named destination, others
with a page array; and the destination's view as /XYZ, /Fit or /FitH. Android's PdfRenderer
gives only GoTo actions to an /XYZ view (3 of the 12 here), so the PDF reader reads the rest
from the file (PdfLinkReader). Every link of the first page leads to its own page, whose
heading says which link that was, so a tap shows which forms work:

    python3 examples/android/scripts/pdf_links.py build/pdf-links.pdf
    adb -s <serial> push build/pdf-links.pdf /sdcard/Download/

then open it from Files with "kpui PDF".
"""

import sys

# How each link names its target, by the link's label; the target is the link's place + 2.
# A "dest" names the target on the link (/Dest), a "goto" in a GoTo action (/A ... /D);
# "(...)" is a named destination in the /Names tree, "/..." one in the catalog's /Dests.
LINKS = [
    ("/Dest [page /XYZ null null null]", "dest", "[{page} /XYZ null null null]"),
    ("/Dest [page /XYZ 0 842 0]", "dest", "[{page} /XYZ 0 842 0]"),
    ("/Dest [page /Fit]", "dest", "[{page} /Fit]"),
    ("/Dest (named) to /XYZ", "dest", "(named-xyz)"),
    ("/Dest /named to /Fit", "dest", "/namedfit"),
    ("GoTo /D [page /XYZ null null null]", "goto", "[{page} /XYZ null null null]"),
    ("GoTo /D [page /XYZ 0 842 0]", "goto", "[{page} /XYZ 0 842 0]"),
    ("GoTo /D [page /Fit]", "goto", "[{page} /Fit]"),
    ("GoTo /D (named) to /XYZ", "goto", "(goto-xyz)"),
    ("GoTo /D /named to /FitH", "goto", "/gotofith"),
    ("GoTo /D (named) to /Fit", "goto", "(goto-fit)"),
    ("/Dest [page number /Fit], no reference", "dest", "[{number} /Fit]"),
]
URI = "https://example.org/"

PAGES = len(LINKS) + 1
WIDTH, HEIGHT = 595, 842


def main(out: str) -> None:
    objects: dict[int, bytes] = {}
    # 1 catalog, 2 pages, 3 font, 4 names dict, 5 dests dict; pages from 10, contents from 40,
    # annotations from 70.
    page_ids = [10 + i for i in range(PAGES)]
    content_ids = [40 + i for i in range(PAGES)]

    def ref(page: int) -> str:
        """Page [page], counted from 1, as a reference."""
        return f"{page_ids[page - 1]} 0 R"

    annots = []
    content = ["BT /F1 20 Tf 52 790 Td (Links to the other pages) Tj ET"]
    y = 740
    for n, (label, where, target) in enumerate(LINKS + [("Web link (URI action)", "uri", URI)]):
        page = n + 2
        content.append(f"BT /F1 13 Tf 60 {y} Td ({label} -> page {page if where != 'uri' else 'web'}) Tj ET")
        content.append(f"0 0 1 RG 1 w 52 {y - 10} 490 32 re S")
        rect = f"[52 {y - 10} 542 {y + 22}]"
        if where == "uri":
            action = f"/A << /S /URI /URI ({target}) >>"
        elif where == "dest":
            action = f"/Dest {target.format(page=ref(page), number=page - 1)}"
        else:
            action = f"/A << /S /GoTo /D {target.format(page=ref(page), number=page - 1)} >>"
        annot_id = 70 + n
        objects[annot_id] = f"<< /Type /Annot /Subtype /Link /Rect {rect} /Border [0 0 0] {action} >>".encode()
        annots.append(f"{annot_id} 0 R")
        y -= 48

    for i in range(PAGES):
        if i == 0:
            stream = "\n".join(content)
        else:
            stream = (
                f"BT /F1 64 Tf 150 480 Td (Page {i + 1}) Tj ET\n"
                f"BT /F1 13 Tf 60 420 Td (Reached by: {LINKS[i - 1][0]}) Tj ET"
            )
        data = stream.encode()
        objects[content_ids[i]] = b"<< /Length %d >>\nstream\n" % len(data) + data + b"\nendstream"
        extra = f" /Annots [{' '.join(annots)}]" if i == 0 else ""
        objects[page_ids[i]] = (
            f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {WIDTH} {HEIGHT}] "
            f"/Resources << /Font << /F1 3 0 R >> >> /Contents {content_ids[i]} 0 R{extra} >>"
        ).encode()

    def page_of(name: str) -> int:
        return next(n + 2 for n, link in enumerate(LINKS) if link[2] == name)

    objects[1] = b"<< /Type /Catalog /Pages 2 0 R /Names 4 0 R /Dests 5 0 R >>"
    objects[2] = f"<< /Type /Pages /Count {PAGES} /Kids [{' '.join(f'{p} 0 R' for p in page_ids)}] >>".encode()
    objects[3] = b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
    # A name tree keeps its keys sorted.
    objects[4] = (
        f"<< /Dests << /Names ["
        f"(goto-fit) [{ref(page_of('(goto-fit)'))} /Fit] "
        f"(goto-xyz) [{ref(page_of('(goto-xyz)'))} /XYZ 0 842 0] "
        f"(named-xyz) [{ref(page_of('(named-xyz)'))} /XYZ 0 842 0]"
        f"] >> >>"
    ).encode()
    objects[5] = (
        f"<< /gotofith [{ref(page_of('/gotofith'))} /FitH 842] "
        f"/namedfit [{ref(page_of('/namedfit'))} /Fit] >>"
    ).encode()

    out_bytes = bytearray(b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n")
    offsets = {}
    for number in sorted(objects):
        offsets[number] = len(out_bytes)
        out_bytes += b"%d 0 obj\n" % number + objects[number] + b"\nendobj\n"
    size = max(objects) + 1
    xref = len(out_bytes)
    out_bytes += b"xref\n0 %d\n0000000000 65535 f \n" % size
    for number in range(1, size):
        out_bytes += b"%010d 00000 n \n" % offsets[number] if number in offsets else b"0000000000 65535 f \n"
    out_bytes += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (size, xref)
    with open(out, "wb") as f:
        f.write(out_bytes)


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "pdf-links.pdf")
