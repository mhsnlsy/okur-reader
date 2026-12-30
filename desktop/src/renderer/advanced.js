import { h, call, state, refresh, settings, setSettings, toast, dialog, confirmBox, field, toggle, segmented, slider, select, clamp } from './core.js';

const THEMES = [['DAY', 'Gündüz'], ['SEPIA', 'Sepya'], ['NIGHT', 'Gece']];
const ALIGNS = [['LEFT', 'Sol'], ['JUSTIFY', 'İki yana'], ['CENTER', 'Orta'], ['RIGHT', 'Sağ']];
const throttle = (fn, ms = 110) => { let t = 0, last = 0; return (...a) => { clearTimeout(t); const d = Date.now() - last; if (d >= ms) { last = Date.now(); fn(...a); } else t = setTimeout(() => { last = Date.now(); fn(...a); }, ms - d); }; };
const paletteOf = (r, t) => (r.palettes && r.palettes[t]) || state.snap.meta.PALETTES[t === 'SEPIA' || t === 'NIGHT' ? t : 'DAY'];

function swatches(ctx) {
  const box = h('div', { class: 'swatches' });
  const draw = () => {
    const r = ctx.config().reader;
    box.replaceChildren(...THEMES.map(([t, l]) => { const p = paletteOf(r, t); return h('div', { class: 'swatch' + (r.theme === t ? ' on' : ''), style: { background: p.background, color: p.text }, onClick: () => { r.theme = t; ctx.apply(); draw(); } }, h('div', null, 'Aa', h('small', null, l))); }));
  };
  draw();
  return box;
}
function fontFamilies() { return state.snap.families.map((f) => [f, f]); }

/** Small popover with the settings people change while reading. */
export function quickPanel(ctx) {
  const r = ctx.config().reader, st = settings();
  const live = throttle(() => ctx.apply());
  const pop = h('div', { class: 'pop right' });
  // a PDF has fixed pages: how they are shown instead of how the text looks
  const text = !ctx.pdf;
  pop.append(...[
    swatches(ctx),
    ctx.pdf ? field('Sayfa', segmented([['cont', 'Sürekli'], ['single', 'Tek sayfa'], ['two', 'İki sayfa']], ctx.pdf.mode(), ctx.pdf.set)) : null,
    ctx.pdf ? field('Sayfa değişince aynı zoom korunsun', toggle(st.pdfKeepZoom !== false, (v) => setSettings({ pdfKeepZoom: v }))) : null,
    text && field('Yazı boyutu', h('div', { style: { display: 'flex', alignItems: 'center', gap: '6px' } },
      h('button', { class: 'btn small', onClick: () => { r.fontSize = clamp(r.fontSize - 1, 10, 40); out.textContent = r.fontSize; ctx.apply(); } }, 'A−'),
      (() => { var out = h('span', { style: { minWidth: '26px', textAlign: 'center' } }, r.fontSize); pop._out = out; return out; })(),
      h('button', { class: 'btn small', onClick: () => { r.fontSize = clamp(r.fontSize + 1, 10, 40); pop._out.textContent = r.fontSize; ctx.apply(); } }, 'A+'))),
    text && field('Satır aralığı', slider(1, 2.2, 0.05, r.lineSpacing, (v) => { r.lineSpacing = v; live(); })),
    text && field('Yazı tipi', select(fontFamilies(), r.fontFamily, (v) => { r.fontFamily = v; ctx.apply(); })),
    field('Parlaklık', slider(0, 0.7, 0.01, st.dim || 0, (v) => setSettings({ dim: v }))),
    field('Göz konforu', segmented([['OFF', 'Kapalı'], ['ON', 'Açık'], ['EVENING', 'Akşam']], st.warmMode, (v) => setSettings({ warmMode: v }))),
    field('Yoğunluk', slider(0, 1, 0.01, st.warmth, (v) => setSettings({ warmth: v }))),
    h('div', { style: { display: 'flex', justifyContent: 'space-between', paddingTop: '6px' } }, h('button', { class: 'btn small', onClick: ctx.close }, 'Kapat'), h('button', { class: 'btn small primary', onClick: ctx.advanced }, 'Gelişmiş ayarlar…'))].filter(Boolean));
  return pop;
}

// ---------- advanced dialog ----------
export function advancedDialog(ctx) {
  const tabsDef = ctx.pdf ? [['Sayfa', pageTab], ['Renkler', colorsTab], ['Profiller', profilesTab]] : [['Sayfa', pageTab], ['Yazı', fontTab], ['Renkler', colorsTab], ['Gezinme', navTab], ['Metin stilleri', stylesTab], ['Profiller', profilesTab]];
  let tab = 0;
  dialog({ title: 'Okuma ayarları', wide: true, build: (body, close, dlg) => {
    const tabs = h('div', { class: 'tabs' });
    const content = h('div', { style: { overflow: 'auto', flex: 1 } });
    body.style.padding = '0'; body.style.display = 'flex'; body.style.flexDirection = 'column'; body.style.height = '70vh';
    body.append(tabs, content);
    const draw = () => {
      tabs.replaceChildren(...tabsDef.map(([n], i) => h('button', { class: i === tab ? 'on' : '', onClick: () => { tab = i; draw(); } }, n)));
      const inner = h('div', { style: { padding: '8px 20px 18px' } });
      content.replaceChildren(inner);
      tabsDef[tab][1](inner, ctx, draw);
    };
    draw();
  }, buttons: [{ label: 'Tamam', kind: 'primary', run: (c) => c() }] });
}

function live(ctx) { return throttle(() => ctx.apply()); }

function pageTab(b, ctx) {
  const r = ctx.config().reader, lv = live(ctx);
  b.append(
    h('div', { class: 'sec' }, 'Sayfa çevirme'),
    field('Efekt', segmented([['SLIDE', 'Kaydır'], ['FADE', 'Solma'], ['CURL', 'Kıvrılma'], ['NONE', 'Yok']], r.effect, (v) => { r.effect = v; ctx.apply(); })),
    field('Hız', segmented([['SLOW', 'Yavaş'], ['NORMAL', 'Normal'], ['FAST', 'Hızlı']], r.speed, (v) => { r.speed = v; ctx.apply(); })),
    ctx.pdf ? null : [h('div', { class: 'sec' }, 'Kenar boşlukları'),
      ...[['marginLeft', 'Sol'], ['marginRight', 'Sağ'], ['marginTop', 'Üst'], ['marginBottom', 'Alt']].map(([k, l]) => field(l, slider(0, 120, 2, r[k], (v) => { r[k] = v; lv(); })))]);
}
function fontTab(b, ctx) {
  const r = ctx.config().reader, lv = live(ctx);
  b.append(
    h('div', { class: 'sec' }, 'Yazı'),
    field('Yazı tipi', select(fontFamilies(), r.fontFamily, (v) => { r.fontFamily = v; ctx.apply(); })),
    field('Biçim', segmented([['REGULAR', 'Normal'], ['BOLD', 'Kalın'], ['ITALIC', 'İtalik'], ['BOLD_ITALIC', 'Kalın italik']], r.fontVariant, (v) => { r.fontVariant = v; ctx.apply(); })),
    field(`Boyut`, slider(10, 40, 1, r.fontSize, (v) => { r.fontSize = v; lv(); })),
    field('Satır aralığı', slider(1, 2.4, 0.05, r.lineSpacing, (v) => { r.lineSpacing = v; lv(); })),
    field('Paragraf aralığı', slider(0, 2, 0.05, r.paragraphSpacing, (v) => { r.paragraphSpacing = v; lv(); })),
    field('İlk satır girintisi', slider(0, 4, 0.1, r.firstLineIndent, (v) => { r.firstLineIndent = v; lv(); })),
    field('Hizalama', segmented(ALIGNS, r.align, (v) => { r.align = v; ctx.apply(); })),
    field('Otomatik heceleme (Türkçe)', toggle(r.hyphenation, (v) => { r.hyphenation = v; ctx.apply(); })),
    h('div', { class: 'sec' }, 'Kitabın kendi biçimi'),
    field('Kitabın stil dosyasını kullan', toggle(r.useBookCss, (v) => { r.useBookCss = v; ctx.apply(); })),
    field('Benim ayarlarım kitabınkini ezsin', toggle(r.userOverridesBook, (v) => { r.userOverridesBook = v; ctx.apply(); })));
}
function colorsTab(b, ctx, redraw) {
  const r = ctx.config().reader;
  const names = { DAY: 'Gündüz', SEPIA: 'Sepya', NIGHT: 'Gece', SOLID: 'Düz renk', IMAGE: 'Resim' };
  b.append(h('div', { class: 'sec' }, 'Tema'),
    field('Tema', select(Object.entries(names), r.theme, (v) => { r.theme = v; ctx.apply(); redraw(); })));
  const p = { ...paletteOf(r, r.theme) };
  const row = (k, label) => field(label, h('input', { type: 'color', value: p[k].slice(0, 7), onInput: throttle((e) => { r.palettes[r.theme] = { ...paletteOf(r, r.theme), [k]: e.target.value.toUpperCase() }; ctx.apply(); }) }));
  b.append(h('div', { class: 'sec' }, `Renkler — ${names[r.theme]}`), row('background', 'Arka plan'), row('text', 'Yazı'));
  if (!ctx.pdf) b.append(row('link', 'Bağlantı'), row('visited', 'Ziyaret edilmiş bağlantı'), row('search', 'Arama vurgusu'), row('selection', 'Seçim'));
  b.append(field('Bu temanın renklerini sıfırla', h('button', { class: 'btn small', onClick: () => { delete r.palettes[r.theme]; ctx.apply(); redraw(); } }, 'Sıfırla')));
  if (r.theme === 'IMAGE') {
    const imgs = state.snap.backgrounds;
    b.append(h('div', { class: 'sec' }, 'Arka plan resmi'),
      field('Resim', select([['', 'Yok'], ...imgs.map((x) => [x, x])], r.backgroundImage || '', (v) => { r.backgroundImage = v; ctx.apply(); })),
      field('Yeni resim ekle', h('button', { class: 'btn small', onClick: async () => { const n = await call('pickBackground'); if (n) { await refresh(); r.backgroundImage = n; ctx.apply(); redraw(); } } }, 'Seç…')));
  }
}
function navTab(b, ctx) {
  const r = ctx.config().reader, lv = live(ctx);
  b.append(
    h('div', { class: 'sec' }, 'Alt bilgi'),
    field('Durum çubuğunu göster', toggle(r.showNavBar, (v) => { r.showNavBar = v; ctx.apply(); })),
    field('Çubuk yüksekliği', slider(14, 48, 1, r.navBarHeight, (v) => { r.navBarHeight = v; lv(); })),
    field('Gösterge', segmented([['PAGES', 'Sayfa'], ['PERCENT', 'Yüzde'], ['CHAPTERS', 'Bölüm']], r.indicator, (v) => { r.indicator = v; ctx.apply(); })),
    field('Saati göster', toggle(r.showTime, (v) => { r.showTime = v; ctx.apply(); })),
    field('Sayfa numarasını göster', toggle(r.showPageNumbers, (v) => { r.showPageNumbers = v; ctx.apply(); })),
    h('div', { class: 'sec' }, 'İlerleme çizgisi'),
    field('Göster', toggle(r.showProgress, (v) => { r.showProgress = v; ctx.apply(); })),
    field('Kalınlık', slider(1, 10, 1, r.progressHeight, (v) => { r.progressHeight = v; lv(); })),
    field('Renk', h('input', { type: 'color', value: (r.progressColor || '#A8905F').slice(0, 7), onInput: throttle((e) => { r.progressColor = e.target.value; ctx.apply(); }) })));
}

// ---------- text styles: 34 element types, 10 properties each ----------
function stylesTab(b, ctx) {
  const types = state.snap.meta.STYLE_TYPES;
  const styles = ctx.config().styles;
  styles.map = styles.map || {};
  let current = null;
  const list = h('div', { class: 'listbox', style: { maxHeight: '48vh', overflow: 'auto', width: '230px', flex: 'none' } });
  const form = h('div', { style: { flex: 1, minWidth: 0 } });
  const lv = live(ctx);
  const changed = (type) => { const s = styles.map[type]; if (!s || Object.values(s).every((v) => v === null || v === undefined)) delete styles.map[type]; lv(); drawList(); };
  const drawList = () => list.replaceChildren(...types.map((t) => h('div', { class: current === t.name ? 'on' : '', onClick: () => { current = t.name; drawList(); drawForm(); } }, h('div', { class: 'grow' }, t.label), styles.map[t.name] ? h('span', { style: { color: 'var(--accent)' } }, '●') : null)));
  const drawForm = () => {
    form.replaceChildren();
    if (!current) { form.append(h('p', { class: 'note' }, 'Soldan bir öğe seç: başlık, dipnot, alıntı, şiir… Boş bıraktığın özellik kitabın ve genel ayarların değerini kullanır. Değişiklikler kitaba anında uygulanır ve telefonla eşitlenir.')); return; }
    const t = types.find((x) => x.name === current);
    const s = (styles.map[current] = styles.map[current] || {});
    const set = (k, v) => { s[k] = v; changed(current); };
    const opt = (label, key, ctl) => field(label, ctl);
    const num = (key, min, max, step, unit, scale = 1) => h('input', { type: 'number', min, max, step, value: s[key] == null ? '' : s[key], placeholder: 'Varsayılan', style: { width: '110px' }, onChange: (e) => set(key, e.target.value === '' ? null : key === 'size' ? Math.round(Number(e.target.value)) : Number(e.target.value)) });
    const tri = (key, labels) => select([['', 'Varsayılan'], ['1', labels[0]], ['0', labels[1]]], s[key] == null ? '' : s[key] ? '1' : '0', (v) => set(key, v === '' ? null : v === '1'));
    const color = (key) => h('div', { style: { display: 'flex', gap: '6px', alignItems: 'center' } }, h('input', { type: 'color', value: (s[key] || '#000000').slice(0, 7), onInput: throttle((e) => set(key, e.target.value.toUpperCase())) }), h('button', { class: 'btn small', onClick: () => { set(key, null); drawForm(); } }, 'Temizle'), s[key] ? h('small', null, s[key]) : h('small', { style: { color: 'var(--muted)' } }, 'Varsayılan'));
    form.append(h('div', { style: { display: 'flex', alignItems: 'center', gap: '10px' } }, h('b', { style: { flex: 1, fontSize: '15px' } }, t.label), h('button', { class: 'btn small', onClick: () => { delete styles.map[current]; changed(current); drawForm(); } }, 'Sıfırla')),
      opt('Yazı tipi', 'fontFamily', select([['', 'Varsayılan'], ...fontFamilies()], s.fontFamily || '', (v) => set('fontFamily', v || null))),
      opt('Boyut (%)', 'size', num('size', 40, 400, 5)),
      opt('İtalik', 'italic', tri('italic', ['İtalik', 'Dik'])),
      opt('Kalın', 'bold', tri('bold', ['Kalın', 'Normal'])),
      opt('Yazı rengi', 'color', color('color')),
      opt('Arka plan', 'background', color('background')),
      opt('Hizalama', 'align', select([['', 'Varsayılan'], ...ALIGNS], s.align || '', (v) => set('align', v || null))),
      opt('Dış boşluk (em)', 'margin', num('margin', 0, 6, 0.1)),
      opt('İç boşluk (em)', 'padding', num('padding', 0, 6, 0.1)),
      opt('Satır aralığı', 'lineSpacing', num('lineSpacing', 0.8, 3, 0.05)));
  };
  drawList(); drawForm();
  b.append(h('div', { class: 'sec' }, 'Metin stilleri'), h('div', { style: { display: 'flex', gap: '18px', alignItems: 'flex-start' } }, list, form));
}

// ---------- profiles ----------
function profilesTab(b, ctx, redraw) {
  const profiles = state.snap.profiles;
  const input = h('input', { type: 'text', placeholder: 'Profil adı', style: { padding: '7px 10px', border: '1px solid var(--line)', borderRadius: '8px', background: 'var(--surface)' } });
  b.append(h('div', { class: 'sec' }, 'Kayıtlı görünümler'),
    h('p', { class: 'note' }, 'Tema, yazı ve metin stili ayarlarının tamamını bir profil olarak kaydet; sonra tek tıkla uygula.'),
    field('Şu anki ayarları kaydet', h('div', { style: { display: 'flex', gap: '8px' } }, input, h('button', { class: 'btn small primary', onClick: async () => { if (!input.value.trim()) return; await call('addProfile', input.value.trim(), JSON.parse(JSON.stringify(ctx.config()))); await refresh(); redraw(); } }, 'Kaydet'))));
  if (!profiles.length) b.append(h('p', { class: 'note' }, 'Henüz profil yok.'));
  else b.append(h('div', { class: 'listbox' }, profiles.map((p) => h('div', null, h('div', { class: 'grow' }, p.name), h('button', { class: 'btn small', onClick: () => { const c = typeof p.config === 'string' ? JSON.parse(p.config) : p.config; Object.assign(ctx.config().reader, c.reader); ctx.config().styles = c.styles || { map: {} }; ctx.apply(); toast(`“${p.name}” uygulandı`); redraw(); } }, 'Uygula'), h('button', { class: 'btn small danger', onClick: async () => { await call('removeProfile', p.id); await refresh(); redraw(); } }, 'Sil')))));
}

// ---------- fonts and backgrounds ----------
export function fontsDialog() {
  dialog({ title: 'Yazı tipleri ve arka planlar', build: (body) => {
    const draw = () => {
      const s = state.snap;
      const bundled = ['Literata', 'Lora', 'Merriweather', 'Source Sans', 'Atkinson Hyperlegible'];
      const mine = s.families.filter((f) => !bundled.includes(f) && !['serif', 'sans-serif', 'monospace', 'Georgia', 'Times New Roman', 'Helvetica', 'Arial', 'Courier'].includes(f) && s.families.indexOf(f) >= bundled.length + 0);
      body.replaceChildren(
        h('div', { class: 'sec' }, 'Kendi yazı tiplerin'),
        h('p', { class: 'note' }, '.ttf veya .otf dosyaları ekleyebilirsin. “Kalın” ve “İtalik” sözcükleri geçen dosyalar aynı ailenin biçimleri sayılır.'),
        field('Yazı tipi ekle', h('button', { class: 'btn small', onClick: async () => { const n = await call('pickFont'); if (n) { toast(`${n} yazı tipi eklendi`); await refresh(); draw(); } } }, 'Dosya seç…')),
        h('div', { class: 'listbox' }, (s.userFamilies || mine).map((f) => h('div', null, h('div', { class: 'grow' }, f), h('button', { class: 'btn small danger', onClick: async () => { await call('removeFamily', f); await refresh(); draw(); } }, 'Kaldır')))),
        h('div', { class: 'sec' }, 'Arka plan resimleri'),
        field('Resim ekle', h('button', { class: 'btn small', onClick: async () => { const n = await call('pickBackground'); if (n) { await refresh(); draw(); } } }, 'Seç…')),
        h('p', { class: 'note' }, s.backgrounds.length ? s.backgrounds.join(', ') : 'Henüz resim yok. Okuma ayarlarında Renkler → Tema: Resim ile kullanılır.'));
    };
    draw();
  }, buttons: [{ label: 'Tamam', kind: 'primary', run: (c) => c() }] });
}
