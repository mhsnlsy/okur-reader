'use strict';
// Small DOM helpers over the nodes that cheerio (htmlparser2 / parse5) produces. They mirror the jsoup calls of the Kotlin engine.
const cheerio = require('cheerio');

const isElement = (n) => n && (n.type === 'tag' || n.type === 'script' || n.type === 'style');
const isText = (n) => n && n.type === 'text';
/** Tag name without XML namespace prefix, lower case. */
function local(el) { const n = el.name || ''; const i = n.indexOf(':'); return (i < 0 ? n : n.slice(i + 1)).toLowerCase(); }
function attr(el, name) { const v = el.attribs && el.attribs[name]; return v === undefined || v === null ? '' : v; }
function hasAttr(el, name) { return !!el.attribs && Object.prototype.hasOwnProperty.call(el.attribs, name); }
function children(el) { return (el.children || []).filter(isElement); }

/** The element and all descendants in document order (jsoup getAllElements). */
function allElements(root) {
  const out = [];
  (function walk(n) { if (isElement(n)) out.push(n); (n.children || []).forEach(walk); })(root);
  return out;
}
/** Ancestors, nearest first (jsoup parents()). */
function parents(el) { const out = []; for (let p = el.parent; p && p.type !== 'root'; p = p.parent) out.push(p); return out; }

function textOf(n) {
  let s = '';
  (function walk(x) {
    if (x.type === 'text' || x.type === 'cdata' && !x.children) s += x.data || '';
    else (x.children || []).forEach(walk);
  })(n);
  return s;
}
/** jsoup text(): whitespace collapsed and trimmed. */
function text(n) { return textOf(n).replace(/\s+/g, ' ').trim(); }

function parseXml(str) { return cheerio.load(str, { xml: { xmlMode: true, decodeEntities: true } }); }
function parseHtml(str) { return cheerio.load(str); }
function parseFragment(str) { return cheerio.load(str, null, false); }

module.exports = { isElement, isText, local, attr, hasAttr, children, allElements, parents, text, textOf, parseXml, parseHtml, parseFragment };
