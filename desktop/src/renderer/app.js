import { highlightsTextDialog } from './core.js';
import { h, $, call, state, refresh, settings, setSettings, toast, menu, menuAt, dialog, confirmBox, field, toggle, segmented, slider, select, percent, dateText, durText, applyAppearance } from './core.js';
import { openReader, closeReader, readerOpen, readerCommand } from './reader.js';
import { fontsDialog } from './advanced.js';

const lib = $('#library');
const ui = { filter: 'ALL', shelf: null, query: '', selected: new Set(), picking: false };

if (/Mac/.test(navigator.platform)) document.body.classList.add('mac');

// ---------- covers ----------
const HUES = [24, 200, 340, 150, 270, 40, 10, 190];
function cover(b) {
  if (b.coverUri) return h('div', { class: 'cover' }, h('img', { src: `okur://local/cover/${b.fingerprint}.jpg`, loading: 'lazy', draggable: false }));
  let n = 0; for (const c of b.title) n = (n * 31 + c.charCodeAt(0)) >>> 0;
  const hue = HUES[n % HUES.length];
  return h('div', { class: 'cover ph', style: { background: `linear-gradient(160deg,hsl(${hue} 38% 38%),hsl(${hue + 20} 42% 24%))` } }, h('b', null, b.title), h('span', null, b.author));
}
const STATUS = { TO_READ: 'Okunacak', READING: 'Okunuyor', FINISHED: 'Bitti' };

// ---------- library ----------
function visibleBooks() {
  const s = state.snap, q = ui.query.trim().toLocaleLowerCase('tr');
  let list = s.books.filter((b) => {
    if (ui.filter !== 'ALL' && b.readingStatus !== ui.filter) return false;
    if (ui.shelf && !s.bookShelves.some((x) => x.bookId === b.id && x.collectionId === ui.shelf)) return false;
    return !q || (b.title + ' ' + b.author).toLocaleLowerCase('tr').includes(q);
  });
  const by = {
    RECENT: (a, c) => (c.lastOpenedAt || c.addedAt) - (a.lastOpenedAt || a.addedAt),
    ADDED: (a, c) => c.addedAt - a.addedAt,
    TITLE: (a, c) => a.title.localeCompare(c.title, 'tr'),
    AUTHOR: (a, c) => a.author.localeCompare(c.author, 'tr'),
    PROGRESS: (a, c) => c.progress - a.progress,
  }[settings().sort];
  return list.sort(by);
}

function renderLibrary() {
  const s = state.snap, st = settings();
  const books = visibleBooks();
  const top = h('div', { class: 'topbar drag' },
    h('div', { class: 'title' }, 'Kütüphane'),
    h('div', { class: 'search' }, h('input', { type: 'text', placeholder: 'Ara…', value: ui.query, onInput: (e) => { ui.query = e.target.value; renderBody(); } })),
    h('div', { class: 'spacer' }),
    h('button', { class: 'icon', title: 'Sıralama', onClick: (e) => menuAt(e.currentTarget, [['RECENT', 'Son okunan'], ['ADDED', 'Eklenme'], ['TITLE', 'Ad'], ['AUTHOR', 'Yazar'], ['PROGRESS', 'İlerleme']].map(([v, l]) => ({ label: l, on: st.sort === v, run: () => setSettings({ sort: v }).then(renderLibrary) }))) }, '⇅'),
    h('button', { class: 'icon', title: st.grid ? 'Liste görünümü' : 'Kapak görünümü', onClick: () => setSettings({ grid: !st.grid }).then(renderLibrary) }, st.grid ? '☰' : '▦'),
    h('button', { class: 'icon' + (ui.picking ? ' on' : ''), title: 'Birden çok kitap seç', onClick: () => { ui.picking = !ui.picking; ui.selected.clear(); renderLibrary(); } }, '☑'),
    h('button', { class: 'icon', title: 'Goodreads kütüphanesi', onClick: goodreadsOpen }, 'G'),
    h('button', { class: 'icon', title: 'Sözcük defteri', onClick: vocabDialog }, '📓'),
    h('button', { class: 'icon', title: 'Okuma istatistikleri', onClick: statsDialog }, '▥'),
    h('button', { class: 'icon', title: 'Eşitle', onClick: () => runSync(true) }, '⟳'),
    h('button', { class: 'icon', title: 'Ayarlar', onClick: openSettings }, '⚙'),
    h('button', { class: 'btn primary', onClick: (e) => menuAt(e.currentTarget, [{ label: 'Kitap seç…', run: addBooks }, { label: 'Klasörden ekle…', run: addFolder }]) }, '+ Kitap ekle'));
  const chips = h('div', { class: 'chips' },
    [['ALL', 'Tümü'], ['READING', 'Okunuyor'], ['TO_READ', 'Okunacak'], ['FINISHED', 'Bitti']].map(([v, l]) => h('button', { class: 'chip' + (ui.filter === v && !ui.shelf ? ' on' : ''), onClick: () => { ui.filter = v; ui.shelf = null; renderLibrary(); } }, l)),
    s.shelves.map((x) => h('button', { class: 'chip' + (ui.shelf === x.id ? ' on' : ''), onClick: () => { ui.shelf = ui.shelf === x.id ? null : x.id; renderLibrary(); }, onContextmenu: (e) => { e.preventDefault(); menu(e.clientX, e.clientY, [{ label: `“${x.name}” koleksiyonunu sil`, run: () => confirmBox('Koleksiyonu sil', `“${x.name}” silinsin mi? Kitaplar silinmez.`, 'Sil', () => call('removeShelf', x.id).then(refresh), true) }]); } }, '▤ ' + x.name)),
    h('button', { class: 'chip', onClick: newShelf }, '+ Koleksiyon'));
  const scroll = h('div', { class: 'scroll', id: 'libscroll' });
  lib.replaceChildren(top, chips, scroll);
  renderBody();
  if (ui.picking) lib.append(pickBar());
  function renderBody() {
    const list = visibleBooks();
    if (!s.books.length) {
      scroll.replaceChildren(h('div', { class: 'empty' }, h('h2', null, 'Kitaplığın boş'), h('p', null, 'EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT veya HTML dosyalarını bu pencereye sürükle, ya da kitap ekle düğmesini kullan.'), h('p', null, h('button', { class: 'btn primary', onClick: addBooks }, 'Kitap seç…'))));
      return;
    }
    if (!list.length) { scroll.replaceChildren(h('div', { class: 'empty' }, h('h2', null, 'Sonuç yok'), h('p', null, 'Aramana ya da filtrene uyan kitap bulunamadı.'))); return; }
    if (st.grid) {
      scroll.replaceChildren(h('div', { class: 'grid' }, list.map((b) => h('div', { class: 'card' + (ui.selected.has(b.id) ? ' sel' : ''), onClick: (e) => pick(e, b), onContextmenu: (e) => bookMenu(e, b) },
        h('div', { style: { position: 'relative' } }, ui.picking ? h('div', { class: 'tick' }, ui.selected.has(b.id) ? '✓' : '') : null, cover(b), b.progress > 0 ? h('div', { class: 'bar' }, h('i', { style: { width: percent(b.progress) } })) : null, b.readingStatus === 'FINISHED' ? h('div', { class: 'badge' }, 'Bitti') : (b.fileType !== 'EPUB' && b.fileType !== 'MOBI') ? h('div', { class: 'badge' }, b.fileType) : null),
        h('div', { class: 'meta' }, h('b', null, b.title), h('span', null, b.author || ' '))))));
    } else {
      scroll.replaceChildren(h('div', { class: 'list' }, list.map((b) => h('div', { class: 'row' + (ui.selected.has(b.id) ? ' sel' : ''), onClick: (e) => pick(e, b), onContextmenu: (e) => bookMenu(e, b) },
        ui.picking ? h('div', { class: 'tick static' }, ui.selected.has(b.id) ? '✓' : '') : null, cover(b), h('div', { class: 'grow' }, h('b', null, b.title), h('span', null, [b.author, b.fileType, STATUS[b.readingStatus], b.progress > 0 ? percent(b.progress) : ''].filter(Boolean).join(' · ')))))));
    }
  }
}


// ---------- selecting several books ----------
function pick(e, b) {
  if (!ui.picking && !(e.metaKey || e.ctrlKey || e.shiftKey)) { openBook(b); return; }
  if (!ui.picking) { ui.picking = true; ui.selected.clear(); }
  if (e.shiftKey && ui.last != null) {
    const ids = visibleBooks().map((x) => x.id), a = ids.indexOf(ui.last), z = ids.indexOf(b.id);
    if (a >= 0 && z >= 0) ids.slice(Math.min(a, z), Math.max(a, z) + 1).forEach((id) => ui.selected.add(id));
  } else if (ui.selected.has(b.id)) ui.selected.delete(b.id); else ui.selected.add(b.id);
  ui.last = b.id;
  const y = document.getElementById('libscroll') ? document.getElementById('libscroll').scrollTop : 0;
  renderLibrary();
  const sc = document.getElementById('libscroll'); if (sc) sc.scrollTop = y;
}
function pickBar() {
  const n = ui.selected.size, chosen = () => state.snap.books.filter((x) => ui.selected.has(x.id));
  const done = () => { ui.picking = false; ui.selected.clear(); renderLibrary(); };
  return h('div', { class: 'pickbar' },
    h('b', null, n ? `${n} kitap seçili` : 'Kitap seç'),
    h('button', { class: 'btn small', onClick: () => { visibleBooks().forEach((x) => ui.selected.add(x.id)); renderLibrary(); } }, 'Tümünü seç'),
    h('div', { class: 'spacer' }),
    h('button', { class: 'btn small', disabled: !n, onClick: (e) => menuAt(e.currentTarget, Object.entries(STATUS).map(([v, l]) => ({ label: l, run: async () => { for (const b of chosen()) await call('updateBook', b.id, { readingStatus: v }); await refresh(); toast(`${n} kitap “${l}” oldu`); done(); } }))) }, 'Durum'),
    h('button', { class: 'btn small', disabled: !n, onClick: (e) => {
      const shelves = state.snap.shelves;
      if (!shelves.length) { toast('Önce “+ Koleksiyon” ile bir koleksiyon oluştur'); return; }
      menuAt(e.currentTarget, shelves.map((x) => ({ label: x.name + ' koleksiyonuna ekle', run: async () => { for (const b of chosen()) await call('setShelf', b.id, x.id, true); await refresh(); toast(`${n} kitap “${x.name}” koleksiyonuna eklendi`); done(); } })));
    } }, 'Koleksiyon'),
    h('button', { class: 'btn small danger', disabled: !n, onClick: () => confirmBox('Kitapları kaldır', `${n} kitap kütüphaneden kaldırılsın mı? Yer imleri ve notlar da silinir. Eşitleme açıksa diğer cihazlardan da kaldırılır.`, 'Kaldır', async () => { for (const b of chosen()) await call('removeBook', b.id); await refresh(); done(); }, true) }, 'Kaldır'),
    h('button', { class: 'btn small primary', onClick: done }, 'Bitti'));
}

// ---------- reading statistics ----------
function statsDialog() {
  const s = state.snap, hist = s.history || [], byId = new Map(s.books.map((b) => [b.id, b]));
  const total = hist.reduce((a, x) => a + x.readingTime, 0);
  const day0 = new Date(); day0.setHours(0, 0, 0, 0);
  const days = [];
  for (let back = 6; back >= 0; back--) {
    const from = new Date(day0); from.setDate(from.getDate() - back);
    const to = new Date(from); to.setDate(to.getDate() + 1);
    days.push([from.toLocaleDateString('tr-TR', { weekday: 'short' }), hist.filter((x) => x.lastReadAt >= from && x.lastReadAt < to).reduce((a, x) => a + x.readingTime, 0)]);
  }
  const top = Math.max(1, ...days.map((d) => d[1]));
  const per = new Map(); for (const x of hist) per.set(x.bookId, (per.get(x.bookId) || 0) + x.readingTime);
  const perBook = [...per].filter(([id]) => byId.has(id)).sort((a, b) => b[1] - a[1]);
  dialog({ title: 'Okuma istatistikleri', wide: true, build: (body) => {
    body.append(
      h('div', { class: 'statcard' }, h('small', null, 'Toplam okuma süresi'), h('b', null, durText(total)), h('span', null, `${hist.length} oturum · ${s.books.filter((b) => b.readingStatus === 'FINISHED').length} kitap tamamlandı · ${s.books.filter((b) => b.readingStatus === 'READING').length} okunuyor`)),
      h('div', { class: 'sec' }, 'Son 7 gün'),
      ...days.map(([n, ms]) => h('div', { class: 'daybar' }, h('span', null, n), h('div', null, h('i', { style: { width: (ms / top * 100) + '%' } })), h('em', null, durText(ms)))),
      h('div', { class: 'sec' }, 'Kitap başına'),
      ...(perBook.length ? perBook.map(([id, ms]) => h('div', { class: 'statrow' }, h('span', null, `${byId.get(id).title} · ${percent(byId.get(id).progress)}`), h('em', null, durText(ms)))) : [h('p', { class: 'note' }, 'Henüz okuma kaydı yok.')]),
      h('div', { class: 'sec' }, 'Okuma geçmişi'),
      ...hist.slice().sort((a, b) => b.lastReadAt - a.lastReadAt).slice(0, 100).map((x) => h('div', { class: 'statrow' }, h('span', null, (byId.get(x.bookId) || {}).title || '', h('small', null, new Date(x.lastReadAt).toLocaleString('tr-TR'))), h('em', null, durText(x.readingTime)))));
  }, buttons: [{ label: 'Tamam', kind: 'primary', run: (c) => c() }] });
}

function bookMenu(e, b) {
  e.preventDefault();
  menu(e.clientX, e.clientY, [
    { label: 'Aç', run: () => openBook(b) },
    { label: 'Ayrıntılar…', run: () => bookDetail(b) },
    { label: 'Vurgu ve notlar (metin)…', run: () => highlightsTextDialog(b.id) },
    '-',
    ...Object.entries(STATUS).map(([v, l]) => ({ label: l + ' olarak işaretle', on: b.readingStatus === v, run: () => call('updateBook', b.id, { readingStatus: v }).then(refresh) })),
    '-',
    { label: 'Koleksiyonlar…', run: () => shelvesDialog(b) },
    { label: 'Dosyayı Finder’da göster', run: () => call('revealBook', b.id) },
    { label: 'Kütüphaneden kaldır…', run: () => removeBook(b) },
  ]);
}
function removeBook(b) { confirmBox('Kitabı kaldır', `“${b.title}” kütüphaneden kaldırılsın mı? Yer imleri ve notlar da silinir. Eşitleme açıksa diğer cihazlardan da kaldırılır.`, 'Kaldır', () => call('removeBook', b.id).then(refresh), true); }

function bookDetail(b) {
  dialog({ title: 'Kitap ayrıntıları', wide: true, build: (body) => {
    const t = state.snap.times[b.id];
    const rows = [['Başlık', b.title], ['Yazar', b.author], ['Yayıncı', b.publisher], ['Dil', b.language], ['Tür', b.format || b.fileType], ['Boyut', b.fileSize ? (b.fileSize / 1048576).toFixed(1) + ' MB' : ''], ['Eklenme', dateText(b.addedAt)], ['Durum', STATUS[b.readingStatus]], ['İlerleme', percent(b.progress)], ['Okuma süresi', t ? durText(t) : '']].filter((r) => r[1]);
    body.append(h('div', { class: 'bookinfo' }, cover(b), h('div', null, h('dl', null, rows.map(([k, v]) => [h('dt', null, k), h('dd', null, v)])), b.description ? h('p', { class: 'note', html: b.description.replace(/<[^>]+>/g, ' ').slice(0, 600) }) : null)));
  }, buttons: [{ label: 'Vurgu ve notlar (metin)', run: () => highlightsTextDialog(b.id) }, { label: 'Kaldır', kind: 'danger', run: (c) => { c(); removeBook(b); } }, { label: 'Aç', kind: 'primary', run: (c) => { c(); openBook(b); } }] });
}

function shelvesDialog(b) {
  dialog({ title: 'Koleksiyonlar', build: (body) => {
    const draw = () => {
      body.replaceChildren();
      const s = state.snap;
      if (!s.shelves.length) body.append(h('p', { class: 'note' }, 'Henüz koleksiyon yok. Kütüphane ekranından “+ Koleksiyon” ile oluştur.'));
      for (const x of s.shelves) {
        const on = s.bookShelves.some((y) => y.bookId === b.id && y.collectionId === x.id);
        body.append(field(x.name, toggle(on, async (v) => { await call('setShelf', b.id, x.id, v); await refresh(); })));
      }
    };
    draw();
  }, buttons: [{ label: 'Tamam', kind: 'primary', run: (c) => c() }] });
}
function newShelf() {
  dialog({ title: 'Yeni koleksiyon', build: (body, close) => {
    const input = h('input', { type: 'text', placeholder: 'Koleksiyon adı', style: { width: '100%', padding: '9px 12px', border: '1px solid var(--line)', borderRadius: '10px', background: 'var(--surface)', outline: 'none' }, onKeydown: (e) => { if (e.key === 'Enter') go(); } });
    const go = async () => { const r = await call('addShelf', input.value); close(); if (!r) toast('Ad boş ya da zaten var'); await refresh(); };
    body.append(input); setTimeout(() => input.focus(), 30);
    body._go = go;
  }, buttons: [{ label: 'Vazgeç', run: (c) => c() }, { label: 'Oluştur', kind: 'primary', run: (c) => { const i = document.querySelector('.dialog input'); call('addShelf', i.value).then((r) => { c(); if (!r) toast('Ad boş ya da zaten var'); refresh(); }); } }] });
}

// ---------- adding books ----------
async function reportImport(res) {
  if (!res) return;
  await refresh();
  const parts = [];
  if (res.added.length) parts.push(`${res.added.length} kitap eklendi`);
  if (res.duplicates.length) parts.push(`${res.duplicates.length} kitap zaten vardı`);
  if (res.errors.length) parts.push(res.errors[0] + (res.errors.length > 1 ? ` (+${res.errors.length - 1} hata)` : ''));
  toast(parts.join(' · ') || 'Kitap eklenmedi', 4200);
}
const addBooks = async () => reportImport(await call('pickBooks'));
const addFolder = async () => reportImport(await call('pickFolder'));

let dropzone = null, depth = 0;
addEventListener('dragenter', (e) => { e.preventDefault(); if (readerOpen()) return; depth++; if (!dropzone) { dropzone = h('div', { class: 'dropzone' }, 'Kitapları buraya bırak'); document.body.append(dropzone); } });
addEventListener('dragover', (e) => e.preventDefault());
addEventListener('dragleave', () => { depth = Math.max(0, depth - 1); if (!depth && dropzone) { dropzone.remove(); dropzone = null; } });
addEventListener('drop', async (e) => {
  e.preventDefault(); depth = 0;
  if (dropzone) { dropzone.remove(); dropzone = null; }
  if (readerOpen()) return;
  const paths = [...e.dataTransfer.files].map((f) => window.okur.pathOf(f)).filter(Boolean);
  if (paths.length) reportImport(await call('importPaths', paths));
});

// ---------- opening ----------
// Tabs: every book opened stays in the strip until its tab is closed. Switching saves the reading place and reopens
// the other book where it was left (one reader is live at a time).
const tabs = { list: [], active: 'lib' };
const tabsEl = h('div', { id: 'tabs', class: 'hidden' });
document.body.append(tabsEl);
function renderTabs() {
  const show = tabs.list.length > 0;
  tabsEl.classList.toggle('hidden', !show);
  document.body.classList.toggle('hastabs', show);
  if (!show) { tabsEl.replaceChildren(); return; }
  const tab = (id, label, closable) => h('div', { class: 'tab' + (tabs.active === id ? ' on' : ''), title: label, onClick: () => switchTab(id), onAuxclick: (e) => { if (e.button === 1 && closable) closeTab(id); } },
    h('span', { class: 'tl' }, label),
    closable ? h('button', { class: 'tx', title: 'Sekmeyi kapat (⌘W)', onClick: (e) => { e.stopPropagation(); closeTab(id); } }, '×') : null);
  tabsEl.replaceChildren(tab('lib', 'Kütüphane', false), ...tabs.list.map((t) => tab(t.id, t.title, true)));
}
async function switchTab(id) {
  if (id === tabs.active && (id === 'lib' ? !readerOpen() : readerOpen())) return;
  if (id === 'lib') { tabs.active = 'lib'; if (readerOpen()) closeReader(); else showLibrary(); renderTabs(); return; }
  const b = (state.snap.books || []).find((x) => x.id === id);
  if (!b) { closeTab(id); return; }
  await openBook(b);
}
function closeTab(id) {
  const i = tabs.list.findIndex((t) => t.id === id);
  if (i < 0) return;
  const wasActive = tabs.active === id;
  tabs.list.splice(i, 1);
  if (wasActive) {
    const next = tabs.list[i] || tabs.list[i - 1];
    if (next) switchTab(next.id); else { tabs.active = 'lib'; if (readerOpen()) closeReader(); else showLibrary(); }
  }
  renderTabs();
}
window.addEventListener('keydown', (e) => {
  const mod = e.metaKey || e.ctrlKey;
  if (mod && !e.shiftKey && !e.altKey && e.key.toLowerCase() === 'w' && tabs.active !== 'lib') { e.preventDefault(); closeTab(tabs.active); }
  else if (e.ctrlKey && e.key === 'Tab' && tabs.list.length) {
    e.preventDefault();
    const ids = ['lib', ...tabs.list.map((t) => t.id)], at = ids.indexOf(tabs.active);
    switchTab(ids[(at + (e.shiftKey ? ids.length - 1 : 1)) % ids.length]);
  }
}, true);
window.__tabs = tabs;

async function openBook(b) {
  try {
    document.getElementById('library').classList.add('hidden');
    if (!tabs.list.some((t) => t.id === b.id)) tabs.list.push({ id: b.id, title: b.title || 'Kitap' });
    tabs.active = b.id; renderTabs();
    await openReader(b.id);
    if (Date.now() - lastSync > 15000) runSync(false);
  } catch (e) {
    toast('Kitap açılamadı: ' + (e.message || e).toString().replace(/^Error invoking remote method 'api': Error: /, ''), 5000);
    tabs.list = tabs.list.filter((t) => t.id !== b.id); tabs.active = 'lib'; renderTabs();
    showLibrary();
  }
}
export function showLibrary() {
  tabs.active = 'lib'; renderTabs();
  lib.classList.remove('hidden');
  document.getElementById('reader').classList.add('hidden');
  // a book was closed: the other devices hear of it at once
  refresh().then(() => { renderLibrary(); if (state.snap.sync) runSync(false); });
}
window.__showLibrary = showLibrary;

// ---------- sync ----------
let syncing = false, syncAgain = false, lastSync = 0;
export async function runSync(loud) {
  const s = state.snap.sync;
  if (s.mode !== 'google' && !s.folder) { if (loud) openSettings(); return; }
  if (s.mode === 'google' && !s.google.signedIn) { if (loud) openSettings(); return; }
  if (syncing) { syncAgain = true; return; }
  syncing = true; lastSync = Date.now();
  const r = await call('syncRun');
  syncing = false;
  await refresh();
  if (r.error) { if (loud) toast('Eşitleme olmadı: ' + r.error, 5000); return; }
  if (loud || r.books || r.positions || r.notes || r.removed) toast(r.text, 4000);
  if (!readerOpen()) renderLibrary(); else readerCommand('synced', r);
  if (syncAgain) { syncAgain = false; runSync(false); }
}

// ---------- Google sign-in (device flow) ----------
const google = { dev: null, busy: false, msg: '' };
function googleRows(sy, draw) {
  const g = sy.google;
  if (g.signedIn) return [field(`Bağlı: ${g.email || 'Google hesabı'}`, h('button', { class: 'btn small', onClick: async () => { await call('googleSignOut'); await refresh(); draw(); } }, 'Çıkış yap'), 'Veriler Drive’da, yalnızca bu uygulamanın görebildiği gizli bir klasörde durur.')];
  if (!g.ready) return [h('p', { class: 'note' }, 'Bu sürümde Google anahtarı tanımlı değil; “Ortak klasör” yöntemini kullan.')];
  if (google.dev) return [
    h('p', { class: 'note' }, 'Tarayıcıda açılan sayfaya şu kodu yaz ve Google hesabını seç:'),
    h('div', { style: { fontSize: '26px', letterSpacing: '4px', fontWeight: 700, textAlign: 'center', padding: '8px 0' } }, google.dev.userCode),
    h('div', { style: { display: 'flex', gap: '8px', justifyContent: 'center' } },
      h('button', { class: 'btn small', onClick: () => { navigator.clipboard.writeText(google.dev.userCode); toast('Kod kopyalandı'); } }, 'Kodu kopyala'),
      h('button', { class: 'btn small', onClick: () => call('openExternal', google.dev.url) }, 'Sayfayı aç'),
      h('button', { class: 'btn small', onClick: () => { google.dev = null; draw(); } }, 'Vazgeç')),
    google.msg ? h('p', { class: 'note' }, google.msg) : null];
  return [field('Google hesabı', h('button', { class: 'btn primary small', onClick: () => googleLogin(draw) }, 'Google ile giriş'), google.msg || 'Tarayıcıda bir kod girerek bağlanırsın; şifreni uygulama görmez.')];
}
async function googleLogin(draw) {
  google.msg = '';
  const d = await call('googleBegin');
  if (d.error) { google.msg = d.error; draw(); return; }
  google.dev = d; draw();
  let netFails = 0;
  while (google.dev === d) {
    await new Promise((r) => setTimeout(r, d.interval));
    if (google.dev !== d) return;
    const r = await call('googlePoll', d);
    d.interval = r.interval || d.interval;
    if (r.retry) { if (++netFails >= 60) { google.dev = null; google.msg = 'İnternet bağlantısı kurulamadı: ' + (r.note || ''); draw(); return; } continue; }
    netFails = 0;
    if (r.error) { google.dev = null; google.msg = r.error; draw(); return; }
    if (r.email) { google.dev = null; google.msg = ''; await refresh(); draw(); runSync(true); return; }
  }
}

// ---------- settings ----------
let grState = { userId: '' };
export function openSettings() {
  dialog({ title: 'Ayarlar', wide: true, build: (body, close) => {
    const draw = () => {
      const st = settings(), sy = state.snap.sync;
      body.replaceChildren(
        h('div', { class: 'sec' }, 'Görünüm'),
        field('Uygulama teması', segmented([['SYSTEM', 'Sistem'], ['LIGHT', 'Açık'], ['DARK', 'Koyu']], st.uiTheme, (v) => setSettings({ uiTheme: v }))),
        field('Parlaklık (karartma)', slider(0, 0.7, 0.01, st.dim || 0, (v) => setSettings({ dim: v })), 'Mac’in parlaklığını değiştirmez; uygulamayı karartır.'),
        h('div', { class: 'sec' }, 'Göz konforu'),
        field('Sıcak (mavi ışık filtreli) ekran', segmented([['OFF', 'Kapalı'], ['ON', 'Açık'], ['EVENING', 'Akşamları']], st.warmMode, (v) => setSettings({ warmMode: v })), 'Akşamları: 19.00 – 07.00 arası'),
        field('Yoğunluk', slider(0, 1, 0.01, st.warmth, (v) => setSettings({ warmth: v }))),
        h('div', { class: 'sec' }, 'Okuma'),
        field('Açılışta son kitabı aç', toggle(st.openLastBook, (v) => setSettings({ openLastBook: v }))),
        field('Sesli okuma hızı', slider(0.6, 2, 0.05, st.speechRate, (v) => setSettings({ speechRate: v }))),
        field('PDF sayfaya sığdırma', segmented([['PAGE', 'Sayfa'], ['WIDTH', 'Genişlik']], st.pdfFit, (v) => setSettings({ pdfFit: v }))),
        field('PDF’e tema uygula', toggle(st.pdfTheme, (v) => setSettings({ pdfTheme: v }))),
        field('Kindle vurguları', h('button', { class: 'btn', onClick: () => kindleImport() }, 'Al…'), 'Kindle’daki vurgu ve notları Papyrio’ya aktarır.'),
        field('Çevrimdışı sözlük', (() => { const sel = h('select', { class: 'ttssel', onChange: () => localStorage.setItem('okur.dict', sel.value) }); call('dictList').then((l) => l.forEach((d) => sel.append(h('option', { value: d.id, selected: d.id === (localStorage.getItem('okur.dict') || 'en-tr') }, d.label)))); return sel; })(), 'Seçili kelimenin anlamı bu sözlükten gelir.'),
        field('Sözcük defteri', h('button', { class: 'btn', onClick: () => vocabDialog() }, 'Aç…'), 'Çevirdiğin kelimeler; CSV olarak dışa aktarılır.'),
        h('div', { class: 'sec' }, 'Goodreads'),
        ...goodreadsRows(draw),
        field('Yazı tipleri ve arka planlar', h('button', { class: 'btn', onClick: () => fontsDialog() }, 'Yönet…')),
        h('div', { class: 'sec' }, 'Cihazlar arası eşitleme'),
        h('p', { class: 'note' }, 'Okuma konumu, durum, yer imleri, notlar, vurgular (PDF dahil), koleksiyonlar, tema ve okuma süreleri telefonla eşitlenir. İki cihazda da aynı yöntemi seç.'),
        field('Yöntem', segmented([['google', 'Google hesabı'], ['folder', 'Ortak klasör']], sy.mode, (v) => call('syncSet', { mode: v }).then(refresh).then(draw))),
        ...(sy.mode === 'google' ? googleRows(sy, draw) : [
          field('Klasör', h('div', { style: { display: 'flex', gap: '8px', alignItems: 'center' } }, h('span', { class: 'note', style: { maxWidth: '230px', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', margin: 0 } }, sy.folder || 'Seçilmedi'), h('button', { class: 'btn small', onClick: async () => { const p = await call('syncPick'); if (p) { await refresh(); draw(); runSync(true); } } }, sy.folder ? 'Değiştir' : 'Seç…')), 'Syncthing, iCloud Drive ya da Google Drive klasörü. Uygulama internete bağlanmaz; klasörü senin eşitleme aracın taşır.')]),
        field('Bu cihazın adı', h('input', { type: 'text', value: sy.deviceName, onChange: (e) => call('syncSet', { deviceName: e.target.value.trim() || sy.deviceName }).then(refresh) })),
        field('Kitap dosyalarını da eşitle', toggle(sy.files, (v) => call('syncSet', { files: v }).then(refresh)), 'Kapalıysa yalnızca konum ve notlar eşitlenir.'),
        field(sy.last ? `Son eşitleme: ${new Date(sy.last).toLocaleString('tr-TR')}` : 'Henüz eşitlenmedi', h('button', { class: 'btn', onClick: async () => { await runSync(true); draw(); } }, 'Şimdi eşitle'), sy.lastResult || null),
        h('p', { class: 'note' }, `Papyrio ${state.snap.version}`));
    };
    draw();
    call('goodreadsState').then((g) => { grState = g; draw(); });
  }, buttons: [{ label: 'Tamam', kind: 'primary', run: (c) => c() }] });
}

// ---------- vocabulary notebook ----------
async function vocabDialog() {
  let list = await call('vocabList');
  dialog({ title: 'Sözcük defteri', wide: true, build: (body) => {
    const draw = () => {
      const day = (t) => new Date(t).toLocaleDateString('tr-TR', { day: 'numeric', month: 'long', year: 'numeric' });
      body.replaceChildren(h('div', { class: 'vocab' }, list.length ? list.map((e) => {
        const mean = h('div', { class: 'vmean', title: 'Anlamı düzenlemek için tıkla', onClick: () => {
          const inp = h('input', { type: 'text', value: e.meaning });
          const done = async () => { const v = inp.value.trim(); if (v !== e.meaning) { await call('vocabEdit', e.id, v); e.meaning = v; } mean.replaceChildren(e.meaning); };
          inp.addEventListener('blur', done); inp.addEventListener('keydown', (k) => { if (k.key === 'Enter') inp.blur(); if (k.key === 'Escape') { inp.value = e.meaning; inp.blur(); } });
          mean.replaceChildren(inp); inp.focus();
        } }, e.meaning);
        return h('div', { class: 'vrow' },
          h('div', { style: { flex: 1, minWidth: 0 } }, h('b', null, e.word), mean, h('div', { class: 'note', style: { margin: 0, fontSize: '11.5px' } }, [e.bookTitle, day(e.createdAt), e.count > 1 ? `${e.count} kez` : ''].filter(Boolean).join(' · '))),
          h('button', { class: 'icon', title: 'Sil', onClick: async () => { await call('vocabRemove', e.id); list = list.filter((x) => x.id !== e.id); draw(); } }, '✕'));
      }) : h('p', { class: 'note' }, 'Henüz kelime yok. Okurken bir kelimeyi seçip Çevir’e bastığında buraya eklenir.')));
    };
    draw();
  }, buttons: [
    { label: 'Tümünü sil', kind: 'danger', run: () => { if (list.length) confirmBox('Sözcük defterini sil', `${list.length} kelime silinsin mi?`, 'Sil', async () => { await call('vocabClear'); list = []; toast('Sözcük defteri silindi'); }, true); } },
    { label: 'CSV olarak kaydet…', run: async () => { const f = await call('vocabSaveCsv'); if (f) toast('Kaydedildi'); } },
    { label: 'Kapat', kind: 'primary', run: (c) => c() }] });
}

// ---------- Goodreads ----------
const GR_LABEL = { read: 'Okundu', 'currently-reading': 'Okunuyor', 'to-read': 'Okunacak' };
const GR_TABS = [['', 'Tümü'], ['to-read', 'Okunacak'], ['currently-reading', 'Okunuyor'], ['read', 'Okundu']];

function goodreadsRows(draw) {
  const g = grState;
  const run = async () => {
    toast('Goodreads penceresi açıldı…');
    const r = await call('goodreadsSync');
    grState = r; draw();
    toast(r.error ? r.error : 'Goodreads: ' + r.message, 5000);
  };
  if (!g.userId) return [field('Goodreads hesabı', h('button', { class: 'btn', onClick: run }, 'Giriş yap'), 'Giriş Goodreads’in kendi sayfasında yapılır; şifreni Papyrio görmez. Sonra kitapların otomatik okunur.')];
  return [
    field('Bağlı hesap', h('span', { class: 'note', style: { margin: 0 } }, g.profileUrl.replace('https://', ''))),
    field(g.lastAt ? `Son senkronizasyon: ${new Date(g.lastAt).toLocaleString('tr-TR')}` : 'Henüz senkronize edilmedi', h('button', { class: 'btn', onClick: run }, 'Şimdi senkronize et'), g.message ? 'Son sonuç: ' + g.message : null),
    field('Çıkış', h('button', { class: 'btn', onClick: () => confirmBox('Goodreads’ten çıkış', 'Goodreads kitapları ve oturum bu Mac’ten silinsin mi? Hesabın etkilenmez.', 'Çıkış yap', async () => { grState = await call('goodreadsSignOut'); draw(); }, true) }, 'Çıkış yap')),
  ];
}

async function goodreadsOpen() {
  let g = await call('goodreadsState');
  if (!g.userId) {
    toast('Goodreads giriş penceresi açılıyor…');
    g = await call('goodreadsSync');
    grState = g;
    if (g.error) toast(g.error, 5000);
    if (!g.userId) return;
  }
  goodreadsDialog(g);
}

function goodreadsDialog(first) {
  let g = first, tab = '';
  dialog({ title: 'Goodreads', wide: true, build: (body) => {
    const draw = () => {
      const books = g.books.filter((b) => !tab || b.shelf === tab).sort((a, b) => (b.shelf === 'read' ? b.readAt : b.addedAt) - (a.shelf === 'read' ? a.readAt : a.addedAt) || a.title.localeCompare(b.title, 'tr'));
      const day = (t) => new Date(t).toLocaleDateString('tr-TR', { day: 'numeric', month: 'long', year: 'numeric' });
      body.replaceChildren(
        h('div', { class: 'chips' }, GR_TABS.map(([v, l]) => h('button', { class: 'chip' + (tab === v ? ' on' : ''), onClick: () => { tab = v; draw(); } }, `${l} · ${g.books.filter((b) => !v || b.shelf === v).length}`)),
          h('button', { class: 'btn small', style: { marginLeft: 'auto' }, onClick: async () => { toast('Goodreads penceresi açıldı…'); g = await call('goodreadsSync'); grState = g; draw(); toast(g.error ? g.error : 'Goodreads: ' + g.message, 5000); } }, 'Şimdi senkronize et')),
        g.status === 'error' || g.status === 'partial' ? h('p', { class: 'note' }, g.message + (g.lastAt ? ` Son başarılı güncelleme: ${new Date(g.lastAt).toLocaleString('tr-TR')}` : '')) : null,
        ...(books.length ? books.map((b) => h('div', { class: 'statrow', style: { alignItems: 'flex-start', gap: '14px' } },
          h('div', { style: { width: '56px', flex: 'none' } }, b.cover ? h('div', { class: 'cover' }, h('img', { src: b.cover, loading: 'lazy', draggable: false })) : cover({ title: b.title, author: b.author })),
          h('div', { style: { flex: 1, minWidth: 0 } },
            h('b', null, b.title), h('div', { class: 'note', style: { margin: '2px 0' } }, b.author),
            h('div', { class: 'note', style: { margin: '2px 0' } }, [GR_LABEL[b.shelf], b.isbn13 || b.isbn ? 'ISBN ' + (b.isbn13 || b.isbn) : '', b.avg ? `Goodreads puanı ${b.avg.toFixed(2)}` : '', b.my ? 'Senin puanın ' + '★'.repeat(b.my) + '☆'.repeat(5 - b.my) : '', b.readAt ? 'Okuma tarihi ' + day(b.readAt) : '', b.addedAt ? 'Rafa eklendi ' + day(b.addedAt) : ''].filter(Boolean).join(' · '))))) : [h('p', { class: 'note' }, g.books.length ? 'Bu rafta kitap yok.' : 'Henüz Goodreads kitabı yok.')]),
        g.lastAt ? h('p', { class: 'note' }, `Son güncelleme: ${new Date(g.lastAt).toLocaleString('tr-TR')}`) : null);
    };
    draw();
  }, buttons: [{ label: 'Tamam', kind: 'primary', run: (c) => c() }] });
}

// ---------- Kindle highlights ----------
async function kindleImport() {
  const found = await call('kindleFind');
  const go = async (close) => {
    close();
    toast('Kindle vurguları okunuyor…');
    const r = await call('kindleImport', found);
    if (!r) return;
    await refresh();
    kindleReport(r);
  };
  dialog({ title: 'Kindle vurgularını al', build: (body) => body.append(
    h('p', null, found ? 'Bağlı Kindle bulundu. Vurgular ve notlar, kütüphanedeki aynı adlı kitaplara eklenecek.' : 'Kindle’ı USB ile bağlayıp “My Clippings.txt” dosyasını (Kindle’ın “documents” klasöründe) seç. Vurgular ve notlar, kütüphanedeki aynı adlı kitaplara eklenecek.'),
    h('p', { class: 'note' }, 'Kindle yalnızca vurgu metnini verir; Papyrio bu metni kitapta bulup işaretler. Daha önce aktarılanlar tekrar eklenmez. Kitaplar telefonla eşitlenir.')),
  buttons: [{ label: 'Vazgeç', run: (c) => c() }, { label: found ? 'Aktar' : 'Dosya seç…', kind: 'primary', run: go }] });
}
function kindleReport(r) {
  if (r.error) { toast('Aktarılamadı: ' + r.error, 5000); return; }
  const lost = r.books.flatMap((b) => b.unplaced.map((t) => `${b.title}: ${t}`));
  dialog({ title: 'Kindle aktarımı', wide: true, build: (body) => {
    body.append(h('p', null, `${r.added} vurgu eklendi` + (r.existing ? `, ${r.existing} zaten vardı` : '') + (r.unplaced ? `, ${r.unplaced} metin kitapta bulunamadı` : '') + '.'));
    for (const b of r.books) body.append(h('p', { class: 'note', style: { margin: '4px 0' } }, `${b.title} — ${b.unsupported ? 'PDF kitaplara aktarılmaz' : b.error ? 'açılamadı' : `${b.added} eklendi` + (b.existing ? `, ${b.existing} vardı` : '') + (b.unplaced.length ? `, ${b.unplaced.length} bulunamadı` : '')}`));
    if (r.missing.length) body.append(h('p', { class: 'note' }, 'Kütüphanede bulunamayan kitaplar: ' + r.missing.join('; ') + '. Başlığı Kindle’dakiyle aynı olan kitabı ekleyip yeniden dene.'));
    if (!r.books.length && !r.missing.length) body.append(h('p', { class: 'note' }, 'Dosyada vurgu bulunamadı.'));
  }, buttons: [...(lost.length ? [{ label: 'Bulunamayanları kopyala', run: () => { navigator.clipboard.writeText(lost.join('\n\n')); toast('Kopyalandı'); } }] : []), { label: 'Tamam', kind: 'primary', run: (c) => c() }] });
}

// ---------- commands from the menu and keyboard ----------
window.okur.on('command', (c) => {
  if (c === 'add') addBooks();
  else if (c === 'addFolder') addFolder();
  else if (c === 'sync') runSync(true);
  else if (c === 'kindle') kindleImport();
  else if (c === 'settings') openSettings();
  else if (c === 'library') { if (readerOpen()) closeReader(); }
  else readerCommand(c);
});
// a book opened from Finder: it is added to the library when it is new, then opened
window.okur.on('openFiles', async (paths) => {
  try {
    toast('Dosya alındı: ' + String(paths[0]).split('/').pop(), 2500);
    const res = await call('importPaths', paths);
    await refresh();
    const id = res && (res.added[0] || res.duplicates[0]);
    const b = id && state.snap.books.find((x) => x.id === id);
    if (b) { if (readerOpen()) closeReader(); await openBook(b); }
    else if (res && res.errors.length) toast(res.errors[0], 5000);
  } catch (e) { toast('Dosya açılamadı: ' + (e.message || e), 5000); }
});
window.okur.on('changed', () => { /* main process changes arrive through refresh() calls */ });

// ---------- start ----------
(async () => {
  await refresh();
  renderLibrary();
  state.listeners.add(() => { if (!readerOpen() && !lib.classList.contains('hidden')) renderLibrary(); });
  const st = settings();
  if (st.openLastBook) {
    const last = state.snap.books.filter((b) => b.lastOpenedAt).sort((a, b) => b.lastOpenedAt - a.lastOpenedAt)[0];
    if (last && last.readingStatus !== 'FINISHED') openBook(last);
  }
  const syncOn = () => { const y = state.snap.sync; return y.mode === 'google' ? y.google.signedIn : !!y.folder; };
  if (syncOn()) runSync(false);
  setInterval(() => { if (syncOn() && !syncing) runSync(false); }, 120000);
  window.addEventListener('focus', () => { if (syncOn() && !syncing && Date.now() - lastSync > 15000) runSync(false); });
})();
