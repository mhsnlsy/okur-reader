'use strict';
// Goodreads library of the signed-in member. Goodreads shows a bot check to plain HTTP clients, so the shelves are read in a real browser
// window (its own persistent session): the person signs in on Goodreads' own page (Papyrio never sees the password), the account is recognised
// and the shelf pages are read once the list is on screen. These books are kept apart from the Papyrio library.
const { T, plural } = require('../engine/lang');
const { BrowserWindow, session } = require('electron');
const fs = require('fs');
const path = require('path');

const SHELVES = ['read', 'currently-reading', 'to-read'];
const LABEL = { read: T('Okundu', 'Read', 'Leídos'), 'currently-reading': T('Okunuyor', 'Reading', 'Leyendo'), 'to-read': T('Okunacak', 'To read', 'Por leer') };
const PART = 'persist:goodreads';
const SIGN_IN = 'https://www.goodreads.com/user/sign_in';
const shelfUrl = (id, shelf, page) => `https://www.goodreads.com/review/list/${id}?shelf=${shelf}&per_page=100&page=${page}&view=table&sort=date_added&order=d`;

// The member's id: the "My Books" link of the page header points at /review/list/<id>.
const FIND_ID = `(function(){if(!/(^|\\.)goodreads\\.com$/.test(location.hostname))return '';if(location.pathname.indexOf('sign_in')>=0||location.pathname.indexOf('sign_up')>=0)return '';var a=document.querySelector("a[href*='/review/list/']");if(!a)return '';var m=(a.getAttribute('href')||'').match(/\\/review\\/list\\/(\\d+)/);return m?m[1]:'';})()`;

// Runs inside the shelf page. Every cell is optional: a missing cell stays empty (nothing is invented).
function extractInPage(shelf) {
  const text = (e) => (e ? e.textContent.replace(/\s+/g, ' ').trim() : '');
  const cell = (r, c) => r.querySelector('td.field.' + c);
  const value = (r, c) => text(cell(r, c) && cell(r, c).querySelector('.value'));
  const day = (s) => { const t = Date.parse(s); return isNaN(t) ? 0 : t; };
  const STARS = { 'did not like it': 1, 'it was ok': 2, 'liked it': 3, 'really liked it': 4, 'it was amazing': 5 };
  const rows = [...document.querySelectorAll('tr.bookalike, tr[id^=review_]')];
  if (!rows.length) {
    const body = document.body ? document.body.innerText : '';
    if (document.querySelector('#booksBody, table#books, .noResults, #noBooksMessage') || /No matching items/i.test(body)) return { items: [], kind: 'empty' };
    if (document.querySelector("form[action*='sign_in']") || /sign in/i.test(document.title)) return { items: [], kind: 'signin' };
    return { items: [], kind: 'unknown' };
  }
  const items = [];
  for (const r of rows) {
    const a = cell(r, 'title') && cell(r, 'title').querySelector("a[href*='/book/show/']");
    if (!a) continue;
    const id = Number(((a.getAttribute('href') || '').match(/\/book\/show\/(\d+)/) || [])[1]);
    const title = (a.getAttribute('title') || [...a.childNodes].filter((n) => n.nodeType === 3).map((n) => n.textContent).join('') || text(a)).trim();
    if (!id || !title) continue;
    const img = (cell(r, 'cover') && cell(r, 'cover').querySelector('img') || {}).src || '';
    const rating = cell(r, 'rating') && cell(r, 'rating').querySelector('span.staticStars');
    const authorRaw = value(r, 'author').replace(/\s*\*$/, '');
    const parts = authorRaw.split(',');
    const dr = cell(r, 'date_read') && cell(r, 'date_read').querySelector('span.date_read_value');
    const da = cell(r, 'date_added') && cell(r, 'date_added').querySelector('span');
    items.push({
      bookId: id, title, shelf,
      author: parts.length === 2 ? parts[1].trim() + ' ' + parts[0].trim() : authorRaw,
      isbn: value(r, 'isbn'), isbn13: value(r, 'isbn13'),
      cover: /^https?:/.test(img) && !/nophoto/.test(img) ? img.replace(/\._S[XY]\d+_/, '') : '',
      avg: parseFloat(value(r, 'avg_rating')) || 0,
      my: rating ? STARS[(rating.getAttribute('title') || '').trim().toLowerCase()] || 0 : 0,
      readAt: dr ? day(text(dr)) : 0, addedAt: da ? day(da.getAttribute('title') || text(da)) : 0,
      pages: parseInt(value(r, 'num_pages').replace(/[^0-9]/g, ''), 10) || 0,
      published: (value(r, 'date_pub').match(/(\d{4})\s*$/) || [])[1] || '',
      link: 'https://www.goodreads.com/book/show/' + id,
    });
  }
  return { items, kind: 'rows' };
}

// Which expected page is on screen and is its list there yet? ('late' hands over any page that shows books, so a changed layout is reported, not waited for)
const readyScript = (expect, late) => `(function(){var d=document;if(location.href.indexOf(${JSON.stringify(expect)})<0)return false;return !!(d.querySelector('tr.bookalike')||d.querySelector('#booksBody')||(d.body&&/No matching items/i.test(d.body.innerText))||location.href.indexOf('sign_in')>0||(${late ? 'true' : 'false'}&&d.querySelector("a[href*='/book/show/']")));})()`;

const same = (a, b) => ['title', 'author', 'isbn', 'isbn13', 'cover', 'avg', 'my', 'shelf', 'readAt', 'addedAt', 'pages', 'published'].every((k) => a[k] === b[k]);

// Compares what is stored with what the shelves returned. Books of a shelf that could not be read are left alone, so a failure never deletes anything.
function plan(existing, fetched, readShelves) {
  const seen = new Map();
  for (const f of fetched) if (!seen.has(f.bookId)) seen.set(f.bookId, f);
  const old = new Map(existing.map((b) => [b.bookId, b]));
  const upserts = []; let added = 0, updated = 0;
  for (const [id, f] of seen) { const o = old.get(id); if (!o) { added++; upserts.push(f); } else if (!same(o, f)) { updated++; upserts.push(f); } }
  const removed = existing.filter((b) => readShelves.has(b.shelf) && !seen.has(b.bookId)).map((b) => b.bookId);
  return { upserts, added, updated, removed };
}

class Goodreads {
  constructor(dir, parent) {
    this.file = path.join(dir, 'goodreads.json');
    this.parent = parent; // () => BrowserWindow | null
    this.running = false;
    this.data = { userId: '', lastAt: 0, status: '', message: '', changed: 0, books: [] };
    try { this.data = Object.assign(this.data, JSON.parse(fs.readFileSync(this.file, 'utf8'))); } catch (e) { /* first run */ }
  }
  save() { const t = this.file + '.tmp'; fs.writeFileSync(t, JSON.stringify(this.data)); fs.renameSync(t, this.file); }
  state() { const d = this.data; return { userId: d.userId, profileUrl: d.userId ? 'https://www.goodreads.com/user/show/' + d.userId : '', lastAt: d.lastAt, status: d.status, message: d.message, changed: d.changed, running: this.running, books: d.books }; }

  async signOut() {
    const s = session.fromPartition(PART);
    await s.clearStorageData(); await s.clearCache();
    this.data = { userId: '', lastAt: 0, status: '', message: '', changed: 0, books: [] };
    this.save();
    return this.state();
  }

  window() {
    const s = session.fromPartition(PART);
    // a normal Chrome identity for this window: Electron's own name in the user agent makes some pages show another layout
    s.setUserAgent(s.getUserAgent().replace(/\s(Okur|Papyrio|Electron)\/\S+/g, ''));
    const bw = new BrowserWindow({ width: 1000, height: 820, title: 'Goodreads', parent: this.parent() || undefined, show: true,
      webPreferences: { partition: PART, contextIsolation: true, nodeIntegration: false, sandbox: true } });
    bw.on('page-title-updated', (e) => e.preventDefault());
    return bw;
  }

  async waitFor(bw, script, ms, step = 1000) {
    const end = Date.now() + ms;
    while (Date.now() < end) {
      if (bw.isDestroyed()) return null;
      await new Promise((r) => setTimeout(r, step));
      try { const v = await bw.webContents.executeJavaScript(script); if (v) return v; } catch (e) { /* page is loading */ }
    }
    return null;
  }

  // Signs in when needed, then reads the three shelves. Returns the new state; `error` explains a failure.
  async sync() {
    if (this.running) return Object.assign(this.state(), { error: T('Zaten çalışıyor', 'Already running', 'Ya está en marcha') });
    this.running = true;
    const bw = this.window();
    const title = (t) => { if (!bw.isDestroyed()) bw.setTitle('Goodreads — ' + t); };
    try {
      if (!this.data.userId) {
        title(T('hesabınla giriş yap', 'sign in with your account', 'inicia sesión con tu cuenta'));
        bw.loadURL(SIGN_IN);
        const id = await this.waitFor(bw, FIND_ID, 15 * 60000, 1500);
        if (!id) return Object.assign(this.state(), { error: T('Giriş tamamlanmadı.', 'Sign-in wasn\'t completed.', 'No se completó el inicio de sesión.') });
        this.data.userId = String(id); this.save();
      }
      const fetched = [], read = new Set(); let failure = '';
      for (const shelf of SHELVES) {
        let ok = true; const got = [];
        for (let page = 1; page <= 30; page++) {
          title(T(`${LABEL[shelf]} rafı okunuyor (sayfa ${page}) — doğrulama isterse tamamla`, `reading the “${LABEL[shelf]}” shelf (page ${page}) — complete the verification if asked`, `leyendo la estantería “${LABEL[shelf]}” (página ${page}); completa la verificación si te la piden`));
          bw.loadURL(shelfUrl(this.data.userId, shelf, page));
          const expect = `shelf=${shelf}&per_page=100&page=${page}&`;
          const t0 = Date.now(); let r = null;
          while (Date.now() - t0 < 180000) {
            const ready = await this.waitFor(bw, readyScript(expect, Date.now() - t0 > 25000), 5000, 1000);
            if (bw.isDestroyed()) break;
            if (ready) { r = await bw.webContents.executeJavaScript(`(${extractInPage.toString()})(${JSON.stringify(shelf)})`); break; }
          }
          if (!r) { failure = T(`${LABEL[shelf]} rafı yüklenmedi`, `The “${LABEL[shelf]}” shelf didn't load`, `No se cargó la estantería “${LABEL[shelf]}”`); ok = false; break; }
          if (r.kind === 'signin') { failure = T('Goodreads oturumu kapanmış; Ayarlar’dan çıkış yapıp yeniden giriş yap', 'Your Goodreads session ended; sign out and sign in again', 'Tu sesión de Goodreads ha caducado; cierra la sesión y vuelve a iniciarla'); ok = false; break; }
          if (r.kind === 'unknown') { failure = T(`${LABEL[shelf]} rafı okunamadı (sayfa biçimi tanınmadı)`, `The “${LABEL[shelf]}” shelf couldn't be read (page layout not recognized)`, `No se pudo leer la estantería “${LABEL[shelf]}” (no se reconoce el diseño de la página)`); ok = false; break; }
          got.push(...r.items);
          title(T(`${LABEL[shelf]}: ${got.length} kitap okundu`, `${LABEL[shelf]}: ${plural(got.length, 'book')} read`, `${LABEL[shelf]}: ${plural(got.length, 'libro', 'libros')} leídos`));
          if (r.items.length < 20) break;
          await new Promise((x) => setTimeout(x, 1200));
        }
        if (ok) { fetched.push(...got); read.add(shelf); } else break;
      }
      const d = this.data;
      if (!read.size || (!fetched.length && d.books.length)) {
        d.status = 'error'; d.message = failure || T('Raflar boş döndü; kayıtlı veriler korundu.', 'The shelves came back empty; your saved data was kept.', 'Las estanterías llegaron vacías; se conservaron los datos guardados.'); d.changed = 0; this.save();
        return Object.assign(this.state(), { error: d.message });
      }
      const p = plan(d.books, fetched, read);
      const byId = new Map(d.books.map((b) => [b.bookId, b]));
      for (const u of p.upserts) byId.set(u.bookId, u);
      for (const id of p.removed) byId.delete(id);
      d.books = [...byId.values()];
      const parts = [];
      if (p.added) parts.push(T(`${p.added} yeni kitap`, `${plural(p.added, 'new book')}`, `${plural(p.added, 'libro nuevo', 'libros nuevos')}`));
      if (p.updated) parts.push(T(`${p.updated} kitap güncellendi`, `${plural(p.updated, 'book')} updated`, `actualizados: ${plural(p.updated, 'libro', 'libros')}`));
      if (p.removed.length) parts.push(T(`${p.removed.length} kitap raflardan çıktı`, `${plural(p.removed.length, 'book')} left the shelves`, `quitados de las estanterías: ${plural(p.removed.length, 'libro', 'libros')}`));
      d.message = (parts.length ? parts.join(', ') : T('Değişiklik yok', 'No changes', 'Sin cambios')) + (failure ? '. ' + failure : '');
      d.status = failure ? 'partial' : 'ok'; d.lastAt = Date.now(); d.changed = p.added + p.updated + p.removed.length; this.save();
      return this.state();
    } finally {
      this.running = false;
      if (!bw.isDestroyed()) bw.close();
    }
  }
}

module.exports = { Goodreads, plan, extractInPage, SHELVES, LABEL };
