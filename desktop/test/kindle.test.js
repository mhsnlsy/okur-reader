'use strict';
// Kindle "My Clippings.txt" import: parser (English and Turkish Kindle), matching, placement, notes, duplicates.
const fs = require('fs');
const os = require('os');
const path = require('path');
const assert = require('assert');
const { Library } = require('../src/main/library');
const K = require('../src/main/kindle');

let failed = 0, passed = 0;
function check(name, fn) { try { fn(); passed++; console.log('ok   ', name); } catch (e) { failed++; console.log('FAIL ', name, '\n      ', String(e.message).split('\n').slice(0, 6).join('\n       ')); } }

const BOOK = [
  'BİRİNCİ BÖLÜM', '',
  'Eski kentin sabahı, sisle birlikte başlardı. Martılar çarşının üstünde dönerken fırıncı',
  'kepenkleri açar, “ilk ekmek” diye seslenirdi sokağa. Kimse acele etmezdi.', '',
  'Akşam olunca herkes köprüde buluşurdu; çaylar tazelenir, hikâyeler yeniden anlatılırdı.', '',
  'İKİNCİ BÖLÜM', '',
  'Kış geldiğinde  yokuşlar buz tutardı ve çocuklar kızaklarıyla  aşağı kayardı.', '',
  'Akşam olunca herkes köprüde buluşurdu; çaylar tazelenir, hikâyeler yeniden anlatılırdı.', '',
  'Yazın sonunda deniz durulur, vapurlar sessizce geçerdi.', '',
].join('\n');

const EN = `\uFEFFKum Saati (Ayşe Demir)
- Your Highlight on page 3 | location 12-13 | Added on Tuesday, March 3, 2020 2:05:11 PM

Eski kentin sabahı, sisle birlikte başlardı.
==========
Kum Saati (Ayşe Demir)
- Your Note on page 3 | location 13 | Added on Tuesday, March 3, 2020 2:06:00 PM

güzel bir açılış
==========
Kum Saati (Ayşe Demir)
- Your Highlight on page 9 | location 40-41 | Added on Wednesday, March 4, 2020 9:01:00 AM

kızaklarıyla aşağı kayardı.
==========
Kum Saati (Ayşe Demir)
- Your Highlight on page 9 | location 40-41 | Added on Wednesday, March 4, 2020 9:03:00 AM

Kış geldiğinde yokuşlar buz tutardı ve çocuklar kızaklarıyla aşağı kayardı.
==========
Kum Saati (Ayşe Demir)
- Your Highlight on page 12 | location 60-61 | Added on Wednesday, March 4, 2020 9:10:00 AM

Bu cümle kitapta hiç yok.
==========
Kum Saati (Ayşe Demir)
- Your Bookmark on page 12 | location 62 | Added on Wednesday, March 4, 2020 9:11:00 AM


==========
Olmayan Kitap (Biri)
- Your Highlight on page 1 | location 1-2 | Added on Wednesday, March 4, 2020 9:10:00 AM

Başka bir kitaptan.
==========
`;
const TR = `Kum Saati (Demir, Ayşe)
- 5. sayfadaki Vurgu | Konum 70-71 | Eklenme tarihi: 5 Mart 2020 Perşembe 18:30:05

Yazın sonunda deniz durulur, vapurlar sessizce geçerdi.
==========
Kum Saati (Demir, Ayşe)
- 5. sayfadaki Not | Konum 71 | Eklenme tarihi: 5 Mart 2020 Perşembe 18:31:00

yaz biterken
==========
`;

check('parser reads English and Turkish entries', () => {
  const a = K.parseClippings(EN);
  assert.strictEqual(a.length, 7);
  assert.deepStrictEqual(a.map((x) => x.kind), ['highlight', 'note', 'highlight', 'highlight', 'highlight', 'bookmark', 'highlight']);
  assert.strictEqual(a[0].title, 'Kum Saati'); assert.strictEqual(a[0].author, 'Ayşe Demir');
  assert.strictEqual(a[0].from, 12); assert.strictEqual(a[0].to, 13); assert.strictEqual(a[0].page, 3);
  const d = new Date(a[0].date); assert.deepStrictEqual([d.getFullYear(), d.getMonth(), d.getDate(), d.getHours(), d.getMinutes()], [2020, 2, 3, 14, 5]);
  const t = K.parseClippings(TR);
  assert.deepStrictEqual(t.map((x) => x.kind), ['highlight', 'note']);
  assert.strictEqual(t[0].from, 70); assert.strictEqual(t[0].page, 5);
  const d2 = new Date(t[0].date); assert.deepStrictEqual([d2.getFullYear(), d2.getMonth(), d2.getDate(), d2.getHours(), d2.getMinutes()], [2020, 2, 5, 18, 30]);
});
check('date formats', () => {
  const d = new Date(K.parseDate('Tuesday, 3 March 2020 14:05:11')); assert.deepStrictEqual([d.getMonth(), d.getDate(), d.getHours()], [2, 3, 14]);
  const e = new Date(K.parseDate('12 Aralık 2021 Pazar 09:00:00')); assert.deepStrictEqual([e.getMonth(), e.getDate(), e.getHours()], [11, 12, 9]);
  assert.strictEqual(K.parseDate('???'), null);
});

(async () => {
  const data = fs.mkdtempSync(path.join(os.tmpdir(), 'okur-kindle-'));
  const src = path.join(data, 'src'); fs.mkdirSync(src);
  fs.writeFileSync(path.join(src, 'Kum Saati.txt'), BOOK);
  const lib = new Library(path.join(data, 'lib'));
  const r0 = await lib.importPaths([src]);
  assert.strictEqual(r0.added.length, 1, JSON.stringify(r0));
  const book = lib.book(r0.added[0]);
  const file = path.join(data, 'My Clippings.txt');
  fs.writeFileSync(file, EN);
  const rep = K.importClippings(lib, file);
  const hs = lib.state.highlights.filter((x) => x.bookId === book.id).sort((a, b) => a.location.localeCompare(b.location, 'en', { numeric: true }));
  check('matching, placement and counts', () => {
    assert.strictEqual(rep.books.length, 1);
    assert.deepStrictEqual(rep.missing, ['Olmayan Kitap (Biri)']);
    assert.strictEqual(rep.added, 2, JSON.stringify(rep));
    assert.strictEqual(rep.unplaced, 1);
    assert.strictEqual(hs.length, 2);
  });
  check('highlight text is the book text and has the note', () => {
    assert.ok(hs[0].selectedText.startsWith('Eski kentin sabahı, sisle birlikte başlardı.'), hs[0].selectedText);
    assert.strictEqual(hs[0].note, 'güzel bir açılış');
    assert.strictEqual(new Date(hs[0].createdAt).getFullYear(), 2020);
  });
  check('edited highlight keeps the longer text, wrapped and double-spaced lines still match', () => {
    assert.ok(hs[1].selectedText.startsWith('Kış geldiğinde'), hs[1].selectedText);
    assert.ok(hs[1].selectedText.endsWith('kayardı.'));
  });
  check('offsets point at the right characters', () => {
    const E = require('../src/engine');
    const b = E.openReflow(lib.bookFile(book), 'TXT');
    const idx = E.TextIndex.build(b);
    for (const h of hs) {
      const [c, s, e] = h.location.split(':').map(Number);
      assert.strictEqual(idx.texts[c].slice(s, e).replace(/\s+/g, ' ').trim(), h.selectedText);
    }
  });
  check('importing again adds nothing', () => {
    const again = K.importClippings(lib, file);
    assert.strictEqual(again.added, 0); assert.strictEqual(again.existing, 2);
    assert.strictEqual(lib.state.highlights.length, 2);
  });
  check('Turkish Kindle file, repeated sentence picked by location', () => {
    fs.writeFileSync(file, TR);
    const r = K.importClippings(lib, file);
    assert.strictEqual(r.added, 1, JSON.stringify(r));
    const h = lib.state.highlights.find((x) => x.selectedText.startsWith('Yazın sonunda'));
    assert.ok(h && h.note === 'yaz biterken');
  });
  check('a sentence that occurs twice goes to the nearer occurrence', () => {
    const dup = `Kum Saati (Ayşe Demir)\n- Your Highlight on page 20 | location 1-2 | Added on Tuesday, March 3, 2020 2:05:11 PM\n\nAkşam olunca herkes köprüde buluşurdu\n==========\nKum Saati (Ayşe Demir)\n- Your Highlight on page 40 | location 3-4 | Added on Tuesday, March 3, 2020 2:05:11 PM\n\nAkşam olunca herkes köprüde buluşurdu\n==========\n`;
    fs.writeFileSync(file, dup);
    const r = K.importClippings(lib, file);
    assert.strictEqual(r.added, 2, JSON.stringify(r));
    const st = lib.state.highlights.filter((x) => x.selectedText.startsWith('Akşam olunca')).map((x) => +x.location.split(':')[1]).sort((a, b) => a - b);
    assert.strictEqual(st.length, 2); assert.ok(st[1] - st[0] > 100, st.join());
  });
  fs.rmSync(data, { recursive: true, force: true });
  console.log(`\n${passed} passed, ${failed} failed`);
  process.exit(failed ? 1 : 0);
})();
