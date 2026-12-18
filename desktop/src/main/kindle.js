'use strict';
// Kindle "My Clippings.txt" import: parses the file, matches the books by title and puts the
// highlights (and the notes attached to them) onto the same sentences of the book in the library.
const fs = require('fs');
const E = require('../engine');
const { fold } = require('../engine/textindex');

const MONTHS = {
  january: 0, jan: 0, ocak: 0, february: 1, feb: 1, subat: 1, 'şubat': 1, march: 2, mar: 2, mart: 2, april: 3, apr: 3, nisan: 3,
  may: 4, mayis: 4, 'mayıs': 4, june: 5, jun: 5, haziran: 5, july: 6, jul: 6, temmuz: 6, august: 7, aug: 7, 'ağustos': 7, agustos: 7,
  september: 8, sep: 8, sept: 8, 'eylül': 8, eylul: 8, october: 9, oct: 9, ekim: 9, november: 10, nov: 10, 'kasım': 10, kasim: 10,
  december: 11, dec: 11, aralik: 11, 'aralık': 11,
};
const HIGHLIGHT_COLOR = '#FFD54F';

function parseDate(s) {
  if (!s) return null;
  const t = /(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(AM|PM)?/i.exec(s);
  const y = /\b(\d{4})\b/.exec(s);
  if (!y) return null;
  let mon = -1;
  for (const w of s.toLowerCase().replace(/[.,]/g, ' ').split(/\s+/)) if (w in MONTHS) { mon = MONTHS[w]; break; }
  if (mon < 0) return null;
  const rest = s.replace(t ? t[0] : '', ' ').replace(y[0], ' ');
  const d = /\b(\d{1,2})\b/.exec(rest);
  if (!d) return null;
  let hh = t ? +t[1] : 0;
  if (t && t[4]) { const pm = /pm/i.test(t[4]); if (pm && hh < 12) hh += 12; if (!pm && hh === 12) hh = 0; }
  const ms = new Date(+y[1], mon, +d[1], hh, t ? +t[2] : 0, t && t[3] ? +t[3] : 0).getTime();
  return Number.isFinite(ms) ? ms : null;
}

/** Splits My Clippings.txt into entries: {title, author, kind, page, from, to, date, text}. */
function parseClippings(raw) {
  const out = [];
  const text = String(raw).replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n');
  for (const block of text.split(/\n={5,}\s*(?:\n|$)/)) {
    const lines = block.split('\n');
    while (lines.length && !lines[0].trim()) lines.shift();
    if (lines.length < 2) continue;
    const head = lines[0].replace(/^\uFEFF/, '').trim();
    const meta = lines[1].trim();
    if (!/^[-–—]/.test(meta)) continue;
    let title = head, author = '';
    const m = /^(.*)\s\(([^()]*)\)$/.exec(head);
    if (m && m[1].trim()) { title = m[1].trim(); author = m[2].trim(); }
    const loc = /(?:location|konum)\s*(\d+)(?:\s*[-–]\s*(\d+))?/i.exec(meta);
    const page = /(?:page|sayfa)\s*(\d+)/i.exec(meta) || /(\d+)\.?\s*sayfa/i.exec(meta);
    const kind = /bookmark|yer\s*im|yer\s*işaret/i.test(meta) ? 'bookmark' : /highlight|vurgu/i.test(meta) ? 'highlight' : /note|\bnot\b|notun/i.test(meta) ? 'note' : null;
    if (!kind) continue;
    const added = /(?:added on|eklenme tarihi:?|eklendi:?)\s*(.*)$/i.exec(meta);
    const body = lines.slice(2).join('\n').trim();
    const from = loc ? +loc[1] : 0;
    out.push({ title, author, kind, page: page ? +(page[1] || page[2]) : 0, from, to: loc && loc[2] ? +loc[2] : from, date: parseDate(added ? added[1] : ''), text: body });
  }
  return out;
}

const norm = (s) => fold(String(s)).replace(/[^\p{L}\p{N}]+/gu, ' ').trim();

/** The library book a Kindle title belongs to, or null (also null when it is ambiguous). */
function matchBook(books, entry) {
  const t = norm(entry.title);
  if (!t) return null;
  let c = books.filter((b) => norm(b.title) === t);
  if (!c.length) c = books.filter((b) => { const n = norm(b.title); return n.length >= 6 && t.length >= 6 && (n.startsWith(t) || t.startsWith(n) || n.includes(t) || t.includes(n)); });
  if (c.length > 1 && entry.author) {
    const a = norm(entry.author).split(' ').filter((w) => w.length > 2);
    const byAuthor = c.filter((b) => { const n = norm(b.author || ''); return a.length > 0 && a.some((w) => n.includes(w)); });
    if (byAuthor.length) c = byAuthor;
  }
  if (c.length > 1) { const exact = c.filter((b) => norm(b.title) === t); if (exact.length === 1) c = exact; }
  return c.length === 1 ? c[0] : null;
}

const SUBST = { '’': "'", '‘': "'", '‚': "'", '“': '"', '”': '"', '„': '"', '«': '"', '»': '"', '–': '-', '—': '-', '‑': '-', '\u00a0': ' ' };
/** Folded copy of a text with whitespace runs collapsed, plus the original offset of every character. */
function compact(t) {
  let s = '';
  const map = [];
  let space = true;
  for (let i = 0; i < t.length; i++) {
    let c = t[i];
    if (SUBST[c]) c = SUBST[c];
    if (/\s/.test(c)) { if (!space) { s += ' '; map.push(i); space = true; } continue; }
    space = false;
    s += fold(c);
    map.push(i);
  }
  return { s, map };
}
const clean = (x) => { const c = compact(x); return c.s.trim(); };

function findAll(hay, q, limit = 50) {
  const r = [];
  let i = hay.indexOf(q);
  while (i >= 0 && r.length < limit) { r.push(i); i = hay.indexOf(q, i + 1); }
  return r;
}

/** Locates a clipping in the compacted chapters. Returns [{chapter, start, end}] candidates. */
function locate(chapters, q) {
  const hits = [];
  chapters.forEach((ch, c) => {
    for (const i of findAll(ch.s, q)) hits.push({ chapter: c, a: i, b: i + q.length });
  });
  if (hits.length || q.length < 90) return hits;
  // long clippings often differ in a few characters in the middle: anchor on both ends
  const head = q.slice(0, 45), tail = q.slice(-45);
  chapters.forEach((ch, c) => {
    for (const i of findAll(ch.s, head)) {
      const j = ch.s.indexOf(tail, i + head.length);
      if (j >= 0 && j + tail.length - i <= q.length * 1.5 + 80) hits.push({ chapter: c, a: i, b: j + tail.length });
    }
  });
  return hits;
}

/** Imports the clippings of the file into the library; returns a report for the UI. */
function importClippings(lib, file) {
  const entries = parseClippings(fs.readFileSync(file, 'utf8'));
  const report = { entries: entries.length, books: [], missing: [], added: 0, existing: 0, unplaced: 0 };
  const groups = new Map();
  for (const e of entries) {
    if (e.kind === 'bookmark') continue;
    const k = norm(e.title) + '|' + norm(e.author);
    if (!groups.has(k)) groups.set(k, []);
    groups.get(k).push(e);
  }
  for (const list of groups.values()) {
    const first = list[0];
    const book = matchBook(lib.state.books, first);
    if (!book) { report.missing.push(first.title + (first.author ? ` (${first.author})` : '')); continue; }
    const row = { title: book.title, added: 0, existing: 0, unplaced: [] };
    report.books.push(row);
    if (book.fileType === 'PDF') { row.unsupported = true; row.unplaced = list.filter((x) => x.kind === 'highlight').map((x) => x.text); report.unplaced += row.unplaced.length; continue; }
    let opened;
    try { opened = E.openReflow(lib.bookFile(book), book.fileType); } catch (err) { row.error = err.message; continue; }
    try {
      const index = E.TextIndex.build(opened);
      const chapters = index.texts.map(compact);
      // later clippings of the same start location replace earlier ones (Kindle logs every edit)
      const hl = [];
      for (const e of list) if (e.kind === 'highlight' && e.text) {
        const i = hl.findIndex((x) => x.from === e.from);
        if (i >= 0) hl[i] = Object.assign({}, e, { note: hl[i].note }); else hl.push(Object.assign({}, e, { note: '' }));
      }
      for (const n of list.filter((x) => x.kind === 'note')) {
        const t = hl.find((x) => n.from >= x.from && n.from <= Math.max(x.to, x.from) + 1);
        if (t && n.text) t.note = t.note ? t.note + '\n' + n.text : n.text;
        else if (n.text) { row.unplaced.push(n.text); }
      }
      const placed = [];
      const used = new Set();
      for (const e of hl.sort((x, y) => x.from - y.from)) {
        const q = clean(e.text);
        if (!q) continue;
        let hits = locate(chapters, q);
        if (!hits.length) { row.unplaced.push(e.text); continue; }
        if (hits.length > 1) {
          const free = hits.filter((x) => !used.has(x.chapter + ':' + x.a));
          if (free.length) hits = free;
          const est = Math.min(1, (e.from * 128) / index.total);
          const prog = (h) => index.progress(h.chapter, chapters[h.chapter].map[h.a]);
          hits = hits.slice().sort((x, y) => Math.abs(prog(x) - est) - Math.abs(prog(y) - est));
        }
        const h = hits[0];
        used.add(h.chapter + ':' + h.a);
        const ch = chapters[h.chapter];
        const start = ch.map[h.a], end = ch.map[Math.min(h.b, ch.map.length) - 1] + 1;
        placed.push({ chapter: h.chapter, start, end, e });
      }
      // overlapping ranges are the same passage selected twice: keep the longer one
      placed.sort((x, y) => x.chapter - y.chapter || x.start - y.start);
      const keep = [];
      for (const p of placed) {
        const last = keep[keep.length - 1];
        if (last && last.chapter === p.chapter && p.start < last.end) { if (p.end - p.start > last.end - last.start) keep[keep.length - 1] = Object.assign(p, { e: Object.assign(p.e, { note: [last.e.note, p.e.note].filter(Boolean).join('\n') }) }); else last.e.note = [last.e.note, p.e.note].filter(Boolean).join('\n'); }
        else keep.push(p);
      }
      const have = new Map(lib.state.highlights.filter((x) => x.bookId === book.id).map((x) => [x.location, x]));
      for (const p of keep) {
        const location = `${p.chapter}:${p.start}:${p.end}`;
        const old = have.get(location);
        if (old) { row.existing++; if (p.e.note && !old.note) lib.updateHighlight(old.id, { note: p.e.note }); continue; }
        const text = index.texts[p.chapter].slice(p.start, p.end).replace(/\s+/g, ' ').trim();
        const made = { bookId: book.id, selectedText: text, location, color: HIGHLIGHT_COLOR, note: p.e.note || '' };
        if (p.e.date) made.createdAt = p.e.date;
        lib.addHighlight(made);
        row.added++;
      }
    } finally { try { opened.close(); } catch (err) { /* ignore */ } }
    report.added += row.added; report.existing += row.existing; report.unplaced += row.unplaced.length;
  }
  return report;
}

/** The clippings file of a Kindle that is connected over USB (macOS mounts it under /Volumes). */
function findKindle() {
  for (const root of ['/Volumes']) {
    let names = [];
    try { names = fs.readdirSync(root); } catch (e) { continue; }
    for (const n of names) {
      const f = `${root}/${n}/documents/My Clippings.txt`;
      if (fs.existsSync(f)) return f;
    }
  }
  return null;
}

module.exports = { parseClippings, parseDate, matchBook, importClippings, findKindle, norm };
