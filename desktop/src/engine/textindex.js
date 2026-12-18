'use strict';
// Port of TextIndex.kt. Offsets count the characters of the body's text nodes without soft hyphens,
// exactly like reader.js, so a position means the same thing on every device.
const D = require('./dom');
const Html = require('./html');

const SOFT = '­';

class TextIndex {
  constructor(texts, anchors, chapters) {
    this.texts = texts; this.anchors = anchors; this.chapters = chapters;
    this.starts = new Array(texts.length + 1).fill(0);
    texts.forEach((t, i) => { this.starts[i + 1] = this.starts[i] + Math.max(t.length, 1); });
  }
  get total() { return Math.max(this.starts[this.starts.length - 1], 1); }
  progress(chapter, offset) {
    const c = Math.min(Math.max(chapter, 0), this.texts.length - 1);
    return Math.min(1, Math.max(0, (this.starts[c] + offset) / this.total));
  }
  /** Chapter and offset at a fraction of the whole book. */
  locate(fraction) {
    const at = Math.min(Math.floor(Math.min(1, Math.max(0, fraction)) * this.total), this.total - 1);
    let c = 0;
    while (c < this.texts.length - 1 && this.starts[c + 1] <= at) c++;
    return [c, at - this.starts[c]];
  }
  /** Chapter index and offset of a "path#anchor" link, or null if it is not part of the book. */
  resolve(href) {
    const h = href.indexOf('#');
    const c = this.chapters.indexOf(h < 0 ? href : href.slice(0, h));
    if (c < 0) return null;
    const id = h < 0 ? '' : href.slice(h + 1);
    return [c, this.anchors[c].get(id) || 0];
  }
  search(query, limit = 500) {
    const q = fold(query.trim());
    if (!q) return [];
    const hits = [];
    this.texts.forEach((t, c) => {
      const f = fold(t);
      let i = f.indexOf(q);
      while (i >= 0 && hits.length < limit) {
        const e = i + q.length;
        hits.push({
          chapter: c, start: i, end: e,
          before: t.slice(Math.max(i - 40, 0), i).replace(/\n/g, ' '), match: t.slice(i, e),
          after: t.slice(e, Math.min(e + 60, t.length)).replace(/\n/g, ' '),
        });
        i = f.indexOf(q, e);
      }
    });
    return hits;
  }
}

/** Length preserving lower case that treats I, İ, ı and i alike. */
function fold(s) {
  let out = '';
  for (let k = 0; k < s.length; k++) {
    const c = s[k];
    if (c === 'I' || c === 'İ' || c === 'ı') out += 'i';
    else if (c === '\n' || c === '\t' || c === ' ') out += ' ';
    else { const l = c.toLowerCase(); out += l.length === 1 ? l : c; }
  }
  return out;
}

function build(book) {
  const texts = [], anchors = [];
  for (const path of book.chapters) {
    let sb = '';
    const ids = new Map();
    const bytes = book.read(path);
    if (bytes) {
      const walk = (n) => {
        if (n.type === 'text') {
          for (const c of n.data) if (c !== SOFT && c !== '\r') sb += c;
        } else if (D.isElement(n)) {
          const name = D.local(n);
          if (name === 'script' || name === 'style') return;
          const id = D.attr(n, 'id') || (name === 'a' ? D.attr(n, 'name') : '');
          if (id && !ids.has(id)) ids.set(id, sb.length);
          (n.children || []).forEach(walk);
        }
      };
      (Html.body(bytes, book.xhtml, path).children || []).forEach(walk);
    }
    texts.push(sb);
    anchors.push(ids);
  }
  return new TextIndex(texts, anchors, book.chapters);
}

module.exports = { TextIndex, build, fold };
