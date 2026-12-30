// Electron smoke test: the map of a book. The services answer from samples/places/answers.json; the map's background may or may not load.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..', '..'), out = '/tmp/shots-map'; fs.mkdirSync(out, { recursive: true });
module.exports = async ({ win, api, lib, app }) => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms)), res = [];
  const ev = (c) => win.webContents.executeJavaScript(c), ok = (c, m) => res.push((c ? 'PASS ' : 'FAIL ') + m);
  const until = async (c, ms = 15000) => { for (let t = 0; t < ms; t += 200) { if (await ev(c)) return true; await sleep(200); } return false; };
  const shot = async (n) => fs.writeFileSync(`${out}/${n}.png`, (await win.webContents.capturePage()).toPNG());
  const click = (s) => ev(`document.querySelector(${JSON.stringify(s)}).click()`), text = (s) => ev(`(document.querySelector(${JSON.stringify(s)})||{innerText:''}).innerText`);
  // OKUR_FAKE_TILES: an empty map where the real one cannot be reached
  if (process.env.OKUR_FAKE_TILES) require('electron').protocol.handle('https', (r) => (r.url.includes('/styles/') ? new Response(JSON.stringify({ version: 8, glyphs: 'https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf', sources: {}, layers: [{ id: 'b', type: 'background', paint: { 'background-color': '#e8e4da' } }] }), { headers: { 'access-control-allow-origin': '*' } }) : new Response('', { headers: { 'access-control-allow-origin': '*' } })));
  try {
    win.setSize(1180, 820);
    await api.importPaths([path.join(root, 'app/src/androidTest/assets/places.epub')]);
    const b = lib.state.books[0], answers = fs.readFileSync(path.join(root, 'samples/places/answers.json'), 'utf8');
    fs.writeFileSync(path.join(lib.dir, 'places', b.fingerprint + '.answers.json'), answers);
    await ev('location.reload()'); await sleep(1500);
    await click('.card'); await until(`!!document.querySelector('.rbar.bottom .seekrow') && document.querySelector('.rbar.bottom').innerText.includes('sayfa')`); await sleep(1500);
    await click('#map'); ok(await until(`!!document.querySelector('.mapnote')`), 'the note comes first'); await sleep(500); await shot('1-note');
    ok(!lib.state.settings.mapNote && !fs.existsSync(path.join(lib.dir, 'places', b.fingerprint + '.json')), 'nothing was searched yet');
    await click('#mapAllow'); await until(`(document.querySelector('.mapstatus')||{innerText:''}).innerText.startsWith('Okuduğun')`, 60000); await sleep(4000); await shot('2-read');
    const part = parseInt((await text('.mapstatus')).match(/\d+/)[0], 10);
    await ev(`[...document.querySelectorAll('.mapview .chip')][0].click()`); await sleep(2500); await shot('3-all');
    const whole = parseInt((await text('.mapstatus')).match(/\d+/)[0], 10); ok(part > 0 && part < whole, `read ${part}, whole ${whole}`);
    res.push('names drawn: ' + await ev(`document.querySelector('.mapframe').contentWindow.PM.drawn()`));
    await ev(`document.querySelector('.mapview button[title="Yer listesi"]').click()`); await sleep(400);
    await ev(`[...document.querySelectorAll('.maplist .item')].find(x=>x.textContent.startsWith('Kobe')).click()`); await sleep(1500); await shot('4-card');
    res.push('card: ' + (await text('.mapcard')).replace(/\s+/g, ' '));
    const reach = b.reach, at = b.location;
    await click('#placeGo'); await sleep(1800); ok(!(await ev(`!!document.querySelector('.mapview')`)), 'the map closed'); await shot('5-page');
    ok((await ev(`[...document.querySelectorAll('.stage iframe')].map(f=>f.contentDocument.body.textContent).join(' ').replace(/\\u00AD/g,'')`)).includes('Kobe'), 'the page with Kobe'); ok(b.reach === reach, 'looking is not reading');
    await ev(`document.querySelector('.back button').click()`); await sleep(1500); ok(b.location === at, 'back again: ' + b.location);
    await click('#map'); await sleep(2500); await ev(`document.querySelector('.mapview button[title="Yer ekle"]').click()`); await sleep(300);
    await ev(`document.querySelector('#placeField').value='Kadife Balık'`); await ev(`[...document.querySelectorAll('.dialog button')].find(x=>x.textContent==='Haritadan seç').click()`); await sleep(800); await shot('6-pick');
    await click('#mapHere'); await sleep(1500); await shot('7-added'); ok((await text('.mapcard')).includes('Kadife Balık'), 'added by hand');
    await ev(`[...document.querySelectorAll('.mapcard button')].find(x=>x.textContent==='Sil').click()`); await sleep(700); ok((await text('.mapundo')).includes('silindi'), 'removed');
    await ev(`document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}))`); await sleep(400); ok(!(await ev(`!!document.querySelector('.mapview')`)) && await ev(`!document.querySelector('#reader').classList.contains('hidden')`), 'Escape leads back to the book');
  } catch (e) { res.push('TEST ERROR ' + e.stack); }
  fs.writeFileSync('/tmp/ui-map.txt', res.join('\n')); console.log(res.join('\n')); app.quit();
};
