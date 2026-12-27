'use strict';
// Port of Css.kt: the style sheet that turns reader settings and text styles into CSS.
const { ALIGN_CSS, FONT_VARIANT, TOKEN, palette, isEmptyStyle } = require('./settings');

const systemFamilies = ['serif', 'sans-serif', 'monospace', 'sans-serif-condensed', 'sans-serif-light', 'serif-monospace', 'casual', 'cursive'];
function family(name) { return systemFamilies.includes(name) ? name : `"${name.replace(/"/g, '')}", serif`; }

/** fonts: [{name, files: {"false,false": url, ...}}] keys are "bold,italic". */
function fontFaces(fonts) {
  let out = '';
  for (const f of fonts) for (const [k, url] of Object.entries(f.files || {})) {
    const [bold, italic] = k.split(',').map((x) => x === 'true');
    out += `@font-face{font-family:"${f.name.replace(/"/g, '')}";src:url("${url}");`;
    out += `font-weight:${bold ? 700 : 400};font-style:${italic ? 'italic' : 'normal'};}\n`;
  }
  return out;
}

function safeColor(c, fallback = '#000000') { return /^#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?$/.test(c) ? c : fallback; }

/** Kotlin prints floats like 1.45 or 2.0; JS prints 2. */
function f(n) { return Number.isInteger(n) ? n.toFixed(1) : String(n); }

const ORDER = [
  'XHTML_P', 'REGULAR', 'STANZA', 'VERSE', 'EPIGRAPH', 'CITE',
  'ANNOTATION', 'FOOTNOTE', 'DEFINITION', 'DEFINITION_DESC', 'AUTHOR', 'DATE',
  'H1', 'H2', 'H3', 'H4', 'H5', 'H6',
  'TITLE', 'SECTION_TITLE', 'SUBTITLE', 'POEM_TITLE', 'PRE', 'CODE',
  'ITALIC', 'EMPHASIS', 'BOLD', 'STRONG', 'STRIKE', 'SUP', 'SUB',
  'LINK_INTERNAL', 'LINK_EXTERNAL', 'IMAGE',
];

function textStyles(styles) {
  let out = '';
  for (const t of ORDER) {
    const st = (styles.map || {})[t];
    if (isEmptyStyle(st)) continue;
    let d = '';
    const has = (v) => v !== null && v !== undefined;
    if (has(st.fontFamily)) d += `font-family:${family(st.fontFamily)} !important;`;
    if (has(st.size)) d += `font-size:${st.size / 100}em !important;`;
    if (has(st.italic)) d += `font-style:${st.italic ? 'italic' : 'normal'} !important;`;
    if (has(st.bold)) d += `font-weight:${st.bold ? '700' : '400'} !important;`;
    if (has(st.color)) d += `color:${safeColor(st.color)} !important;`;
    if (has(st.background)) d += `background-color:${safeColor(st.background, '#00000000')} !important;`;
    if (has(st.align)) {
      d += `text-align:${ALIGN_CSS[st.align]} !important;`;
      if (st.align !== 'LEFT' && st.align !== 'JUSTIFY') d += 'text-indent:0 !important;';
    }
    if (has(st.margin)) d += `margin:${f(st.margin)}em !important;`;
    if (has(st.padding)) d += `padding:${f(st.padding)}em !important;`;
    if (has(st.lineSpacing)) d += `line-height:${f(st.lineSpacing)} !important;`;
    const sel = `html body #mr-view #mr-flow [data-mr~="${TOKEN[t]}"]`;
    out += `${sel}{${d}}\n`;
    if (t === 'IMAGE' && has(st.align)) {
      const [l, r] = st.align === 'LEFT' || st.align === 'JUSTIFY' ? ['0', 'auto'] : st.align === 'CENTER' ? ['auto', 'auto'] : ['auto', '0'];
      out += `${sel}{display:block !important;margin-left:${l} !important;margin-right:${r} !important;}\n`;
    }
  }
  return out;
}

/** Theme, typography and margins. backgroundUrl is used with the IMAGE theme. */
function user(s, styles, backgroundUrl) {
  const p = palette(s);
  const bg = safeColor(p.background, '#FFFFFF');
  const fg = safeColor(p.text);
  const force = s.userOverridesBook || !s.useBookCss;
  const i = force ? ' !important' : '';
  const root = force ? '#mr-view #mr-flow' : 'html';
  const any = force ? '#mr-view #mr-flow ' : ':where(#mr-flow) ';
  const day = require('./settings').PALETTES.DAY;
  const recolor = s.theme !== 'DAY' || JSON.stringify(Object.entries(p).sort()) !== JSON.stringify(Object.entries(day).sort());
  const align = ALIGN_CSS[s.align];
  const [weight, fstyle] = FONT_VARIANT[s.fontVariant];
  let o = '';
  o += `:root{--mr-mt:${s.marginTop}px;--mr-mb:${s.marginBottom}px;--mr-ml:${s.marginLeft}px;--mr-mr:${s.marginRight}px;}\n`;
  const image = s.theme === 'IMAGE' && backgroundUrl ? `background-image:url("${backgroundUrl}") !important;background-size:cover !important;background-position:center !important;` : '';
  o += `html{background-color:${bg} !important;${image}}\n`;
  o += `body{background:transparent !important;color:${fg} !important;}\n`;

  o += `${root}{font-family:${family(s.fontFamily)}${i};font-size:${s.fontSize}px${i};line-height:${f(s.lineSpacing)}${i};`;
  o += `font-weight:${weight}${i};font-style:${fstyle}${i};text-align:${align}${i};color:${fg} !important;`;
  o += s.hyphenation ? `-webkit-hyphens:auto${i};hyphens:auto${i};` : '-webkit-hyphens:manual !important;hyphens:manual !important;';
  o += '}\n';
  if (force) {
    o += `${any}:where(p,div,span,li,blockquote,dd,dt,td,th,section,article){font-family:inherit !important;line-height:inherit !important;}\n`;
    o += `${any}:where(p,div,li,blockquote,dd,dt,td,th){font-size:1em !important;}\n`;
    if (!s.hyphenation) o += `${any}*{-webkit-hyphens:manual !important;hyphens:manual !important;}\n`;
  }
  o += `${any}:where(p){margin-top:0${i};margin-bottom:${f(s.paragraphSpacing)}em${i};text-indent:0;}\n`;
  o += `${any}[data-mr~="regular"]{text-indent:${f(s.firstLineIndent)}em${i};text-align:${align}${i};}\n`;
  o += `${any}:where(li,dd){text-align:${align}${i};}\n`;

  if (recolor) {
    o += '#mr-view #mr-flow *{color:inherit !important;border-color:currentColor !important;}\n';
    if (s.theme !== 'DAY') o += '#mr-view #mr-flow *{background-color:transparent !important;}\n';
  }
  o += `#mr-view #mr-flow a[data-mr~="link-internal"],#mr-view #mr-flow a[data-mr~="link-external"]{color:${safeColor(p.link)} !important;}\n`;
  o += `#mr-view #mr-flow a[data-mr-visited]{color:${safeColor(p.visited)} !important;}\n`;
  o += `::selection{background-color:${safeColor(p.selection)};}\n`;
  o += `#mr-view #mr-flow mr-h.mr-search{background-color:${safeColor(p.search)} !important;}\n`;
  o += textStyles(styles);
  return o;
}

module.exports = { systemFamilies, family, fontFaces, user, textStyles };
