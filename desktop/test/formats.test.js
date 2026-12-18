'use strict';
// DOCX, DOC, RTF, TXT and HTML readers: expectations are shared with the Kotlin tests (samples/docs).
const fs = require('fs');
const os = require('os');
const path = require('path');
const assert = require('assert');
const E = require('../src/engine');
const { Library } = require('../src/main/library');

const dir = path.join(__dirname, '..', '..', 'samples', 'docs');
let failed = 0, passed = 0;
function check(name, fn) { try { fn(); passed++; console.log('ok   ', name); } catch (e) { failed++; console.log('FAIL ', name, '\n      ', String(e.message).split('\n').slice(0, 6).join('\n       ')); } }
const html = (b, i = 0) => b.read(b.chapters[i]).toString('utf8');
const text = (b) => b.chapters.map((c, i) => html(b, i).replace(/^[\s\S]*?<body[^>]*>/, '').replace(/<[^>]*>/g, ' ')).join(' ').replace(/\s+/g, ' ');
const titles = (b) => b.toc.map((t) => `${t.depth}:${t.title}`);
const open = (n, t) => E.openReflow(path.join(dir, n), t);

for (const [file, type] of [['ornek.docx', 'DOCX'], ['ornek.doc', 'DOC'], ['ornek.rtf', 'RTF'], ['ornek.html', 'HTML']]) {
  const b = open(file, type);
  check(`${file}: text and chapters`, () => {
    const t = text(b);
    for (const s of ['Birinci Bölüm', 'İkinci Bölüm', 'kalın', 'eğik', 'Çok güzel bir paragraf: ğüşiöç ĞÜŞİÖÇ.']) assert.ok(t.includes(s), s);
    assert.strictEqual(b.meta.format.startsWith(type), true);
    assert.ok(b.chapters.length >= 1);
  });
  check(`${file}: table of contents`, () => {
    const t = titles(b).join('|');
    assert.ok(t.includes('Birinci Bölüm') && t.includes('İkinci Bölüm'), t);
    assert.ok(b.toc.every((e) => e.depth >= 0 && e.depth <= 3));
    for (const e of b.toc) assert.ok(b.chapters.includes(e.href.split('#')[0]), e.href);
  });
  check(`${file}: reader text index`, () => {
    const idx = E.TextIndex.build(b);
    assert.ok(idx.total > 100);
    for (const e of b.toc) assert.ok(idx.resolve(e.href), `toc ${e.href}`);
    assert.ok(idx.search('Üstel').length >= 1);
  });
  if (type !== 'HTML') check(`${file}: link and table`, () => {
    const h = b.chapters.map((c, i) => html(b, i)).join('');
    assert.ok(h.includes('href="https://example.com/x"'), 'link');
    assert.ok(/<table>.*Veli/.test(h.replace(/\n/g, '')), 'table');
  });
}
check('ornek.docx: image, list, meta', () => {
  const b = open('ornek.docx', 'DOCX');
  assert.strictEqual(b.meta.title, 'Deneme Belgesi');
  assert.strictEqual(b.meta.author, 'Ali Veli');
  const all = b.chapters.map((c, i) => html(b, i)).join('');
  assert.ok(all.includes('<ul>') && all.includes('<ol'), 'lists');
  const img = /<img src="([^"]+)"/.exec(all);
  assert.ok(img && b.read(img[1]) && b.read(img[1]).length > 50, 'image');
  assert.strictEqual(b.mime(img[1]), 'image/png');
});
check('word-stilleri.docx: styles and numbering', () => {
  const b = open('word-stilleri.docx', 'DOCX');
  assert.deepStrictEqual(titles(b), ['0:Giriş', '1:Madde işaretleri', '0:İkinci bölüm']);
  const h = html(b, 0);
  assert.ok(h.includes('<b>kalın</b>') && h.includes('<i>eğik</i>'));
  assert.ok(h.includes('<ul>') && h.includes('<ol start="2">'));
  assert.ok(h.includes('<td><p>D</p></td>'));
});
check('ornek.doc: metadata', () => {
  const b = open('ornek.doc', 'DOC');
  assert.strictEqual(b.meta.title, 'Deneme Belgesi');
  assert.strictEqual(b.meta.author, 'Ali Veli');
});
check('ornek-word.rtf: code page, unicode, info', () => {
  const b = open('ornek-word.rtf', 'RTF');
  assert.strictEqual(b.meta.title, 'Word RTF');
  assert.strictEqual(b.meta.author, 'Ali');
  assert.deepStrictEqual(titles(b), ['0:Bölüm Bir']);
  assert.ok(html(b).includes('Merhaba <b>dünya</b> şş €€'), html(b));
});
check('TXT: encodings and chapters', () => {
  for (const f of ['ornek-cp1254.txt', 'ornek-utf16.txt']) {
    const b = open(f, 'TXT');
    assert.ok(text(b).includes('Çok güzel şiirler: ğüşıöç ĞÜŞİÖÇ.'), f);
    assert.deepStrictEqual(titles(b), ['0:ÖRNEK KİTAP', '0:BÖLÜM 1', '0:BÖLÜM 2'], f);
  }
});
check('TXT: hard wrapped lines are joined', () => {
  const tmp = path.join(os.tmpdir(), `wrap-${process.pid}.txt`);
  const line = 'Bu satır elle kırılmış bir metnin parçasıdır ve devam eder';
  fs.writeFileSync(tmp, [line, line, line, line, 'son satır.', '', 'Yeni paragraf burada başlıyor.'].join('\n'));
  const b = E.openReflow(tmp, 'TXT');
  fs.unlinkSync(tmp);
  const h = html(b);
  assert.strictEqual((h.match(/<p>/g) || []).length, 2, h);
});
check('HTML: charset, scripts, headings', () => {
  const b = open('ornek-cp1254.htm', 'HTML');
  assert.strictEqual(b.meta.title, 'Eski Sayfa');
  assert.ok(html(b).includes('Şğı içerik'));
  const out = E.Html.process(b.read(b.chapters[0]), b.xhtml, b.chapters[0], {});
  assert.ok(!out.includes('alert(1)'), 'script removed');
  assert.deepStrictEqual(titles(b), ['0:Başlık']);
});
check('errors: bad files', () => {
  const tmp = path.join(os.tmpdir(), `bad-${process.pid}`);
  const cases = [['DOCX', Buffer.from('PK\u0003\u0004 not a zip')], ['DOC', Buffer.alloc(2000, 7)], ['RTF', Buffer.from('plain text')], ['TXT', Buffer.alloc(3000)], ['HTML', Buffer.from('no markup here')]];
  for (const [type, data] of cases) {
    fs.writeFileSync(tmp, data);
    assert.throws(() => E.openReflow(tmp, type), (e) => e instanceof E.Paths.BadBookError, type);
  }
  fs.unlinkSync(tmp);
});

(async () => {
  const data = fs.mkdtempSync(path.join(os.tmpdir(), 'okur-fmt-'));
  const lib = new Library(data);
  const expect = { 'ornek.docx': 'DOCX', 'ornek.doc': 'DOC', 'ornek.rtf': 'RTF', 'ornek.html': 'HTML', 'ornek.txt': 'TXT', 'ornek-cp1254.htm': 'HTML', 'ornek-utf16.txt': 'TXT', 'ornek-cp1254.txt': 'TXT', 'ornek-word.rtf': 'RTF', 'word-stilleri.docx': 'DOCX' };
  for (const [f, t] of Object.entries(expect)) {
    try { assert.strictEqual(lib.detect(path.join(dir, f)), t, f); passed++; console.log('ok    detect', f); } catch (e) { failed++; console.log('FAIL  detect', f, e.message); }
  }
  const r = await lib.importPaths([dir]);
  try {
    assert.strictEqual(r.errors.length, 0, JSON.stringify(r.errors));
    assert.strictEqual(r.added.length, Object.keys(expect).length);
    const b = lib.book(r.added[0]);
    assert.ok(b.title && b.format);
    assert.ok(lib.state.books.every((x) => fs.existsSync(lib.bookFile(x))));
    passed++; console.log('ok    library import of the whole folder');
  } catch (e) { failed++; console.log('FAIL  library import', e.message); }
  fs.rmSync(data, { recursive: true, force: true });
  console.log(`\n${passed} passed, ${failed} failed`);
  process.exit(failed ? 1 : 0);
})();
