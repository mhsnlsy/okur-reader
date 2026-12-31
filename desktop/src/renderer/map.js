// The map of the open book: the shared map page (assets/map) in a frame, with the list, the card of a place and the reader's corrections around it.
// Same behaviour as BookMap.kt on Android; everything it shows comes from src/main/places.js.
import { h, call, toast, dialog, T } from './core.js';

const STATUS = { APPROX: T('yaklaşık', 'approximate', 'aproximado'), UNKNOWN: T('yeri bilinmiyor', 'place unknown', 'lugar desconocido') };
const css = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();

/** ctx: { token, here(), go(location), closed() }. Returns { close, back }. */
export function openMap(root, ctx) {
  let v = { places: [] }, all = false, chosen = null, picking = null, page = null, ready = false, fitted = -1, timer = null, drawn = '', failed = false, gone = false, listing = false;
  const api = (name, ...a) => call(name, ctx.token, ...a);
  const status = h('span', { class: 'mapstatus' }), again = h('button', { class: 'btn small', onClick: async () => { await api('mapAgain'); load(); } }, T('Yeniden dene', 'Try again', 'Intentar de nuevo'));
  const allBtn = h('button', { class: 'chip', onClick: () => { all = !all; chosen = null; fitted = -1; allBtn.classList.toggle('on', all); load(); } }, T('Hepsini göster', 'Show all', 'Mostrar todo'));
  const addBtn = h('button', { class: 'icon', title: T('Yer ekle', 'Add a place', 'Añadir un lugar'), onClick: () => editor(null) }, '+'), listBtn = h('button', { class: 'icon', title: T('Yer listesi', 'List of places', 'Lista de lugares'), onClick: () => { listing = !listing; paint(); } }, '☰');
  const body = h('div', { class: 'mapbody' }), card = h('div', { class: 'mapcard' }), list = h('div', { class: 'maplist' }), message = h('div', { class: 'mapmsg' }), bar = h('i');
  const el = h('div', { class: 'mapview' },
    h('div', { class: 'rbar top drag', style: { position: 'relative' } }, h('button', { class: 'icon', title: T('Kitaba dön (Esc)', 'Back to the book (Esc)', 'Volver al libro (Esc)'), onClick: () => back(true) }, '‹'), h('b', { class: 'maptitle' }, T('Kitabın haritası', 'Map of the book', 'Mapa del libro')), status, again, h('span', { style: { flex: 1 } }), allBtn, addBtn, listBtn),
    h('div', { class: 'mapbar' }, bar), body);
  root.append(el);
  for (const x of [again, allBtn, addBtn, listBtn]) x.style.display = 'none';

  const run = (fn) => { if (ready && page.contentWindow && page.contentWindow.PM) fn(page.contentWindow.PM); };
  window.__okurMap = (e) => {
    if (e.type === 'loaded') {
      ready = true;
      const dark = document.documentElement.dataset.theme === 'dark';
      run((pm) => pm.init({ dark, warm: false, colors: { paper: css('--surface'), ink: css('--text'), accent: css('--accent') } }));
      page.contentWindow.addEventListener('keydown', (k) => { if (k.key === 'Escape') { k.preventDefault(); back(); } });
      drawn = ''; paint();
    } else if (e.type === 'place') { chosen = e.id || null; paint(); } else if (e.type === 'failed') { failed = true; paint(); } else if (e.type === 'ready') { failed = false; paint(); }
  };

  function note() {
    body.replaceChildren(h('div', { class: 'mapnote' }, h('h2', null, T('Harita nasıl oluşuyor?', 'How is the map made?', '¿Cómo se hace el mapa?')),
      h('p', null, T('Papyrio kitapta geçen yer adlarını bu Mac’te bulur. Nerede olduklarını öğrenmek için yalnızca bu adları internette Wikidata ve OpenStreetMap’e sorar.', 'Papyrio finds the place names of the book on this Mac. To learn where they are, it asks Wikidata and OpenStreetMap on the internet for these names only.', 'Papyrio busca en este Mac los nombres de lugar del libro. Para saber dónde están, consulta en internet, en Wikidata y OpenStreetMap, solo esos nombres.')),
      h('p', null, T('Kitabın metni bilgisayarından çıkmaz.', 'The text of the book never leaves your computer.', 'El texto del libro nunca sale de tu equipo.')),
      h('p', { class: 'note' }, T('Arama birkaç dakika sürer, bu sırada okumaya devam edebilirsin. Harita görüntüsü OpenFreeMap’ten gelir.', 'The search takes a few minutes; you can keep reading meanwhile. The map itself comes from OpenFreeMap.', 'La búsqueda tarda unos minutos; mientras tanto puedes seguir leyendo. El mapa procede de OpenFreeMap.')),
      h('div', null, h('button', { class: 'btn primary', id: 'mapAllow', onClick: async () => { await api('mapAllow'); load(); } }, T('Yerleri ara', 'Find the places', 'Buscar los lugares')), h('button', { class: 'btn', onClick: close }, T('Vazgeç', 'Cancel', 'Cancelar')))));
  }
  async function load() {
    clearTimeout(timer);
    const got = await api('mapView', all);
    if (gone || !got) return;
    v = got;
    if (v.note) return note();
    if (!page) {
      page = h('iframe', { src: 'okur://local/map/map.html', class: 'mapframe' });
      body.replaceChildren(page, message, card, list);
      for (const x of [allBtn, addBtn, listBtn]) x.style.display = '';
    }
    paint();
    clearTimeout(timer);
    if (v.part >= 0) timer = setTimeout(load, 1000);
  }

  function paint() {
    if (gone || !page) return;
    const n = v.places.length, busy = v.part >= 0;
    status.textContent = busy ? T(`Yerler aranıyor… %${Math.floor(v.part * 100)}`, `Looking for places… ${Math.floor(v.part * 100)}%`, `Buscando lugares… ${Math.floor(v.part * 100)} %`) : v.state === 'offline' ? T('Bazı yerler sorulamadı', 'Some places couldn\'t be looked up', 'Algunos lugares no se pudieron consultar') : all ? T(`Kitabın tamamı: ${n} yer`, `Whole book: ${n} ${n === 1 ? 'place' : 'places'}`, `Todo el libro: ${n} ${n === 1 ? 'lugar' : 'lugares'}`) : T(`Okuduğun yere kadar: ${n} yer`, `As far as you've read: ${n} ${n === 1 ? 'place' : 'places'}`, `Hasta donde has leído: ${n} ${n === 1 ? 'lugar' : 'lugares'}`);
    bar.style.width = busy ? v.part * 100 + '%' : 0;
    again.style.display = !busy && v.state === 'offline' ? '' : 'none';
    const points = v.places.filter((p) => p.lat !== null), key = JSON.stringify([all, points.map((p) => [p.id, p.name, p.lat, p.lon, p.status, p.count])]);
    if (ready && key !== drawn) {
      // the view moves only when places come or the choice between read and whole book changes, never because one was corrected
      const refit = points.length > 0 && (fitted < 0 || Math.abs(points.length - fitted) > 1);
      run((pm) => pm.places(points.map((p) => ({ id: p.id, name: p.name, lat: p.lat, lon: p.lon, sure: p.status === 'SURE', count: p.count })), refit, all));
      if (points.length) fitted = points.length;
      drawn = key;
    }
    const p = v.places.find((x) => x.id === chosen);
    run((pm) => { const k = p ? p.id + p.lat : ''; if (k !== paint.last) { paint.last = k; pm.select(p ? p.id : 0, !!p && p.lat !== null); } });
    message.replaceChildren(...(failed ? [h('p', null, T('Harita yüklenemedi. İnternet gelince yeniden dene. Yerler listede duruyor.', 'The map couldn\'t be loaded. Try again when you are online. The places are in the list.', 'No se pudo cargar el mapa. Inténtalo de nuevo cuando tengas conexión. Los lugares están en la lista.')), h('button', { class: 'btn', onClick: () => { failed = false; run((pm) => pm.again()); paint(); } }, T('Yeniden dene', 'Try again', 'Intentar de nuevo'))]
      : v.state === 'done' && !busy && !n ? [h('p', null, T('Okuduğun yere kadar bir yer geçmedi. Okudukça burada açılacak.', 'No place has come up as far as you\'ve read. They will open here as you read.', 'Todavía no ha aparecido ningún lugar en lo que has leído. Se irán mostrando aquí a medida que leas.'))] : []));
    message.style.display = message.children.length ? '' : 'none';
    drawCard(p);
    list.style.display = listing ? '' : 'none'; listBtn.classList.toggle('on', listing);
    if (listing) list.replaceChildren(h('header', null, h('b', null, T('Yerler', 'Places', 'Lugares')), h('button', { class: 'icon', title: T('Kapat', 'Close', 'Cerrar'), onClick: () => { listing = false; paint(); } }, '✕')), h('div', { class: 'items' },
      n ? v.places.map((x) => h('button', { class: 'item' + (x.id === chosen ? ' on' : ''), onClick: () => { chosen = x.id; paint(); } }, x.name, h('small', null, [x.kind, STATUS[x.status], x.chapter].filter(Boolean).join(' · ')))) : h('p', { class: 'note' }, T('Henüz yer yok', 'No places yet', 'Todavía no hay lugares'))));
  }
  function drawCard(p) {
    card.style.display = picking || p ? '' : 'none';
    if (picking) {
      card.replaceChildren(h('p', null, T(`Haritayı kaydır, artı işareti ${picking.name} için doğru yere gelsin.`, `Move the map so that the cross is at the right place for ${picking.name}.`, `Mueve el mapa hasta que la cruz quede en el lugar correcto de ${picking.name}.`)),
        h('div', { class: 'row' }, h('button', { class: 'btn', onClick: stopPick }, T('Vazgeç', 'Cancel', 'Cancelar')), h('button', { class: 'btn primary', id: 'mapHere', onClick: () => run((pm) => { const [lat, lon] = JSON.parse(pm.center()), e = picking; stopPick(); save(e, { name: e.name, lat, lon }); }) }, T('Buraya koy', 'Put it here', 'Ponerlo aquí'))));
    } else if (p) {
      card.replaceChildren(...[h('div', { class: 'row' }, h('h3', null, p.name), h('button', { class: 'icon', title: T('Kapat', 'Close', 'Cerrar'), onClick: () => { chosen = null; paint(); } }, '✕')),
        h('small', null, [p.kind, STATUS[p.status], p.count > 1 ? T(`${p.count} kez geçti`, `mentioned ${p.count} ${p.count === 1 ? 'time' : 'times'}`, `mencionado ${p.count} ${p.count === 1 ? 'vez' : 'veces'}`) : ''].filter(Boolean).join(' · ')),
        p.chapter ? h('b', { class: 'chapter' }, p.chapter) : null, p.sentence ? h('p', { class: 'said' }, p.sentence) : null,
        h('div', { class: 'row' }, h('button', { class: 'btn primary', id: 'placeGo', onClick: () => { close(); ctx.go(p.location); } }, T('Sayfaya git', 'Go to the page', 'Ir a la página')), h('span', { style: { flex: 1 } }),
          h('button', { class: 'btn small', onClick: () => editor(p) }, T('Yerini düzelt', 'Correct the place', 'Corregir el lugar')), h('button', { class: 'btn small danger', onClick: () => remove(p) }, T('Sil', 'Delete', 'Eliminar')))].filter(Boolean));
    }
  }

  async function remove(p) {
    chosen = null; await api('mapHide', p.id); await load();
    const undo = h('div', { class: 'mapundo' }, T(`${p.name} silindi`, `${p.name} was deleted`, `Se eliminó ${p.name}`), h('button', { onClick: async () => { undo.remove(); await api('mapRestore', p.id); load(); } }, T('Geri al', 'Undo', 'Deshacer')));
    body.append(undo); setTimeout(() => undo.remove(), 6000);
  }
  async function save(e, o) {
    chosen = await api('mapPut', e.id || '', o, ctx.here()); await load();
    // the book names it only further on: it is kept, and shown when the reader gets there
    if (chosen && !v.places.some((p) => p.id === chosen)) { chosen = null; toast(T(`${o.name} eklendi. Kitapta geçtiği yere gelince haritada görünecek.`, `${o.name} was added. It will appear on the map when you reach it in the book.`, `Se añadió ${o.name}. Aparecerá en el mapa cuando llegues a él en el libro.`), 5000); }
  }
  function stopPick() { picking = null; run((pm) => pm.pick(false)); paint(); }

  /** A name, what the map services know under it, and the way to a spot chosen by hand. */
  function editor(p) {
    const name = h('input', { type: 'text', value: p ? p.name : '', id: 'placeField' }), ask = p ? h('input', { type: 'text', value: p.name }) : name, results = h('div', { class: 'mapresults' });
    const near = v.places.filter((x) => x.lat !== null).pop();
    let shut = null, busy = false;
    const search = async () => {
      const q = ask.value.trim(); if (q.length < 2 || busy) return;
      busy = true; results.replaceChildren(h('p', { class: 'note' }, T('Aranıyor…', 'Searching…', 'Buscando…')));
      try {
        const found = await call('mapLook', q, near ? [near.lat, near.lon] : null);
        results.replaceChildren(...(found.length ? found.map((o) => h('button', { class: 'item', onClick: () => { shut(); save({ id: p && p.id }, { name: name.value.trim() || o.name, lat: o.lat, lon: o.lon, about: o.detail, kind: o.kind === 'PLACE' ? '' : o.kind }); } }, o.name, h('small', null, o.about))) : [h('p', { class: 'note' }, T('Bu adla bir yer bulunamadı', 'No place found with this name', 'No se encontró ningún lugar con este nombre'))]));
      } catch (e) { results.replaceChildren(h('p', { class: 'note' }, T('İnternet bağlantısı yok', 'No internet connection', 'Sin conexión a internet'))); }
      busy = false;
    };
    const pick = () => {
      const n = name.value.trim(); if (n.length < 2) { toast(T('Önce kitaptaki adını yaz', 'First enter its name in the book', 'Escribe primero su nombre en el libro')); return; }
      shut(); chosen = null; picking = { id: p && p.id, name: n };
      run((pm) => (p && p.lat !== null ? pm.pick(true, p.lat, p.lon) : pm.pick(true))); paint();
    };
    ask.addEventListener('keydown', (e) => { if (e.key === 'Enter') search(); });
    const field = (label, input) => h('div', { class: 'field' }, h('label', null, label), input);
    shut = dialog({ title: p ? T('Yerini düzelt', 'Correct the place', 'Corregir el lugar') : T('Yer ekle', 'Add a place', 'Añadir un lugar'), build: (b) => { b.append(field(T('Kitaptaki adı', 'Name in the book', 'Nombre en el libro'), name)); if (p) b.append(field(T('Aranacak ad', 'Name to search for', 'Nombre que se busca'), ask)); b.append(results); setTimeout(() => ask.focus(), 50); },
      buttons: [{ label: T('Haritadan seç', 'Pick on the map', 'Elegir en el mapa'), run: pick }, { label: T('Ara', 'Search', 'Buscar'), kind: 'primary', run: search }] });
  }

  function close() { if (gone) return; gone = true; clearTimeout(timer); delete window.__okurMap; el.remove(); ctx.closed(); }
  /** One step back; from the button of the bar straight to the book. */
  function back(out) { if (picking) stopPick(); else if (!out && chosen) { chosen = null; paint(); } else if (!out && listing) { listing = false; paint(); } else close(); }
  load();
  return { close, back };
}
