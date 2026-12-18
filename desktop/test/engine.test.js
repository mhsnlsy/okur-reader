'use strict';
// Compares the JavaScript engine with the reference output of the Kotlin engine (engine/build/ref).
const fs = require('fs');
const path = require('path');
const assert = require('assert');
const E = require('../src/engine');

const root = path.join(__dirname, '..', '..');
const ref = (n) => JSON.parse(fs.readFileSync(path.join(root, 'engine/build/ref', n + '.json'), 'utf8'));
let failed = 0, passed = 0;
function check(name, fn) { try { fn(); passed++; console.log('ok   ', name); } catch (e) { failed++; console.log('FAIL ', name, '\n      ', String(e.message).split('\n').slice(0, 6).join('\n       ')); } }

for (const name of ['test-epub3.epub', 'test-epub2.epub', 'test-mobi6.mobi', 'test-kf8.mobi', 'test-both.mobi', 'test-nocompress.mobi']) {
  const r = ref(name);
  const b = E.openReflow(path.join(root, 'samples', name), name.endsWith('.epub') ? 'EPUB' : 'MOBI');
  const idx = E.TextIndex.build(b);
  check(`${name}: meta`, () => {
    for (const k of Object.keys(r.meta)) assert.strictEqual(b.meta[k], r.meta[k], `meta.${k}`);
    assert.strictEqual(b.xhtml, r.xhtml);
    assert.strictEqual(b.coverPath || '', r.cover);
  });
  check(`${name}: chapters and toc`, () => {
    assert.deepStrictEqual(b.chapters, r.chapters);
    assert.deepStrictEqual(b.toc.map((e) => ({ t: e.title, h: e.href, d: e.depth })), r.toc);
  });
  check(`${name}: text lengths`, () => {
    assert.deepStrictEqual(idx.texts.map((t) => t.length), r.lengths);
    assert.strictEqual(idx.total, r.total);
  });
  check(`${name}: text content`, () => {
    const crypto = require('crypto');
    assert.deepStrictEqual(idx.texts.map((t) => crypto.createHash('sha1').update(Buffer.from(t, 'utf8')).digest('hex')), r.hashes);
  });
  check(`${name}: links and search`, () => {
    assert.deepStrictEqual(b.toc.map((e) => { const x = idx.resolve(e.href); return x ? `${x[0]}:${x[1]}` : ''; }), r.resolved);
    assert.deepStrictEqual(idx.search('istanbul', 20).map((h) => `${h.chapter}:${h.start}:${h.end}`), r.search);
  });
}

// page and style sheet equality with the browser fixture the Kotlin engine wrote
const web = path.join(root, 'engine/build/web');
if (fs.existsSync(path.join(web, 'fixture.json'))) {
  const fx = JSON.parse(fs.readFileSync(path.join(web, 'fixture.json'), 'utf8'));
  const b = E.openReflow(path.join(root, 'samples/test-epub3.epub'), 'EPUB');
  const S = E.Settings, s = S.defaultReader();
  const fonts = ['Literata', 'Lora'].map((n) => ({ name: n, files: { 'false,false': `/_fonts/${n}-r.ttf`, 'true,false': `/_fonts/${n}-b.ttf`, 'false,true': `/_fonts/${n}-i.ttf`, 'true,true': `/_fonts/${n}-bi.ttf` } }));
  check('css: base', () => assert.strictEqual(E.Css.user(s, { map: {} }), fx.base));
  check('css: every text style type', () => {
    const sample = { fontFamily: 'monospace', size: 170, italic: true, bold: true, color: '#ff00ff', background: '#00ff00', align: 'RIGHT', margin: 2, padding: 1, lineSpacing: 2.5 };
    for (const t of S.STYLE_TYPES) assert.strictEqual(E.Css.user(s, S.withStyle({ map: {} }, t.name, sample)), fx.types[t.token], t.name);
  });
  check('css: variants', () => {
    const V = (o) => Object.assign({}, s, o);
    const eq = (k, v) => assert.strictEqual(E.Css.user(v, { map: {} }), fx.variants[k], k);
    eq('margins', V({ marginLeft: 50, marginRight: 10, marginTop: 70, marginBottom: 40 }));
    eq('typo', V({ fontFamily: 'Lora', fontSize: 26, lineSpacing: 2, paragraphSpacing: 1.5, firstLineIndent: 3, align: 'RIGHT', fontVariant: 'BOLD_ITALIC', hyphenation: false }));
    eq('center', V({ align: 'CENTER' })); eq('left', V({ align: 'LEFT' }));
    eq('sepia', V({ theme: 'SEPIA' })); eq('night', V({ theme: 'NIGHT' }));
    eq('colors', V({ theme: 'SOLID', palettes: { SOLID: { background: '#102030', text: '#eeeeee', link: '#ff8800', visited: '#00aaff', search: '#112233', selection: '#445566' } } }));
    eq('bookfirst', V({ userOverridesBook: false }));
  });
  check('html: processed chapters equal the Kotlin pages', () => {
    const opts = { userCss: E.Css.user(s, { map: {} }), fontCss: E.Css.fontFaces(fonts), hyphenate: true, language: 'tr' };
    b.chapters.forEach((c, i) => {
      const expected = fs.readFileSync(path.join(web, `c${i}.html`), 'utf8');
      const got = E.Html.process(b.read(c), true, c, opts);
      if (got !== expected) {
        let k = 0; while (k < got.length && got[k] === expected[k]) k++;
        assert.fail(`chapter ${i} differs at ${k}:\n  got:      ${JSON.stringify(got.slice(Math.max(0, k - 60), k + 80))}\n  expected: ${JSON.stringify(expected.slice(Math.max(0, k - 60), k + 80))}`);
      }
    });
  });
  check('text index equals fixture texts', () => {
    const idx = E.TextIndex.build(b);
    assert.deepStrictEqual(idx.texts, fx.texts);
  });
}
console.log(`\n${passed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);
