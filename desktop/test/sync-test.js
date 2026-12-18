const fs = require('fs');
const assert = require('assert');
module.exports = async ({ lib: A, app }) => {
  const { Library } = require('../src/main/library');
  const { Sync } = require('../src/main/sync');
  const out = [];
  const ok = (c, m) => { out.push((c ? 'PASS ' : 'FAIL ') + m); };
  try {
    fs.rmSync('/tmp/okurB', { recursive: true, force: true }); fs.rmSync('/tmp/shared', { recursive: true, force: true });
    fs.mkdirSync('/tmp/shared');
    const B = new Library('/tmp/okurB');
    const sa = new Sync(A, 'mac'), sb = new Sync(B, 'android');
    A.state.sync.folder = '/tmp/shared'; B.state.sync.folder = '/tmp/shared'; A.state.sync.files = true; B.state.sync.files = true;
    sa.ensureDevice('A'); sb.ensureDevice('B'); B.state.sync.deviceId = 'android-1';
    const r = await A.importFile('/home/claude/ereader/samples/test-epub3.epub');
    const a = A.book(r.added);
    await sa.run();
    ok(fs.existsSync(`/tmp/shared/books/${a.fingerprint}.epub`), 'book file copied to shared folder');
    let res = await sb.run();
    const b = B.byFingerprint(a.fingerprint);
    ok(!!b && res.books === 1, 'B imported the book');
    // position
    A.savePosition(a.id, '2:120', 0.3, 5, 23);
    A.addBookmark(a.id, '2:50', 'yer imi');
    A.addHighlight({ bookId: a.id, selectedText: 'abc', location: '2:10:13', color: '#FFD54F', note: 'not' });
    await new Promise((r) => setTimeout(r, 20));
    await sa.run(); res = await sb.run();
    ok(b.location === '2:120' && Math.abs(b.progress - 0.3) < 1e-9, 'position synced: ' + b.location);
    ok(B.state.bookmarks.length === 1 && B.state.bookmarks[0].location === '2:50', 'bookmark synced');
    ok(B.state.highlights.length === 1 && B.state.highlights[0].note === 'not', 'highlight and note synced');
    // B edits note and later position
    await new Promise((r) => setTimeout(r, 20));
    B.updateHighlight(B.state.highlights[0].id, { note: 'yeni not' });
    B.savePosition(b.id, '3:5', 0.4, 6, 23);
    await sb.run(); await sa.run();
    ok(A.state.highlights[0].note === 'yeni not', 'note edit synced back');
    ok(a.location === '3:5', 'newer position wins on A: ' + a.location);
    // deletion of bookmark on B
    const m = B.state.bookmarks[0];
    sb.tombBookmark(b.fingerprint, m); B.removeBookmark(m.id);
    await sb.run(); await sa.run();
    ok(A.state.bookmarks.length === 0, 'bookmark deletion synced');
    // idempotent: another round changes nothing, bookmark does not come back
    await sa.run(); await sb.run(); await sa.run();
    ok(A.state.bookmarks.length === 0 && B.state.bookmarks.length === 0, 'deleted bookmark stays deleted');
    // look
    A.state.settings.reader.reader.theme = 'NIGHT'; A.state.settings.reader.styles.map.H1 = { bold: true, size: 150 };
    await new Promise((r) => setTimeout(r, 20));
    await sa.run(); await sb.run();
    ok(B.state.settings.reader.reader.theme === 'NIGHT' && B.state.settings.reader.styles.map.H1.size === 150, 'theme and text styles synced');
    // shelf
    const sh = A.addShelf('Roman'); A.setShelf(a.id, sh.id, true);
    await sa.run(); await sb.run();
    ok(B.state.shelves.some((x) => x.name === 'Roman') && B.state.bookShelves.length === 1, 'collection synced');
    // status
    A.update(a.id, { readingStatus: 'FINISHED' });
    await new Promise((r) => setTimeout(r, 20));
    await sa.run(); await sb.run();
    ok(b.readingStatus === 'FINISHED', 'status synced');
    // removal
    await new Promise((r) => setTimeout(r, 20));
    sb.tombBook(b.fingerprint); B.removeBook(b.id);
    await sb.run(); await sa.run();
    ok(!A.byFingerprint(a.fingerprint), 'book removal synced');
    await sa.run(); await sb.run();
    ok(!A.byFingerprint(a.fingerprint) && !B.byFingerprint(a.fingerprint), 'removed book does not come back (file still in shared folder)');
    // document formats travel as ordinary books
    const docs = {};
    for (const f of ['ornek.docx', 'ornek.doc', 'ornek.rtf', 'ornek.txt', 'ornek.html']) { const x = await A.importFile('/home/claude/ereader/samples/docs/' + f); docs[f] = A.book(x.added); }
    await sa.run(); await sb.run();
    for (const [f, ab] of Object.entries(docs)) {
      const bb = B.byFingerprint(ab.fingerprint);
      ok(!!bb && bb.fileType === ab.fileType && fs.existsSync(B.bookFile(bb)), `${f} synced as ${ab.fileType}`);
      if (bb) { const rb = require('../src/engine').openReflow(B.bookFile(bb), bb.fileType); ok(rb.chapters.length >= 1, `${f} opens on B`); rb.close(); }
    }
    console.log(JSON.stringify(JSON.parse(fs.readFileSync('/tmp/shared/devices/' + A.state.sync.deviceId + '.json')), null, 1).slice(0, 600));
  } catch (e) { out.push('ERROR ' + e.stack); }
  console.log(out.join('\n'));
  app.quit();
};
