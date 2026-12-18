'use strict';
const assert = require('assert');
const HT = require('../src/main/highlightstext');
let failed = 0, passed = 0;
const check = (n, f) => { try { f(); passed++; console.log('ok   ', n); } catch (e) { failed++; console.log('FAIL ', n, '\n      ', e.message); } };
const book = { title: 'Kum Saati', author: 'Ayşe Demir' };
const hl = [
  { color: '#64B5F6', selectedText: 'mavi  bir\ncümle', location: '2:50:70', note: '' },
  { color: '#FFD54F', selectedText: 'ikinci sarı', location: '1:900:920', note: 'satır 1\nsatır 2' },
  { color: '#FFD54F', selectedText: 'birinci sarı', location: '1:10:30', note: '' },
  { color: '#123456', selectedText: 'özel renk', location: '0:1:5', note: '' },
  { color: '#F48FB1', selectedText: 'pdf cümle', location: '4:0:9@0.1,0.1,0.5,0.2', note: 'pdf notu' },
];
const t = HT.build(book, hl, new Date(2026, 11, 17).getTime());
check('header and totals', () => { assert.ok(t.startsWith('VURGULAR VE NOTLAR\nKitap: Kum Saati\nYazar: Ayşe Demir\nTarih: 17 Aralık 2026\nToplam: 5 vurgu, 2 not')); });
check('groups by colour in fixed order', () => { const i = ['Sarı (2)', 'Mavi (1)', 'Pembe (1)', 'Diğer renkler (1)'].map((x) => t.indexOf(x)); assert.ok(i.every((x) => x > 0) && i.join() === i.slice().sort((a, b) => a - b).join(), i.join()); assert.ok(t.indexOf('Yeşil') < 0); });
check('sorted by position inside a colour', () => { assert.ok(t.indexOf('birinci sarı') < t.indexOf('ikinci sarı')); });
check('notes follow their highlight, multi-line indented', () => { assert.ok(t.includes('2. “ikinci sarı”\n   Not: satır 1\n        satır 2')); });
check('whitespace collapsed, pdf page shown', () => { assert.ok(t.includes('“mavi bir cümle”')); assert.ok(t.includes('“pdf cümle”\n   Sayfa 5\n   Not: pdf notu')); });
check('empty list and file name', () => { assert.ok(HT.build(book, []).includes('Henüz vurgu yok.')); assert.strictEqual(HT.fileName({ title: 'A/B: "x"?' }), 'AB x - vurgular ve notlar.txt'); });
console.log(`\n${passed} passed, ${failed} failed`); process.exit(failed ? 1 : 0);
