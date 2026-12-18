'use strict';
// Port of HtmlProcessor.kt: turns a book chapter into the page the reader displays.
const D = require('./dom');
const { resolve } = require('./paths');
const Hyphenator = require('./hyphenator');
const { TOKEN } = require('./settings');

function decodeBytes(bytes) {
  let b = bytes;
  if (b.length >= 3 && b[0] === 0xEF && b[1] === 0xBB && b[2] === 0xBF) b = b.subarray(3);
  return Buffer.from(b).toString('utf8');
}

function parse(bytes, xhtml) {
  const str = decodeBytes(bytes);
  if (xhtml) {
    const $ = D.parseXml(str);
    if (D.allElements($.root()[0]).some((e) => D.local(e) === 'body')) return $;
  }
  return D.parseHtml(str);
}

function rootOf($) { return $.root()[0]; }
function bodyOf($) {
  const all = D.allElements(rootOf($));
  return all.find((e) => D.local(e) === 'body') || null;
}

/** The classified body of a chapter, shared by display, search and position calculations. */
function body(bytes, xhtml, path, visited = new Set()) {
  const $ = parse(bytes, xhtml);
  const b = bodyOf($) || { type: 'tag', name: 'body', attribs: {}, children: [], parent: null };
  sanitize(b);
  classify(b, path, visited);
  return b;
}

const VOID = new Set(['area', 'br', 'col', 'embed', 'hr', 'img', 'input', 'meta', 'source', 'track', 'wbr', 'link']);
const escapeText = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/ /g, '&nbsp;');
const escape = (s) => escapeText(s).replace(/"/g, '&quot;');

/** HTML serialisation that is safe for trees built by the XML parser. */
function serialize(n, out) {
  if (n.type === 'text') { out.push(escapeText(n.data)); return; }
  if (n.type === 'cdata') { (n.children || []).forEach((c) => c.type === 'text' && out.push(escapeText(c.data))); return; }
  if (!D.isElement(n)) return;
  let name = n.name;
  if (/^(svg|xhtml|html):/.test(name)) name = name.slice(name.indexOf(':') + 1);
  out.push('<', name);
  for (const [k, v] of Object.entries(n.attribs || {})) out.push(' ', k, '="', escape(v), '"');
  out.push('>');
  if (!VOID.has(name.toLowerCase())) {
    (n.children || []).forEach((c) => serialize(c, out));
    out.push('</', name, '>');
  }
}

function remove(el) {
  const p = el.parent;
  if (!p) return;
  const i = p.children.indexOf(el);
  if (i >= 0) p.children.splice(i, 1);
  el.parent = null;
}

/** Book scripts and active content never run inside the reader. */
function sanitize(bodyEl) {
  for (const el of D.allElements(bodyEl)) {
    const tag = D.local(el);
    if (el !== bodyEl && ['script', 'iframe', 'object', 'embed', 'form', 'base', 'meta'].includes(tag)) { remove(el); continue; }
    for (const k of Object.keys(el.attribs || {})) if (k.toLowerCase().startsWith('on')) delete el.attribs[k];
    for (const k of ['href', 'src', 'xlink:href']) if (D.attr(el, k).trim().toLowerCase().startsWith('javascript:')) delete el.attribs[k];
  }
}

const BLOCK = new Set(['p', 'div', 'ul', 'ol', 'li', 'table', 'blockquote', 'section', 'article', 'aside', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'pre', 'dl', 'figure', 'header', 'footer', 'nav', 'hr']);
const SPECIAL = new Set(['EPIGRAPH', 'STANZA', 'VERSE', 'FOOTNOTE', 'ANNOTATION', 'CITE', 'AUTHOR', 'DATE', 'SUBTITLE', 'TITLE']);

function words(el) {
  return (D.attr(el, 'class') + ' ' + D.attr(el, 'epub:type') + ' ' + D.attr(el, 'role')).toLowerCase().split(/\s+/).filter((x) => x);
}

function isHeading(tag) { return tag.length === 2 && tag[0] === 'h' && tag[1] >= '1' && tag[1] <= '6'; }

function isFirstHeadingOfSection(h, bodyEl) {
  const container = D.parents(h).find((p) => p === bodyEl || D.local(p) === 'section' || D.local(p) === 'body') || bodyEl;
  const first = D.allElements(container).find((e) => isHeading(D.local(e)));
  return first === h;
}

function classify(bodyEl, path, visited) {
  const tokens = new Map();
  const elements = D.allElements(bodyEl);
  const poems = new Set();
  const EXT = /^[a-zA-Z][a-zA-Z0-9+.-]*:/;

  for (const el of elements) {
    const t = new Set();
    const tag = D.local(el);
    const w = words(el);
    const has = (...names) => w.some((word) => {
      let bare = word.includes(':') ? word.slice(word.indexOf(':') + 1) : word;
      if (bare.startsWith('doc-')) bare = bare.slice(4);
      return names.some((n) => bare === n || bare.startsWith(n + '-') || bare.startsWith(n + '_') || bare.endsWith('-' + n) || bare.endsWith('_' + n));
    });
    const isPoem = has('poem', 'poetry', 'siir');
    if (isPoem) poems.add(el);
    const inPoem = isPoem || D.parents(el).some((p) => poems.has(p));
    const heading = isHeading(tag);

    if (has('epigraph', 'epigraf')) t.add('EPIGRAPH');
    if (has('author', 'text-author', 'byline', 'yazar', 'attribution', 'signature')) t.add('AUTHOR');
    if (has('stanza', 'z3998:stanza') || (inPoem && !isPoem && tag === 'div')) t.add('STANZA');
    if (has('verse', 'line', 'z3998:verse', 'v') || (inPoem && !isPoem && tag === 'p')) t.add('VERSE');
    if (tag === 'cite' || tag === 'blockquote' || has('cite', 'citation', 'quote')) t.add('CITE');
    if (has('footnote', 'footnotes', 'endnote', 'endnotes', 'rearnote', 'fn', 'note', 'dipnot') && tag !== 'a') t.add('FOOTNOTE');
    if (has('annotation', 'abstract', 'annotationtext')) t.add('ANNOTATION');
    if (tag === 'time' || has('date', 'tarih', 'dateline')) t.add('DATE');
    if (has('subtitle', 'sub-title')) t.add('SUBTITLE');
    if (inPoem && !isPoem && (heading || has('title', 'poem-title'))) t.add('POEM_TITLE');
    else if (has('poem-title', 'poemtitle')) t.add('POEM_TITLE');
    else if (has('title', 'booktitle', 'fulltitle') && !has('subtitle', 'sub-title') && !has('section-title') && (heading || tag === 'p' || tag === 'div')) t.add('TITLE');
    if (has('section-title', 'sectiontitle', 'chapter-title', 'chaptertitle')) t.add('SECTION_TITLE');
    if (heading && !t.has('POEM_TITLE') && !t.has('TITLE') && !t.has('SUBTITLE') && isFirstHeadingOfSection(el, bodyEl)) t.add('SECTION_TITLE');
    if (heading) t.add('H' + tag[1]);
    switch (tag) {
      case 'i': t.add('ITALIC'); break;
      case 'em': t.add('EMPHASIS'); break;
      case 'b': t.add('BOLD'); break;
      case 'strong': t.add('STRONG'); break;
      case 'dfn': case 'dt': t.add('DEFINITION'); break;
      case 'dd': t.add('DEFINITION_DESC'); break;
      case 'pre': t.add('PRE'); break;
      case 'code': case 'kbd': case 'samp': case 'tt': t.add('CODE'); break;
      case 's': case 'strike': case 'del': t.add('STRIKE'); break;
      case 'sup': t.add('SUP'); break;
      case 'sub': t.add('SUB'); break;
      case 'img': case 'svg': t.add('IMAGE'); break;
      case 'p': t.add('XHTML_P'); break;
      default: break;
    }
    if (tag === 'a') {
      const href = D.attr(el, 'href') || D.attr(el, 'xlink:href');
      if (href) {
        if (EXT.test(href)) {
          t.add('LINK_EXTERNAL');
          if (visited.has(href)) el.attribs['data-mr-visited'] = '1';
        } else {
          t.add('LINK_INTERNAL');
          if (visited.has(resolve(path, href))) el.attribs['data-mr-visited'] = '1';
        }
      }
    }
    if (t.size) tokens.set(el, t);
  }

  for (const el of elements) {
    const tag = D.local(el);
    const textual = tag === 'p' || (tag === 'div' && (el.children || []).some((c) => c.type === 'text' && c.data.trim() !== '') &&
      !D.children(el).some((c) => BLOCK.has(D.local(c))));
    if (!textual) continue;
    const mine = tokens.get(el);
    if (el !== bodyEl && mine && [...mine].some((x) => SPECIAL.has(x) || x === 'POEM_TITLE' || x === 'SECTION_TITLE')) continue;
    if (D.parents(el).some((p) => { const tp = tokens.get(p); return tp && [...tp].some((x) => SPECIAL.has(x)); })) continue;
    if (!tokens.has(el)) tokens.set(el, new Set());
    tokens.get(el).add('REGULAR');
  }
  for (const [el, t] of tokens) el.attribs['data-mr'] = [...t].map((x) => TOKEN[x]).join(' ');
}

function looksTurkish(bodyEl) {
  const sample = D.text(bodyEl).slice(0, 2000);
  let n = 0;
  for (const c of sample) if ('ğışİĞŞ'.includes(c)) n++;
  return n > sample.length / 100;
}

const NO_HYPHEN = new Set(['pre', 'code', 'style', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'svg', 'a']);
function hyphenate(bodyEl) {
  (function walk(n) {
    if (n.type === 'text') { n.data = Hyphenator.text(n.data); }
    else if (D.isElement(n) && !NO_HYPHEN.has(D.local(n))) (n.children || []).slice().forEach(walk);
  })(bodyEl);
}

/**
 * o: {useBookCss, overrideBook, hyphenate, language, userCss, fontCss, visited:Set, assetBase, bridge}
 * Returns the page as a string.
 */
function process(bytes, xhtml, path, o) {
  o = Object.assign({ useBookCss: true, overrideBook: true, hyphenate: false, language: '', userCss: '', fontCss: '', visited: new Set(), assetBase: '/_reader/', bridge: false }, o);
  const $ = parse(bytes, xhtml);
  const all = D.allElements(rootOf($));
  const head = all.find((e) => D.local(e) === 'head') || null;
  const bodyEl = all.find((e) => D.local(e) === 'body') || { type: 'tag', name: 'body', attribs: {}, children: [] };
  const htmlEl = all.find((e) => D.local(e) === 'html') || null;
  const lang = (htmlEl && (D.attr(htmlEl, 'lang') || D.attr(htmlEl, 'xml:lang'))) || o.language;

  let bookCss = '';
  if (o.useBookCss && head) {
    for (const el of D.children(head)) {
      const tag = D.local(el);
      if (tag === 'link' && /stylesheet/i.test(D.attr(el, 'rel'))) bookCss += `<link rel="stylesheet" href="${escape(D.attr(el, 'href'))}">`;
      else if (tag === 'style') {
        const data = (el.children || []).map((c) => c.data || '').join('');
        bookCss += '<style>' + data.replace(/<\//g, '<\\/') + '</style>';
      }
    }
  }
  sanitize(bodyEl);
  if (!o.useBookCss) {
    for (const el of D.allElements(bodyEl)) {
      delete el.attribs.style;
      if (D.local(el) === 'style' || D.local(el) === 'link') remove(el);
    }
  }
  classify(bodyEl, path, o.visited);
  if (o.hyphenate && (/^tr/i.test(lang) || (lang === '' && looksTurkish(bodyEl)))) hyphenate(bodyEl);

  let bodyAttrs = '';
  for (const [k, v] of Object.entries(bodyEl.attribs || {})) {
    if (k === 'class' || k === 'dir' || k === 'data-mr' || (k === 'style' && o.useBookCss)) bodyAttrs += ` ${k}="${escape(v)}"`;
  }
  const inner = [];
  (bodyEl.children || []).forEach((n) => serialize(n, inner));

  const user = `<style id="mr-user">${o.userCss}</style>`;
  let out = `<!DOCTYPE html><html lang="${escape(lang)}"><head><meta charset="utf-8">`;
  out += '<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">';
  out += '<meta http-equiv="Content-Security-Policy" content="script-src \'self\'; object-src \'none\'; frame-src \'none\'">';
  out += `<link rel="stylesheet" href="${o.assetBase}reader.css">`;
  out += `<style id="mr-fonts">${o.fontCss}</style>`;
  out += o.overrideBook ? bookCss + user : user + bookCss;
  out += `</head><body${bodyAttrs}><div id="mr-view"><div id="mr-flow">`;
  out += inner.join('');
  out += '</div></div>';
  if (o.bridge) out += `<script src="${o.assetBase}bridge.js"></script>`;
  out += `<script src="${o.assetBase}reader.js"></script></body></html>`;
  return out;
}

module.exports = { parse, body, process };
