'use strict';
// The place finder and resolver of the Mac and iPhone apps against the output of the Kotlin ones (engine/build/ref/places-*.json, from
// PlacesTest.reference) on the sample stories, with recorded answers of the services; then the store: reach, corrections, sync.
const fs = require('fs'), os = require('os'), path = require('path'), assert = require('assert');
const P = require('../src/engine/places');
const { TextIndex } = require('../src/engine/textindex');
const { BookPlaces, mapApi } = require('../src/main/places');
const { Library } = require('../src/main/library');
const { Sync } = require('../src/main/sync');
const root = path.join(__dirname, '..', '..'), dir = path.join(root, 'samples/places');
let failed = 0;
const check = async (name, fn) => { try { await fn(); console.log('ok   ', name); } catch (e) { failed++; console.log('FAIL ', name, '\n', String(e.stack).split('\n').slice(0, 14).join('\n')); } };
const chapters = (l) => fs.readFileSync(path.join(dir, l + '.txt'), 'utf8').split(/(?=(?:Birinci|İkinci|Üçüncü|First|Second) (?:Bölüm|Part)\n)/).filter((x) => x.trim());
const starts = (t) => t.reduce((a, x) => a.concat(a[a.length - 1] + x.length), [0]);
const recorded = JSON.parse(fs.readFileSync(path.join(dir, 'answers.json'), 'utf8'));
const service = (tag) => async (name, language, near) => { const k = `${tag}|${language}|${name}|${near ? near.map((x) => x.toFixed(1)).join() : ''}`; if (!recorded[k]) throw new Error('not recorded: ' + k); return recorded[k]; };
const plain = (c) => c.mentions.map((m) => `${m.chapter}:${m.start}:${m.end}`).join(';');

(async () => {
  for (const l of ['tr', 'en']) {
    const file = path.join(root, 'engine/build/ref', `places-${l}.json`), texts = chapters(l);
    if (!fs.existsSync(file)) { console.log('skip  no reference for ' + l); continue; }
    const ref = JSON.parse(fs.readFileSync(file, 'utf8'));
    await check(`${l}: the same names as on Android`, () => assert.deepStrictEqual(P.find(texts).map((c) => [c.key, c.name, c.kind || '', c.cueWord, c.place.toFixed(3), c.person.toFixed(3), String(c.isPerson), plain(c), P.sentence(texts[c.mentions[0].chapter], c.mentions[0].start, c.mentions[0].end)]), ref.candidates));
    await check(`${l}: the same places as on Android`, async () => {
      const r = new P.Resolver({ wiki: service('wd'), street: service('osm'), turkishBook: l === 'tr', starts: starts(texts) });
      const got = (await r.resolve(P.find(texts))).map((p) => [p.key, p.name, p.kind, p.lat === null ? '' : p.lat.toFixed(5), p.lon === null ? '' : p.lon.toFixed(5), p.status, plain(p)]);
      const near = (a, b) => (a === '' ? a === b : Math.abs(a - b) < 2e-5);   // the two languages round a half differently
      const rough = (x) => x.map((p) => p.filter((_, i) => i !== 3 && i !== 4));
      assert.deepStrictEqual(rough(got), rough(ref.places)); got.forEach((p, i) => assert.ok(near(p[3], ref.places[i][3]) && near(p[4], ref.places[i][4]), p[1]));
      assert.strictEqual(r.unanswered, 0); assert.ok(got.length > 15);
    });
  }

  await check('a history book: titles, peoples, given names and authors are no places', () => {
    const c = P.find(chapters('osmanli')), n = new Set(c.filter((x) => !x.isPerson && !x.isWord).map((x) => x.name));
    for (const x of ['Osmanlı', 'Osman', 'Yeniçeri', 'Çelebi', 'Kâtib Çelebi', 'Kanunî', 'Mustafa', 'Paşa', 'Sokollu Mehmed Paşa', 'Harem', 'DEVLET', 'Uzunçarşı', 'Uzunçarşılı', 'Epçe', 'Epçeli', 'İnalcık']) assert.ok(!n.has(x), x);
    for (const x of ['İstanbul', 'Topkapı Sarayı', 'Aksaray', 'Fatih', 'Beyazıt', 'Laleli', 'Galata', 'Üsküdar', 'Edirne', 'Bursa']) assert.ok(n.has(x), x);
  });
  await check('"Aksaray" beside Fatih is the quarter, beside Konya the town; places come while the search runs', async () => {
    const o = (id, name, lat, lon, fame, kind) => ({ id, name, names: [name], lat, lon, about: '', fame, kind });
    const world = [o('1', 'İstanbul', 41.01, 28.96, 250, 'CITY'), o('2', 'Fatih', 41.017, 28.945, 50, 'DISTRICT'), o('3', 'Beyazıt', 41.01, 28.964, 20, 'DISTRICT'), o('4', 'Aksaray', 38.37, 34.03, 100, 'CITY'), o('6', 'Konya', 37.87, 32.48, 110, 'CITY'), o('7', 'Nevşehir', 38.62, 34.71, 90, 'CITY'), o('8', 'Topkapı Sarayı', 41.0115, 28.983, 90, 'CULTURE')];
    const quarter = o('osm:5', 'Aksaray', 41.01, 28.95, 0, 'DISTRICT'), from = (l) => async (name) => l.filter((x) => x.name === name);
    const solve = async (t, partly) => Object.fromEntries((await new P.Resolver({ wiki: from(world), street: from([quarter]), turkishBook: true, starts: starts([t]), partly }).resolve(P.find([t]))).map((p) => [p.name, p]));
    const city = "İstanbul'da gezdik. Fatih'ten Aksaray'a indik. Aksaray'da çarşı vardı, Aksaray kalabalıktı. Beyazıt'ta durduk. Topkapı Sarayı'na gittik.";
    const a = await solve(city); assert.strictEqual(a.Aksaray.lat, 41.01); assert.strictEqual(a['Topkapı Sarayı'].lat, 41.0115);
    assert.strictEqual((await solve("Konya'da kaldık. Oradan Aksaray'a geçtik, Aksaray'da yedik. Nevşehir'e vardık.")).Aksaray.lat, 38.37);
    const early = []; await solve(city + [..."abcdefghijklmnopqrstuvwxyz"].map((c) => ` Zar${c}${c}on'da kaldık.`).join(''), (l) => early.push(l.map((p) => p.name)));
    assert.ok(early.length && early[0].includes('İstanbul'), JSON.stringify(early));
  });

  const S = [0, 1000, 2000, 3000];
  await check('only what has been read', () => {
    let r = P.reachNext(S, '', '0:0', '0:300', 0); assert.strictEqual(r, '0:300');
    r = P.reachNext(S, r, '0:300', '0:600', 1); assert.strictEqual(r, '0:600');
    assert.strictEqual(P.reachNext(S, r, '2:0', '2:300', 0), r); assert.strictEqual(P.reachNext(S, r, '2:300', '2:600', 4), r);
    assert.strictEqual(P.reachNext(S, r, '2:600', '2:900', 5), '2:900'); assert.strictEqual(P.reachNext(S, r, '0:0', '0:300', 1), r);
    assert.strictEqual(P.reachNext(S, '0:1000', '1:0', '1:300', 1), '1:300');
    assert.ok(P.covers(S, '1:300', '1:299') && !P.covers(S, '1:300', '1:300') && !P.covers(S, '1:300', '2:0') && !P.covers(S, '', '0:0'));
  });

  // two devices with the same book; the services answer from the recording
  const texts = chapters('tr'), index = new TextIndex(texts, texts.map(() => new Map()), texts.map((_, i) => 'c' + i));
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'places-')), shared = path.join(tmp, 'shared'); fs.mkdirSync(shared);
  let asked = [];
  globalThis.fetch = async (url) => { asked.push(url); throw new Error('no network in this test'); };
  const device = (name) => {
    const lib = new Library(path.join(tmp, name)), places = new BookPlaces(lib, 'test'), sync = new Sync(lib, name, places);
    lib.onRemove = (b) => places.forget(b.fingerprint);
    lib.state.books.push({ id: 1, fingerprint: 'f'.repeat(40), title: 'Öykü', author: '', fileType: 'EPUB', fileName: 'x.epub', fileSize: 1, language: 'tr', addedAt: 1, lastOpenedAt: 0, location: '', progress: 0, readingStatus: 'READING', visited: '' });
    Object.assign(lib.state.sync, { mode: 'folder', folder: shared, files: false, deviceId: name, deviceName: name });
    const sessions = new Map([['t', { id: 1, book: { toc: [] }, index }]]);
    return { lib, places, sync, book: lib.state.books[0], api: mapApi(places, lib, sessions) };
  };
  const A = device('mac'), B = device('phone');
  // the recording, as if an earlier search had been cut short
  const prefill = (d) => fs.writeFileSync(d.places.answersFile(d.book.fingerprint), JSON.stringify(recorded));
  const names = (d, all) => d.api.mapView('t', all).places.map((p) => p.name);

  await check('nothing is asked before the reader agrees', async () => {
    const v = A.api.mapView('t', true); assert.ok(v.note); assert.strictEqual(v.part, -1); A.api.mapAgain('t');
    assert.strictEqual(A.places.running, null); assert.strictEqual(asked.length, 0);
  });
  await check('search, and only the places read so far', async () => {
    prefill(A); A.api.mapAllow('t'); A.api.mapView('t', false); await A.places.job;
    assert.strictEqual(asked.length, 0, asked[0]); assert.strictEqual(A.api.mapView('t', false).state, 'done'); assert.ok(!fs.existsSync(A.places.answersFile(A.book.fingerprint)));
    assert.deepStrictEqual(names(A, false), []);
    A.api.pageRead('t', '0:0', '0:400', 0); const some = names(A, false).length, all = names(A, true).length;
    assert.ok(some > 0 && some < all, `${some} of ${all}`);
    const p = A.api.mapView('t', true).places.find((x) => x.name === 'Tokyo'); assert.ok(p.sentence.includes('Tokyo') && p.count > 1);
  });
  const later = () => new Promise((r) => setTimeout(r, 5));
  const round = async (...d) => { for (const x of d) { await later(); await x.sync.run(); } };
  await check('the other device gets the places without asking anybody', async () => {
    await round(A, B); assert.strictEqual(asked.length, 0);
    B.api.mapAllow('t'); assert.deepStrictEqual(names(B, true), names(A, true)); assert.deepStrictEqual(names(B, false), names(A, false)); assert.strictEqual(B.places.running, null);
    const raw = fs.readFileSync(path.join(shared, 'devices/mac.json'), 'utf8'); assert.ok(!raw.includes(A.api.mapView('t', true).places[0].sentence), 'sentences stay on the device');
  });
  await check('corrections travel, the newest one wins', async () => {
    await later(); B.api.mapHide('t', P.key('Tokyo')); const g = A.api.mapView('t', true).places.find((x) => x.lat !== null && x.name !== 'Tokyo');
    A.api.mapPut('t', g.id, { name: g.name, lat: 10, lon: 20 }, '0:0'); await later(); B.api.mapPut('t', g.id, { name: g.name, lat: 11, lon: 21 }, '0:0');
    B.api.mapPut('t', '', { name: 'Kadife Balık', lat: 1, lon: 2 }, '0:7');
    await round(A, B, A, B);
    for (const d of [A, B]) { const v = d.api.mapView('t', true).places; assert.ok(!v.some((x) => x.name === 'Tokyo')); assert.strictEqual(v.find((x) => x.id === g.id).lat, 11); assert.ok(v.some((x) => x.name === 'Kadife Balık')); }
    await later(); A.api.mapRestore('t', P.key('Tokyo')); await round(A, B, A); assert.ok(names(A, true).includes('Tokyo') && names(B, true).includes('Tokyo'));
  });
  await check('a new search keeps the corrections and the order of changes', async () => {
    prefill(A); A.api.mapAgain('t'); await A.places.job; await round(A, B, A);
    for (const d of [A, B]) assert.ok(names(d, true).includes('Tokyo') && names(d, true).includes('Kadife Balık'));
    assert.ok(A.places.record(A.book.fingerprint).list.find((p) => p.name === 'Tokyo').at > 0);
  });
  await check('without a connection the search says so and goes on later', async () => {
    const C = device('offline'); C.api.mapAllow('t'); C.places.http = () => async () => { throw new Error('offline'); };
    C.api.mapView('t', true); await C.places.job; assert.strictEqual(C.api.mapView('t', true).state, 'offline');
    delete C.places.http; prefill(C); C.places.resume(C.book, index); await C.places.job; assert.strictEqual(C.api.mapView('t', true).state, 'done');
  });
  await check('removing the book removes its places', () => { A.lib.removeBook(1, { keepFile: true }); assert.ok(!fs.existsSync(A.places.file('f'.repeat(40)))); });
  fs.rmSync(tmp, { recursive: true, force: true });
  console.log(failed ? `${failed} failed` : 'all passed'); process.exit(failed ? 1 : 0);
})();
