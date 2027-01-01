// The browser's File System API: folders the user gave the page, and those it keeps for the site.
package dev.kpui.editor.web

import kotlin.js.Promise

/**
 * What the page does with a folder's handle (`FileSystemDirectoryHandle`), whether of the user's
 * disk or of the browser's own storage. A path is relative to that folder, with `/` between its
 * parts and empty for the folder itself.
 *
 * Every promise is kept: with `{ value }`, or with `{ error, message }` where the browser threw,
 * whose name says what went wrong.
 */
internal external interface BrowserFiles : JsAny {
    /** Whether the page can ask for a folder of the user's disk: Chromium's browsers let it. */
    fun canPick(): Boolean

    /** Asks the user for a folder; its handle, or null when the user did not choose one. */
    fun pick(): Promise<JsAny>

    /** The folder the browser keeps for the page's projects. */
    fun storage(): Promise<JsAny>

    /** The handles kept by [keep], as `{ name, handle }`. */
    fun kept(): Promise<JsAny>

    /** Keeps [handle] under [name] for the next visit; with null what was there is forgotten. */
    fun keep(name: String, handle: JsAny?): Promise<JsAny>

    /** Whether [a] and [b] are the same folder. */
    fun same(a: JsAny, b: JsAny): Promise<JsAny>

    /** `granted`, `denied` or `prompt`; with [ask] the browser asks the user where it is open yet. */
    fun permission(root: JsAny, ask: Boolean): Promise<JsAny>

    /** The entries of a folder, as `{ name, folder }`. */
    fun list(root: JsAny, path: String): Promise<JsAny>

    /** `folder` or `file`; an error where nothing is there. */
    fun kind(root: JsAny, path: String): Promise<JsAny>

    /** The text of a file. */
    fun read(root: JsAny, path: String): Promise<JsAny>

    /** The bytes of a file, or null when it has more than [atMost]. */
    fun readBytes(root: JsAny, path: String, atMost: Int): Promise<JsAny>

    /** Writes a file, which is made where it is missing; its folder has to be there. */
    fun write(root: JsAny, path: String, text: String): Promise<JsAny>

    /** Makes a folder and those above it. */
    fun makeFolder(root: JsAny, path: String): Promise<JsAny>

    /** Copies a file, or a folder with everything in it. */
    fun copy(root: JsAny, from: String, to: String): Promise<JsAny>

    /** Deletes a file, or a folder with everything in it. */
    fun remove(root: JsAny, path: String): Promise<JsAny>

    /** Calls [changed] with the name of each entry of a folder that changes; what is returned ends it. Null where the browser cannot. */
    fun watch(root: JsAny, path: String, changed: (String) -> Unit): JsAny?

    /**
     * Asks the user for a folder where the page cannot be given one ([canPick]): the browser hands
     * over the files in it, which are read only. As `{ name, files }`, each file as
     * `{ path, file }` with its path in the folder, or null when the user did not choose one.
     */
    fun pickCopy(): Promise<JsAny>

    /** Notes what is let go over the page from now on, for [dropped]: a browser tells of it only while it happens. */
    fun followDrops()

    /**
     * Notes the files of the disk that the installed page is opened with from now on, for [dropped]
     * as well, and calls [arrived]: those it was started with too, which the browser holds back until
     * now. Only Chromium's browsers have it opened with files.
     */
    fun followLaunches(arrived: () -> Unit)

    /**
     * What was let go last, folders first, as `{ name, folder, handle, files }`, and nothing when
     * asked again. The handle is the file's or the folder's on the user's disk, where the page can
     * have one ([canPick]). Else it is null and `files` are what is in it, as [pickCopy] has them.
     */
    fun dropped(): Promise<JsAny>

    /** The way from the folder [root] to the file or folder [handle], or null where it is not in it. */
    fun within(root: JsAny, handle: JsAny): Promise<JsAny>

    /**
     * A folder that is on no disk and holds the files put into it with [putLoose]. The other
     * functions take it as one, only that nothing else can be made in it or deleted from it.
     */
    fun looseFiles(): JsAny

    /** Puts the file [handle] into the folder [loose]; its name there, which is a new one where another file has it. */
    fun putLoose(loose: JsAny, handle: JsAny): Promise<JsAny>

    /** Writes those [files] below the folder [path]; returns how many were written. */
    fun writeCopy(root: JsAny, path: String, files: JsAny): Promise<JsAny>

    /** Offers a folder with everything in it as a ZIP archive called [name], which the browser downloads. */
    fun download(root: JsAny, path: String, name: String): Promise<JsAny>

    /** The bytes of that archive. */
    fun zip(root: JsAny, path: String): Promise<JsAny>
}

/** What the user's other programs or the build tool make, and no one edits: left out of a copy ([BrowserFiles.pickCopy]). */
internal const val NOT_COPIED: String = ".git, .gradle and node_modules"

// In one piece, since the functions share their way down a path. A `js` body cannot name Kotlin's
// constants, so the folders of NOT_COPIED stand in it once more.
internal fun browserFiles(): BrowserFiles = js(
    """(() => {
        const parts = path => path.split('/').filter(part => part !== '');
        const down = async (root, names, create) => {
            let folder = root;
            for (const name of names) folder = await folder.getDirectoryHandle(name, { create });
            return folder;
        };
        const above = async (root, path, create) => {
            const names = parts(path), name = names.pop();
            return [await down(root, names, create || false), name];
        };
        const entry = async (root, path) => {
            const [folder, name] = await above(root, path);
            if (name === undefined) return root;
            try {
                return await folder.getFileHandle(name);
            } catch (e) {
                if (e.name !== 'TypeMismatchError') throw e;
                return await folder.getDirectoryHandle(name);
            }
        };
        const fill = async (folder, name, content) => {
            const file = await folder.getFileHandle(name, { create: true });
            if (!file.createWritable) throw new DOMException('This browser lets a page read files, not write them', 'NotSupportedError');
            const out = await file.createWritable();
            try {
                await out.write(content);
            } catch (e) {
                await out.abort().catch(() => {});
                throw e;
            }
            await out.close();
        };
        const copyInto = async (from, folder, name) => {
            if (from.kind === 'file') return fill(folder, name, await from.getFile());
            const made = await folder.getDirectoryHandle(name, { create: true });
            for await (const child of from.values()) await copyInto(child, made, child.name);
        };
        const kept = promise => promise.then(
            value => ({ value }),
            e => ({ error: e && e.name || 'Error', message: String(e && e.message || e) }),
        );
        const store = (mode, work) => new Promise((done, failed) => {
            const opening = indexedDB.open('kpui-editor', 1);
            opening.onupgradeneeded = () => opening.result.createObjectStore('folders');
            opening.onerror = () => failed(opening.error);
            opening.onsuccess = () => {
                const db = opening.result, change = db.transaction('folders', mode);
                const asked = work(change.objectStore('folders'));
                change.oncomplete = () => { db.close(); done(asked); };
                change.onabort = change.onerror = () => { db.close(); failed(change.error); };
            };
        });
        const notCopied = ['.git', '.gradle', 'node_modules'];
        // The files below an entry of a drop, with their paths; a folder tells a hundred entries at a time.
        const below = async (folder, path, found) => {
            const reader = folder.createReader();
            for (;;) {
                const some = await new Promise((done, failed) => reader.readEntries(done, failed));
                if (some.length === 0) return found;
                for (const child of some) {
                    if (!child.isDirectory) found.push({ path: path + child.name, file: await new Promise((done, failed) => child.file(done, failed)) });
                    else if (!notCopied.includes(child.name)) await below(child, path + child.name + '/', found);
                }
            }
        };
        const takesDisk = 'showDirectoryPicker' in window && 'getAsFileSystemHandle' in DataTransferItem.prototype;
        let lastDrop = [];
        const notHere = () => { throw new DOMException('it is one of the files that were dropped, and the page has not their folder', 'NotSupportedError'); };
        const table = new Uint32Array(256).map((_, n) => {
            for (let k = 0; k < 8; k++) n = n & 1 ? 0xedb88320 ^ (n >>> 1) : n >>> 1;
            return n;
        });
        const crc = bytes => {
            let c = -1;
            for (let i = 0; i < bytes.length; i++) c = table[(c ^ bytes[i]) & 255] ^ (c >>> 8);
            return ~c >>> 0;
        };
        // Stored, not packed: a project's sources are small, and every program can open it.
        const zip = async (root, path) => {
            const out = [], index = [];
            let at = 0, count = 0;
            const add = async (handle, name) => {
                const isFolder = handle.kind === 'directory';
                const bytes = isFolder ? new Uint8Array(0) : new Uint8Array(await (await handle.getFile()).arrayBuffer());
                const title = new TextEncoder().encode(isFolder ? name + '/' : name);
                const day = isFolder ? new Date() : new Date((await handle.getFile()).lastModified);
                const time = day.getHours() << 11 | day.getMinutes() << 5 | day.getSeconds() >> 1;
                const date = Math.max(0, day.getFullYear() - 1980) << 9 | day.getMonth() + 1 << 5 | day.getDate();
                // What the entry and the archive's index both say: names in UTF-8, stored, when, the sum and the sizes.
                const both = new DataView(new ArrayBuffer(26));
                [10, 0x0800, 0, time, date].forEach((value, i) => both.setUint16(2 * i, value, true));
                [crc(bytes), bytes.length, bytes.length].forEach((value, i) => both.setUint32(10 + 4 * i, value, true));
                both.setUint16(22, title.length, true);
                out.push(new Uint8Array([0x50, 0x4b, 3, 4]), both.buffer, title, bytes);
                const rest = new DataView(new ArrayBuffer(14));
                rest.setUint32(6, isFolder ? 16 : 0, true);
                rest.setUint32(10, at, true);
                index.push(new Uint8Array([0x50, 0x4b, 1, 2, 10, 0]), both.buffer, rest.buffer, title);
                at += 30 + title.length + bytes.length;
                count++;
                if (isFolder) for await (const child of handle.values()) await add(child, name + '/' + child.name);
            };
            const folder = await down(root, parts(path));
            for await (const child of folder.values()) await add(child, child.name);
            const size = index.reduce((sum, part) => sum + part.byteLength, 0);
            const end = new DataView(new ArrayBuffer(22));
            end.setUint32(0, 0x06054b50, true);
            end.setUint16(8, count, true);
            end.setUint16(10, count, true);
            end.setUint32(12, size, true);
            end.setUint32(16, at, true);
            return new Blob([...out, ...index, end.buffer], { type: 'application/zip' });
        };
        return {
            canPick: () => 'showDirectoryPicker' in window,
            pick: () => kept(window.showDirectoryPicker({ mode: 'readwrite' }).catch(e => {
                if (e.name === 'AbortError') return null;
                throw e;
            })),
            storage: () => kept((async () => {
                if (!navigator.storage || !navigator.storage.getDirectory) throw new DOMException('This browser gives the page no place for files', 'NotSupportedError');
                return (await navigator.storage.getDirectory()).getDirectoryHandle('kpui-editor', { create: true });
            })()),
            kept: () => kept(store('readonly', folders => [folders.getAllKeys(), folders.getAll()])
                .then(([names, handles]) => names.result.map((name, i) => ({ name, handle: handles.result[i] })))),
            keep: (name, handle) => kept(store('readwrite', folders => handle ? folders.put(handle, name) : folders.delete(name)).then(() => null)),
            same: (a, b) => kept(a.isSameEntry(b)),
            permission: (root, ask) => kept((async () => {
                if (!root.queryPermission) return 'granted';
                const state = await root.queryPermission({ mode: 'readwrite' });
                return ask && state === 'prompt' ? root.requestPermission({ mode: 'readwrite' }) : state;
            })()),
            list: (root, path) => kept((async () => {
                const found = [];
                for await (const child of (await down(root, parts(path))).values()) found.push({ name: child.name, folder: child.kind === 'directory' });
                return found;
            })()),
            kind: (root, path) => kept(entry(root, path).then(found => found.kind === 'directory' ? 'folder' : 'file')),
            // A byte order mark stays in the text, so that saving does not take it away.
            read: (root, path) => kept((async () => {
                const [folder, name] = await above(root, path);
                const file = await (await folder.getFileHandle(name)).getFile();
                return new TextDecoder('utf-8', { ignoreBOM: true }).decode(await file.arrayBuffer());
            })()),
            readBytes: (root, path, atMost) => kept((async () => {
                const [folder, name] = await above(root, path);
                const file = await (await folder.getFileHandle(name)).getFile();
                return file.size > atMost ? null : new DataView(await file.arrayBuffer());
            })()),
            write: (root, path, text) => kept(above(root, path).then(([folder, name]) => fill(folder, name, text)).then(() => null)),
            makeFolder: (root, path) => kept(down(root, parts(path), true).then(() => null)),
            copy: (root, from, to) => kept((async () => {
                const source = await entry(root, from);
                const [folder, name] = await above(root, to);
                await copyInto(source, folder, name);
                return null;
            })()),
            remove: (root, path) => kept(above(root, path).then(([folder, name]) => folder.removeEntry(name, { recursive: true })).then(() => null)),
            watch: (root, path, changed) => {
                if (!('FileSystemObserver' in window)) return null;
                const observer = new FileSystemObserver(records => {
                    for (const record of records) {
                        for (const names of [record.relativePathComponents, record.relativePathMovedFrom]) if (names && names.length === 1) changed(names[0]);
                    }
                });
                let ended = false;
                // Refused where the system cannot watch the folder: it shows then what was listed.
                down(root, parts(path)).then(folder => { if (!ended) return observer.observe(folder); }).catch(() => {});
                return { close: () => { ended = true; observer.disconnect(); } };
            },
            pickCopy: () => kept(new Promise(done => {
                const input = document.createElement('input');
                input.type = 'file';
                input.webkitdirectory = true;
                input.oncancel = () => done(null);
                input.onchange = () => {
                    const files = [...input.files].map(file => ({ path: file.webkitRelativePath.replace(/^[^/]*\//, ''), file }))
                        .filter(({ path }) => !path.split('/').slice(0, -1).some(name => notCopied.includes(name)));
                    done(files.length === 0 ? null : { name: files[0].file.webkitRelativePath.split('/')[0], files });
                };
                input.click();
            })),
            // Before the canvas hears of the drop, which tells the editor.
            followDrops: () => window.addEventListener('drop', e => {
                lastDrop = [...e.dataTransfer.items].filter(item => item.kind === 'file').map(item => ({
                    file: item.getAsFile(), entry: item.webkitGetAsEntry(), handle: takesDisk ? item.getAsFileSystemHandle() : null,
                }));
                for (const { handle } of lastDrop) if (handle) handle.catch(() => {});
            }, true),
            followLaunches: arrived => {
                if (!window.launchQueue) return;
                window.launchQueue.setConsumer(({ files }) => {
                    // An ordinary start of the page is told as well.
                    if (!files || files.length === 0) return;
                    lastDrop.push(...files.map(handle => ({ handle })));
                    arrived();
                });
            },
            dropped: () => kept((async () => {
                const all = lastDrop, found = [];
                lastDrop = [];
                for (const { file, entry, handle } of all) {
                    const given = await handle;
                    const folder = given ? given.kind === 'directory' : !!entry && entry.isDirectory;
                    found.push({ name: given ? given.name : entry ? entry.name : file.name, folder, handle: given, file, entry });
                }
                // Only what will be opened is read: the first folder, or the files.
                const first = found.find(item => item.folder);
                for (const item of first ? [first] : found) {
                    if (!item.handle) item.files = item.folder ? await below(item.entry, '', []) : [{ path: item.name, file: item.file }];
                }
                return first ? [first, ...found.filter(item => item !== first)] : found;
            })()),
            within: (root, handle) => kept((async () => {
                const way = root.resolve ? await root.resolve(handle) : null;
                return way && way.join('/');
            })()),
            looseFiles: () => {
                const files = new Map();
                return {
                    kind: 'directory',
                    files,
                    isSameEntry: async () => false,
                    values: () => [...files].map(([name, handle]) => ({ kind: 'file', name, getFile: () => handle.getFile() })),
                    getFileHandle: async name => files.get(name) || notHere(),
                    getDirectoryHandle: async () => { throw new DOMException('', 'NotFoundError'); },
                    removeEntry: async () => notHere(),
                };
            },
            putLoose: (loose, handle) => kept((async () => {
                for (const [name, other] of loose.files) if (await other.isSameEntry(handle)) return name;
                const dot = handle.name.lastIndexOf('.') > 0 ? handle.name.lastIndexOf('.') : handle.name.length;
                let name = handle.name;
                for (let n = 2; loose.files.has(name); n++) name = handle.name.slice(0, dot) + ' ' + n + handle.name.slice(dot);
                loose.files.set(name, handle);
                return name;
            })()),
            writeCopy: (root, path, files) => kept((async () => {
                const project = await down(root, parts(path), true);
                for (const { path, file } of files) {
                    const names = parts(path), name = names.pop();
                    await fill(await down(project, names, true), name, file);
                }
                return files.length;
            })()),
            zip: (root, path) => kept(zip(root, path).then(archive => archive.arrayBuffer()).then(bytes => new Uint8Array(bytes))),
            download: (root, path, name) => kept(zip(root, path).then(archive => {
                const link = document.createElement('a');
                link.href = URL.createObjectURL(archive);
                link.download = name;
                link.click();
                setTimeout(() => URL.revokeObjectURL(link.href), 60000);
                return null;
            })),
        };
    })()""",
)
