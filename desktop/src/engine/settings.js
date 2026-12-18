'use strict';
// Port of Settings.kt. The JSON written here is read by the Android app and vice versa:
// enums are their upper case names, maps are keyed by those names.

const ALIGN_CSS = { LEFT: 'left', CENTER: 'center', RIGHT: 'right', JUSTIFY: 'justify' };
const FONT_VARIANT = { REGULAR: [400, 'normal'], BOLD: [700, 'normal'], ITALIC: [400, 'italic'], BOLD_ITALIC: [700, 'italic'] };
const SPEED_MS = { SLOW: 600, NORMAL: 320, FAST: 160 };

const PALETTES = {
  DAY: { background: '#FFFFFF', text: '#1C1B1F', link: '#1A5FB4', visited: '#7B3FA0', search: '#FFE066', selection: '#B3D4FF' },
  SEPIA: { background: '#F5ECD9', text: '#4A3B2A', link: '#8A4B12', visited: '#7A4A63', search: '#F2C94C', selection: '#E3C9A0' },
  NIGHT: { background: '#121316', text: '#C9C7C2', link: '#7FB4FF', visited: '#C39BE0', search: '#7A6200', selection: '#2F4F7A' },
};
function defaultPalette(theme) { return PALETTES[theme === 'SEPIA' || theme === 'NIGHT' ? theme : 'DAY']; }

const STYLE_TYPES = [
  ['EPIGRAPH', 'Epigraph'], ['AUTHOR', 'Author'], ['POEM_TITLE', 'Poem Title'], ['STANZA', 'Stanza'], ['VERSE', 'Verse'], ['CITE', 'Cite'],
  ['LINK_INTERNAL', 'Internal Hyperlink'], ['LINK_EXTERNAL', 'External Hyperlink'], ['FOOTNOTE', 'Footnote'],
  ['ITALIC', 'Italic'], ['EMPHASIS', 'Emphasis'], ['BOLD', 'Bold'], ['STRONG', 'Strong'], ['DEFINITION', 'Definition'],
  ['DEFINITION_DESC', 'Definition Description'], ['PRE', 'Preformatted text'], ['CODE', 'Code'], ['STRIKE', 'StrikeThrough'],
  ['SUP', 'Superscript'], ['SUB', 'Subscript'], ['IMAGE', 'Image'], ['DATE', 'Date'], ['REGULAR', 'Regular Paragraph'],
  ['XHTML_P', 'xhtml-tag-p'], ['TITLE', 'Title'], ['SECTION_TITLE', 'Section Title'], ['SUBTITLE', 'Subtitle'],
  ['H1', 'Header 1'], ['H2', 'Header 2'], ['H3', 'Header 3'], ['H4', 'Header 4'], ['H5', 'Header 5'], ['H6', 'Header 6'],
  ['ANNOTATION', 'Annotation'],
].map(([name, label]) => ({ name, label, token: name.toLowerCase().replace(/_/g, '-') }));
const TOKEN = Object.fromEntries(STYLE_TYPES.map((t) => [t.name, t.token]));

function defaultReader() {
  return {
    effect: 'SLIDE', speed: 'NORMAL', scrollType: 'BOTH', keepScreenOn: false, volumeKeys: false,
    marginLeft: 24, marginRight: 24, marginTop: 20, marginBottom: 16,
    fontFamily: 'Literata', fontVariant: 'REGULAR', fontSize: 19, lineSpacing: 1.45, paragraphSpacing: 0.35, firstLineIndent: 1.4,
    align: 'JUSTIFY', hyphenation: true,
    useBookCss: true, userOverridesBook: true,
    theme: 'DAY', palettes: {}, backgroundImage: '',
    showNavBar: true, navBarHeight: 22, showProgress: true, progressHeight: 2, progressColor: '#A8905F', navTextColor: '',
    indicator: 'PAGES', chapterMarks: true, showTime: true, showBattery: true, showPageNumbers: true, orientation: 'AUTO',
  };
}
function defaultConfig() { return { reader: defaultReader(), styles: { map: {} } }; }
function palette(reader) { return (reader.palettes && reader.palettes[reader.theme]) || defaultPalette(reader.theme); }

/** Fills what is missing, like Kotlin's default values do. */
function normalize(cfg) {
  const d = defaultConfig();
  const reader = Object.assign(d.reader, (cfg && cfg.reader) || {});
  reader.palettes = Object.assign({}, reader.palettes || {});
  const styles = { map: Object.assign({}, (cfg && cfg.styles && cfg.styles.map) || {}) };
  return { reader, styles };
}
/** 1.0 stored its defaults verbatim; move untouched ones to the slimmer 1.1 look. */
function upgraded(c) {
  const r = c.reader;
  if (r.navBarHeight === 34) r.navBarHeight = 22;
  if (r.progressHeight === 3) r.progressHeight = 2;
  if (r.progressColor === '#6750A4') r.progressColor = '#A8905F';
  return c;
}
function parseConfig(json) {
  if (!json || !String(json).trim()) return null;
  try { return upgraded(normalize(JSON.parse(json))); } catch (e) { return null; }
}
function isEmptyStyle(s) { return !s || Object.values(s).every((v) => v === null || v === undefined); }
function withStyle(styles, type, style) {
  const map = Object.assign({}, styles.map);
  if (isEmptyStyle(style)) delete map[type]; else map[type] = style;
  return { map };
}

module.exports = {
  ALIGN_CSS, FONT_VARIANT, SPEED_MS, PALETTES, defaultPalette, STYLE_TYPES, TOKEN,
  defaultReader, defaultConfig, palette, normalize, parseConfig, isEmptyStyle, withStyle,
};
