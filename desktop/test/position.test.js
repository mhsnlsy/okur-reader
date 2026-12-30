'use strict';
// Which device's place wins: reading and jumping count, opening a book and laying its pages out anew do not.
const fs = require('fs'), os = require('os'), path = require('path'), assert = require('assert');
const { Library } = require('../src/main/library'), { Sync } = require('../src/main/sync');
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'pos-')), shared = path.join(tmp, 'shared'); fs.mkdirSync(shared);
const wait = (ms = 4) => new Promise((r) => setTimeout(r, ms));
let failed = 0;
const check = async (name, fn) => { try { await fn(); console.log('ok   ', name); } catch (e) { failed++; console.log('FAIL ', name, '\n', String(e.stack).split('\n').slice(0, 8).join('\n')); } };
const device = (name, more) => {
  const lib = new Library(path.join(tmp, name)), sync = new Sync(lib, name);
  lib.state.books.push({ id: 1, fingerprint: 'a'.repeat(40), title: 'K', author: '', fileType: 'EPUB', fileName: 'k.epub', fileSize: 1, language: 'tr', addedAt: 1, lastOpenedAt: 0, location: '', progress: 0, currentPage: 0, totalPages: 0, readingStatus: 'TO_READ', visited: '', ...more });
  Object.assign(lib.state.sync, { mode: 'folder', folder: shared, files: false, deviceId: name, deviceName: name });
  return { lib, sync, b: lib.state.books[0], page: (a, z, p) => lib.savePosition(1, a, p, 1, 10, z) };
};
(async () => {
  const mac = device('mac'), phone = device('phone');
  await check('reading on one device, looking on the other', async () => {
    phone.lib.opened(1); phone.page('0:0', '0:500', 0.01); await wait(); phone.page('3:0', '3:500', 0.4); await wait(); await phone.sync.run();
    await mac.sync.run(); assert.strictEqual(mac.b.location, '3:0');
    // the phone reads on; the Mac opens the book before it has heard of that, with other page breaks
    await wait(); phone.page('5:100', '5:600', 0.6); await wait(); mac.lib.opened(1); mac.page('2:900', '3:200', 0.39); await wait(); mac.page('2:900', '3:200', 0.39);
    assert.strictEqual(mac.b.location, '3:0'); assert.strictEqual(mac.lib.elsewhere(1), null);
    await mac.sync.run(); await phone.sync.run(); assert.strictEqual(phone.b.location, '5:100', 'the older place must not come back');
    await mac.sync.run(); assert.deepStrictEqual(mac.lib.elsewhere(1), { location: '5:100', progress: 0.6 });
    await wait(); mac.page('2:900', '3:200', 0.39); assert.strictEqual(mac.b.location, '5:100', 'closing the book must not undo it');
  });
  await check('going there, and reading on', async () => {
    await wait(); mac.page('5:0', '5:300', 0.6); assert.strictEqual(mac.lib.elsewhere(1), null); await wait(); mac.page('5:300', '5:700', 0.62); await mac.sync.run(); await phone.sync.run();
    assert.strictEqual(phone.b.location, '5:300'); assert.strictEqual(phone.lib.elsewhere(1), null, 'already on the page 5:100-5:600');
  });
  await check('turning back counts too', async () => { await wait(); phone.page('5:0', '5:100', 0.59); await phone.sync.run(); await mac.sync.run(); assert.strictEqual(mac.b.location, '5:0'); });
  await check('a library from before this rule', async () => {
    const old = device('old', { location: '1:0', lastOpenedAt: 5000 }); old.lib.opened(1); assert.strictEqual(old.b.movedAt, 5000); old.page('1:0', '1:400', 0.1);
    await old.sync.run(); assert.strictEqual(old.b.location, '5:0');
  });
  await check('a round asked for during another one follows it', async () => {
    const a = mac.sync.run(); await wait(0); mac.page('7:0', '7:9', 0.9); await Promise.all([a, mac.sync.run(), mac.sync.run()]); await phone.sync.run(); assert.strictEqual(phone.b.location, '7:0');
  });
  fs.rmSync(tmp, { recursive: true, force: true }); console.log(failed ? failed + ' failed' : 'all passed'); process.exit(failed ? 1 : 0);
})();
