// Folders of the computer or phone, as far as a browser lets a page have them.
package dev.kpui.examples.isle.web

import kotlin.js.Promise

/**
 * What the page does with a folder's handle (`FileSystemDirectoryHandle`). A path is relative to
 * that folder, with `/` between its parts and empty for the folder itself.
 *
 * Every promise is kept: with `{ value }`, or with `{ error, message }` where the browser threw,
 * whose name says what went wrong.
 */
internal external interface DiskFolders : JsAny {
    /** Whether the page can be given a folder to change: Chromium's browsers do it, the others hand over its files to be read ([pickToRead]). */
    fun canPick(): Boolean

    /** Asks the user for a folder that the page may change; its handle, or null when none was chosen. */
    fun pick(): Promise<JsAny>

    /** Asks the user for a folder to be read; a handle that has its files as they are now and refuses changes, or null. */
    fun pickToRead(): Promise<JsAny>

    /** The handle that [app] kept with [keep], or null. */
    fun kept(app: String): Promise<JsAny>

    /** Keeps [handle] for [app]'s next visit in place of the one before. */
    fun keep(app: String, handle: JsAny): Promise<JsAny>

    /** `granted`, `denied` or `prompt`; with [ask] the browser asks the user where it is open yet. */
    fun permission(root: JsAny, ask: Boolean): Promise<JsAny>

    /** The entries of a folder, as `{ name, folder, size, modified }`; a folder's size is the number of its entries. */
    fun list(root: JsAny, path: String): Promise<JsAny>

    /**
     * Every file below a folder, as `{ path, size, modified }`; without [hidden] none whose name, or
     * a folder's above it, starts with a dot. It stops where [wanted] says no.
     */
    fun walk(root: JsAny, path: String, hidden: Boolean, wanted: () -> Boolean): Promise<JsAny>

    /** Whether there is a file or folder at [path]. */
    fun exists(root: JsAny, path: String): Promise<JsAny>

    /** The browser's `File` at [path]. */
    fun file(root: JsAny, path: String): Promise<JsAny>

    /** The first [size] bytes of each of the files at [paths] (an array), as `Uint8Array`s in their order; null for one that cannot be read. */
    fun heads(root: JsAny, paths: JsAny, size: Int): Promise<JsAny>

    /** The text of a file. */
    fun read(root: JsAny, path: String): Promise<JsAny>

    /** Writes a file, which is made where it is missing. */
    fun write(root: JsAny, path: String, text: String): Promise<JsAny>

    /** Writes a file from a `Blob`, as [write] does. */
    fun writeBlob(root: JsAny, path: String, blob: JsAny): Promise<JsAny>

    /** Makes a folder and those above it. */
    fun makeFolder(root: JsAny, path: String): Promise<JsAny>

    /** Copies a file, or a folder with everything in it. */
    fun copy(root: JsAny, from: String, to: String): Promise<JsAny>

    /**
     * Moves a file, or a folder with everything in it, to [to], where nothing may be: a browser puts
     * a file over another without a word. Files keep their time where the browser can move them. No
     * browser moves a folder of the disk, so that is made anew and its files moved one by one. Where
     * that does not work it is copied, and the old one deleted. When it fails everything is where it
     * was, or the message says that it is not.
     */
    fun move(root: JsAny, from: String, to: String): Promise<JsAny>

    /** Deletes a file, or a folder with everything in it. */
    fun remove(root: JsAny, path: String): Promise<JsAny>

    /** Packs what is at the [paths] (an array), which are in one folder, into the zip file [to]. */
    fun compress(root: JsAny, paths: JsAny, to: String): Promise<JsAny>

    /** Unpacks the zip file [path] into the folder [to]. */
    fun extract(root: JsAny, path: String, to: String): Promise<JsAny>
}

// In one piece, since the functions share their way down a path. Errors of its own have the name
// `Said` and a message for the user.
internal fun diskFolders(): DiskFolders = js(
    """(() => {
        const parts = path => path.split('/').filter(part => part !== '');
        const down = async (root, names, create) => {
            let folder = root;
            for (const name of names) folder = await folder.getDirectoryHandle(name, { create: create || false });
            return folder;
        };
        const above = async (root, path) => {
            const names = parts(path), name = names.pop();
            return [await down(root, names), name];
        };
        const entry = async (root, path) => {
            const [folder, name] = await above(root, path);
            if (name === undefined) return root;
            try {
                return await folder.getFileHandle(name);
            } catch (e) {
                if (e.name !== 'TypeMismatchError') throw e;
                return folder.getDirectoryHandle(name);
            }
        };
        const said = message => { const e = new Error(message); e.name = 'Said'; return e; };
        const kept = promise => promise.then(
            value => ({ value }),
            e => ({ error: e && e.name || 'Error', message: String(e && e.message || e) }),
        );
        // What is half written is never put in the file's place.
        const fill = async (folder, name, work) => {
            const out = await (await folder.getFileHandle(name, { create: true })).createWritable();
            try {
                await work(out);
            } catch (e) {
                await out.abort().catch(() => {});
                throw e;
            }
            await out.close();
        };
        const copyInto = async (from, folder, name) => {
            if (from.kind === 'file') {
                const file = await from.getFile();
                return fill(folder, name, out => file.stream().pipeTo(out, { preventClose: true, preventAbort: true }));
            }
            const made = await folder.getDirectoryHandle(name, { create: true });
            for await (const child of from.values()) await copyInto(child, made, child.name);
        };
        // What was done is noted in [done] with what takes it back.
        const moveInto = async (parent, handle, folder, name, done) => {
            const old = handle.name;
            if (handle.kind === 'file') {
                await handle.move(folder, name);
                done.push(() => handle.move(parent, old));
                return;
            }
            const made = await folder.getDirectoryHandle(name, { create: true });
            done.push(() => folder.removeEntry(name));
            for (const child of await inside(handle)) await moveInto(handle, child, made, child.name, done);
            // Refused when something new is in it: then it all goes back.
            await parent.removeEntry(old);
            done.push(() => parent.getDirectoryHandle(old, { create: true }));
        };
        const move = async (root, from, to) => {
            const [parent, old] = await above(root, from), [folder, name] = await above(root, to), source = await entry(root, from);
            if (FileSystemFileHandle.prototype.move) {
                const done = [];
                try {
                    return await moveInto(parent, source, folder, name, done);
                } catch (e) {
                    try {
                        for (const back of done.reverse()) await back();
                    } catch (e) {
                        throw said('Only some of "' + old + '" could be moved. The rest is where it was');
                    }
                }
            }
            try {
                await copyInto(await entry(root, from), folder, name);
            } catch (e) {
                // Half a copy looks like a whole one.
                await folder.removeEntry(name, { recursive: true }).catch(() => {});
                throw e;
            }
            await parent.removeEntry(old, { recursive: true }).catch(e => { throw said('"' + old + '" was copied, but could not be removed where it was'); });
        };
        // A disk is asked for many files at once, but not for all of a folder's thousands.
        const each = async (all, work) => {
            const done = [];
            for (let i = 0; i < all.length; i += 64) done.push(...await Promise.all(all.slice(i, i + 64).map(work)));
            return done;
        };
        const inside = async folder => {
            const all = [];
            for await (const child of folder.values()) all.push(child);
            return all;
        };
        const store = (mode, work) => new Promise((done, failed) => {
            const opening = indexedDB.open('kpui-isle-folder', 1);
            opening.onupgradeneeded = () => opening.result.createObjectStore('folders');
            opening.onerror = () => failed(opening.error);
            opening.onsuccess = () => {
                const db = opening.result, change = db.transaction('folders', mode);
                const asked = work(change.objectStore('folders'));
                change.oncomplete = () => { db.close(); done(asked.result); };
                change.onabort = change.onerror = () => { db.close(); failed(change.error); };
            };
        });
        const table = new Uint32Array(256).map((_, n) => {
            for (let k = 0; k < 8; k++) n = n & 1 ? 0xedb88320 ^ (n >>> 1) : n >>> 1;
            return n;
        });
        const summing = () => {
            let c = -1, length = 0;
            return {
                add: bytes => {
                    for (let i = 0; i < bytes.length; i++) c = table[(c ^ bytes[i]) & 255] ^ (c >>> 8);
                    length += bytes.length;
                },
                get crc() { return ~c >>> 0; },
                get length() { return length; },
            };
        };
        // Counts what goes through, and adds it up.
        const through = sum => new TransformStream({ transform(bytes, on) { sum.add(bytes); on.enqueue(bytes); } });
        const FOUR_GB = 0xffffffff;
        const zip = async (root, paths, out) => {
            const index = [];
            let at = 0;
            const put = async bytes => { await out.write(bytes); at += bytes.byteLength; };
            const add = async (handle, name) => {
                const isFolder = handle.kind === 'directory';
                const file = isFolder ? null : await handle.getFile();
                const title = new TextEncoder().encode(isFolder ? name + '/' : name);
                const day = isFolder ? new Date() : new Date(file.lastModified);
                const start = at;
                // What the entry and the index both say: UTF-8 names, how it is packed, when, the sum, the sizes.
                const both = new DataView(new ArrayBuffer(26));
                const time = day.getHours() << 11 | day.getMinutes() << 5 | day.getSeconds() >> 1;
                const date = Math.max(0, day.getFullYear() - 1980) << 9 | day.getMonth() + 1 << 5 | day.getDate();
                [20, 0x0800, isFolder ? 0 : 8, time, date].forEach((value, i) => both.setUint16(2 * i, value, true));
                both.setUint16(22, title.length, true);
                await put(new Uint8Array([0x50, 0x4b, 3, 4]));
                await put(both.buffer);
                await put(title);
                if (!isFolder) {
                    const plain = summing(), from = at;
                    await file.stream().pipeThrough(through(plain)).pipeThrough(new CompressionStream('deflate-raw')).pipeTo(new WritableStream({ write: put }));
                    if (plain.length >= FOUR_GB || at >= FOUR_GB) throw said('A zip file made here can hold up to 4 GB');
                    [plain.crc, at - from, plain.length].forEach((value, i) => both.setUint32(10 + 4 * i, value, true));
                    // The sum and the sizes are known now: they go into the entry's head.
                    await out.write({ type: 'write', position: start + 4, data: both.buffer });
                    await out.seek(at);
                }
                const rest = new DataView(new ArrayBuffer(14));
                rest.setUint32(6, isFolder ? 16 : 0, true);
                rest.setUint32(10, start, true);
                index.push(new Uint8Array([0x50, 0x4b, 1, 2, 20, 0]), both.buffer, rest.buffer, title);
                if (index.length / 4 > 65534) throw said('A zip file made here can hold up to 65,534 files');
                if (isFolder) for (const child of await inside(handle)) await add(child, name + '/' + child.name);
            };
            for (const path of paths) await add(await entry(root, path), parts(path).pop());
            const from = at;
            for (const part of index) await put(part);
            const end = new DataView(new ArrayBuffer(22));
            end.setUint32(0, 0x06054b50, true);
            end.setUint16(8, index.length / 4, true);
            end.setUint16(10, index.length / 4, true);
            end.setUint32(12, at - from, true);
            end.setUint32(16, from, true);
            await put(end.buffer);
        };
        const unzip = async (file, folder) => {
            const none = said('"' + file.name + '" is no zip file this app can open');
            const view = async (from, to) => new DataView(await file.slice(from, to).arrayBuffer());
            // The index's place is said at the end, before a comment of any length.
            const tailAt = Math.max(0, file.size - 65557), tail = await view(tailAt, file.size);
            let end = tail.byteLength - 22;
            while (end >= 0 && tail.getUint32(end, true) !== 0x06054b50) end--;
            if (end < 0) throw none;
            const count = tail.getUint16(end + 10, true), size = tail.getUint32(end + 12, true), from = tail.getUint32(end + 16, true);
            if (count === 0 || count === 65535 || from + size > file.size) throw none;
            const index = await view(from, from + size);
            for (let i = 0, at = 0; i < count; i++) {
                if (at + 46 > size || index.getUint32(at, true) !== 0x02014b50) throw none;
                const [flags, way] = [index.getUint16(at + 8, true), index.getUint16(at + 10, true)];
                const [crc, packed, length] = [16, 20, 24].map(n => index.getUint32(at + n, true));
                const [title, extra, comment] = [28, 30, 32].map(n => index.getUint16(at + n, true));
                const start = index.getUint32(at + 42, true);
                const name = new TextDecoder().decode(new Uint8Array(index.buffer, at + 46, title));
                at += 46 + title + extra + comment;
                if (flags & 1) throw said('"' + file.name + '" is locked with a password');
                if (way !== 0 && way !== 8 || packed === FOUR_GB || length === FOUR_GB) throw none;
                // "Zip slip": a name with ../ in it must not lead out of the folder.
                const names = parts(name.replaceAll('\\', '/')).filter(part => part !== '.');
                if (names.includes('..')) throw said('"' + file.name + '" holds a file outside its folder');
                if (names.length === 0) continue;
                if (name.endsWith('/')) { await down(folder, names, true); continue; }
                const head = await view(start, start + 30);
                if (head.byteLength < 30 || head.getUint32(0, true) !== 0x04034b50) throw none;
                const data = start + 30 + head.getUint16(26, true) + head.getUint16(28, true), sum = summing();
                let bytes = file.slice(data, data + packed).stream();
                if (way === 8) bytes = bytes.pipeThrough(new DecompressionStream('deflate-raw'));
                const last = names.pop();
                await fill(await down(folder, names, true), last, async out => {
                    try {
                        await bytes.pipeThrough(through(sum)).pipeTo(out, { preventClose: true, preventAbort: true });
                    } catch (e) {
                        // The packed bytes make no sense; whatever the disk says keeps its name.
                        if (e instanceof TypeError) throw said('"' + file.name + '" is damaged'); else throw e;
                    }
                    if (sum.crc !== crc || sum.length !== length) throw said('"' + file.name + '" is damaged');
                });
            }
        };
        // A folder made of the files the browser handed over; what it cannot do, it does not have.
        const readable = (name, files) => {
            const folder = name => {
                const children = new Map();
                const get = kind => async name => {
                    const child = children.get(name);
                    if (!child) throw new DOMException('', 'NotFoundError');
                    if (child.kind !== kind) throw new DOMException('', 'TypeMismatchError');
                    return child;
                };
                return { kind: 'directory', name, children, values: () => children.values(), getFileHandle: get('file'), getDirectoryHandle: get('directory') };
            };
            const root = folder(name);
            for (const file of files) {
                const names = file.webkitRelativePath.split('/').slice(1);
                const last = names.pop() || file.name;
                let at = root;
                for (const name of names) {
                    if (!at.children.has(name)) at.children.set(name, folder(name));
                    at = at.children.get(name);
                }
                at.children.set(last, { kind: 'file', name: last, getFile: async () => file });
            }
            return root;
        };
        return {
            canPick: () => 'showDirectoryPicker' in window,
            pick: () => kept(window.showDirectoryPicker({ mode: 'readwrite' }).catch(e => {
                if (e.name === 'AbortError') return null;
                throw e;
            })),
            pickToRead: () => kept(new Promise(done => {
                const input = document.createElement('input');
                input.type = 'file';
                input.multiple = true;
                input.webkitdirectory = true;
                // In the page while it is open: Safari forgets one that is not.
                input.style.display = 'none';
                const answer = () => {
                    input.remove();
                    const files = [...input.files];
                    done(files.length === 0 ? null : readable(files[0].webkitRelativePath.split('/')[0] || 'Chosen files', files));
                };
                input.addEventListener('change', answer, { once: true });
                input.addEventListener('cancel', answer, { once: true });
                document.body.appendChild(input);
                input.click();
            })),
            kept: app => kept(store('readonly', folders => folders.get(app)).then(handle => handle || null)),
            keep: (app, handle) => kept(store('readwrite', folders => folders.put(handle, app)).then(() => null)),
            permission: (root, ask) => kept((async () => {
                if (!root.queryPermission) return 'granted';
                const state = await root.queryPermission({ mode: 'readwrite' });
                return ask && state === 'prompt' ? root.requestPermission({ mode: 'readwrite' }) : state;
            })()),
            list: (root, path) => kept((async () => each(await inside(await down(root, parts(path))), async child => {
                if (child.kind === 'file') {
                    // One that goes away meanwhile, or that the system keeps to itself, is there with nothing in it.
                    const file = await child.getFile().catch(() => ({ size: 0, lastModified: 0 }));
                    return { name: child.name, folder: false, size: file.size, modified: file.lastModified };
                }
                const children = await inside(child).catch(() => []);
                return { name: child.name, folder: true, size: children.length, modified: 0 };
            }))()),
            walk: (root, path, hidden, wanted) => kept((async () => {
                const found = [], waiting = [[await down(root, parts(path)), path === '' ? '' : path + '/']];
                while (waiting.length && wanted()) {
                    const [folder, at] = waiting.pop();
                    const children = (await inside(folder).catch(() => [])).filter(child => hidden || !child.name.startsWith('.'));
                    for (const child of children) if (child.kind === 'directory') waiting.push([child, at + child.name + '/']);
                    await each(children.filter(child => child.kind === 'file'), async child => {
                        const file = await child.getFile().catch(() => null);
                        if (file) found.push({ path: at + child.name, size: file.size, modified: file.lastModified });
                    });
                }
                return found;
            })()),
            exists: (root, path) => kept(entry(root, path).then(() => true, e => {
                if (e.name === 'NotFoundError') return false;
                throw e;
            })),
            file: (root, path) => kept(above(root, path).then(([folder, name]) => folder.getFileHandle(name)).then(handle => handle.getFile())),
            heads: (root, paths, size) => kept((async () => {
                // The way down to a folder is taken once for all the files in it.
                const known = new Map();
                return each(paths, async path => {
                    const at = path.lastIndexOf('/'), above = path.slice(0, Math.max(at, 0));
                    if (!known.has(above)) known.set(above, down(root, parts(above)));
                    try {
                        const file = await (await (await known.get(above)).getFileHandle(path.slice(at + 1))).getFile();
                        return new Uint8Array(await file.slice(0, size).arrayBuffer());
                    } catch (e) {
                        return null;
                    }
                });
            })()),
            read: (root, path) => kept(entry(root, path).then(handle => handle.getFile()).then(file => file.text())),
            write: (root, path, text) => kept(above(root, path).then(([folder, name]) => fill(folder, name, out => out.write(text))).then(() => null)),
            writeBlob: (root, path, blob) => kept(above(root, path).then(([folder, name]) => fill(folder, name, out => out.write(blob))).then(() => null)),
            makeFolder: (root, path) => kept(down(root, parts(path), true).then(() => null)),
            copy: (root, from, to) => kept((async () => {
                const source = await entry(root, from);
                const [folder, name] = await above(root, to);
                await copyInto(source, folder, name);
                return null;
            })()),
            move: (root, from, to) => kept(move(root, from, to).then(() => null)),
            remove: (root, path) => kept(above(root, path).then(([folder, name]) => folder.removeEntry(name, { recursive: true })).then(() => null)),
            compress: (root, paths, to) => kept(above(root, to).then(([folder, name]) => fill(folder, name, out => zip(root, paths, out))).then(() => null)),
            extract: (root, path, to) => kept((async () => {
                const file = await (await entry(root, path)).getFile();
                await unzip(file, await down(root, parts(to)));
                return null;
            })()),
        };
    })()""",
)
