// What kpui-web's tests need from the machine they run on (roadmap M10, part 2). A page cannot
// read the system's fonts or files, so the test server hands them over:
//
//   GET  /kpui/fonts           the fonts, as a JSON list of {url, index}: the family the JVM's
//                              screenshots use and, for the scripts the gallery shows beyond
//                              it, the faces fontconfig picks, as Skia asks fontconfig on the JVM
//   GET  /kpui/font/<n>        the file of font n
//   GET  /kpui/screenshot/<f>  screenshots/<f>, the JVM's pictures
//   POST /kpui/picture/<f>     keeps a picture a test drew in kpui-web/build/web-gallery/<f>
//
// KPUI_ROOT, set by the Gradle task, is the repository.
// Kept in a function: Kotlin's own karma.conf.js, which this is appended to, declares names too.
;(function (config) {
    const childProcess = require('child_process');
    const fs = require('fs');
    const path = require('path');

    const kpuiRoot = process.env.KPUI_ROOT;

    function fontconfig(args) {
        try {
            return childProcess.execFileSync(args[0], args.slice(1), { encoding: 'utf8' })
                .split('\n').map(line => line.trim()).filter(line => line.length > 0)
                .map(line => { const [file, index] = line.split('|'); return { file, index: Number(index) || 0 }; });
        } catch (e) {
            return [];
        }
    }

    function kpuiFonts() {
        // The JVM's default families, in its order (FreeTypeFonts.defaultFamilies on the native desktop).
        let fonts = [];
        for (const family of ['Inter', 'Noto Sans', 'Segoe UI', 'Helvetica Neue', 'Roboto']) {
            fonts = fontconfig(['fc-list', '-f', '%{file}|%{index}\n', family + ':scalable=true'])
                .filter(font => !font.file.endsWith('.pcf.gz'));
            if (fonts.length > 0) break;
        }
        fonts.sort((a, b) => a.file.localeCompare(b.file));
        // The characters of the gallery that its family lacks, by script: Hebrew, Arabic, Han,
        // Hiragana, Hangul, and emoji, asked for in colour as the native desktop asks.
        const fallbacks = ['5e9', '645', '65e5', '3067', 'd55c'].map(c => ':charset=' + c);
        fallbacks.push(':charset=1f600:color=true:lang=und-zsye');
        for (const pattern of fallbacks) {
            for (const font of fontconfig(['fc-match', '-f', '%{file}|%{index}\n', pattern])) {
                if (!fonts.some(f => f.file === font.file && f.index === font.index)) fonts.push(font);
            }
        }
        return fonts;
    }

    const fonts = kpuiFonts();

    function kpuiMiddleware() {
        return function (request, response, next) {
            const url = decodeURIComponent(request.url.split('?')[0]);
            const send = (file, type) => {
                fs.readFile(file, (error, data) => {
                    if (error) { response.statusCode = 404; response.end(String(error)); return; }
                    response.setHeader('Content-Type', type);
                    response.end(data);
                });
            };
            if (url === '/kpui/fonts') {
                response.setHeader('Content-Type', 'application/json');
                response.end(JSON.stringify(fonts.map((font, n) => ({ url: '/kpui/font/' + n, index: font.index, file: font.file }))));
            } else if (url.startsWith('/kpui/font/')) {
                const font = fonts[Number(url.substring('/kpui/font/'.length))];
                if (!font) { response.statusCode = 404; response.end(); return; }
                send(font.file, 'font/ttf');
            } else if (url.startsWith('/kpui/screenshot/')) {
                send(path.join(kpuiRoot, 'screenshots', path.basename(url)), 'image/png');
            } else if (url.startsWith('/kpui/picture/') && request.method === 'POST') {
                const directory = path.join(kpuiRoot, 'kpui-web', 'build', 'web-gallery');
                const chunks = [];
                request.on('data', chunk => chunks.push(chunk));
                request.on('end', () => {
                    fs.mkdirSync(directory, { recursive: true });
                    fs.writeFileSync(path.join(directory, path.basename(url)), Buffer.concat(chunks));
                    response.end('ok');
                });
            } else {
                next();
            }
        };
    }

    // WebGPU for the renderer's tests: Chrome on Linux offers it only behind this flag, and
    // headless without a GPU it runs on SwiftShader's Vulkan, which Chrome brings along.
    for (const launcher of Object.values(config.customLaunchers || {})) {
        launcher.flags = (launcher.flags || []).concat(['--enable-unsafe-webgpu']);
    }

    config.plugins = (config.plugins || ['karma-*']).concat([{ 'middleware:kpui': ['factory', kpuiMiddleware] }]);
    config.beforeMiddleware = (config.beforeMiddleware || []).concat(['kpui']);

    // Drawing the gallery on the CPU takes seconds a picture, during which the page is busy.
    // The socket to the page must not time out meanwhile either: karma reloads the page then.
    config.pingTimeout = 10 * 60 * 1000;
    config.browserNoActivityTimeout = 10 * 60 * 1000;
    config.browserDisconnectTimeout = 10 * 60 * 1000;
    config.client = config.client || {};
    config.client.mocha = Object.assign(config.client.mocha || {}, { timeout: 10 * 60 * 1000 });
})(config);
