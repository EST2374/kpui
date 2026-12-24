// A small site for OfflineTest: the page's real service worker (offline.js), and a page, a script
// and a file named after what is in it, in as many versions as the test wants.
//
//   GET /kpui-offline-server?version=2&mode=up   what the site holds from now on, and whether
//                                               it answers: `up`, `down` or `silent` (never)
//   GET /kpui-offline/...                       the site
;(function (config) {
    const fs = require('fs');
    const path = require('path');
    const site = { version: '1', mode: 'up' };
    // A browser has only a few connections for a server: the test's own requests need them back.
    const unanswered = [];

    function middleware() {
        return function (request, response, next) {
            const url = new URL(request.url, 'http://localhost');
            const send = (type, text, status) => {
                response.writeHead(status || 200, { 'Content-Type': type, 'Cache-Control': 'no-store' });
                response.end(text);
            };
            if (url.pathname === '/kpui-offline-server') {
                site.version = url.searchParams.get('version');
                site.mode = url.searchParams.get('mode');
                unanswered.splice(0).forEach(request => request.destroy());
                return send('text/plain', 'ok');
            }
            if (!url.pathname.startsWith('/kpui-offline/')) return next();
            const name = url.pathname.substring('/kpui-offline/'.length);
            if (site.mode === 'down') return request.destroy();
            if (site.mode === 'silent') return void unanswered.push(request);
            const hashed = site.version.repeat(20) + '.wasm';
            if (name === '') send('text/html', '<!doctype html><script src="page.js"></script>');
            else if (name === 'page.js') send('text/javascript', `fetch('${hashed}').then(r => r.text()).then(t => parent.postMessage('shows ' + t, '*'))`);
            else if (name === hashed) send('application/wasm', site.version);
            else if (name === 'offline.js') send('text/javascript', fs.readFileSync(path.join(process.env.KPUI_ISLE_RESOURCES, name)));
            else send('text/plain', 'not here', 404);
        };
    }

    // A worker takes its time to start on a busy machine, and one test waits for its patience to end.
    config.client = config.client || {};
    config.client.mocha = Object.assign(config.client.mocha || {}, { timeout: 60 * 1000 });

    config.plugins = (config.plugins || ['karma-*']).concat([{ 'middleware:kpui-offline': ['factory', middleware] }]);
    config.beforeMiddleware = (config.beforeMiddleware || []).concat(['kpui-offline']);
})(config);
