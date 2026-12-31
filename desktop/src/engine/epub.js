'use strict';
// Port of EpubBook.kt: EPUB 2 and EPUB 3 (reflowable) on top of the zip container.
const { T } = require('./lang');
const AdmZip = require('adm-zip');
const crypto = require('crypto');
const D = require('./dom');
const { resolve, decode, mimeOf, DrmError, BadBookError } = require('./paths');

const IDPF = 'http://www.idpf.org/2008/embedding';
const ADOBE = 'http://ns.adobe.com/pdf/enc#RC';
const MAX_ENTRY = 40 * 1024 * 1024;

const all = (root, name) => D.allElements(root).filter((e) => D.local(e) === name.toLowerCase());
const root$ = ($) => $.root()[0];

class EpubBook {
  constructor(zip) {
    this.zip = zip;
    this.xhtml = true;
    this.format = 'EPUB';
    this.mimes = new Map();
    this.obfuscated = new Map();
    this.uniqueId = '';
    this.chapters = []; this.toc = []; this.coverPath = null; this.meta = null;
  }

  entry(path) { return this.zip.getEntry(path); }

  read(path) {
    const entry = this.entry(path);
    if (!entry || entry.isDirectory) return null;
    if (entry.header.size > MAX_ENTRY) return null;
    let data = this.zip.readFile(entry);
    if (!data) return null;
    const alg = this.obfuscated.get(path);
    if (alg) { data = Buffer.from(data); this.deobfuscate(data, alg); }
    return data;
  }
  mime(path) { return this.mimes.get(path) || mimeOf(path); }
  close() { this.zip = null; }

  xml(path) {
    const b = this.read(path);
    if (!b) return null;
    let s = b.toString('utf8');
    if (s.charCodeAt(0) === 0xFEFF) s = s.slice(1);
    return D.parseXml(s);
  }

  load() {
    const container = this.xml('META-INF/container.xml');
    if (!container) throw new BadBookError(T('Geçersiz EPUB: container.xml yok', 'Invalid EPUB: container.xml is missing', 'EPUB no válido: falta container.xml'));
    const rootfile = all(root$(container), 'rootfile')[0];
    const opfPath = rootfile && D.attr(rootfile, 'full-path');
    if (!opfPath) throw new BadBookError(T('Geçersiz EPUB: paket dosyası tanımlı değil', 'Invalid EPUB: no package file declared', 'EPUB no válido: no se indica el archivo de paquete'));
    const opf = this.xml(opfPath);
    if (!opf) throw new BadBookError(T(`Geçersiz EPUB: ${opfPath} bulunamadı`, `Invalid EPUB: ${opfPath} not found`, `EPUB no válido: no se encontró ${opfPath}`));
    const opfRoot = root$(opf);
    this.readEncryption();

    const items = all(opfRoot, 'manifest').flatMap((m) => all(m, 'item')).map((it) => ({
      id: D.attr(it, 'id'), path: resolve(opfPath, D.attr(it, 'href')), type: D.attr(it, 'media-type'), props: D.attr(it, 'properties'),
    }));
    const byId = new Map(items.map((i) => [i.id, i]));
    items.forEach((i) => this.mimes.set(i.path, i.type === 'application/xhtml+xml' ? 'text/html' : i.type));

    const md = all(opfRoot, 'metadata')[0] || opfRoot;
    const values = (name) => all(md, name).map((e) => D.text(e)).filter((x) => x);
    const pkg = all(opfRoot, 'package')[0];
    const uidRef = pkg ? D.attr(pkg, 'unique-identifier') : '';
    const uidEl = all(md, 'identifier').find((e) => D.attr(e, 'id') === uidRef);
    this.uniqueId = uidEl ? D.text(uidEl) : (values('identifier')[0] || '');

    const spine = all(opfRoot, 'spine')[0];
    this.chapters = (spine ? all(spine, 'itemref') : []).map((r) => byId.get(D.attr(r, 'idref'))).filter(Boolean)
      .map((i) => i.path).filter((p) => this.entry(p));
    if (!this.chapters.length) throw new BadBookError(T('Geçersiz EPUB: okunacak bölüm yok', 'Invalid EPUB: nothing to read', 'EPUB no válido: no hay nada que leer'));

    const descr = values('description')[0];
    const D2 = descr ? require('./dom').parseHtml(descr) : null;
    this.meta = {
      title: values('title')[0] || '',
      author: values('creator').join(', '),
      language: values('language')[0] || '',
      publisher: values('publisher').join(', '),
      description: D2 ? D.text(root$(D2)) : '',
      date: values('date')[0] || '',
      identifier: this.uniqueId,
      subjects: values('subject'),
      rights: values('rights')[0] || '',
      format: 'EPUB ' + (pkg ? D.attr(pkg, 'version').slice(0, 1) : ''),
    };

    const coverMeta = all(md, 'meta').find((e) => D.attr(e, 'name') === 'cover');
    const coverId = coverMeta ? D.attr(coverMeta, 'content') : null;
    const cover = items.find((i) => i.props.includes('cover-image')) ||
      (byId.get(coverId) && byId.get(coverId).type.startsWith('image/') ? byId.get(coverId) : null) ||
      items.find((i) => i.type.startsWith('image/') && (i.id + i.path).toLowerCase().includes('cover'));
    this.coverPath = cover ? cover.path : null;

    const nav = items.find((i) => i.props.split(' ').includes('nav'));
    let entries = nav ? this.navToc(nav.path) : [];
    if (!entries.length) {
      const ncx = (spine && byId.get(D.attr(spine, 'toc'))) || items.find((i) => i.type === 'application/x-dtbncx+xml');
      entries = ncx ? this.ncxToc(ncx.path) : [];
    }
    this.toc = entries.length ? entries : this.chapters.map((p, i) => ({ title: this.headingOf(p) || T(`Bölüm ${i + 1}`, `Chapter ${i + 1}`, `Capítulo ${i + 1}`), href: p, depth: 0 }));
  }

  headingOf(path) {
    const d = this.xml(path);
    if (!d) return null;
    for (const h of ['h1', 'h2', 'h3']) {
      const el = all(root$(d), h)[0];
      const t = el ? D.text(el).trim() : '';
      if (t) return t;
    }
    return null;
  }

  navToc(path) {
    const doc = this.xml(path);
    if (!doc) return [];
    const navs = all(root$(doc), 'nav');
    const nav = navs.find((n) => D.attr(n, 'epub:type').split(' ').includes('toc')) || navs[0];
    if (!nav) return [];
    const out = [];
    const walk = (ol, depth) => {
      for (const li of D.children(ol).filter((e) => D.local(e) === 'li')) {
        const a = D.children(li).find((e) => D.local(e) === 'a' || D.local(e) === 'span');
        const href = a ? D.attr(a, 'href') : '';
        if (a && href) out.push({ title: D.text(a).trim(), href: resolve(path, href), depth });
        D.children(li).filter((e) => D.local(e) === 'ol').forEach((o) => walk(o, depth + 1));
      }
    };
    D.children(nav).filter((e) => D.local(e) === 'ol').forEach((o) => walk(o, 0));
    return out;
  }

  ncxToc(path) {
    const doc = this.xml(path);
    if (!doc) return [];
    const out = [];
    const walk = (el, depth) => {
      for (const p of D.children(el).filter((e) => D.local(e) === 'navpoint')) {
        const labelEl = D.children(p).find((e) => D.local(e) === 'navlabel');
        const contentEl = D.children(p).find((e) => D.local(e) === 'content');
        const label = labelEl ? D.text(labelEl).trim() : '';
        const src = contentEl ? D.attr(contentEl, 'src') : '';
        if (src) out.push({ title: label, href: resolve(path, src), depth });
        walk(p, depth + 1);
      }
    };
    const map = all(root$(doc), 'navMap')[0];
    if (map) walk(map, 0);
    return out;
  }

  readEncryption() {
    if (this.entry('META-INF/rights.xml')) throw new DrmError();
    const enc = this.xml('META-INF/encryption.xml');
    if (!enc) return;
    for (const data of all(root$(enc), 'EncryptedData')) {
      const m = all(data, 'EncryptionMethod')[0];
      const c = all(data, 'CipherReference')[0];
      const alg = m ? D.attr(m, 'Algorithm') : '';
      const uri = c ? D.attr(c, 'URI') : '';
      if (alg !== IDPF && alg !== ADOBE) throw new DrmError();
      this.obfuscated.set(decode(uri), alg);
    }
  }

  /** Font obfuscation is not DRM; it is defined by the EPUB specification. */
  deobfuscate(data, alg) {
    let key, span;
    if (alg === IDPF) {
      key = crypto.createHash('sha1').update(Buffer.from(this.uniqueId.replace(/[ \t\r\n]/g, ''), 'utf8')).digest();
      span = 1040;
    } else {
      const i = this.uniqueId.lastIndexOf(':');
      const hex = this.uniqueId.slice(i + 1).replace(/-/g, '');
      if (hex.length < 32) return;
      key = Buffer.alloc(16);
      for (let k = 0; k < 16; k++) key[k] = parseInt(hex.slice(k * 2, k * 2 + 2), 16);
      span = 1024;
    }
    for (let i = 0; i < Math.min(span, data.length); i++) data[i] ^= key[i % key.length];
  }
}

function open(file) {
  let zip;
  try { zip = new AdmZip(file); } catch (e) { throw new BadBookError(T('Dosya bozuk: EPUB arşivi açılamadı', 'Damaged file: the EPUB archive couldn\'t be opened', 'Archivo dañado: no se pudo abrir el EPUB'), e); }
  try {
    const b = new EpubBook(zip);
    b.load();
    return b;
  } catch (e) {
    if (e instanceof DrmError || e instanceof BadBookError) throw e;
    throw new BadBookError(T(`EPUB okunamadı: ${e.message}`, `The EPUB couldn't be read: ${e.message}`, `No se pudo leer el EPUB: ${e.message}`), e);
  }
}

module.exports = { open };
