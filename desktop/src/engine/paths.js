'use strict';
const { T } = require('./lang');
// Port of Book.kt helpers (Mime, Paths) and the exception types.

class DrmError extends Error {
  constructor() { super(T('Bu kitap DRM korumalı. Korumalı dosyalar açılamaz.', 'This book is DRM-protected. Protected files can\'t be opened.', 'Este libro está protegido con DRM. Los archivos protegidos no se pueden abrir.')); this.name = 'DrmError'; this.drm = true; }
}
class BadBookError extends Error {
  constructor(message, cause) { super(message); this.name = 'BadBookError'; this.cause = cause; }
}

const MIMES = {
  xhtml: 'text/html', html: 'text/html', htm: 'text/html', css: 'text/css',
  jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', gif: 'image/gif', svg: 'image/svg+xml', webp: 'image/webp',
  ttf: 'font/ttf', otf: 'font/otf', woff: 'font/woff', woff2: 'font/woff2', js: 'application/javascript',
};
function mimeOf(path) {
  const i = path.lastIndexOf('.');
  const ext = i < 0 ? path : path.slice(i + 1);
  return MIMES[ext.toLowerCase()] || 'application/octet-stream';
}

/** Percent-decoding that leaves '+' alone. */
function decode(s) {
  if (s.indexOf('%') < 0) return s;
  const bytes = [];
  for (let i = 0; i < s.length;) {
    const c = s[i];
    const hex = c === '%' && i + 2 < s.length ? /^[0-9a-fA-F]{2}$/.test(s.slice(i + 1, i + 3)) ? parseInt(s.slice(i + 1, i + 3), 16) : null : null;
    if (hex !== null) { bytes.push(hex); i += 3; }
    else {
      const cp = s.codePointAt(i);
      const ch = String.fromCodePoint(cp);
      for (const b of Buffer.from(ch, 'utf8')) bytes.push(b);
      i += ch.length;
    }
  }
  return Buffer.from(bytes).toString('utf8');
}

/** Resolves href (relative to the file base) to a normalized archive path, keeping the #fragment. */
function resolve(base, href) {
  const hash = href.indexOf('#');
  const frag = hash < 0 ? '' : href.slice(hash + 1);
  let rel = hash < 0 ? href : href.slice(0, hash);
  const q = rel.indexOf('?');
  if (q >= 0) rel = rel.slice(0, q);
  rel = decode(rel);
  let parts = [];
  if (rel === '') parts = base.split('/');
  else {
    if (!rel.startsWith('/')) parts = base.split('/').slice(0, -1);
    for (const p of rel.split('/')) {
      if (p === '' || p === '.') continue;
      if (p === '..') { if (parts.length) parts.pop(); } else parts.push(p);
    }
  }
  const path = parts.join('/');
  return frag === '' ? path : path + '#' + frag;
}

module.exports = { DrmError, BadBookError, mimeOf, decode, resolve };
