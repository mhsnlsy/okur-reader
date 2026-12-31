'use strict';
const { app, BrowserWindow, protocol, ipcMain, dialog, shell, Menu, nativeTheme } = require('electron');
const path = require('path');
// The language macOS asks for (System Settings, or the language chosen for this app). It must be known before the engine loads.
const LANG = process.env.OKUR_LANG || ((/^(tr|es)\b/i.exec((app.getPreferredSystemLanguages()[0] || '').replace('_', '-')) || [])[1] || 'en').toLowerCase();
globalThis.PAPYRIO_LANG = LANG;
const fs = require('fs');
const os = require('os');
const E = require('../engine');
const { T } = require('../engine/lang');
const { Library } = require('./library');
const { Sync } = require('./sync');
const Kindle = require('./kindle');
const HText = require('./highlightstext');
const { BookPlaces, mapApi } = require('./places');
const { Goodreads } = require('./goodreads');
const { Dictionary } = require('./dictionary');
const PdfExport = require('./pdfexport');
const { Vocab, qualifies } = require('./vocab');

protocol.registerSchemesAsPrivileged([{ scheme: 'okur', privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: true, stream: true } }]);

const ROOT = path.join(__dirname, '..', '..');
const UI = path.join(__dirname, '..', 'renderer');
const ASSETS = path.join(ROOT, 'assets');
const PDFJS = path.join(ROOT, 'node_modules', 'pdfjs-dist');

let lib, sync, places, win;
const sessions = new Map(); // token -> reading session of an open reflowable book
let tokenSeq = 1;

const MIME = { html: 'text/html', js: 'text/javascript', mjs: 'text/javascript', css: 'text/css', json: 'application/json', svg: 'image/svg+xml', png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', ttf: 'font/ttf', otf: 'font/otf', pdf: 'application/pdf', woff2: 'font/woff2', map: 'application/json' };
const mimeFor = (p) => MIME[path.extname(p).slice(1).toLowerCase()] || E.Paths.mimeOf(p);

function respond(mime, data, status = 200) {
  if (data === null || data === undefined) return new Response('Not found', { status: 404 });
  return new Response(data, { status, headers: { 'content-type': mime + (mime.startsWith('text/') || mime.includes('javascript') ? '; charset=utf-8' : ''), 'access-control-allow-origin': '*', 'cache-control': 'no-store' } });
}
function inside(base, rel) {
  const p = path.normalize(path.join(base, rel));
  return p.startsWith(base + path.sep) || p === base ? p : null;
}
function readIf(p) { try { return p && fs.existsSync(p) && fs.statSync(p).isFile() ? fs.readFileSync(p) : null; } catch (e) { return null; } }

function chapterPage(sess, p, data) {
  const r = sess.config.reader;
  const bg = r.backgroundImage ? `/_bg/${encodeURIComponent(r.backgroundImage)}` : null;
  return E.Html.process(data, sess.book.xhtml, p, {
    useBookCss: r.useBookCss, overrideBook: r.userOverridesBook, hyphenate: r.hyphenation, language: sess.book.meta.language,
    userCss: E.Css.user(r, sess.config.styles, bg), fontCss: E.Css.fontFaces(lib.fontDefinitions()), visited: sess.visited, bridge: true,
  });
}

async function handle(request) {
  const url = new URL(request.url);
  const pathname = decodeURIComponent(url.pathname).replace(/^\/+/, '');
  try {
    if (pathname.startsWith('ui/')) return respond(mimeFor(pathname), readIf(inside(UI, pathname.slice(3))));
    if (pathname.startsWith('_reader/')) return respond(mimeFor(pathname), readIf(inside(path.join(ASSETS, 'reader'), pathname.slice(8))));
    if (pathname.startsWith('map/')) return respond(mimeFor(pathname), readIf(inside(path.join(ASSETS, 'map'), pathname.slice(4))));
    if (pathname.startsWith('_fonts/')) return respond(mimeFor(pathname), readIf(inside(path.join(ASSETS, 'fonts'), pathname.slice(7))));
    if (pathname.startsWith('_userfont/')) return respond(mimeFor(pathname), readIf(inside(lib.fontDir, pathname.slice(10))));
    if (pathname.startsWith('_bg/')) return respond(mimeFor(pathname), readIf(inside(lib.bgDir, pathname.slice(4))));
    if (pathname.startsWith('pdfjs/')) return respond(mimeFor(pathname), readIf(inside(PDFJS, pathname.slice(6))));
    if (pathname.startsWith('cover/')) return respond('image/jpeg', readIf(inside(lib.coverDir, pathname.slice(6))));
    if (pathname.startsWith('pdf/')) {
      const b = lib.book(Number(pathname.slice(4).replace(/\.pdf$/, '')));
      return respond('application/pdf', b ? readIf(lib.bookFile(b)) : null);
    }
    if (pathname.startsWith('book/')) {
      const rest = pathname.slice(5);
      const slash = rest.indexOf('/');
      const sess = sessions.get(rest.slice(0, slash));
      if (!sess) return respond('text/plain', null);
      const p = rest.slice(slash + 1);
      const data = sess.book.read(p);
      if (data && sess.chapterSet.has(p)) return respond('text/html', chapterPage(sess, p, data));
      return respond(sess.book.mime(p), data);
    }
  } catch (e) { console.error('protocol error', pathname, e); }
  return respond('text/plain', null);
}

// ---------------------------------------------------------------- API
const api = {
  snapshot() {
    const s = lib.state;
    return {
      books: s.books, shelves: s.shelves, bookShelves: s.bookShelves, settings: s.settings, times: lib.readingTimes(), history: s.history, profiles: s.profiles,
      sync: { folder: s.sync.folder, files: s.sync.files, deviceName: s.sync.deviceName, last: s.sync.last, lastResult: s.sync.lastResult, mode: sync.mode, google: { signedIn: sync.google.signedIn, email: sync.google.email, ready: sync.google.ready } },
      families: lib.families(), userFamilies: [...new Set(lib.userFonts().map((f) => lib.familyName(f)))], backgrounds: lib.backgrounds(), meta: { STYLE_TYPES: E.Settings.STYLE_TYPES, PALETTES: E.Settings.PALETTES }, platform: process.platform, version: app.getVersion(),
    };
  },
  async pickBooks() {
    const r = await dialog.showOpenDialog(win, { title: T('Kitap seç', 'Choose books', 'Elegir libros'), properties: ['openFile', 'multiSelections'], filters: [{ name: T('Kitaplar ve belgeler', 'Books and documents', 'Libros y documentos'), extensions: ['epub', 'mobi', 'azw', 'azw3', 'prc', 'pdf', 'docx', 'doc', 'rtf', 'txt', 'html', 'htm'] }] });
    return r.canceled ? null : api.importPaths(r.filePaths);
  },
  /** The "vurgular ve notlar" text of a book (built on demand; it is not a library item). */
  highlightsText(id) { const b = lib.book(id); return b ? { name: HText.fileName(b), text: HText.build(b, lib.state.highlights.filter((x) => x.bookId === id)) } : null; },
  async saveHighlightsText(id) {
    const b = lib.book(id); if (!b) return null;
    const r = await dialog.showSaveDialog(win, { defaultPath: HText.fileName(b), filters: [{ name: T('Metin', 'Text', 'Texto'), extensions: ['txt'] }] });
    if (r.canceled || !r.filePath) return null;
    fs.writeFileSync(r.filePath, HText.build(b, lib.state.highlights.filter((x) => x.bookId === id)), 'utf8');
    return r.filePath;
  },
  /** macOS share sheet; elsewhere the caller copies the text. */
  shareText(text) { if (process.platform !== 'darwin') return false; const { ShareMenu } = require('electron'); new ShareMenu({ texts: [String(text)] }).popup(); return true; },
  kindleFind() { return Kindle.findKindle(); },
  /** Imports a Kindle "My Clippings.txt": the given file, the one on a connected Kindle, or one the user picks. */
  async kindleImport(file) {
    let f = file || Kindle.findKindle();
    if (!f) {
      const r = await dialog.showOpenDialog(win, { title: T('Kindle’daki My Clippings.txt dosyasını seç', 'Choose the file My Clippings.txt on the Kindle', 'Elige el archivo My Clippings.txt del Kindle'), properties: ['openFile'], filters: [{ name: 'My Clippings', extensions: ['txt'] }] });
      if (r.canceled) return null;
      f = r.filePaths[0];
    }
    try { return Object.assign(Kindle.importClippings(lib, f), { file: f }); } catch (e) { return { error: e.message }; }
  },
  async pickFolder() {
    const r = await dialog.showOpenDialog(win, { title: T('Klasörden kitap ekle', 'Add books from a folder', 'Añadir libros de una carpeta'), properties: ['openDirectory'] });
    return r.canceled ? null : api.importPaths(r.filePaths);
  },
  async importPaths(paths) {
    const res = await lib.importPaths(paths);
    for (const id of res.added) { const b = lib.book(id); if (b) delete sync.state.tomb.books[b.fingerprint]; }
    return res;
  },
  removeBook(id) {
    const b = lib.book(id);
    if (!b) return;
    sync.tombBook(b.fingerprint);
    lib.removeBook(id);
  },
  updateBook(id, patch) { const allowed = {}; for (const k of ['readingStatus', 'title', 'author', 'totalPages']) if (k in patch) allowed[k] = patch[k]; lib.update(id, allowed); },
  saveCover(id, dataUrl) {
    const b = lib.book(id);
    if (!b) return;
    const m = /^data:image\/\w+;base64,(.+)$/.exec(dataUrl);
    if (m && lib.saveCover(b.fingerprint, Buffer.from(m[1], 'base64'))) lib.update(id, { coverUri: lib.coverFile(b.fingerprint) });
  },
  // reading
  openBook(id) {
    const b = lib.book(id);
    if (!b) throw new Error(T('Kitap bulunamadı', 'The book was not found', 'No se encontró el libro'));
    lib.opened(id);
    const data = lib.bookData(id);
    const base = { id: b.id, type: b.fileType, title: b.title, author: b.author, location: b.location, language: b.language, ...data };
    if (b.fileType === 'PDF') return Object.assign(base, { pdf: `okur://local/pdf/${b.id}.pdf` });
    const book = E.openReflow(lib.bookFile(b), b.fileType);
    const index = E.TextIndex.build(book);
    const token = String(tokenSeq++);
    const config = lib.state.settings.reader;
    sessions.set(token, { token, id, book, index, config: E.Settings.normalize(config), visited: new Set(b.visited.split('\n').filter((x) => x.trim())), chapterSet: new Set(book.chapters) });
    // a search for places that was cut short goes on as soon as the book is open again
    if (b.fileType === 'EPUB') places.resume(b, index);
    const anchors = index.anchors.map((m) => Object.fromEntries(m));
    return Object.assign(base, {
      token, chapters: book.chapters, toc: book.toc.map((e) => { const r = index.resolve(e.href); return r ? { title: e.title, depth: e.depth, location: `${r[0]}:${r[1]}` } : null; }).filter(Boolean),
      starts: index.starts, anchors, lengths: index.texts.map((t) => t.length), meta: book.meta, fonts: lib.fontDefinitions(),
    });
  },
  closeBook(token) { const s = sessions.get(token); if (s) { try { s.book.close(); } catch (e) { /* ignore */ } sessions.delete(token); } },
  async grab(rect) { const img = await win.webContents.capturePage(rect); return 'data:image/jpeg;base64,' + img.toJPEG(90).toString('base64'); },
  setSessionConfig(token, config) { const s = sessions.get(token); if (s) s.config = E.Settings.normalize(config); },
  cssFor(token, config) {
    const s = sessions.get(token);
    const bg = config.reader.backgroundImage ? `/_bg/${encodeURIComponent(config.reader.backgroundImage)}` : null;
    return { css: E.Css.user(config.reader, config.styles, bg), fonts: E.Css.fontFaces(lib.fontDefinitions()), lang: s ? s.book.meta.language : '' };
  },
  setVisited(id, token, links) {
    lib.update(id, { visited: links.join('\n') });
    const s = sessions.get(token);
    if (s) s.visited = new Set(links);
  },
  search(token, query) {
    const s = sessions.get(token);
    if (!s) return [];
    return s.index.search(query).map((h) => ({ location: `${h.chapter}:${h.start}:${h.end}`, before: h.before, match: h.match, after: h.after, percent: Math.round(s.index.progress(h.chapter, h.start) * 100) }));
  },
  /** Text of the note behind a link, or null if it is an ordinary link. */
  footnote(token, chapter, href, hint) {
    const s = sessions.get(token);
    return s ? E.Notes.find(s.book, s.book.chapters[chapter], href, hint || {}) : null;
  },
  excerpt(token, chapter, offset) {
    const s = sessions.get(token);
    if (!s) return '';
    const t = s.index.texts[chapter] || '';
    return t.slice(Math.min(Math.max(offset, 0), t.length), Math.min(offset + 90, t.length)).replace(/\s+/g, ' ').trim();
  },
  savePosition(id, location, progress, page, pages, end) { lib.savePosition(id, location, progress, page, pages, end); },
  elsewhere(id) { return lib.elsewhere(id); },
  addBookmark(bookId, location, title) { return lib.addBookmark(bookId, location, title); },
  removeBookmark(id) { const m = lib.removeBookmark(id); const b = m && lib.book(m.bookId); if (m && b) sync.tombBookmark(b.fingerprint, m); },
  addHighlight(h) { return lib.addHighlight(h); },
  updateHighlight(id, patch) { lib.updateHighlight(id, patch); },
  removeHighlight(id) { const h = lib.removeHighlight(id); const b = h && lib.book(h.bookId); if (h && b) sync.tombHighlight(b.fingerprint, h); },
  bookData(id) { return lib.bookData(id); },
  setBookConfig(id, json) { lib.setBookConfig(id, json); },
  addHistory(bookId, pos, ms) { lib.addHistory(bookId, pos, ms); },
  // settings
  setSettings(patch) { Object.assign(lib.state.settings, patch); lib.state.settings.reader = E.Settings.normalize(lib.state.settings.reader); lib.changed('settings'); },
  addProfile(name, config) { return lib.addProfile(name, config); },
  removeProfile(id) { lib.removeProfile(id); },
  addShelf(name) { return lib.addShelf(name); },
  removeShelf(id) { const s = lib.state.shelves.find((x) => x.id === id); if (s) sync.tombShelf(s.name); lib.removeShelf(id); },
  setShelf(bookId, shelfId, on) { lib.setShelf(bookId, shelfId, on); },
  async pickFont() {
    const r = await dialog.showOpenDialog(win, { title: T('Yazı tipi ekle', 'Add a font', 'Añadir un tipo de letra'), properties: ['openFile', 'multiSelections'], filters: [{ name: T('Yazı tipleri', 'Fonts', 'Tipos de letra'), extensions: ['ttf', 'otf'] }] });
    if (r.canceled) return 0;
    const n = r.filePaths.filter((f) => lib.addFontFile(f)).length;
    lib.changed('fonts');
    return n;
  },
  removeFamily(name) { lib.removeFamily(name); lib.changed('fonts'); },
  async pickBackground() {
    const r = await dialog.showOpenDialog(win, { title: T('Arka plan resmi', 'Background picture', 'Imagen de fondo'), properties: ['openFile'], filters: [{ name: T('Resimler', 'Pictures', 'Imágenes'), extensions: ['jpg', 'jpeg', 'png', 'webp'] }] });
    return r.canceled ? null : lib.addBackgroundFile(r.filePaths[0]);
  },
  // sync
  async syncPick() {
    const r = await dialog.showOpenDialog(win, { title: T('Eşitleme klasörü', 'Sync folder', 'Carpeta de sincronización'), properties: ['openDirectory', 'createDirectory'], securityScopedBookmarks: true });
    if (r.canceled) return null;
    lib.state.sync.folder = r.filePaths[0];
    lib.state.sync.bookmark = (r.bookmarks || [])[0] || '';   // lets the sandboxed app open the folder again next time
    lib.changed('sync');
    return r.filePaths[0];
  },
  async googleBegin() { try { const d = await sync.google.begin(); if (!process.env.OKUR_NO_BROWSER) shell.openExternal(d.url); return d; } catch (e) { return { error: e.message }; } },
  async googlePoll(dev) {
    try { const email = await sync.google.poll(dev); if (email) { lib.state.sync.mode = 'google'; lib.changed('sync'); } return { email, interval: dev.interval }; } catch (e) { return e.network ? { retry: true, interval: dev.interval, note: e.message } : { error: e.message }; }
  },
  googleSignOut() { sync.google.signOut(); },
  syncSet(patch) { Object.assign(lib.state.sync, patch); lib.changed('sync'); },
  async syncRun() {
    try { return await sync.run(); } catch (e) { return { error: e.message }; }
  },
  async define(text) { if (win && process.platform === 'darwin') win.webContents.showDefinitionForSelection(); return true; },
  openExternal(url) { if (/^(https?|mailto):/i.test(url)) shell.openExternal(url); },
  revealBook(id) { const b = lib.book(id); if (b) shell.showItemInFolder(lib.bookFile(b)); },
  quit() { app.quit(); },
};

function createWindow() {
  pageReady = false;
  win = new BrowserWindow({
    width: 1180, height: 820, minWidth: 720, minHeight: 520, title: 'Papyrio', show: false,
    backgroundColor: nativeTheme.shouldUseDarkColors ? '#131110' : '#FAF7F1',
    titleBarStyle: process.platform === 'darwin' ? 'hiddenInset' : 'default',
    trafficLightPosition: { x: 18, y: 20 },
    webPreferences: { preload: path.join(__dirname, 'preload.js'), additionalArguments: ['--papyrio-lang=' + LANG], contextIsolation: true, nodeIntegration: false, sandbox: false, spellcheck: false },
  });
  win.once('ready-to-show', () => win.show());
  win.loadURL('okur://local/ui/index.html');
  win.webContents.setWindowOpenHandler(({ url }) => { api.openExternal(url); return { action: 'deny' }; });
  win.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('okur://')) { e.preventDefault(); api.openExternal(url); } });
  win.on('closed', () => { win = null; pageReady = false; farewell(); });
  win.webContents.on('did-finish-load', () => setTimeout(() => { pageReady = true; flushOpen(); }, 400));
  win.on('enter-full-screen', () => win && win.webContents.send('fullscreen', true));
  win.on('leave-full-screen', () => win && win.webContents.send('fullscreen', false));
}

function menu() {
  const mac = process.platform === 'darwin';
  const send = (c) => () => win && win.webContents.send('command', c);
  const template = [
    ...(mac ? [{ label: 'Papyrio', submenu: [{ role: 'about', label: T('Papyrio Hakkında', 'About Papyrio', 'Acerca de Papyrio') }, { type: 'separator' }, { label: T('Ayarlar…', 'Settings…', 'Ajustes…'), accelerator: 'Cmd+,', click: send('settings') }, { type: 'separator' }, { role: 'hide', label: T('Papyrio’yu Gizle', 'Hide Papyrio', 'Ocultar Papyrio') }, { role: 'hideOthers', label: T('Diğerlerini Gizle', 'Hide Others', 'Ocultar otros') }, { type: 'separator' }, { role: 'quit', label: T('Papyrio’dan Çık', 'Quit Papyrio', 'Salir de Papyrio') }] }] : []),
    { label: T('Dosya', 'File', 'Archivo'), submenu: [{ label: T('Kitap ekle…', 'Add books…', 'Añadir libros…'), accelerator: 'CmdOrCtrl+O', click: send('add') }, { label: T('Klasörden ekle…', 'Add from a folder…', 'Añadir de una carpeta…'), accelerator: 'CmdOrCtrl+Shift+O', click: send('addFolder') }, { label: T('Kindle vurgularını al…', 'Import Kindle highlights…', 'Importar resaltados del Kindle…'), click: send('kindle') }, { type: 'separator' }, { label: T('Şimdi eşitle', 'Sync now', 'Sincronizar ahora'), accelerator: 'CmdOrCtrl+Shift+S', click: send('sync') }, ...(mac ? [] : [{ type: 'separator' }, { role: 'quit', label: T('Çık', 'Quit', 'Salir') }])] },
    { label: T('Düzen', 'Edit', 'Edición'), submenu: [{ role: 'copy', label: T('Kopyala', 'Copy', 'Copiar') }, { role: 'selectAll', label: T('Tümünü seç', 'Select all', 'Seleccionar todo') }, { type: 'separator' }, { label: T('Kitapta ara', 'Search in the book', 'Buscar en el libro'), accelerator: 'CmdOrCtrl+F', click: send('find') }] },
    { label: T('Görünüm', 'Appearance', 'Apariencia'), submenu: [{ label: T('Kütüphane', 'Library', 'Biblioteca'), accelerator: 'CmdOrCtrl+L', click: send('library') }, { label: T('Okuma ayarları', 'Reading settings', 'Ajustes de lectura'), accelerator: 'CmdOrCtrl+T', click: send('quick') }, { type: 'separator' }, { label: T('Yakınlaştır / yazıyı büyüt', 'Zoom in / larger text', 'Acercar / texto más grande'), accelerator: 'CmdOrCtrl+=', registerAccelerator: false, click: send('zoomIn') }, { label: T('Uzaklaştır / yazıyı küçült', 'Zoom out / smaller text', 'Alejar / texto más pequeño'), accelerator: 'CmdOrCtrl+-', registerAccelerator: false, click: send('zoomOut') }, { label: T('PDF’i sayfaya sığdır', 'Fit the PDF to the page', 'Ajustar el PDF a la página'), accelerator: 'CmdOrCtrl+0', registerAccelerator: false, click: send('zoomFit') }, { type: 'separator' }, { label: T('PDF: sürekli kaydırma', 'PDF: continuous scroll', 'PDF: desplazamiento continuo'), accelerator: 'CmdOrCtrl+1', click: send('viewCont') }, { label: T('PDF: tek sayfa', 'PDF: single page', 'PDF: una página'), accelerator: 'CmdOrCtrl+2', click: send('viewSingle') }, { label: T('PDF: iki sayfa', 'PDF: two pages', 'PDF: dos páginas'), accelerator: 'CmdOrCtrl+3', click: send('viewTwo') }, { type: 'separator' }, { role: 'togglefullscreen', label: T('Tam ekran', 'Full Screen', 'Pantalla completa') }, ...(process.env.OKUR_DEV ? [{ role: 'toggleDevTools' }] : [])] },
    { label: T('Pencere', 'Window', 'Ventana'), submenu: [{ role: 'minimize', label: T('Küçült', 'Minimize', 'Minimizar') }, { role: 'zoom', label: T('Yakınlaştır', 'Zoom', 'Zoom') }, ...(mac ? [{ role: 'front', label: T('Hepsini öne getir', 'Bring All to Front', 'Traer todo al frente') }] : [])] },
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

// The user-data folder keeps its original name ("Okur") so that existing libraries, sync state and Goodreads sessions stay where they are.
app.setName(process.mas ? 'Papyrio' : 'Okur');   // the App Store version lives in its own sandbox and starts afresh
const dataDir = app.getPath('userData');
app.setName('Papyrio');
app.setPath('userData', dataDir);
if (process.env.OKUR_DATA) app.setPath('userData', process.env.OKUR_DATA);
// Files handed to the app by Finder ("Open with", double click, drag onto the Dock icon) or by the command line.
// macOS can deliver them before the window exists, so they wait in a queue until the page has loaded.
const BOOK_EXT = /\.(epub|mobi|azw3?|pdf|txt|rtf|html?|docx?)$/i;
const pendingOpen = [];
let pageReady = false;
function openFiles(list) {
  for (const f of list) if (f && BOOK_EXT.test(f)) pendingOpen.push(f);
  flushOpen();
}
function flushOpen() {
  if (!pendingOpen.length) return;
  // the app can stay alive in the Dock with its window closed: bring a window back, the queue is flushed when it has loaded
  if ((!win || win.isDestroyed()) && app.isReady()) { createWindow(); return; }
  if (!pageReady || !win || win.isDestroyed()) return;
  const paths = pendingOpen.splice(0);
  if (win.isMinimized()) win.restore();
  win.show(); win.focus();
  win.webContents.send('openFiles', paths);
}
app.on('open-file', (e, file) => { e.preventDefault(); openFiles([file]); });
if (!process.mas && !process.env.OKUR_SCRIPT && !app.requestSingleInstanceLock()) app.quit();
app.on('second-instance', (e, argv) => openFiles(argv.slice(1)));
openFiles(process.argv.slice(app.isPackaged ? 1 : 2));

app.whenReady().then(() => {
  require('electron').powerMonitor.on('shutdown', () => { leaving = true; });   // the system goes down: no waiting
  protocol.handle('okur', handle);
  lib = new Library(app.getPath('userData'));
  if (process.mas && lib.state.sync.bookmark) { try { app.startAccessingSecurityScopedResource(lib.state.sync.bookmark); } catch (e) { console.error('sync folder', e.message); } }
  places = new BookPlaces(lib, `PapyrioReader/${app.getVersion()} (Mac; https://github.com/mhsnlsy/okur-reader)`);
  lib.onRemove = (b) => places.forget(b.fingerprint);
  Object.assign(api, mapApi(places, lib, sessions));
  sync = new Sync(lib, process.platform === 'darwin' ? 'mac' : process.platform, places);
  sync.ensureDevice(os.hostname().replace(/\.local$/, '') || 'Mac');
  api.sync = sync;
  const gr = new Goodreads(app.getPath('userData'), () => win);
  api.goodreadsState = () => gr.state();
  api.goodreadsSync = () => gr.sync();
  api.goodreadsSignOut = () => gr.signOut();
  const DICTS = [['en-tr', T('İngilizce → Türkçe', 'English → Turkish', 'Inglés → Turco'), 'FreeDict (GPL)'], ['en-en', T('İngilizce → İngilizce', 'English → English', 'Inglés → Inglés'), 'Princeton WordNet 3.1'], ['es-en', T('İspanyolca → İngilizce', 'Spanish → English', 'Español → Inglés'), 'FreeDict (GPL) + Wiktionary (CC BY-SA)'],
    ['en-es', T('İngilizce → İspanyolca', 'English → Spanish', 'Inglés → Español'), 'Wiktionary (CC BY-SA 4.0)'], ['en-zh', T('İngilizce → Çince', 'English → Chinese', 'Inglés → Chino'), 'Wiktionary (CC BY-SA 4.0)'], ['en-fr', T('İngilizce → Fransızca', 'English → French', 'Inglés → Francés'), 'Wiktionary (CC BY-SA 4.0)'], ['en-de', T('İngilizce → Almanca', 'English → German', 'Inglés → Alemán'), 'Wiktionary (CC BY-SA 4.0)']];
  const dicts = new Map();
  const dictFor = (id) => { const k = DICTS.some((d) => d[0] === id) ? id : 'en-tr'; if (!dicts.has(k)) dicts.set(k, new Dictionary(path.join(__dirname, '..', '..', 'assets', 'dict', k + '.tsv'))); return dicts.get(k); };
  api.dictList = () => DICTS.map(([id, label, credit]) => ({ id, label, credit }));
  const vocab = new Vocab(app.getPath('userData'));
  api.dictLookup = (text, id) => { const e = dictFor(id).lookup(text); return e ? { headword: e.headword, meaning: e.meaning, short: Dictionary.shorten(e.meaning), lines: Dictionary.lines(e.meaning) } : null; };
  api.vocabList = () => vocab.list();
  api.vocabAdd = (text, meaning, bookId) => { const b = bookId ? lib.book(bookId) : null; return vocab.add(text, meaning, b); };
  api.vocabEdit = (id, meaning) => vocab.edit(id, meaning);
  api.vocabRemove = (id) => vocab.remove(id);
  api.vocabClear = () => vocab.clear();
  api.vocabQualifies = (text) => qualifies(text);
  api.vocabSaveCsv = async () => {
    const r = await dialog.showSaveDialog(win, { defaultPath: T('Sozcuk defteri.csv', 'Vocabulary.csv', 'Vocabulario.csv'), filters: [{ name: 'CSV', extensions: ['csv'] }] });
    if (r.canceled || !r.filePath) return null;
    fs.writeFileSync(r.filePath, vocab.csv(), 'utf8');
    return r.filePath;
  };
  api.vocabCsv = () => vocab.csv();
  /** The PDF with its highlights and text boxes written into the pages (and the chosen rotation). */
  api.pdfExport = async (id, rotation, file) => {
    const b = lib.book(id);
    if (!b || b.fileType !== 'PDF') return null;
    let target = file;
    if (!target) {
      const r = await dialog.showSaveDialog(win, { defaultPath: ((b.title || T('Kitap', 'Book', 'Libro')).replace(/[^\p{L}\p{N} ._-]/gu, '').trim() || T('Kitap', 'Book', 'Libro')) + T(' - notlu.pdf', ' - annotated.pdf', ' - con notas.pdf'), filters: [{ name: 'PDF', extensions: ['pdf'] }] });
      if (r.canceled || !r.filePath) return null;
      target = r.filePath;
    }
    try {
      const out = await PdfExport.exportPdf(lib.bookFile(b), lib.state.highlights.filter((x) => x.bookId === id && String(x.location).includes('@')), rotation, PdfExport.fontFile);
      fs.writeFileSync(target, out.bytes);
      return { file: target, marks: out.marks, boxes: out.boxes };
    } catch (e) { return { error: e.message }; }
  };
  lib.onChange((what) => { if (win && !win.isDestroyed()) win.webContents.send('changed', what); });
  ipcMain.handle('api', async (e, name, args) => {
    const fn = api[name];
    if (typeof fn !== 'function') throw new Error('Unknown call: ' + name);
    return fn(...(args || []));
  });
  ipcMain.on('fileLog', (e, m) => { if (process.env.OKUR_DEV) console.log('[renderer]', m); });
  ipcMain.handle('captureTest', async () => { const img = await win.webContents.capturePage(); return img.toPNG().toString('base64'); });
  menu();
  createWindow();
  app.on('activate', () => { if (!BrowserWindow.getAllWindows().length) createWindow(); });
  // test scripts: the App Store build only runs one that was put into the bundle itself
  if (process.env.OKUR_SCRIPT && (!process.mas || path.resolve(process.env.OKUR_SCRIPT).startsWith(process.resourcesPath + path.sep))) win.webContents.once('did-finish-load', () => setTimeout(() => require(process.env.OKUR_SCRIPT)({ win, api, lib, sync, app }), 800));
});
// Leaving with a book open: what was read since the last sync still goes out, but never keeps the app (or a shutdown) waiting for long.
const unsent = () => !!sync && sync.configured() && lib.state.books.some((b) => (b.movedAt || 0) > (lib.state.sync.last || 0));
async function farewell() {
  try { if (unsent()) await sync.run(); } catch (e) { console.error('sync', e.message); }
}
let leaving = false;
app.on('before-quit', (e) => {
  if (!lib) return;
  if (leaving) { lib.flush(); return; }
  leaving = true;
  e.preventDefault();
  const pause = (ms) => new Promise((r) => setTimeout(r, ms));
  (async () => {
    if (win && pageReady) await Promise.race([win.webContents.executeJavaScript('window.__flushPosition && window.__flushPosition()').catch(() => {}), pause(500)]);
    if (win && unsent()) win.hide();
    await Promise.race([farewell(), pause(6000)]);
    app.quit();
  })();
});
app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });
module.exports = { api };
