const fs = require('fs');
// Mac side, first half: signs in to the (mock) Google, adds a book of each kind with notes and uploads.
module.exports = async ({ lib: A, app }) => {
  const { Sync } = require('../src/main/sync');
  const out = [];
  try {
    const sa = new Sync(A, 'mac');
    sa.ensureDevice('MacTest'); A.state.sync.deviceId = 'mac-test'; A.state.sync.mode = 'google'; A.state.sync.files = true;
    const d = await sa.google.begin(); await sa.google.poll(d); await new Promise((r) => setTimeout(r, 1100)); const email = await sa.google.poll(d);
    out.push('signed in ' + email);
    const r1 = await A.importFile('/home/claude/ereader/samples/test-epub3.epub'); const e = A.book(r1.added);
    const r2 = await A.importFile('/home/claude/ereader/samples/test.pdf'); const p = A.book(r2.added);
    A.savePosition(e.id, '2:120', 0.3, 5, 23);
    A.addBookmark(e.id, '2:50', 'mac yer imi', 1700000000000);
    A.addHighlight({ bookId: p.id, selectedText: 'Mac PDF vurgusu', location: '0:-1:-1@0.1200,0.0600,0.4000,0.0900', color: '#81C784', note: 'mac pdf notu', createdAt: 1700000001000 });
    A.addHistory(e.id, '2:120', 900000);
    await new Promise((r) => setTimeout(r, 30));
    out.push(JSON.stringify(await sa.run()));
    fs.writeFileSync('/tmp/g-fp.txt', e.fingerprint + '\n' + p.fingerprint);
  } catch (err) { out.push('ERROR ' + err.stack); }
  fs.writeFileSync('/tmp/gmake.txt', out.join('\n'));
  A.flush(); app.quit();
};
