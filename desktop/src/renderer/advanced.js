import { h, call, state, refresh, settings, setSettings, toast, dialog, confirmBox, field, toggle, segmented, slider, select, clamp, T } from './core.js';

const THEMES = [['DAY', T('Gündüz', 'Day')], ['SEPIA', T('Sepya', 'Sepia')], ['NIGHT', T('Gece', 'Night')]];
const ALIGNS = [['LEFT', T('Sol', 'Left')], ['JUSTIFY', T('İki yana', 'Justified')], ['CENTER', T('Orta', 'Medium')], ['RIGHT', T('Sağ', 'Right')]];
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
    ctx.pdf ? field(T('Sayfa', 'Page'), segmented([['cont', T('Sürekli', 'Continuous')], ['single', T('Tek sayfa', 'Single page')], ['two', T('İki sayfa', 'Two pages')]], ctx.pdf.mode(), ctx.pdf.set)) : null,
    ctx.pdf ? field(T('Sayfa değişince aynı zoom korunsun', 'Keep the zoom when the page changes'), toggle(st.pdfKeepZoom !== false, (v) => setSettings({ pdfKeepZoom: v }))) : null,
    text && field(T('Yazı boyutu', 'Font size'), h('div', { style: { display: 'flex', alignItems: 'center', gap: '6px' } },
      h('button', { class: 'btn small', onClick: () => { r.fontSize = clamp(r.fontSize - 1, 10, 40); out.textContent = r.fontSize; ctx.apply(); } }, 'A−'),
      (() => { var out = h('span', { style: { minWidth: '26px', textAlign: 'center' } }, r.fontSize); pop._out = out; return out; })(),
      h('button', { class: 'btn small', onClick: () => { r.fontSize = clamp(r.fontSize + 1, 10, 40); pop._out.textContent = r.fontSize; ctx.apply(); } }, 'A+'))),
    text && field(T('Satır aralığı', 'Line spacing'), slider(1, 2.2, 0.05, r.lineSpacing, (v) => { r.lineSpacing = v; live(); })),
    text && field(T('Yazı tipi', 'Font'), select(fontFamilies(), r.fontFamily, (v) => { r.fontFamily = v; ctx.apply(); })),
    field(T('Parlaklık', 'Brightness'), slider(0, 0.7, 0.01, st.dim || 0, (v) => setSettings({ dim: v }))),
    field(T('Göz konforu', 'Eye comfort'), segmented([['OFF', T('Kapalı', 'Off')], ['ON', T('Açık', 'On')], ['EVENING', T('Akşam', 'Evening')]], st.warmMode, (v) => setSettings({ warmMode: v }))),
    field(T('Yoğunluk', 'Strength'), slider(0, 1, 0.01, st.warmth, (v) => setSettings({ warmth: v }))),
    h('div', { style: { display: 'flex', justifyContent: 'space-between', paddingTop: '6px' } }, h('button', { class: 'btn small', onClick: ctx.close }, T('Kapat', 'Close')), h('button', { class: 'btn small primary', onClick: ctx.advanced }, T('Gelişmiş ayarlar…', 'Advanced settings…')))].filter(Boolean));
  return pop;
}

// ---------- advanced dialog ----------
export function advancedDialog(ctx) {
  const tabsDef = ctx.pdf ? [[T('Sayfa', 'Page'), pageTab], [T('Renkler', 'Colors'), colorsTab], [T('Profiller', 'Profiles'), profilesTab]] : [[T('Sayfa', 'Page'), pageTab], [T('Yazı', 'Font'), fontTab], [T('Renkler', 'Colors'), colorsTab], [T('Gezinme', 'Navigation'), navTab], [T('Metin stilleri', 'Text styles'), stylesTab], [T('Profiller', 'Profiles'), profilesTab]];
  let tab = 0;
  dialog({ title: T('Okuma ayarları', 'Reading settings'), wide: true, build: (body, close, dlg) => {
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
  }, buttons: [{ label: T('Tamam', 'OK'), kind: 'primary', run: (c) => c() }] });
}

function live(ctx) { return throttle(() => ctx.apply()); }

function pageTab(b, ctx) {
  const r = ctx.config().reader, lv = live(ctx);
  b.append(
    h('div', { class: 'sec' }, T('Sayfa çevirme', 'Page turning')),
    field(T('Efekt', 'Effect'), segmented([['SLIDE', T('Kaydır', 'Slide')], ['FADE', T('Solma', 'Fade')], ['CURL', T('Kıvrılma', 'Curl')], ['NONE', T('Yok', 'None')]], r.effect, (v) => { r.effect = v; ctx.apply(); })),
    field(T('Hız', 'Speed'), segmented([['SLOW', T('Yavaş', 'Slow')], ['NORMAL', T('Normal', 'Normal')], ['FAST', T('Hızlı', 'Fast')]], r.speed, (v) => { r.speed = v; ctx.apply(); })),
    ...(ctx.pdf ? [] : [h('div', { class: 'sec' }, T('Kenar boşlukları', 'Margins')),
      ...[['marginLeft', T('Sol', 'Left')], ['marginRight', T('Sağ', 'Right')], ['marginTop', T('Üst', 'Top')], ['marginBottom', T('Alt', 'Bottom')]].map(([k, l]) => field(l, slider(0, 120, 2, r[k], (v) => { r[k] = v; lv(); })))]));
}
function fontTab(b, ctx) {
  const r = ctx.config().reader, lv = live(ctx);
  b.append(
    h('div', { class: 'sec' }, T('Yazı', 'Font')),
    field(T('Yazı tipi', 'Font'), select(fontFamilies(), r.fontFamily, (v) => { r.fontFamily = v; ctx.apply(); })),
    field(T('Biçim', 'Style'), segmented([['REGULAR', T('Normal', 'Normal')], ['BOLD', T('Kalın', 'Bold')], ['ITALIC', T('İtalik', 'Italic')], ['BOLD_ITALIC', T('Kalın italik', 'Bold italic')]], r.fontVariant, (v) => { r.fontVariant = v; ctx.apply(); })),
    field(T(`Boyut`, `Size`), slider(10, 40, 1, r.fontSize, (v) => { r.fontSize = v; lv(); })),
    field(T('Satır aralığı', 'Line spacing'), slider(1, 2.4, 0.05, r.lineSpacing, (v) => { r.lineSpacing = v; lv(); })),
    field(T('Paragraf aralığı', 'Paragraph spacing'), slider(0, 2, 0.05, r.paragraphSpacing, (v) => { r.paragraphSpacing = v; lv(); })),
    field(T('İlk satır girintisi', 'First line indent'), slider(0, 4, 0.1, r.firstLineIndent, (v) => { r.firstLineIndent = v; lv(); })),
    field(T('Hizalama', 'Alignment'), segmented(ALIGNS, r.align, (v) => { r.align = v; ctx.apply(); })),
    field(T('Otomatik heceleme (Türkçe)', 'Automatic hyphenation'), toggle(r.hyphenation, (v) => { r.hyphenation = v; ctx.apply(); })),
    h('div', { class: 'sec' }, T('Kitabın kendi biçimi', 'The book\'s own style')),
    field(T('Kitabın stil dosyasını kullan', 'Use the book\'s style sheet'), toggle(r.useBookCss, (v) => { r.useBookCss = v; ctx.apply(); })),
    field(T('Benim ayarlarım kitabınkini ezsin', 'My settings override the book\'s'), toggle(r.userOverridesBook, (v) => { r.userOverridesBook = v; ctx.apply(); })));
}
function colorsTab(b, ctx, redraw) {
  const r = ctx.config().reader;
  const names = { DAY: T('Gündüz', 'Day'), SEPIA: T('Sepya', 'Sepia'), NIGHT: T('Gece', 'Night'), SOLID: T('Düz renk', 'Solid color'), IMAGE: T('Resim', 'Picture') };
  b.append(h('div', { class: 'sec' }, T('Tema', 'Theme')),
    field(T('Tema', 'Theme'), select(Object.entries(names), r.theme, (v) => { r.theme = v; ctx.apply(); redraw(); })));
  const p = { ...paletteOf(r, r.theme) };
  const row = (k, label) => field(label, h('input', { type: 'color', value: p[k].slice(0, 7), onInput: throttle((e) => { r.palettes[r.theme] = { ...paletteOf(r, r.theme), [k]: e.target.value.toUpperCase() }; ctx.apply(); }) }));
  b.append(h('div', { class: 'sec' }, T(`Renkler — ${names[r.theme]}`, `Colors — ${names[r.theme]}`)), row('background', T('Arka plan', 'Background')), row('text', T('Yazı', 'Font')));
  if (!ctx.pdf) b.append(row('link', T('Bağlantı', 'Link')), row('visited', T('Ziyaret edilmiş bağlantı', 'Visited link')), row('search', T('Arama vurgusu', 'Search highlight')), row('selection', T('Seçim', 'Selection')));
  b.append(field(T('Bu temanın renklerini sıfırla', 'Reset the colors of this theme'), h('button', { class: 'btn small', onClick: () => { delete r.palettes[r.theme]; ctx.apply(); redraw(); } }, T('Sıfırla', 'Reset'))));
  if (r.theme === 'IMAGE') {
    const imgs = state.snap.backgrounds;
    b.append(h('div', { class: 'sec' }, T('Arka plan resmi', 'Background picture')),
      field(T('Resim', 'Picture'), select([['', T('Yok', 'None')], ...imgs.map((x) => [x, x])], r.backgroundImage || '', (v) => { r.backgroundImage = v; ctx.apply(); })),
      field(T('Yeni resim ekle', 'Add a new picture'), h('button', { class: 'btn small', onClick: async () => { const n = await call('pickBackground'); if (n) { await refresh(); r.backgroundImage = n; ctx.apply(); redraw(); } } }, T('Seç…', 'Choose…'))));
  }
}
function navTab(b, ctx) {
  const r = ctx.config().reader, lv = live(ctx);
  b.append(
    h('div', { class: 'sec' }, T('Alt bilgi', 'Footer')),
    field(T('Durum çubuğunu göster', 'Show the status bar'), toggle(r.showNavBar, (v) => { r.showNavBar = v; ctx.apply(); })),
    field(T('Çubuk yüksekliği', 'Bar height'), slider(14, 48, 1, r.navBarHeight, (v) => { r.navBarHeight = v; lv(); })),
    field(T('Gösterge', 'Indicator'), segmented([['PAGES', T('Sayfa', 'Page')], ['PERCENT', T('Yüzde', 'Percentage')], ['CHAPTERS', T('Bölüm', 'Chapter')]], r.indicator, (v) => { r.indicator = v; ctx.apply(); })),
    field(T('Saati göster', 'Show the clock'), toggle(r.showTime, (v) => { r.showTime = v; ctx.apply(); })),
    field(T('Sayfa numarasını göster', 'Show the page number'), toggle(r.showPageNumbers, (v) => { r.showPageNumbers = v; ctx.apply(); })),
    h('div', { class: 'sec' }, T('İlerleme çizgisi', 'Progress line')),
    field(T('Göster', 'Show'), toggle(r.showProgress, (v) => { r.showProgress = v; ctx.apply(); })),
    field(T('Kalınlık', 'Thickness'), slider(1, 10, 1, r.progressHeight, (v) => { r.progressHeight = v; lv(); })),
    field(T('Renk', 'Color'), h('input', { type: 'color', value: (r.progressColor || '#A8905F').slice(0, 7), onInput: throttle((e) => { r.progressColor = e.target.value; ctx.apply(); }) })));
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
    if (!current) { form.append(h('p', { class: 'note' }, T('Soldan bir öğe seç: başlık, dipnot, alıntı, şiir… Boş bıraktığın özellik kitabın ve genel ayarların değerini kullanır. Değişiklikler kitaba anında uygulanır ve telefonla eşitlenir.', 'Choose an element on the left: heading, footnote, quote, poem… What you leave empty uses the book\'s and the general settings. Changes apply to the book at once and are synced with your phone.'))); return; }
    const t = types.find((x) => x.name === current);
    const s = (styles.map[current] = styles.map[current] || {});
    const set = (k, v) => { s[k] = v; changed(current); };
    const opt = (label, key, ctl) => field(label, ctl);
    const num = (key, min, max, step, unit, scale = 1) => h('input', { type: 'number', min, max, step, value: s[key] == null ? '' : s[key], placeholder: T('Varsayılan', 'Default'), style: { width: '110px' }, onChange: (e) => set(key, e.target.value === '' ? null : key === 'size' ? Math.round(Number(e.target.value)) : Number(e.target.value)) });
    const tri = (key, labels) => select([['', T('Varsayılan', 'Default')], ['1', labels[0]], ['0', labels[1]]], s[key] == null ? '' : s[key] ? '1' : '0', (v) => set(key, v === '' ? null : v === '1'));
    const color = (key) => h('div', { style: { display: 'flex', gap: '6px', alignItems: 'center' } }, h('input', { type: 'color', value: (s[key] || '#000000').slice(0, 7), onInput: throttle((e) => set(key, e.target.value.toUpperCase())) }), h('button', { class: 'btn small', onClick: () => { set(key, null); drawForm(); } }, T('Temizle', 'Clear')), s[key] ? h('small', null, s[key]) : h('small', { style: { color: 'var(--muted)' } }, T('Varsayılan', 'Default')));
    form.append(h('div', { style: { display: 'flex', alignItems: 'center', gap: '10px' } }, h('b', { style: { flex: 1, fontSize: '15px' } }, t.label), h('button', { class: 'btn small', onClick: () => { delete styles.map[current]; changed(current); drawForm(); } }, T('Sıfırla', 'Reset'))),
      opt(T('Yazı tipi', 'Font'), 'fontFamily', select([['', T('Varsayılan', 'Default')], ...fontFamilies()], s.fontFamily || '', (v) => set('fontFamily', v || null))),
      opt(T('Boyut (%)', 'Size (%)'), 'size', num('size', 40, 400, 5)),
      opt(T('İtalik', 'Italic'), 'italic', tri('italic', [T('İtalik', 'Italic'), T('Dik', 'Upright')])),
      opt(T('Kalın', 'Bold'), 'bold', tri('bold', [T('Kalın', 'Bold'), T('Normal', 'Normal')])),
      opt(T('Yazı rengi', 'Text color'), 'color', color('color')),
      opt(T('Arka plan', 'Background'), 'background', color('background')),
      opt(T('Hizalama', 'Alignment'), 'align', select([['', T('Varsayılan', 'Default')], ...ALIGNS], s.align || '', (v) => set('align', v || null))),
      opt(T('Dış boşluk (em)', 'Outer spacing (em)'), 'margin', num('margin', 0, 6, 0.1)),
      opt(T('İç boşluk (em)', 'Inner spacing (em)'), 'padding', num('padding', 0, 6, 0.1)),
      opt(T('Satır aralığı', 'Line spacing'), 'lineSpacing', num('lineSpacing', 0.8, 3, 0.05)));
  };
  drawList(); drawForm();
  b.append(h('div', { class: 'sec' }, T('Metin stilleri', 'Text styles')), h('div', { style: { display: 'flex', gap: '18px', alignItems: 'flex-start' } }, list, form));
}

// ---------- profiles ----------
function profilesTab(b, ctx, redraw) {
  const profiles = state.snap.profiles;
  const input = h('input', { type: 'text', placeholder: T('Profil adı', 'Profile name'), style: { padding: '7px 10px', border: '1px solid var(--line)', borderRadius: '8px', background: 'var(--surface)' } });
  b.append(h('div', { class: 'sec' }, T('Kayıtlı görünümler', 'Saved looks')),
    h('p', { class: 'note' }, T('Tema, yazı ve metin stili ayarlarının tamamını bir profil olarak kaydet; sonra tek tıkla uygula.', 'Save the whole theme, font and text style setup as a profile, then apply it with one click.')),
    field(T('Şu anki ayarları kaydet', 'Save the current settings'), h('div', { style: { display: 'flex', gap: '8px' } }, input, h('button', { class: 'btn small primary', onClick: async () => { if (!input.value.trim()) return; await call('addProfile', input.value.trim(), JSON.parse(JSON.stringify(ctx.config()))); await refresh(); redraw(); } }, T('Kaydet', 'Save')))));
  if (!profiles.length) b.append(h('p', { class: 'note' }, T('Henüz profil yok.', 'No profiles yet.')));
  else b.append(h('div', { class: 'listbox' }, profiles.map((p) => h('div', null, h('div', { class: 'grow' }, p.name), h('button', { class: 'btn small', onClick: () => { const c = typeof p.config === 'string' ? JSON.parse(p.config) : p.config; Object.assign(ctx.config().reader, c.reader); ctx.config().styles = c.styles || { map: {} }; ctx.apply(); toast(T(`“${p.name}” uygulandı`, `“${p.name}” applied`)); redraw(); } }, T('Uygula', 'Apply')), h('button', { class: 'btn small danger', onClick: async () => { await call('removeProfile', p.id); await refresh(); redraw(); } }, T('Sil', 'Delete'))))));
}

// ---------- fonts and backgrounds ----------
export function fontsDialog() {
  dialog({ title: T('Yazı tipleri ve arka planlar', 'Fonts and backgrounds'), build: (body) => {
    const draw = () => {
      const s = state.snap;
      const bundled = ['Literata', 'Lora', 'Merriweather', 'Source Sans', 'Atkinson Hyperlegible'];
      const mine = s.families.filter((f) => !bundled.includes(f) && !['serif', 'sans-serif', 'monospace', 'Georgia', 'Times New Roman', 'Helvetica', 'Arial', 'Courier'].includes(f) && s.families.indexOf(f) >= bundled.length + 0);
      body.replaceChildren(
        h('div', { class: 'sec' }, T('Kendi yazı tiplerin', 'Your own fonts')),
        h('p', { class: 'note' }, T('.ttf veya .otf dosyaları ekleyebilirsin. “Kalın” ve “İtalik” sözcükleri geçen dosyalar aynı ailenin biçimleri sayılır.', 'You can add .ttf or .otf files. Files with “Bold” and “Italic” in their names count as styles of the same family.')),
        field(T('Yazı tipi ekle', 'Add a font'), h('button', { class: 'btn small', onClick: async () => { const n = await call('pickFont'); if (n) { toast(T(`${n} yazı tipi eklendi`, `${n} ${n === 1 ? 'font' : 'fonts'} added`)); await refresh(); draw(); } } }, T('Dosya seç…', 'Choose a file…'))),
        h('div', { class: 'listbox' }, (s.userFamilies || mine).map((f) => h('div', null, h('div', { class: 'grow' }, f), h('button', { class: 'btn small danger', onClick: async () => { await call('removeFamily', f); await refresh(); draw(); } }, T('Kaldır', 'Remove'))))),
        h('div', { class: 'sec' }, T('Arka plan resimleri', 'Background pictures')),
        field(T('Resim ekle', 'Add a picture'), h('button', { class: 'btn small', onClick: async () => { const n = await call('pickBackground'); if (n) { await refresh(); draw(); } } }, T('Seç…', 'Choose…'))),
        h('p', { class: 'note' }, s.backgrounds.length ? s.backgrounds.join(', ') : T('Henüz resim yok. Okuma ayarlarında Renkler → Tema: Resim ile kullanılır.', 'No pictures yet. Use them in the reading settings with Colors → Theme: Picture.')));
    };
    draw();
  }, buttons: [{ label: T('Tamam', 'OK'), kind: 'primary', run: (c) => c() }] });
}
