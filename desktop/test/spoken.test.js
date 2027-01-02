'use strict';
// Reading aloud: where sentences end, and that the two copies of reader.js carry the very same rules.
const fs = require('fs'), path = require('path'), assert = require('assert');
const root = path.join(__dirname, '..', '..'), { speechCuts, noteMark, startsWithMark, besideWord, namedNote } = require('../src/engine/spoken');
for (const [text, want] of JSON.parse(fs.readFileSync(path.join(root, 'samples/spoken.json'), 'utf8'))) assert.deepStrictEqual(speechCuts(text).map(([a, b]) => text.slice(a, b)), want);
const long = 'kelime '.repeat(300).trim(); assert.strictEqual(speechCuts(long).map(([a, b]) => long.slice(a, b)).join(' '), long); assert(speechCuts(long).every(([a, b]) => b - a <= 600));
assert.deepStrictEqual(['3', '[12]', '*', '²', 'Bölüm 3', '1923a', ''].map(noteMark), ['3', '12', '*', '2', '', '', '']);
assert(startsWithMark('[3] Kâmil', '3')); assert(!startsWithMark('35 Kâmil', '3'));
assert(besideWord('[5]', 'Cümle 4 ')); assert(besideWord('5', 'yazdı.')); assert(!besideWord('45', 'bkz. sayfa ')); assert(!besideWord('1', ' '));
assert(namedNote('', 'doc-footnote', '', '')); assert(namedNote('', '', '', 'ftn3')); assert(!namedNote('', '', 'not', 'bolum1'));
const part = (f) => { const s = fs.readFileSync(path.join(root, f), 'utf8').split('\n').map((l) => l.trim()); return s.slice(s.findIndex((l) => l.startsWith('// ---------- spoken text')), s.findIndex((l) => l.startsWith('// ---------- end of spoken text'))).join('\n'); };
const own = part('desktop/src/engine/spoken.js'); assert(own.length > 1000);
for (const f of ['app/src/main/assets/reader/reader.js', 'desktop/assets/reader/reader.js']) assert.strictEqual(part(f), own, f);
console.log('ok    spoken text');
