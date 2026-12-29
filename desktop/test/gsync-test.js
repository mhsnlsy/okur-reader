const fs = require('fs');
module.exports = async ({ lib: A, app }) => {
  const { Library } = require('../src/main/library');
  const { Sync } = require('../src/main/sync');
  const mock = await require('./mock-google').start(8765);
  const out = [];
  const ok = (c, m) => { out.push((c ? 'PASS ' : 'FAIL ') + m); };
  try {
    fs.rmSync('/tmp/okurG', { recursive: true, force: true });
    const B = new Library('/tmp/okurG');
    const sa = new Sync(A, 'mac'), sb = new Sync(B, 'android');
    sa.ensureDevice('A'); sb.ensureDevice('B'); B.state.sync.deviceId = 'android-1';
    for (const s of [sa, sb]) { s.cfg.mode = 'google'; s.cfg.files = true; }
    ok(!sa.configured(), 'not configured before sign-in');
    for (const s of [sa, sb]) {
      const d = await s.google.begin();
      ok(d.userCode === 'ABCD-EFGH', 'device code received');
      let email = await s.google.poll(d); ok(email === null, 'pending first');
      email = await s.google.poll(d); ok(email === 'okur.test@example.com', 'signed in: ' + email);
    }
    ok(sa.configured() && sb.configured(), 'configured after sign-in');
    const r = await A.importFile('/home/claude/ereader/samples/test.pdf');
    const a = A.book(r.added);
    A.addHighlight({ bookId: a.id, selectedText: 'pdf metni', location: '0:-1:-1@0.1,0.1,0.4,0.15', color: '#81C784', note: 'pdf notu' });
    A.savePosition(a.id, '3:0', 0.25, 4, 12);
    A.addHistory(a.id, '3:0', 600000);
    await sa.run();
    ok([...mock.files.values()].some((f) => f.name === `books__${a.fingerprint}.pdf`), 'book file uploaded to Drive app folder');
    ok([...mock.files.values()].some((f) => /^devices__mac-/.test(f.name)), 'device file uploaded');
    { const fo = [...mock.files.values()].filter((f) => f.folder); ok(fo.length === 1 && fo[0].name === 'Papyrio Sync' && [...mock.files.values()].filter((f) => !f.folder).every((f) => f.parent === fo[0].id), 'single Papyrio Sync folder holds every file'); }
    const bookFile = [...mock.files.values()].find((f) => f.name.startsWith('books__'));
    ok(bookFile.data.length === fs.statSync(A.bookFile(a)).size, 'uploaded size matches');
    const res = await sb.run();
    const b = B.byFingerprint(a.fingerprint);
    ok(!!b && res.books === 1, 'B downloaded and imported the book');
    ok(b && b.location === '3:0', 'position synced through Drive: ' + (b && b.location));
    ok(B.state.highlights.length === 1 && B.state.highlights[0].location.includes('@') && B.state.highlights[0].note === 'pdf notu', 'PDF highlight synced through Drive');
    ok(B.state.history.length === 1 && B.state.history[0].readingTime === 600000 && B.readingTimes()[b.id] === 600000, 'reading time synced');
    // B edits the note; A receives it (second run updates the existing device file with PATCH)
    await new Promise((r) => setTimeout(r, 20));
    B.updateHighlight(B.state.highlights[0].id, { note: 'degisti' });
    await sb.run(); await sa.run();
    ok(A.state.highlights[0].note === 'degisti', 'note edit came back through Drive');
    // expired refresh token -> signed out with a clear message
    A.state.sync.google.refresh = 'BAD'; A.state.sync.google.exp = 0;
    let err = ''; try { await sa.run(); } catch (e) { err = e.message; }
    ok(/yeniden giriş|sona erdi|giriş yapılmamış/.test(err) && !sa.google.signedIn, 'invalid token signs out: ' + err);
    ok(mock.log.some((l) => l.startsWith('PATCH')), 'second write used PATCH');
  } catch (e) { out.push('FAIL exception ' + e.stack); }
  fs.writeFileSync('/tmp/gsync.txt', out.join('\n') + '\n');
  app.quit();
};
