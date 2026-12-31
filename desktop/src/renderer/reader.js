import { h, $, call, state, refresh, settings, setSettings, toast, menu, menuAt, dialog, confirmBox, field, toggle, segmented, slider, select, percent, clamp, durText, highlightsTextDialog, T, LANG, LOCALE } from './core.js';
import { quickPanel, advancedDialog } from './advanced.js';
import { openMap } from './map.js';

const root = $('#reader');
const SPEED = { SLOW: 600, NORMAL: 320, FAST: 160 };
const COLORS = ['#FFD54F', '#81C784', '#64B5F6', '#F48FB1'];
let R = null; // the open book

export const readerOpen = () => !!R;

// ---------- paths ----------
function resolvePath(base, href) {
  const hash = href.indexOf('#');
  const file = hash < 0 ? href : href.slice(0, hash);
  const frag = hash < 0 ? '' : href.slice(hash);
  if (!file) return base.split('#')[0] + frag;
  const parts = base.split('#')[0].split('/'); parts.pop();
  for (const seg of decodeURIComponent(file).split('/')) {
    if (seg === '..') parts.pop(); else if (seg !== '.' && seg !== '') parts.push(seg);
  }
  return parts.join('/') + frag;
}
const parseLoc = (s, max) => { const p = String(s || '').split(':'); return [clamp(parseInt(p[0], 10) || 0, 0, max), parseInt(p[1], 10) || 0, parseInt(p[2], 10) || 0]; };

// ---------- open / close ----------
export async function openReader(id) {
  if (R) closeReader(true);
  const info = await call('openBook', id);
  const config = JSON.parse(JSON.stringify(settings().reader));
  R = {
    id, info, config, pdf: info.type === 'PDF', startedAt: Date.now(), origin: null, bars: true, serial: 0, ready: false, waiting: null,
    chapter: 0, offset: 0, page: 0, pages: 1, visibleEnd: 0, counts: [], countingKey: '', countingChapter: -1, visited: new Set(), highlights: info.highlights.slice(), bookmarks: info.bookmarks.slice(),
    searchMark: null, spoken: null, speaking: false, turns: 0, map: null, panel: null, selection: null, lastSave: 0, wheel: { acc: 0, until: 0 }, position: null, lastLocation: info.location || '',
  };
  build();
  document.documentElement.requestFullscreen && null;
  root.classList.remove('hidden');
  state.view = 'reader';
  applyTheme();
  if (R.pdf) await openPdf(); else openReflow();
  flashBars();
}

const viewState = new Map(); // per book, this session: PDF zoom and scroll survive tab switches
export function closeReader(silent) {
  if (!R) return;
  if (R.map) R.map.close();
  if (R.io) R.io.disconnect();
  if (R.pdf && R.wrap && R.holder) viewState.set(R.id, { zoom: R.zoom || 1, page: R.page, fx: R.wrap.scrollLeft / Math.max(1, R.wrap.scrollWidth), fy: R.wrap.scrollTop / Math.max(1, R.wrap.scrollHeight) });
  stopSpeaking();
  flushPosition();
  const spent = Date.now() - R.startedAt;
  if (spent > 5000 && R.lastLocation) call('addHistory', R.id, R.lastLocation, spent);
  if (R.info.token) call('closeBook', R.info.token);
  clearTimeout(R.hideTimer);
  document.removeEventListener('keydown', onKey, true);
  document.removeEventListener('mousemove', onMouse, true);
  document.removeEventListener('wheel', onWheelTop, { capture: true });
  R = null;
  root.replaceChildren();
  root.classList.add('hidden');
  state.view = 'library';
  if (!silent) window.__showLibrary();
}

// ---------- UI skeleton ----------
function palette() {
  const r = R.config.reader;
  return (r.palettes && r.palettes[r.theme]) || state.snap.meta.PALETTES[r.theme === 'SEPIA' || r.theme === 'NIGHT' ? r.theme : 'DAY'];
}
function applyTheme() {
  const p = palette();
  root.style.setProperty('--rbg', p.background);
  root.style.setProperty('--rfg', p.text);
  if (R.config.reader.theme === 'IMAGE' && R.config.reader.backgroundImage) root.style.backgroundImage = `url("okur://local/_bg/${encodeURIComponent(R.config.reader.backgroundImage)}")`, root.style.backgroundSize = 'cover';
  else root.style.backgroundImage = '';
  if (R.pdf) pdfTheme();
}

function build() {
  const i = R.info;
  R.el = {
    stage: h('div', { class: 'stage' }),
    title: h('b', null, i.title), sub: h('span', null, i.author || ''),
    seek: h('input', { type: 'range', class: 'seek', min: 0, max: 1000, step: 1, value: 0, onInput: (e) => { const f = e.target.value / 1000; R.el.seekL.textContent = seekLabel(f); R.seeking = true; }, onChange: (e) => { R.seeking = false; seekTo(e.target.value / 1000); } }),
    seekL: h('span', null, ''), seekR: h('span', { title: T('Sayfaya veya yüzdeye git (⌘G)', 'Go to a page or percentage (⌘G)', 'Ir a una página o porcentaje (⌘G)'), style: { cursor: 'pointer' }, onClick: () => jumpDialog() }, ''),
    status: h('div', { class: 'status' }), pbar: h('div', { class: 'pbar' }, h('i')),
    mark: h('button', { class: 'icon', title: T('Yer imi ekle (⌘B)', 'Add bookmark (⌘B)', 'Añadir marcador (⌘B)'), onClick: toggleBookmark }, '☆'),
  };
  R.el.top = h('div', { class: 'rbar top drag' },
    h('button', { class: 'icon', title: T('Kütüphane (Esc)', 'Library (Esc)', 'Biblioteca (Esc)'), onClick: () => closeReader() }, '‹'),
    h('div', { class: 'ttl' }, R.el.title, R.el.sub),
    h('button', { class: 'icon', title: T('Ara (⌘F)', 'Search (⌘F)', 'Buscar (⌘F)'), onClick: () => panel('search') }, '⌕'),
    i.type === 'EPUB' ? h('button', { class: 'icon', id: 'map', title: T('Kitabın haritası', 'Map of the book', 'Mapa del libro'), onClick: showMap }, '🗺') : null,
    h('button', { class: 'icon', title: T('İçindekiler, yer imleri, notlar', 'Contents, bookmarks, notes', 'Índice, marcadores, notas'), onClick: () => panel('contents') }, '☰'),
    R.el.mark,
    h('button', { class: 'icon', title: T('Sesli oku', 'Read aloud', 'Leer en voz alta'), onClick: toggleSpeaking, id: 'tts' }, '🔊'),
    h('button', { class: 'icon', title: T('Okuma ayarları (⌘T)', 'Reading settings (⌘T)', 'Ajustes de lectura (⌘T)'), onClick: (e) => quick(e.currentTarget), style: { fontFamily: 'Georgia,serif', fontWeight: 700 } }, 'Aa'),
    h('button', { class: 'icon', title: T('Kitap bilgisi', 'Book info', 'Datos del libro'), onClick: () => panel('info') }, 'ⓘ'));
  R.el.bottom = h('div', { class: 'rbar bottom' }, R.el.seek, h('div', { class: 'seekrow' }, R.el.seekL, h('div', { class: 'spacer', style: { flex: 1 } }), R.el.seekR));
  R.el.prev = h('button', { class: 'navbtn left', title: T('Önceki sayfa', 'Previous page', 'Página anterior'), onClick: () => turn(false) }, '‹');
  R.el.next = h('button', { class: 'navbtn right', title: T('Sonraki sayfa', 'Next page', 'Página siguiente'), onClick: () => turn(true) }, '›');
  root.replaceChildren(R.el.stage, R.el.status, R.el.pbar, R.el.prev, R.el.next, R.el.top, R.el.bottom);
  document.addEventListener('keydown', onKey, true);
  document.addEventListener('mousemove', onMouse, true);
  document.addEventListener('wheel', onWheelTop, { capture: true, passive: false });
  window.__okurKey = (e) => onKey(e, true);
  window.__okurWheel = (e) => onWheel(e);
  window.__okurContext = (e) => { };
  window.__okur = (json, win) => { if (!R) return; try { const m = JSON.parse(json); if (win === (R.counter && R.counter.contentWindow)) counterEvent(m); else onEvent(m); } catch (err) { console.error(err); } };
}

function showMap() {
  if (!R || R.pdf || R.map) return;
  closePanel(); stopSpeaking();
  R.map = openMap(root, { token: R.info.token, here: () => (R.position ? R.position.location : '0:0'), go: (l) => goLocation(l), closed: () => { if (R) R.map = null; } });
}
function flashBars() { setBars(true); clearTimeout(R.hideTimer); R.hideTimer = setTimeout(() => setBars(false), 2600); }
function setBars(on) {
  if (!R) return;
  R.bars = on;
  R.el.top.classList.toggle('off', !on);
  R.el.bottom.classList.toggle('off', !on);
  if (R.ptools) R.ptools.classList.toggle('off', !on);
}
function onMouse(e) {
  if (!R || R.panel) return;
  const y = e.clientY;
  if (y < 64 || y > innerHeight - 74) { setBars(true); clearTimeout(R.hideTimer); R.hideTimer = setTimeout(() => R && !R.panel && setBars(false), 2600); }
}

// ---------- reflowable books ----------
function chapterUrl(c) {
  const p = R.info.chapters[c].split('/').map(encodeURIComponent).join('/');
  return `okur://local/book/${R.info.token}/${p}?v=${R.serial++}`;
}
function openReflow() {
  const i = R.info;
  R.counts = new Array(i.chapters.length).fill(-1);
  const [c, o] = parseLoc(i.location, i.chapters.length - 1);
  R.chapter = c; R.pending = { offset: o };
  R.frame = h('iframe', { src: 'about:blank' });
  R.counter = h('iframe', { class: 'counter', src: 'about:blank' });
  R.el.stage.append(R.counter, R.frame);
  R.frame.addEventListener('load', () => attachFrame());
  loadChapter(c, R.pending);
  R.el.stage.style.background = 'transparent';
  clock();
}
function loadChapter(c, start) {
  R.chapter = clamp(c, 0, R.info.chapters.length - 1);
  R.pending = start; R.ready = false; R.selection = null; hideSelection();
  R.frame.src = chapterUrl(R.chapter);
}
function attachFrame() {
  const w = R.frame.contentWindow;
  if (!w || w.location.href === 'about:blank') return;
  try {
    w.document.addEventListener('mousemove', (e) => onMouse({ clientY: e.clientY }));
  } catch (e) { /* cross origin: ignore */ }
}
const js = (code) => { try { return R.frame.contentWindow.eval(code); } catch (e) { return undefined; } };
const MR = () => R.frame.contentWindow.MR;

function onEvent(e) {
  switch (e.type) {
    case 'loaded': MR().start(R.pending || {}); break;
    case 'ready':
      R.ready = true; update(e); pushMarks(); setEffect();
      if (!R.countingKey) recount();
      if (R.waiting) { const w = R.waiting; R.waiting = null; requestAnimationFrame(() => w(true)); }
      break;
    case 'page': if (R.ready) update(e); break;
    case 'tap': tap(e.x); break;
    case 'dbltap': if (R.tapTimer) { clearTimeout(R.tapTimer); R.tapTimer = null; } break;
    case 'swipe': turn(e.dir > 0); break;
    case 'link': follow(e.href, e.external, e.hint); break;
    case 'selection': if (R.tapTimer) { clearTimeout(R.tapTimer); R.tapTimer = null; } showSelection(e); break;
    case 'selectionClear': R.selection = null; hideSelection(); break;
    case 'highlight': editHighlight(e.id); break;
  }
}
function update(e) {
  R.page = e.page; R.pages = e.pages; R.offset = e.offset; R.visibleEnd = e.visibleEnd == null ? e.offset : e.visibleEnd;
  if (R.countingKey) R.counts[R.chapter] = R.pages;
  publish();
}
function estimate(i, perPage) { return R.counts[i] > 0 ? R.counts[i] : Math.max(1, Math.ceil(R.info.lengths[i] / perPage)); }
function publish() {
  const i = R.info, n = i.chapters.length;
  const perPage = Math.max(150, (i.lengths[R.chapter] || 1) / R.pages);
  let before = 0; for (let k = 0; k < R.chapter; k++) before += estimate(k, perPage);
  let after = 0; for (let k = R.chapter + 1; k < n; k++) after += estimate(k, perPage);
  const total = before + R.pages + after;
  const atEnd = R.chapter === n - 1 && R.page === R.pages - 1;
  const progress = atEnd ? 1 : progressOf(R.chapter, R.offset);
  const exact = R.counts.every((x) => x > 0);
  const toc = i.toc;
  let title = '';
  for (const t of toc) { const [c, o] = parseLoc(t.location, n - 1); if (c < R.chapter || (c === R.chapter && o < Math.max(R.visibleEnd, R.offset + 1))) title = t.title; }
  R.position = { location: `${R.chapter}:${R.offset}`, progress, page: before + R.page + 1, total, approx: !exact, title };
  R.position.end = `${R.chapter}:${R.visibleEnd}`;
  R.lastLocation = R.position.location;
  // the map shows the places of the pages that were really read
  const seen = `${R.chapter}:${R.visibleEnd}`;
  if (i.type === 'EPUB' && seen !== R.seen) { R.seen = seen; call('pageRead', i.token, R.position.location, seen, R.turns); }
  paintStatus();
  schedulePositionSave();
}
const progressOf = (c, off) => { const s = R.info.starts, total = Math.max(s[s.length - 1], 1); return clamp((s[clamp(c, 0, s.length - 2)] + off) / total, 0, 1); };
function locate(f) {
  const s = R.info.starts, total = Math.max(s[s.length - 1], 1);
  const at = Math.min(Math.floor(clamp(f, 0, 1) * total), total - 1);
  let c = 0; while (c < s.length - 2 && s[c + 1] <= at) c++;
  return [c, at - s[c]];
}
function resolveLink(path) {
  const h2 = path.indexOf('#');
  const file = h2 < 0 ? path : path.slice(0, h2);
  const c = R.info.chapters.indexOf(file);
  if (c < 0) return null;
  const id = h2 < 0 ? '' : path.slice(h2 + 1);
  return [c, (R.info.anchors[c] || {})[id] || 0, id];
}

function paintStatus() {
  const p = R.position, r = R.config.reader;
  if (!p) return;
  const pg = p.page, tot = p.total;
  R.el.sub.textContent = p.title || R.info.author || '';
  R.el.seekL.textContent = R.pdf ? T(`Sayfa ${pg}`, `Page ${pg}`, `Página ${pg}`) : (r.indicator === 'PERCENT' ? percent(p.progress) : r.indicator === 'CHAPTERS' ? T(`Bölüm ${R.chapter + 1} / ${R.info.chapters.length}`, `Chapter ${R.chapter + 1} / ${R.info.chapters.length}`, `Capítulo ${R.chapter + 1} / ${R.info.chapters.length}`) : T(`Sayfa ${pg}${p.approx ? '~' : ''}`, `Page ${pg}${p.approx ? '~' : ''}`, `Página ${pg}${p.approx ? '~' : ''}`));
  R.el.seekR.textContent = R.pdf ? T(`${tot} sayfa`, `${tot} pages`, `${tot} páginas`) : T(`${percent(p.progress)} · ${tot}${p.approx ? '~' : ''} sayfa`, `${percent(p.progress)} · ${tot}${p.approx ? '~' : ''} pages`, `${percent(p.progress)} · ${tot}${p.approx ? '~' : ''} páginas`);
  if (!R.seeking) R.el.seek.value = Math.round(p.progress * 1000);
  const show = r.showNavBar;
  R.el.status.style.display = show ? 'flex' : 'none';
  R.el.status.style.height = (r.navBarHeight || 22) + 'px';
  R.el.status.style.color = r.navTextColor || palette().text;
  R.el.status.replaceChildren(h('span', null, R.pdf ? '' : (p.title || '')), h('span', null, [r.showTime ? new Date().toLocaleTimeString(LOCALE, { hour: '2-digit', minute: '2-digit' }) : '', r.showPageNumbers ? (r.indicator === 'PERCENT' ? percent(p.progress) : `${pg} / ${tot} · ${percent(p.progress)}`) : ''].filter(Boolean).join('   ')));
  R.el.pbar.style.display = r.showProgress ? 'block' : 'none';
  R.el.pbar.style.height = (r.progressHeight || 2) + 'px';
  R.el.pbar.firstChild.style.cssText = `width:${p.progress * 100}%;background:${r.progressColor || '#A8905F'}`;
  const marked = isBookmarked();
  R.el.mark.textContent = marked ? '★' : '☆';
  R.el.mark.classList.toggle('on', marked);
  paintBack();
}
const clock = () => { setInterval(() => R && R.position && paintStatus(), 30000); };

// ---------- saving ----------
function schedulePositionSave() {
  clearTimeout(R.saveTimer);
  R.saveTimer = setTimeout(flushPosition, 500);
}
function flushPosition() {
  if (!R || !R.position) return;
  clearTimeout(R.saveTimer);
  const p = R.position;
  return call('savePosition', R.id, p.location, p.progress, p.page, p.total, p.end);
}
window.__flushPosition = flushPosition;
/** After a sync: another device was read further on; the reader decides whether to go there. */
async function offerElsewhere() {
  const id = R.id; await flushPosition();
  const e = await call('elsewhere', id);
  if (!R || R.id !== id) return;
  if (R.el.elsewhere) { R.el.elsewhere.remove(); R.el.elsewhere = null; }
  if (!e || R.passed === e.location) return;
  const away = () => { R.passed = e.location; if (R.el.elsewhere) R.el.elsewhere.remove(); R.el.elsewhere = null; };
  R.el.elsewhere = h('div', { class: 'back elsewhere' }, h('button', { id: 'elsewhere', onClick: () => { away(); goLocation(e.location); } }, T(`Diğer cihazda kaldığın yer: %${Math.round(e.progress * 100)} · git`, `Where you left off on another device: ${Math.round(e.progress * 100)}% · go`, `Donde lo dejaste en otro dispositivo: ${Math.round(e.progress * 100)} % · ir`)), h('button', { title: T('Burada kal', 'Stay here', 'Quedarme aquí'), onClick: away }, '✕'));
  root.append(R.el.elsewhere);
}

// ---------- page turning ----------
function setEffect() {
  const r = R.config.reader, d = SPEED[r.speed] || 320;
  try {
    const flow = R.frame.contentDocument.getElementById('mr-flow');
    flow.style.transition = r.effect === 'SLIDE' ? `transform ${d}ms cubic-bezier(.22,.7,.2,1)` : 'none';
  } catch (e) { /* ignore */ }
}
function fade() {
  const r = R.config.reader;
  if (r.effect !== 'FADE') return;
  try { R.frame.contentDocument.getElementById('mr-view').animate([{ opacity: 0.1 }, { opacity: 1 }], { duration: SPEED[r.speed] || 320 }); } catch (e) { /* ignore */ }
}
let curling = false;
const sleepFrame = () => new Promise((r) => requestAnimationFrame(() => r()));
async function loadImg(src) { const i = new Image(); i.src = src; await i.decode(); return i; }
// Page curl: the old page is photographed, the page is turned underneath, and the photo is folded away on a canvas.
async function curlTurn(forward) {
  const box = R.frame.getBoundingClientRect();
  const rect = { x: Math.round(box.left), y: Math.round(box.top), width: Math.round(box.width), height: Math.round(box.height) };
  const old = await loadImg(await call('grab', rect));
  const moved = forward ? MR().next() : MR().prev();
  if (!moved) return false;
  const dpr = devicePixelRatio || 1, W = rect.width, H = rect.height;
  const cv = h('canvas', { width: Math.round(W * dpr), height: Math.round(H * dpr), style: { position: 'fixed', left: rect.x + 'px', top: rect.y + 'px', width: W + 'px', height: H + 'px', zIndex: 5, pointerEvents: 'none' } });
  root.append(cv);
  const ctx = cv.getContext('2d');
  const paper = (() => { try { const c = document.createElement('canvas'); c.width = c.height = 1; const x = c.getContext('2d'); x.drawImage(old, 3, 3, 1, 1, 0, 0, 1, 1); const d = x.getImageData(0, 0, 1, 1).data; return `rgb(${d[0]},${d[1]},${d[2]})`; } catch (e) { return '#fff'; } })();
  paintFold(ctx, W, H, dpr, old, forward ? null : old, 0, paper); // first frame: the old page, so nothing flickers
  let top = old, under = null;
  if (!forward) { await sleepFrame(); top = await loadImg(await call('grab', rect)); under = old; }
  const dur = (SPEED[R.config.reader.speed] || 320) * 1.7;
  const t0 = performance.now();
  await new Promise((done) => {
    const step = (now) => {
      const t = Math.min(1, (now - t0) / dur), e = t < 0.5 ? 2 * t * t : 1 - ((-2 * t + 2) ** 2) / 2;
      paintFold(ctx, W, H, dpr, top, under, forward ? e : 1 - e, paper);
      if (t < 1) requestAnimationFrame(step); else done();
    };
    requestAnimationFrame(step);
  });
  cv.remove();
  return true;
}
// p = 0: the page lies flat; p = 1: it is turned away. The fold runs from the right edge to the left.
function paintFold(ctx, W, H, dpr, top, under, p, paper) {
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, W, H);
  if (under) ctx.drawImage(under, 0, 0, W, H);
  const f = W * (1 - p);
  if (f > 0) {
    ctx.save(); ctx.beginPath(); ctx.rect(0, 0, f, H); ctx.clip(); ctx.drawImage(top, 0, 0, W, H);
    const fl = 2 * f - W;
    if (fl > 0) { const g = ctx.createLinearGradient(fl - 26, 0, fl, 0); g.addColorStop(0, 'rgba(0,0,0,0)'); g.addColorStop(1, 'rgba(0,0,0,0.26)'); ctx.fillStyle = g; ctx.fillRect(fl - 26, 0, 26, H); }
    ctx.restore();
  }
  if (p > 0 && f < W) {
    const left = Math.max(0, 2 * f - W);
    if (f > 0) {
      ctx.save(); ctx.beginPath(); ctx.rect(left, 0, f - left, H); ctx.clip();
      ctx.fillStyle = paper || '#fff'; ctx.fillRect(left, 0, f - left, H);
      ctx.globalAlpha = 0.28;
      ctx.setTransform(-dpr, 0, 0, dpr, 2 * f * dpr, 0); ctx.drawImage(top, 0, 0, W, H);
      ctx.globalAlpha = 1;
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      const g = ctx.createLinearGradient(f, 0, left, 0); g.addColorStop(0, 'rgba(0,0,0,0.02)'); g.addColorStop(0.35, 'rgba(0,0,0,0.10)'); g.addColorStop(1, 'rgba(0,0,0,0.30)');
      ctx.fillStyle = g; ctx.fillRect(left, 0, f - left, H);
      ctx.restore();
    }
    const w = Math.min(46, W - f), g2 = ctx.createLinearGradient(f, 0, f + w, 0); g2.addColorStop(0, 'rgba(0,0,0,0.32)'); g2.addColorStop(1, 'rgba(0,0,0,0)');
    ctx.save(); ctx.beginPath(); ctx.rect(f, 0, w, H); ctx.clip(); ctx.fillStyle = g2; ctx.fillRect(f, 0, w, H); ctx.restore();
  }
}
export async function turn(forward) {
  if (!R) return;
  if (R.pdf) return pdfTurn(forward);
  if (!R.ready || curling) return;
  R.turns++;
  if (R.config.reader.effect === 'CURL') {
    curling = true;
    let done = false;
    try { done = await curlTurn(forward); } catch (e) { done = false; try { window.okur.log("curl: " + (e && e.message)); } catch (x) { /* ignore */ } } finally { curling = false; }
    if (done) { return; }
  }
  const moved = forward ? MR().next() : MR().prev();
  if (moved) { fade(); return; }
  if (forward && R.chapter < R.info.chapters.length - 1) { R.waiting = fade; loadChapter(R.chapter + 1, {}); }
  else if (!forward && R.chapter > 0) { R.waiting = fade; loadChapter(R.chapter - 1, { last: true }); }
}
function tap(x) {
  if (R.panel) { closePanel(); return; }
  if (R.pop) { closePop(); return; }
  // page turns come from the fixed arrow buttons, keys and swipes; a click on the text only shows or hides the bars (so a double click on a word is just a selection)
  setBars(!R.bars);
}
function onKey(e, fromFrame) {
  if (!R) return false;
  if (document.querySelector('#layer .scrim') && !fromFrame) return false;
  if (R.map) { if (e.key === 'Escape') { R.map.back(); e.preventDefault(); return true; } return false; }
  const tag = (e.target && e.target.tagName) || '';
  if (/INPUT|TEXTAREA|SELECT/.test(tag) && e.key !== 'Escape') return false;
  const mod = e.metaKey || e.ctrlKey;
  let handled = true;
  if (e.key === 'ArrowRight' || e.key === 'PageDown' || (e.key === ' ' && !e.shiftKey) || e.key === 'ArrowDown') turn(true);
  else if (e.key === 'ArrowLeft' || e.key === 'PageUp' || (e.key === ' ' && e.shiftKey) || e.key === 'ArrowUp') turn(false);
  else if (e.key === 'Home') seekTo(0);
  else if (e.key === 'End') seekTo(0.9999);
  else if (e.key === 'Escape') { if (R.pop) closePop(); else if (R.panel) closePanel(); else if (R.selection) { clearSel(); } else if (R.origin) returnToOrigin(); else closeReader(); }
  else if (mod && e.key === '[') { if (R.origin) returnToOrigin(); else closeReader(); }
  else if (mod && e.key.toLowerCase() === 'f') panel('search');
  else if (mod && e.key.toLowerCase() === 'g') jumpDialog();
  else if (mod && e.key.toLowerCase() === 'b') toggleBookmark();
  else if (mod && e.key.toLowerCase() === 't') quick(R.el.top.querySelector(`button[title^="${T('Okuma ayarları', 'Reading settings', 'Ajustes de lectura')}"]`));
  else if (mod && e.key.toLowerCase() === 'l') closeReader();
  else if (mod && (e.key === '=' || e.key === '+')) { if (R.pdf) pdfZoomStep(1.25); else changeFont(1); }
  else if (mod && (e.key === '-' || e.key === '_')) { if (R.pdf) pdfZoomStep(1 / 1.25); else changeFont(-1); }
  else if (mod && e.key === '0' && R.pdf) pdfZoomTo(1);
  else handled = false;
  if (handled && !fromFrame) e.preventDefault();
  return handled;
}
function onWheelTop(e) { if (e.target.closest && e.target.closest('.sidepanel,.dialog,.menu,.pop')) return; onWheel(e); }
function onWheel(e) {
  if (!R || R.panel) return;
  if (R.pdf) {
    // pinch on the trackpad (and ctrl + wheel) arrives as a wheel event with ctrlKey set
    if (e.ctrlKey || e.metaKey) { if (e.preventDefault) e.preventDefault(); pdfZoomAt(Math.exp(-Math.max(-40, Math.min(40, e.deltaY)) * 0.01), e.clientX, e.clientY); return; }
    if (pdfMode() === 'cont') return;   // continuous scrolling is just scrolling
    const w = R.wrap;
    const scrollable = w && (w.scrollHeight > w.clientHeight + 2 || w.scrollWidth > w.clientWidth + 2);
    if (scrollable) {
      // a zoomed (or width fitted) page only scrolls. A page turn needs a separate, deliberate vertical push after the
      // page has rested at its end; sideways movement and trackpad momentum never turn the page.
      const t = Date.now();
      const vertical = Math.abs(e.deltaY) > Math.abs(e.deltaX) * 1.5;
      const atEnd = e.deltaY > 0 && w.scrollTop + w.clientHeight >= w.scrollHeight - 2, atStart = e.deltaY < 0 && w.scrollTop <= 1;
      if (!vertical || (!atEnd && !atStart)) { R.wheel.acc = 0; R.wheel.moved = t; return; }
      if (e.preventDefault) e.preventDefault();
      if (t - (R.wheel.moved || 0) < 600) { R.wheel.acc = 0; return; }
      const now2 = t; if (now2 < R.wheel.until) return;
      R.wheel.acc += e.deltaY; clearTimeout(R.wheel.t); R.wheel.t = setTimeout(() => { R.wheel.acc = 0; }, 200);
      if (Math.abs(R.wheel.acc) > 160) { const fwd = R.wheel.acc > 0; R.wheel.acc = 0; R.wheel.until = now2 + 700; turn(fwd); }
      return;
    }
  }
  const now = Date.now();
  if (now < R.wheel.until) return;
  const d = Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.deltaY;
  R.wheel.acc += d;
  clearTimeout(R.wheel.t);
  R.wheel.t = setTimeout(() => { R.wheel.acc = 0; }, 160);
  if (Math.abs(R.wheel.acc) > 55) { const fwd = R.wheel.acc > 0; R.wheel.acc = 0; R.wheel.until = now + 420; turn(fwd); }
}
function changeFont(dir) {
  const r = R.config.reader;
  r.fontSize = clamp(r.fontSize + dir, 10, 40);
  applyConfig(true);
}

// ---------- navigation helpers and jump back ----------
function markOrigin() {
  R.turns = 0;
  if (R.origin || !R.position) return;
  R.origin = { location: R.position.location, page: R.position.page, pdf: R.pdf ? R.page : null };
  paintBack();
}
function paintBack() {
  let chip = R.el.back;
  if (!R.origin) { if (chip) { chip.remove(); R.el.back = null; } return; }
  const label = T(`Sayfa ${R.origin.page} · geri dön`, `Page ${R.origin.page} · go back`, `Página ${R.origin.page} · volver`);
  if (!chip) {
    chip = R.el.back = h('div', { class: 'back' }, h('button', { onClick: returnToOrigin }, label), h('button', { title: T('Kapat', 'Close', 'Cerrar'), onClick: () => { R.origin = null; paintBack(); } }, '✕'));
    root.append(chip);
  } else chip.firstChild.textContent = label;
}
function returnToOrigin() {
  const o = R.origin; R.origin = null; paintBack();
  if (o) goLocation(o.location, true);
}
export function goLocation(loc, noMark) {
  if (R.pdf) { const p = parseInt(String(loc).split(':')[0], 10) || 0; if (!noMark) markOrigin(); return pdfGo(p); }
  const [c, o] = parseLoc(loc, R.info.chapters.length - 1);
  if (!noMark) markOrigin();
  jump(c, { offset: o });
}
function jump(c, start) {
  R.turns = 0;
  if (c === R.chapter && R.ready) { if (start.anchor) MR().goAnchor(start.anchor); else MR().goOffset(start.offset || 0); }
  else loadChapter(c, start);
}
function seekTo(f) {
  if (!R) return;
  markOrigin();
  if (R.pdf) return pdfGo(Math.floor(clamp(f, 0, 0.9999) * R.pdfDoc.numPages));
  const [c, o] = locate(f);
  jump(c, { offset: o });
}
function seekLabel(f) {
  if (R.pdf) return T(`Sayfa ${Math.floor(f * R.pdfDoc.numPages) + 1}`, `Page ${Math.floor(f * R.pdfDoc.numPages) + 1}`, `Página ${Math.floor(f * R.pdfDoc.numPages) + 1}`);
  const p = R.position;
  return p ? T(`Sayfa ${Math.max(1, Math.round(f * p.total))}${p.approx ? '~' : ''} · ${percent(f)}`, `Page ${Math.max(1, Math.round(f * p.total))}${p.approx ? '~' : ''} · ${percent(f)}`, `Página ${Math.max(1, Math.round(f * p.total))}${p.approx ? '~' : ''} · ${percent(f)}`) : percent(f);
}
async function follow(href, external, hint) {
  if (external) { call('openExternal', href); return; }
  const path = resolvePath(R.info.chapters[R.chapter], href);
  // a note opens over the page; the book moves only for real links
  if (hint) {
    const book = R;
    const text = await call('footnote', R.info.token, R.chapter, href, hint).catch(() => null);
    if (R !== book) return;
    if (text) { footnote(text, path); return; }
  }
  goLink(path);
}
function goLink(path) {
  const t = resolveLink(path);
  if (!t) return;
  remember(path);
  markOrigin();
  jump(t[0], { offset: t[1], anchor: t[2] || null });
}
function remember(link) { if (R.visited.has(link)) return; R.visited.add(link); call('setVisited', R.id, R.info.token, [...R.visited]); }
function jumpDialog() {
  if (!R || !R.position) return;
  // Sayfa ya da yüzde yazılır; hangisine en son dokunulduysa o kullanılır (ör. Kindle'daki "%42" için).
  const total = R.position.total;
  const box = { width: '120px', padding: '8px', border: '1px solid var(--line)', borderRadius: '9px', background: 'var(--surface)' };
  let by = 'page';
  const pageIn = h('input', { type: 'number', min: 1, max: total, value: R.position.page, style: box, onInput: () => { by = 'page'; const n = clamp(parseInt(pageIn.value, 10) || 1, 1, total); pctIn.value = Math.round((n - 1) / Math.max(total - 1, 1) * 100); }, onKeydown: (e) => { if (e.key === 'Enter') run(); } });
  const pctIn = h('input', { type: 'number', min: 0, max: 100, step: 1, value: Math.round(R.position.progress * 100), style: box, onInput: () => { by = 'pct'; const f = clamp((parseFloat(String(pctIn.value).replace(',', '.')) || 0) / 100, 0, 1); pageIn.value = Math.min(total, Math.floor(f * total) + 1); }, onKeydown: (e) => { if (e.key === 'Enter') run(); } });
  let closeFn = () => {};
  const run = () => {
    closeFn();
    if (by === 'pct') {
      const f = clamp((parseFloat(String(pctIn.value).replace(',', '.')) || 0) / 100, 0, 1);
      seekTo(Math.min(f, 0.9999));
    } else {
      const n = clamp(parseInt(pageIn.value, 10) || 1, 1, total);
      if (R.pdf) { markOrigin(); pdfGo(n - 1); } else seekTo(n === 1 ? 0 : (n - 0.5) / total);
    }
  };
  closeFn = dialog({ title: T('Sayfaya veya yüzdeye git', 'Go to a page or percentage', 'Ir a una página o porcentaje'), build: (body) => {
    body.append(field(T(`Sayfa (1 – ${total})`, `Page (1 – ${total})`, `Página (1 – ${total})`), pageIn), field(T('Yüzde (%)', 'Percentage (%)', 'Porcentaje (%)'), pctIn, T('Kindle’da “%42” yazan yere gitmek için yüzdeyi yaz.', 'To go to the place where your Kindle says “42%”, enter the percentage.', 'Para ir adonde tu Kindle indica “42 %”, escribe el porcentaje.')));
    setTimeout(() => { pageIn.focus(); pageIn.select(); }, 30);
  }, buttons: [{ label: T('Git', 'Go', 'Ir'), kind: 'primary', run }] });
}

// ---------- page counting in a hidden frame ----------
function layoutKey() {
  const r = R.config.reader, s = R.frame;
  return JSON.stringify([s.clientWidth, s.clientHeight, r.fontFamily, r.fontVariant, r.fontSize, r.lineSpacing, r.paragraphSpacing, r.firstLineIndent, r.align, r.hyphenation, r.useBookCss, r.userOverridesBook, r.marginLeft, r.marginRight, r.marginTop, r.marginBottom, R.config.styles]);
}
function recount() {
  if (!R || R.pdf) return;
  const key = layoutKey();
  if (key === R.countingKey) return;
  R.countingKey = key;
  R.counts = new Array(R.info.chapters.length).fill(-1);
  if (R.ready) R.counts[R.chapter] = R.pages;
  countNext(0);
}
function countNext(from) {
  let next = -1;
  for (let k = from; k < R.counts.length; k++) if (R.counts[k] < 0) { next = k; break; }
  R.countingChapter = next;
  if (next < 0) { R.counter.src = 'about:blank'; publish(); return; }
  R.counter.src = chapterUrl(next);
}
function counterEvent(e) {
  const c = R.countingChapter;
  if (c < 0) return;
  if (e.type === 'loaded') R.counter.contentWindow.MR.start({});
  else if (e.type === 'ready') { R.counts[c] = e.pages; if (c % 8 === 7) publish(); countNext(c + 1); }
}
addEventListener('resize', () => { if (R && !R.pdf) { clearTimeout(R.rz); R.rz = setTimeout(() => { R.countingKey = ''; recount(); }, 700); } if (R && R.pdf) pdfRender(); });

// ---------- configuration ----------
let saveCfg = null;
export async function applyConfig(structural) {
  if (!R) return;
  const old = R.applied || {};
  R.applied = JSON.parse(JSON.stringify(R.config.reader));
  applyTheme();
  clearTimeout(saveCfg);
  saveCfg = setTimeout(() => call('setSettings', { reader: R ? R.config : null }), 400);
  if (R.pdf) { pdfRender(); return; }
  await call('setSessionConfig', R.info.token, R.config);
  const o = old, r = R.config.reader;
  if (R.ready && o.useBookCss !== undefined && (o.useBookCss !== r.useBookCss || o.userOverridesBook !== r.userOverridesBook || o.hyphenation !== r.hyphenation)) {
    loadChapter(R.chapter, { offset: R.offset });
  } else if (R.ready) {
    const { css, fonts } = await call('cssFor', R.info.token, R.config);
    MR().setStyle(css, fonts);
    setEffect();
  }
  clearTimeout(R.recountTimer);
  R.recountTimer = setTimeout(() => { R.countingKey = ''; recount(); }, 900);
  paintStatus();
}

function quick(anchor) {
  if (R.panel === 'quick') { closePanel(); return; }
  closePanel();
  R.panel = 'quick';
  const pop = quickPanel({ R, config: () => R.config, apply: applyConfig, advanced: () => { closePanel(); advancedDialog({ R, config: () => R.config, apply: applyConfig, pdf: R.pdf }); }, close: closePanel, snap: state.snap, pdf: R.pdf ? { mode: pdfMode, set: pdfSetMode } : null });
  root.append(pop);
  R.panelEl = pop;
}

// ---------- panels: search, contents, info ----------
function closePanel() { if (!R) return; if (R.panelEl) R.panelEl.remove(); R.panelEl = null; R.panel = null; clearSearchMark(); }
function panel(kind) {
  if (!R) return;
  const same = R.panel === kind;
  closePanel();
  if (same) return;
  R.panel = kind;
  setBars(true);
  const side = h('div', { class: 'sidepanel' });
  R.panelEl = side;
  root.append(side);
  const title = { search: T('Kitapta ara', 'Search in the book', 'Buscar en el libro'), contents: T('İçindekiler', 'Contents', 'Índice'), info: T('Kitap bilgisi', 'Book info', 'Datos del libro') }[kind];
  side.append(h('header', null, h('h2', null, title), h('button', { class: 'icon', onClick: closePanel }, '✕')));
  const body = h('div', { class: 'body' });
  side.append(body);
  if (kind === 'search') searchPanel(body);
  else if (kind === 'contents') contentsPanel(side, body);
  else infoPanel(body);
}
function searchPanel(body) {
  const results = h('div');
  const run = async () => {
    const q = inp.value.trim();
    if (q.length < 2) { results.replaceChildren(h('p', { class: 'note', style: { padding: '0 10px' } }, T('En az iki harf yaz.', 'Type at least two letters.', 'Escribe al menos dos letras.'))); return; }
    results.replaceChildren(h('p', { class: 'note', style: { padding: '0 10px' } }, T('Aranıyor…', 'Searching…', 'Buscando…')));
    const hits = R.pdf ? await pdfSearch(q) : await call('search', R.info.token, q);
    if (!hits.length) { results.replaceChildren(h('p', { class: 'note', style: { padding: '0 10px' } }, T('Sonuç yok.', 'No results.', 'Sin resultados.'))); return; }
    results.replaceChildren(h('p', { class: 'note', style: { padding: '0 10px' } }, hits.length >= 500 ? T('500+ sonuç', '500+ results', 'Más de 500 resultados') : T(`${hits.length} sonuç`, `${hits.length} ${hits.length === 1 ? 'result' : 'results'}`, `${hits.length} ${hits.length === 1 ? 'resultado' : 'resultados'}`)),
      ...hits.map((x) => h('button', { class: 'item hit', onClick: () => showHit(x) }, h('span', null, x.before, h('mark', null, x.match), x.after), h('small', null, x.label || x.percent + '%'))));
  };
  const inp = h('input', { type: 'search', placeholder: T('Ara…', 'Search…', 'Buscar…'), value: R.lastQuery || '', onKeydown: (e) => { if (e.key === 'Enter') { R.lastQuery = inp.value; run(); } } });
  body.append(inp, results);
  setTimeout(() => { inp.focus(); inp.select(); if (inp.value) run(); }, 30);
}
function showHit(x) {
  markOrigin();
  if (R.pdf) { pdfGo(x.page); return; }
  const [c, s, e] = x.location.split(':').map(Number);
  R.searchMark = { c, s, e };
  if (c === R.chapter && R.ready) { pushMarks(); MR().goOffset(s); } else loadChapter(c, { offset: s });
}
function clearSearchMark() { if (R && R.searchMark) { R.searchMark = null; pushMarks(); } }
function contentsPanel(side, body) {
  let tab = 0;
  const tabs = h('div', { class: 'tabs' });
  const draw = () => {
    tabs.replaceChildren(...[T('İçindekiler', 'Contents', 'Índice'), T('Yer imleri', 'Bookmarks', 'Marcadores'), T('Notlar', 'Notes', 'Notas')].map((t, i) => h('button', { class: i === tab ? 'on' : '', onClick: () => { tab = i; draw(); } }, t)));
    body.replaceChildren();
    if (tab === 0) {
      const toc = R.pdf ? R.info.toc : R.info.toc;
      if (!toc.length) body.append(h('p', { class: 'note', style: { padding: '8px 10px' } }, T('Bu kitapta içindekiler yok.', 'This book has no table of contents.', 'Este libro no tiene índice.')));
      toc.forEach((t) => body.append(h('button', { class: 'item toc' + Math.min(3, t.depth || 0), onClick: () => { goLocation(t.location); closePanel(); } }, t.title || T('(adsız)', '(untitled)', '(sin título)'))));
    } else if (tab === 1) {
      if (!R.bookmarks.length) body.append(h('p', { class: 'note', style: { padding: '8px 10px' } }, T('Yer imi yok. Üstteki ☆ ile ekleyebilirsin.', 'No bookmarks. Add one with the ☆ above.', 'No hay marcadores. Añade uno con la ☆ de arriba.')));
      R.bookmarks.forEach((m) => body.append(h('div', { style: { display: 'flex', alignItems: 'center' } },
        h('button', { class: 'item', style: { flex: 1 }, onClick: () => { goLocation(m.location); closePanel(); } }, m.title || T('Yer imi', 'Bookmark', 'Marcador'), h('small', null, new Date(m.createdAt).toLocaleString(LOCALE))),
        h('button', { class: 'icon', title: T('Sil', 'Delete', 'Eliminar'), onClick: async () => { await call('removeBookmark', m.id); await reloadAnnots(); draw(); paintStatus(); } }, '🗑'))));
    } else {
      body.append(h('button', { class: 'item', onClick: () => highlightsTextDialog(R.id) }, T('Metin olarak gör ve dışarı aktar', 'View as text and export', 'Ver como texto y exportar'), h('small', null, T('Renklere göre gruplu, notlarla birlikte (.txt)', 'Grouped by color, with the notes (.txt)', 'Agrupado por colores, con las notas (.txt)'))));
      if (!R.highlights.length) body.append(h('p', { class: 'note', style: { padding: '8px 10px' } }, T('Metni seçip renkli vurgu ya da not ekleyebilirsin.', 'Select text to highlight it or add a note.', 'Selecciona texto para resaltarlo o añadir una nota.')));
      R.highlights.forEach((m) => body.append(h('div', { style: { display: 'flex', alignItems: 'center' } },
        h('button', { class: 'item', style: { flex: 1, borderLeft: `4px solid ${m.color}`, borderRadius: '4px 9px 9px 4px' }, onClick: () => { goLocation(m.location); closePanel(); } }, m.selectedText.slice(0, 160), m.note ? h('small', { style: { fontStyle: 'italic' } }, '✎ ' + m.note) : null),
        h('button', { class: 'icon', title: T('Sil', 'Delete', 'Eliminar'), onClick: async () => { await call('removeHighlight', m.id); await reloadAnnots(); draw(); } }, '🗑'))));
    }
  };
  side.insertBefore(tabs, body);
  draw();
}
async function infoPanel(body) {
  const b = state.snap.books.find((x) => x.id === R.id);
  const p = R.position || {};
  const rows = [[T('Başlık', 'Title', 'Título'), R.info.title], [T('Yazar', 'Author', 'Autor'), R.info.author], [T('Tür', 'Type', 'Tipo'), b && (b.format || b.fileType)], [T('Dil', 'Language', 'Idioma'), b && b.language], [T('Yayıncı', 'Publisher', 'Editorial'), b && b.publisher], [T('İlerleme', 'Progress', 'Progreso'), p.progress != null ? percent(p.progress) : ''], [T('Sayfa', 'Page', 'Página'), p.page ? `${p.page} / ${p.total}${p.approx ? T(' (tahmini)', ' (estimated)', ' (estimado)') : ''}` : ''], [T('Bu oturum', 'This session', 'Esta sesión'), durText(Date.now() - R.startedAt)]].filter((r) => r[1]);
  body.append(h('dl', { style: { display: 'grid', gridTemplateColumns: 'auto 1fr', gap: '6px 14px', padding: '6px 10px', margin: 0 } }, rows.map(([k, v]) => [h('dt', { style: { color: 'var(--muted)' } }, k), h('dd', { style: { margin: 0 } }, v)])));
  if (b && b.description) body.append(h('p', { class: 'note', style: { padding: '0 10px' }, html: b.description.replace(/<[^>]+>/g, ' ').slice(0, 900) }));
}
async function reloadAnnots() {
  const d = await call('bookData', R.id);
  R.bookmarks = d.bookmarks; R.highlights = d.highlights;
  pushMarks();
}

// ---------- bookmarks ----------
function isBookmarked() {
  if (!R.position) return false;
  if (R.pdf) return R.bookmarks.some((m) => parseInt(m.location, 10) === R.page);
  return R.bookmarks.some((m) => { const [c, o] = parseLoc(m.location, 1e9); return c === R.chapter && o >= R.offset && o < Math.max(R.visibleEnd, R.offset + 1); });
}
async function toggleBookmark() {
  if (!R || !R.position) return;
  if (isBookmarked()) {
    const hit = R.bookmarks.filter((m) => R.pdf ? parseInt(m.location, 10) === R.page : (() => { const [c, o] = parseLoc(m.location, 1e9); return c === R.chapter && o >= R.offset && o < Math.max(R.visibleEnd, R.offset + 1); })());
    for (const m of hit) await call('removeBookmark', m.id);
    toast(T('Yer imi kaldırıldı', 'Bookmark removed', 'Marcador quitado'));
  } else {
    let title = R.position.title || '';
    if (!R.pdf) { const ex = await call('excerpt', R.info.token, R.chapter, R.offset); title = ex || title; }
    else title = T(`Sayfa ${R.page + 1}`, `Page ${R.page + 1}`, `Página ${R.page + 1}`);
    await call('addBookmark', R.id, R.position.location, title || T(`Sayfa ${R.position.page}`, `Page ${R.position.page}`, `Página ${R.position.page}`));
    toast(T('Yer imi eklendi', 'Bookmark added', 'Marcador añadido'));
  }
  await reloadAnnots();
  paintStatus();
}

// ---------- marks, selection, highlights ----------
function pushMarks() {
  if (R && R.pdf) { pdfMarks(); return; }
  if (!R || R.pdf || !R.ready) return;
  const items = [];
  for (const h2 of R.highlights) { const p = h2.location.split(':').map(Number); if (p.length === 3 && p[0] === R.chapter) items.push({ id: h2.id, start: p[1], end: p[2], color: h2.color, note: !!(h2.note || '').trim() }); }
  const m = { highlights: items };
  if (R.searchMark && R.searchMark.c === R.chapter) m.search = [R.searchMark.s, R.searchMark.e];
  if (R.spoken) m.tts = R.spoken;
  MR().setMarks(m);
}
function clearSel() { if (!R) return; R.selection = null; hideSelection(); if (R.pdf) { try { getSelection().removeAllRanges(); } catch (e) { /* ignore */ } return; } try { MR().clearSelection(); } catch (e) { /* ignore */ } }
function hideSelection() { if (R && R.selbar) { R.selbar.remove(); R.selbar = null; } }
function showSelection(e) {
  R.selection = { text: e.text, location: `${R.chapter}:${e.start}:${e.end}`, start: e.start, end: e.end };
  const rect = R.frame.getBoundingClientRect();
  placeSelbar(rect.top + e.top * rect.height, rect.top + e.bottom * rect.height, rect.left + rect.width / 2);
}
function placeSelbar(top, bottom, centerX) {
  hideSelection();
  const bar = h('div', { class: 'selbar' },
    COLORS.map((c) => h('button', { class: 'dot', style: { background: c }, title: T('Vurgula', 'Highlight', 'Resaltar'), onClick: () => addHighlight(c) })),
    h('div', { class: 'sep' }),
    h('button', { class: 'icon', title: T('Not ekle', 'Add note', 'Añadir nota'), onClick: () => noteDialog(null) }, '✎'),
    h('button', { class: 'icon', title: T('Kopyala', 'Copy', 'Copiar'), onClick: () => { navigator.clipboard.writeText(R.selection.text); toast(T('Kopyalandı', 'Copied', 'Copiado')); clearSel(); } }, '⧉'),
    h('button', { class: 'icon', title: T('Çevir', 'Translate', 'Traducir'), onClick: translateSel }, '🌐'),
    h('button', { class: 'icon', title: T('Web’de ara', 'Search the web', 'Buscar en la web'), onClick: () => { call('openExternal', 'https://www.google.com/search?q=' + encodeURIComponent(R.selection.text.replace(/\s+/g, ' ').trim().slice(0, 200))); clearSel(); } }, '🔍'),
    h('button', { class: 'icon', title: T('Paylaş', 'Share', 'Compartir'), onClick: async () => { const b = state.snap.books.find((x) => x.id === R.id); const q = `“${R.selection.text.trim()}”\n\n— ${[b && b.title, b && b.author].filter(Boolean).join(', ')}`; const ok = await call('shareText', q); if (!ok) { navigator.clipboard.writeText(q); toast(T('Alıntı kopyalandı', 'Quote copied', 'Cita copiada')); } clearSel(); } }, '↗'),
    R.pdf ? null : h('button', { class: 'icon', title: T('Buradan sesli oku', 'Read aloud from here', 'Leer en voz alta desde aquí'), onClick: () => { const s = R.selection.start; clearSel(); MR().goOffset(s); startSpeaking(s); } }, '🔊'));
  root.append(bar);
  R.selbar = bar;
  const position = () => {
    const w = bar.offsetWidth || 260, hgt = bar.offsetHeight || 44;
    const y = top - hgt - 10 > 60 ? top - hgt - 10 : bottom + 10;
    bar.style.top = Math.min(y, innerHeight - hgt - 80) + 'px';
    bar.style.left = clamp(centerX, w / 2 + 10, innerWidth - w / 2 - 10) + 'px';
  };
  position();
  // the offline dictionary answers at once: the meaning sits on top of the bar, no tap needed
  const text = R.selection.text;
  call('dictLookup', text, dictId()).then((e) => {
    if (!e || R.selbar !== bar) return;
    bar.prepend(h('div', { class: 'selq', title: T('Ayrıntı için dokun', 'Click for details', 'Haz clic para ver los detalles'), onClick: translateSel }, e.short));
    position();
  }).catch(() => { /* no dictionary */ });
}
const googleUrl = (text) => { const b = state.snap.books.find((x) => x.id === R.id); const to = !(b && (b.language || '').toLowerCase().startsWith(LANG)) ? LANG : LANG === 'en' ? 'tr' : 'en'; return `https://translate.google.com/?sl=auto&tl=${to}&op=translate&text=${encodeURIComponent(text.slice(0, 1500))}`; };
const dictId = () => localStorage.getItem('okur.dict') || T('en-tr', 'en-en', 'en-es');
/** Çevir: the word goes into the vocabulary notebook; the offline dictionary answers; Google Translate opens when there is no entry. */
async function translateSel() {
  if (!R || !R.selection) return;
  const text = R.selection.text.replace(/\s+/g, ' ').trim();
  clearSel();
  const entry = await call('dictLookup', text, dictId());
  const saved = await call('vocabQualifies', text);
  if (saved) await call('vocabAdd', text, entry ? entry.short : '', R.id);
  const online = navigator.onLine;
  if (!entry && online) { call('openExternal', googleUrl(text)); if (saved) toast(T('Sözcük defterine eklendi', 'Added to the vocabulary notebook', 'Añadida al cuaderno de vocabulario')); return; }
  dialog({ title: text.length > 40 ? text.slice(0, 40) + '…' : text, build: (body) => {
    if (entry) {
      const lines = entry.lines;
      // long entries run on into idioms and phrases: show the senses first, the rest on a tap
      const brief = (l) => { if (l.length <= 260) return l; const cut = l.slice(0, 260); const k = Math.max(cut.lastIndexOf(';'), cut.lastIndexOf(',')); return (k > 80 ? cut.slice(0, k) : cut).trim() + ' …'; };
      body.append(h('div', { class: 'dictlines' }, lines.map((l, i) => { const p = h('p', { style: { cursor: l.length > 260 ? 'pointer' : 'default' } }, (lines.length > 1 ? `${i + 1}. ` : '') + brief(l)); if (l.length > 260) p.addEventListener('click', () => { p.textContent = (lines.length > 1 ? `${i + 1}. ` : '') + l; p.style.cursor = 'default'; }, { once: true }); return p; })));
    } else body.append(h('p', null, T('Bu kelime çevrimdışı sözlükte yok. İnternete bağlanınca Google Çeviri açılır.', 'This word isn\'t in the offline dictionary. Google Translate opens when you are online.', 'Esta palabra no está en el diccionario sin conexión. El Traductor de Google se abre cuando tienes conexión.')));
    if (saved) body.append(h('p', { class: 'note' }, T('Sözcük defterine eklendi.', 'Added to the vocabulary notebook.', 'Añadida al cuaderno de vocabulario.')));
    call('dictList').then((list) => {
      const cur = list.find((d) => d.id === dictId()) || list[0];
      const sel = h('select', { class: 'ttssel', onChange: async () => { localStorage.setItem('okur.dict', sel.value); const e2 = await call('dictLookup', text, sel.value); let box = body.querySelector('.dictlines'); if (!box) { box = h('div', { class: 'dictlines' }); body.prepend(box); } box.replaceChildren(...(e2 ? e2.lines : [T('Bu sözlükte bulunamadı.', 'Not found in this dictionary.', 'No está en este diccionario.')]).map((l) => h('p', null, l.length > 400 ? l.slice(0, 400) + ' …' : l))); } }, ...list.map((d) => h('option', { value: d.id, selected: d.id === cur.id }, d.label)));
      body.append(h('p', { class: 'note', style: { fontSize: '11.5px' } }, T('Çevrimdışı sözlük: ', 'Offline dictionary: ', 'Diccionario sin conexión: '), sel), h('p', { class: 'note', style: { fontSize: '11.5px' } }, cur.credit));
    });
  }, buttons: [...(online ? [{ label: T('Google Çeviri’de aç', 'Open in Google Translate', 'Abrir en el Traductor de Google'), run: (c) => { c(); call('openExternal', googleUrl(text)); } }] : []), { label: T('Tamam', 'OK', 'Aceptar'), kind: 'primary', run: (c) => c() }] });
}
async function addHighlight(color, note = '') {
  const s = R.selection;
  if (!s) return;
  await call('addHighlight', { bookId: R.id, selectedText: s.text, location: s.location, color, note });
  clearSel();
  await reloadAnnots();
}
function noteDialog(existing) {
  const sel = R.selection;
  let color = existing ? existing.color : COLORS[0];
  const area = h('textarea', { rows: 5, placeholder: T('Notun…', 'Your note…', 'Tu nota…'), style: { width: '100%', padding: '10px', border: '1px solid var(--line)', borderRadius: '10px', background: 'var(--surface)', resize: 'vertical', outline: 'none' } });
  area.value = existing ? existing.note || '' : '';
  const text = existing ? existing.selectedText : sel.text;
  const dots = h('div', { style: { display: 'flex', gap: '8px', margin: '10px 0' } }, COLORS.map((c) => h('button', { class: 'dot', style: { width: '26px', height: '26px', borderRadius: '50%', border: c === color ? '3px solid var(--text)' : '2px solid var(--line)', background: c }, onClick: (e) => { color = c; dots.querySelectorAll('button').forEach((b) => { b.style.border = '2px solid var(--line)'; }); e.currentTarget.style.border = '3px solid var(--text)'; } })));
  dialog({ title: existing ? T('Vurgu ve not', 'Highlight and note', 'Resaltado y nota') : T('Not ekle', 'Add note', 'Añadir nota'), build: (body) => { body.append(h('p', { class: 'note', style: { borderLeft: '3px solid var(--line)', paddingLeft: '10px' } }, text.slice(0, 300)), dots, area); setTimeout(() => area.focus(), 40); },
    buttons: [...(existing ? [{ label: T('Sil', 'Delete', 'Eliminar'), kind: 'danger', run: async (c) => { c(); await call('removeHighlight', existing.id); await reloadAnnots(); } }] : []), { label: T('Vazgeç', 'Cancel', 'Cancelar'), run: (c) => c() },
      { label: T('Kaydet', 'Save', 'Guardar'), kind: 'primary', run: async (c) => { c(); if (existing) { await call('updateHighlight', existing.id, { note: area.value.trim(), color }); await reloadAnnots(); } else await addHighlight(color, area.value.trim()); } }] });
}
function editHighlight(id) { const x = R.highlights.find((y) => y.id === id); if (x) noteDialog(x); }
function footnote(text, link) {
  if (link) remember(link);
  closePop();
  const pop = h('div', { class: 'pop', style: { left: '50%', bottom: '90px', transform: 'translateX(-50%)', width: 'min(560px,92vw)', maxHeight: '40vh', overflow: 'auto' } }, h('div', { style: { display: 'flex' } }, h('b', { style: { flex: 1 } }, T('Dipnot', 'Footnote', 'Nota al pie')), h('button', { class: 'icon', style: { width: '26px', height: '26px' }, onClick: closePop }, '✕')), h('p', { class: 'fn-text', style: { margin: '6px 0 2px', whiteSpace: 'pre-line', userSelect: 'text' } }, text),
    resolveLink(link) ? h('button', { class: 'btn', style: { marginTop: '8px' }, onClick: () => { closePop(); goLink(link); } }, T('Notun yerine git', 'Go to the note', 'Ir a la nota')) : null);
  root.append(pop); R.pop = pop;
}
function closePop() { if (R && R.pop) { R.pop.remove(); R.pop = null; } }

// ---------- text to speech ----------
// One session at a time; every callback carries the session number it belongs to, so late events of an earlier utterance are ignored.
// An empty chapter is never "the end of the book": a few are skipped, then reading stops with an error and the reader goes back.
const TTS_MAX_EMPTY = 4;
let TTS = { id: 0, state: 'idle', list: [], i: 0, empty: 0, bad: 0, spoke: false, origin: null, paused: false, bar: null };
function ttsVoices() {
  // macOS fills the voice list a moment after start; wait for voiceschanged instead of assuming it is ready
  return new Promise((resolve) => {
    const have = speechSynthesis.getVoices();
    if (have.length) return resolve(have);
    let done = false;
    const finish = () => { if (done) return; done = true; speechSynthesis.removeEventListener('voiceschanged', finish); resolve(speechSynthesis.getVoices()); };
    speechSynthesis.addEventListener('voiceschanged', finish);
    setTimeout(finish, 2500);
  });
}
function ttsLang() {
  const raw = (R.info.language || '').replace('_', '-').trim();
  const saved = localStorage.getItem('okur.ttslang.' + R.id);
  return saved || (/^[a-zA-Z]{2,3}(-[a-zA-Z]{2,4})?$/.test(raw) ? raw : '');
}
function ttsPickVoice(voices, lang) {
  const want = localStorage.getItem('okur.ttsvoice.' + lang.slice(0, 2).toLowerCase());
  const same = voices.filter((v) => v.lang.toLowerCase().replace('_', '-').startsWith(lang.slice(0, 2).toLowerCase()));
  return same.find((v) => v.name === want) || same.find((v) => v.lang.toLowerCase().replace('_', '-') === lang.toLowerCase()) || same[0] || null;
}
function toggleSpeaking() { if (TTS.state === 'speaking' || TTS.state === 'paused') stopSpeaking(); else startSpeaking(R.offset); }
async function startSpeaking(from) {
  if (R.pdf) { toast(T('Sesli okuma PDF’lerde yok', 'Read aloud isn\'t available for PDFs', 'La lectura en voz alta no está disponible para PDF')); return; }
  if (!('speechSynthesis' in window)) { toast(T('Bu sistemde sesli okuma yok', 'Read aloud isn\'t available on this system', 'La lectura en voz alta no está disponible en este sistema')); return; }
  if (TTS.state === 'starting' || TTS.state === 'speaking' || TTS.state === 'paused') return;   // pressing again never starts a second session
  const id = ++TTS.id;
  TTS = { id, state: 'starting', list: [], i: 0, empty: 0, bad: 0, spoke: false, origin: { chapter: R.chapter, offset: R.offset }, paused: false, bar: TTS.bar };
  R.speaking = true; $('#tts').classList.add('on');
  const lang = ttsLang();
  if (!lang) { ttsFail(T('Kitabın dili bilinmiyor. Okuma dilini seç.', 'The language of the book is unknown. Choose the reading language.', 'No se conoce el idioma del libro. Elige el idioma de lectura.'), true); ttsDialog(); return; }
  const voices = await ttsVoices();
  if (id !== TTS.id) return;
  const voice = ttsPickVoice(voices, lang);
  if (!voice) { ttsFail(T(`“${lang}” için sistem sesi yok. Sistem Ayarları ▸ Erişilebilirlik ▸ Söylenen İçerik ▸ Sistem sesi ▸ Sesleri yönet bölümünden indir.`, `There is no system voice for “${lang}”. Download one in System Settings ▸ Accessibility ▸ Spoken Content ▸ System voice ▸ Manage Voices.`, `No hay ninguna voz del sistema para “${lang}”. Descarga una en Ajustes del Sistema ▸ Accesibilidad ▸ Contenido leído ▸ Voz del sistema ▸ Gestionar voces.`), true); return; }
  TTS.voice = voice; TTS.lang = lang;
  ttsBar();
  ttsLoad(id, from);
}
function ttsLoad(id, offset) {
  if (id !== TTS.id) return;
  let list = [];
  // MR is called directly: the chapter's CSP forbids eval, so an eval-based call returned nothing and the old code took "nothing" for the end of the chapter
  try { list = MR().sentences(offset | 0) || []; } catch (e) { return ttsFail(T('Metin okunamadı', 'The text couldn\'t be read', 'No se pudo leer el texto')); }
  if (!list.length) {
    if (++TTS.empty > TTS_MAX_EMPTY) return ttsFail(TTS.spoke ? T('Devamında okunacak metin yok', 'No more text to read', 'No hay más texto que leer') : T('Bu bölümlerde okunabilir metin bulunamadı', 'No readable text in these chapters', 'No hay texto legible en estos capítulos'));
    return ttsNextChapter(id);
  }
  TTS.empty = 0; TTS.list = list; TTS.i = 0; TTS.state = 'speaking';
  ttsSpeak(id);
}
function ttsNextChapter(id) {
  if (R.chapter >= R.info.chapters.length - 1) { if (TTS.spoke) return ttsComplete(); return ttsFail(T('Bu konumdan sonra okunacak metin yok', 'No text to read after this place', 'No hay texto que leer a partir de aquí')); }
  R.spoken = null; pushMarks();
  R.waiting = () => ttsLoad(id, 0);
  loadChapter(R.chapter + 1, {});
}
function ttsSpeak(id) {
  if (id !== TTS.id || TTS.state !== 'speaking') return;
  const s = TTS.list[TTS.i];
  if (!s) return ttsNextChapter(id);
  const parts = ttsSplit(s.t);
  let k = 0;
  const idx = TTS.i;
  const t0 = Date.now();
  const one = () => {
    if (id !== TTS.id || TTS.i !== idx || TTS.state !== 'speaking') return;
    if (k >= parts.length) { TTS.i++; return ttsSpeak(id); }
    const text = parts[k++];
    const u = new SpeechSynthesisUtterance(text);
    try { u.voice = TTS.voice; } catch (e) { /* not a real voice object */ } u.lang = TTS.voice.lang; u.rate = settings().speechRate || 1;
    u.onstart = () => {
      if (id !== TTS.id || TTS.i !== idx) return;
      TTS.spoke = true;
      R.spoken = [s.s, s.e]; pushMarks();
      if (s.s >= R.visibleEnd || s.s < R.offset) MR().goOffset(s.s);   // the reader only follows speech that really started
    };
    u.onend = () => {
      if (id !== TTS.id || TTS.i !== idx || TTS.state !== 'speaking') return;
      if (text.length >= 12 && Date.now() - t0 < Math.max(150, text.length * 6 * k)) { if (++TTS.bad >= 3) return ttsFail(T('Ses motoru metni seslendirmedi. Ses verisi yüklü olmayabilir.', 'The speech engine didn\'t speak. The voice data may not be installed.', 'El motor de voz no habló. Puede que falten los datos de voz.'), true); } else TTS.bad = 0;
      one();
    };
    u.onerror = (ev) => {
      if (id !== TTS.id || TTS.i !== idx) return;
      if (ev && (ev.error === 'canceled' || ev.error === 'interrupted')) return;
      ttsFail(T('Seslendirme hatası', 'Speech error', 'Error de voz') + (ev && ev.error ? ` (${ev.error})` : ''), true);
    };
    speechSynthesis.speak(u);
  };
  speechSynthesis.cancel();
  one();
}
function ttsSplit(text) {   // no request is cut; long ones are split at spaces
  const MAX = 400, out = []; let rest = text;
  while (rest.length > MAX) { let c = rest.lastIndexOf(' ', MAX); if (c < MAX / 2) c = MAX; out.push(rest.slice(0, c).trim()); rest = rest.slice(c).trim(); }
  if (rest) out.push(rest);
  return out;
}
function ttsComplete() { ttsEnd('completed'); toast(T('Kitabın sonuna gelindi', 'End of the book', 'Fin del libro')); }
function ttsFail(text, needsSetup) {
  const was = TTS; ttsEnd('error');
  // nothing was heard: the reader returns to where the button was pressed
  if (!was.spoke && was.origin && R && (R.chapter !== was.origin.chapter)) { loadChapter(was.origin.chapter, { offset: was.origin.offset }); }
  toast(text, 7000);
  if (needsSetup) ttsDialog();
}
function ttsEnd(state) {
  TTS.id++; TTS.state = state;
  try { speechSynthesis.cancel(); } catch (e) { /* ignore */ }
  if (R) { R.speaking = false; R.spoken = null; const t = $('#tts'); if (t) t.classList.remove('on'); if (!R.pdf && R.ready) pushMarks(); }
  if (TTS.bar) { TTS.bar.remove(); TTS.bar = null; }
}
function ttsPause() { if (TTS.state !== 'speaking') return; TTS.state = 'paused'; speechSynthesis.cancel(); ttsBar(); }
function ttsResume() { if (TTS.state !== 'paused') return; TTS.state = 'speaking'; ttsBar(); const id = ++TTS.id; ttsSpeak(id); }
function ttsSkip(step) {
  if (TTS.state !== 'speaking' && TTS.state !== 'paused') return;
  const id = ++TTS.id; speechSynthesis.cancel();
  TTS.i = Math.max(0, Math.min(TTS.list.length, TTS.i + step));
  if (TTS.state === 'speaking') ttsSpeak(id);
}
function stopSpeaking() { if (TTS.state === 'speaking' || TTS.state === 'paused' || TTS.state === 'starting') ttsEnd('stopped'); }   // stopping never moves the reader
function ttsBar() {
  if (TTS.bar) TTS.bar.remove();
  const paused = TTS.state === 'paused';
  TTS.bar = h('div', { class: 'ttsbar' },
    h('button', { class: 'icon', title: T('Önceki cümle', 'Previous sentence', 'Frase anterior'), onClick: () => ttsSkip(-1) }, '⏮'),
    h('button', { class: 'icon', title: paused ? T('Devam', 'Resume', 'Reanudar') : T('Duraklat', 'Pause', 'Pausar'), onClick: () => (paused ? ttsResume() : ttsPause()) }, paused ? '▶' : '⏸'),
    h('button', { class: 'icon', title: T('Sonraki cümle', 'Next sentence', 'Frase siguiente'), onClick: () => ttsSkip(1) }, '⏭'),
    h('button', { class: 'icon', title: T('Ses ayarları', 'Voice settings', 'Ajustes de voz'), onClick: ttsDialog }, '⚙'),
    h('button', { class: 'icon', title: T('Kapat', 'Close', 'Cerrar'), onClick: stopSpeaking }, '■'));
  root.append(TTS.bar);
}
async function ttsDialog() {
  const voices = await ttsVoices();
  const langs = [...new Set(voices.map((v) => v.lang.replace('_', '-')))].sort();
  const cur = ttsLang();
  const langSel = h('select', {}, h('option', { value: '' }, T('Dil seç…', 'Choose a language…', 'Elige un idioma…')), ...langs.map((l) => h('option', { value: l, selected: l.toLowerCase() === cur.toLowerCase() }, l)));
  const voiceSel = h('select', {});
  const fill = () => {
    voiceSel.innerHTML = '';
    const l = langSel.value;
    const list = voices.filter((v) => l && v.lang.toLowerCase().replace('_', '-').startsWith(l.slice(0, 2).toLowerCase()));
    if (!list.length) voiceSel.append(h('option', { value: '' }, l ? T('Bu dil için ses yok — Sistem Ayarları ▸ Erişilebilirlik ▸ Söylenen İçerik', 'No voice for this language — System Settings ▸ Accessibility ▸ Spoken Content', 'No hay voz para este idioma: Ajustes del Sistema ▸ Accesibilidad ▸ Contenido leído') : T('Önce dil seç', 'Choose a language first', 'Elige primero un idioma')));
    const saved = l && localStorage.getItem('okur.ttsvoice.' + l.slice(0, 2).toLowerCase());
    list.forEach((v) => voiceSel.append(h('option', { value: v.name, selected: v.name === saved }, `${v.name} (${v.lang})${v.localService ? '' : ' · internet'}`)));
  };
  langSel.onchange = fill; fill();
  const preview = () => {
    const v = voices.find((x) => x.name === voiceSel.value) || ttsPickVoice(voices, langSel.value || 'en');
    speechSynthesis.cancel();
    const u = new SpeechSynthesisUtterance(({ tr: 'Merhaba, bu sesli okuma için bir örnek cümledir.', es: 'Hola, esta es una frase de ejemplo para la lectura en voz alta.' })[langSel.value.slice(0, 2)] || 'Hello, this is a sample sentence for reading aloud.');
    if (v) { try { u.voice = v; } catch (e) { /* ignore */ } u.lang = v.lang; }
    u.rate = settings().speechRate || 1; u.onerror = (e) => toast(T('Örnek çalınamadı', 'The sample couldn\'t be played', 'No se pudo reproducir la muestra') + (e && e.error ? ` (${e.error})` : ''));
    speechSynthesis.speak(u);
  };
  dialog({ title: T('Sesli okuma ayarları', 'Read-aloud settings', 'Ajustes de lectura en voz alta'), build: (body) => {
    body.append(field(T('Okuma dili', 'Reading language', 'Idioma de lectura'), langSel), field(T('Ses', 'Voice', 'Voz'), voiceSel));
    langSel.className = voiceSel.className = 'ttssel';
  }, buttons: [
    { label: T('Dinle', 'Listen', 'Escuchar'), run: () => preview() },
    { label: T('Vazgeç', 'Cancel', 'Cancelar'), run: (c) => { speechSynthesis.cancel(); c(); } },
    { label: T('Kaydet', 'Save', 'Guardar'), kind: 'primary', run: (c) => {
      speechSynthesis.cancel();
      if (langSel.value) { localStorage.setItem('okur.ttslang.' + R.id, langSel.value); if (voiceSel.value) localStorage.setItem('okur.ttsvoice.' + langSel.value.slice(0, 2).toLowerCase(), voiceSel.value); }
      c();
    } }] });
}

// ---------- PDF ----------
async function openPdf() {
  const pdfjs = await import('okur://local/pdfjs/build/pdf.min.mjs');
  pdfjs.GlobalWorkerOptions.workerSrc = 'okur://local/pdfjs/build/pdf.worker.min.mjs';
  R.pdfjs = pdfjs;
  R.pdfDoc = await pdfjs.getDocument({ url: R.info.pdf, isEvalSupported: false }).promise;
  R.zoom = 1; R.renderedZoom = 1;
  R.wrap = h('div', { class: 'pdfwrap' });
  R.el.stage.append(R.wrap);
  R.rot = parseInt(localStorage.getItem('okur.rot.' + R.id) || '0', 10) || 0;
  R.hlColor = COLORS[0]; R.hlMode = false; R.markup = false; R.tool = 'select'; R.tbSize = 0.02;
  pdfToolbar();
  R.wrap.addEventListener('dblclick', (e) => { if (e.altKey || R.zoom > 1.01) { e.preventDefault(); pdfZoomTo(R.zoom > 1.01 ? 1 : 2.5, e.clientX, e.clientY); } });
  R.wrap.addEventListener('click', (e) => {
    if (window.getSelection().toString()) return;
    if (R.selbar) { clearSel(); return; }
    if (R.tool === 'text' && R.markup) { const H = pdfHolderUnder(e); if (!H) return; const b = H.getBoundingClientRect(); const at = { fx: (e.clientX - b.left) / b.width, fy: (e.clientY - b.top) / b.height, pg: pdfPageOf(H), H }; if (at.fx >= 0 && at.fx <= 1 && at.fy >= 0 && at.fy <= 1) { R.tool = 'select'; pdfToolbarState(); textBoxDialog(null, at); } return; }
    const hit = pdfHitTest(e); if (hit) { editHighlight(hit.id); return; }
    const x = e.clientX / innerWidth; if (pdfMode() === 'cont' || (R.zoom > 1.01 && R.wrap.scrollWidth > R.wrap.clientWidth + 2)) setBars(!R.bars); else if (e.clientY / innerHeight < 0.2) setBars(!R.bars); else if (x < 0.2) turn(false); else if (x > 0.8) turn(true); else setBars(!R.bars);
  });
  R.wrap.addEventListener('mouseup', () => setTimeout(pdfSelected, 10));
  svgFilter();
  R.info.toc = [];
  try { R.info.toc = await pdfOutline(); } catch (e) { /* none */ }
  const start = parseInt(String(R.info.location || '0').split(':')[0], 10) || 0;
  R.page = clamp(start, 0, R.pdfDoc.numPages - 1);
  try { R.viewMode = localStorage.getItem('okur.pdfview') || 'single'; } catch (e) { R.viewMode = 'single'; }
  if (!['single', 'two', 'cont'].includes(R.viewMode)) R.viewMode = 'single';
  R.wrap.addEventListener('scroll', () => { clearTimeout(R.scrollT); R.scrollT = setTimeout(pdfScrolled, 80); }, { passive: true });
  const vs = viewState.get(R.id);
  if (vs) { R.zoom = vs.zoom; R.page = clamp(vs.page, 0, R.pdfDoc.numPages - 1); R.restoreScroll = vs; pdfZoomLabel(); }
  await pdfRender();
}
async function pdfOutline() {
  const out = [];
  const walk = async (items, depth) => {
    for (const it of items || []) {
      let dest = it.dest; if (typeof dest === 'string') dest = await R.pdfDoc.getDestination(dest);
      if (dest && dest[0]) { const idx = await R.pdfDoc.getPageIndex(dest[0]); out.push({ title: it.title, depth, location: `${idx}:0` }); }
      await walk(it.items, depth + 1);
    }
  };
  await walk(await R.pdfDoc.getOutline(), 0);
  return out;
}
function svgFilter() {
  const ns = 'http://www.w3.org/2000/svg';
  const svg = document.createElementNS(ns, 'svg');
  svg.setAttribute('width', 0); svg.setAttribute('height', 0); svg.style.position = 'absolute';
  svg.innerHTML = '<filter id="pdftheme" color-interpolation-filters="sRGB"><feColorMatrix id="pdfm" type="matrix" values="1 0 0 0 0 0 1 0 0 0 0 0 1 0 0 0 0 0 1 0"/></filter>';
  R.el.stage.append(svg);
}
function hex(c) { const m = /^#?([0-9a-f]{6})/i.exec(c || ''); const n = m ? parseInt(m[1], 16) : 0xffffff; return [(n >> 16) / 255, ((n >> 8) & 255) / 255, (n & 255) / 255]; }
function pdfTheme() {
  const m = document.getElementById('pdfm');
  if (!m) return;
  if (!settings().pdfTheme) { m.setAttribute('values', '1 0 0 0 0 0 1 0 0 0 0 0 1 0 0 0 0 0 1 0'); return; }
  const p = palette(), bg = hex(p.background), fg = hex(p.text);
  const rows = [0, 1, 2].map((k) => { const d = bg[k] - fg[k]; return `${(d * 0.2126).toFixed(4)} ${(d * 0.7152).toFixed(4)} ${(d * 0.0722).toFixed(4)} 0 ${fg[k].toFixed(4)}`; });
  m.setAttribute('values', rows.join(' ') + ' 0 0 0 1 0');
}
let pdfToken = 0;
const PDF_GAP = 12;
const pdfMode = () => (R && R.viewMode) || 'single';
const pdfPageOf = (el) => parseInt(el.dataset.pg, 10);
const pdfHolderOfPage = (pg) => (R.pageEls || []).find((el) => pdfPageOf(el) === pg) || null;
const pdfHolderUnder = (e) => pdfHolderAt(e.target) || pdfHolderAt(document.elementFromPoint(e.clientX, e.clientY));
const pdfHolderAt = (node) => (node && node.closest ? node.closest('.pdfpage') : (node && node.parentElement ? node.parentElement.closest('.pdfpage') : null));
// Paints one page into its holder (canvas + selectable text + highlights). Cheap to call again; a newer call wins.
async function pdfPaint(holder) {
  const pg = pdfPageOf(holder), view = R.pdfView, tok = (holder._t = (holder._t || 0) + 1);
  const page = await R.pdfDoc.getPage(pg + 1);
  if (holder._t !== tok || !R || R.pdfView !== view) return;
  const vp = page.getViewport({ scale: view.scale, rotation: (((page.rotate || 0) + (R.rot || 0)) % 360 + 360) % 360 });
  // the canvas stays under ~36 million pixels so a deep zoom cannot exhaust memory
  const dpr = Math.max(1, Math.min(devicePixelRatio || 1, Math.sqrt(36e6 / (vp.width * vp.height))));
  const canvas = h('canvas', { width: Math.floor(vp.width * dpr), height: Math.floor(vp.height * dpr), style: { width: vp.width + 'px', height: vp.height + 'px', filter: 'url(#pdftheme)' } });
  const text = h('div', { class: 'textLayer', style: { width: vp.width + 'px', height: vp.height + 'px' } });
  text.style.setProperty('--scale-factor', String(view.scale));
  await page.render({ canvasContext: canvas.getContext('2d'), viewport: vp, transform: dpr !== 1 ? [dpr, 0, 0, dpr, 0, 0] : null }).promise;
  if (holder._t !== tok || !R || R.pdfView !== view) return;
  holder.style.width = vp.width + 'px'; holder.style.height = vp.height + 'px';
  holder.replaceChildren(canvas, text);
  pdfMarksFor(holder);
  try { const tl = new R.pdfjs.TextLayer({ textContentSource: page.streamTextContent(), container: text, viewport: vp }); tl.render(); } catch (e) { /* no text layer */ }
}
function pdfRelease(holder) { holder._t = (holder._t || 0) + 1; holder.replaceChildren(); }
function pdfPosition() {
  const n = R.pdfDoc.numPages, two = pdfMode() === 'two' && R.page + 1 < n;
  R.position = { location: `${R.page}:0`, progress: (R.page + (two ? 2 : 1)) / n, page: R.page + 1, total: n, approx: false, title: '', end: `${R.page + (two ? 2 : 1)}:0` };
  R.lastLocation = R.position.location;
  paintStatus(); schedulePositionSave();
}
async function pdfRender() {
  if (!R || !R.pdf || !R.pdfDoc) return;
  const my = ++pdfToken;
  const mode = pdfMode(), n = R.pdfDoc.numPages;
  if (mode === 'two') R.page -= R.page % 2;
  const first = await R.pdfDoc.getPage(mode === 'cont' ? 1 : R.page + 1);
  const fitW = settings().pdfFit === 'WIDTH';
  const rotation = (((first.rotate || 0) + (R.rot || 0)) % 360 + 360) % 360;
  const base = first.getViewport({ scale: 1, rotation });
  // measured without scroll bars, so a zoomed page's bars do not shrink the fitted page
  R.wrap.style.overflow = 'hidden';
  const aw = R.wrap.clientWidth, ah = R.wrap.clientHeight;
  R.wrap.style.overflow = '';
  let fit;
  if (mode === 'cont') fit = (aw - PDF_GAP * 2) / base.width;
  else if (mode === 'two') { const pw = (aw - PDF_GAP * 3) / 2; fit = fitW ? pw / base.width : Math.min(pw / base.width, ah / base.height); }
  else fit = fitW ? aw / base.width : Math.min(aw / base.width, ah / base.height);
  const zoom = R.zoom || 1;
  // a page turned at the same zoom stays moved to the side as it was
  const side = R.holder && zoom > 1.01 && R.renderedZoom === zoom && R.wrap.scrollWidth > R.wrap.clientWidth ? R.wrap.scrollLeft : null;
  const scale = fit * zoom;
  const vp = first.getViewport({ scale, rotation });
  if (my !== pdfToken) return;
  if (R.io) { R.io.disconnect(); R.io = null; }
  R.pdfView = { scale, rotation };
  const mk = (pg) => h('div', { class: 'pdfpage', 'data-pg': String(pg), style: { width: vp.width + 'px', height: vp.height + 'px' } });
  let holder, pages;
  if (mode === 'cont') {
    pages = Array.from({ length: n }, (_, i) => mk(i));
    holder = h('div', { class: 'pdfcol' }, pages);
  } else if (mode === 'two') {
    pages = [mk(R.page)]; if (R.page + 1 < n) pages.push(mk(R.page + 1));
    holder = h('div', { class: 'pdfspread' }, pages);
  } else { pages = [mk(R.page)]; holder = pages[0]; }
  R.wrap.replaceChildren(holder);
  R.holder = holder; R.pageEls = pages; R.renderedZoom = zoom;
  if (mode === 'cont') {
    R.io = new IntersectionObserver((entries) => { for (const en of entries) { if (en.isIntersecting) pdfPaint(en.target); else pdfRelease(en.target); } }, { root: R.wrap, rootMargin: '120% 0px' });
    pages.forEach((p) => R.io.observe(p));
  } else await Promise.all(pages.map(pdfPaint));
  if (my !== pdfToken) return;
  const a = R.zoomAnchor; R.zoomAnchor = null;
  if (a) {
    // keep the point under the cursor (or the pinch center) where it was
    const wr = R.wrap.getBoundingClientRect();
    R.wrap.scrollLeft = holder.offsetLeft + a.fx * holder.offsetWidth - (a.cx - wr.left);
    R.wrap.scrollTop = holder.offsetTop + a.fy * holder.offsetHeight - (a.cy - wr.top);
  } else if (R.restoreScroll) {
    R.wrap.scrollLeft = R.restoreScroll.fx * R.wrap.scrollWidth;
    R.wrap.scrollTop = R.restoreScroll.fy * R.wrap.scrollHeight;
    R.restoreScroll = null;
  } else {
    R.wrap.scrollLeft = side !== null ? side : (R.wrap.scrollWidth - R.wrap.clientWidth) / 2;
    R.wrap.scrollTop = mode === 'cont' ? Math.max(0, pages[R.page].offsetTop - PDF_GAP) : R.pdfFromEnd ? R.wrap.scrollHeight : 0;
  }
  R.pdfFromEnd = false;
  pdfZoomLabel(); pdfToolbarState();
  pdfTheme();
  pdfPosition();
}
// continuous mode: the page nearest the top of the window is the current one
function pdfScrolled() {
  if (!R || !R.pdf || pdfMode() !== 'cont' || !R.pageEls || !R.pageEls.length) return;
  const y = R.wrap.scrollTop + R.wrap.clientHeight * 0.35, els = R.pageEls;
  let lo = 0, hi = els.length - 1;
  while (lo < hi) { const m = (lo + hi + 1) >> 1; if (els[m].offsetTop <= y) lo = m; else hi = m - 1; }
  if (lo !== R.page) { R.page = lo; pdfPosition(); }
}
function pdfSetMode(m) {
  if (!R || !R.pdf || R.viewMode === m) return;
  R.viewMode = m;
  try { localStorage.setItem('okur.pdfview', m); } catch (e) { /* ignore */ }
  R.zoomAnchor = null; R.restoreScroll = null; R.pdfFromEnd = false;
  pdfRender();
}
// ----- PDF highlights: rectangles are stored relative to the page ("page:-1:-1@x0,y0,x1,y1;…") so Android and Mac agree
const parseRects = (str) => String(str || '').split(';').map((r) => r.split(',').map(Number)).filter((r) => r.length === 4 && r.every(Number.isFinite));
const pdfRects = (h2) => {
  if (h2.rects) return Array.isArray(h2.rects) ? h2.rects : parseRects(h2.rects);
  const at = String(h2.location || '').indexOf('@');
  return at < 0 ? [] : parseRects(h2.location.slice(at + 1));
};
const pdfPageOfMark = (h2) => parseInt(String(h2.location).split(':')[0], 10);
const pdfOnPage = (h2, pg) => pdfPageOfMark(h2) === pg && pdfRects(h2).length;
// page-fraction rotation: the stored rectangles belong to the page as it is; the reader may have turned it
const rotPt = (x, y, r) => (r === 90 ? [1 - y, x] : r === 180 ? [1 - x, 1 - y] : r === 270 ? [y, 1 - x] : [x, y]);
const rotRect = ([x0, y0, x1, y1], r) => { const a = rotPt(x0, y0, r), b = rotPt(x1, y1, r); return [Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1])]; };
const unrot = (rect, r) => rotRect(rect, (360 - r) % 360);
// a text box is a highlight whose location ends in ";t,<font size as a fraction of the page height>"; the phone shows it as a coloured note
const TBX = /;t,([\d.]+)$/;
const isTextBox = (h2) => TBX.test(String(h2.location));
const tbSizeOf = (h2) => parseFloat(TBX.exec(h2.location)[1]);
const rectStr = (r) => r.map((v) => Math.round(Math.min(1, Math.max(0, v)) * 10000) / 10000).join(',');
function pdfMarks() { if (R && R.pdf) for (const el of R.pageEls || []) pdfMarksFor(el); }
function pdfMarksFor(H) {
  if (!R || !R.pdf || !H || !H.querySelector('.textLayer')) return;
  H.querySelectorAll('.pdfhl,.pdftbl').forEach((n) => n.remove());
  const pg = pdfPageOf(H);
  const layer = h('div', { class: 'pdfhl' }), boxes = h('div', { class: 'pdftbl' });
  const r = R.rot || 0;
  for (const h2 of R.highlights) {
    if (!pdfOnPage(h2, pg)) continue;
    if (isTextBox(h2)) {
      const [x0, y0, x1, y1] = rotRect(pdfRects(h2)[0], r);
      const uw = r % 2 ? H.clientHeight : H.clientWidth, uh = r % 2 ? H.clientWidth : H.clientHeight;   // the page as it is, before it was turned
      const q = pdfRects(h2)[0];
      const inner = h('div', { class: 'tb', style: { width: (q[2] - q[0]) * uw + 'px', minHeight: (q[3] - q[1]) * uh + 'px', fontSize: uh * tbSizeOf(h2) + 'px', background: h2.color + 'd9', transform: `translate(-50%,-50%) rotate(${r}deg)` } }, h2.note || h2.selectedText || '');
      const el = h('div', { class: 'tbo', 'data-id': h2.id, style: { left: x0 * 100 + '%', top: y0 * 100 + '%', width: (x1 - x0) * 100 + '%', height: (y1 - y0) * 100 + '%' } }, inner);
      el.addEventListener('mousedown', (e) => tbDrag(e, h2, el));
      boxes.append(el);
      continue;
    }
    for (const rect of pdfRects(h2)) { const [x0, y0, x1, y1] = rotRect(rect, r); layer.append(h('i', { style: { left: x0 * 100 + '%', top: y0 * 100 + '%', width: (x1 - x0) * 100 + '%', height: (y1 - y0) * 100 + '%', background: h2.color } })); }
    if ((h2.note || '').trim()) { const q = rotRect(pdfRects(h2)[0], r); layer.append(h('b', { style: { left: Math.min(q[2], 0.97) * 100 + '%', top: q[1] * 100 + '%' } }, '✎')); }
  }
  H.insertBefore(layer, H.querySelector('.textLayer'));
  H.append(boxes);
}
function pdfHitTest(e) {
  const H = pdfHolderUnder(e);
  if (!H) return null;
  const pg = pdfPageOf(H), b = H.getBoundingClientRect();
  const x = (e.clientX - b.left) / b.width, y = (e.clientY - b.top) / b.height;
  if (x < 0 || y < 0 || x > 1 || y > 1) return null;
  const r = R.rot || 0;
  return R.highlights.find((h2) => !isTextBox(h2) && pdfOnPage(h2, pg) && pdfRects(h2).some((q) => { const [x0, y0, x1, y1] = rotRect(q, r); return x >= x0 && x <= x1 && y >= y0 && y <= y1; })) || null;
}
function pdfSelected() {
  if (!R || !R.pdf || !R.holder) return;
  const sel = getSelection();
  if (!sel || sel.isCollapsed || !sel.rangeCount) return;
  const text = sel.toString().replace(/\s+/g, ' ').trim();
  const H = pdfHolderAt(sel.anchorNode);
  if (!text || !H) return;
  const pg = pdfPageOf(H), b = H.getBoundingClientRect();
  // a selection that runs over several pages is kept to the page it started on
  const raw = [...sel.getRangeAt(0).getClientRects()].filter((r) => r.width > 1 && r.height > 3 && (r.left + r.right) / 2 >= b.left && (r.left + r.right) / 2 <= b.right && (r.top + r.bottom) / 2 >= b.top && (r.top + r.bottom) / 2 <= b.bottom);
  // one rectangle per line
  const lines = [];
  for (const r of raw) {
    const l = lines.find((q) => Math.abs((q.top + q.bottom) / 2 - (r.top + r.bottom) / 2) < Math.min(q.bottom - q.top, r.bottom - r.top) * 0.6);
    if (l) { l.left = Math.min(l.left, r.left); l.right = Math.max(l.right, r.right); l.top = Math.min(l.top, r.top); l.bottom = Math.max(l.bottom, r.bottom); }
    else lines.push({ left: r.left, right: r.right, top: r.top, bottom: r.bottom });
  }
  if (!lines.length) return;
  // stored relative to the page as it is, so a turned view still agrees with the phone
  const rects = lines.map((l) => unrot([(l.left - b.left) / b.width, (l.top - b.top) / b.height, (l.right - b.left) / b.width, (l.bottom - b.top) / b.height], R.rot || 0));
  R.selection = { text, location: `${pg}:-1:-1@${rects.map(rectStr).join(';')}`, start: 0, end: 0 };
  // highlight mode: the selection becomes a highlight at once, in the chosen colour
  if (R.hlMode) { addHighlight(R.hlColor); return; }
  placeSelbar(Math.min(...lines.map((l) => l.top)), Math.max(...lines.map((l) => l.bottom)), (Math.min(...lines.map((l) => l.left)) + Math.max(...lines.map((l) => l.right))) / 2);
}
// ----- text boxes
function tbDrag(e, h2, el) {
  if (e.button !== 0) return;
  e.stopPropagation();
  const H = el.closest('.pdfpage'), b = H.getBoundingClientRect(), x0 = e.clientX, y0 = e.clientY, l0 = el.offsetLeft, t0 = el.offsetTop;
  let moved = false;
  const move = (ev) => { const dx = ev.clientX - x0, dy = ev.clientY - y0; if (!moved && Math.hypot(dx, dy) < 4) return; moved = true; el.style.left = l0 + dx + 'px'; el.style.top = t0 + dy + 'px'; };
  const up = async () => {
    document.removeEventListener('mousemove', move, true); document.removeEventListener('mouseup', up, true);
    if (!moved) { textBoxDialog(h2); return; }
    const r = R.rot || 0, q = rotRect(pdfRects(h2)[0], r), w = q[2] - q[0], hh = q[3] - q[1];
    const nx = Math.min(1 - w, Math.max(0, el.offsetLeft / b.width)), ny = Math.min(1 - hh, Math.max(0, el.offsetTop / b.height));
    await call('updateHighlight', h2.id, { location: `${pdfPageOfMark(h2)}:-1:-1@${rectStr(unrot([nx, ny, nx + w, ny + hh], r))};t,${tbSizeOf(h2)}` });
    await reloadAnnots();
  };
  document.addEventListener('mousemove', move, true); document.addEventListener('mouseup', up, true);
}
/** Height of a text box (as a fraction of the page height) for its text, measured in the page. */
function tbHeight(text, wFrac, size, H) {
  const r = R.rot || 0;
  const uw = r % 2 ? H.clientHeight : H.clientWidth, uh = r % 2 ? H.clientWidth : H.clientHeight;
  const probe = h('div', { class: 'tb', style: { position: 'absolute', visibility: 'hidden', width: wFrac * uw + 'px', fontSize: uh * size + 'px', left: 0, top: 0 } }, text || ' ');
  H.append(probe); const px = probe.offsetHeight; probe.remove();
  return Math.min(0.9, px / uh);
}
/** Rectangle (in the page as it is) of a box whose top-left corner sits at (fx, fy) in the turned view. */
function tbPlace(fx, fy, wFrac, hgt, H) {
  const r = R.rot || 0;
  const uw = r % 2 ? H.clientHeight : H.clientWidth, uh = r % 2 ? H.clientWidth : H.clientHeight;
  const dw = (r % 2 ? hgt * uh : wFrac * uw) / H.clientWidth, dh = (r % 2 ? wFrac * uw : hgt * uh) / H.clientHeight;
  const x = Math.min(Math.max(0, fx), 1 - dw), y = Math.min(Math.max(0, fy), 1 - dh);
  return unrot([x, y, x + dw, y + dh], r);
}
function textBoxDialog(existing, at) {
  const r = R.rot || 0;
  let size = existing ? tbSizeOf(existing) : R.tbSize, color = existing ? existing.color : '#FFF59D';
  let wFrac = existing ? (() => { const q = pdfRects(existing)[0]; return q[2] - q[0]; })() : 0.3;
  const area = h('textarea', { rows: 5, placeholder: T('Metin…', 'Text…', 'Texto…'), style: { width: '100%', padding: '10px', border: '1px solid var(--line)', borderRadius: '10px', background: 'var(--surface)', resize: 'vertical', outline: 'none' } });
  area.value = existing ? existing.note || '' : '';
  const sizes = [[T('Küçük', 'Small', 'Pequeño'), 0.014], [T('Orta', 'Medium', 'Centro'), 0.02], [T('Büyük', 'Large', 'Grande'), 0.03]];
  const TBC = ['#FFF59D', '#FFFFFF', '#A5D6A7', '#90CAF9', '#F8BBD0'];
  const sizeRow = h('div', { style: { display: 'flex', gap: '6px', margin: '10px 0' } }), dots = h('div', { style: { display: 'flex', gap: '8px', margin: '8px 0' } });
  const drawRows = () => {
    sizeRow.replaceChildren(...sizes.map(([l, v]) => h('button', { class: 'btn small' + (Math.abs(size - v) < 0.001 ? ' primary' : ''), onClick: () => { size = v; R.tbSize = v; drawRows(); } }, l)));
    dots.replaceChildren(...TBC.map((c) => h('button', { class: 'dot', style: { width: '26px', height: '26px', borderRadius: '50%', background: c, border: c === color ? '3px solid var(--text)' : '2px solid var(--line)', cursor: 'pointer', padding: 0 }, onClick: () => { color = c; drawRows(); } })));
  };
  drawRows();
  const wr = h('input', { type: 'range', min: 0.1, max: 0.9, step: 0.02, value: wFrac, style: { width: '100%' }, onInput: (e) => { wFrac = parseFloat(e.target.value); } });
  dialog({ title: existing ? T('Metin kutusu', 'Text box', 'Cuadro de texto') : T('Yeni metin kutusu', 'New text box', 'Nuevo cuadro de texto'), build: (body) => { body.append(area, sizeRow, dots, h('div', { class: 'note', style: { margin: '4px 0 0' } }, T('Genişlik', 'Width', 'Ancho')), wr); setTimeout(() => area.focus(), 40); },
    buttons: [...(existing ? [{ label: T('Sil', 'Delete', 'Eliminar'), kind: 'danger', run: async (c) => { c(); await call('removeHighlight', existing.id); await reloadAnnots(); } }] : []), { label: T('Vazgeç', 'Cancel', 'Cancelar'), run: (c) => c() },
      { label: T('Kaydet', 'Save', 'Guardar'), kind: 'primary', run: async (c) => {
        const text = area.value.trim();
        c();
        if (!text) { if (existing) { await call('removeHighlight', existing.id); await reloadAnnots(); } return; }
        const pg = existing ? pdfPageOfMark(existing) : at.pg, H = pdfHolderOfPage(pg) || at.H;
        const hgt = tbHeight(text, wFrac, size, H);
        const corner = existing ? rotRect(pdfRects(existing)[0], r) : [at.fx, at.fy];
        const loc = `${pg}:-1:-1@${rectStr(tbPlace(corner[0], corner[1], wFrac, hgt, H))};t,${size}`;
        if (existing) await call('updateHighlight', existing.id, { location: loc, note: text, selectedText: text.slice(0, 200), color });
        else await call('addHighlight', { bookId: R.id, selectedText: text.slice(0, 200), location: loc, color, note: text });
        await reloadAnnots();
      } }] });
}
// ----- the Preview-style toolbar
function pdfToolbar() {
  const btn = (label, title, onClick, extra) => h('button', Object.assign({ class: 'pt', title, onClick }, extra || {}), label);
  R.zoomLabel = btn('100%', T('Sayfaya sığdır (⌘0)', 'Fit to page (⌘0)', 'Ajustar a la página (⌘0)'), () => pdfZoomTo(1), { class: 'pt zl' });
  R.pt = {};
  R.pt.hl = btn('🖍', T('Vurgu modu: seçilen metin hemen boyanır', 'Highlight mode: selected text is colored at once', 'Modo de resaltado: el texto seleccionado se colorea al momento'), () => { R.hlMode = !R.hlMode; if (R.hlMode) { R.tool = 'select'; clearSel(); } pdfToolbarState(); });
  R.pt.hlc = btn('▾', T('Vurgu rengi', 'Highlight color', 'Color de resaltado'), (e) => {
    const r = e.currentTarget.getBoundingClientRect();
    menu(r.left, r.bottom + 6, COLORS.map((c, i) => ({ label: [T('Sarı', 'Yellow', 'Amarillo'), T('Yeşil', 'Green', 'Verde'), T('Mavi', 'Blue', 'Azul'), T('Pembe', 'Pink', 'Rosa')][i], run: () => { R.hlColor = c; R.hlMode = true; R.tool = 'select'; pdfToolbarState(); } })));
  });
  R.pt.markup = btn('Ⓐ', T('Markup araçları', 'Markup tools', 'Herramientas de anotación'), () => { R.markup = !R.markup; if (!R.markup) R.tool = 'select'; pdfToolbarState(); });
  R.pt.select = btn('A⌶', T('Metin seç', 'Select text', 'Seleccionar texto'), () => { R.tool = 'select'; pdfToolbarState(); });
  R.pt.text = btn('▣A', T('Metin kutusu: sayfada bir yere tıkla', 'Text box: click a place on the page', 'Cuadro de texto: haz clic en un punto de la página'), () => { R.tool = R.tool === 'text' ? 'select' : 'text'; R.hlMode = false; pdfToolbarState(); });
  R.pt.modes = [['cont', '☰', T('Sürekli kaydırma (⌘1)', 'Continuous scroll (⌘1)', 'Desplazamiento continuo (⌘1)')], ['single', '▯', T('Tek sayfa (⌘2)', 'Single page (⌘2)', 'Una página (⌘2)')], ['two', '▯▯', T('İki sayfa (⌘3)', 'Two pages (⌘3)', 'Dos páginas (⌘3)')]].map(([m, l, t]) => { const b = btn(l, t, () => pdfSetMode(m)); b.dataset.mode = m; return b; });
  R.pt.dots = COLORS.map((c) => h('button', { class: 'pd', title: T('Vurgu rengi', 'Highlight color', 'Color de resaltado'), style: { background: c }, onClick: () => { R.hlColor = c; pdfToolbarState(); } }));
  const group = (...c) => h('div', { class: 'pg' }, ...c);
  R.pt.row2 = h('div', { class: 'prow2' }, group(R.pt.select, R.pt.text), group(...R.pt.dots));
  R.ptools = h('div', { class: 'pdftools' },
    h('div', { class: 'prow1' },
      group(btn('🔍−', T('Uzaklaştır (⌘−)', 'Zoom out (⌘−)', 'Alejar (⌘−)'), () => pdfZoomStep(1 / 1.25)), R.zoomLabel, btn('🔍+', T('Yakınlaştır (⌘+)', 'Zoom in (⌘+)', 'Acercar (⌘+)'), () => pdfZoomStep(1.25))),
      group(R.pt.hl, R.pt.hlc),
      group(...R.pt.modes),
      group(btn('⟳', T('Sayfayı döndür', 'Rotate page', 'Girar página'), () => pdfRotate())),
      group(R.pt.markup),
      group(btn('ⓘ', T('Kitap bilgisi', 'Book info', 'Datos del libro'), () => panel('info'))),
      group(btn('⇪', T('Paylaş ve kaydet', 'Share and save', 'Compartir y guardar'), (e) => { const r = e.currentTarget.getBoundingClientRect(); menu(r.left, r.bottom + 6, [{ label: T('Vurgu ve notlarla PDF olarak kaydet…', 'Save as PDF with highlights and notes…', 'Guardar como PDF con resaltados y notas…'), run: pdfSaveAs }, { label: T('Finder’da göster', 'Show in Finder', 'Mostrar en el Finder'), run: () => call('revealBook', R.id) }]); })),
      group(btn('⌕', T('Ara (⌘F)', 'Search (⌘F)', 'Buscar (⌘F)'), () => panel('search')))),
    R.pt.row2);
  R.ptools.addEventListener('mousedown', (e) => e.stopPropagation());
  R.ptools.addEventListener('click', (e) => e.stopPropagation());
  root.append(R.ptools);
  pdfToolbarState();
}
function pdfToolbarState() {
  if (!R || !R.ptools) return;
  R.pt.modes.forEach((b) => b.classList.toggle('on', b.dataset.mode === pdfMode()));
  R.pt.hl.classList.toggle('on', R.hlMode);
  R.pt.markup.classList.toggle('on', R.markup);
  R.pt.select.classList.toggle('on', R.tool === 'select');
  R.pt.text.classList.toggle('on', R.tool === 'text');
  R.pt.dots.forEach((d, i) => d.classList.toggle('on', COLORS[i] === R.hlColor));
  R.pt.hl.style.boxShadow = R.hlMode ? `inset 0 -3px 0 ${R.hlColor}` : '';
  R.pt.row2.classList.toggle('show', R.markup);
  R.wrap.classList.toggle('texttool', R.tool === 'text');
}
async function pdfRotate() {
  R.rot = ((R.rot || 0) + 90) % 360;
  try { localStorage.setItem('okur.rot.' + R.id, String(R.rot)); } catch (e) { /* ignore */ }
  R.zoomAnchor = null; await pdfRender();
}
async function pdfSaveAs() {
  const r = await call('pdfExport', R.id, R.rot || 0);
  if (!r) return;
  toast(r.error ? T('Kaydedilemedi: ', 'Couldn\'t save: ', 'No se pudo guardar: ') + r.error : T(`PDF kaydedildi (${r.marks} vurgu, ${r.boxes} metin kutusu)`, `PDF saved (highlights: ${r.marks}, text boxes: ${r.boxes})`, `PDF guardado (resaltados: ${r.marks}, cuadros de texto: ${r.boxes})`), 4500);
}
function pdfTurn(forward) { const step = pdfMode() === 'two' ? 2 : 1, p = R.page + (forward ? step : -step); if (p >= 0 && p < R.pdfDoc.numPages) { R.pdfFromEnd = !forward; pdfGo(p); } }
// ----- PDF zoom: pinch / ctrl+wheel / buttons / ⌘+ ⌘- ⌘0. 1 = page fitted; the picture follows the fingers at once and is redrawn sharp when they rest
const ZOOM_MAX = 5;
function pdfZoomLabel() {
  if (!R || !R.zoomLabel) return;
  R.zoomLabel.textContent = Math.round(R.zoom * 100) + '%';
}
function pdfZoomAt(factor, cx, cy) {
  if (!R || !R.holder) return;
  const target = Math.min(ZOOM_MAX, Math.max(1, (R.zoomWant || R.zoom) * factor));
  pdfZoomApply(target, cx, cy);
}
function pdfZoomApply(target, cx, cy) {
  if (cx === undefined) { const wr = R.wrap.getBoundingClientRect(); cx = wr.left + wr.width / 2; cy = wr.top + wr.height / 2; }
  const b = R.holder.getBoundingClientRect();
  // the anchor is measured on the page itself, so a transform that is still in flight does not matter
  if (!R.zoomPending) R.zoomPending = { fx: Math.min(1, Math.max(0, (cx - b.left) / b.width)), fy: Math.min(1, Math.max(0, (cy - b.top) / b.height)), cx, cy };
  else { R.zoomPending.cx = cx; R.zoomPending.cy = cy; }
  R.zoomWant = target;
  R.zoom = target; pdfZoomLabel();
  const k = target / (R.renderedZoom || 1);
  const a = R.zoomPending;
  R.holder.style.transformOrigin = `${a.fx * 100}% ${a.fy * 100}%`;
  R.holder.style.transform = `scale(${k})`;
  clearTimeout(R.zoomTimer);
  R.zoomTimer = setTimeout(() => { R.zoomAnchor = R.zoomPending; R.zoomPending = null; R.zoomWant = 0; pdfRender(); }, 140);
}
function pdfZoomStep(f) { if (R && R.pdf && R.holder) pdfZoomAt(f, undefined, undefined); }
function pdfZoomTo(z, cx, cy) { if (R && R.pdf && R.holder) { R.zoomWant = 0; pdfZoomApply(Math.min(ZOOM_MAX, Math.max(1, z)), cx, cy); } }
function pdfGo(p) {
  R.page = clamp(p, 0, R.pdfDoc.numPages - 1);
  if (pdfMode() === 'cont' && R.pageEls && R.pageEls[R.page] && R.holder && R.holder.isConnected) {
    R.wrap.scrollTop = Math.max(0, R.pageEls[R.page].offsetTop - PDF_GAP);
    pdfPosition();
    return Promise.resolve();
  }
  if (settings().pdfKeepZoom === false) { R.zoom = 1; R.zoomWant = 0; }
  return pdfRender();
}
async function pdfSearch(q) {
  const key = q.toLocaleLowerCase(LOCALE);
  if (!R.pdfText) {
    R.pdfText = [];
    for (let i = 1; i <= R.pdfDoc.numPages; i++) { const t = await (await R.pdfDoc.getPage(i)).getTextContent(); R.pdfText.push(t.items.map((x) => x.str).join(' ')); }
  }
  const out = [];
  R.pdfText.forEach((t, i) => {
    const low = t.toLocaleLowerCase(LOCALE); let k = low.indexOf(key);
    while (k >= 0 && out.length < 500) { out.push({ page: i, before: t.slice(Math.max(0, k - 40), k), match: t.slice(k, k + key.length), after: t.slice(k + key.length, k + key.length + 60), label: T(`Sayfa ${i + 1}`, `Page ${i + 1}`, `Página ${i + 1}`) }); k = low.indexOf(key, k + key.length); }
  });
  return out;
}

// ---------- commands from the menu ----------
export function readerCommand(c, arg) {
  if (!R) return;
  if (c === 'find') panel('search');
  else if (c === 'quick') quick();
  else if (c === 'zoomIn') { if (R.pdf) pdfZoomStep(1.25); else changeFont(1); }
  else if (c === 'zoomOut') { if (R.pdf) pdfZoomStep(1 / 1.25); else changeFont(-1); }
  else if (c === 'zoomFit') { if (R.pdf) pdfZoomTo(1); }
  else if (c === 'viewCont') { if (R.pdf) pdfSetMode('cont'); }
  else if (c === 'viewSingle') { if (R.pdf) pdfSetMode('single'); }
  else if (c === 'viewTwo') { if (R.pdf) pdfSetMode('two'); }
  else if (c === 'synced') offerElsewhere();
}
