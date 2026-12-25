// The service worker of a page that is a kpui program (the example apps, the editor): with it the
// page opens without a network, once it was open with one.
//
// The page is asked of its server first, so that a new version shows at once, and comes from here
// where the server does not answer. What is kept is always one whole version: a page that is up
// and running names the files it is made of (WebOffline.kt), and only then do they take the place
// of the ones before. A new script never stays here without its WebAssembly.

/** How long the server has for an answer before the page is taken from here. */
const PATIENCE_MILLIS = 4000;
/** How long the rest of the page then comes from here at once, all of it of one version. */
const SILENT_MILLIS = 30000;
const home = self.registration.scope;
// A site's pages share one storage, and each keeps only its own files in its part.
const CACHE = 'kpui-page ' + home;

/** Named after what is in them: such a file never changes. */
const isHashed = url => /\/[0-9a-f]{20}\.wasm$/.test(url);

// `?app=notes` is the same page as any other app.
const plain = url => url.replace(/[?#].*$/, '').replace(/\/index\.html$/, '/');
const find = (cache, url) => cache.match(url, { ignoreVary: true });

self.addEventListener('install', () => self.skipWaiting());

// What the example apps' page kept under its first name, before there was a second page.
self.addEventListener('activate', event => event.waitUntil(caches.delete('kpui-isle-page')));

self.addEventListener('fetch', event => {
    const request = event.request;
    const url = plain(request.url);
    if (request.method !== 'GET' || !url.startsWith(home)) return;
    event.respondWith(answer(request, url));
});

// When the server last kept a request waiting for too long.
let silent = -SILENT_MILLIS;

async function answer(request, url) {
    const cache = await caches.open(CACHE);
    const kept = await find(cache, url);
    if (kept && (isHashed(url) || performance.now() - silent < SILENT_MILLIS)) return kept;
    const asked = fetch(request);
    if (!kept) return asked;
    return new Promise(done => {
        const patience = setTimeout(() => {
            silent = performance.now();
            done(kept);
        }, PATIENCE_MILLIS);
        asked.then(response => response.ok ? response : kept, () => kept).then(response => {
            clearTimeout(patience);
            done(response);
        });
    });
}

// One after the other, whichever pages of the site are open.
let keeping = Promise.resolve();

self.addEventListener('message', event => {
    const files = event.data && event.data.keep;
    if (!files) return;
    keeping = keeping.then(() => keep(files)).then(() => true, () => false);
    event.waitUntil(keeping.then(done => event.ports[0] && event.ports[0].postMessage(done)));
});

/** Keeps the page and its [files] instead of what was kept, or throws and leaves that as it is. */
async function keep(files) {
    const cache = await caches.open(CACHE);
    const wanted = new Set([home, ...files.map(plain).filter(url => url.startsWith(home))]);
    const fresh = new Map();
    await Promise.all([...wanted].map(async url => {
        const kept = await find(cache, url);
        if (kept && isHashed(url)) return;
        const response = await fetch(url);
        if (!response.ok) throw new Error(url + ': ' + response.status);
        fresh.set(url, response);
    }));
    // The site may have been published anew since the page was loaded: then the scripts of now ask
    // for other WebAssembly than the page has.
    const asked = new Set();
    for (const [url, response] of fresh) {
        if (!url.endsWith('.js')) continue;
        for (const name of (await response.clone().text()).match(/[0-9a-f]{20}\.wasm/g) || []) asked.add(name);
    }
    const has = new Set([...wanted].filter(isHashed).map(url => url.slice(url.lastIndexOf('/') + 1)));
    if (asked.size !== has.size || [...asked].some(name => !has.has(name))) throw new Error('The page and the site are of two versions');
    for (const [url, response] of fresh) {
        const kept = await find(cache, url);
        const tag = response.headers.get('ETag');
        if (!kept || !tag || kept.headers.get('ETag') !== tag) await cache.put(url, response);
    }
    for (const request of await cache.keys()) if (!wanted.has(request.url)) await cache.delete(request);
}
