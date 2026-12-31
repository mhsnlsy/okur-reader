import { highlightsTextDialog, T, LOCALE } from './core.js';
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
const STATUS = { TO_READ: T('Okunacak', 'To read', 'Por leer'), READING: T('Okunuyor', 'Reading', 'Leyendo'), FINISHED: T('Bitti', 'Finished', 'Terminados') };

// ---------- library ----------
function visibleBooks() {
  const s = state.snap, q = ui.query.trim().toLocaleLowerCase(LOCALE);
  let list = s.books.filter((b) => {
    if (ui.filter !== 'ALL' && b.readingStatus !== ui.filter) return false;
    if (ui.shelf && !s.bookShelves.some((x) => x.bookId === b.id && x.collectionId === ui.shelf)) return false;
    return !q || (b.title + ' ' + b.author).toLocaleLowerCase(LOCALE).includes(q);
  });
  const by = {
    RECENT: (a, c) => (c.lastOpenedAt || c.addedAt) - (a.lastOpenedAt || a.addedAt),
    ADDED: (a, c) => c.addedAt - a.addedAt,
    TITLE: (a, c) => a.title.localeCompare(c.title, LOCALE),
    AUTHOR: (a, c) => a.author.localeCompare(c.author, LOCALE),
    PROGRESS: (a, c) => c.progress - a.progress,
  }[settings().sort];
  return list.sort(by);
}

function renderLibrary() {
  const s = state.snap, st = settings();
  const books = visibleBooks();
  const top = h('div', { class: 'topbar drag' },
    h('div', { class: 'title' }, T('Kütüphane', 'Library', 'Biblioteca')),
    h('div', { class: 'search' }, h('input', { type: 'text', placeholder: T('Ara…', 'Search…', 'Buscar…'), value: ui.query, onInput: (e) => { ui.query = e.target.value; renderBody(); } })),
    h('div', { class: 'spacer' }),
    h('button', { class: 'icon', title: T('Sıralama', 'Sort by', 'Ordenar por'), onClick: (e) => menuAt(e.currentTarget, [['RECENT', T('Son okunan', 'Last read', 'Última lectura')], ['ADDED', T('Eklenme', 'Date added', 'Fecha de alta')], ['TITLE', T('Ad', 'Title', 'Título')], ['AUTHOR', T('Yazar', 'Author', 'Autor')], ['PROGRESS', T('İlerleme', 'Progress', 'Progreso')]].map(([v, l]) => ({ label: l, on: st.sort === v, run: () => setSettings({ sort: v }).then(renderLibrary) }))) }, '⇅'),
    h('button', { class: 'icon', title: st.grid ? T('Liste görünümü', 'List view', 'Vista de lista') : T('Kapak görünümü', 'Cover view', 'Vista de portadas'), onClick: () => setSettings({ grid: !st.grid }).then(renderLibrary) }, st.grid ? '☰' : '▦'),
    h('button', { class: 'icon' + (ui.picking ? ' on' : ''), title: T('Birden çok kitap seç', 'Select several books', 'Seleccionar varios libros'), onClick: () => { ui.picking = !ui.picking; ui.selected.clear(); renderLibrary(); } }, '☑'),
    h('button', { class: 'icon', title: T('Goodreads kütüphanesi', 'Goodreads library', 'Biblioteca de Goodreads'), onClick: goodreadsOpen }, 'G'),
    h('button', { class: 'icon', title: T('Sözcük defteri', 'Vocabulary notebook', 'Cuaderno de vocabulario'), onClick: vocabDialog }, '📓'),
    h('button', { class: 'icon', title: T('Okuma istatistikleri', 'Reading statistics', 'Estadísticas de lectura'), onClick: statsDialog }, '▥'),
    h('button', { class: 'icon', title: T('Eşitle', 'Sync', 'Sincronizar'), onClick: () => runSync(true) }, '⟳'),
    h('button', { class: 'icon', title: T('Ayarlar', 'Settings', 'Ajustes'), onClick: openSettings }, '⚙'),
    h('button', { class: 'btn primary', onClick: (e) => menuAt(e.currentTarget, [{ label: T('Kitap seç…', 'Choose books…', 'Elegir libros…'), run: addBooks }, { label: T('Klasörden ekle…', 'Add from a folder…', 'Añadir de una carpeta…'), run: addFolder }]) }, T('+ Kitap ekle', '+ Add books', '+ Añadir libros')));
  const chips = h('div', { class: 'chips' },
    [['ALL', T('Tümü', 'All', 'Todos')], ['READING', T('Okunuyor', 'Reading', 'Leyendo')], ['TO_READ', T('Okunacak', 'To read', 'Por leer')], ['FINISHED', T('Bitti', 'Finished', 'Terminados')]].map(([v, l]) => h('button', { class: 'chip' + (ui.filter === v && !ui.shelf ? ' on' : ''), onClick: () => { ui.filter = v; ui.shelf = null; renderLibrary(); } }, l)),
    s.shelves.map((x) => h('button', { class: 'chip' + (ui.shelf === x.id ? ' on' : ''), onClick: () => { ui.shelf = ui.shelf === x.id ? null : x.id; renderLibrary(); }, onContextmenu: (e) => { e.preventDefault(); menu(e.clientX, e.clientY, [{ label: T(`“${x.name}” koleksiyonunu sil`, `Delete the collection “${x.name}”`, `Eliminar la colección “${x.name}”`), run: () => confirmBox(T('Koleksiyonu sil', 'Delete collection', 'Eliminar colección'), T(`“${x.name}” silinsin mi? Kitaplar silinmez.`, `Delete “${x.name}”? The books are not deleted.`, `¿Eliminar “${x.name}”? Los libros no se eliminan.`), T('Sil', 'Delete', 'Eliminar'), () => call('removeShelf', x.id).then(refresh), true) }]); } }, '▤ ' + x.name)),
    h('button', { class: 'chip', onClick: newShelf }, T('+ Koleksiyon', '+ Collection', '+ Colección')));
  const scroll = h('div', { class: 'scroll', id: 'libscroll' });
  lib.replaceChildren(top, chips, scroll);
  renderBody();
  if (ui.picking) lib.append(pickBar());
  function renderBody() {
    const list = visibleBooks();
    if (!s.books.length) {
      scroll.replaceChildren(h('div', { class: 'empty' }, h('h2', null, T('Kitaplığın boş', 'Your library is empty', 'Tu biblioteca está vacía')), h('p', null, T('EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT veya HTML dosyalarını bu pencereye sürükle, ya da kitap ekle düğmesini kullan.', 'Drag EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT or HTML files onto this window, or use the Add books button.', 'Arrastra a esta ventana archivos EPUB, MOBI, PDF, DOCX, DOC, RTF, TXT o HTML, o usa el botón Añadir libros.')), h('p', null, h('button', { class: 'btn primary', onClick: addBooks }, T('Kitap seç…', 'Choose books…', 'Elegir libros…')))));
      return;
    }
    if (!list.length) { scroll.replaceChildren(h('div', { class: 'empty' }, h('h2', null, T('Sonuç yok', 'No results', 'Sin resultados')), h('p', null, T('Aramana ya da filtrene uyan kitap bulunamadı.', 'No book matches your search or filter.', 'Ningún libro coincide con la búsqueda o el filtro.')))); return; }
    if (st.grid) {
      scroll.replaceChildren(h('div', { class: 'grid' }, list.map((b) => h('div', { class: 'card' + (ui.selected.has(b.id) ? ' sel' : ''), onClick: (e) => pick(e, b), onContextmenu: (e) => bookMenu(e, b) },
        h('div', { style: { position: 'relative' } }, ui.picking ? h('div', { class: 'tick' }, ui.selected.has(b.id) ? '✓' : '') : null, cover(b), b.progress > 0 ? h('div', { class: 'bar' }, h('i', { style: { width: percent(b.progress) } })) : null, b.readingStatus === 'FINISHED' ? h('div', { class: 'badge' }, T('Bitti', 'Finished', 'Terminados')) : (b.fileType !== 'EPUB' && b.fileType !== 'MOBI') ? h('div', { class: 'badge' }, b.fileType) : null),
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
    h('b', null, n ? T(`${n} kitap seçili`, `${n} ${n === 1 ? 'book' : 'books'} selected`, `Selección: ${n} ${n === 1 ? 'libro' : 'libros'}`) : T('Kitap seç', 'Choose books', 'Elegir libros')),
    h('button', { class: 'btn small', onClick: () => { visibleBooks().forEach((x) => ui.selected.add(x.id)); renderLibrary(); } }, T('Tümünü seç', 'Select all', 'Seleccionar todo')),
    h('div', { class: 'spacer' }),
    h('button', { class: 'btn small', disabled: !n, onClick: (e) => menuAt(e.currentTarget, Object.entries(STATUS).map(([v, l]) => ({ label: l, run: async () => { for (const b of chosen()) await call('updateBook', b.id, { readingStatus: v }); await refresh(); toast(T(`${n} kitap “${l}” oldu`, `${n} ${n === 1 ? 'book' : 'books'} marked “${l}”`, `${n} ${n === 1 ? 'libro' : 'libros'}: marcado como “${l}”`)); done(); } }))) }, T('Durum', 'Status', 'Estado')),
    h('button', { class: 'btn small', disabled: !n, onClick: (e) => {
      const shelves = state.snap.shelves;
      if (!shelves.length) { toast(T('Önce “+ Koleksiyon” ile bir koleksiyon oluştur', 'First create a collection with “+ Collection”', 'Primero crea una colección con “+ Colección”')); return; }
      menuAt(e.currentTarget, shelves.map((x) => ({ label: T(x.name + ' koleksiyonuna ekle', 'Add to ' + x.name, 'Añadir a ' + x.name), run: async () => { for (const b of chosen()) await call('setShelf', b.id, x.id, true); await refresh(); toast(T(`${n} kitap “${x.name}” koleksiyonuna eklendi`, `${n} ${n === 1 ? 'book' : 'books'} added to “${x.name}”`, `${n} ${n === 1 ? 'libro' : 'libros'}: añadido a “${x.name}”`)); done(); } })));
    } }, T('Koleksiyon', 'Collection', 'Colección')),
    h('button', { class: 'btn small danger', disabled: !n, onClick: () => confirmBox(T('Kitapları kaldır', 'Remove books', 'Quitar libros'), T(`${n} kitap kütüphaneden kaldırılsın mı? Yer imleri ve notlar da silinir. Eşitleme açıksa diğer cihazlardan da kaldırılır.`, `Remove ${n} ${n === 1 ? 'book' : 'books'} from the library? Bookmarks and notes are deleted too. If sync is on, they are also removed from your other devices.`, `¿Quitar ${n} ${n === 1 ? 'libro' : 'libros'} de la biblioteca? También se eliminan los marcadores y las notas. Si la sincronización está activada, se quitan además de tus otros dispositivos.`), T('Kaldır', 'Remove', 'Quitar'), async () => { for (const b of chosen()) await call('removeBook', b.id); await refresh(); done(); }, true) }, T('Kaldır', 'Remove', 'Quitar')),
    h('button', { class: 'btn small primary', onClick: done }, T('Bitti', 'Done', 'Listo')));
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
    days.push([from.toLocaleDateString(LOCALE, { weekday: 'short' }), hist.filter((x) => x.lastReadAt >= from && x.lastReadAt < to).reduce((a, x) => a + x.readingTime, 0)]);
  }
  const top = Math.max(1, ...days.map((d) => d[1]));
  const per = new Map(); for (const x of hist) per.set(x.bookId, (per.get(x.bookId) || 0) + x.readingTime);
  const perBook = [...per].filter(([id]) => byId.has(id)).sort((a, b) => b[1] - a[1]);
  dialog({ title: T('Okuma istatistikleri', 'Reading statistics', 'Estadísticas de lectura'), wide: true, build: (body) => {
    body.append(
      h('div', { class: 'statcard' }, h('small', null, T('Toplam okuma süresi', 'Total reading time', 'Tiempo total de lectura')), h('b', null, durText(total)), h('span', null, T(`${hist.length} oturum · ${s.books.filter((b) => b.readingStatus === 'FINISHED').length} kitap tamamlandı · ${s.books.filter((b) => b.readingStatus === 'READING').length} okunuyor`, `${hist.length} sessions · ${s.books.filter((b) => b.readingStatus === 'FINISHED').length} finished · ${s.books.filter((b) => b.readingStatus === 'READING').length} being read`, `Sesiones: ${hist.length} · Terminados: ${s.books.filter((b) => b.readingStatus === 'FINISHED').length} · Leyendo: ${s.books.filter((b) => b.readingStatus === 'READING').length}`))),
      h('div', { class: 'sec' }, T('Son 7 gün', 'Last 7 days', 'Últimos 7 días')),
      ...days.map(([n, ms]) => h('div', { class: 'daybar' }, h('span', null, n), h('div', null, h('i', { style: { width: (ms / top * 100) + '%' } })), h('em', null, durText(ms)))),
      h('div', { class: 'sec' }, T('Kitap başına', 'By book', 'Por libro')),
      ...(perBook.length ? perBook.map(([id, ms]) => h('div', { class: 'statrow' }, h('span', null, `${byId.get(id).title} · ${percent(byId.get(id).progress)}`), h('em', null, durText(ms)))) : [h('p', { class: 'note' }, T('Henüz okuma kaydı yok.', 'No reading recorded yet.', 'Todavía no hay lecturas registradas.'))]),
      h('div', { class: 'sec' }, T('Okuma geçmişi', 'Reading history', 'Historial de lectura')),
      ...hist.slice().sort((a, b) => b.lastReadAt - a.lastReadAt).slice(0, 100).map((x) => h('div', { class: 'statrow' }, h('span', null, (byId.get(x.bookId) || {}).title || '', h('small', null, new Date(x.lastReadAt).toLocaleString(LOCALE))), h('em', null, durText(x.readingTime)))));
  }, buttons: [{ label: T('Tamam', 'OK', 'Aceptar'), kind: 'primary', run: (c) => c() }] });
}

function bookMenu(e, b) {
  e.preventDefault();
  menu(e.clientX, e.clientY, [
    { label: T('Aç', 'Open', 'Abrir'), run: () => openBook(b) },
    { label: T('Ayrıntılar…', 'Details…', 'Detalles…'), run: () => bookDetail(b) },
    { label: T('Vurgu ve notlar (metin)…', 'Highlights and notes (text)…', 'Resaltados y notas (texto)…'), run: () => highlightsTextDialog(b.id) },
    '-',
    ...Object.entries(STATUS).map(([v, l]) => ({ label: T(l + ' olarak işaretle', 'Mark as ' + l.toLowerCase(), 'Marcar como ' + l.toLowerCase()), on: b.readingStatus === v, run: () => call('updateBook', b.id, { readingStatus: v }).then(refresh) })),
    '-',
    { label: T('Koleksiyonlar…', 'Collections…', 'Colecciones…'), run: () => shelvesDialog(b) },
    { label: T('Dosyayı Finder’da göster', 'Show the file in Finder', 'Mostrar el archivo en el Finder'), run: () => call('revealBook', b.id) },
    { label: T('Kütüphaneden kaldır…', 'Remove from the library…', 'Quitar de la biblioteca…'), run: () => removeBook(b) },
  ]);
}
function removeBook(b) { confirmBox(T('Kitabı kaldır', 'Remove book', 'Quitar libro'), T(`“${b.title}” kütüphaneden kaldırılsın mı? Yer imleri ve notlar da silinir. Eşitleme açıksa diğer cihazlardan da kaldırılır.`, `Remove “${b.title}” from the library? Bookmarks and notes are deleted too. If sync is on, it is also removed from your other devices.`, `¿Quitar “${b.title}” de la biblioteca? También se eliminan los marcadores y las notas. Si la sincronización está activada, se quita además de tus otros dispositivos.`), T('Kaldır', 'Remove', 'Quitar'), () => call('removeBook', b.id).then(refresh), true); }

function bookDetail(b) {
  dialog({ title: T('Kitap ayrıntıları', 'Book details', 'Detalles del libro'), wide: true, build: (body) => {
    const t = state.snap.times[b.id];
    const rows = [[T('Başlık', 'Title', 'Título'), b.title], [T('Yazar', 'Author', 'Autor'), b.author], [T('Yayıncı', 'Publisher', 'Editorial'), b.publisher], [T('Dil', 'Language', 'Idioma'), b.language], [T('Tür', 'Type', 'Tipo'), b.format || b.fileType], [T('Boyut', 'Size', 'Tamaño'), b.fileSize ? (b.fileSize / 1048576).toFixed(1) + ' MB' : ''], [T('Eklenme', 'Date added', 'Fecha de alta'), dateText(b.addedAt)], [T('Durum', 'Status', 'Estado'), STATUS[b.readingStatus]], [T('İlerleme', 'Progress', 'Progreso'), percent(b.progress)], [T('Okuma süresi', 'Reading time', 'Tiempo de lectura'), t ? durText(t) : '']].filter((r) => r[1]);
    body.append(h('div', { class: 'bookinfo' }, cover(b), h('div', null, h('dl', null, rows.map(([k, v]) => [h('dt', null, k), h('dd', null, v)])), b.description ? h('p', { class: 'note', html: b.description.replace(/<[^>]+>/g, ' ').slice(0, 600) }) : null)));
  }, buttons: [{ label: T('Vurgu ve notlar (metin)', 'Highlights and notes (text)', 'Resaltados y notas (texto)'), run: () => highlightsTextDialog(b.id) }, { label: T('Kaldır', 'Remove', 'Quitar'), kind: 'danger', run: (c) => { c(); removeBook(b); } }, { label: T('Aç', 'Open', 'Abrir'), kind: 'primary', run: (c) => { c(); openBook(b); } }] });
}

function shelvesDialog(b) {
  dialog({ title: T('Koleksiyonlar', 'Collections', 'Colecciones'), build: (body) => {
    const draw = () => {
      body.replaceChildren();
      const s = state.snap;
      if (!s.shelves.length) body.append(h('p', { class: 'note' }, T('Henüz koleksiyon yok. Kütüphane ekranından “+ Koleksiyon” ile oluştur.', 'No collections yet. Create one in the library with “+ Collection”.', 'Todavía no hay colecciones. Crea una en la biblioteca con “+ Colección”.')));
      for (const x of s.shelves) {
        const on = s.bookShelves.some((y) => y.bookId === b.id && y.collectionId === x.id);
        body.append(field(x.name, toggle(on, async (v) => { await call('setShelf', b.id, x.id, v); await refresh(); })));
      }
    };
    draw();
  }, buttons: [{ label: T('Tamam', 'OK', 'Aceptar'), kind: 'primary', run: (c) => c() }] });
}
function newShelf() {
  dialog({ title: T('Yeni koleksiyon', 'New collection', 'Nueva colección'), build: (body, close) => {
    const input = h('input', { type: 'text', placeholder: T('Koleksiyon adı', 'Collection name', 'Nombre de la colección'), style: { width: '100%', padding: '9px 12px', border: '1px solid var(--line)', borderRadius: '10px', background: 'var(--surface)', outline: 'none' }, onKeydown: (e) => { if (e.key === 'Enter') go(); } });
    const go = async () => { const r = await call('addShelf', input.value); close(); if (!r) toast(T('Ad boş ya da zaten var', 'The name is empty or already in use', 'El nombre está vacío o ya se usa')); await refresh(); };
    body.append(input); setTimeout(() => input.focus(), 30);
    body._go = go;
  }, buttons: [{ label: T('Vazgeç', 'Cancel', 'Cancelar'), run: (c) => c() }, { label: T('Oluştur', 'Create', 'Crear'), kind: 'primary', run: (c) => { const i = document.querySelector('.dialog input'); call('addShelf', i.value).then((r) => { c(); if (!r) toast(T('Ad boş ya da zaten var', 'The name is empty or already in use', 'El nombre está vacío o ya se usa')); refresh(); }); } }] });
}

// ---------- adding books ----------
async function reportImport(res) {
  if (!res) return;
  await refresh();
  const parts = [];
  if (res.added.length) parts.push(T(`${res.added.length} kitap eklendi`, `${res.added.length} ${res.added.length === 1 ? 'book' : 'books'} added`, `Añadidos: ${res.added.length} ${res.added.length === 1 ? 'libro' : 'libros'}`));
  if (res.duplicates.length) parts.push(T(`${res.duplicates.length} kitap zaten vardı`, `${res.duplicates.length} already in the library`, `Ya en la biblioteca: ${res.duplicates.length}`));
  if (res.errors.length) parts.push(res.errors[0] + (res.errors.length > 1 ? T(` (+${res.errors.length - 1} hata)`, ` (+${res.errors.length - 1} more)`, ` (y ${res.errors.length - 1} más)`) : ''));
  toast(parts.join(' · ') || T('Kitap eklenmedi', 'No book added', 'No se añadió ningún libro'), 4200);
}
const addBooks = async () => reportImport(await call('pickBooks'));
const addFolder = async () => reportImport(await call('pickFolder'));

let dropzone = null, depth = 0;
addEventListener('dragenter', (e) => { e.preventDefault(); if (readerOpen()) return; depth++; if (!dropzone) { dropzone = h('div', { class: 'dropzone' }, T('Kitapları buraya bırak', 'Drop the books here', 'Suelta aquí los libros')); document.body.append(dropzone); } });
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
    closable ? h('button', { class: 'tx', title: T('Sekmeyi kapat (⌘W)', 'Close tab (⌘W)', 'Cerrar pestaña (⌘W)'), onClick: (e) => { e.stopPropagation(); closeTab(id); } }, '×') : null);
  tabsEl.replaceChildren(tab('lib', T('Kütüphane', 'Library', 'Biblioteca'), false), ...tabs.list.map((t) => tab(t.id, t.title, true)));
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
    if (!tabs.list.some((t) => t.id === b.id)) tabs.list.push({ id: b.id, title: b.title || T('Kitap', 'Book', 'Libro') });
    tabs.active = b.id; renderTabs();
    await openReader(b.id);
    if (Date.now() - lastSync > 15000) runSync(false);
  } catch (e) {
    toast(T('Kitap açılamadı: ', 'The book couldn\'t be opened: ', 'No se pudo abrir el libro: ') + (e.message || e).toString().replace(/^Error invoking remote method 'api': Error: /, ''), 5000);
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
  if (r.error) { if (loud) toast(T('Eşitleme olmadı: ', 'Sync failed: ', 'No se pudo sincronizar: ') + r.error, 5000); return; }
  if (loud || r.books || r.positions || r.notes || r.removed) toast(r.text, 4000);
  if (!readerOpen()) renderLibrary(); else readerCommand('synced', r);
  if (syncAgain) { syncAgain = false; runSync(false); }
}

// ---------- Google sign-in (device flow) ----------
const google = { dev: null, busy: false, msg: '' };
function googleRows(sy, draw) {
  const g = sy.google;
  if (g.signedIn) return [field(T(`Bağlı: ${g.email || 'Google hesabı'}`, `Connected: ${g.email || 'Google account'}`, `Conectado: ${g.email || 'cuenta de Google'}`), h('button', { class: 'btn small', onClick: async () => { await call('googleSignOut'); await refresh(); draw(); } }, T('Çıkış yap', 'Sign out', 'Cerrar sesión')), T('Veriler kendi Drive’ındaki “Papyrio Sync” klasöründe durur; uygulama Drive’da yalnızca kendi dosyalarını görür.', 'The data is kept in the “Papyrio Sync” folder of your own Drive; the app can only see its own files there.', 'Los datos se guardan en la carpeta “Papyrio Sync” de tu propio Drive; la app solo ve ahí sus propios archivos.'))];
  if (!g.ready) return [h('p', { class: 'note' }, T('Bu sürümde Google anahtarı tanımlı değil; “Ortak klasör” yöntemini kullan.', 'This build has no Google key; use the “Shared folder” method.', 'Esta versión no tiene clave de Google; usa el método “Carpeta compartida”.'))];
  if (google.dev) return [
    h('p', { class: 'note' }, T('Tarayıcıda açılan sayfaya şu kodu yaz ve Google hesabını seç:', 'Enter this code on the page that opened in your browser and choose your Google account:', 'Escribe este código en la página que se ha abierto en el navegador y elige tu cuenta de Google:')),
    h('div', { style: { fontSize: '26px', letterSpacing: '4px', fontWeight: 700, textAlign: 'center', padding: '8px 0' } }, google.dev.userCode),
    h('div', { style: { display: 'flex', gap: '8px', justifyContent: 'center' } },
      h('button', { class: 'btn small', onClick: () => { navigator.clipboard.writeText(google.dev.userCode); toast(T('Kod kopyalandı', 'Code copied', 'Código copiado')); } }, T('Kodu kopyala', 'Copy code', 'Copiar código')),
      h('button', { class: 'btn small', onClick: () => call('openExternal', google.dev.url) }, T('Sayfayı aç', 'Open the page', 'Abrir la página')),
      h('button', { class: 'btn small', onClick: () => { google.dev = null; draw(); } }, T('Vazgeç', 'Cancel', 'Cancelar'))),
    google.msg ? h('p', { class: 'note' }, google.msg) : null];
  return [field(T('Google hesabı', 'Google account', 'Cuenta de Google'), h('button', { class: 'btn primary small', onClick: () => googleLogin(draw) }, T('Google ile giriş', 'Sign in with Google', 'Iniciar sesión con Google')), google.msg || T('Tarayıcıda bir kod girerek bağlanırsın; şifreni uygulama görmez.', 'You connect by entering a code in your browser; the app never sees your password.', 'Te conectas escribiendo un código en el navegador; la app nunca ve tu contraseña.'))];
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
    if (r.retry) { if (++netFails >= 60) { google.dev = null; google.msg = T('İnternet bağlantısı kurulamadı: ', 'No internet connection: ', 'Sin conexión a internet: ') + (r.note || ''); draw(); return; } continue; }
    netFails = 0;
    if (r.error) { google.dev = null; google.msg = r.error; draw(); return; }
    if (r.email) { google.dev = null; google.msg = ''; await refresh(); draw(); runSync(true); return; }
  }
}

// ---------- settings ----------
let grState = { userId: '' };
export function openSettings() {
  dialog({ title: T('Ayarlar', 'Settings', 'Ajustes'), wide: true, build: (body, close) => {
    const draw = () => {
      const st = settings(), sy = state.snap.sync;
      body.replaceChildren(
        h('div', { class: 'sec' }, T('Görünüm', 'Appearance', 'Apariencia')),
        field(T('Uygulama teması', 'App theme', 'Tema de la app'), segmented([['SYSTEM', T('Sistem', 'System', 'Sistema')], ['LIGHT', T('Açık', 'Light', 'Claro')], ['DARK', T('Koyu', 'Dark', 'Oscuro')]], st.uiTheme, (v) => setSettings({ uiTheme: v }))),
        field(T('Parlaklık (karartma)', 'Dimming', 'Atenuación'), slider(0, 0.7, 0.01, st.dim || 0, (v) => setSettings({ dim: v })), T('Mac’in parlaklığını değiştirmez; uygulamayı karartır.', 'Darkens the app; the brightness of your Mac doesn\'t change.', 'Oscurece la app; el brillo de tu Mac no cambia.')),
        h('div', { class: 'sec' }, T('Göz konforu', 'Eye comfort', 'Confort visual')),
        field(T('Sıcak (mavi ışık filtreli) ekran', 'Warm screen (blue light filter)', 'Pantalla cálida (filtro de luz azul)'), segmented([['OFF', T('Kapalı', 'Off', 'No')], ['ON', T('Açık', 'On', 'Sí')], ['EVENING', T('Akşamları', 'Evenings', 'Por la noche')]], st.warmMode, (v) => setSettings({ warmMode: v })), T('Akşamları: 19.00 – 07.00 arası', 'Evenings: from 7 pm to 7 am', 'Por la noche: de 19:00 a 7:00')),
        field(T('Yoğunluk', 'Strength', 'Intensidad'), slider(0, 1, 0.01, st.warmth, (v) => setSettings({ warmth: v }))),
        h('div', { class: 'sec' }, T('Okuma', 'Reading', 'Leyendo')),
        field(T('Açılışta son kitabı aç', 'Open the last book at start', 'Abrir el último libro al iniciar'), toggle(st.openLastBook, (v) => setSettings({ openLastBook: v }))),
        field(T('Sesli okuma hızı', 'Read-aloud speed', 'Velocidad de la lectura en voz alta'), slider(0.6, 2, 0.05, st.speechRate, (v) => setSettings({ speechRate: v }))),
        field(T('PDF sayfaya sığdırma', 'Fit PDF to', 'Ajustar el PDF a'), segmented([['PAGE', T('Sayfa', 'Page', 'Página')], ['WIDTH', T('Genişlik', 'Width', 'Ancho')]], st.pdfFit, (v) => setSettings({ pdfFit: v }))),
        field(T('PDF’e tema uygula', 'Apply the theme to PDFs', 'Aplicar el tema a los PDF'), toggle(st.pdfTheme, (v) => setSettings({ pdfTheme: v }))),
        field(T('Kindle vurguları', 'Kindle highlights', 'Resaltados del Kindle'), h('button', { class: 'btn', onClick: () => kindleImport() }, T('Al…', 'Import…', 'Importar…')), T('Kindle’daki vurgu ve notları Papyrio’ya aktarır.', 'Brings your Kindle highlights and notes into Papyrio.', 'Trae a Papyrio los resaltados y las notas de tu Kindle.')),
        field(T('Çevrimdışı sözlük', 'Offline dictionary', 'Diccionario sin conexión'), (() => { const sel = h('select', { class: 'ttssel', onChange: () => localStorage.setItem('okur.dict', sel.value) }); call('dictList').then((l) => l.forEach((d) => sel.append(h('option', { value: d.id, selected: d.id === (localStorage.getItem('okur.dict') || T('en-tr', 'en-en', 'en-es')) }, d.label)))); return sel; })(), T('Seçili kelimenin anlamı bu sözlükten gelir.', 'The meaning of a selected word comes from this dictionary.', 'El significado de la palabra seleccionada sale de este diccionario.')),
        field(T('Sözcük defteri', 'Vocabulary notebook', 'Cuaderno de vocabulario'), h('button', { class: 'btn', onClick: () => vocabDialog() }, T('Aç…', 'Open…', 'Abrir…')), T('Çevirdiğin kelimeler; CSV olarak dışa aktarılır.', 'The words you looked up; can be exported as CSV.', 'Las palabras que has consultado; se pueden exportar como CSV.')),
        h('div', { class: 'sec' }, 'Goodreads'),
        ...goodreadsRows(draw),
        field(T('Yazı tipleri ve arka planlar', 'Fonts and backgrounds', 'Tipos de letra y fondos'), h('button', { class: 'btn', onClick: () => fontsDialog() }, T('Yönet…', 'Manage…', 'Gestionar…'))),
        h('div', { class: 'sec' }, T('Cihazlar arası eşitleme', 'Sync between devices', 'Sincronización entre dispositivos')),
        h('p', { class: 'note' }, T('Okuma konumu, durum, yer imleri, notlar, vurgular (PDF dahil), koleksiyonlar, tema ve okuma süreleri telefonla eşitlenir. İki cihazda da aynı yöntemi seç.', 'Reading position, status, bookmarks, notes, highlights (PDF too), collections, theme and reading times are synced with your phone. Choose the same method on both devices.', 'La posición de lectura, el estado, los marcadores, las notas, los resaltados (también en PDF), las colecciones, el tema y los tiempos de lectura se sincronizan con tu teléfono. Elige el mismo método en los dos dispositivos.')),
        field(T('Yöntem', 'Method', 'Método'), segmented([['google', T('Google hesabı', 'Google account', 'Cuenta de Google')], ['folder', T('Ortak klasör', 'Shared folder', 'Carpeta compartida')]], sy.mode, (v) => call('syncSet', { mode: v }).then(refresh).then(draw))),
        ...(sy.mode === 'google' ? googleRows(sy, draw) : [
          field(T('Klasör', 'Folder', 'Carpeta'), h('div', { style: { display: 'flex', gap: '8px', alignItems: 'center' } }, h('span', { class: 'note', style: { maxWidth: '230px', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', margin: 0 } }, sy.folder || T('Seçilmedi', 'Not chosen', 'Sin elegir')), h('button', { class: 'btn small', onClick: async () => { const p = await call('syncPick'); if (p) { await refresh(); draw(); runSync(true); } } }, sy.folder ? T('Değiştir', 'Change', 'Cambiar') : T('Seç…', 'Choose…', 'Elegir…'))), T('Syncthing, iCloud Drive ya da Google Drive klasörü. Uygulama internete bağlanmaz; klasörü senin eşitleme aracın taşır.', 'A Syncthing, iCloud Drive or Google Drive folder. The app doesn\'t go online for this; your sync tool carries the folder.', 'Una carpeta de Syncthing, iCloud Drive o Google Drive. La app no se conecta a internet para esto; tu herramienta de sincronización se encarga de la carpeta.'))]),
        field(T('Bu cihazın adı', 'Name of this device', 'Nombre de este dispositivo'), h('input', { type: 'text', value: sy.deviceName, onChange: (e) => call('syncSet', { deviceName: e.target.value.trim() || sy.deviceName }).then(refresh) })),
        field(T('Kitap dosyalarını da eşitle', 'Sync the book files too', 'Sincronizar también los archivos de los libros'), toggle(sy.files, (v) => call('syncSet', { files: v }).then(refresh)), T('Kapalıysa yalnızca konum ve notlar eşitlenir.', 'If off, only positions and notes are synced.', 'Si está desactivado, solo se sincronizan la posición y las notas.')),
        field(sy.last ? T(`Son eşitleme: ${new Date(sy.last).toLocaleString(LOCALE)}`, `Last sync: ${new Date(sy.last).toLocaleString(LOCALE)}`, `Última sincronización: ${new Date(sy.last).toLocaleString(LOCALE)}`) : T('Henüz eşitlenmedi', 'Not synced yet', 'Todavía sin sincronizar'), h('button', { class: 'btn', onClick: async () => { await runSync(true); draw(); } }, T('Şimdi eşitle', 'Sync now', 'Sincronizar ahora')), sy.lastResult || null),
        h('p', { class: 'note' }, `Papyrio ${state.snap.version}`));
    };
    draw();
    call('goodreadsState').then((g) => { grState = g; draw(); });
  }, buttons: [{ label: T('Tamam', 'OK', 'Aceptar'), kind: 'primary', run: (c) => c() }] });
}

// ---------- vocabulary notebook ----------
async function vocabDialog() {
  let list = await call('vocabList');
  dialog({ title: T('Sözcük defteri', 'Vocabulary notebook', 'Cuaderno de vocabulario'), wide: true, build: (body) => {
    const draw = () => {
      const day = (t) => new Date(t).toLocaleDateString(LOCALE, { day: 'numeric', month: 'long', year: 'numeric' });
      body.replaceChildren(h('div', { class: 'vocab' }, list.length ? list.map((e) => {
        const mean = h('div', { class: 'vmean', title: T('Anlamı düzenlemek için tıkla', 'Click to edit the meaning', 'Haz clic para editar el significado'), onClick: () => {
          const inp = h('input', { type: 'text', value: e.meaning });
          const done = async () => { const v = inp.value.trim(); if (v !== e.meaning) { await call('vocabEdit', e.id, v); e.meaning = v; } mean.replaceChildren(e.meaning); };
          inp.addEventListener('blur', done); inp.addEventListener('keydown', (k) => { if (k.key === 'Enter') inp.blur(); if (k.key === 'Escape') { inp.value = e.meaning; inp.blur(); } });
          mean.replaceChildren(inp); inp.focus();
        } }, e.meaning);
        return h('div', { class: 'vrow' },
          h('div', { style: { flex: 1, minWidth: 0 } }, h('b', null, e.word), mean, h('div', { class: 'note', style: { margin: 0, fontSize: '11.5px' } }, [e.bookTitle, day(e.createdAt), e.count > 1 ? T(`${e.count} kez`, `${e.count} times`, `${e.count} veces`) : ''].filter(Boolean).join(' · '))),
          h('button', { class: 'icon', title: T('Sil', 'Delete', 'Eliminar'), onClick: async () => { await call('vocabRemove', e.id); list = list.filter((x) => x.id !== e.id); draw(); } }, '✕'));
      }) : h('p', { class: 'note' }, T('Henüz kelime yok. Okurken bir kelimeyi seçip Çevir’e bastığında buraya eklenir.', 'No words yet. Select a word while reading and click Translate to add it here.', 'Todavía no hay palabras. Selecciona una palabra al leer y haz clic en Traducir para añadirla aquí.'))));
    };
    draw();
  }, buttons: [
    { label: T('Tümünü sil', 'Delete all', 'Eliminar todo'), kind: 'danger', run: () => { if (list.length) confirmBox(T('Sözcük defterini sil', 'Delete the vocabulary notebook', 'Eliminar el cuaderno de vocabulario'), T(`${list.length} kelime silinsin mi?`, `Delete ${list.length} ${list.length === 1 ? 'word' : 'words'}?`, `¿Eliminar ${list.length} ${list.length === 1 ? 'palabra' : 'palabras'}?`), T('Sil', 'Delete', 'Eliminar'), async () => { await call('vocabClear'); list = []; toast(T('Sözcük defteri silindi', 'Vocabulary notebook deleted', 'Cuaderno de vocabulario eliminado')); }, true); } },
    { label: T('CSV olarak kaydet…', 'Save as CSV…', 'Guardar como CSV…'), run: async () => { const f = await call('vocabSaveCsv'); if (f) toast(T('Kaydedildi', 'Saved', 'Guardado')); } },
    { label: T('Kapat', 'Close', 'Cerrar'), kind: 'primary', run: (c) => c() }] });
}

// ---------- Goodreads ----------
const GR_LABEL = { read: T('Okundu', 'Read', 'Leídos'), 'currently-reading': T('Okunuyor', 'Reading', 'Leyendo'), 'to-read': T('Okunacak', 'To read', 'Por leer') };
const GR_TABS = [['', T('Tümü', 'All', 'Todos')], ['to-read', T('Okunacak', 'To read', 'Por leer')], ['currently-reading', T('Okunuyor', 'Reading', 'Leyendo')], ['read', T('Okundu', 'Read', 'Leídos')]];

function goodreadsRows(draw) {
  const g = grState;
  const run = async () => {
    toast(T('Goodreads penceresi açıldı…', 'The Goodreads window is open…', 'La ventana de Goodreads está abierta…'));
    const r = await call('goodreadsSync');
    grState = r; draw();
    toast(r.error ? r.error : 'Goodreads: ' + r.message, 5000);
  };
  if (!g.userId) return [field(T('Goodreads hesabı', 'Goodreads account', 'Cuenta de Goodreads'), h('button', { class: 'btn', onClick: run }, T('Giriş yap', 'Sign in', 'Iniciar sesión')), T('Giriş Goodreads’in kendi sayfasında yapılır; şifreni Papyrio görmez. Sonra kitapların otomatik okunur.', 'You sign in on Goodreads\' own page; Papyrio never sees your password. Your books are then read automatically.', 'Inicias sesión en la propia página de Goodreads; Papyrio nunca ve tu contraseña. Después tus libros se leen automáticamente.'))];
  return [
    field(T('Bağlı hesap', 'Connected account', 'Cuenta conectada'), h('span', { class: 'note', style: { margin: 0 } }, g.profileUrl.replace('https://', ''))),
    field(g.lastAt ? T(`Son senkronizasyon: ${new Date(g.lastAt).toLocaleString(LOCALE)}`, `Last sync: ${new Date(g.lastAt).toLocaleString(LOCALE)}`, `Última sincronización: ${new Date(g.lastAt).toLocaleString(LOCALE)}`) : T('Henüz senkronize edilmedi', 'Not synced yet', 'Todavía sin sincronizar'), h('button', { class: 'btn', onClick: run }, T('Şimdi senkronize et', 'Sync now', 'Sincronizar ahora')), g.message ? T('Son sonuç: ', 'Last result: ', 'Último resultado: ') + g.message : null),
    field(T('Çıkış', 'Sign out', 'Cerrar sesión'), h('button', { class: 'btn', onClick: () => confirmBox(T('Goodreads’ten çıkış', 'Sign out of Goodreads', 'Cerrar sesión en Goodreads'), T('Goodreads kitapları ve oturum bu Mac’ten silinsin mi? Hesabın etkilenmez.', 'Delete the Goodreads books and the session from this Mac? Your account is not affected.', '¿Eliminar de este Mac los libros de Goodreads y la sesión? Tu cuenta no se ve afectada.'), T('Çıkış yap', 'Sign out', 'Cerrar sesión'), async () => { grState = await call('goodreadsSignOut'); draw(); }, true) }, T('Çıkış yap', 'Sign out', 'Cerrar sesión'))),
  ];
}

async function goodreadsOpen() {
  let g = await call('goodreadsState');
  if (!g.userId) {
    toast(T('Goodreads giriş penceresi açılıyor…', 'Opening the Goodreads sign-in window…', 'Abriendo la ventana de inicio de sesión de Goodreads…'));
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
      const books = g.books.filter((b) => !tab || b.shelf === tab).sort((a, b) => (b.shelf === 'read' ? b.readAt : b.addedAt) - (a.shelf === 'read' ? a.readAt : a.addedAt) || a.title.localeCompare(b.title, LOCALE));
      const day = (t) => new Date(t).toLocaleDateString(LOCALE, { day: 'numeric', month: 'long', year: 'numeric' });
      body.replaceChildren(
        h('div', { class: 'chips' }, GR_TABS.map(([v, l]) => h('button', { class: 'chip' + (tab === v ? ' on' : ''), onClick: () => { tab = v; draw(); } }, `${l} · ${g.books.filter((b) => !v || b.shelf === v).length}`)),
          h('button', { class: 'btn small', style: { marginLeft: 'auto' }, onClick: async () => { toast(T('Goodreads penceresi açıldı…', 'The Goodreads window is open…', 'La ventana de Goodreads está abierta…')); g = await call('goodreadsSync'); grState = g; draw(); toast(g.error ? g.error : 'Goodreads: ' + g.message, 5000); } }, T('Şimdi senkronize et', 'Sync now', 'Sincronizar ahora'))),
        g.status === 'error' || g.status === 'partial' ? h('p', { class: 'note' }, g.message + (g.lastAt ? T(` Son başarılı güncelleme: ${new Date(g.lastAt).toLocaleString(LOCALE)}`, ` Last successful update: ${new Date(g.lastAt).toLocaleString(LOCALE)}`, ` Última actualización correcta: ${new Date(g.lastAt).toLocaleString(LOCALE)}`) : '')) : null,
        ...(books.length ? books.map((b) => h('div', { class: 'statrow', style: { alignItems: 'flex-start', gap: '14px' } },
          h('div', { style: { width: '56px', flex: 'none' } }, b.cover ? h('div', { class: 'cover' }, h('img', { src: b.cover, loading: 'lazy', draggable: false })) : cover({ title: b.title, author: b.author })),
          h('div', { style: { flex: 1, minWidth: 0 } },
            h('b', null, b.title), h('div', { class: 'note', style: { margin: '2px 0' } }, b.author),
            h('div', { class: 'note', style: { margin: '2px 0' } }, [GR_LABEL[b.shelf], b.isbn13 || b.isbn ? 'ISBN ' + (b.isbn13 || b.isbn) : '', b.avg ? T(`Goodreads puanı ${b.avg.toFixed(2)}`, `Goodreads rating ${b.avg.toFixed(2)}`, `Valoración en Goodreads: ${b.avg.toFixed(2)}`) : '', b.my ? T('Senin puanın ', 'Your rating ', 'Tu valoración ') + '★'.repeat(b.my) + '☆'.repeat(5 - b.my) : '', b.readAt ? T('Okuma tarihi ', 'Read on ', 'Leído el ') + day(b.readAt) : '', b.addedAt ? T('Rafa eklendi ', 'Shelved on ', 'En la estantería desde el ') + day(b.addedAt) : ''].filter(Boolean).join(' · '))))) : [h('p', { class: 'note' }, g.books.length ? T('Bu rafta kitap yok.', 'No books on this shelf.', 'No hay libros en esta estantería.') : T('Henüz Goodreads kitabı yok.', 'No Goodreads books yet.', 'Todavía no hay libros de Goodreads.'))]),
        g.lastAt ? h('p', { class: 'note' }, T(`Son güncelleme: ${new Date(g.lastAt).toLocaleString(LOCALE)}`, `Last update: ${new Date(g.lastAt).toLocaleString(LOCALE)}`, `Última actualización: ${new Date(g.lastAt).toLocaleString(LOCALE)}`)) : null);
    };
    draw();
  }, buttons: [{ label: T('Tamam', 'OK', 'Aceptar'), kind: 'primary', run: (c) => c() }] });
}

// ---------- Kindle highlights ----------
async function kindleImport() {
  const found = await call('kindleFind');
  const go = async (close) => {
    close();
    toast(T('Kindle vurguları okunuyor…', 'Reading the Kindle highlights…', 'Leyendo los resaltados del Kindle…'));
    const r = await call('kindleImport', found);
    if (!r) return;
    await refresh();
    kindleReport(r);
  };
  dialog({ title: T('Kindle vurgularını al', 'Import Kindle highlights', 'Importar resaltados del Kindle'), build: (body) => body.append(
    h('p', null, found ? T('Bağlı Kindle bulundu. Vurgular ve notlar, kütüphanedeki aynı adlı kitaplara eklenecek.', 'A Kindle is connected. Its highlights and notes will be added to the books with the same title in your library.', 'Hay un Kindle conectado. Sus resaltados y notas se añadirán a los libros de tu biblioteca que tengan el mismo título.') : T('Kindle’ı USB ile bağlayıp “My Clippings.txt” dosyasını (Kindle’ın “documents” klasöründe) seç. Vurgular ve notlar, kütüphanedeki aynı adlı kitaplara eklenecek.', 'Connect the Kindle over USB and choose the file “My Clippings.txt” (in the Kindle\'s “documents” folder). Highlights and notes are added to the books with the same title in your library.', 'Conecta el Kindle por USB y elige el archivo “My Clippings.txt” (en la carpeta “documents” del Kindle). Los resaltados y las notas se añaden a los libros de tu biblioteca que tengan el mismo título.')),
    h('p', { class: 'note' }, T('Kindle yalnızca vurgu metnini verir; Papyrio bu metni kitapta bulup işaretler. Daha önce aktarılanlar tekrar eklenmez. Kitaplar telefonla eşitlenir.', 'Kindle only gives the text of a highlight; Papyrio finds that text in the book and marks it. What was imported before is not added again. The books are synced with your phone.', 'El Kindle solo da el texto de un resaltado; Papyrio busca ese texto en el libro y lo marca. Lo que ya se importó no se añade otra vez. Los libros se sincronizan con tu teléfono.'))),
  buttons: [{ label: T('Vazgeç', 'Cancel', 'Cancelar'), run: (c) => c() }, { label: found ? T('Aktar', 'Import', 'Importar') : T('Dosya seç…', 'Choose a file…', 'Elegir un archivo…'), kind: 'primary', run: go }] });
}
function kindleReport(r) {
  if (r.error) { toast(T('Aktarılamadı: ', 'Import failed: ', 'No se pudo importar: ') + r.error, 5000); return; }
  const lost = r.books.flatMap((b) => b.unplaced.map((t) => `${b.title}: ${t}`));
  dialog({ title: T('Kindle aktarımı', 'Kindle import', 'Importación del Kindle'), wide: true, build: (body) => {
    body.append(h('p', null, T(`${r.added} vurgu eklendi`, `${r.added} ${r.added === 1 ? 'highlight' : 'highlights'} added`, `Añadidos: ${r.added} ${r.added === 1 ? 'resaltado' : 'resaltados'}`) + (r.existing ? T(`, ${r.existing} zaten vardı`, `, ${r.existing} already there`, `, ya estaban: ${r.existing}`) : '') + (r.unplaced ? T(`, ${r.unplaced} metin kitapta bulunamadı`, `, ${r.unplaced} not found in the book`, `, no encontrados en el libro: ${r.unplaced}`) : '') + '.'));
    for (const b of r.books) body.append(h('p', { class: 'note', style: { margin: '4px 0' } }, `${b.title} — ${b.unsupported ? T('PDF kitaplara aktarılmaz', 'can\'t be imported into PDF books', 'no se puede importar en libros PDF') : b.error ? T('açılamadı', 'couldn\'t be opened', 'no se pudo abrir') : T(`${b.added} eklendi`, `${b.added} added`, `Añadidos: ${b.added}`) + (b.existing ? T(`, ${b.existing} vardı`, `, ${b.existing} already there`, `, ya estaban: ${b.existing}`) : '') + (b.unplaced.length ? T(`, ${b.unplaced.length} bulunamadı`, `, ${b.unplaced.length} not found`, `, no encontrados: ${b.unplaced.length}`) : '')}`));
    if (r.missing.length) body.append(h('p', { class: 'note' }, T('Kütüphanede bulunamayan kitaplar: ', 'Books not found in the library: ', 'Libros que no están en la biblioteca: ') + r.missing.join('; ') + T('. Başlığı Kindle’dakiyle aynı olan kitabı ekleyip yeniden dene.', '. Add the book with the same title as on the Kindle and try again.', '. Añade el libro con el mismo título que en el Kindle e inténtalo de nuevo.')));
    if (!r.books.length && !r.missing.length) body.append(h('p', { class: 'note' }, T('Dosyada vurgu bulunamadı.', 'No highlights found in the file.', 'No se encontraron resaltados en el archivo.')));
  }, buttons: [...(lost.length ? [{ label: T('Bulunamayanları kopyala', 'Copy the ones not found', 'Copiar los no encontrados'), run: () => { navigator.clipboard.writeText(lost.join('\n\n')); toast(T('Kopyalandı', 'Copied', 'Copiado')); } }] : []), { label: T('Tamam', 'OK', 'Aceptar'), kind: 'primary', run: (c) => c() }] });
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
    toast(T('Dosya alındı: ', 'File read: ', 'Archivo leído: ') + String(paths[0]).split('/').pop(), 2500);
    const res = await call('importPaths', paths);
    await refresh();
    const id = res && (res.added[0] || res.duplicates[0]);
    const b = id && state.snap.books.find((x) => x.id === id);
    if (b) { if (readerOpen()) closeReader(); await openBook(b); }
    else if (res && res.errors.length) toast(res.errors[0], 5000);
  } catch (e) { toast(T('Dosya açılamadı: ', 'The file couldn\'t be opened: ', 'No se pudo abrir el archivo: ') + (e.message || e), 5000); }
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
