'use strict';
// The vocabulary notebook: words and short phrases the reader translated, kept in vocab.json and exported as CSV.
const { T } = require('../engine/lang');
const fs = require('fs');
const path = require('path');

const key = (w) => String(w).toLowerCase().replace(/\s+/g, ' ').trim();
/** A word or a short phrase (at most 40 characters, 4 words, with a letter in it). */
const qualifies = (t) => { const s = String(t || '').replace(/\s+/g, ' ').trim(); return s.length > 0 && s.length <= 40 && s.split(' ').length <= 4 && /\p{L}/u.test(s); };
const cell = (s) => '"' + String(s == null ? '' : s).replace(/"/g, '""') + '"';
const day = (t) => new Date(t).toLocaleDateString(T('tr-TR', 'en-US', 'es-ES'), { day: 'numeric', month: 'long', year: 'numeric' });

class Vocab {
  constructor(dir) { this.file = path.join(dir, 'vocab.json'); this.items = []; this.next = 1; this.load(); }
  load() {
    try { const j = JSON.parse(fs.readFileSync(this.file, 'utf8')); this.items = Array.isArray(j.items) ? j.items : []; this.next = j.next || this.items.reduce((m, x) => Math.max(m, x.id), 0) + 1; } catch (e) { this.items = []; }
  }
  save() { fs.mkdirSync(path.dirname(this.file), { recursive: true }); fs.writeFileSync(this.file, JSON.stringify({ next: this.next, items: this.items })); }
  list() { return this.items.slice().sort((a, b) => b.lastAt - a.lastAt); }
  /** Adds a word, or counts one more look-up of a word already there (the meaning the reader edited is kept). */
  add(word, meaning, book, now = Date.now()) {
    if (!qualifies(word)) return null;
    const w = String(word).replace(/\s+/g, ' ').trim(), k = key(w);
    const old = this.items.find((x) => x.wordKey === k);
    if (old) { old.count += 1; old.lastAt = now; if (!old.meaning && meaning) old.meaning = meaning; if (book && !old.bookTitle) { old.bookTitle = book.title; old.bookId = book.id; } this.save(); return old; }
    const e = { id: this.next++, word: w, wordKey: k, meaning: meaning || '', bookId: book ? book.id : '', bookTitle: book ? book.title : '', createdAt: now, lastAt: now, count: 1 };
    this.items.push(e); this.save(); return e;
  }
  edit(id, meaning) { const e = this.items.find((x) => x.id === id); if (e) { e.meaning = String(meaning || '').trim(); this.save(); } }
  remove(id) { this.items = this.items.filter((x) => x.id !== id); this.save(); }
  clear() { this.items = []; this.save(); }
  /** UTF-8 with a byte-order mark, all cells quoted, CRLF: the same file the phone writes. */
  csv() {
    const rows = this.items.slice().sort((a, b) => a.createdAt - b.createdAt).map((e) => [e.word, e.meaning, e.bookTitle, day(e.createdAt), String(e.count)].map(cell).join(','));
    return '\uFEFF' + [T('Kelime,Anlam,Kitap,Tarih,Kaç kez', 'Word,Meaning,Book,Date,Times', 'Palabra,Significado,Libro,Fecha,Veces'), ...rows].join('\r\n') + '\r\n';
  }
}
module.exports = { Vocab, qualifies };
