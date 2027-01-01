// Films the apps in a browser for the project's site: the list of them all, the weather, the list
// again and the editor, each at its address, in a window drawn around the real pages.
//
//   ./gradlew :examples:isle-web:wasmJsBrowserDistribution :examples:editor:web:wasmJsBrowserDistribution
//   node examples/isle-web/scripts/film.js <folder for the frames> [seconds, as 0.5,3]
//
// Needs Playwright (NODE_PATH where it is not beside this). The pages are served on 127.0.0.1 to a
// browser with a new profile, with `?sample`, so that nobody is asked for a place or the weather.
// Their time goes on by one frame between two pictures: the film never stutters, however long a
// picture takes, and a page that loads is waited for.
const { chromium } = require('playwright');
const fs = require('fs');
const http = require('http');
const path = require('path');

const RATE = 30, SECONDS = 15, WIDTH = 1024, HEIGHT = 640, BAR = 44, PUBLIC = 'est2374.github.io/kpui';
const repository = path.join(__dirname, '../../..');
const folders = {
  '/try/': path.join(repository, 'examples/isle-web/build/dist/wasmJs/productionExecutable'),
  '/editor/': path.join(repository, 'examples/editor/web/build/dist/wasmJs/productionExecutable'),
};
const types = { html: 'text/html', js: 'text/javascript', mjs: 'text/javascript', wasm: 'application/wasm', json: 'application/json', webmanifest: 'application/json', png: 'image/png', css: 'text/css' };

// The window around the page: its address, and the hand as the other films draw it.
const around = `<!doctype html><meta charset="utf-8"><style>
  body { margin: 0; overflow: hidden; background: #1b1c20; font: 14px "Noto Sans", system-ui, sans-serif; color: #c9ccd6 }
  header { height: ${BAR}px; display: flex; align-items: center; gap: 14px; padding: 0 14px; box-sizing: border-box; background: #26282e }
  header svg { width: 18px; height: 18px; fill: none; stroke: #8b8f9b; stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round }
  #address { flex: 1; max-width: 620px; height: 28px; line-height: 28px; padding: 0 14px; border-radius: 14px; background: #17181c }
  #address b { font-weight: 400; color: #fff }
  iframe { display: block; border: 0; width: 100%; height: ${HEIGHT - BAR}px }
  #hand, #ring { position: fixed; border-radius: 50%; pointer-events: none; transform: translate(-50%, -50%); box-sizing: border-box }
  #hand { width: 18px; height: 18px; border: 1.5px solid rgb(47 111 235 / .9); background: rgb(255 255 255 / .62); box-shadow: 0 1px 4px rgb(0 0 0 / .35) }
</style>
<header><svg viewBox="0 0 18 18"><path d="M11 4L6 9l5 5"/></svg><svg viewBox="0 0 18 18"><path d="M14 9a5 5 0 1 1-1.6-3.7M14 3v3h-3"/></svg><div id="address"></div></header>
<iframe id="page" src="/try/?sample"></iframe><div id="ring"></div><div id="hand"></div>`;

const server = http.createServer((request, response) => {
  const address = new URL(request.url, 'http://x');
  const folder = Object.keys(folders).find(at => address.pathname.startsWith(at));
  const send = (type, body) => { response.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'no-store' }); response.end(body); };
  if (address.pathname === '/') return send('text/html', around);
  const name = folder && decodeURIComponent(address.pathname.slice(folder.length)) || 'index.html';
  const file = folder && path.join(folders[folder], path.normalize(name));
  if (!file || !file.startsWith(folders[folder]) || !fs.existsSync(file)) { response.writeHead(404); return response.end(); }
  const body = fs.readFileSync(file);
  send(types[file.split('.').pop()] || 'application/octet-stream', name.includes('Mono') && name.endsWith('.ttf') ? fixedWidth(body) : body);
});

// The font says that all its letters are of one width, by which kpui-web finds the one for code.
// Noto Sans Mono does not say so any more in its newer releases (2.014).
function fixedWidth(font) {
  for (let i = 0; i < font.readUInt16BE(4); i++) {
    const entry = 12 + 16 * i;
    if (font.toString('latin1', entry, entry + 4) === 'post') font.writeUInt32BE(1, font.readUInt32BE(entry + 8) + 12);
  }
  return font;
}

const smooth = t => t * t * (3 - 2 * t);

(async () => {
  const [directory, at] = process.argv.slice(2);
  const wanted = at && at.split(',').map(s => Math.floor(s * RATE));
  fs.mkdirSync(directory, { recursive: true });
  for (const old of fs.readdirSync(directory)) if (old.endsWith('.png')) fs.unlinkSync(path.join(directory, old));
  await new Promise(ready => server.listen(0, '127.0.0.1', ready));
  const browser = await chromium.launch();
  const context = await browser.newContext({
    viewport: { width: WIDTH, height: HEIGHT }, deviceScaleFactor: 1.25, colorScheme: 'dark', locale: 'en-GB', timezoneId: 'Europe/Vienna', serviceWorkers: 'block',
  });
  const page = await context.newPage();
  // Nothing but the pages that are served here.
  await context.route(url => url.hostname !== '127.0.0.1', route => { console.log('refused ' + route.request().url()); return route.abort(); });
  page.on('pageerror', e => console.log('error ' + e.message));
  await page.clock.install({ time: new Date('2026-12-02T09:41:00+01:00') });
  await page.goto(`http://127.0.0.1:${server.address().port}/`);

  let frame = 0, hand = { x: WIDTH * 0.62, y: HEIGHT * 0.66 }, pressed = false, ring = 9;
  const shown = () => page.frames().find(f => f.parentFrame());
  async function picture() {
    const address = (() => { const u = new URL(shown().url()); u.searchParams.delete('sample'); return u.pathname + u.search; })();
    await page.evaluate(([address, hand, pressed, ring, host]) => {
      const bar = document.getElementById('address');
      bar.textContent = host; bar.append(Object.assign(document.createElement('b'), { textContent: address }));
      const dot = document.getElementById('hand'), circle = document.getElementById('ring');
      for (const one of [dot, circle]) { one.style.left = hand.x + 'px'; one.style.top = hand.y + 'px'; }
      dot.style.scale = pressed ? 0.85 : 1;
      const t = Math.min(1, ring / 0.45), size = 2 * (9 + 18 * (1 - (1 - t) * (1 - t)));
      circle.style.width = circle.style.height = size + 'px';
      circle.style.border = `2px solid rgb(47 111 235 / ${0.7 * (1 - t)})`;
    }, [address, hand, pressed, ring, PUBLIC]);
    await page.screenshot({ path: path.join(directory, String(frame).padStart(4, '0') + '.png') });
  }
  async function step() {
    if (frame >= SECONDS * RATE) throw new Error('the script is longer than the film');
    ring += 1 / RATE;
    await page.clock.runFor(Math.floor((frame + 1) * 1000 / RATE) - Math.floor(frame * 1000 / RATE));
    if (!wanted || wanted.includes(frame)) await picture();
    frame++;
  }
  async function wait(seconds) { for (let i = Math.round(seconds * RATE); i > 0; i--) await step(); }
  async function move(x, y, seconds = Math.min(0.7, 0.25 + Math.hypot(x - hand.x, y - hand.y) / 1400)) {
    const from = hand, count = Math.round(seconds * RATE);
    for (let i = 1; i <= count; i++) {
      const t = smooth(i / count);
      hand = { x: from.x + (x - from.x) * t, y: from.y + (y - from.y) * t };
      await page.mouse.move(hand.x, hand.y);
      await step();
    }
  }
  async function press() {
    pressed = true; ring = 0;
    await page.mouse.down();
    await step(); await step(); await step();
    pressed = false;
    await page.mouse.up();
  }
  async function scroll(distance, seconds) {
    const count = Math.round(seconds * RATE);
    for (let i = 1; i <= count; i++) { await page.mouse.wheel(0, distance * (smooth(i / count) - smooth((i - 1) / count))); await step(); }
  }
  async function type(text, perSecond) { for (const c of text) { await page.keyboard.type(c); await wait(1 / perSecond); } }
  // The page is there and has drawn: its time goes on meanwhile, the film's does not.
  async function loaded(address, ready) {
    for (let i = 0; i < 600; i++) {
      const one = shown();
      if (one && one.url().includes(address) && await one.evaluate(ready).catch(() => false)) {
        for (let n = 0; n < 40; n++) await page.clock.runFor(25);
        return;
      }
      await page.clock.runFor(25);
      await new Promise(r => setTimeout(r, 50));
    }
    throw new Error('no ' + address + ', but ' + shown()?.url());
  }
  const drawn = () => Boolean(window.kpuiReady);

  await loaded('/try/', drawn);
  await wait(0.5);
  await move(430, 330);
  await scroll(230, 0.7);
  await wait(0.2);
  await scroll(-230, 0.5);
  await move(400, 294);
  await press();
  await wait(0.2);
  await loaded('app=calendar', drawn);
  await wait(0.9);
  await move(544, 193);
  await press();
  await wait(1.5);
  await move(44, BAR + 20);
  await press();
  await wait(0.1);
  await loaded('/try/', drawn);
  await wait(0.2);
  await move(880, 93);
  await press();
  await wait(0.1);
  await type('editor', 12);
  await wait(0.3);
  await move(140, 327);
  await press();
  await wait(0.2);
  await loaded('/editor/', drawn);
  await wait(0.9);
  for (let i = 0; i < 2; i++) { await page.keyboard.press('Shift'); await step(); }
  await wait(0.4);
  await type('summary', 10);
  await wait(0.5);
  await page.keyboard.press('Enter');
  await wait(1);
  console.log(`the script ends at ${frame / RATE} s`);
  await wait(SECONDS - frame / RATE);
  await browser.close();
  server.close();
})().catch(e => { console.error(e); process.exit(1); });
