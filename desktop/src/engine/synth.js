'use strict';
// Shared pieces of the document converters (TXT, HTML, RTF, DOCX, DOC): a book object built in memory
// from generated XHTML chapters, plus small helpers. Port of SynthBook.kt.
const { T } = require('./lang');
const { mimeOf, BadBookError } = require('./paths');

const CHAPTER_TARGET = 60000; // characters of text per generated chapter when a file has no headings
const MAX_FILE = 150 * 1024 * 1024;

function esc(s) {
  return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}
/** Text without markup, for sizing chapters. */
function plain(html) { return html.replace(/<[^>]*>/g, '').replace(/&[a-z#0-9]+;/gi, ' '); }

function xhtmlPage(title, body, lang) {
  return '<?xml version="1.0" encoding="utf-8"?>\n<!DOCTYPE html>\n' +
    `<html xmlns="http://www.w3.org/1999/xhtml"${lang ? ` lang="${esc(lang)}" xml:lang="${esc(lang)}"` : ''}><head><meta charset="utf-8"/><title>${esc(title)}</title></head><body>${body}</body></html>`;
}

function emptyMeta(format) {
  return { title: '', author: '', language: '', publisher: '', description: '', date: '', identifier: '', subjects: [], rights: '', format };
}

class SynthBook {
  /**
   * parts: [{title, html, level}] one entry per chapter (level 0/1/2 only influences the TOC depth)
   * resources: Map path -> Buffer
   * headings: [{title, level, chapter, id}] extra TOC entries inside chapters
   */
  constructor(format, meta, parts, resources, headings) {
    this.xhtml = true;
    this.format = format;
    this.meta = meta;
    this.files = new Map();
    this.chapters = [];
    this.toc = [];
    this.coverPath = null;
    const lang = meta.language;
    parts.forEach((p, i) => {
      const path = `ch${String(i + 1).padStart(4, '0')}.xhtml`;
      this.files.set(path, Buffer.from(xhtmlPage(p.title || meta.title, p.html, lang), 'utf8'));
      this.chapters.push(path);
    });
    for (const [k, v] of resources || []) this.files.set(k, v);
    const entries = [];
    for (const h of headings || []) {
      const path = this.chapters[h.chapter];
      if (path) entries.push({ title: h.title, href: h.id ? `${path}#${h.id}` : path, depth: h.level });
    }
    if (!entries.length) {
      parts.forEach((p, i) => entries.push({ title: p.title || T(`Bölüm ${i + 1}`, `Chapter ${i + 1}`, `Capítulo ${i + 1}`), href: this.chapters[i], depth: 0 }));
    }
    // depth must start at 0 and never jump by more than one
    let prev = -1;
    for (const e of entries) { e.depth = Math.max(0, Math.min(e.depth, prev + 1)); prev = e.depth; }
    this.toc = entries;
  }
  read(path) { return this.files.get(path) || null; }
  mime(path) { return path.endsWith('.xhtml') ? 'text/html' : mimeOf(path); }
  close() { this.files.clear(); }
}

/**
 * Splits a flat list of blocks [{html, heading:{level,text}|null, size}] into chapters.
 * A chapter starts at every heading of level <= splitLevel; long runs without headings are cut near CHAPTER_TARGET.
 */
function assemble(format, meta, blocks, resources, opts = {}) {
  const splitLevel = opts.splitLevel || 1;
  const parts = [];
  const headings = [];
  let cur = null;
  const start = (title) => { cur = { title, html: '', size: 0, level: 0 }; parts.push(cur); };
  let idSeq = 0;
  for (const b of blocks) {
    const h = b.heading;
    if (h && h.level <= splitLevel && (!cur || cur.size > 0 || cur.html)) start(h.text);
    else if (!cur) start('');
    else if (!h && cur.size >= CHAPTER_TARGET && b.breakable !== false) start('');
    if (h) {
      const first = !cur.html;
      const id = `h${++idSeq}`;
      cur.html += b.html.replace(/^<(h[1-6])/, `<$1 id="${id}"`);
      headings.push({ title: h.text, level: first ? 0 : Math.min(h.level, 3) - 1, chapter: parts.length - 1, id: first || h.level <= splitLevel ? null : id });
      if (!cur.title) cur.title = h.text;
    } else cur.html += b.html;
    cur.size += b.size === undefined ? plain(b.html).length : b.size;
  }
  if (!parts.length) throw new BadBookError(T('Belgede okunabilir metin bulunamadı', 'No readable text in the document', 'El documento no contiene texto legible'));
  const total = parts.reduce((n, p) => n + p.size, 0);
  if (total === 0 && !(resources && resources.size)) throw new BadBookError(T('Belgede okunabilir metin bulunamadı', 'No readable text in the document', 'El documento no contiene texto legible'));
  // untitled chapters get a numbered title in the table of contents
  parts.forEach((p, i) => { if (!p.title) p.title = T(`Bölüm ${i + 1}`, `Chapter ${i + 1}`, `Capítulo ${i + 1}`); });
  // every chapter gets an entry that points at its start; headings inside a chapter follow it
  const toc = [];
  parts.forEach((p, i) => {
    const own = headings.filter((h) => h.chapter === i);
    if (!own.some((h) => h.id === null)) toc.push({ title: p.title, level: 0, chapter: i, id: null });
    own.forEach((h) => toc.push(h));
  });
  return new SynthBook(format, meta, parts, resources, toc);
}

function readLimited(fs, file) {
  const st = fs.statSync(file);
  if (st.size > MAX_FILE) throw new BadBookError(T('Dosya çok büyük', 'The file is too large', 'El archivo es demasiado grande'));
  return fs.readFileSync(file);
}

function fmtKey(f) { return (f.b ? 'b' : '') + (f.i ? 'i' : '') + (f.u ? 'u' : '') + (f.s ? 's' : '') + (f.sup ? '^' : '') + (f.sub ? 'v' : ''); }
function runHtml(r) {
  let t = esc(r.text);
  const k = r.key;
  if (k.includes('v')) t = `<sub>${t}</sub>`;
  if (k.includes('^')) t = `<sup>${t}</sup>`;
  if (k.includes('s')) t = `<s>${t}</s>`;
  if (k.includes('u')) t = `<u>${t}</u>`;
  if (k.includes('i')) t = `<i>${t}</i>`;
  if (k.includes('b')) t = `<b>${t}</b>`;
  return t;
}
function runsHtml(runs) {
  // merges neighbours that share formatting and link
  const out = [];
  for (const r of runs) {
    const last = out[out.length - 1];
    if (last && last.key === r.key && last.href === r.href && !r.br && !last.br && !r.raw && !last.raw) last.text += r.text;
    else out.push({ ...r });
  }
  let html = '';
  let i = 0;
  while (i < out.length) {
    const r = out[i];
    if (r.br) { html += '<br/>'; i++; continue; }
    if (r.raw) { html += r.raw; i++; continue; }
    if (r.href) {
      let inner = '';
      const href = r.href;
      while (i < out.length && out[i].href === href && !out[i].br && !out[i].raw) { inner += runHtml(out[i]); i++; }
      html += `<a href="${esc(href)}">${inner}</a>`;
    } else { html += runHtml(r); i++; }
  }
  return html;
}

module.exports = { runsHtml, fmtKey, SynthBook, assemble, esc, plain, xhtmlPage, emptyMeta, readLimited, CHAPTER_TARGET };
