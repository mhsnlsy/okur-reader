'use strict';
// Port of Footnotes.kt. The rule of the reader: a tapped note reference shows the note on the same page; only when the link is not
// a note does the book move. Books mark notes in many ways (EPUB 3 semantics, Word exports, Calibre, MOBI), so the reference
// (`hint`, measured by reader.js) and the text it points to are both looked at.
const D = require('./dom');
const Html = require('./html');
const { resolve } = require('./paths');

const BLOCK = new Set(['p', 'div', 'li', 'dd', 'dt', 'td', 'th', 'tr', 'aside', 'section', 'article', 'blockquote', 'pre', 'figure', 'table', 'ul', 'ol', 'dl', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'hr', 'body']);
const MARK = /^(?:(?:dipnot|not|note|dn|fn|n)\.?\s*)?[[({]?\s*(\d{1,4}|[ivxlcdm]{1,7}|[a-z]|[*∗†‡§¶#]{1,4})\s*[\])}]?[.,:)]?$/i;
const START = /^[[({]?\s*(\d{1,4}|[*∗†‡§¶]{1,4})\s*(?:[\])}.:,)]|\s|$)/;
const ARROWS = '[\\s\\u21A9\\u21B5\\u21D1\\u2191\\u2190\\u2934\\u23CE\\uFE0E\\uFE0F]+';
const SINGLE = new Set(['footnote', 'endnote', 'rearnote', 'fn', 'note', 'dipnot']);
const LIMIT = 4000;

const norm = (s) => String(s || '').normalize('NFKC').replace(/[\u00AD\u200B\u2060\uFEFF]/g, '').replace(/\s+/g, ' ').trim();
const markOf = (s) => { const m = MARK.exec(norm(s)); return m ? m[1].toLowerCase() : ''; };
const isBlock = (n) => D.isElement(n) && BLOCK.has(D.local(n));
const heading = (n) => /^h[1-6]$/.test(D.local(n));

/** Text with one line per block. */
function lines(n) {
  let out = '';
  (function walk(x) {
    if (x.type === 'text') { out += x.data.replace(/\s+/g, ' '); return; }
    const name = D.isElement(x) ? D.local(x) : '';
    if (name === 'script' || name === 'style') return;
    if (name === 'br') { out += '\n'; return; }
    const b = BLOCK.has(name) && name !== 'td' && name !== 'th';
    if (b) out += '\n'; else if (name === 'td' || name === 'th') out += ' ';
    (x.children || []).forEach(walk);
    if (b) out += '\n';
  })(n);
  return tidy(out);
}
const tidy = (s) => s.replace(/[\u00AD\u200B\u2060\uFEFF\r]/g, '').split('\n').map((l) => l.replace(/\s+/g, ' ').trim()).filter(Boolean).join('\n');

/** Text of `root` in front of `el`. */
function before(root, el) {
  let s = '', hit = false;
  (function walk(x) { if (hit) return; if (x === el) { hit = true; return; } if (x.type === 'text') s += x.data; else (x.children || []).forEach(walk); })(root);
  return norm(s);
}
/** The first line of text from `el` on, for anchors that stand between the paragraphs. */
function gather(body, el) {
  let s = '', on = false, done = false;
  (function walk(x) {
    if (done) return;
    if (x === el) on = true;
    if (x.type === 'text') { if (on) s += x.data; return; }
    const edge = isBlock(x) || (D.isElement(x) && D.local(x) === 'br');
    if (edge && on && norm(s) && !markOf(s)) { done = true; return; }
    (x.children || []).forEach(walk);
    if (edge && on && norm(s) && !markOf(s)) done = true;
  })(body);
  return tidy(s.replace(/\s+/g, ' '));
}
const words = (el) => (D.attr(el, 'class') + ' ' + D.attr(el, 'epub:type') + ' ' + D.attr(el, 'role')).toLowerCase().split(/\s+/).map((w) => w.slice(w.indexOf(':') + 1).replace(/^doc-/, ''));
const single = (el) => words(el).some((w) => SINGLE.has(w));
const tokened = (el) => (' ' + D.attr(el, 'data-mr') + ' ').includes(' footnote ');
const next = (el) => { const l = D.children(el.parent || { children: [] }); return l[l.indexOf(el) + 1] || null; };
function noteStart(el) {
  if (START.test(norm(D.textOf(el)))) return true;
  const a = D.allElements(el).find((e) => D.local(e) === 'a' && D.attr(e, 'href'));
  return !!a && !before(el, a);
}

/** hint: {ref, sup, label, leading, inNote}. Returns the text of the note, or null if the link should be followed. */
function find(book, from, href, hint = {}) {
  const target = resolve(from, href), h = target.indexOf('#');
  if (h < 0) return null;
  const file = target.slice(0, h), id = target.slice(h + 1), label = markOf(hint.label), ref = !!hint.ref;
  const bytes = id && book.read(file);
  if (!bytes) return null;
  const body = Html.body(bytes, book.xhtml, file), all = D.allElements(body);
  const el = all.find((e) => D.attr(e, 'id') === id) || all.find((e) => D.attr(e, 'name') === id);
  if (!el || el === body) return null;

  let block = isBlock(el) ? el : D.parents(el).find((p) => isBlock(p) && p !== body) || null;
  if (block && block !== el && D.allElements(block).some((e) => e !== block && isBlock(e))) block = null;   // a wrapper around many paragraphs
  if (block && /^t[dh]$/.test(D.local(block))) block = D.parents(block).find((p) => D.local(p) === 'tr') || block;
  // a note's anchor stands at its beginning; text in front of it means that this is the way back into the text
  if (!ref && block && block !== el && before(block, el)) return null;

  const chain = [el, ...D.parents(el)], semantic = single(el) || (!!block && single(block));
  const token = chain.some(tokened);
  let text = block ? lines(block) : gather(body, el);
  if (block && D.local(block) === 'dt') for (let n = next(block); n && D.local(n) === 'dd'; n = next(n)) text += '\n' + lines(n);
  if (block && (!text || markOf(text))) { const n = next(block); if (n && !heading(n)) text = (text + ' ' + lines(n)).trim(); else if (!ref) return null; }
  else if (block && !ref && heading(block)) return null;
  else if (block && ['p', 'div'].includes(D.local(block)) && block.parent) {
    // further paragraphs of the same note, if it is certain where the next note begins
    const more = [];
    let n = next(block);
    for (; n && more.length < 6 && ['p', 'div', 'blockquote'].includes(D.local(n)) && !noteStart(n); n = next(n)) more.push(lines(n));
    if (n && more.length && more.length < 6 && noteStart(n) && noteStart(block)) text += '\n' + more.filter(Boolean).join('\n');
  }
  if (!text) return null;

  if (!ref) {
    if (text.length > LIMIT) return null;
    if (hint.leading && (!token || hint.inNote)) return null;   // contents, indexes and the numbers in front of the notes
    if (label) {
      const back = !!block && D.allElements(block).some((a) => { const u = D.local(a) === 'a' && D.attr(a, 'href'); return u && resolve(file, u).split('#')[0] === from && !before(block, a); });
      const m = START.exec(norm(text));
      if (!(hint.sup || semantic || token || back || (m && m[1].toLowerCase() === label))) return null;
    } else if (!semantic || hint.inNote) return null;
  }
  // the number and the arrow back are for the page, not for the pop-up
  text = text.replace(new RegExp('^' + ARROWS + '|' + ARROWS + '$', 'g'), '');
  const first = /^[[({]?\s*([\p{L}\p{N}*∗†‡§¶#]{1,7})\s*[\])}]?[.:)]?\s*/u.exec(text);
  if (first && label && markOf(first[1]) === label && first[0].length < text.length && (/[^\p{L}\p{N}]$/u.test(first[0]))) text = text.slice(first[0].length);
  text = text.replace(new RegExp('^' + ARROWS), '');
  return text ? text.slice(0, 12000) : null;
}

module.exports = { find };
