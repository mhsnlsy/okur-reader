// Shared helpers of the renderer: DOM builder, state, dialogs, menus, appearance.
// Both wordings stand side by side in the code; the main process tells which language macOS asks for.
export const LANG = (window.okur && window.okur.lang) || 'tr';
export const LOCALE = LANG === 'tr' ? 'tr-TR' : LANG === 'es' ? 'es-ES' : 'en-US';
export const T = (tr, en, es) => (LANG === 'tr' ? tr : LANG === 'es' ? es : en);
document.documentElement.lang = LANG;
export const call = (name, ...args) => window.okur.call(name, ...args);

export function h(tag, attrs, ...kids) {
  const el = document.createElement(tag);
  if (attrs) for (const [k, v] of Object.entries(attrs)) {
    if (v === undefined || v === null || v === false) continue;
    if (k === 'class') el.className = v;
    else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
    else if (k.startsWith('on')) el.addEventListener(k.slice(2).toLowerCase(), v);
    else if (k === 'html') el.innerHTML = v;
    else if (k in el && k !== 'list') { try { el[k] = v; } catch (e) { el.setAttribute(k, v); } }
    else el.setAttribute(k, v === true ? '' : v);
  }
  for (const k of kids.flat(Infinity)) if (k !== null && k !== undefined && k !== false) el.append(k.nodeType ? k : document.createTextNode(String(k)));
  return el;
}
export const $ = (sel, root = document) => root.querySelector(sel);

export const state = { snap: null, listeners: new Set(), view: 'library' };
export async function refresh() {
  state.snap = await call('snapshot');
  applyAppearance();
  for (const l of state.listeners) l();
}
export const settings = () => state.snap.settings;
export const meta = () => state.snap.meta;
export async function setSettings(patch) {
  Object.assign(state.snap.settings, patch);
  applyAppearance();
  await call('setSettings', patch);
}

export function toast(text, ms = 2600) {
  const t = h('div', { class: 'toast' }, text);
  document.getElementById('toasts').append(t);
  setTimeout(() => t.remove(), ms);
}

// ---------- appearance: UI theme, eye comfort, dimming ----------
const dark = matchMedia('(prefers-color-scheme: dark)');
export const isEvening = () => { const x = new Date().getHours(); return x >= 19 || x < 7; };
export function applyAppearance() {
  const s = state.snap && state.snap.settings;
  if (!s) return;
  const darkUi = s.uiTheme === 'DARK' || (s.uiTheme === 'SYSTEM' && dark.matches);
  document.documentElement.dataset.theme = darkUi ? 'dark' : 'light';
  const warm = document.getElementById('warm');
  const on = (s.warmMode === 'ON' || (s.warmMode === 'EVENING' && isEvening())) && s.warmth > 0;
  warm.style.display = on ? 'block' : 'none';
  if (on) {
    const w = s.warmth;
    warm.style.background = `rgb(255,${Math.round(255 * (1 - 0.22 * w))},${Math.round(255 * (1 - 0.55 * w))})`;
  }
  document.getElementById('dim').style.opacity = String(Math.max(0, Math.min(0.85, s.dim || 0)));
}
dark.addEventListener('change', applyAppearance);
setInterval(applyAppearance, 30000);

// ---------- layer: dialogs and menus ----------
const layer = () => document.getElementById('layer');
export function closeMenus() { layer().querySelectorAll('.menu').forEach((m) => m.remove()); }
document.addEventListener('mousedown', (e) => { if (!e.target.closest('.menu')) closeMenus(); }, true);

export function menu(x, y, items) {
  closeMenus();
  const m = h('div', { class: 'menu' }, items.map((it) => it === '-' ? h('hr') : h('button', { class: it.on ? 'on' : '', onClick: () => { closeMenus(); it.run(); } }, it.label)));
  layer().append(m);
  const r = m.getBoundingClientRect();
  m.style.left = Math.max(8, Math.min(x, innerWidth - r.width - 8)) + 'px';
  m.style.top = Math.max(8, Math.min(y, innerHeight - r.height - 8)) + 'px';
  return m;
}
export function menuAt(el, items) {
  const r = el.getBoundingClientRect();
  return menu(r.left, r.bottom + 6, items);
}

/** Opens a dialog; build(body, close) fills it. Returns close(). */
export function dialog({ title, wide, build, buttons, onClose }) {
  const body = h('div', { class: 'body' });
  const footer = h('footer');
  const close = () => { scrim.remove(); document.removeEventListener('keydown', key, true); if (onClose) onClose(); };
  const key = (e) => { if (e.key === 'Escape') { e.stopPropagation(); close(); } };
  const dlg = h('div', { class: 'dialog' + (wide ? ' wide' : '') },
    h('header', null, h('h2', null, title), h('button', { class: 'icon', onClick: close, title: T('Kapat', 'Close', 'Cerrar') }, '✕')), body, footer);
  const scrim = h('div', { class: 'scrim', onMousedown: (e) => { if (e.target === scrim) close(); } }, dlg);
  layer().append(scrim);
  document.addEventListener('keydown', key, true);
  build(body, close, dlg);
  for (const b of buttons || []) footer.append(h('button', { class: 'btn ' + (b.kind || ''), onClick: () => b.run(close) }, b.label));
  if (!footer.children.length) footer.remove();
  return close;
}
export function confirmBox(title, text, okLabel, run, danger) {
  dialog({ title, build: (b) => b.append(h('p', null, text)), buttons: [{ label: T('Vazgeç', 'Cancel', 'Cancelar'), run: (c) => c() }, { label: okLabel, kind: danger ? 'primary danger' : 'primary', run: (c) => { c(); run(); } }] });
}
export function openPanel(root, side) { return side; }

// ---------- form widgets ----------
export function field(label, control, hint) {
  return h('div', { class: 'field' }, h('label', null, label, hint ? h('small', null, hint) : null), control);
}
export function toggle(value, onChange) {
  const b = h('button', { class: 'switch' + (value ? ' on' : ''), role: 'switch', onClick: () => { value = !value; b.classList.toggle('on', value); onChange(value); } });
  return b;
}
export function segmented(options, value, onChange) {
  const box = h('div', { class: 'seg' });
  for (const [v, label] of options) {
    const b = h('button', { class: v === value ? 'on' : '', onClick: () => { box.querySelectorAll('button').forEach((x) => x.classList.remove('on')); b.classList.add('on'); onChange(v); } }, label);
    box.append(b);
  }
  return box;
}
export function slider(min, max, step, value, onInput, onCommit) {
  return h('input', { type: 'range', min, max, step, value, onInput: (e) => onInput(Number(e.target.value)), onChange: (e) => onCommit && onCommit(Number(e.target.value)) });
}
export function select(options, value, onChange) {
  const s = h('select', { onChange: () => onChange(s.value) }, options.map(([v, l]) => h('option', { value: v, selected: v === value }, l)));
  return s;
}
export const percent = (x) => Math.round((x || 0) * 100) + (LANG === 'es' ? '\u00a0%' : '%');
export const clamp = (x, a, b) => Math.max(a, Math.min(b, x));
export function dateText(t) { return t ? new Date(t).toLocaleDateString(LOCALE, { day: 'numeric', month: 'long', year: 'numeric' }) : ''; }
export function durText(ms) { const m = Math.round((ms || 0) / 60000); return m < 60 ? T(`${m} dk`, `${m} min`, `${m} min`) : T(`${Math.floor(m / 60)} sa ${m % 60} dk`, `${Math.floor(m / 60)} h ${m % 60} min`, `${Math.floor(m / 60)} h ${m % 60} min`); }

/** The "vurgular ve notlar" text of a book: read it here, copy it, share it or save it as a .txt file. */
export async function highlightsTextDialog(bookId) {
  const r = await call('highlightsText', bookId);
  if (!r) return;
  dialog({ title: T('Vurgu ve notlar', 'Highlights and notes', 'Resaltados y notas'), wide: true, build: (body) => body.append(
    h('pre', { style: { whiteSpace: 'pre-wrap', userSelect: 'text', font: '13px/1.55 ui-monospace, Menlo, monospace', maxHeight: '58vh', overflow: 'auto', margin: 0, padding: '4px 2px' } }, r.text)),
  buttons: [
    { label: T('Kopyala', 'Copy', 'Copiar'), run: () => { navigator.clipboard.writeText(r.text); toast(T('Kopyalandı', 'Copied', 'Copiado')); } },
    ...(state.snap.platform === 'darwin' ? [{ label: T('Paylaş', 'Share', 'Compartir'), run: () => call('shareText', r.text) }] : []),
    { label: T('.txt olarak kaydet…', 'Save as .txt…', 'Guardar como .txt…'), kind: 'primary', run: async () => { const f = await call('saveHighlightsText', bookId); if (f) toast(T('Kaydedildi', 'Saved', 'Guardado')); } },
    { label: T('Kapat', 'Close', 'Cerrar'), run: (c) => c() }] });
}
