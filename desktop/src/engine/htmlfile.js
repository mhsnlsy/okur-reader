'use strict';
// Stand-alone HTML / HTM files. The page is kept as written (the reader sanitizes it); we only fix the encoding,
// pick up title/author from <head> and give headings ids so that a table of contents can point at them. Port of HtmlFileBook.kt.
const { T } = require('./lang');
const fs = require('fs');
const D = require('./dom');
const { SynthBook, emptyMeta, readLimited } = require('./synth');
const { BadBookError, mimeOf } = require('./paths');
const { decodeText } = require('./txt');

function charsetOf(buf) {
  const head = buf.toString('latin1', 0, Math.min(buf.length, 4096));
  const m = /<meta[^>]+charset\s*=\s*["']?\s*([\w-]+)/i.exec(head) || /^\s*<\?xml[^>]*encoding\s*=\s*["']([\w-]+)/i.exec(head);
  return m ? m[1].toLowerCase() : null;
}

function decodeHtml(buf) {
  if (buf.length >= 2 && (buf[0] === 0xFF || buf[0] === 0xFE || buf[0] === 0xEF)) return decodeText(buf);
  const cs = charsetOf(buf);
  if (cs && !/^utf-?8$/.test(cs)) {
    try { return new TextDecoder(cs).decode(buf); } catch (e) { /* unknown label */ }
  }
  return decodeText(buf);
}

function metaOf(root, all) {
  const meta = emptyMeta('HTML');
  const by = (name) => all.filter((e) => D.local(e) === 'meta' && (D.attr(e, 'name').toLowerCase() === name || D.attr(e, 'property').toLowerCase() === name));
  const title = all.find((e) => D.local(e) === 'title');
  meta.title = title ? D.text(title) : '';
  const get = (...names) => { for (const n of names) { const m = by(n)[0]; if (m && D.attr(m, 'content').trim()) return D.attr(m, 'content').trim(); } return ''; };
  meta.author = get('author', 'dc.creator', 'article:author');
  meta.description = get('description', 'og:description', 'dc.description');
  meta.publisher = get('publisher', 'dc.publisher');
  meta.date = get('date', 'dc.date', 'article:published_time');
  const html = all.find((e) => D.local(e) === 'html');
  meta.language = (html && (D.attr(html, 'lang') || D.attr(html, 'xml:lang'))) || get('language', 'dc.language');
  return meta;
}

function fromBuffer(buf) {
  const str = decodeHtml(buf);
  if (!/<\s*(html|body|p|div|h[1-6]|br|table|ul|ol|span|a|pre|center|font)\b/i.test(str)) throw new BadBookError(T('HTML içeriği bulunamadı', 'No HTML content found', 'No se encontró contenido HTML'));
  const $ = D.parseHtml(str);
  const root = $.root()[0];
  const all = D.allElements(root);
  const meta = metaOf(root, all);
  const body = all.find((e) => D.local(e) === 'body');
  if (!body || !D.text(body)) {
    const hasImg = body && D.allElements(body).some((e) => D.local(e) === 'img');
    if (!hasImg) throw new BadBookError(T('HTML belgesinde okunabilir metin yok', 'No readable text in the HTML document', 'El documento HTML no contiene texto legible'));
  }
  // ids for the headings; existing ids are kept
  const used = new Set(all.map((e) => D.attr(e, 'id')).filter(Boolean));
  let seq = 0;
  const toc = [];
  for (const e of D.allElements(body)) {
    const n = /^h([1-6])$/.exec(D.local(e));
    if (!n) continue;
    const text = D.text(e);
    if (!text) continue;
    let id = D.attr(e, 'id');
    if (!id) { do { id = `okur-h${++seq}`; } while (used.has(id)); used.add(id); e.attribs = e.attribs || {}; e.attribs.id = id; }
    toc.push({ title: text.slice(0, 160), id, level: Number(n[1]) });
  }
  // the first heading may be the title of the document
  if (!meta.title && toc.length) meta.title = toc[0].title;
  const html = $.html();
  const book = new SynthBook('HTML', meta, [], null, null);
  book.files.set('ch0001.html', Buffer.from(html, 'utf8'));
  book.chapters = ['ch0001.html'];
  book.xhtml = false;
  book.mime = (p) => (p.endsWith('.html') ? 'text/html' : mimeOf(p));
  const base = Math.min(...toc.map((t) => t.level), 6);
  let prev = -1;
  book.toc = toc.length ? toc.map((t) => { const d = Math.max(0, Math.min(t.level - base, prev + 1)); prev = d; return { title: t.title, href: `ch0001.html#${t.id}`, depth: d }; })
    : [{ title: meta.title || 'Belge', href: 'ch0001.html', depth: 0 }];
  return book;
}

function open(file) {
  let buf;
  try { buf = readLimited(fs, file); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T('Dosya okunamadı', 'The file couldn\'t be read', 'No se pudo leer el archivo'), e); }
  try { return fromBuffer(buf); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T(`HTML okunamadı: ${e.message}`, `The HTML couldn't be read: ${e.message}`, `No se pudo leer el HTML: ${e.message}`), e); }
}

module.exports = { open, fromBuffer, decodeHtml };
