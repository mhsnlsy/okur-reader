const fs = require('fs');
// Mac side, second half: a fresh Mac library signs in and must see what the phone wrote.
module.exports = async ({ app }) => {
  const { Library } = require('../src/main/library');
  const { Sync } = require('../src/main/sync');
  const out = []; const ok = (c, m) => out.push((c ? 'PASS ' : 'FAIL ') + m);
  try {
    fs.rmSync('/tmp/okurR', { recursive: true, force: true });
    const R = new Library('/tmp/okurR'); const sr = new Sync(R, 'mac');
    sr.ensureDevice('MacTwo'); R.state.sync.mode = 'google'; R.state.sync.files = true;
    const d = await sr.google.begin(); await sr.google.poll(d); await new Promise((r) => setTimeout(r, 1100)); await sr.google.poll(d);
    const res = await sr.run();
    out.push(res.text);
    const [efp, pfp] = fs.readFileSync('/tmp/g-fp.txt', 'utf8').split('\n');
    const e = R.byFingerprint(efp), p = R.byFingerprint(pfp);
    ok(!!e && !!p, 'both books arrived from Drive');
    ok(e && e.location === '4:9', 'phone position reached the Mac: ' + (e && e.location));
    ok(e && e.readingStatus === 'FINISHED', 'phone status reached the Mac');
    const hl = R.state.highlights.filter((x) => p && x.bookId === p.id);
    ok(hl.length === 3, 'PDF highlights: ' + hl.length);
    ok(hl.some((x) => x.note === 'mac pdf notu'), 'Mac PDF highlight kept');
    ok(hl.some((x) => x.note === 'telefon pdf notu' && x.location.includes('@')), 'phone PDF highlight with rectangles');
    const legacy = hl.find((x) => x.note === 'eski pdf notu');
    ok(legacy && Array.isArray(legacy.rects) === false && typeof legacy.rects === 'string' && legacy.rects.split(';').length >= 1, 'old phone PDF highlight arrived with rectangles: ' + (legacy && legacy.rects));
    ok(R.readingTimes()[e.id] === 900000 + 120000, 'reading time of both devices: ' + (e && R.readingTimes()[e.id]));
    ok(!R.state.bookmarks.some((x) => x.title === 'mac yer imi') && R.state.bookmarks.some((x) => x.title === 'telefon yer imi'), 'bookmark deleted/added by the phone');
  } catch (err) { out.push('ERROR ' + err.stack); }
  fs.writeFileSync('/tmp/greverse.txt', out.join('\n'));
  app.quit();
};
