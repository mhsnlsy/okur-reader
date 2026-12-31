'use strict';
// Sync through a shared folder (Syncthing, Google Drive, iCloud Drive ...). Every device writes only its own file
// devices/<id>.json and reads the files of all others, so the sync tool never has two writers for one file.
// The same format and merge rules are implemented by the Android app (app/okur/data/Sync.kt).
//
//   devices/<id>.json   state of one device (positions, status, bookmarks, notes, places and their corrections, collections, look)
//   books/<sha1>.<ext>  the book files, when "sync book files" is on
const { T, plural } = require('../engine/lang');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const E = require('../engine');
const { Google, DriveStore } = require('./google');

const VERSION = 1;

/** FNV-1a over UTF-16 code units, 8 hex digits: the same on every platform. */
function fnv(s) {
  let h = 0x811c9dc5;
  for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 0x01000193) >>> 0; }
  return h.toString(16).padStart(8, '0');
}
const itemId = (created, location) => `${created}-${fnv(location)}`;
const hashOf = (v) => crypto.createHash('sha1').update(v).digest('hex');

/** The shared folder as a store. */
class FolderStore {
  constructor(dir) { this.dir = dir; this.devDir = path.join(dir, 'devices'); this.bookDir = path.join(dir, 'books'); fs.mkdirSync(this.devDir, { recursive: true }); fs.mkdirSync(this.bookDir, { recursive: true }); }
  async devices(exceptId) {
    const out = [];
    for (const f of fs.readdirSync(this.devDir)) {
      if (!f.endsWith('.json') || f === `${exceptId}.json`) continue;
      const j = readJson(path.join(this.devDir, f));
      if (j) out.push(j);
    }
    return out;
  }
  async putDevice(id, text) { const t = path.join(this.devDir, `${id}.json`); fs.writeFileSync(t + '.part', text); fs.renameSync(t + '.part', t); }
  async hasBook(name) { return fs.existsSync(path.join(this.bookDir, name)); }
  async getBook(name) { return path.join(this.bookDir, name); }
  release() { /* the file stays in the folder */ }
  async putBook(name, localPath) { const d = path.join(this.bookDir, name); fs.copyFileSync(localPath, d + '.part'); fs.renameSync(d + '.part', d); }
}

function readJson(file) { try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch (e) { return null; } }

/** The parts of the reading configuration that are shared between devices. */
function look(settings) {
  const r = settings.reader.reader, st = settings.reader.styles;
  return JSON.stringify({ theme: r.theme, palettes: r.palettes || {}, styles: st.map || {} });
}
function applyLook(settings, json) {
  const v = JSON.parse(json);
  settings.reader.reader.theme = v.theme || 'DAY';
  settings.reader.reader.palettes = v.palettes || {};
  settings.reader.styles = { map: v.styles || {} };
}

class Sync {
  /** places: the BookPlaces of the app; without it the map is left out. */
  constructor(lib, platformName, places) {
    this.places = places;
    this.lib = lib;
    this.platformName = platformName;
  }
  get cfg() { return this.lib.state.sync; }
  get state() { const s = this.lib.state.sync; s.tomb = s.tomb || { books: {}, bookmarks: {}, highlights: {}, shelves: {} }; s.base = s.base || { books: {}, look: '', lookAt: 0, shelves: {} }; return s; }
  get google() { return (this._google = this._google || new Google(this.lib)); }
  get mode() { return this.cfg.mode === 'google' || this.cfg.mode === 'folder' ? this.cfg.mode : (this.cfg.folder ? 'folder' : 'google'); }
  configured() { return this.mode === 'google' ? this.google.signedIn : !!this.cfg.folder && fs.existsSync(this.cfg.folder); }
  store() { return this.mode === 'google' ? new DriveStore(this.google) : new FolderStore(this.cfg.folder); }

  ensureDevice(defaultName) {
    if (!this.cfg.deviceId) this.cfg.deviceId = 'mac-' + crypto.randomBytes(4).toString('hex');
    if (!this.cfg.deviceName) this.cfg.deviceName = defaultName;
  }

  // ---- recording deletions (called by the app when the user removes something) ----
  tombBook(fp) { this.state.tomb.books[fp] = Date.now(); }
  tombBookmark(fp, m) { ((this.state.tomb.bookmarks[fp] = this.state.tomb.bookmarks[fp] || {})[itemId(m.createdAt, m.location)]) = Date.now(); }
  tombHighlight(fp, h) { ((this.state.tomb.highlights[fp] = this.state.tomb.highlights[fp] || {})[itemId(h.createdAt, h.location)]) = Date.now(); }
  tombShelf(name) { this.state.tomb.shelves[name] = Date.now(); }

  /** One full round: read the others, merge into the library, write our file. Returns a short summary. */
  /** One round at a time; whoever asks meanwhile gets the result of the one after it, so nothing read in between is missed. */
  run() {
    if (!this.now) return (this.now = this.round().finally(() => { this.now = null; }));
    return (this.next = this.next || this.now.catch(() => {}).then(() => { this.next = null; return this.run(); }));
  }
  async round() {
    if (!this.configured()) throw new Error(this.mode === 'google' ? T('Google hesabıyla giriş yapılmamış', 'Not signed in with Google', 'No has iniciado sesión con Google') : T('Eşitleme klasörü seçilmemiş ya da bulunamıyor', 'No sync folder chosen, or it can\'t be found', 'No se ha elegido la carpeta de sincronización o no se encuentra'));
    const lib = this.lib, s = lib.state, cfg = this.cfg, st = this.state;
    const now = Date.now();
    const store = this.store();
    const others = (await store.devices(cfg.deviceId)).filter((j) => j && j.version <= VERSION && j.books);
    const sum = { positions: 0, books: 0, notes: 0, removed: 0, places: 0 };
    const tombFp = (fp) => st.tomb.books[fp] || 0;

    // ---- 1. books: removals, new books ----
    const remoteBooks = new Map(); // fp -> [entries]
    for (const o of others) for (const [fp, e] of Object.entries(o.books)) { if (!remoteBooks.has(fp)) remoteBooks.set(fp, []); remoteBooks.get(fp).push(e); }
    for (const [fp, list] of remoteBooks) {
      const removedAt = Math.max(0, ...list.map((e) => e.removed || 0));
      const live = list.filter((e) => !e.removed);
      const local = lib.byFingerprint(fp);
      const addedAt = Math.max(0, ...live.map((e) => e.added || 0));
      if (local) {
        if (removedAt > local.addedAt) { lib.removeBook(local.id, { keepFile: false }); sum.removed++; }
      } else if (live.length && removedAt <= addedAt && !(tombFp(fp) >= addedAt)) {
        const e = live[0];
        const name = `${fp}.${String(e.type).toLowerCase()}`;
        if (await store.hasBook(name)) {
          const src = await store.getBook(name);
          try { const r = await lib.importFile(src, { addedAt: e.added || now }); if (r.added) {
              sum.books++;
              // the shared file is named after its hash; a book without a title of its own keeps the name it has on the other device
              const nb = lib.book(r.added);
              if (e.title) Object.assign(nb, { title: e.title, author: e.author || nb.author, fileName: e.fileName || nb.fileName });
            } } finally { store.release(src); }
        }
      }
    }

    // ---- 2. positions, status, bookmarks, notes ----
    for (const b of [...s.books]) {
      const fp = b.fingerprint;
      const list = (remoteBooks.get(fp) || []).filter((e) => !e.removed);
      if (!list.length) continue;
      // reading position: the latest one wins
      const best = list.reduce((a, e) => ((e.posAt || 0) > (a.posAt || 0) ? e : a), list[0]);
      if ((best.posAt || 0) > (b.movedAt || b.lastOpenedAt || 0) && best.location && best.location !== b.location) {
        Object.assign(b, { location: best.location, progress: best.progress || 0, currentPage: best.page || 0, totalPages: best.pages || b.totalPages, movedAt: best.posAt, lastOpenedAt: Math.max(b.lastOpenedAt || 0, best.posAt) });
        sum.positions++;
      }
      // status
      const bs = (st.base.books[fp] = st.base.books[fp] || { status: b.readingStatus, at: 0 });
      if (bs.status !== b.readingStatus) { bs.status = b.readingStatus; bs.at = now; }
      const bestStatus = list.reduce((a, e) => ((e.statusAt || 0) > (a.statusAt || 0) ? e : a), list[0]);
      if ((bestStatus.statusAt || 0) > bs.at && bestStatus.status && bestStatus.status !== b.readingStatus) {
        b.readingStatus = bestStatus.status; bs.status = b.readingStatus; bs.at = bestStatus.statusAt;
      }
      // bookmarks
      const dead = new Set();
      const marks = new Map();
      for (const e of list) {
        for (const [id, m] of Object.entries(e.bookmarks || {})) { if (m.deleted) dead.add(id); else if (!marks.has(id)) marks.set(id, m); }
      }
      const mine = new Map(s.bookmarks.filter((x) => x.bookId === b.id).map((x) => [itemId(x.createdAt, x.location), x]));
      for (const [id, x] of mine) if (dead.has(id)) { s.bookmarks = s.bookmarks.filter((y) => y !== x); sum.notes++; }
      for (const [id, m] of marks) if (!mine.has(id) && !dead.has(id) && !((st.tomb.bookmarks[fp] || {})[id])) { s.bookmarks.push({ id: s.nextId++, bookId: b.id, location: m.location, title: m.title || '', createdAt: m.created }); sum.notes++; }
      // highlights and notes
      const hdead = new Set();
      const hl = new Map();
      for (const e of list) {
        for (const [id, h] of Object.entries(e.highlights || {})) {
          if (h.deleted) hdead.add(id);
          else if (!hl.has(id) || (h.modified || 0) > (hl.get(id).modified || 0)) hl.set(id, h);
        }
      }
      const hmine = new Map(s.highlights.filter((x) => x.bookId === b.id).map((x) => [itemId(x.createdAt, x.location), x]));
      for (const [id, x] of hmine) if (hdead.has(id)) { s.highlights = s.highlights.filter((y) => y !== x); sum.notes++; }
      for (const [id, h] of hl) {
        if (hdead.has(id) || ((st.tomb.highlights[fp] || {})[id])) continue;
        const x = hmine.get(id);
        if (!x) { s.highlights.push({ id: s.nextId++, bookId: b.id, selectedText: h.text || '', location: h.location, color: h.color, note: h.note || '', createdAt: h.created, modifiedAt: h.modified || 0, ...(h.rects ? { rects: h.rects } : {}) }); sum.notes++; }
        else if (h.rects && !x.rects && !String(x.location).includes('@')) x.rects = h.rects;
        if (x && (h.modified || 0) > (x.modifiedAt || 0)) { Object.assign(x, { color: h.color, note: h.note || '', modifiedAt: h.modified }); sum.notes++; }
      }
      // the map: what was found once need not be searched for again, and the newest change of the reader wins
      if (this.places) sum.places += this.places.merge(b, list);
    }

    // ---- reading time: sessions are only ever added, so they are merged by (book, time, length) ----
    {
      const key = (fp, at, ms) => `${fp}|${at}|${ms}`;
      const have = new Set();
      for (const x of s.history) { const b = lib.book(x.bookId); if (b) have.add(key(b.fingerprint, x.lastReadAt, x.readingTime)); }
      for (const o of others) {
        for (const r of o.history || []) {
          const b = lib.byFingerprint(r[0]);
          if (!b || have.has(key(r[0], r[1], r[2]))) continue;
          have.add(key(r[0], r[1], r[2]));
          s.history.push({ bookId: b.id, lastPosition: r[3] || '', readingTime: r[2], lastReadAt: r[1] });
        }
      }
    }

    // ---- 3. collections ----
    const shelfNames = new Set(s.shelves.map((x) => x.name));
    for (const o of others) for (const n of Object.keys(o.shelves || {})) shelfNames.add(n);
    const myShelves = {};
    for (const name of shelfNames) {
      let shelf = s.shelves.find((x) => x.name === name);
      const bk = (st.base.shelves[name] = st.base.shelves[name] || { hash: '', at: 0 });
      const remote = others.map((o) => (o.shelves || {})[name]).filter(Boolean).reduce((a, x) => (!a || x.at > a.at ? x : a), null);
      const localBooks = shelf ? s.bookShelves.filter((x) => x.collectionId === shelf.id).map((x) => (lib.book(x.bookId) || {}).fingerprint).filter(Boolean).sort() : null;
      const localHash = shelf ? hashOf(JSON.stringify(localBooks)) : 'none';
      if (localHash !== bk.hash) {
        // a shelf this device has never known is not a local change; a shelf that vanished is a deletion
        bk.at = !shelf ? (bk.hash === '' ? 0 : (st.tomb.shelves[name] || now)) : now;
        bk.hash = localHash;
      }
      if (remote && remote.at > bk.at) {
        if (remote.deleted) { if (shelf) lib.removeShelf(shelf.id); bk.hash = 'none'; }
        else {
          if (!shelf) shelf = lib.addShelf(name);
          const want = new Set(remote.books || []);
          for (const b of s.books) lib.setShelf(b.id, shelf.id, want.has(b.fingerprint));
          bk.hash = hashOf(JSON.stringify(s.bookShelves.filter((x) => x.collectionId === shelf.id).map((x) => (lib.book(x.bookId) || {}).fingerprint).filter(Boolean).sort()));
        }
        bk.at = remote.at;
      }
    }

    // ---- 4. the look (theme palettes and text styles) ----
    const lookNow = look(s.settings);
    if (hashOf(lookNow) !== st.base.look) {
      const untouched = st.base.look === '' && lookNow === look({ reader: E.Settings.defaultConfig() });
      st.base.look = hashOf(lookNow); st.base.lookAt = untouched ? 0 : now;
    }
    const remoteLook = others.map((o) => o.look).filter(Boolean).reduce((a, x) => (!a || x.at > a.at ? x : a), null);
    if (remoteLook && remoteLook.at > st.base.lookAt) {
      try { applyLook(s.settings, remoteLook.value); st.base.look = hashOf(look(s.settings)); st.base.lookAt = remoteLook.at; } catch (e) { /* ignore a bad file */ }
    }

    // ---- 5. write our own file ----
    const books = {};
    for (const b of s.books) {
      const fp = b.fingerprint;
      const bs = st.base.books[fp] || { status: b.readingStatus, at: 0 };
      const marks = {};
      for (const m of s.bookmarks.filter((x) => x.bookId === b.id)) marks[itemId(m.createdAt, m.location)] = { location: m.location, title: m.title, created: m.createdAt };
      for (const [id, at] of Object.entries(st.tomb.bookmarks[fp] || {})) marks[id] = { deleted: at };
      const hls = {};
      for (const h of s.highlights.filter((x) => x.bookId === b.id)) {
        const o = { text: h.selectedText, location: h.location, color: h.color, note: h.note || '', created: h.createdAt, modified: h.modifiedAt || 0 };
        if (h.rects) o.rects = h.rects;
        hls[itemId(h.createdAt, h.location)] = o;
      }
      for (const [id, at] of Object.entries(st.tomb.highlights[fp] || {})) hls[id] = { deleted: at };
      books[fp] = {
        title: b.title, author: b.author, type: b.fileType, fileName: b.fileName, fileSize: b.fileSize, added: b.addedAt,
        location: b.location, progress: b.progress, page: b.currentPage, pages: b.totalPages, posAt: b.movedAt || b.lastOpenedAt || 0,
        status: b.readingStatus, statusAt: bs.at, removed: 0, bookmarks: marks, highlights: hls,
        reach: b.reach || '', places: this.places ? this.places.share(fp) : undefined,
      };
    }
    for (const [fp, at] of Object.entries(st.tomb.books)) if (!books[fp]) books[fp] = { removed: at };
    const shelves = {};
    for (const x of s.shelves) {
      shelves[x.name] = { books: s.bookShelves.filter((y) => y.collectionId === x.id).map((y) => (lib.book(y.bookId) || {}).fingerprint).filter(Boolean).sort(), at: (st.base.shelves[x.name] || {}).at || now };
    }
    for (const [name, at] of Object.entries(st.tomb.shelves)) if (!shelves[name]) shelves[name] = { deleted: at, at };
    const mine = {
      version: VERSION, device: { id: cfg.deviceId, name: cfg.deviceName, platform: this.platformName }, updated: now,
      books, shelves, look: { value: look(s.settings), at: st.base.lookAt || now },
      history: s.history.slice(-5000).map((x) => { const b = lib.book(x.bookId); return b ? [b.fingerprint, x.lastReadAt, x.readingTime, x.lastPosition || ''] : null; }).filter(Boolean),
    };
    await store.putDevice(cfg.deviceId, JSON.stringify(mine));

    // ---- 6. book files ----
    let copied = 0;
    if (cfg.files) {
      for (const b of s.books) {
        const name = `${b.fingerprint}.${b.fileType.toLowerCase()}`;
        if (!(await store.hasBook(name))) { try { await store.putBook(name, lib.bookFile(b)); copied++; } catch (e) { /* skip */ } }
      }
    }
    cfg.last = Date.now();
    const parts = [];
    if (sum.books) parts.push(T(`${sum.books} yeni kitap`, `${plural(sum.books, 'new book')}`, `${plural(sum.books, 'libro nuevo', 'libros nuevos')}`));
    if (sum.positions) parts.push(`${sum.positions} konum`);
    if (sum.notes) parts.push(T(`${sum.notes} yer imi/not`, `${plural(sum.notes, 'bookmark/note', 'bookmarks/notes')}`, `${plural(sum.notes, 'marcador/nota', 'marcadores/notas')}`));
    if (sum.places) parts.push(T(`${sum.places} harita düzeltmesi`, `${plural(sum.places, 'map correction')}`, `${plural(sum.places, 'corrección del mapa', 'correcciones del mapa')}`));
    if (sum.removed) parts.push(T(`${sum.removed} kitap silindi`, `${plural(sum.removed, 'book')} removed`, `eliminados: ${plural(sum.removed, 'libro', 'libros')}`));
    if (copied) parts.push(T(`${copied} kitap dosyası kopyalandı`, `${plural(copied, 'book file')} copied`, `copiados: ${plural(copied, 'archivo de libro', 'archivos de libros')}`));
    cfg.lastResult = (others.length ? T(`${others.length} cihazla eşitlendi`, `synced with ${plural(others.length, 'device')}`, `sincronizado con ${plural(others.length, 'dispositivo', 'dispositivos')}`) : T('Başka cihaz dosyası henüz yok', 'No other device has synced yet', 'Ningún otro dispositivo se ha sincronizado todavía')) + (parts.length ? ': ' + parts.join(', ') : '');
    lib.changed('sync');
    lib.flush();
    return { others: others.length, ...sum, copied, text: cfg.lastResult };
  }
}

module.exports = { Sync, itemId, fnv };
