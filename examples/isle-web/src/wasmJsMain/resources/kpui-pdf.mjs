// The PDF reader's documents in a page (WebPdf.kt): read and drawn by PDF.js, Mozilla's library
// that is Firefox's own reader, whose files lie in pdfjs/ beside this one. A browser gives a page
// no other way to draw a PDF. Loaded when the first document is opened, and PDF.js with it.
//
// Everything here is in a page's points from its top left corner, as the reader shows it: a page
// that the document turns is turned.
import * as pdfjs from './pdfjs/pdf.min.mjs';

const files = new URL('./pdfjs/', import.meta.url).href;
// The documents are read in a worker; only drawing is done here, a few milliseconds at a time.
pdfjs.GlobalWorkerOptions.workerSrc = files + 'pdf.worker.min.mjs';

// One worker reads every document, one after the other or side by side.
let worker = null;

/** How many places a search answers at most: a letter alone is on every line of a long document. */
const MOST_MATCHES = 5000;

/**
 * Opens the document in `bytes` (a Uint8Array, which is given away), with `password` if it is not
 * null. Answers `{ document, id, sizes }`, `sizes` being each page's width and height one after
 * the other, or `{ locked: true }` where it wants a password or another one, or `{}` where it is
 * no PDF or too damaged to read.
 */
export async function open(bytes, password) {
    worker ??= new pdfjs.PDFWorker();
    const task = pdfjs.getDocument({
        worker,
        data: bytes,
        password: password ?? undefined,
        // What documents may leave out and expect of their reader.
        standardFontDataUrl: files + 'standard_fonts/',
        cMapUrl: files + 'cmaps/',
        iccUrl: files + 'iccs/',
        wasmUrl: files + 'wasm/',
        verbosity: pdfjs.VerbosityLevel.ERRORS,
    });
    try {
        const document = await task.promise;
        const sizes = new Float32Array(document.numPages * 2);
        for (let index = 0; index < document.numPages; index++) {
            const view = (await document.getPage(index + 1)).getViewport({ scale: 1 });
            sizes[2 * index] = view.width;
            sizes[2 * index + 1] = view.height;
        }
        return { document, id: document.fingerprints[0] ?? '', sizes };
    } catch (problem) {
        task.destroy().catch(() => {});
        return problem?.name === 'PasswordException' ? { locked: true } : {};
    }
}

/** Gives back what the document holds; nothing of it can be asked for after. */
export function close(document) {
    document.loadingTask.destroy().catch(() => {});
}

/**
 * Draws the part of page `index` that begins `left`, `top` points from its corner, `scale` pixels
 * to a point, on a canvas of `width` × `height` pixels. Answers `{ done, cancel }`: `done` comes
 * to the canvas's context, or to null where the page could not be drawn or `cancel` was called.
 */
export function draw(document, index, left, top, scale, width, height) {
    let task = null, cancelled = false;
    const done = (async () => {
        try {
            const page = await document.getPage(index + 1);
            if (cancelled) return null;
            const canvas = window.document.createElement('canvas');
            canvas.width = width;
            canvas.height = height;
            const viewport = page.getViewport({ scale, offsetX: -left * scale, offsetY: -top * scale });
            task = page.render({ canvas, viewport });
            await task.promise;
            return canvas.getContext('2d');
        } catch (problem) {
            return null;
        }
    })();
    return {
        done,
        cancel() {
            cancelled = true;
            task?.cancel();
        },
    };
}

/**
 * Looks for `words` in the document's text, capitals and the kind of space between words not
 * counting. Answers `{ done, cancel }`: `done` comes to a Float32Array of the boxes around what
 * was found, six numbers each: the page, which place it belongs to (a place that runs over the
 * end of a line has a box on each line), and the box's left, top, width and height.
 */
export function search(document, words) {
    let cancelled = false;
    const done = (async () => {
        const wanted = plain(words);
        const found = [];
        if (!wanted.trim()) return new Float32Array(0);
        let places = 0;
        for (let index = 0; index < document.numPages && places < MOST_MATCHES && !cancelled; index++) {
            const page = await textOf(document, index);
            for (let at = page.text.indexOf(wanted); at >= 0 && places < MOST_MATCHES; at = page.text.indexOf(wanted, at + wanted.length)) {
                for (const box of boxesOf(page, at, at + wanted.length)) found.push(index, places, ...box);
                places++;
            }
        }
        return new Float32Array(found);
    })();
    return { done, cancel() { cancelled = true; } };
}

/** Lower case, each run of spaces and line ends one space. */
const plain = text => text.toLowerCase().replace(/\s+/g, ' ');

// Each document's pages as text, read once: a search types its words letter by letter.
const texts = new WeakMap();

function textOf(document, index) {
    let pages = texts.get(document);
    if (!pages) texts.set(document, pages = new Map());
    let page = pages.get(index);
    if (!page) pages.set(index, page = readText(document, index));
    return page;
}

/** A page's text in reading order, and where each piece of it stands. */
async function readText(document, index) {
    const page = await document.getPage(index + 1);
    const content = await page.getTextContent();
    const viewport = page.getViewport({ scale: 1 });
    const pieces = [];
    let text = '';
    for (const item of content.items) {
        if (item.str === undefined) continue;
        // Only where the lower case has as many letters is a place in it a place in the piece.
        let piece = item.str.toLowerCase();
        if (piece.length !== item.str.length) piece = item.str;
        piece = piece.replace(/\s/g, ' ');
        if (piece.trim()) {
            pieces.push({ item, at: text.length, style: content.styles[item.fontName], matrix: pdfjs.Util.transform(viewport.transform, item.transform) });
            text += piece;
        } else if (piece && !text.endsWith(' ')) {
            text += ' ';
        }
        // A line's end is a space between its last word and the next line's first.
        if (item.hasEOL && !text.endsWith(' ')) text += ' ';
    }
    return { text, pieces };
}

/** The boxes around the letters `from` to `to` of a page's text: one for each line they are on. */
function boxesOf(page, from, to) {
    const boxes = [];
    for (const piece of page.pieces) {
        const start = Math.max(from, piece.at) - piece.at;
        const end = Math.min(to, piece.at + piece.item.str.length) - piece.at;
        if (start >= end || !piece.item.str.substring(start, end).trim()) continue;
        const box = boxOf(piece, start, end);
        const last = boxes[boxes.length - 1];
        // The next piece of the same line: its box begins where the last one's ends, or near it.
        const sameLine = last && Math.abs(box[1] - last[1]) < last[3] / 2 && box[0] < last[0] + last[2] + last[3] && box[0] + box[2] > last[0] - last[3];
        if (sameLine) {
            const right = Math.max(last[0] + last[2], box[0] + box[2]), bottom = Math.max(last[1] + last[3], box[1] + box[3]);
            last[0] = Math.min(last[0], box[0]);
            last[1] = Math.min(last[1], box[1]);
            last[2] = right - last[0];
            last[3] = bottom - last[1];
        } else {
            boxes.push(box);
        }
    }
    return boxes;
}

const ruler = new OffscreenCanvas(1, 1).getContext('2d');

/** How far into `text` its first `count` letters reach, from 0 to 1. */
function reach(text, count, font) {
    if (count <= 0) return 0;
    if (count >= text.length) return 1;
    ruler.font = font;
    const whole = ruler.measureText(text).width;
    return whole > 0 ? ruler.measureText(text.substring(0, count)).width / whole : count / text.length;
}

/** The box around the letters `start` to `end` of a piece of text, which may stand at any angle. */
function boxOf(piece, start, end) {
    const { item, style, matrix } = piece;
    // The document's own font once a page with it was drawn; until then one of its kind, which
    // places a word within its piece nearly as well.
    const font = `100px "${item.fontName}", ${style?.fontFamily ?? 'sans-serif'}`;
    let before = reach(item.str, start, font), after = reach(item.str, end, font);
    if (item.dir === 'rtl') [before, after] = [1 - after, 1 - before];
    const size = Math.hypot(matrix[2], matrix[3]);
    const angle = Math.atan2(matrix[1], matrix[0]);
    // Along the line and up from it, on a page whose y grows downwards.
    let along = [Math.cos(angle), Math.sin(angle)], up = [Math.sin(angle), -Math.cos(angle)];
    let length = item.width, low = (style?.descent || -0.2) * size, high = (style?.ascent || 0.8) * size;
    if (style?.vertical) {
        // Written from top to bottom: the letters stand upright, in a column around the line.
        [along, up] = [[-up[0], -up[1]], along];
        length = item.height;
        low = -size / 2;
        high = size / 2;
    }
    let left = Infinity, top = Infinity, right = -Infinity, bottom = -Infinity;
    for (const s of [before * length, after * length]) for (const t of [low, high]) {
        const x = matrix[4] + along[0] * s + up[0] * t, y = matrix[5] + along[1] * s + up[1] * t;
        left = Math.min(left, x);
        top = Math.min(top, y);
        right = Math.max(right, x);
        bottom = Math.max(bottom, y);
    }
    return [left, top, right - left, bottom - top];
}

/**
 * The links on page `index`. Answers `{ numbers, addresses }`: for each link, `numbers` (a
 * Float32Array) has the page it leads to, or -1 for one that leads out of the document, then how
 * many boxes it has, then each box's left, top, width and height. `addresses` has the addresses
 * of those that lead out, in their order, a line each.
 */
export async function links(document, index) {
    const numbers = [], addresses = [];
    try {
        const page = await document.getPage(index + 1);
        const viewport = page.getViewport({ scale: 1 });
        for (const link of await page.getAnnotations()) {
            if (link.subtype !== 'Link') continue;
            let target = -1;
            if (link.dest) target = await pageOf(document, link.dest);
            else if (link.action) target = { FirstPage: 0, LastPage: document.numPages - 1, NextPage: index + 1, PrevPage: index - 1 }[link.action] ?? -1;
            const leaves = target < 0 && typeof link.url === 'string' && !link.url.includes('\n');
            if (!leaves && !(target >= 0 && target < document.numPages)) continue;
            const boxes = [];
            // Where the link's text runs over a line's end, the document may say where on each line.
            const corners = link.quadPoints?.length >= 8 ? link.quadPoints : null;
            for (let at = 0; corners && at + 8 <= corners.length; at += 8) {
                const xs = [], ys = [];
                for (let point = at; point < at + 8; point += 2) {
                    const [x, y] = viewport.convertToViewportPoint(corners[point], corners[point + 1]);
                    xs.push(x);
                    ys.push(y);
                }
                boxes.push(Math.min(...xs), Math.min(...ys), Math.max(...xs) - Math.min(...xs), Math.max(...ys) - Math.min(...ys));
            }
            if (!boxes.length) {
                const [x1, y1] = viewport.convertToViewportPoint(link.rect[0], link.rect[1]);
                const [x2, y2] = viewport.convertToViewportPoint(link.rect[2], link.rect[3]);
                boxes.push(Math.min(x1, x2), Math.min(y1, y2), Math.abs(x2 - x1), Math.abs(y2 - y1));
            }
            numbers.push(leaves ? -1 : target, boxes.length / 4, ...boxes);
            if (leaves) addresses.push(link.url);
        }
    } catch (problem) {
        // A page whose links cannot be read has none.
    }
    return { numbers: new Float32Array(numbers), addresses: addresses.join('\n') };
}

/** The page a destination is on, which a document gives by a name or by the page itself; -1 where there is none. */
async function pageOf(document, destination) {
    try {
        const place = typeof destination === 'string' ? await document.getDestination(destination) : destination;
        const page = place?.[0];
        if (Number.isInteger(page)) return page;
        return page ? await document.getPageIndex(page) : -1;
    } catch (problem) {
        return -1;
    }
}
