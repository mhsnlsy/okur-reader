'use strict';
// The iPhone app's back end. It runs in a hidden web view and uses the very same engine, library, sync, Goodreads, dictionary and
// notebook code as the Mac app (desktop/src); this file only connects them to Swift. The API mirrors desktop/src/main/main.js.
const { T } = require('../../../desktop/src/engine/lang');
const fs = require('fs');
const path = require('path');
const N = require('../shims/native');
const E = require('../../../desktop/src/engine');
const { Library } = require('../../../desktop/src/main/library');
const { Sync } = require('../../../desktop/src/main/sync');
const { BookPlaces, mapApi } = require('../../../desktop/src/main/places');
const { DriveStore } = require('../../../desktop/src/main/google');
const GCFG = require('../../../desktop/src/main/google-config');
const { Goodreads } = require('../../../desktop/src/main/goodreads');
const { Dictionary } = require('../../../desktop/src/main/dictionary');
const { Vocab, qualifies } = require('../../../desktop/src/main/vocab');
const HText = require('../../../desktop/src/main/highlightstext');
const Kindle = require('../../../desktop/src/main/kindle');
const Spoken = require('../../../desktop/src/engine/spoken');

const ENV = (globalThis.PAPYRIO_ENV = N.sync('env', {}));

window.fetchFile = async (p) => {
  const r = await window.fetch('/fs' + p.split('/').map(encodeURIComponent).join('/'));
  if (!r.ok) throw new Error(T('Dosya okunamadı: ', 'The file couldn\'t be read: ', 'No se pudo leer el archivo: ') + path.basename(p));
  return new Uint8Array(await r.arrayBuffer());
};

// ---------- the parts that iOS does itself ----------
Library.prototype.sha1 = (file) => N.sync('sha1', { path: file });
Library.prototype.saveCover = function (fp, bytes) { return N.sync('saveCover', { path: this.coverFile(fp), data: Buffer.from(bytes).toString('base64') }); };
Library.prototype.describePdf = (file) => N.ask('describePdf', { path: file });

/** Network: requests run natively, because Google's servers do not answer a page of a custom scheme. */
const pageFetch = window.fetch.bind(window);
globalThis.fetch = async (url, opt = {}) => {
  if (!/^https?:/.test(String(url))) return pageFetch(url, opt);
  const r = await N.ask('http', { url: String(url), method: opt.method || 'GET', headers: opt.headers || {}, body: opt.body === undefined ? null : String(opt.body) });
  const headers = Object.fromEntries(Object.entries(r.headers).map(([k, v]) => [k.toLowerCase(), v]));
  return { ok: r.status >= 200 && r.status < 300, status: r.status, headers: { get: (k) => headers[k.toLowerCase()] || null }, text: async () => r.text, json: async () => JSON.parse(r.text) };
};
/** Book files go straight from disk to Drive and back; they never pass through the script. */
DriveStore.prototype.getBook = async function (name) {
  const f = (await this.list()).get(`books__${name}`);
  const dest = path.join(ENV.tmp, `dl-${Date.now()}`, name);
  fs.mkdirSync(path.dirname(dest));
  await N.ask('download', { url: `https://www.googleapis.com/drive/v3/files/${f.id}?alt=media`, headers: { authorization: 'Bearer ' + (await this.g.token()) }, path: dest });
  if (!name.endsWith('.pdf')) await fs.preload(dest);
  return dest;
};
DriveStore.prototype.release = (p) => { fs.release(p); fs.rmSync(path.dirname(p)); };
DriveStore.prototype.putBook = async function (name, localPath) {
  const parent = await this.folderId();
  const init = await this.req('https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id,name', { method: 'POST', headers: { 'content-type': 'application/json; charset=UTF-8', 'x-upload-content-type': 'application/octet-stream' }, body: JSON.stringify({ name: `books__${name}`, parents: [parent] }) });
  const r = await N.ask('upload', { url: init.headers.get('location'), method: 'PUT', headers: { 'content-type': 'application/octet-stream' }, path: localPath });
  if (r.status < 200 || r.status >= 300) throw new Error('Drive ' + r.status);
  (await this.list()).set(`books__${name}`, JSON.parse(r.text));
};

/** Goodreads: the shared code drives a window; here that window is a web page sheet of the app. */
let grClosed = false;
Goodreads.prototype.window = () => {
  grClosed = false;
  N.ask('grOpen', {});
  return {
    isDestroyed: () => grClosed,
    setTitle: (t) => { N.ask('grTitle', { title: t }); },
    loadURL: (url) => { N.ask('grLoad', { url }); },
    close: () => { N.ask('grClose', {}); },
    webContents: { executeJavaScript: async (script) => { const j = await N.ask('grEval', { script }); return j === null ? null : JSON.parse(j).v; } },
  };
};
Goodreads.prototype.signOut = async function () {
  await N.ask('grClear', {});
  this.data = { userId: '', lastAt: 0, status: '', message: '', changed: 0, books: [] };
  this.save();
  return this.state();
};

// ---------- state ----------
const lib = new Library(ENV.data);
const places = new BookPlaces(lib, 'PapyrioReader/iOS (https://github.com/mhsnlsy/okur-reader)');
lib.onRemove = (b) => places.forget(b.fingerprint);
const sync = new Sync(lib, 'ios', places);
if (!lib.state.sync.deviceId) lib.state.sync.deviceId = 'ios-' + require('crypto').randomBytes(4).toString('hex');
sync.ensureDevice(ENV.device || 'iPhone');
if (!lib.state.sync.mode) lib.state.sync.mode = 'google';
const gr = new Goodreads(ENV.data, () => null);
const vocab = new Vocab(ENV.data);
const sessions = new Map();
let tokenSeq = 1;
lib.onChange((what) => { window.webkit.messageHandlers.papyrio.postMessage(JSON.stringify({ op: 'changed', what })); });

const DICTS = [['en-tr', T('İngilizce → Türkçe', 'English → Turkish', 'Inglés → Turco'), 'FreeDict (GPL)'], ['en-en', T('İngilizce → İngilizce', 'English → English', 'Inglés → Inglés'), 'Princeton WordNet 3.1'], ['es-en', T('İspanyolca → İngilizce', 'Spanish → English', 'Español → Inglés'), 'FreeDict (GPL) + Wiktionary (CC BY-SA)'],
  ['en-es', T('İngilizce → İspanyolca', 'English → Spanish', 'Inglés → Español'), 'Wiktionary (CC BY-SA 4.0)'], ['en-zh', T('İngilizce → Çince', 'English → Chinese', 'Inglés → Chino'), 'Wiktionary (CC BY-SA 4.0)'], ['en-fr', T('İngilizce → Fransızca', 'English → French', 'Inglés → Francés'), 'Wiktionary (CC BY-SA 4.0)'], ['en-de', T('İngilizce → Almanca', 'English → German', 'Inglés → Alemán'), 'Wiktionary (CC BY-SA 4.0)']];
let dict = { id: '', value: null };   // only the chosen dictionary is kept in memory
async function dictFor(id) {
  const k = DICTS.some((d) => d[0] === id) ? id : 'en-tr';
  if (dict.id !== k) {
    const file = path.join(ENV.dict, k + '.tsv');
    dict = { id: '', value: null };
    await fs.preload(file);
    const value = new Dictionary(file);
    fs.release(file);
    dict = { id: k, value };
  }
  return dict.value;
}

const bgUrl = (r) => (r.backgroundImage ? `/_bg/${encodeURIComponent(r.backgroundImage)}` : null);
function chapterPage(sess, p, data) {
  const r = sess.config.reader;
  return E.Html.process(data, sess.book.xhtml, p, {
    useBookCss: r.useBookCss, overrideBook: r.userOverridesBook, hyphenate: r.hyphenation, language: sess.book.meta.language,
    userCss: E.Css.user(r, sess.config.styles, bgUrl(r)), fontCss: E.Css.fontFaces(lib.fontDefinitions()), visited: sess.visited, bridge: true,
  });
}

const api = {
  snapshot() {
    const s = lib.state;
    return {
      books: s.books.map((b) => ({ ...b, visited: '', hasCover: !!b.coverUri })), shelves: s.shelves, bookShelves: s.bookShelves, settings: s.settings, times: lib.readingTimes(),
      history: s.history.map((h) => ({ bookId: h.bookId, readingTime: h.readingTime, lastReadAt: h.lastReadAt })),
      sync: { files: s.sync.files, deviceName: s.sync.deviceName, last: s.sync.last, lastResult: s.sync.lastResult, signedIn: sync.google.signedIn, email: sync.google.email, ready: sync.google.ready && !!GCFG.clientSecret },
      families: lib.families().filter((f) => !['sans-serif-condensed', 'sans-serif-light', 'serif-monospace', 'casual', 'cursive'].includes(f)), userFamilies: [...new Set(lib.userFonts().map((f) => lib.familyName(f)))],
      palettes: E.Settings.PALETTES, styleTypes: E.Settings.STYLE_TYPES, dicts: DICTS.map(([id, label, credit]) => ({ id, label, credit })),
    };
  },
  async importPaths(paths) {
    const res = { added: [], duplicates: [], errors: [] };
    for (const p of paths) {
      try {
        if (!/\.pdf$/i.test(p)) await fs.preload(p);
        const r = await lib.importPaths([p]);
        for (const k of Object.keys(res)) res[k].push(...r[k]);
      } catch (e) { res.errors.push(`${path.basename(p)}: ${e.message}`); }
      fs.release(p);
    }
    for (const id of res.added) {
      const b = lib.book(id); if (!b) continue;
      fs.release(lib.bookFile(b));
      delete sync.state.tomb.books[b.fingerprint];
      if (b.fileType === 'PDF' && (await N.ask('pdfCover', { path: lib.bookFile(b), dest: lib.coverFile(b.fingerprint) }))) lib.update(id, { coverUri: lib.coverFile(b.fingerprint) });
    }
    return res;
  },
  removeBook(id) { const b = lib.book(id); if (!b) return; sync.tombBook(b.fingerprint); lib.removeBook(id); },
  updateBook(id, patch) { const a = {}; for (const k of ['readingStatus', 'title', 'author', 'totalPages']) if (k in patch) a[k] = patch[k]; lib.update(id, a); },
  bookFile(id) { const b = lib.book(id); return b ? lib.bookFile(b) : null; },
  async openBook(id) {
    const b = lib.book(id);
    if (!b) throw new Error(T('Kitap bulunamadı', 'Book not found', 'No se encontró el libro'));
    lib.opened(id);
    const data = lib.bookData(id);
    const file = lib.bookFile(b);
    const base = { id, type: b.fileType, title: b.title, author: b.author, location: b.location, language: b.language || '', file, bookmarks: data.bookmarks, highlights: data.highlights, visited: b.visited.split('\n').filter((x) => x.trim()) };
    if (b.fileType === 'PDF') return base;
    await fs.preload(file);
    let book;
    try { book = E.openReflow(file, b.fileType); } finally { fs.release(file); }
    const index = E.TextIndex.build(book);
    if (b.fileType === 'EPUB') places.resume(b, index);
    const token = String(tokenSeq++);
    sessions.set(token, { id, book, index, config: E.Settings.normalize(lib.state.settings.reader), visited: new Set(base.visited), chapterSet: new Set(book.chapters) });
    return Object.assign(base, {
      token, chapters: book.chapters, language: book.meta.language || b.language || '',
      toc: book.toc.map((e) => { const r = index.resolve(e.href); return r ? { title: e.title, depth: e.depth, location: `${r[0]}:${r[1]}` } : null; }).filter(Boolean),
      starts: index.starts, lengths: index.texts.map((t) => t.length),
    });
  },
  closeBook(token) { const s = sessions.get(token); if (s) { try { s.book.close(); } catch (e) { /* ignore */ } sessions.delete(token); } },
  /** Everything a page of the book asks for. */
  resource(token, p) {
    const s = sessions.get(token);
    const data = s && s.book.read(p);
    if (!data) return null;
    if (s.chapterSet.has(p)) return { mime: 'text/html', text: chapterPage(s, p, data) };
    return { mime: s.book.mime(p), data: Buffer.from(data).toString('base64') };
  },
  /** Stores the look and returns the style sheet for the open page. */
  setReader(token, config) {
    lib.state.settings.reader = E.Settings.normalize(config);
    lib.changed('settings');
    const c = lib.state.settings.reader, s = sessions.get(token);
    if (s) s.config = E.Settings.normalize(JSON.parse(JSON.stringify(c)));
    return { css: E.Css.user(c.reader, c.styles, bgUrl(c.reader)), fonts: E.Css.fontFaces(lib.fontDefinitions()) };
  },
  resolveLink(token, chapter, href, hint) {
    const s = sessions.get(token); if (!s) return null;
    const p = E.Paths.resolve(s.book.chapters[chapter], href), r = s.index.resolve(p);
    const h = p.indexOf('#');
    const note = hint ? E.Notes.find(s.book, s.book.chapters[chapter], href, hint) : null;
    return r || note ? { path: p, chapter: r ? r[0] : -1, offset: r ? r[1] : 0, anchor: h < 0 ? null : p.slice(h + 1), note } : null;
  },
  visit(id, token, link) {
    const b = lib.book(id); if (!b) return;
    const set = new Set(b.visited.split('\n').filter((x) => x.trim())); set.add(link);
    lib.update(id, { visited: [...set].join('\n') });
    const s = sessions.get(token); if (s) s.visited = set;
  },
  search(token, query) {
    const s = sessions.get(token); if (!s) return [];
    return s.index.search(query).map((h) => ({ location: `${h.chapter}:${h.start}:${h.end}`, before: h.before, match: h.match, after: h.after, label: ((n) => T('%' + n, n + '%', n + '\u00a0%'))(Math.round(s.index.progress(h.chapter, h.start) * 100)) }));
  },
  /** Where the sentences of a PDF page begin and end. */
  speechCuts(text) { return Spoken.speechCuts(text); },
  /** Sentences of a chapter for reading aloud, by the rules of MR.sentences in reader.js; works while the page itself is asleep in the background. */
  sentences(token, chapter) {
    const s = sessions.get(token), p = s && s.book.chapters[chapter], bytes = p && s.book.read(p);
    if (!bytes) return [];
    const BLOCK = new Set(['p', 'div', 'li', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'blockquote', 'td', 'dt', 'dd', 'pre', 'section']);
    const NOTE = new Set(['p', 'div', 'li', 'blockquote', 'td', 'dt', 'dd', 'section', 'aside']);
    const root = E.Html.body(bytes, s.book.xhtml, p);
    const tag = (n) => (n.name || '').toLowerCase(), attr = (n, k) => (n.attribs && n.attribs[k]) || '';
    const textOf = (n) => n.type === 'text' ? n.data : ['script', 'style'].includes(tag(n)) ? '' : (n.children || []).map(textOf).join('');
    const up = (n, ok) => { while (n && !ok(n)) n = n.parent; return n || null; };
    // what is not read aloud: note numbers in the text, and notes that stand in the same chapter
    const quiet = new Set(), links = [], ids = new Map(), order = new Map();
    const look = (n) => {
      if (n.type === 'text') return;
      const t = tag(n), id = attr(n, 'id') || attr(n, 'name');
      order.set(n, order.size);
      if (id && !ids.has(id)) ids.set(id, n);
      if ((NOTE.has(t) || t === 'ol' || t === 'ul') && Spoken.namedNote(attr(n, 'epub:type'), attr(n, 'role'), attr(n, 'class'), attr(n, 'id'))) quiet.add(n);
      if (t === 'a' && attr(n, 'href').includes('#')) links.push(n);
      (n.children || []).forEach(look);
    };
    look(root);
    const hasSup = (n) => tag(n) === 'sup' || (n.children || []).some(hasSup);
    for (const a of links) {
      const label = textOf(a), mark = Spoken.noteMark(label);
      if (!mark) continue;
      let id = attr(a, 'href').split('#').slice(1).join('#'); try { id = decodeURIComponent(id); } catch { /* as written */ }
      const target = ids.get(id), note = target && up(target, (x) => NOTE.has(tag(x)));
      const inside = note && up(a, (x) => x === note);
      const found = note && !inside && order.get(note) > order.get(a) && Spoken.startsWithMark(textOf(note), mark);
      const home = up(a.parent, (x) => BLOCK.has(tag(x))) || root;
      let front = '', hit = false;
      const before = (n) => { if (hit) return; if (n === a) { hit = true; return; } if (n.type === 'text') front += n.data; else (n.children || []).forEach(before); };
      before(home);
      const sup = up(a, (x) => tag(x) === 'sup');
      const named = /noteref|footnote-?ref|fnref|footnote-?anchor/i.test(attr(a, 'epub:type') + ' ' + attr(a, 'role') + ' ' + attr(a, 'class'));
      if (!(named || sup || hasSup(a) || /^[¹²³⁰⁴-⁹]+$/.test(label.trim()) || (found && front.trim()) || Spoken.besideWord(label, front))) continue;
      quiet.add(sup && Spoken.noteMark(textOf(sup)) ? sup : a);
      if (found) quiet.add(note);
    }
    const out = []; let buf = '', map = [], pos = 0, block = null;
    const flush = () => { for (const [x, y] of Spoken.speechCuts(buf)) out.push({ s: map[x], e: map[y - 1] + 1, t: buf.slice(x, y) }); buf = ''; map = []; };
    const walk = (n, b, silent) => {
      if (n.type === 'text') {
        const clean = n.data.replace(/[\u00AD\r]/g, '');
        if (!silent) {
          if (b !== block) { flush(); block = b; }
          for (let k = 0; k < clean.length; k++) { buf += /\s/.test(clean[k]) ? ' ' : clean[k]; map.push(pos + k); }
        }
        pos += clean.length;
        return;
      }
      const name = tag(n);
      if (name === 'script' || name === 'style') return;
      (n.children || []).forEach((c) => walk(c, BLOCK.has(name) ? n : b, silent || quiet.has(n)));
    };
    walk(root, null, false);
    flush();
    return out;
  },
  excerpt(token, chapter, offset) {
    const s = sessions.get(token); if (!s) return '';
    const t = s.index.texts[chapter] || '';
    return t.slice(Math.min(Math.max(offset, 0), t.length), offset + 90).replace(/\s+/g, ' ').trim();
  },
  ...mapApi(places, lib, sessions),
  savePosition(id, location, progress, page, pages, end) { lib.savePosition(id, location, progress, page, pages, end); },
  elsewhere(id) { return lib.elsewhere(id); },
  bookData(id) { const d = lib.bookData(id); return { bookmarks: d.bookmarks, highlights: d.highlights }; },
  addBookmark(bookId, location, title) { lib.addBookmark(bookId, location, title); },
  removeBookmark(id) { const m = lib.removeBookmark(id); const b = m && lib.book(m.bookId); if (b) sync.tombBookmark(b.fingerprint, m); },
  addHighlight(h) { lib.addHighlight(h); },
  updateHighlight(id, patch) { lib.updateHighlight(id, patch); },
  removeHighlight(id) { const h = lib.removeHighlight(id); const b = h && lib.book(h.bookId); if (b) sync.tombHighlight(b.fingerprint, h); },
  addHistory(bookId, pos, ms) { lib.addHistory(bookId, pos, ms); },
  highlightsText(id) { const b = lib.book(id); return b ? { name: HText.fileName(b), text: HText.build(b, lib.state.highlights.filter((x) => x.bookId === id)) } : null; },
  setSettings(patch) { delete patch.reader; Object.assign(lib.state.settings, patch); lib.changed('settings'); },
  addShelf(name) { lib.addShelf(name); },
  removeShelf(id) { const s = lib.state.shelves.find((x) => x.id === id); if (s) sync.tombShelf(s.name); lib.removeShelf(id); },
  setShelf(bookId, shelfId, on) { lib.setShelf(bookId, shelfId, on); },
  addFonts(files) { const n = files.filter((f) => lib.addFontFile(f)).length; lib.changed('fonts'); return n; },
  removeFamily(name) { lib.removeFamily(name); lib.changed('fonts'); },
  kindleImport(file) { const r = Kindle.importClippings(lib, file); return r; },
  // sync
  googleBegin() { return sync.google.begin(); },
  async googlePoll(dev) {
    try { const email = await sync.google.poll(dev); if (email) { lib.state.sync.mode = 'google'; lib.changed('sync'); } return { email, interval: dev.interval }; }
    catch (e) { if (e.network) return { email: null, interval: dev.interval }; throw e; }
  },
  googleSignOut() { sync.google.signOut(); },
  setSyncFiles(on) { lib.state.sync.files = on; lib.changed('sync'); },
  syncRun() { return api._sync || (api._sync = sync.run().then((r) => r.text).finally(() => { api._sync = null; })); },
  // Goodreads
  goodreadsState: () => gr.state(),
  goodreadsSync: () => gr.sync(),
  goodreadsSignOut: () => gr.signOut(),
  goodreadsClosed() { grClosed = true; },
  // dictionary and notebook
  async dictLookup(text, id) { const e = (await dictFor(id)).lookup(text); return e ? { headword: e.headword, short: Dictionary.shorten(e.meaning), lines: Dictionary.lines(e.meaning) } : null; },
  vocabList: () => vocab.list(),
  vocabAdd(text, meaning, bookId) { if (!qualifies(text)) return false; vocab.add(text, meaning, lib.book(bookId)); return true; },
  vocabEdit(id, meaning) { vocab.edit(id, meaning); },
  vocabRemove(id) { vocab.remove(id); },
  vocabCsv: () => vocab.csv(),
  flush() { lib.flush(); },
};

/** Called from Swift; arguments and result travel as JSON. */
globalThis.papyrio = async (name, json) => {
  const fn = api[name];
  if (!fn) return JSON.stringify({ error: T('Bilinmeyen çağrı: ', 'Unknown call: ', 'Llamada desconocida: ') + name });
  try { const v = await fn(...JSON.parse(json)); return JSON.stringify({ value: v === undefined ? null : v }); }
  catch (e) { console.error(name, e && e.stack); return JSON.stringify({ error: (e && e.message) || String(e) }); }
};
globalThis.papyrioReady = true;
