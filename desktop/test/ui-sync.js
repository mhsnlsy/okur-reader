// Electron: a newer place from another device while the book is open; then leaving the app sends what was read.
const fs = require('fs'), path = require('path');
module.exports = async ({ win, api, lib, sync, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms)), res = [], ev = (c) => win.webContents.executeJavaScript(c), ok = (c, m) => res.push((c ? 'PASS ' : 'FAIL ') + m), out = '/tmp/ui-sync.txt';
  try {
    const dir = '/tmp/ui-sync-shared'; fs.rmSync(dir, { recursive: true, force: true }); fs.mkdirSync(dir + '/devices', { recursive: true });
    await api.importPaths([path.join(__dirname, '../../app/src/androidTest/assets/places.epub')]);
    const b = lib.state.books[0]; Object.assign(lib.state.sync, { mode: 'folder', folder: dir, files: false }); lib.changed('sync');
    const mine = () => { const f = fs.readdirSync(dir + '/devices').find((x) => !x.startsWith('phone')); return f ? JSON.parse(fs.readFileSync(`${dir}/devices/${f}`)).books[b.fingerprint].location : ''; };
    await ev('location.reload()'); await sleep(1500); await ev(`document.querySelector('.card').click()`); await sleep(3500);
    const at = b.location; fs.writeFileSync(dir + '/devices/phone.json', JSON.stringify({ version: 1, books: { [b.fingerprint]: { type: 'EPUB', added: 1, location: '1:300', progress: 0.42, page: 5, pages: 9, posAt: Date.now() } } }));
    win.webContents.send('command', 'sync'); await sleep(1500);
    ok((await ev(`(document.querySelector('#elsewhere')||{textContent:''}).textContent`)).includes('%42'), 'the newer place is offered'); fs.writeFileSync('/tmp/ui-sync.png', (await win.webContents.capturePage()).toPNG());
    ok(b.location === '1:300', 'and kept while nobody turns a page');
    await ev(`document.querySelector('#elsewhere').click()`); await sleep(1500); ok(b.location.startsWith('1:') && !(await ev(`!!document.querySelector('#elsewhere')`)), 'gone there: ' + b.location);
    await ev(`document.querySelector('.back button').click()`); await sleep(1500); ok(b.location === at, 'back at ' + at);
    await ev(`document.querySelector('.rbar.top button').click()`); await sleep(1500); ok(mine() === at, 'closing the book sent ' + mine());
    await ev(`document.querySelector('.card').click()`); await sleep(2500); await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowRight',bubbles:true}))`); await sleep(100);
    const t = Date.now(); app.once('will-quit', () => { ok(mine() !== at, `leaving the app sent ${mine()} in ${Date.now() - t} ms`); fs.writeFileSync(out, res.join('\n')); console.log(res.join('\n')); }); app.quit();
  } catch (e) { res.push('TEST ERROR ' + e.stack); console.log(res.join('\n')); app.exit(1); }
};
