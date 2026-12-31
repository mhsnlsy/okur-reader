'use strict';
// The library: books, positions, bookmarks, highlights, collections and settings, stored as JSON in the user data folder.
const { T } = require('../engine/lang');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const E = require('../engine');

const EXT = new Set(['epub', 'mobi', 'azw', 'azw3', 'prc', 'pdf', 'doc', 'docx', 'txt', 'rtf', 'htm', 'html']);

function atomicWrite(file, data) {
  const tmp = file + '.tmp';
  fs.writeFileSync(tmp, data);
  fs.renameSync(tmp, file);
}

function defaultSettings() {
  return {
    uiTheme: 'SYSTEM', grid: true, sort: 'RECENT', openLastBook: false, speechRate: 1,
    warmMode: 'OFF', warmth: 0.45, dim: 0,
    pdfFit: 'PAGE', pdfTheme: true, pdfKeepZoom: true,
    reader: E.Settings.defaultConfig(),
  };
}

const pair = (l) => { const x = String(l || '').split(':').map(Number); return [x[0] || 0, x[1] || 0]; };
const before = (a, b) => { const [c, o] = pair(a), [d, e] = pair(b); return c < d || (c === d && o < e); };
/** Is location l on the page that starts at `start` and ends before `end`? */
const onPage = (l, start, end) => { const [a, b] = pair(l), [c, d] = pair(start); return (a === c && b === d) || (!!end && !before(l, start) && before(l, end)); };

class Library {
  constructor(dir) {
    this.dir = dir;
    this.bookDir = path.join(dir, 'books');
    this.coverDir = path.join(dir, 'covers');
    this.fontDir = path.join(dir, 'fonts');
    this.bgDir = path.join(dir, 'backgrounds');
    for (const d of [dir, this.bookDir, this.coverDir, this.fontDir, this.bgDir]) fs.mkdirSync(d, { recursive: true });
    this.file = path.join(dir, 'library.json');
    this.listeners = [];
    this.timer = null;
    this.state = this.load();
  }

  load() {
    const empty = {
      version: 1, nextId: 1, books: [], bookmarks: [], highlights: [], bookConfigs: {}, profiles: [], shelves: [], bookShelves: [],
      history: [], settings: defaultSettings(), sync: { folder: '', files: true, deviceId: '', deviceName: '', last: 0, lastResult: '' },
    };
    try {
      const s = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      const merged = Object.assign(empty, s);
      merged.settings = Object.assign(defaultSettings(), s.settings || {});
      merged.settings.reader = E.Settings.normalize(merged.settings.reader);
      merged.sync = Object.assign(empty.sync, s.sync || {});
      return merged;
    } catch (e) {
      if (fs.existsSync(this.file)) { try { fs.copyFileSync(this.file, this.file + '.bozuk'); } catch (x) { /* ignore */ } }
      return empty;
    }
  }

  /** Writes soon; many small changes become one write. */
  save() {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.flush(), 250);
  }
  flush() {
    clearTimeout(this.timer);
    this.timer = null;
    try { atomicWrite(this.file, JSON.stringify(this.state)); } catch (e) { console.error('library write failed', e); }
  }
  changed(what) { this.save(); for (const l of this.listeners) l(what); }
  onChange(fn) { this.listeners.push(fn); }

  // ---------- books ----------
  bookFile(b) { return path.join(this.bookDir, `${b.fingerprint}.${b.fileType.toLowerCase()}`); }
  coverFile(fp) { return path.join(this.coverDir, `${fp}.jpg`); }
  book(id) { return this.state.books.find((b) => b.id === id) || null; }
  byFingerprint(fp) { return this.state.books.find((b) => b.fingerprint === fp) || null; }

  detect(file) {
    const fd = fs.openSync(file, 'r');
    const head = Buffer.alloc(4096);
    const n = fs.readSync(fd, head, 0, 4096, 0);
    fs.closeSync(fd);
    const ext = path.extname(file).slice(1).toLowerCase();
    const text = head.toString('latin1', 0, n);
    if (text.startsWith('PK')) {
      try {
        const AdmZip = require('adm-zip');
        const zip = new AdmZip(file);
        if (zip.getEntry('META-INF/container.xml')) return 'EPUB';
        if (zip.getEntry('word/document.xml')) return 'DOCX';
      } catch (e) { return null; }
      return null;
    }
    if (n >= 8 && head.readUInt32BE(0) === 0xD0CF11E0 && head.readUInt32BE(4) === 0xA1B11AE1) {
      try { const c = new E.MsDoc.Cfb(fs.readFileSync(file)); return c.stream('WordDocument') ? 'DOC' : null; } catch (e) { return null; }
    }
    if (text.length > 68 && (text.slice(60, 68) === 'BOOKMOBI' || text.slice(60, 68) === 'TEXtREAd')) return 'MOBI';
    if (text.includes('%PDF-')) return 'PDF';
    if (/^\s*\{\\rtf/.test(text)) return 'RTF';
    if (ext === 'htm' || ext === 'html' || ext === 'xhtml') return 'HTML';
    if (ext === 'txt' || ext === 'text') return 'TXT';
    if (/^\s*(<!doctype html|<html)/i.test(text.replace(/^\uFEFF|^\xEF\xBB\xBF/, ''))) return 'HTML';
    return null;
  }

  sha1(file) {
    const h = crypto.createHash('sha1');
    const fd = fs.openSync(file, 'r');
    const buf = Buffer.alloc(1 << 20);
    for (let n; (n = fs.readSync(fd, buf, 0, buf.length, null)) > 0;) h.update(buf.subarray(0, n));
    fs.closeSync(fd);
    return h.digest('hex');
  }

  saveCover(fp, bytes) {
    try {
      const { nativeImage } = require('electron');
      let img = nativeImage.createFromBuffer(Buffer.from(bytes));
      if (img.isEmpty()) return false;
      const { width } = img.getSize();
      if (width > 480) img = img.resize({ width: 480, quality: 'good' });
      fs.writeFileSync(this.coverFile(fp), img.toJPEG(86));
      return true;
    } catch (e) { return false; }
  }

  async describePdf(file) {
    let pages = 0, title = '', author = '';
    try {
      const pdfjs = await import('pdfjs-dist/legacy/build/pdf.mjs');
      const task = pdfjs.getDocument({ data: new Uint8Array(fs.readFileSync(file)), useSystemFonts: false, isEvalSupported: false, verbosity: 0 });
      const doc = await task.promise;
      pages = doc.numPages;
      const info = (await doc.getMetadata()).info || {};
      title = info.Title || ''; author = info.Author || '';
      await doc.destroy();
    } catch (e) {
      if (/password/i.test(String(e && e.message))) throw new E.Paths.BadBookError(T('Parola korumalı PDF açılamıyor', 'Password-protected PDFs can\'t be opened', 'No se pueden abrir PDF protegidos con contraseña'));
      throw new E.Paths.BadBookError(T('PDF bozuk veya okunamıyor', 'The PDF is damaged or can\'t be read', 'El PDF está dañado o no se puede leer'));
    }
    return { pages, title, author };
  }

  /** Adds one file; returns {added|duplicate|error}. */
  async importFile(src, opts = {}) {
    const name = path.basename(src);
    const temp = path.join(this.dir, `import-${process.pid}-${Date.now()}.tmp`);
    try {
      const fp = this.sha1(src);
      const dup = this.byFingerprint(fp);
      if (dup) return { duplicate: dup.id };
      const type = this.detect(src);
      if (!type) return { error: T(`${name}: desteklenmeyen dosya türü`, `${name}: unsupported file type`, `${name}: tipo de archivo no compatible`) };
      fs.copyFileSync(src, temp);
      const book = {
        id: this.state.nextId, title: name.replace(/\.[^.]+$/, ''), author: '', fileUri: src, fileType: type, coverUri: null,
        totalPages: 0, currentPage: 0, progress: 0, addedAt: opts.addedAt || Date.now(), lastOpenedAt: 0, readingStatus: 'TO_READ', location: '',
        fingerprint: fp, fileSize: fs.statSync(src).size, fileName: name, description: '', publisher: '', language: '', format: '', publishDate: '', identifier: '', visited: '',
      };
      const target = this.bookFile(book);
      fs.renameSync(temp, target);
      try {
        if (type === 'PDF') {
          const d = await this.describePdf(target);
          Object.assign(book, { title: d.title.trim() || book.title, author: d.author, totalPages: d.pages, format: 'PDF' });
        } else {
          const b = E.openReflow(target, type);
          try {
            const m = b.meta;
            Object.assign(book, {
              title: m.title.trim() || book.title, author: m.author, description: m.description, publisher: m.publisher, language: m.language,
              format: m.format, publishDate: m.date, identifier: m.identifier,
            });
            const cover = b.coverPath && b.read(b.coverPath);
            if (cover && this.saveCover(fp, cover)) book.coverUri = this.coverFile(fp);
          } finally { b.close(); }
        }
      } catch (e) { try { fs.unlinkSync(target); } catch (x) { /* ignore */ } throw e; }
      this.state.nextId++;
      this.state.books.push(book);
      this.changed('books');
      return { added: book.id };
    } catch (e) {
      return { error: `${name}: ${e.message || T('okunamadı', 'couldn\'t be read', 'no se pudo leer')}` };
    } finally { try { fs.unlinkSync(temp); } catch (e) { /* ignore */ } }
  }

  /** Files and folders (searched up to 8 levels deep). */
  async importPaths(paths) {
    const files = [];
    const walk = (p, depth) => {
      let st; try { st = fs.statSync(p); } catch (e) { return; }
      if (st.isDirectory()) {
        if (depth > 8 || files.length >= 2000) return;
        for (const n of fs.readdirSync(p).sort()) if (!n.startsWith('.')) walk(path.join(p, n), depth + 1);
      } else if (EXT.has(path.extname(p).slice(1).toLowerCase())) files.push(p);
    };
    paths.forEach((p) => walk(p, 0));
    const res = { added: [], duplicates: [], errors: [] };
    if (!files.length) res.errors.push(T('Desteklenen kitap bulunamadı', 'No supported books found', 'No se encontraron libros compatibles'));
    for (const f of files) {
      const r = await this.importFile(f);
      if (r.added) res.added.push(r.added); else if (r.duplicate) res.duplicates.push(r.duplicate); else if (r.error) res.errors.push(r.error);
    }
    return res;
  }

  removeBook(id, opts = {}) {
    const b = this.book(id);
    if (!b) return;
    const s = this.state;
    s.books = s.books.filter((x) => x.id !== id);
    s.bookmarks = s.bookmarks.filter((x) => x.bookId !== id);
    s.highlights = s.highlights.filter((x) => x.bookId !== id);
    s.bookShelves = s.bookShelves.filter((x) => x.bookId !== id);
    s.history = s.history.filter((x) => x.bookId !== id);
    delete s.bookConfigs[id];
    if (!opts.keepFile) try { fs.unlinkSync(this.bookFile(b)); } catch (e) { /* ignore */ }
    try { fs.unlinkSync(this.coverFile(b.fingerprint)); } catch (e) { /* ignore */ }
    if (this.onRemove) this.onRemove(b);
    this.changed('books');
  }

  update(id, patch) {
    const b = this.book(id);
    if (!b) return;
    Object.assign(b, patch);
    this.changed('books');
  }

  // Where the reader is, for all devices: movedAt says when the place last changed because somebody read or jumped. Opening a book, closing it or
  // laying the page out anew is no reading and must not win over what was read on another device. (The same rule is in ReaderScreen.kt.)
  opened(id) {
    const b = this.book(id);
    if (!b) return;
    b.movedAt = b.movedAt || Math.max(1, b.lastOpenedAt || 0);
    b.lastOpenedAt = Date.now();
    (this.open = this.open || new Map()).set(id, { last: b.location });
    this.changed('position');
  }
  /** `end` is where the visible page ends. */
  savePosition(id, location, progress, page, pages, end) {
    const b = this.book(id), o = this.open && this.open.get(id);
    if (!b) return;
    b.readingStatus = progress >= 0.999 || b.readingStatus === 'FINISHED' ? 'FINISHED' : 'READING';
    b.lastOpenedAt = Date.now();
    const where = { location, progress, currentPage: page, totalPages: pages };
    if (!o) Object.assign(b, where, { movedAt: b.lastOpenedAt });
    else {
      o.here = location; o.end = end;
      if (!o.last) { if (!b.location) Object.assign(b, where); o.last = location; }
      else if (!onPage(o.last, location, end)) { Object.assign(b, where, { movedAt: b.lastOpenedAt }); o.last = location; }
      else if (b.location === o.last) Object.assign(b, { currentPage: page, totalPages: pages });
    }
    this.changed('position');
  }
  /** A newer place that a sync brought for an open book, unless it is on the page already; else null. */
  elsewhere(id) {
    const b = this.book(id), o = this.open && this.open.get(id);
    if (!b || !o || !o.last || !b.location || b.location === o.last || onPage(b.location, o.here || o.last, o.end)) return null;
    return { location: b.location, progress: b.progress || 0 };
  }

  // ---------- bookmarks, highlights ----------
  bookData(id) {
    const s = this.state;
    return {
      bookmarks: s.bookmarks.filter((x) => x.bookId === id).sort((a, b) => b.createdAt - a.createdAt),
      highlights: s.highlights.filter((x) => x.bookId === id).sort((a, b) => b.createdAt - a.createdAt),
      config: s.bookConfigs[id] || null,
    };
  }
  addBookmark(bookId, location, title, createdAt = Date.now()) {
    const s = this.state;
    const m = { id: s.nextId++, bookId, location, title, createdAt };
    s.bookmarks.push(m);
    this.changed('bookmarks');
    return m;
  }
  removeBookmark(id) {
    const m = this.state.bookmarks.find((x) => x.id === id);
    if (!m) return;
    this.state.bookmarks = this.state.bookmarks.filter((x) => x.id !== id);
    this.deleted = this.deleted || [];
    this.changed('bookmarks');
    return m;
  }
  addHighlight(h) {
    const s = this.state;
    const x = Object.assign({ note: '', createdAt: Date.now(), modifiedAt: 0 }, h, { id: s.nextId++ });
    s.highlights.push(x);
    this.changed('highlights');
    return x;
  }
  updateHighlight(id, patch) {
    const h = this.state.highlights.find((x) => x.id === id);
    if (!h) return;
    Object.assign(h, patch, { modifiedAt: Date.now() });
    this.changed('highlights');
  }
  removeHighlight(id) {
    const h = this.state.highlights.find((x) => x.id === id);
    if (!h) return;
    this.state.highlights = this.state.highlights.filter((x) => x.id !== id);
    this.changed('highlights');
    return h;
  }
  setBookConfig(id, json) {
    if (json) this.state.bookConfigs[id] = json; else delete this.state.bookConfigs[id];
    this.changed('config');
  }
  addHistory(bookId, lastPosition, readingTime) {
    this.state.history.push({ bookId, lastPosition, readingTime, lastReadAt: Date.now() });
    this.changed('history');
  }
  readingTimes() {
    const out = {};
    for (const h of this.state.history) out[h.bookId] = (out[h.bookId] || 0) + h.readingTime;
    return out;
  }

  // ---------- collections, profiles ----------
  addShelf(name) {
    name = name.trim();
    if (!name || this.state.shelves.some((s) => s.name === name)) return null;
    const s = { id: this.state.nextId++, name };
    this.state.shelves.push(s);
    this.changed('shelves');
    return s;
  }
  removeShelf(id) {
    this.state.shelves = this.state.shelves.filter((s) => s.id !== id);
    this.state.bookShelves = this.state.bookShelves.filter((s) => s.collectionId !== id);
    this.changed('shelves');
  }
  setShelf(bookId, collectionId, on) {
    const bs = this.state.bookShelves;
    const i = bs.findIndex((x) => x.bookId === bookId && x.collectionId === collectionId);
    if (on && i < 0) bs.push({ bookId, collectionId });
    if (!on && i >= 0) bs.splice(i, 1);
    this.changed('shelves');
  }
  addProfile(name, config) { const p = { id: this.state.nextId++, name, config }; this.state.profiles.push(p); this.changed('profiles'); return p; }
  removeProfile(id) { this.state.profiles = this.state.profiles.filter((p) => p.id !== id); this.changed('profiles'); }

  // ---------- fonts and backgrounds ----------
  familyName(file) { return file.replace(/\.[^.]+$/, '').replace(/[-_ ]?(Bold ?Italic|BoldOblique|Bold|Italic|Oblique|Regular)$/i, '') || file; }
  userFonts() { return fs.readdirSync(this.fontDir).filter((f) => /\.(ttf|otf)$/i.test(f)).sort(); }
  fontDefinitions() {
    const bundled = [['Literata', 'Literata'], ['Lora', 'Lora'], ['Merriweather', 'Merriweather'], ['Source Sans', 'SourceSans'], ['Atkinson Hyperlegible', 'Atkinson']];
    const defs = bundled.map(([name, base]) => ({
      name, files: { 'false,false': `/_fonts/${base}-r.ttf`, 'true,false': `/_fonts/${base}-b.ttf`, 'false,true': `/_fonts/${base}-i.ttf`, 'true,true': `/_fonts/${base}-bi.ttf` },
    }));
    const groups = new Map();
    for (const f of this.userFonts()) { const n = this.familyName(f); if (!groups.has(n)) groups.set(n, []); groups.get(n).push(f); }
    for (const [name, files] of groups) {
      const map = {};
      for (const f of files) { const s = f.toLowerCase(); map[`${s.includes('bold')},${s.includes('italic') || s.includes('oblique')}`] = `/_userfont/${encodeURIComponent(f)}`; }
      defs.push({ name, files: map });
    }
    return defs;
  }
  families() {
    return [...['Literata', 'Lora', 'Merriweather', 'Source Sans', 'Atkinson Hyperlegible'], ...E.Css.systemFamilies, ...new Set(this.userFonts().map((f) => this.familyName(f)))];
  }
  addFontFile(src) {
    const name = path.basename(src).replace(/[^\p{L}\p{N} ._-]/gu, '_');
    if (!/\.(ttf|otf)$/i.test(name)) return false;
    const head = Buffer.alloc(4);
    const fd = fs.openSync(src, 'r'); fs.readSync(fd, head, 0, 4, 0); fs.closeSync(fd);
    const ok = head.equals(Buffer.from([0, 1, 0, 0])) || head.toString('latin1') === 'OTTO' || head.toString('latin1') === 'true';
    if (!ok) return false;
    fs.copyFileSync(src, path.join(this.fontDir, name));
    return true;
  }
  removeFamily(family) { for (const f of this.userFonts()) if (this.familyName(f) === family) fs.unlinkSync(path.join(this.fontDir, f)); }
  backgrounds() { return fs.readdirSync(this.bgDir).sort(); }
  addBackgroundFile(src) {
    const name = path.basename(src).replace(/[^\p{L}\p{N} ._-]/gu, '_');
    if (!/\.(jpe?g|png|webp|gif)$/i.test(name)) return null;
    fs.copyFileSync(src, path.join(this.bgDir, name));
    return name;
  }
}

module.exports = { Library, defaultSettings };
