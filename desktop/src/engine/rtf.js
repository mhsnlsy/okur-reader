'use strict';
// Rich Text Format (.rtf): own tokenizer that produces headings, paragraphs, character formatting, lists (as written),
// tables, hyperlinks and embedded PNG/JPEG pictures. Port of RtfBook.kt.
const { T } = require('./lang');
const fs = require('fs');
const { assemble, esc, emptyMeta, readLimited, runsHtml, fmtKey } = require('./synth');
const { BadBookError, mimeOf } = require('./paths');

const SKIP = new Set(['colortbl', 'listtable', 'listoverridetable', 'rsidtbl', 'generator', 'themedata', 'colorschememapping', 'datastore',
  'latentstyles', 'xmlnstbl', 'pgptbl', 'revtbl', 'header', 'headerl', 'headerr', 'headerf', 'footer', 'footerl', 'footerr', 'footerf',
  'footnote', 'ftnsep', 'ftnsepc', 'aftnsep', 'aftnsepc', 'annotation', 'bkmkstart', 'bkmkend', 'nonshppict', 'objdata', 'mmath', 'formfield',
  'private', 'userprops', 'xmlopen', 'wgrffmtfilter', 'fchars', 'lchars', 'pnseclvl', 'pn', 'falt', 'panose', 'fname', 'ftncn', 'aftncn',
  'txfieldtext', 'staticval', 'template', 'filetbl', 'shpinst', 'blipuid', 'bkmkstart']);
const CODEPAGE_OF_CHARSET = { 0: 1252, 77: 10000, 128: 932, 129: 949, 134: 936, 136: 950, 161: 1253, 162: 1254, 163: 1258, 177: 1255, 178: 1256, 186: 1257, 204: 1251, 222: 874, 238: 1250 };
const DBCS = { 932: 'shift_jis', 936: 'gbk', 949: 'euc-kr', 950: 'big5' };
const SPECIAL = { emdash: '—', endash: '–', lquote: '‘', rquote: '’', ldblquote: '“', rdblquote: '”', bullet: '•', emspace: ' ', enspace: ' ', qmspace: ' ', zwbo: '​', zwnbo: '‌', zwj: '‍', zwnj: '‌' };

const decoders = new Map();
function decodeBytes(bytes, cp) {
  if (!bytes.length) return '';
  const label = DBCS[cp] || (cp === 10000 ? 'macintosh' : cp === 65001 ? 'utf-8' : `windows-${cp}`);
  let d = decoders.get(label);
  if (!d) { try { d = new TextDecoder(label); } catch (e) { d = new TextDecoder('windows-1252'); } decoders.set(label, d); }
  return d.decode(Buffer.from(bytes));
}

function parse(str) {
  if (!/^\s*\{\\rtf/.test(str)) throw new BadBookError(T('Geçerli bir RTF dosyası değil', 'Not a valid RTF file', 'No es un archivo RTF válido'));
  let pos = 0;
  const n = str.length;
  const blocks = [];
  const resources = new Map();
  const meta = emptyMeta('RTF');
  const styleNames = new Map();
  const fontCp = new Map();
  let ansiCp = 1252;
  let imgSeq = 0;

  let runs = [];
  let para = { align: '', style: -1, outline: -1 };
  let tbl = null; // {rows, cells, cellParas}
  let pendingHref = '';
  let hex = '';
  let picKind = '';
  let bytes = [];
  let bytesCp = 1252;

  const root = { fmt: { b: false, i: false, u: false, s: false, sup: false, sub: false }, uc: 1, skip: false, dest: '', star: false, font: -1, href: '', skipUc: 0, buf: '' };
  const stack = [];
  let st = { ...root, fmt: { ...root.fmt } };

  const flushBytes = () => {
    if (!bytes.length) return;
    const text = decodeBytes(bytes, bytesCp);
    bytes = [];
    addText(text, true);
  };
  const cpNow = () => (st.font >= 0 && fontCp.has(st.font) ? fontCp.get(st.font) : ansiCp);

  function addText(t, fromBytes) {
    if (!t) return;
    if (!fromBytes) flushBytes();
    if (st.skip) return;
    if (st.dest === 'fldinst') { st.buf += t; return; }
    if (st.dest === 'stylesheet' || st.dest === 'stylegroup') { st.buf += t; return; }
    if (st.dest === 'title' || st.dest === 'author' || st.dest === 'subject' || st.dest === 'doccomm' || st.dest === 'company') { st.buf += t; return; }
    if (st.dest === 'pict') { return; }
    runs.push({ text: t, key: fmtKey(st.fmt), href: st.href });
  }

  const headingLevel = () => {
    let lv = 0;
    if (para.style >= 0) {
      const name = (styleNames.get(para.style) || '').toLowerCase();
      const m = /^(?:heading|ba[sş]l[ıi]k|[üu]berschrift|titre|t[ií]tulo|rubrik)\s*(\d)/.exec(name);
      if (m) lv = Number(m[1]);
      else if (/^(title|ba[sş]l[ıi]k|titel|titre|t[ií]tulo)$/.test(name)) lv = 1;
    }
    if (!lv && para.outline >= 0 && para.outline <= 8) lv = para.outline + 1;
    return lv >= 1 && lv <= 6 ? lv : 0;
  };

  function flushTable() {
    if (!tbl) return;
    if (tbl.cells.length || tbl.cellParas.length) { tbl.cells.push(tbl.cellParas.join('<br/>')); tbl.cellParas = []; tbl.rows.push(tbl.cells); tbl.cells = []; }
    if (tbl.rows.length) {
      const html = '<table>' + tbl.rows.map((r) => '<tr>' + r.map((c) => `<td>${c}</td>`).join('') + '</tr>').join('') + '</table>';
      blocks.push({ html, size: tbl.rows.reduce((a, r) => a + r.reduce((b, c) => b + c.replace(/<[^>]*>/g, '').length, 0), 0) });
    }
    tbl = null;
  }

  function endParagraph(inTable) {
    flushBytes();
    const html = runsHtml(runs);
    const text = runs.filter((r) => !r.br).map((r) => r.text).join('');
    runs = [];
    if (inTable) {
      if (!tbl) tbl = { rows: [], cells: [], cellParas: [] };
      if (text.trim() || html.includes('<img')) tbl.cellParas.push(html);
      return;
    }
    flushTable();
    if (!text.trim() && !html.includes('<img')) return;
    const lv = headingLevel();
    const style = para.align && para.align !== 'left' ? ` style="text-align:${para.align}"` : '';
    if (lv) blocks.push({ html: `<h${lv}${style}>${html}</h${lv}>`, heading: { level: lv, text: text.trim().replace(/\s+/g, ' ').slice(0, 160) } });
    else blocks.push({ html: `<p${style}>${html}</p>` });
  }

  let inTbl = false;
  function endCell() {
    flushBytes();
    if (!tbl) tbl = { rows: [], cells: [], cellParas: [] };
    const html = runsHtml(runs);
    const text = runs.filter((r) => !r.br).map((r) => r.text).join('');
    runs = [];
    if (text.trim() || html.includes('<img')) tbl.cellParas.push(html);
    tbl.cells.push(tbl.cellParas.join('<br/>'));
    tbl.cellParas = [];
  }

  function addPicture() {
    if (!hex || !picKind) return;
    const clean = hex.replace(/[^0-9a-fA-F]/g, '');
    hex = '';
    if (clean.length < 16) return;
    const data = Buffer.from(clean.slice(0, clean.length - (clean.length % 2)), 'hex');
    const name = `img${String(++imgSeq).padStart(4, '0')}.${picKind}`;
    resources.set(name, data);
    runs.push({ text: '', key: '', href: '', raw: `<img src="${name}" alt=""/>` });
  }

  const closeGroup = () => {
    flushBytes();
    const g = st;
    if (g.dest === 'fldinst' && !g.skip) {
      const m = /HYPERLINK\s+(?:\\[a-z]\s+)*"([^"]+)"/i.exec(g.buf) || /HYPERLINK\s+(\S+)/i.exec(g.buf);
      if (m) pendingHref = m[1];
    } else if (g.dest === 'fldrslt') {
      pendingHref = '';
    } else if (g.dest === 'pict' && !g.skip) {
      addPicture();
      picKind = '';
    } else if (g.dest === 'stylesheet') {
      // handled in the nested style groups
    } else if (g.dest === 'title') meta.title = g.buf.trim();
    else if (g.dest === 'author') meta.author = g.buf.trim();
    else if (g.dest === 'subject') meta.subjects = g.buf.trim() ? [g.buf.trim()] : [];
    else if (g.dest === 'doccomm') meta.description = g.buf.trim();
    else if (g.dest === 'company') meta.publisher = g.buf.trim();
    else if (g.dest === 'stylegroup') {
      const name = g.buf.replace(/;/g, '').trim();
      if (g.styleNum >= 0 && name) styleNames.set(g.styleNum, name);
    }
    st = stack.pop();
  };

  const DEST = new Set(['fldinst', 'fldrslt', 'pict', 'stylesheet', 'fonttbl', 'info', 'title', 'author', 'subject', 'doccomm', 'company', 'shppict', 'field']);
  let fontDef = -1;

  while (pos < n) {
    const c = str[pos];
    if (c === '{') {
      flushBytes();
      stack.push(st);
      st = { ...st, fmt: { ...st.fmt }, star: false, buf: '', styleNum: -1 };
      if (st.dest === 'stylesheet') { st.dest = 'stylegroup'; st.styleNum = -1; }
      if (st.dest === 'fonttbl') { /* nested font groups keep the destination */ }
      pos++;
    } else if (c === '}') {
      pos++;
      if (stack.length) closeGroup();
    } else if (c === '\\') {
      pos++;
      if (pos >= n) break;
      const d = str[pos];
      if (/[a-zA-Z]/.test(d)) {
        let j = pos;
        while (j < n && /[a-zA-Z]/.test(str[j])) j++;
        const word = str.slice(pos, j);
        let k = j;
        let neg = false;
        if (str[k] === '-') { neg = true; k++; }
        let ds = k;
        while (k < n && str[k] >= '0' && str[k] <= '9') k++;
        const hasNum = k > ds;
        let num = hasNum ? parseInt(str.slice(ds, k), 10) : 0;
        if (neg) num = -num;
        if (str[k] === ' ') k++;
        pos = k;
        control(word, hasNum, num);
      } else {
        pos++;
        if (d === '\'') {
          const h = str.slice(pos, pos + 2);
          pos += 2;
          if (st.skipUc > 0) { st.skipUc--; continue; }
          if (!st.skip) {
            const v = parseInt(h, 16);
            if (!Number.isNaN(v)) {
              const cp = cpNow();
              if (bytes.length && bytesCp !== cp) flushBytes();
              bytesCp = cp;
              bytes.push(v);
              if (!DBCS[cp]) flushBytes();
            }
          }
        } else if (d === '*') st.star = true;
        else if (d === '\\' || d === '{' || d === '}') { if (st.skipUc > 0) st.skipUc--; else addText(d); }
        else if (d === '~') addText(' ');
        else if (d === '_') addText('‑');
        else if (d === '\n' || d === '\r') { if (!st.skip) { endParagraph(inTbl); } }
        // '\-' (optional hyphen) and other symbols are ignored
      }
    } else {
      // plain text; line breaks in the source carry no meaning
      let j = pos;
      while (j < n && str[j] !== '{' && str[j] !== '}' && str[j] !== '\\') j++;
      let seg = str.slice(pos, j).replace(/[\r\n]/g, '');
      pos = j;
      if (st.dest === 'pict') { hex += seg; continue; }
      if (st.skipUc > 0 && seg) {
        const cut = Math.min(st.skipUc, seg.length);
        st.skipUc -= cut;
        seg = seg.slice(cut);
      }
      if (seg) {
        if (st.dest === 'fonttbl') continue;
        // stylesheet / info text and ordinary text; text is Latin-1 bytes of the document code page
        const cp = cpNow();
        if (/^[\x00-\x7F]*$/.test(seg) || cp === 1252) addText(seg);
        else addText(decodeBytes(Buffer.from(seg, 'latin1'), cp));
      }
    }
  }
  flushBytes();
  endParagraph(false);
  flushTable();
  // pictures were stored as raw runs
  return { blocks, resources, meta };

  function control(word, hasNum, num) {
    if (st.star) {
      st.star = false;
      if (!DEST.has(word)) { st.skip = true; return; }
    }
    if (st.skip) return;
    if (SKIP.has(word)) { st.skip = true; return; }
    switch (word) {
      case 'ansicpg': ansiCp = num; return;
      case 'pc': ansiCp = 437; return;
      case 'pca': ansiCp = 850; return;
      case 'mac': ansiCp = 10000; return;
      case 'fonttbl': st.dest = 'fonttbl'; return;
      case 'stylesheet': st.dest = 'stylesheet'; return;
      case 'info': st.dest = 'info'; return;
      case 'title': case 'author': case 'subject': case 'doccomm': case 'company':
        if (st.dest === 'info' || stack.length && stack[stack.length - 1].dest === 'info') st.dest = word;
        return;
      case 'field': return;
      case 'fldinst': st.dest = 'fldinst'; st.buf = ''; return;
      case 'fldrslt': st.dest = 'fldrslt'; st.href = pendingHref; return;
      case 'shppict': return;
      case 'pict': st.dest = 'pict'; picKind = ''; hex = ''; return;
      case 'pngblip': picKind = 'png'; return;
      case 'jpegblip': picKind = 'jpg'; return;
      case 'bin': { const skip = num; pos += skip; return; }
      case 'uc': st.uc = num; return;
      case 'u': {
        let v = num;
        if (v < 0) v += 65536;
        flushBytes();
        addText(String.fromCharCode(v));
        st.skipUc = st.uc;
        return;
      }
      case 'f':
        if (st.dest === 'fonttbl') { fontDef = num; return; }
        st.font = num; return;
      case 'fcharset':
        if (st.dest === 'fonttbl' && fontDef >= 0 && CODEPAGE_OF_CHARSET[num]) fontCp.set(fontDef, CODEPAGE_OF_CHARSET[num]);
        return;
      case 's':
        if (st.dest === 'stylegroup') st.styleNum = num; else para.style = num;
        return;
      case 'cs': case 'ds': case 'ts': return;
      case 'outlinelevel': para.outline = num; return;
      case 'pard': para = { align: '', style: -1, outline: -1 }; inTbl = false; return;
      case 'plain': st.fmt = { b: false, i: false, u: false, s: false, sup: false, sub: false }; return;
      case 'b': st.fmt.b = !hasNum || num !== 0; return;
      case 'i': st.fmt.i = !hasNum || num !== 0; return;
      case 'ul': case 'uldb': case 'ulw': st.fmt.u = !hasNum || num !== 0; return;
      case 'ulnone': st.fmt.u = false; return;
      case 'strike': case 'striked': st.fmt.s = !hasNum || num !== 0; return;
      case 'super': st.fmt.sup = true; st.fmt.sub = false; return;
      case 'sub': st.fmt.sub = true; st.fmt.sup = false; return;
      case 'nosupersub': st.fmt.sup = false; st.fmt.sub = false; return;
      case 'ql': para.align = 'left'; return;
      case 'qc': para.align = 'center'; return;
      case 'qr': para.align = 'right'; return;
      case 'qj': para.align = 'justify'; return;
      case 'intbl': inTbl = true; return;
      case 'trowd': inTbl = true; if (!tbl) tbl = { rows: [], cells: [], cellParas: [] }; return;
      case 'cell': case 'nestcell': endCell(); return;
      case 'row': case 'nestrow':
        flushBytes();
        if (tbl) { if (runs.length) endCell(); if (tbl.cells.length) { tbl.rows.push(tbl.cells); tbl.cells = []; } }
        inTbl = false;
        return;
      case 'par': case 'sect': case 'page':
        if (word === 'par') endParagraph(inTbl);
        return;
      case 'line': flushBytes(); runs.push({ text: '', key: '', href: '', br: true }); return;
      case 'tab': addText(' '); return;
      default:
        if (SPECIAL[word]) addText(SPECIAL[word]);
    }
  }
}

function fromString(str) {
  const { blocks, resources, meta } = parse(str);
  return assemble('RTF', meta, blocks, resources, { splitLevel: 1 });
}

function open(file) {
  let buf;
  try { buf = readLimited(fs, file); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T('Dosya okunamadı', 'The file couldn\'t be read', 'No se pudo leer el archivo'), e); }
  try { return fromString(buf.toString('latin1')); } catch (e) { if (e instanceof BadBookError) throw e; throw new BadBookError(T(`RTF okunamadı: ${e.message}`, `The RTF couldn't be read: ${e.message}`, `No se pudo leer el RTF: ${e.message}`), e); }
}

module.exports = { open, fromString, parse };
