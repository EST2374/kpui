#!/usr/bin/env python3
"""Writes the documents of WebPdfTest into the folder of this script.

    pip install reportlab pypdf cryptography
    python3 make_documents.py

handbook.pdf   five pages: A4 with links to the others and to an address, A4 with a line on its
               side and a word drawn in two pieces, A4 on its side, Letter, and A4 that says it
               is to be shown turned by 90 degrees. Its fonts are the standard ones, which a PDF
               does not carry: the reader brings them.
locked.pdf     the same behind the password "kpui" (AES-256). Its bytes differ at every run,
               since the keys are made from random numbers.
"""
from pathlib import Path

from pypdf import PdfReader, PdfWriter
from reportlab.lib.pagesizes import A4, landscape, letter
from reportlab.pdfgen import canvas

here = Path(__file__).parent
PAGES = 5


def handbook(path):
    # invariant: no date and no random id, so that a second run writes the same file.
    c = canvas.Canvas(str(path), pagesize=A4, invariant=1)
    width, height = A4
    c.setTitle("Handbook")
    c.setFont("Helvetica-Bold", 24)
    c.drawString(56, height - 80, "The Harbour Handbook")
    c.setFont("Helvetica", 12)
    for page in range(2, PAGES + 1):
        y = height - 120 - 22 * (page - 2)
        c.drawString(56, y, f"Chapter {page}: Tides and lighthouses")
        c.linkAbsolute("", f"p{page}", (56, y - 3, 300, y + 12))
    c.setFillColorRGB(0.1, 0.3, 0.8)
    c.drawString(56, height - 300, "kpui on the web")
    c.linkURL("https://est2374.github.io/kpui/", (56, height - 303, 200, height - 288))
    c.setFillColorRGB(0, 0, 0)
    c.drawString(56, height - 340, "The lighthouse keeper counts seven ships tonight.")
    c.showPage()
    for page in range(2, PAGES + 1):
        size = landscape(A4) if page == 3 else letter if page == 4 else A4
        # The library takes the size of a turned page as the one it shows at.
        c.setPageSize(landscape(A4) if page == 5 else size)
        c.bookmarkPage(f"p{page}")
        c.setFont("Times-Bold", 20)
        c.drawString(56, size[1] - 80, f"Chapter {page}")
        c.setFont("Times-Roman", 12)
        for line in range(12):
            c.drawString(56, size[1] - 120 - 18 * line, f"Line {line + 1} of page {page}: the tide turns at the lighthouse and the harbour fills.")
        if page == 2:
            c.saveState()
            c.translate(size[0] - 60, 200)
            c.rotate(90)
            c.drawString(0, 0, "Sideways lantern note")
            c.restoreState()
            c.drawString(56, 300, "bea")
            c.drawString(56 + c.stringWidth("bea", "Times-Roman", 12), 300, "con split in two")
        if page == 5:
            c.setPageRotation(90)
        c.showPage()
    c.save()


handbook(here / "handbook.pdf")
locked = PdfWriter()
for page in PdfReader(here / "handbook.pdf").pages:
    locked.add_page(page)
locked.encrypt("kpui", algorithm="AES-256")
locked.write(here / "locked.pdf")
